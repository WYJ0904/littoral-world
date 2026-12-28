package tempest.hydro;
import tempest.Basin;
import tempest.hydro.Runoff.*;
import java.util.*;
public class FloodReview {
    static class MapDef implements Terrain {
        boolean blocked;
        boolean off;
        int lastX,lastZ;
        public boolean select(int x,int z) {
            lastX=x; lastZ=z;
            return !off;
        }
        public Ground column(int x,int z) {
            if(off || (x>>4)!=lastX || (z>>4)!=lastZ) throw new AssertionError("selection");
            return at(x,z);
        }
        public Ground at(int x,int z) {return new Ground(0,false);}
    }
    static final Ground LOW=new Ground(0,false),HIGH=new Ground(22,false),WATER=new Ground(0,true);
    static Weather force(int i,boolean feed,boolean drain) {
        return new Weather(i,10,2400,8,feed?1:0,1,0,false,drain);
    }
    static Runoff init(MapDef map,Basin.Source src) {
        var solver=new Runoff(0,0,0,src);
        for(int i=0;i<10;i++)solver.step(map,force(i,false,false));
        return solver;
    }
    static void check(Runoff g) {
        if(!Double.isFinite(g.volume) || Math.abs(g.residual)>1.e-5)
            throw new AssertionError("mass "+g.residual);
        if(g.peakSpeed>.36001)throw new AssertionError("speed "+g.peakSpeed);
        for(int i=0;i<g.tiles*256;i++)
            if(!(g.depth[i]>=0 && Double.isFinite(g.depth[i])))throw new AssertionError("depth");
    }
    public static void main(String... args) {
        var edge=new MapDef(){
            public Ground at(int x,int z) {
                return (z==10&&(x==47||x==48))?LOW:HIGH;
            }
        };
        var g=init(edge,Basin.Source.RAIN);
        g.depth[g.find(47,10)]=g.added=2;
        for(int i=10;i<=100;i++){g.step(edge,force(i,false,false));check(g);}
        System.out.printf("edge x47=%.4f x48index=%d x48=%.4f tiles=%d%n",new Snapshot(g).depth(47,10),g.find(48,10),new Snapshot(g).depth(48,10),g.tiles);
        if(new Snapshot(g).depth(48,10)<=.5)throw new AssertionError("stalled wet edge");
        var split=new MapDef(){
            public Ground at(int x,int z) {
                if(x==0&&z==0&&!blocked)return WATER;
                if(x==10&&z==0)return WATER;
                return HIGH;
            }
        };
        g=init(split,Basin.Source.RIVER);
        for(int i=10;i<=60;i++){g.step(split,force(i,true,false));check(g);}
        System.out.printf("split first inlet (well x10): %.3f%n",new Snapshot(g).depth(10,0));
        split.blocked=true;g.changed(0,0);
        for(int i=61;i<=100;i++){g.step(split,force(i,true,false));check(g);}
        System.out.printf("split source blocked (well x10): %.3f, roof h=%.3f waterline=%.3f%n",new Snapshot(g).depth(10,0),new Snapshot(g).depth(0,0),new Snapshot(g).surface(0,0));
        if(g.depth[g.find(10,0)]!=0 || g.depth[g.find(0,0)]!=0)throw new AssertionError("replacement source");
        split.off=true;
        for(int i=101;i<=5000&&!g.finished;i++){g.step(split,force(i,false,true));check(g);}
        System.out.printf("all chunks unloaded, drained=%s age=%d vol=%.4f residual=%.9f%n",g.finished,g.age,g.volume,g.residual);
        var roof=new MapDef(){
            public Ground at(int x,int z) {
                if(x==0&&z==0)return blocked?new Ground(24,true):WATER;
                if(x==0&&Math.abs(z)<10)return WATER;
                return new Ground(40,false);
            }
        };
        g=init(roof,Basin.Source.RIVER);
        for(int i=10;i<=60;i++){g.step(roof,force(i,true,false));check(g);}
        roof.blocked=true;
        g.changed(0,0);
        double start=g.added;
        for(int i=61;i<=100;i++){g.step(roof,force(i,true,false));check(g);}
        System.out.printf("new bucket 24 m over original source, additional feed=%.3f, new pool=%.3f%n",g.added-start,new Snapshot(g).depth(0,0));
        if(g.added!=start||g.depth[g.find(0,0)]!=0)throw new AssertionError("elevated source");
    }
}
