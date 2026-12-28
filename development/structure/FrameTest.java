import dynamics.structure.Frame;
import dynamics.structure.Frame.*;
import java.util.*;

/** No game boot, no level mutations. The mass and cohesion pairs mirror dynamics.Material. */
public class FrameTest {
    enum Kind {
        PLANK(1,.8), STONE(2.5,1.2), IRON(7.8,2.5), GLASS(.95,.25);
        final double mass, cohesion;
        Kind(double m,double c) { mass=m; cohesion=c; }
        Member m(boolean fixed) { return new Member(mass,cohesion,fixed,0,0); }
    }
    static int tests;
    static Point p(int x,int y,int z) { return new Point(x,y,z); }
    static Map<Point,Member> arm(Kind kind,int length,boolean right) {
        var m=new LinkedHashMap<Point,Member>();
        for(int i=0;i<=length;i++)m.put(p(i,0,0),kind.m(i==0 || right && i==length));
        return m;
    }
    static Map<Point,Member> tower(Kind kind,int height,double pressure) {
        var m=new LinkedHashMap<Point,Member>();
        for (int i=0;i<height;i++)m.put(p(0,i,0),new Member(kind.mass,kind.cohesion,i==0,pressure,0));
        return m;
    }
    static int count(Result result) { return result.fragments().stream().mapToInt(f->f.cells().size()).sum(); }
    static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
        tests++;
    }
    static int distance(Point a,Point b) {return Math.abs(a.x()-b.x())+Math.abs(a.y()-b.y())+Math.abs(a.z()-b.z());}
    static Result solve(String name,Map<Point,Member> a,Map<Point,Member>b,int cap) {
        var out=Frame.solve(a,b,cap);
        System.out.printf(Locale.ROOT,"%-26s size=%3d peak=%7.3f cuts=%2d bodies=%2d groups=%d more=%-5s limited=%-5s%n",
                name,b.size(),out.peak(),out.fractures(),count(out),out.fragments().size(),out.remaining(),out.limited());
        check(count(out)<=cap,"exceeded event capacity");
        var seen=new HashSet<Point>();
        for(var f:out.fragments()) {
            check(f.cells().size()<=16 && !f.cells().isEmpty(),"bad group size");
            check(Double.isFinite(f.vx()+f.vy()+f.vz()+f.wx()+f.wy()+f.wz()),"nonfinite");
            var connected=new HashSet<Point>();
            for(var at:f.cells()){
                check(b.containsKey(at) && !b.get(at).fixed(),"unrelated cell");
                check(seen.add(at),"duplicate admission");
                check(connected.isEmpty() || connected.stream().anyMatch(q->distance(q,at)==1),"face disconnected");
                connected.add(at);
            }
        }
        return out;
    }
    static void cantilever(Kind kind,int stable) {
        var safe=solve(kind+" short",arm(kind,stable-1,false),arm(kind,stable,false),16);
        check(count(safe)==0 && safe.peak()<1,kind+" failed below bending limit");
        var fail=solve(kind+" long",arm(kind,stable,false),arm(kind,stable+1,false),16);
        check(count(fail)==stable+1 && fail.fractures()==1 && fail.peak()>1,kind+" overstress");
        var f=fail.fragments().getFirst();
        check(f.wz()<0 && f.vy()<0 && f.wx()==0 && f.wy()==0,"wrong spin axis");
        double expected=(stable+1d)*(stable+1d)*.5 *kind.mass;
        double bend=switch(kind) {case PLANK->16;case STONE->26;case IRON->120;case GLASS->2.35;};
        check(Math.abs(expected/bend-fail.peak())<1e-8,"joint moment differs from distributed beam solution");
    }
    public static void main(String... args) {
        cantilever(Kind.IRON,5); cantilever(Kind.PLANK,5); cantilever(Kind.STONE,4); cantilever(Kind.GLASS,2);
        var iron=arm(Kind.IRON,8,false);
        var bridge=arm(Kind.IRON,8,true);
        check(count(solve("two supports",arm(Kind.IRON,7,true),bridge,16))==0,"double support");
        check(count(solve("lost abutment",bridge,iron,16))==8,"failed support must trigger");
        check(count(solve("unchanged pre-overload",iron,iron,16))==0,"old floating build altered");
        check(count(solve("brace restored",iron,bridge,16))==0,"reinforced span altered");
        var shortArm=arm(Kind.IRON,4,false);
        var free=new LinkedHashMap<>(shortArm);
        free.remove(p(0,0,0));
        var lost=solve("all support lost",shortArm,free,16);
        check(count(lost)==4 && lost.fragments().getFirst().wz()<0,"last iron support");
        check(count(solve("pre-existing float",free,free,16))==0,"floating build altered");
        var plank=arm(Kind.PLANK,3,false);
        var loaded=new LinkedHashMap<>(plank);
        loaded.put(p(3,1,0),Kind.PLANK.m(false));
        check(count(solve("plank tip load",plank,loaded,16))==0,"low load");
        loaded.put(p(3,1,0),Kind.IRON.m(false));
        check(count(solve("iron tip load",plank,loaded,16))==4,"high load");
        var glass=arm(Kind.IRON,4,false);
        glass.put(p(1,0,0),Kind.GLASS.m(false));
        check(count(solve("brittle seam",arm(Kind.IRON,4,false),glass,16))>0,"weak seam");
        var symmetric=tower(Kind.IRON,7,0);
        var uprooted=new LinkedHashMap<>(symmetric);
        uprooted.remove(p(0,0,0));
        var balanced=solve("balanced drop",symmetric,uprooted,16).fragments().getFirst();
        check(balanced.wx()==0 && balanced.wy()==0 && balanced.wz()==0,"invented angular momentum");
        for (int span : new int[]{2,4,6,10}) {
            var piers=new LinkedHashMap<>(arm(Kind.PLANK,span,true));
            var isolated=new LinkedHashMap<>(piers);
            isolated.replaceAll((q,m)->Kind.PLANK.m(false));
            for (boolean separate : new boolean[]{false,true}) {
                if (separate) {
                    piers=new LinkedHashMap<>(isolated);
                    piers.put(p(0,-1,0),Kind.PLANK.m(true));
                    piers.put(p(span,-1,0),Kind.PLANK.m(true));
                }
                var after=solve("both ends lost "+span,piers,isolated,16);
                var part=after.fragments().getFirst();
                check(after.equals(Frame.solve(piers.reversed(),isolated.reversed(),16)),"dependent on insertion order");
                check(part.vx()==0 && part.vz()==0 && part.wx()==0 && part.wy()==0 && part.wz()==0,"unsupported symmetric spin");
            }
        }
        check(count(solve("low wind",tower(Kind.PLANK,6,0),tower(Kind.PLANK,6,.8),16))==0,"light gust");
        var gust=solve("high wind",tower(Kind.PLANK,6,0),tower(Kind.PLANK,6,1.55),16);
        check(count(gust)==5 && gust.fragments().getFirst().vx()>0 && gust.fragments().getFirst().wz()<0,"wind load");
        check(count(solve("iron wind control",tower(Kind.IRON,6,0),tower(Kind.IRON,6,1.55),16))==0,"iron bent");
        var store=new LinkedHashMap<Point,Member>();
        for(int i=-2;i<=2;i++)for(int j=0;j<5;j++)for(int k=-2;k<=2;k++)
            store.put(p(i,j,k), Kind.PLANK.m(false));
        var withFoot=new LinkedHashMap<>(store);
        withFoot.put(p(0,-1,0),Kind.IRON.m(true));
        var limited=solve("capped storage",withFoot,store,24);
        check(count(limited)==24 && limited.fragments().size()==2 && limited.remaining(),"budget");
        check(solve("no slots",withFoot,store,0).limited(),"zero slots");
        var huge=arm(Kind.PLANK,Frame.MAX_CELLS,false);
        var skipped=solve("oversize graph",Map.of(),huge,16);
        check(count(skipped)==0 && skipped.limited(),"oversized graph not rejected");
        var roof=new LinkedHashMap<Point,Member>();
        for(int i=-1;i<=1;i++)for(int j=-1;j<=1;j++)roof.put(p(i,2,j),Kind.PLANK.m(false));
        roof.put(p(0,1,0),Kind.STONE.m(false));
        roof.put(p(1,1,0),Kind.STONE.m(false));
        roof.put(p(1,0,0),Kind.STONE.m(true));
        var braced=new LinkedHashMap<>(roof);
        braced.put(p(0,0,0),Kind.STONE.m(true));
        check(count(solve("legacy braced roof",braced,roof,16))==0,"redundant support");
        var truss=arm(Kind.IRON,14,true);
        var old=new LinkedHashMap<>(truss);
        old.put(p(7,0,0), Kind.IRON.m(true));
        var cascade=solve("middle pier lost",old,truss,16);
        check(cascade.fractures()>=2 && count(cascade)==13,"load redistribution");
        System.out.println("PASS checks="+tests);
    }
}
