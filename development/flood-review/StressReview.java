package tempest.hydro;
import java.util.Arrays;
import tempest.Basin;
import tempest.hydro.Runoff.*;
import static tempest.hydro.FloodReview.*;
class StressReview {
    static Weather weather(int i,int dur,double crest,boolean cancel){
        int warning=Math.min(dur/10,100);
        double phase=cancel?0:Math.clamp(Math.min(i-warning,dur-i)/Math.min(95.,dur*.25),0.,1.);
        return new Weather(i,warning,dur,crest,phase,1,0,true,cancel);
    }
    static int boundary(Runoff g,int i){
        if(g.east[i]<0 ||g.west[i]<0||g.north[i]<0||g.south[i]<0)return 1;
        return 0;
    }
    static void run(String key,MapDef m,Basin.Source source,int duration,double crest,int cancelAt) {
        var g=new Runoff(0,0,0,source);
        long[] millis=new long[Math.min(4800,duration+2000)];
        double maxDepth=0,atDuration=-1,worstEdge=0,peak=0;int count=0,peakWet=0,edgeTick=-1,ex=0,ez=0;
        int atStop=-1;
        for(int i=0;i<duration+15000&&!g.finished;i++){
            var t=System.nanoTime();
            boolean cancel=i>=cancelAt;
            g.step(m,weather(i,duration,crest,cancel));
            Snapshot snap=new Snapshot(g);
            if(count<millis.length)millis[count++]=System.nanoTime()-t;
            if(i==duration)atDuration=snap.maxDepth();
            if(i==cancelAt)atStop=snap.drainTicks();
            maxDepth=Math.max(maxDepth,snap.maxDepth());peak=Math.max(peak,snap.volume());
            peakWet=Math.max(peakWet,snap.wetCount());
            if(i%20==0 || i==cancelAt || i==duration || g.finished) {
                check(g);
                if(g.tiles==Grid.MAX_TILES) {
                    for(int j=0;j<g.tiles*256;j++)if(g.depth[j]>worstEdge&&boundary(g,j)==1){
                        worstEdge=g.depth[j];edgeTick=i;ex=g.x(j);ez=g.z(j);
                    }
                }
            }
        }
        Arrays.sort(millis,0,count);
        System.out.printf("%s finished=%s duration=%d stop=%d stopEstimate=%d actualEnd=%d tiles=%d peakWet=%d volPeak=%.2f maxDepth=%.3f maxAtDuration=%.3f worstEdge=%.3f at=(%d,%d;t=%d) residual=%.9g tickMs=%.2f/%.2f%n",
            key,g.finished,duration,cancelAt,atStop,g.age,g.tiles,peakWet,peak,maxDepth,atDuration,worstEdge,ex,ez,edgeTick,g.residual,millis[count/2]/1.e6,millis[(int)(count*.95)]/1.e6);
        if(!g.finished||g.volume!=0||peakWet==0)throw new AssertionError("drain failed "+key);
        if(key.equals("deep-pit")&&!(atDuration>60&&g.age>duration))throw new AssertionError("abrupt stop");
        if(key.equals("coast-budget")&&g.tiles!=Grid.MAX_TILES)throw new AssertionError("budget not reached");
    }
    public static void main(String...args) {
        MapDef coast = new MapDef(){public Ground at(int x,int z){return x<=0?WATER:LOW;}};
        MapDef ramp = new MapDef(){public Ground at(int x,int z){return x<=0?WATER:new Ground(Math.max(-48,-x/3),false);}};
        MapDef pit = new MapDef(){public Ground at(int x,int z){return x==1&&z==0?new Ground(-104,false):x<=0?WATER:HIGH;}};
        MapDef shaft = new MapDef(){public Ground at(int x,int z){return x==0&&z==0?WATER:HIGH;}};
        if(args.length>0){
            run("coast-budget",ramp,Basin.Source.COAST,3000,16,2050);
            return;
        }
        run("late-cancel",shaft,Basin.Source.RIVER,2400,5,1600);
        run("early-cancel",shaft,Basin.Source.RIVER,2400,5,600);
        run("deep-pit",pit,Basin.Source.RIVER,320,16,320);
        run("rain-flat",new MapDef(),Basin.Source.RAIN,1300,16,1300);
        run("coast-flat",coast,Basin.Source.COAST,1300,16,1300);
        run("coast-downhill",ramp,Basin.Source.COAST,1300,16,1300);
    }
}
