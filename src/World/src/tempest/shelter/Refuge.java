package tempest.shelter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import tempest.Basin;
import tempest.Storm;
import tempest.disaster.FloodDamage;

/** The vanilla brain owns movement and doors. No teleport, invulnerability, or POI reassignment. */
public final class Refuge {
    private Refuge() {}
    private static final int BATCH=16, MAX_TRIPS=12, WALK_TICKS=140, RANGE=20;
    private static final ArrayList<Villager> nearby=new ArrayList<>(BATCH);
    private static final Map<Villager,Trip> active=new HashMap<>();
    private static final Map<Integer,Integer> retry=new HashMap<>();
    private static final Map<Integer,BlockPos> sheltered=new HashMap<>();
    private static Basin event;
    private static int scanAt,issued,started,arrived,blocked,threatened,reroute;
    private static int inspected,busy,afloat,unsafePaths,unsafeExits,safeWalks,held,notStarted;

    private record Site(BlockPos pos,double score) {}
    private record Danger(BlockPos pos,int exitDistance) {}
    private static final class Trip {
        final BlockPos goal;
        final WalkTarget walk;
        final int since;
        Path observed;
        boolean interrupted,started;
        Trip(BlockPos goal,int age){
            this.goal=goal;
            walk=new WalkTarget(goal,.92f,0);
            since=age;
        }
    }

    public static String diagnostics(){
        return "refugeIssued="+issued+" refugeStarted="+started+" refugeArrived="+arrived
                +" refugeActive="+active.size()+" refugeBlocked="+blocked
                +" refugeThreats="+threatened+" refugeReroutes="+reroute
                +" refugeSeen="+inspected+" refugeBusy="+busy+" refugeAfloat="+afloat
                +" refugeUnsafePaths="+unsafePaths+" refugeExits="+unsafeExits+" refugeSafeWalks="+safeWalks
                +" refugeHeld="+held+" refugeNoStart="+notStarted;
    }

    public static void reset(){
        active.forEach(Refuge::release);
        active.clear();
        nearby.clear();
        retry.clear();
        sheltered.clear();
        event=null;
        scanAt=issued=started=arrived=blocked=threatened=reroute=0;
        inspected=busy=afloat=unsafePaths=unsafeExits=safeWalks=held=notStarted=0;
    }

    private static void release(Villager v,Trip trip){
        var brain=v.getBrain();
        if(brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null)==trip.walk){
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            if(trip.observed!=null && v.getNavigation().getPath()==trip.observed)
                v.getNavigation().stop();
        }
    }

    private static boolean loaded(ServerLevel level,int x,int z){
        return level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(x),
                SectionPos.blockToSectionCoord(z))!=null;
    }

    private static boolean available(ServerLevel level,Villager v){
        if(v.level()!=level || !v.isAlive() || v.isNoAi() || v.isNoGravity() || v.isPassenger()
                || v.isVehicle() || v.isLeashed() || v.isSleeping() || v.isTrading()
                || !loaded(level,v.getBlockX(),v.getBlockZ()) || !level.isPositionEntityTicking(v.blockPosition()))return false;
        var brain=v.getBrain();
        return !brain.isActive(Activity.PANIC) && !brain.isActive(Activity.RAID)
                && !brain.isActive(Activity.PRE_RAID) && !brain.isActive(Activity.HIDE)
                && !brain.hasMemoryValue(MemoryModuleType.NEAREST_HOSTILE)
                && !brain.hasMemoryValue(MemoryModuleType.BREED_TARGET);
    }

    public static void tick(ServerLevel level,Storm storm,int age){
        if(storm==null || storm.basin()==null || storm.kind()!=4 || age>=storm.endTick()){reset();return;}
        if(event!=storm.basin()){
            reset();
            event=storm.basin();
        }
        for(var it=active.entrySet().iterator();it.hasNext();){
            var entry=it.next();
            Villager v=entry.getKey();
            Trip trip=entry.getValue();
            if(follow(level,storm,age,v,trip))continue;
            release(v,trip);
            if(!trip.started)++notStarted;
            retry.put(v.getId(),age+(trip.interrupted || sheltered.containsKey(v.getId())?4:16));
            it.remove();
        }

        if(storm.draining() || level.getServer().getAverageTickTimeNanos()>=90_000_000L)return;
        // The front follows the wet tiles, including water that has left the source area.
        if(age>=scanAt && nearby.isEmpty()){
            scanAt=age+4;
            retry.values().removeIf(until->until<=age);
            var f=storm.basin().frame();
            int pad=f.wetCount()==0?32:9;
            var area=new AABB(f.minX()-pad,f.minY()-5,f.minZ()-pad,
                    f.maxX()+pad+1,f.maxY()+5,f.maxZ()+pad+1);
            level.getEntities(EntityTypeTest.forClass(Villager.class),area,
                    v->!active.containsKey(v) && !retry.containsKey(v.getId()) && v.isAlive() && !v.isNoAi(),
                    nearby,BATCH);
        }
        // Inspect the whole small batch quickly, but never run more than one path search per tick.
        while(!nearby.isEmpty() && active.size()<MAX_TRIPS){
            Villager v=nearby.removeLast();
            ++inspected;
            if(!available(level,v)){++busy;continue;}
            Path current=v.getNavigation().getPath();
            Danger hazard=danger(level,storm,age,v,current);
            if(hazard==null)continue;
            ++threatened;
            if(!v.onGround()){++afloat;continue;}
            // Keep a safe existing walk, such as a return to the villager's own bed.
            if(safeRoute(level,storm,age,v,current)){
                BlockPos end=current.getNodePos(current.getNodeCount()-1);
                if(dry(level,storm,age,end) && safer(level,storm,age,v.blockPosition(),hazard,end)){++safeWalks;continue;}
            }
            Path route=plan(level,storm,age,v,hazard);
            if(!safeRoute(level,storm,age,v,route)){
                blocked++;
                retry.put(v.getId(),age+8);
                return;
            }
            Trip trip=new Trip(route.getTarget(),age);
            // MoveToTargetSink owns movement, doors, replanning and normal cleanup. Let an
            // emergency, trade, or other vanilla behavior replace our exact target at any time.
            v.getBrain().setMemoryWithExpiry(MemoryModuleType.WALK_TARGET,trip.walk,WALK_TICKS);
            sheltered.remove(v.getId());
            active.put(v,trip);
            issued++;
            return;
        }
    }

    // Under an eave, the overlay's bed is the roof. A villager may step from a dry room
    // straight into deep water in one tick. Look down the actual walk and through exits
    // at foot height. A solid wall or a flooded roof alone is not an evacuation trigger.
    private static Danger danger(ServerLevel level,Storm storm,int age,Villager v,Path route){
        BlockPos from=v.blockPosition();
        BlockPos shelter=sheltered.get(v.getId());
        if(shelter!=null && (shelter.distSqr(from)>6.25 || !dry(level,storm,age,shelter))){
            sheltered.remove(v.getId());
            shelter=null;
        }
        if(forecast(storm,age,v.getX(),v.getY(),v.getZ())>=.13
                || FloodDamage.unstable(from.below()))return new Danger(from,0);
        if(route!=null && !route.isDone()){
            int first=route.getNextNodeIndex();
            for(int i=first;i<Math.min(first+8,route.getNodeCount());i++){
                var p=route.getNodePos(i);
                if(!loaded(level,p.getX(),p.getZ()))break;
                if(risky(storm,age,p)){++unsafePaths;return new Danger(p,0);}
            }
        }
        var exit=nearestExit(level,storm,age,from,4);
        if(exit==null)return null;
        // A roof with water on several sides must not send its occupants walking
        // back and forth. A new unsafe walk or risk underfoot always takes precedence.
        if(shelter!=null){++held;return null;}
        ++unsafeExits;
        return exit;
    }

    private static Danger nearestExit(ServerLevel level,Storm storm,int age,BlockPos from,int reach){
        Danger nearest=null;
        for(var side:Direction.Plane.HORIZONTAL){
            for(int n=1;n<=reach;n++){
                var p=from.relative(side,n);
                if(!loaded(level,p.getX(),p.getZ()))break;
                var low=level.getBlockState(p);
                var high=level.getBlockState(p.above());
                if(!low.isAir() && !low.is(BlockTags.WOODEN_DOORS) && !low.canBeReplaced())break;
                if(!high.isAir() && !high.is(BlockTags.WOODEN_DOORS) && !high.canBeReplaced())break;
                if(risky(storm,age,p)){
                    nearest=new Danger(p,n);
                    reach=n-1;
                    break;
                }
            }
        }
        return nearest;
    }

    private static boolean risky(Storm storm,int age,BlockPos p){
        return FloodDamage.unstable(p.below()) || forecast(storm,age,p.getX()+.5,p.getY(),p.getZ()+.5)>=.20;
    }

    private static boolean safer(ServerLevel level,Storm storm,int age,BlockPos from,Danger hazard,BlockPos p){
        if(p.getY()>from.getY() && p.getY()>hazard.pos.getY())return true;
        if(p.distSqr(hazard.pos)<Math.max(6,from.distSqr(hazard.pos)+2))return false;
        // Require a real improvement over the nearest exit in every direction.
        return hazard.exitDistance==0 || nearestExit(level,storm,age,p,hazard.exitDistance)==null;
    }

    private static boolean follow(ServerLevel level,Storm storm,int age,Villager v,Trip trip){
        if(!available(level,v) || !loaded(level,trip.goal.getX(),trip.goal.getZ()))return false;
        if(trip.goal.equals(v.blockPosition()) && trip.observed!=null){
            if(v.onGround() && dry(level,storm,age,trip.goal)
                    && depth(storm,age,v.getX(),v.getY(),v.getZ())==0){
                arrived++;
                sheltered.put(v.getId(),trip.goal);
            }
            return false;
        }
        if(v.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null)!=trip.walk)return false;
        int elapsed=age-trip.since;
        if(elapsed>=WALK_TICKS || v.getNavigation().isStuck())return false;
        if(storm.draining() && depth(storm,age,v.getX(),v.getY(),v.getZ())==0)return false;
        Path actual=v.getNavigation().getPath();
        if(actual==null || actual.isDone() || !trip.goal.equals(actual.getTarget()))
            return trip.observed==null && elapsed<8;
        if(actual!=trip.observed || elapsed%4==0){
            boolean first=trip.observed==null;
            trip.observed=actual;
            if(!dry(level,storm,age,trip.goal) || !safeRoute(level,storm,age,v,actual)){
                trip.interrupted=true;
                ++reroute;
                return false;
            }
            if(first){trip.started=true;started++;}
        }
        return true;
    }

    private static double depth(Storm storm,int tick,double x,double y,double z){
        var f=Basin.sample(storm,tick,x,y,z);
        return f==null?0:f.depth();
    }
    private static double forecast(Storm storm,int age,double x,double y,double z){
        var future=Basin.forecast(storm,Math.min(storm.endTick()-1,age+WALK_TICKS),x,y,z);
        return Math.max(depth(storm,age,x,y,z),future==null?0:future.depth());
    }

    private static boolean dry(ServerLevel level,Storm storm,int age,BlockPos p){
        if(!loaded(level,p.getX(),p.getZ()) || !level.isInsideBuildHeight(p.above())
                || !level.getWorldBorder().isWithinBounds(p) || FloodDamage.unstable(p.below())
                || !level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir())return false;
        var floor=level.getBlockState(p.below());
        if(!floor.isFaceSturdy(level,p.below(),Direction.UP) || !floor.getFluidState().isEmpty()
                || NodeEvaluator.isBurningBlock(floor) || floor.is(Blocks.CACTUS)
                || floor.is(Blocks.POWDER_SNOW))return false;
        return forecast(storm,age,p.getX()+.5,p.getY(),p.getZ()+.5)==0;
    }

    private static Path plan(ServerLevel level,Storm storm,int age,Villager v,Danger hazard){
        BlockPos from=v.blockPosition();
        BlockPos home=v.getBrain().getMemory(MemoryModuleType.HOME)
                .filter(h->h.dimension()==level.dimension()).map(GlobalPos::pos).orElse(null);
        var sites=new ArrayList<Site>();
        // Inspect standing room next to a known bed without reserving or touching the POI.
        if(home!=null && home.distSqr(from)<=13*13){
            for(Direction dir:Direction.Plane.HORIZONTAL){
                BlockPos p=home.relative(dir);
                double distance=p.distSqr(from);
                if(distance<4 || distance>12*12 || !v.isWithinHome(p) || !dry(level,storm,age,p)
                        || !safer(level,storm,age,from,hazard,p))continue;
                sites.add(new Site(p,Math.sqrt(distance)-3));
            }
        }
        if(home==null)home=from;
        double limit=Math.max(16*16,home.distSqr(from));
        // A narrow doorway may have only a few safe points left on its room side.
        // Test the interior before selecting more distant points across the square.
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            if(dx*dx+dz*dz<4)continue;
            var p=from.offset(dx,0,dz);
            if(!v.isWithinHome(p) || !dry(level,storm,age,p) || level.canSeeSky(p.above())
                    || !safer(level,storm,age,from,hazard,p))continue;
            sites.add(new Site(p,Math.sqrt(p.distSqr(from))-1.5-.2*Math.sqrt(p.distSqr(hazard.pos))));
        }
        double offset=(v.getId()+age/24)*.31;
        for(int ring=0;ring<5;ring++)for(int i=0;i<10;i++){
            double angle=offset+(i+ring*.5)*Math.PI/5;
            int radius=3+ring*3;
            int x=from.getX()+(int)Math.round(radius*Math.cos(angle));
            int z=from.getZ()+(int)Math.round(radius*Math.sin(angle));
            if(!loaded(level,x,z))continue;
            int y=level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            // A heightmap can report a house roof. Also inspect the floor beneath it.
            int base=from.getY();
            for(int k=y>=base+3?0:3;k<=3;k++){
                int fy=k==3?y:base+k-1;
                if(fy<base-1 || fy>base+5)continue;
                var p=new BlockPos(x,fy,z);
                if(home.distSqr(p)>limit || !v.isWithinHome(p) || !dry(level,storm,age,p)
                        || !safer(level,storm,age,from,hazard,p))continue;
                double score=radius+Math.sqrt(home.distSqr(p))*.2-(fy-base)*1.5;
                if(!level.canSeeSky(p.above()))score-=3;
                sites.add(new Site(p,score));
                break;
            }
        }
        if(sites.isEmpty())return null;
        sites.sort(Comparator.comparingDouble(Site::score));
        var goals=new LinkedHashSet<BlockPos>();
        for(var site:sites){
            if(sheltered.containsValue(site.pos()) || active.values().stream().anyMatch(t->t.goal.equals(site.pos())))continue;
            goals.add(site.pos());
            if(goals.size()==6)break;
        }
        if(goals.isEmpty())return null;
        // One capped vanilla multi-goal search. Probing with the live navigation would
        // change its remembered destination even on a rejected partial path.
        var nativeRules=v.getNavigation().getNodeEvaluator();
        var rules=new WalkNodeEvaluator();
        rules.setCanFloat(nativeRules.canFloat());
        rules.setCanOpenDoors(nativeRules.canOpenDoors());
        rules.setCanPassDoors(nativeRules.canPassDoors());
        rules.setCanWalkOverFences(nativeRules.canWalkOverFences());
        int pad=RANGE+8;
        var region=new PathNavigationRegion(level,from.offset(-pad,-pad,-pad),from.offset(pad,pad,pad));
        return new PathFinder(rules,192).findPath(region,v,goals,RANGE,0,1f);
    }

    private static boolean safeRoute(ServerLevel level,Storm storm,int age,Villager v,Path route){
        if(route==null || !route.canReach() || route.isDone() || route.getNodeCount()>RANGE+3)return false;
        double water=Math.max(.35,depth(storm,age,v.getX(),v.getY(),v.getZ())+.1);
        int start=route.getNextNodeIndex();
        for(int i=start;i<route.getNodeCount();i++){
            BlockPos p=route.getNodePos(i);
            if(!loaded(level,p.getX(),p.getZ()) || !level.getWorldBorder().isWithinBounds(p))return false;
            switch(route.getNode(i).type){
                case WATER,LAVA,FIRE,DAMAGING,FIRE_IN_NEIGHBOR,DAMAGING_IN_NEIGHBOR,
                        POWDER_SNOW,ON_TOP_OF_POWDER_SNOW,DAMAGE_CAUTIOUS -> {return false;}
                default -> {}
            }
            if(!p.equals(v.blockPosition()) && (FloodDamage.unstable(p.below())
                    || level.getBlockState(p.below()).isAir()))return false;
            int eta=Math.min(storm.endTick()-1,age+(i-start+1)*6);
            double x=p.getX()+.5,z=p.getZ()+.5;
            var soon=Basin.forecast(storm,eta,x,p.getY(),z);
            double projected=soon==null?0:soon.depth();
            if(depth(storm,age,x,p.getY(),z)>water || projected>water)return false;
            water=Math.min(water,Math.max(.35,projected+.1));
        }
        return true;
    }
}
