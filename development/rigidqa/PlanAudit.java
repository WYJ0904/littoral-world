package survey.rigidcheck;
import dynamics.structure.Frame;
import dynamics.structure.Frame.*;
import java.util.*;

/** No Minecraft imports. Predict assembly weaknesses without substituting predictions for gameplay. */
public final class PlanAudit {
    static int checked;
    static void require(boolean value,String detail) {
        checked++;
        if (!value) throw new AssertionError(detail);
    }
    static Member member(Plans.Cell c) {
        boolean fixed = c.y()==0;
        return switch(c.material()) {
            case PLANKS, TIMBER -> new Member(1,.8,fixed,0,0);
            case GLASS -> new Member(.95,.25,fixed,0,0);
            case IRON -> new Member(7.8,2.5,fixed,0,0);
            case MASONRY -> new Member(2.5,1.2,fixed,0,0);
        };
    }

    static int verify(Result result,Map<Point,Member> after,int capacity) {
        var seen=new HashSet<Point>();
        for (var f:result.fragments()) {
            require(f.cells().size()<=16 && !f.cells().isEmpty(),"invalid group size");
            require(Double.isFinite(f.vx()+f.vy()+f.vz()+f.wx()+f.wy()+f.wz()),"nonfinite launch");
            var connected=new HashSet<Point>();
            for (var p:f.cells()) {
                require(after.containsKey(p) && seen.add(p),"released removed or duplicate part "+p);
                require(connected.isEmpty() || connected.stream().anyMatch(o ->
                    Math.abs(o.x()-p.x())+Math.abs(o.y()-p.y())+Math.abs(o.z()-p.z())==1),"disconnected group "+p);
                connected.add(p);
            }
        }
        require(seen.size()<=capacity,"launch cap");
        return seen.size();
    }

    static void signedBeamTests() {
        var random=new Random(1530127);
        for (int n=0;n<64;n++) {
            int baseX=random.nextInt(-300000,300000),baseZ=random.nextInt(-300000,300000);
            int dx=n%4==0?1:n%4==1?-1:0,dz=n%4==2?1:n%4==3?-1:0;
            var entries=new ArrayList<>(Plans.build("iron"));
            if (n%2==1) Collections.shuffle(entries,random);
            var initial=new LinkedHashMap<Point,Member>();
            for (var c:entries) initial.put(new Point(baseX+dx*c.x(),c.y(),baseZ+dz*c.x()),member(c));
            var after=new LinkedHashMap<>(initial);
            after.remove(new Point(baseX-2*dx,2,baseZ-2*dz));
            var result=Frame.solve(initial,after,16);
            require(verify(result,after,16)==5 && result.fragments().size()==1,"nonrigid beam");
            var f=result.fragments().getFirst();
            require(f.vy()<0 && f.wz()*dx-f.wx()*dz<-.001,"tip not turning downward "+f);
        }
    }

    static void replay(Map<Point,Member> prior,Map<Point,Member> now,int capacity) {
        var current=new LinkedHashMap<>(now);
        List<Integer> waves=new ArrayList<>();
        int total=0;
        for (int i=0; i<12 && total<96; ++i) {
            int limit=Math.min(capacity,96-total);
            var result=Frame.solve(prior,current,limit);
            int count=verify(result,current,limit);
            for (var f:result.fragments()) for (var p:f.cells()) current.remove(p);
            total+=count;
            waves.add(count);
            if (!result.remaining() || count==0) break;
        }
        System.out.println("no-landings capacity="+capacity+" releaseWaves="+waves+" total="+total);
        require(total<=96 && now.size()-current.size()==total,"invalid replay total");
    }
    public static void main(String[] args) {
        signedBeamTests();
        for (var name:List.of("iron","braced","overload","stress","tnt")) {
            var steps=Plans.build(name);
            var cells=new LinkedHashMap<Point,Member>();
            int losses=0;
            for (var c:steps) {
                var before=new LinkedHashMap<>(cells);
                if (cells.put(new Point(c.x(),c.y(),c.z()),member(c))!=null) throw new AssertionError("duplicate "+c);
                var r=Frame.solve(before,cells,16);
                if (!r.fragments().isEmpty()) {
                    if (losses++<4) System.out.println(name+" premature release after "+c+" "+r.fragments().size());
                }
            }
            System.out.println(name+" size="+cells.size()+" premature="+losses+" final="+Frame.solve(cells,cells,16).peak());
            require(losses==0,"premature collapse "+name);
            if (name.equals("overload")) {
                for (int x=3; x<=6; x++) {
                    var before=new LinkedHashMap<>(cells);
                    cells.put(new Point(x,3,0), new Member(7.8,2.5,false,0,0));
                    var result=Frame.solve(before,cells,16);
                    int n=verify(result,cells,16);
                    require(x==3?n==0:n>0,"overload at wrong length");
                    System.out.println("span="+(x+2)+" released="+n);
                    if (n>0) break;
                }
            } else if (name.equals("tnt")) {
                for (double radius : new double[]{1.4,1.8,2.2,2.6,3,3.4}) {
                    var after=new LinkedHashMap<>(cells);
                    after.keySet().removeIf(p->Math.pow(p.x()+2,2)+Math.pow(p.y()-.5,2)+Math.pow(p.z()+2,2)<radius*radius);
                    var result=Frame.solve(cells,after,16);
                    int count=verify(result,after,16);
                    require(!result.limited(),"rebalance exhausted: "+radius);
                    if (radius<2) require(count==0,"small loss unexpectedly collapsed");
                    if (radius>=2.6) require(count>0,"large support loss did not collapse");
                    System.out.println("geometric support removal r="+radius+" missing="+(cells.size()-after.size())+
                        " released="+result.fragments().size()+" cuts="+result.fractures()+" limited="+result.limited()+" peak="+result.peak());
                    if (radius==2.6) replay(cells,after,16);
                }
            } else {
                var order=name.equals("stress")?List.of(new Point(-2,2,-2),new Point(1,2,-2),new Point(-2,2,1), new Point(1,2,1))
                    :List.of(new Point(name.equals("braced")?2:-2,2,0));
                for (var p:order) {
                    var prior=new LinkedHashMap<>(cells);
                    if(cells.remove(p)==null)throw new AssertionError(p);
                    var r=Frame.solve(prior,cells,16);
                    int count=verify(r,cells,16);
                    require(name.equals("braced")?count==0:count>0,"unexpected removal result "+name);
                    if (name.equals("stress") && p.equals(order.getFirst())) for (int cap:new int[]{8,16,24}) replay(prior,cells,cap);
                    System.out.println("pier removed "+p+" fragments="+r.fragments().size()+" cuts="+r.fractures()+" limited="+r.limited()+
                        " cells="+r.fragments().stream().mapToInt(f->f.cells().size()).sum());
                }
            }
        }
        System.out.println("checks="+checked);
    }
}
