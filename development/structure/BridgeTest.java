package dynamics;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import littoral.Config;
import static dynamics.Dynamics.*;

public final class BridgeTest {
    static int assertions;
    static ServerLevel world;
    static final String WOOD="oak_planks",IRON="iron_block",ROCK="stone";
    static final Map<String,BlockState> states=new HashMap<>();
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);assertions++;}
    static void reset(){
        world=new ServerLevel();
        solver.clear(); accept=true; lastSpin=Vec3.ZERO;
        Budget.limits=Budget.Limits.parse(new Properties());Budget.clear();
        BlastTransfer.collapsed=0; Config.cfg=new Config(2);
    }
    static BlockPos at(int x,int y,int z){return new BlockPos(x,y,z);}
    static BlockState state(String id){return states.computeIfAbsent(id,k->new BlockState(k.endsWith("_stairs") ? new StairBlock(k):new Block(k)));}
    static void put(BlockPos p,String kind){world.m.put(p,state(kind));}
    static void column(int x,int count,String kind){
        put(at(x,-1,0),ROCK);
        for(int i=0;i<count;i++)put(at(x,i,0),kind);
    }
    static Budget budget(BlockPos p){return new Budget(world,Vec3.atCenterOf(p));}
    static void step(){
        solver.tick(); Budget.publish();
        check(Budget.scannedLast<=Budget.limits.tickScans(),"scan budget");
        check(Budget.createdLast<=16,"rate budget");
    }
    static void remove(BlockPos p){check(solver.check(budget(p),Map.of(p,world.m.remove(p))),"not queued");}
    static void tower(){
        reset();column(0,4,IRON);
        for(int i=1;i<=6;i++){
            var p=at(i,3,0);
            put(p,IRON);
            check(solver.placed(budget(p),p,state(IRON)),"not placed");
            check(!solver.placed(budget(p),p,state(IRON)),"duplicate");
            step();
            if(i<=5)check(active()==0,"premature cantilever break at "+i);
        }
        check(active()>=6 && lastSpin.z<0,"cantilever not rotating");
        System.out.printf("Placed iron arm reached 5, failed on 6. Admitted=%d spinZ=%.6f%n",active(),lastSpin.z);
        reset();column(0,4,IRON);column(4,4,IRON);
        for(int x=1;x<4;x++)put(at(x,3,0),IRON);
        remove(at(0,2,0));step();
        check(active()==0,"braced bridge fell");
        remove(at(4,2,0));step();
        check(active()==5,"last support not lost");
        reset();column(0,6,WOOD);remove(at(0,-1,0));step();
        check(active()==6,"missing non-material foundation");
        reset();column(0,6,WOOD);remove(at(0,0,0));put(at(0,0,0),IRON);step();
        check(active()==0,"replacement ignored");
        reset();column(0,6,WOOD);remove(at(0,0,0));accept=false;step();
        check(active()==0 && world.m.size()==6,"rejected transfer lost a source");
        System.out.println("Two piers, last pier, terrain footing, repair and refused admission passed");
    }
    static void protection(){
        for(String name:List.of("oak_log","calcite","infested_stone_bricks")){
            reset();column(0,7,name);remove(at(0,0,0));step();check(active()==0,"natural material "+name);
        }
        reset();
        for(String forbidden:List.of("stone","dirt","chest","oak_slab","wet_oak_stairs","gravel","infested_cracked_stone_bricks","water"))
            check(!Solver.material(state(forbidden)),"illegal material "+forbidden);
        check(Solver.material(state("oak_stairs")) && Material.of(state("oak_stairs")).mass()==.75,"oak roof");
        check(Solver.material(state("deepslate_tile_stairs")) && Material.of(state("deepslate_tile_stairs")).mass()==1.875,"tiled roof");
        column(0,6,WOOD);remove(at(0,0,0));world.missing.add(at(1,3,0));step();
        check(active()==0 && world.m.size()==6,"unloaded boundary traversed");
        reset();column(47,4,IRON);remove(at(47,0,0));put(at(48,3,0),IRON);step();
        check(active()==0,"distant transfer");
        reset();column(0,30,WOOD);remove(at(0,0,0));step();
        check(active()==0 && Budget.totalLimited>0,"chain distance");
        reset();column(0,2,IRON);
        for(int x=-10;x<10;x++)for(int z=-10;z<10;z++)put(at(x,2,z),WOOD);
        remove(at(0,1,0));step();
        check(active()==0 && Budget.totalLimited>0,"oversized isolated slab falsely anchored");
        reset();column(0,6,WOOD);
        for(int i=0;i<12;i++)check(solver.check(budget(at(0,0,0)),Map.of(at(0,0,0),state(WOOD))),"early queue cap");
        check(!solver.check(budget(at(0,0,0)),Map.of(at(0,0,0),state(WOOD))) && solver.size()==12,"queue overflow");
        reset();column(0,6,WOOD);var props=new Properties();props.setProperty("maxScanPerTick","8");
        Budget.limits=Budget.Limits.parse(props);remove(at(0,0,0));step();
        check(active()==0 && Budget.totalLimited>0,"under-budget incomplete survey acted");
        System.out.println("Tree, calcite, restricted materials, unload, distance, chain, queue and read safeguards passed");
    }
    static void continuations(){
        reset();column(0,22,WOOD);var p=at(0,0,0);
        var b=budget(p);b.blast=true;b.scan();
        solver.check(b,Map.of(p,world.m.remove(p)));step();
        check(active()==0 && solver.size()==1,"busy tick should defer");
        step();check(active()==16 && solver.size()==1 && BlastTransfer.collapsed==16,"wrong first batch");
        put(at(0,16,0),ROCK);step();
        check(active()==16 && solver.size()==0,"new support ignored");
        reset();column(0,22,WOOD);remove(p);step();step();
        check(active()==21 && solver.size()==0,"incomplete unbraced continuation");
        reset();column(0,22,WOOD);
        var flood=new Budget(world,Vec3.atCenterOf(p),16,true);
        solver.check(flood,Map.of(p,world.m.remove(p)));step();step();
        check(active()==16 && solver.size()==0 && Budget.totalLimited>0,"event limit");
        reset();column(0,10,WOOD);
        solver.check(new Budget(world,Vec3.atCenterOf(p),16,true),Map.of(p,world.m.remove(p)));
        solver.cancelDisasters();step();check(active()==0 && solver.size()==0,"disarm");
        for(String replacement:List.of("water","wet_oak_stairs",WOOD,IRON)){
            reset();column(0,7,WOOD);var hydraulic=new Budget(world,Vec3.atCenterOf(p),16,true);
            hydraulic.hydraulic=true;
            solver.check(hydraulic,Map.of(p,world.m.remove(p)));
            put(p,replacement);step();
            check(active()==(replacement.equals("water")?6:0),"hydraulic replacement "+replacement);
        }
        reset();column(0,7,WOOD);remove(p);put(p,"water");step();
        check(active()==0,"water-only exception leaked to player event");
        reset();column(0,7,WOOD);var dry=new Budget(world,Vec3.atCenterOf(p),16,true);dry.hydraulic=true;
        world.m.remove(p);solver.check(dry,Map.of(p,state("wet_oak_stairs")));step();
        check(active()==0,"wet original incorrectly transferred");
        reset();column(0,7,WOOD);var hazard=new Budget(world,Vec3.atCenterOf(p),16,true);hazard.hydraulic=true;
        put(at(1,3,0),"chest");solver.check(hazard,Map.of(p,world.m.remove(p)));step();
        check(active()==0 && world.m.get(at(1,3,0))==state("chest"),"protected container exposed");
        System.out.println("Actual admission counter, busy tick, staged collapse, repair, flood cap and cancellation passed");
    }
    static void wind(){
        for(int mode=0;mode<=3;mode++) {
            reset(); Config.cfg=new Config(mode);column(0,6,WOOD);
            boolean triggered=WindLoad.fracture(world,.5,.5,0);
            check(triggered==(mode>=2),"mode "+mode);
            if(mode<2)check(world.reads==0,"disabled probe read");
            else check(active()>0,"wind did not transfer");
        }
        reset();column(0,6,WOOD);check(!WindLoad.fracture(world,.5,.5,0,.2),"low wind");
        reset();column(0,6,IRON);check(!WindLoad.fracture(world,.5,.5,0,1),"iron failed");
        reset();column(0,4,WOOD);check(!WindLoad.fracture(world,.5,.5,0,1),"ordinary short post");
        Config.cfg=new Config(3);check(WindLoad.fracture(world,.5,.5,0,1),"extreme short post");
        reset();var gust=new WindLoad.Gust(.5,.5,1.55,12);
        var p=at(2,1,0);var upstream=new HashMap<BlockPos,BlockState>();
        upstream.put(p.east(),world.air);upstream.put(p.south(),world.air);
        var exposed=gust.pressure(p,upstream);
        check(exposed.x<0 && exposed.z<0,"wrong circulation");
        upstream.put(p.east(),state(IRON));upstream.put(p.south(),state(IRON));
        var inside=gust.pressure(p,upstream);
        check(inside.x==0 && inside.z==0,"shielded pressure");
        System.out.println("Wind modes, pressure, vortex direction, obstruction and iron control passed");
    }
    static void house(){
        for(double r:new double[]{1.4,1.8,2.2,2.6,3,3.4}){
            reset();var plan=survey.rigidcheck.PlanBridge.house();
            for(var e:plan.entrySet()){
                var p=e.getKey(); put(p,e.getValue()); if(p.y()==0)put(p.below(),ROCK);
                solver.placed(budget(p),p,state(e.getValue()));step();
                check(active()==0,"early release after "+p);
            }
            var lost=new LinkedHashMap<BlockPos,BlockState>();
            for(var p:plan.keySet())if(Math.pow(p.x()+2,2)+Math.pow(p.y()-.5,2)+Math.pow(p.z()+2,2)<r*r)
                lost.put(p,world.m.remove(p));
            var event=budget(at(-2,0,-2));event.blast=true;
            check(solver.check(event,lost),"reject blast");
            int tick=0;
            while(solver.size()>0 && tick++<20)step();
            check(solver.size()==0 && active()<=96 && BlastTransfer.collapsed==active(),"unbounded event");
            check(lost.size()<=10 ? active()==0 : active()>0,"house damage not localized");
            if(lost.size()==38) check(active()==96 && Budget.totalLimited>0,"event cap not exercised");
            System.out.printf(Locale.ROOT,"Mock house %d, lost=%2d, admitted=%2d, ticks=%d, peakReads=%d, limited=%d%n",
                    plan.size(),lost.size(),active(),tick,Budget.peakScanned,Budget.totalLimited);
        }
    }
    public static void main(String[] args){
        System.out.println("OFFLINE. Production Solver, WindLoad, Frame, Budget and Material. Synthetic level and transfer.");
        tower();protection();continuations();wind();house();
        System.out.println("PASS assertions="+assertions);
    }
}
