package dynamics;
import java.util.*;
import java.nio.file.*;
import java.lang.reflect.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import dynamics.structure.Frame;
import dynamics.structure.Frame.Member;
import dynamics.structure.Frame.Point;
import static dynamics.BridgeTest.*;
import static dynamics.Dynamics.solver;

/** Reduces real QA snapshot names to a simulated server adapter for event replay. */
public class PortTest {
    record View(Vec3 player,long duration){}
    static Map<Integer,View> views=new HashMap<>();
    static int tick;
    static void updateView(int offset){
        var v=views.get(tick+offset);
        if(v!=null){world.player=v.player;world.duration=v.duration;}
    }
    record House(int x,int front,int width,int depth) {
        boolean inside(BlockPos p) { return Math.abs(x-p.x())<=width+1 && p.z()>=front-1 && p.z()<=front+depth+1; }
        boolean wall(BlockPos p) {
            return Math.abs(x-p.x())<=width && p.z()>=front && p.z()<=front+depth
                && (Math.abs(x-p.x())==width || p.z()==front || p.z()==front+depth);
        }
        String title() { return (520+x)+"/"+(front-2440); }
    }
    static final List<House> houses=List.of(new House(-12,-1,4,6),new House(12,-1,3,6),new House(-13,14,3,6),
        new House(0,15,4,8),new House(12,14,3,8));
    static BlockPos pos(String[] f){return at(Integer.parseInt(f[0]),Integer.parseInt(f[1]),Integer.parseInt(f[2]));}
    static boolean roof(BlockState b){String s=b.getBlock().id();return s.endsWith("_stairs")||s.equals("deepslate_tiles");}
    static int[] transfer(Map<BlockPos,BlockState> removed,Map<BlockPos,BlockState> context)throws Exception{
        reset();updateView(0);world.m.putAll(context);removed.keySet().forEach(world.m::remove);
        var center=net.minecraft.world.phys.Vec3.atCenterOf(removed.keySet().iterator().next());
        var event=new Budget(world,center,64,true);event.hydraulic=true;
        event.scan();check(solver.check(event,removed),"queued");
        int ticks=0;
        while(solver.size()>0&&ticks++<12){updateView(ticks);step();}
        check(solver.size()==0&&Dynamics.active()<=64,"bounded transfer");
        int stairs=0;
        for(var e:context.entrySet())if(!removed.containsKey(e.getKey())&&!world.m.containsKey(e.getKey())&&roof(e.getValue()))stairs++;
        return new int[]{Dynamics.active(),stairs,ticks,Budget.peakScanned};
    }
    static Object field(Object x,String n)throws Exception {
        Field f=x.getClass().getDeclaredField(n);f.setAccessible(true);return f.get(x);
    }
    @SuppressWarnings("unchecked")
    static int[] measure(Map<BlockPos,BlockState> removed,Map<BlockPos,BlockState> context,String label)throws Exception {
        reset();updateView(0);world.m.putAll(context);removed.keySet().forEach(world.m::remove);
        if(removed.isEmpty())throw new AssertionError("empty");
        var p=removed.keySet().iterator().next();
        var b=budget(p);solver.check(b,removed);
        var job=((Deque<?>)field(solver,"checks")).removeFirst();
        var type=Class.forName("dynamics.Solver$Survey");
        var constructor=type.getDeclaredConstructors()[0];constructor.setAccessible(true);
        Object survey=constructor.newInstance(job);
        var method=type.getDeclaredMethod("collect");method.setAccessible(true);
        boolean collected=(boolean)method.invoke(survey);
        var before=(Map<Point,Member>)field(survey,"prior");
        var after=(Map<Point,Member>)field(survey,"current");
        var bearings=(Map<Point,Double>)field(survey,"bearings");
        var seen=(Set<BlockPos>)field(survey,"seen");
        int covered=0,released=0,releasedRoof=0;
        for(var q:seen)if(roof(context.get(q)))covered++;
        if(label.contains("single post")) {
            var h=houses.stream().filter(a->a.inside(p)).findFirst().orElseThrow();
            System.out.println("  missed "+context.entrySet().stream().filter(e->h.inside(e.getKey())&&roof(e.getValue())&&!seen.contains(e.getKey())).map(e->e.getKey().toString()).toList());
        }
        Frame.Result result=null;
        if(collected) {
            result=Frame.solve(before,after,bearings,384);
            for(var frag:result.fragments())for(var q:frag.cells()){
                released++;
                if(roof(context.get(at(q.x(),q.y(),q.z()))))releasedRoof++;
            }
        }
        boolean limited=Budget.totalLimited>0 || result!=null && result.limited();
        if(tick>0 && limited)System.out.printf(Locale.ROOT,"Observed geometry limited t=%d p=%s range=%.2f outside=%d seen=%d reads=%d%n",
                tick,p,Math.sqrt(world.player.distanceToSqr(b.origin)),world.outside,seen.size(),world.reads);
        if(!label.isBlank())System.out.printf(Locale.ROOT,"%-25s lost=%2d seen=%3d reads=%4d roof=%3d ok=%-5s limited=%-5s fractures=%3d loose=%3d looseRoof=%3d%n",
                label,removed.size(),seen.size(),world.reads,covered,collected,limited,
                result==null?0:result.fractures(),released,releasedRoof);
        return new int[]{1,seen.size(),world.reads,covered,collected?1:0,limited?1:0,released,releasedRoof};
    }
    static void studies(Map<BlockPos,BlockState> initial) throws Exception {
        for(var h:houses){
            int roof=(int)initial.entrySet().stream().filter(e->h.inside(e.getKey()) && roof(e.getValue())).count();
            System.out.println("House "+h.title()+" roof blocks="+roof);
            for(int stage=0;stage<=3;stage++){
                var lost=new LinkedHashMap<BlockPos,BlockState>();
                for(var e:initial.entrySet()){
                    var q=e.getKey();
                    if(!h.wall(q)||q.y()!=1||!Solver.material(e.getValue()))continue;
                    boolean corner=Math.abs(q.x()-h.x)==h.width;
                    if(stage==0&&(!corner||q.z()!=h.front||q.x()>h.x))continue;
                    if(stage==1&&(!corner||q.z()!=h.front&&q.z()!=h.front+h.depth))continue;
                    if(stage==2&&q.z()>h.front+2)continue;
                    lost.put(q,e.getValue());
                }
                var stats=measure(lost,initial,"  "+List.of("single post","four posts","front and returns","all lower walls").get(stage));
                check(stats[3]==roof&&stats[4]==1&&stats[5]==0,"incomplete roof coverage "+h.title());
                check(stage<2?stats[6]==0:stats[7]>0,"unexpected local stability "+h.title());
                if(stage==2){
                    var moved=transfer(lost,initial);
                    System.out.println("  staged geometric gap [admitted,roof,ticks,peakReads] "+Arrays.toString(moved));
                }
            }
        }
    }
    static void linked(Map<BlockPos,BlockState> initial)throws Exception{
        var h=houses.get(2);
        for(int y:new int[]{0,3}){
            var linked=new LinkedHashMap<>(initial);
            for(int x=-9;x<=-5;x++)linked.put(at(x,y,14),state(WOOD));
            linked.put(at(-5,y,15),state(WOOD));
            var corner=at(-16,1,14);
            var one=measure(Map.of(corner,linked.get(corner)),linked,"joined y="+y+" single pier");
            check(one[4]==1 && one[6]==0,"linked single support");
            var damaged=new LinkedHashMap<BlockPos,BlockState>();
            for(var e:initial.entrySet()){
                var p=e.getKey();
                if(h.wall(p)&&p.y()==1&&p.z()<=h.front+2&&Solver.material(e.getValue()))damaged.put(p,e.getValue());
            }
            var gap=measure(damaged,linked,"joined y="+y+" wall gap");
            check(gap[4]==1 && gap[3]==86 && gap[7]>0,"linked fracture spread to unrelated roof");
        }
    }
    public static void main(String[] args)throws Exception{
        var dir=Path.of(args[0]);
        var initial=new LinkedHashMap<BlockPos,BlockState>();
        for(String line:Files.readAllLines(dir.resolve("port-baseline.csv"))){
            String[] f=line.split(","); initial.put(pos(f),state(f[3]));
        }
        System.out.printf("Offline geometry, real COAST snapshot. Structural stairs=%s%n",Solver.material(state("deepslate_tile_stairs")));
        studies(initial);
        linked(initial);
        for(String line:Files.readAllLines(dir.resolve("port-view.csv"))){
            String[] f=line.split(",");
            views.put(Integer.parseInt(f[0]),new View(new Vec3(Double.parseDouble(f[1]),Double.parseDouble(f[2]),Double.parseDouble(f[3])),Long.parseLong(f[4])));
        }
        var actual=new LinkedHashMap<>(initial);
        var totals=new LinkedHashMap<House,int[]>();
        for(String line:Files.readAllLines(dir.resolve("port-changes.csv"))){
            String[] f=line.split(",");var p=pos(f);
            var h=houses.stream().filter(a->a.inside(p)).findFirst().orElse(null);
            var old=actual.get(p);
            if(h!=null && old!=null && p.y()>=-1 && f[3].equals("air") &&
                    (Solver.material(old) || f[5].equals("UNDERFOOT"))){
                tick=0;
                var stats=measure(Map.of(p,old),actual,"");
                check(stats[5]==0,"limit hit on observed state");
                tick=Integer.parseInt(f[4]);
                stats=measure(Map.of(p,old),actual,"");
                if(world.outside>0)check(stats[6]==0,"unsafe release beyond player radius");
                if(stats[6]>0){
                    var moved=transfer(Map.of(p,old),actual);
                    System.out.println("Hypothetical single-position trigger observed="+f[4]+" house="+h.title()+
                        " pos="+p+" proposed="+stats[6]+" proposedRoof="+stats[7]+" [admitted,roof,ticks,peakReads] "+Arrays.toString(moved));
                }
                int[] acc=totals.computeIfAbsent(h,k->new int[8]);
                for(int i=0;i<8;i++)acc[i]=i>=1 && i<=3?Math.max(acc[i],stats[i]):acc[i]+stats[i];
            }
            if(f[3].equals("air"))actual.remove(p);else actual.put(p,state(f[3]));
        }
        System.out.println("Observed geometry, per changed position. Stats=probes,max-seen,max-reads,max-roof,collected,limited,loose-sum,loose-roof-sum");
        totals.forEach((h,v)->System.out.println(h.title()+" "+Arrays.toString(v)));
        System.out.println("PASS port checks="+assertions+" simulated. Changes are observed out of phase across 20 ticks.");
    }
}
