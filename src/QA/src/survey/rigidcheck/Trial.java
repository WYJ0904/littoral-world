package survey.rigidcheck;

import dynamics.Dynamics;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.*;
import static survey.RigidChecks.log;

/** One end-to-end run in the current disposable world. Tick on the integrated server only. */
public final class Trial {
    private enum Stage { BUILD, HOLD, CHARGES, MINE, EXTEND, FUSE, MONITOR }
    private final String name;
    private final ServerPlayer player;
    private final ServerLevel world;
    private final Builder builder;
    private final BlockPos base;
    private final Queue<Plans.Cell> build=new ArrayDeque<>();
    private final Map<BlockPos,Block> source=new LinkedHashMap<>();
    private final Set<String> errors=new LinkedHashSet<>();
    private final long start, previousLaunch;
    private final boolean oldGriefing, decay, house, chain, tower;
    private final Queue<BlockPos> charges=new ArrayDeque<>();
    private final Map<Integer,PrimedTnt> primed=new LinkedHashMap<>();
    private final Map<Integer,Integer> remaining=new HashMap<>();
    private final Set<Integer> detonated=new HashSet<>();
    private volatile int publishedFuse=-1;
    private volatile boolean collapseReady;
    private RuntimeException observationFailure;
    private Stage stage=Stage.BUILD;
    private int age, stable, span=4, fuse, fuseStart, fuseSamples;
    private double swell;
    private long tick;
    private boolean changedRule;
    private Entity explosive;
    private Trace trace;
    private Ledger ledger;

    public static boolean idle(ServerLevel world) {
        return Dynamics.active()==0 && Dynamics.pending()==0 && world.getServer().getAverageTickTimeNanos()<65_000_000;
    }

    public Trial(ServerPlayer p,String name,Trial existing) {
        this.player=p; this.name=name; this.world=p.level();
        builder=new Builder(player);
        start=tick=world.getGameTime();
        previousLaunch=Dynamics.totalCreated();
        oldGriefing=world.getGameRules().get(GameRules.MOB_GRIEFING);
        chain=name.equals("blast");
        tower=name.equals("tower");
        house=name.equals("safe") || name.equals("creeper") || name.equals("tnt") || chain;
        decay=house && !name.equals("safe") && world.getGameRules().get(
            name.equals("tnt") || chain ? GameRules.TNT_EXPLOSION_DROP_DECAY : GameRules.MOB_EXPLOSION_DROP_DECAY);
        if (existing==null) {
            base=Site.prepare(player,house || tower,chain,name.equals("iron"));
            build.addAll(Plans.build(name));
        } else {
            base=existing.base;
            source.putAll(existing.source);
        }
        watch();
        log(name+" BEGIN t="+start+" site="+base+" plan="+build.size()+" reused="+source.size()+" decay="+decay);
    }

    public void restore() {
        if (changedRule) {
            world.getGameRules().set(GameRules.MOB_GRIEFING,oldGriefing,world.getServer());
            changedRule=false;
            log(name+" restored mobGriefing="+world.getGameRules().get(GameRules.MOB_GRIEFING));
        }
        builder.restore();
    }

    public boolean passed() { return errors.isEmpty(); }
    public int firstFuse() { return publishedFuse; }
    public boolean collapseReady() { return collapseReady; }

    public void discarded(ServerLevel level,ItemEntity item) {
        if (level==world && chain && stage==Stage.FUSE && ledger!=null) ledger.discarded(item);
    }

    public void endLevel(ServerLevel level) {
        if (level!=world || stage!=Stage.FUSE || observationFailure!=null) return;
        try { observeDetonations(); }
        catch (RuntimeException ex) { observationFailure=ex; }
    }

    private void observeDetonations() {
        var points=new ArrayList<Vec3>();
        if (explosive instanceof Creeper) {
            if (explosive.isRemoved() && detonated.add(explosive.getId())) points.add(explosive.position());
        } else {
            for (var bomb:primed.values()) {
                int id=bomb.getId();
                if (detonated.contains(id)) continue;
                int previous=remaining.get(id);
                if (!bomb.isRemoved()) {
                    if (bomb.getFuse()!=previous-1) errors.add("fuse-gap");
                    remaining.put(id,bomb.getFuse());
                    continue;
                }
                if (previous!=1 || bomb.getFuse()!=0) errors.add("early-removal");
                points.add(new Vec3(bomb.getX(),bomb.getY(.0625),bomb.getZ()));
                detonated.add(id);
                if (chain) log(name+" DETONATION t="+world.getGameTime()+" id="+id+" center="+points.getLast());
            }
        }
        if (points.isEmpty()) return;
        trace.beforeContacts(points);
        if (chain) {
            ledger.chainWave(points,trace.held(),trace.dissipated(),decay,errors);
            for (var bomb:world.getEntitiesOfClass(PrimedTnt.class,new AABB(base).inflate(12))) {
                if (primed.putIfAbsent(bomb.getId(),bomb)!=null) continue;
                remaining.put(bomb.getId(),bomb.getFuse());
                if (bomb.getFuse()<=0 || bomb.getFuse()>=fuseStart) errors.add("not-a-chain-fuse");
                log(name+" CHAIN t="+world.getGameTime()+" id="+bomb.getId()+" location="+bomb.position()
                    +" fuse="+bomb.getFuse()+" ownerPlayer="+(bomb.getOwner()==player));
            }
        }
    }

    private void watch() {
        var focus=Vec3.atCenterOf(base.above(tower?5:house?3:2));
        builder.face(house || tower ? base.offset(-5,0,-12) : base.offset(0,0,-8),focus);
    }

    private void enter(Stage next) { stage=next; age=stable=0; }

    public boolean tick() {
        if (observationFailure!=null) throw observationFailure;
        if (player.level()!=world) throw new IllegalStateException("dimension changed");
        long now=world.getGameTime();
        if (now!=start && now!=tick+1) errors.add("server-tick-gap");
        tick=now;
        if (tick-start>1300) throw new IllegalStateException("trial timeout "+stage);
        age++;
        if (trace!=null) trace.observe();
        switch (stage) {
            case BUILD -> {
                // One ordinary placement per server tick. No direct structural write and no phasing past the queue.
                if (Dynamics.totalCreated()!=previousLaunch) throw new IllegalStateException("failed during assembly "+build.size());
                if (!build.isEmpty()) {
                    var c=build.remove();
                    var block=switch(c.material()) {
                        case IRON -> Blocks.IRON_BLOCK;
                        case PLANKS -> Blocks.SPRUCE_PLANKS;
                        case TIMBER -> Blocks.STRIPPED_OAK_LOG;
                        case MASONRY -> Blocks.STONE_BRICKS;
                        case GLASS -> Blocks.GLASS;
                    };
                    var target=base.offset(c.x(),c.y(),c.z());
                    builder.place(target,block);
                    source.put(target,block);
                    return false;
                }
                if (name.equals("iron")) builder.place(base.east(2),Blocks.STONE_SLAB);
                watch();
                enter(Stage.HOLD);
            }
            case HOLD -> {
                if (!idle(world)) { stable=0; collapseReady=false; return false; }
                if (stable==0 && (name.equals("stress") || tower)) {
                    collapseReady=true;
                    log(name+" COLLAPSE_READY t="+tick+" source="+source.size());
                }
                if (++stable<12) return false;
                if (Dynamics.totalCreated()!=previousLaunch || damaged()!=0)
                    throw new IllegalStateException("unstable before trigger "+damaged());
                ledger=new Ledger(player,base);
                trace=new Trace(world,name,source,ledger,errors);
                log(name+" STABLE t="+tick+" source="+source.size()+" "+builder.stats());
                if (chain) {
                    var first=base.offset(-2,1,-2);
                    charges.addAll(List.of(first.east(),first.south(),first.east().north()));
                    enter(Stage.CHARGES);
                } else if (house) ignite();
                else if (name.equals("overload")) enter(Stage.EXTEND);
                else {
                    var support=tower ? base.above(4) : base.offset(name.equals("braced")?2:-2,2,name.equals("stress")?-2:0);
                    builder.face(tower ? base.north(3) : support.below(2).north(3),Vec3.atCenterOf(support));
                    builder.startBreak(support);
                    enter(Stage.MINE);
                }
            }
            case CHARGES -> {
                if (!charges.isEmpty()) builder.place(charges.remove(),Blocks.TNT);
                else ignite();
            }
            case MINE -> {
                if (builder.mined()) {
                    collapseReady=false;
                    watch();
                    enter(Stage.MONITOR);
                }
            }
            case EXTEND -> {
                if (trace.launched()>0 || span>=8 && age>=12) {
                    log(name+" releaseAtSpan="+span+" t="+tick);
                    enter(Stage.MONITOR);
                } else if ((span==4 || age>=8) && span<8 && idle(world)) {
                    var target=base.offset(++span-2,3,0);
                    builder.place(target,Blocks.IRON_BLOCK);
                    ledger.extraIron();
                    source.put(target,Blocks.IRON_BLOCK);
                    watch();
                    age=0;
                    log(name+" extended t="+tick+" span="+span);
                }
            }
            case FUSE -> {
                if (chain && primed.values().stream().anyMatch(b -> !b.isRemoved() && b.getFuse()==1)) ledger.startWave();
                if (!explosive.isRemoved()) {
                    if (explosive instanceof PrimedTnt bomb) {
                        if (bomb.getFuse()>=fuse) errors.add("unchanged-fuse");
                        fuse=bomb.getFuse();
                        publishedFuse=fuse;
                        if (fuse==19) log(name+" PERF_READY t="+tick+" fuse="+fuse+" charges="+(chain?4:1));
                    } else if (explosive instanceof Creeper mob) {
                        if (!mob.isIgnited()) errors.add("lost-ignition");
                        swell=Math.max(swell,mob.getSwelling(1));
                    }
                    fuseSamples++;
                    if (age>140) throw new IllegalStateException("explosive failed to detonate");
                    return false;
                }
                publishedFuse=-1;
                if (fuseSamples<10 || (explosive instanceof PrimedTnt ? fuse>1 : swell<.85))
                    errors.add("incomplete-fuse");
                if (chain) {
                    if (primed.size()!=detonated.size() && age<155) return false;
                    if (primed.size()!=4 || detonated.size()!=4) errors.add("chain-incomplete");
                } else ledger.blast(trace.held(),trace.dissipated(),damaged(),decay,errors);
                log(name+" FUSE_END t="+tick+" at="+explosive.position()+" tracked="+fuseSamples+" lastFuse="+fuse
                    +" detonated="+detonated.size()
                    +" swell="+swell+" sourceChanges="+damaged()+" removal="+explosive.getRemovalReason());
                enter(Stage.MONITOR);
            }
            case MONITOR -> {
                if (Dynamics.active()==0 && Dynamics.pending()==0 && Dynamics.moving()==0) stable++;
                else stable=0;
                if (age<18 || stable<8 && age<650) return false;
                int changed=damaged();
                if (name.equals("safe") && changed!=0 || name.equals("braced") && changed!=1) errors.add("protected-frame");
                if (name.equals("iron") && !world.getBlockState(base.east(2)).is(Blocks.STONE_SLAB)) errors.add("slab-overwritten");
                if (name.equals("overload") && span<6) errors.add("premature-overload");
                String findings=trace.finish();
                String balance=ledger.finish(decay,errors);
                log(name+" "+(passed()?"PASS":"FAIL")+" t="+start+".."+tick+" source="+source.size()
                    +" changed="+changed+" "+findings+" "+balance+" errors="+errors);
                return true;
            }
        }
        return false;
    }

    private int damaged() {
        int n=0;
        for (var e:source.entrySet()) if (!world.getBlockState(e.getKey()).is(e.getValue())) n++;
        return n;
    }

    private void ignite() {
        var pos=base.offset(-2,1,-2);
        if (name.equals("tnt") || chain) {
            var bomb=builder.lightTnt(pos);
            explosive=bomb;
            fuse=fuseStart=publishedFuse=bomb.getFuse();
            primed.put(bomb.getId(),bomb);
            remaining.put(bomb.getId(),fuse);
        } else {
            changedRule=true;
            world.getGameRules().set(GameRules.MOB_GRIEFING,name.equals("creeper"),world.getServer());
            explosive=builder.lightCreeper(pos);
        }
        watch();
        if (player.distanceTo(explosive)<9) throw new IllegalStateException("observer too close");
        log(name+" IGNITED t="+tick+" at="+explosive.position()+" entity="+explosive.getType()+" id="+explosive.getId()
            +" fuse="+fuse+" mobGriefing="+world.getGameRules().get(GameRules.MOB_GRIEFING));
        enter(Stage.FUSE);
    }
}
