package tempest;

import dynamics.Dynamics;
import dynamics.WindLoad;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Random;
import littoral.Config;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector4f;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tempest.disaster.FloodDamage;
import tempest.shelter.Refuge;

public final class Tempest implements ModInitializer {
    static final Logger LOG=LoggerFactory.getLogger("Tempest");
    static final String[] KINDS={"clear","tornado","thunder","sand","flood","blizzard"};
    private static volatile String diagnostics="offline";
    public static String diagnostics(){return diagnostics;}
    private final Random random=new Random();
    private final ArrayList<Entity> targets=new ArrayList<>();
    private static volatile Storm current;
    private static volatile Wind wind;
    private static volatile int age;
    private String observations="no samples";
    private boolean obeyOff;
    private int delay,cooldown,chance=-1,starts,manualStarts,fractures,probes,boltDelay;
    private long windHits,bodyHits,floodHits,waveHits,bolts,rainHits;

    public static Storm serverStorm(){return current;}
    public static int serverAge(){return age;}
    public static double stormPower(double x,double z){
        Storm s=current;
        return s==null?0:s.seaPower(x,z,age);
    }
    public static Vector4f sea(Level level,double x,double z,float partialTick){
        Wind w=wind;
        if(w==null || level.dimension()!=Level.OVERWORLD)return new Vector4f(.8f,.6f,0,0);
        double time=level.getGameTime()+(double)partialTick;
        double amp=Flow.amplitude(level,current,age+partialTick,time,Config.current().fluids(),x,z);
        return new Vector4f(w.x(),w.z(),(float)amp,(float)Wind.phase(time));
    }

    public void onInitialize(){
        FloatSafety.init();
        Dynamics.setForces(this::bodyForce);
        Dynamics.setCurrent(this::currentForce);
        Dynamics.setInundation((level,point)->level.dimension()==Level.OVERWORLD?
                displaced(Basin.column(current,point.x,point.z),point.y):0);
        PayloadTypeRegistry.clientboundPlay().register(Storm.TYPE,Storm.CODEC);
        var commands=new TempestCommands(this);
        CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)->commands.register(dispatcher));
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server->{
            FloodDamage.reset();
            Refuge.reset();
            current=null;wind=null;age=delay=cooldown=starts=manualStarts=0;chance=-1;
            observations="no samples";diagnostics="offline";
            windHits=bodyHits=floodHits=waveHits=bolts=rainHits=0;
            fractures=probes=0;
            targets.clear();
            Config.disarm();
        });
    }
    private void send(ServerPlayer p,Storm state){
        if(ServerPlayNetworking.canSend(p,Storm.TYPE))ServerPlayNetworking.send(p,state);
    }
    private static boolean local(MinecraftServer server){
        return server.isSingleplayer() && !server.isPublished() && server.getPlayerCount()==1
                && !server.overworld().players().isEmpty();
    }
    private static String name(Storm s){return s.compound()?"compound":KINDS[s.kind()];}
    private static String phase(Storm s){
        return s.draining()?"draining":age<s.warningTicks()?"warning":"active";
    }
    private static int remaining(Storm s){return Math.max(0,s.endTick()-age+19)/20;}
    private static Component state(Storm s){
        var caption=Component.translatable("tempest.state",Component.translatable("tempest."+name(s)),
                Component.translatable("tempest."+phase(s)),s.strength(),remaining(s),
                (int)Math.floor(s.x()+(s.kind()==1?s.driftX(age*.05):0)),
                (int)Math.floor(s.z()+(s.kind()==1?s.driftZ(age*.05):0)));
        if(s.hydraulic()){
            var f=s.basin().frame();
            caption.append("\n").append(Component.translatable("tempest.depth",
                    Component.translatable("tempest.source."+s.basin().source().name().toLowerCase(Locale.ROOT)),
                    f.wetCount(),String.format(Locale.ROOT,"%.2f",f.maxDepth())));
        }
        return caption;
    }
    int status(CommandSourceStack src){
        if(!local(src.getServer())){
            src.sendFailure(Component.translatable("tempest.local"));
            return 0;
        }
        Component message=current!=null?state(current):cooldown>0?Component.translatable("tempest.cooldown",(cooldown+19)/20)
                :Component.translatable("tempest.idle",Config.current().hazard()==0?0:Config.current().chance());
        src.sendSuccess(()->message,false);
        return 1;
    }
    private static boolean operatorHere(CommandSourceStack src){
        var server=src.getServer();
        if(local(server) && src.getLevel()==server.overworld() && src.getPlayer()==server.overworld().players().getFirst())return true;
        src.sendFailure(Component.translatable("tempest.local"));
        return false;
    }
    int start(CommandSourceStack src,int kind,boolean compound,int strength,int seconds,int distance){
        if(!operatorHere(src))return 0;
        if(current!=null){
            src.sendFailure(Component.translatable("tempest.busy",state(current)));
            return 0;
        }
        var cfg=Config.current();
        if(kind==4 && !WeatherView.hydroAvailable()){
            src.sendFailure(Component.translatable("tempest.unavailable"));
            return 0;
        }
        if(kind==4 && cfg.fluids()==0){
            src.sendFailure(Component.translatable("tempest.fluids"));
            return 0;
        }
        if(wind==null)wind=Wind.from(src.getLevel().getSeed());
        var sample=Climate.manual(src.getLevel(),src.getPlayer(),random,cfg,wind,kind,compound,strength,seconds,distance);
        if(sample==null){
            src.sendFailure(Component.translatable("tempest.target"));
            return 0;
        }
        begin(src.getPlayer(),sample,true);
        return status(src);
    }
    int cancel(CommandSourceStack src){
        if(!operatorHere(src))return 0;
        if(current==null || current.draining())return status(src);
        endSafely(src.getServer(),src.getPlayer());
        if(current!=null)return status(src);
        src.sendSuccess(()->Component.translatable("tempest.stopped"),false);
        return 1;
    }
    // The same transition is used by the command and the in-game fluid switch.
    private void endSafely(MinecraftServer server,ServerPlayer player){
        cooldown=600;
        if(current.hydraulic() && current.basin().frame().volume()>0){
            LOG.info("Safe drain age={} fractures={} {} {} {}",age,fractures,FloodDamage.diagnostics(),Refuge.diagnostics(),current.basin().diagnostics());
            Dynamics.cancelDisasterChecks();
            FloodDamage.reset();
            current=current.drain(age);
            if(player!=null)send(player,current);
            else for(var other:server.getPlayerList().getPlayers())send(other,current);
        }else stop(server);
    }
    private void begin(ServerPlayer p,Climate.Forecast sample,boolean manual){
        current=sample.storm();
        obeyOff=Config.current().hazard()!=0;
        age=probes=fractures=delay=cooldown=0;
        boltDelay=random.nextInt(10,56);
        observations=sample.observations();
        LOG.info("{} trigger #{} {} strength={}% {}",manual?"Manual":"Natural",manual?++manualStarts:++starts,
                name(current),current.strength(),observations);
        send(p,current);
        double dx=current.x()-p.getX(),dz=current.z()-p.getZ();
        int bearing=Math.floorMod((int)Math.round(Math.atan2(dz,dx)*4/Math.PI),8);
        p.sendOverlayMessage(Component.translatable("tempest.alert",Component.translatable("tempest."+name(current)),
                Component.translatable("tempest.direction."+bearing),Math.round(Math.hypot(dx,dz)),
                current.kind()==4?Component.translatable("tempest.highground"):Component.translatable("tempest.cover")));
    }
    private void stop(MinecraftServer server){
        LOG.info("{} ended age={} fractures={} {} {}",name(current),age,fractures,FloodDamage.diagnostics(),Refuge.diagnostics());
        Dynamics.cancelDisasterChecks();
        FloodDamage.reset();
        Refuge.reset();
        for(var p:server.getPlayerList().getPlayers())send(p,Storm.clear(wind));
        current=null;delay=age=0;
    }
    private void tick(MinecraftServer server){
        if(!server.isSingleplayer() || server.isPublished()){
            Config.disarm();
            if(current!=null)stop(server);
            wind=null;
            return;
        }
        if(server.isPaused() || !server.tickRateManager().runsNormally())return;
        ServerLevel l=server.overworld();
        if(!local(server)){
            // The respawn screen temporarily removes the player from ServerLevel.players().
            // Disarm any new damage now. Do not delete a visible flood under other entities.
            if(current!=null && current.hydraulic() && server.getPlayerCount()<=1 && WeatherView.hydroAvailable()){
                if(!current.draining())endSafely(server,null);
                if(current!=null){
                    current.basin().tick(l,current,++age);
                    if(current.basin().finished())stop(server);
                    else if(age%10==0){
                        current=current.update(age,current.strength(),current.quality(),current.y());
                        for(var owner:server.getPlayerList().getPlayers())send(owner,current);
                    }
                }
                return;
            }
            if(current!=null)stop(server);
            wind=null;
            return;
        }
        var p=l.players().getFirst();
        Config cfg=Config.current();
        if(wind==null){
            wind=Wind.from(l.getSeed());
            send(p,Storm.clear(wind));
        }
        if(current!=null && current.hydraulic() && !WeatherView.hydroAvailable()){
            LOG.error("Hydraulic interaction stopped because the local client cannot draw flood surfaces");
            p.sendSystemMessage(Component.translatable("tempest.unavailable"));
            stop(server);
            cooldown=600;
        }
        int odds=cfg.hazard()==0?0:cfg.chance();
        if(chance!=odds){chance=odds;delay=0;}
        // Explicit commands still work while automatic disasters are off.
        if(cfg.hazard()!=0)obeyOff=true;
        if(current!=null && !current.draining() &&
                (current.hydraulic() && cfg.fluids()==0 || obeyOff && cfg.hazard()==0))
            endSafely(server,p);
        if(current!=null){
            age++;
            if(!current.draining() && age>=current.duration()){
                if(current.hydraulic())endSafely(server,p);
                else stop(server);
            }
            if(current!=null && current.hydraulic()){
                current.basin().tick(l,current,age);
                if(current.draining() && current.basin().finished())stop(server);
            }
        }
        if(current==null && cooldown>0)cooldown--;
        else if(current==null && chance>0){
            if(delay==0)delay=Climate.waitTicks(random,chance);
            if(--delay==0){
                var sample=Climate.sample(l,p,random,cfg,wind);
                if(sample!=null)begin(p,sample,false);
            }
        }else if(current!=null && age%10==0){
            double y=current.y();
            if(current.kind()==1){
                int x=(int)Math.floor(current.x()+current.driftX(age*.05));
                int z=(int)Math.floor(current.z()+current.driftZ(age*.05));
                if(Climate.ready(l,x,z))y+=Math.clamp(Basin.surface(l,x,z,(int)Math.floor(y))-y,-1.5,1.5);
            }
            current=current.update(age,current.strength(),cfg.weather(),y);
            send(p,current);
        }
        if(current==null && l.getGameTime()%100==0)send(p,Storm.clear(wind));
        if(current!=null && current.hydraulic()){
            Refuge.tick(l,current,age);
            if(!current.draining())FloodDamage.tick(l,current,age);
        }
        if(current!=null && current.thunder() && current.power(age)>.12 && --boltDelay<=0){
            strike(l,p);
            boltDelay=(int)(random.nextInt(65,185)/Math.max(.40,current.power(age)));
        }
        if(current!=null || cfg.fluids()>0)affect(l,p,cfg);
        if(l.getGameTime()%20==0 || age==1 || current!=null && (age==0 || age==current.drainStart()+1)){
            double amp=Flow.amplitude(l,current,age,l.getGameTime(),cfg.fluids(),p.getX(),p.getZ());
            diagnostics=String.format(Locale.ROOT,
                "natural=%d active=%s age=%d delay=%d wind=%.3f,%.3f amplitude=%.3f windHits=%d bodyHits=%d floodHits=%d waveHits=%d fractures=%d rise=%.2f last=[%s] manual=%d phase=%s remaining=%d bolts=%d rainHits=%d cooldown=%d %s %s",
                starts,current==null?"clear":name(current),age,delay,wind.x(),wind.z(),amp,windHits,bodyHits,floodHits,waveHits,fractures,
                current!=null&&current.kind()==4?current.height(age):0f,observations,manualStarts,current==null?"idle":phase(current),
                current==null?0:remaining(current),bolts,rainHits,cooldown,FloodDamage.diagnostics(),Refuge.diagnostics());
            if(current!=null && current.hydraulic())diagnostics+=" "+current.basin().diagnostics();
        }
    }

    // Vanilla bolts carry a lightning game event even with damage and fire disabled. Keep them off
    // lightning rods and copper as vanilla still updates those blocks for harmless bolts.
    private void strike(ServerLevel l,ServerPlayer p){
        for(int i=0;i<6;i++){
            double a=random.nextDouble()*Math.TAU,r=random.nextDouble(14,37);
            int x=(int)Math.floor(current.x()+Math.cos(a)*r),z=(int)Math.floor(current.z()+Math.sin(a)*r);
            if(Math.hypot(p.getX()-x,p.getZ()-z)<12 || !Climate.ready(l,x,z))continue;
            int y=Climate.surface(l,x,z);
            var pos=new BlockPos(x,y,z);
            if(y<=l.getMinY() || !l.isInWorldBounds(pos) || !l.getWorldBorder().isWithinBounds(pos)
                    || !l.isPositionEntityTicking(pos) || !l.canSeeSky(pos))continue;
            var ground=l.getBlockState(pos.below());
            if(!(ground.is(Blocks.WATER) || ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.SAND)
                    || ground.is(Blocks.GRAVEL) || ground.is(Blocks.STONE) || ground.is(Blocks.SNOW_BLOCK)))continue;
            var bolt=new LightningBolt(EntityTypes.LIGHTNING_BOLT,l);
            // Real lightning is opt-in. Keep it over open water so the disaster cannot
            // bypass the terrain budget by starting an uncontrolled fire on dry land.
            boolean conductive=Config.current().disaster()==3 && ground.is(Blocks.WATER);
            for(int dx=-1;conductive && dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var base=pos.offset(dx,-1,dz);
                if(!Climate.ready(l,base.getX(),base.getZ()) || !l.getBlockState(base).is(Blocks.WATER)
                        || !l.getBlockState(base.above()).isAir()){
                    conductive=false;break;
                }
            }
            bolt.setVisualOnly(!conductive);
            bolt.snapTo(x+.5,y,z+.5);
            if(l.addFreshEntity(bolt))bolts++;
            return;
        }
    }

    public static void terrainChanged(ServerLevel l,BlockPos pos,BlockState before,BlockState after){
        var s=current;
        if(s==null || !s.hydraulic() || before==after || l.dimension()!=Level.OVERWORLD ||
                !l.getServer().isSameThread())return;
        s.basin().changed(pos);
    }

    private static double displaced(Basin.Sample water,double centerY){
        if(water==null)return 0;
        double bottom=water.surface()-water.depth();
        return Math.clamp(Math.min(centerY+.5,water.surface())-Math.max(centerY-.5,bottom),0.,1.);
    }

    /** This horizontal component acts at the submerged face centroid. The point
     * argument is the cell centre and velocity is measured at the pressure centre. */
    private Vec3 currentForce(ServerLevel l,Vec3 p,Vec3 velocity,double mass){
        if(l.dimension()!=Level.OVERWORLD)return Vec3.ZERO;
        var water=Basin.column(current,p.x,p.z);
        double wet=displaced(water,p.y);
        if(wet<=0)return Vec3.ZERO;
        // MotionWorld handles static drag separately, using the same .14 per tick.
        double dx=water.flowX()-velocity.x,dz=water.flowZ()-velocity.z;
        double drag=Math.min(.20*mass,.23*Math.hypot(dx,dz));
        double exchange=.14*mass;
        double fx=wet*(exchange*water.flowX()+dx*drag);
        double fz=wet*(exchange*water.flowZ()+dz*drag);
        floodHits++;
        if(fx==0 && fz==0)return Vec3.ZERO;
        bodyHits++;
        return new Vec3(fx,0,fz);
    }

    /** Wind and lift are sampled at each constituent, giving a real moment arm. */
    private Vec3 bodyForce(ServerLevel l,Vec3 p,Vec3 velocity,double mass){
        Storm s=current;
        if(s==null || l.dimension()!=Level.OVERWORLD || s.draining())return Vec3.ZERO;
        double fx=0,fy=0,fz=0;
        double wet=displaced(Basin.column(s,p.x,p.z),p.y);
        double power=s.power(age);
        if(power>0 && wet<1 && Math.abs(p.y-s.y())<60){
            double t=age*.05,dx=s.x()+s.driftX(t)-p.x,dz=s.z()+s.driftZ(t)-p.z;
            double r=Math.max(1,Math.hypot(dx,dz)),radius=s.tornado()?38:s.radius();
            if(r<radius && Climate.ready(l,(int)Math.floor(p.x),(int)Math.floor(p.z)) &&
                    l.canSeeSky(BlockPos.containing(p).above())){
                double exposure=power*(1-r/radius)*(1-wet);
                if(s.tornado()){
                    double lift=Math.clamp((s.y()+28-p.y)/18.,0.,1.);
                    fx+=exposure*((dx*.094-dz*.149)/r-.17*velocity.x);
                    fz+=exposure*((dz*.094+dx*.149)/r-.17*velocity.z);
                    fy+=exposure*lift*Math.max(0,.148-.26*velocity.y);
                }else if(s.thunder() || s.kind()==5 || s.kind()==3){
                    double gust=exposure*(.026+.016*Math.sin(2*t+dz*.07));
                    fx+=gust*s.wind().x();fz+=gust*s.wind().z();
                }
                windHits++;
            }
        }
        if(fx==0 && fy==0 && fz==0)return Vec3.ZERO;
        bodyHits++;
        return new Vec3(fx,fy,fz);
    }

    private void affect(ServerLevel l,ServerPlayer p,Config cfg){
        boolean vortex=current!=null && current.tornado();
        if(vortex && cfg.disaster()>=2 && cfg.physics()>0 && current.power(age)*cfg.severity()/65.>=.45
                && age%(cfg.disaster()==3?3:7)==0){
            double x=current.x()+current.driftX(age*.05),z=current.z()+current.driftZ(age*.05);
            if(WindLoad.fracture(l,x,z,probes++,current.power(age)))fractures++;
        }
        // Player and piloted boat motion is client-authoritative. Handle server-side immersion here.
        if(Flow.wet(current,age,p)){
            p.resetFallDistance();
            FloatSafety.held(p);
            if(p.isOnFire())p.extinguishFire();
            floodHits++;
        }
        if(Flow.douse(current,age,p))rainHits++;
        boolean flood=current!=null && current.kind()==4;
        int radius=current==null?20+cfg.fluids()*8:current.compound()?56:current.radius();
        if(current==null && Math.abs(p.getY()-l.getSeaLevel())>radius)return;
        double x=current==null?p.getX():current.x()+(flood?0:current.driftX(age*.05));
        double z=current==null?p.getZ():current.z()+(flood?0:current.driftZ(age*.05));
        double minY=current==null?l.getSeaLevel()-2:current.y()-(flood&&!vortex?11:60);
        double maxY=current==null?l.getSeaLevel()+2:current.y()+(flood&&!vortex?current.rise()+2:60);
        var bounds=new AABB(x-radius,minY,z-radius,x+radius,maxY,z+radius);
        // This query is only for ambient wind, dousing and feedback. Entity fluid contact
        // and rigid body forces sample their own positions independently of this budget.
        if(flood){
            var f=current.basin().frame();
            bounds=bounds.minmax(new AABB(f.minX(),f.minY(),f.minZ(),f.maxX()+1,f.maxY()+1,f.maxZ()+1));
        }
        targets.clear();
        l.getEntities(EntityTypeTest.forClass(Entity.class),bounds,e->{
            if(!e.isAlive() || e.isPassenger() || e.isNoGravity())return false;
            if(e instanceof ItemEntity && cfg.fluids()>0 && Flow.atSea(e))return true;
            if(current==null || !(e instanceof Mob || e instanceof ItemEntity))return false;
            if(flood && !vortex && !e.isOnFire())return Flow.wet(current,age,e);
            return l.canSeeSky(e.blockPosition().above());
        },targets,112);
        for(Entity e:targets){
            if(Flow.douse(current,age,e))rainHits++;
            int flags=Flow.apply(e,current,age,wind,cfg.fluids());
            if((flags&Flow.WIND)!=0)windHits++;
            if((flags&Flow.FLOOD)!=0){floodHits++;FloatSafety.held(e);}
            if((flags&Flow.SWELL)!=0)waveHits++;
        }
        targets.clear();
    }
}
