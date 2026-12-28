package tempest.hydro;

import java.util.*;
import tempest.Basin;
import tempest.Basin.Source;
import tempest.hydro.Runoff.Ground;
import tempest.hydro.Runoff.Weather;

/** Synthetic terrains only. No launcher, client, server, world or filesystem access. */
public final class Check {
    private static int checks;
    private static void ok(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    private static final Ground FLAT = new Ground(63, false), SEA = new Ground(62.875f, true);
    @FunctionalInterface interface Floor { Ground at(int x, int z); }
    private static final class Site implements Runoff.Terrain {
        Floor floor;
        int cx, cz, calls, disabled = Integer.MIN_VALUE;
        Site(Floor floor) { this.floor = floor; }
        public boolean select(int x, int z) { cx=x; cz=z; return x != disabled; }
        public Ground column(int x, int z) {
            if ((x>>4) != cx || (z>>4) != cz || cx == disabled) throw new AssertionError("read outside selected tile");
            calls++;
            return floor.at(x,z);
        }
    }
    private static Weather weather(int age, int duration, double head, boolean stop) {
        int warning = Math.min(100, duration / 10);
        return new Weather(age,warning,duration,head,Math.clamp((age-warning)/95.,0.,1.),1,0,false,stop);
    }
    private static double sum(Runoff g) {
        double total=0;
        for (int i=0;i<g.tiles*256;i++) {
            if (!Double.isFinite(g.depth[i]) || g.depth[i] < 0) throw new AssertionError("negative, NaN or infinite depth");
            total+=g.depth[i];
        }
        return total;
    }
    private static Runoff setup(Site site) {
        Runoff g = new Runoff(0,63,0,Source.RAIN);
        for (int t=0;t<=10;t++) g.step(site,weather(t,2000,0,false));
        return g;
    }
    private static void close(Runoff g,double tolerance,String label) {
        ok(Math.abs(g.residual) < tolerance, label + " residual " + g.residual);
    }
    private static void conservation() {
        var site = new Site((x,z) -> new Ground(61+Math.floorMod(x*7+z,3),false));
        Runoff g = setup(site);
        for (int i=0;i<256*g.tiles;i++) g.depth[i]=64-g.bed[i];
        for (int t=0;t<120;t++) g.conserve();
        for (int i=0;i<256*g.tiles;i++) ok(g.depth[i]==64-g.bed[i] && g.qx[i]==0 && g.qz[i]==0,"lake at rest");
        Random random=new Random(310001);
        for (int i=0;i<256*g.tiles;i++) g.depth[i]=random.nextDouble() < .3 ? 0 : random.nextDouble()*12;
        double initial=sum(g), worst=0;
        for (int t=0;t<500;t++) {
            g.conserve();
            worst=Math.max(worst,Math.abs(sum(g)-initial));
        }
        ok(worst<1e-7,"non-conservative flux: "+worst);
        System.out.printf(Locale.ROOT,"closed lake / randomized flux: %.6f m3, worst error %.5g m3 in 500 ticks%n",initial,worst);
    }
    private static void wall() {
        int[] gap={0};
        var site = new Site((x,z) -> {
            if (Math.abs(z)>5 || Math.abs(x)>24) return Ground.WALL;
            if (x==1 && !(gap[0]>0 && z==0)) return new Ground(67,false);
            return FLAT;
        });
        Runoff g=setup(site);
        for(int x=-24;x<=0;x++) for(int z=-5;z<=5;z++) g.depth[g.find(x,z)]=2;
        g.added=sum(g);
        for(int t=11;t<65;t++) g.step(site,weather(t,2000,0,false));
        Snapshot old=new Snapshot(g);
        ok(!old.wet(2,0) && old.bed(1,0)==67, "leak through closed wall");
        gap[0]=1;
        g.changed(1,0);
        double peak=0;
        for(int t=65;t<95;t++) {
            g.step(site,weather(t,2000,0,false));
            peak=Math.max(peak,g.vx[g.find(1,0)]);
        }
        Snapshot open=new Snapshot(g);
        ok(open.wet(2,0) && open.bed(1,0)==63 && peak>.03, "breach did not conduct");
        ok(old.bed(1,0)==67 && !old.wet(2,0), "old frame mutated");
        gap[0]=0;
        g.changed(1,0);
        g.step(site,weather(95,2000,0,false));
        Snapshot closed=new Snapshot(g);
        ok(!closed.wet(1,0) && closed.bed(1,0)==67, "new levee retained water on top");
        double discharged=0;
        for(int t=96;t<124;t++) {
            g.step(site,weather(t,2000,0,false));
            discharged+=Math.abs(g.qx[g.find(0,0)])+Math.abs(g.qx[g.find(1,0)]);
        }
        ok(discharged==0,"active face after closure");
        gap[0]=1;
        for(int t=124;t<157;t++) g.step(site,weather(t,2000,0,false));
        ok(g.bed[g.find(1,0)]==63,"periodic review");
        close(g,1e-7,"terrain displacement");
        System.out.printf(Locale.ROOT,"levee: closed downstream=0, breach peak %.5f blocks/tick, reclosed flow %.1f, changes %d%n",peak,discharged,g.reshaped);

        for(int limit=0;limit<3;limit++) {
            int mode=limit;
            site.floor=(x,z)-> {
                if (Math.abs(z)>5 || Math.abs(x)>24) return Ground.WALL;
                if (x==1 && (mode!=2 || Math.abs(z)<4)) return new Ground(mode==1?64:66,false);
                return FLAT;
            };
            g=setup(site);
            for(int x=-24;x<=0;x++) for(int z=-5;z<=5;z++) g.depth[g.find(x,z)]=2;
            for (int j=0;j<80;j++) g.conserve();
            ok((g.depth[g.find(2,0)] > .018)==(mode!=0),"sill/overtop/bypass="+mode);
        }
        site.floor=(x,z)-> x==0 && z==0 ? FLAT : Ground.WALL;
        g=setup(site);
        g.depth[g.find(0,0)]=g.added=.75;
        site.floor=(x,z)-> x==0 && z==0 ? new Ground(72,false) : Ground.WALL;
        g.changed(0,0);
        g.step(site,weather(11,2000,0,false));
        ok(g.displacedOut==.75 && g.volume==0 && new Snapshot(g).wetCount()==0, "isolated displacement lifted a column");
        close(g,1e-10,"isolated displacement");
    }
    private static void expansion() {
        Site site=new Site((x,z)->Math.abs(z)>3 ? Ground.WALL : x < 0 ? SEA : new Ground(62-x/8,false));
        Runoff g=new Runoff(-2,63,0,Source.RIVER);
        int max=0,first=-1;
        for(int t=0;t<=750;t++) {
            g.step(site,weather(t,1600,6,false));
            Snapshot f=new Snapshot(g);
            if(f.wetCount()>0 && first<0) first=t;
            max=Math.max(max,f.maxX());
            close(g,2e-6,"expansion");
        }
        ok(max>56, "stalled at x="+max);
        int test=g.find(20,0);
        double held=g.depth[test];
        site.disabled=1;
        g.step(site,weather(751,1600,6,false));
        Snapshot hidden=new Snapshot(g);
        ok(held>0 && g.depth[test]==held && !hidden.wet(20,0) && !Float.isFinite(hidden.bed(20,0)), "unloaded column");
        site.disabled=Integer.MIN_VALUE;
        g.step(site,weather(752,1600,6,false));
        ok(new Snapshot(g).wet(20,0),"reloaded column");
        System.out.printf(Locale.ROOT,"moving front firstWet=%d extentX=%d tiles=%d, unloading hidden and restored%n",first,max,g.tiles);
    }
    private static void inlet() {
        for (Source src : new Source[]{Source.RIVER,Source.COAST}) {
            boolean[] plug={false};
            var site=new Site((x,z)->{
                if(x==3) return new Ground(85,false);
                if(x==18 && z==0) return SEA;
                if(x<=0 && !(plug[0] && x==0 && z==0)) return SEA;
                return FLAT;
            });
            Runoff g=new Runoff(0,63,0,src);
            for(int t=0;t<180;t++) g.step(site,weather(t,1600,8,false));
            double volume=g.added;
            ok(volume>0 && !new Snapshot(g).wet(18,0),"isolated well before closure");
            site.disabled=0;
            for(int t=180;t<205;t++) g.step(site,weather(t,1600,8,false));
            ok(g.added==volume && !new Snapshot(g).wet(18,0),"unload transferred supply");
            plug[0]=true;
            site.disabled=Integer.MIN_VALUE;
            g.changed(0,0);
            for(int t=205;t<247;t++) g.step(site,weather(t,1600,8,false));
            ok(g.added==volume && !new Snapshot(g).wet(18,0),"blocked inlet transferred supply");
            plug[0]=false;
            g.changed(0,0);
            g.step(site,weather(247,1600,8,false));
            ok(g.added>volume && !new Snapshot(g).wet(18,0),"inlet did not reopen");
            close(g,1e-6,"inlet");
        }
        System.out.println("RIVER + COAST: unloading / plugging / reopening original source never transfers inflow to isolated well");
    }
    private static void cap() {
        var site=new Site((x,z)->Math.abs(z)<7 ? SEA : FLAT);
        Runoff g=new Runoff(0,63,0,Source.RIVER);
        int first=-1,peak=0;
        double maxEdge=0;
        for(int t=0;t<5600;t++) {
            g.step(site,weather(t,12000,16,false));
            if(g.tiles==Grid.MAX_TILES && t%100==0) {
                if(first<0) first=t;
                int clipped=0;
                for(int i=0;i<g.tiles*256;i++) {
                    if(g.east[i]>=0 && g.west[i]>=0 && g.north[i]>=0 && g.south[i]>=0) continue;
                    if(g.depth[i]>=Basin.WET) clipped++;
                    maxEdge=Math.max(maxEdge,g.depth[i]);
                }
                peak=Math.max(peak,clipped);
                close(g,1e-5,"capacity");
            }
        }
        ok(first>0 && g.exported>0,"capacity not exercised");
        System.out.printf(Locale.ROOT,"memory ceiling first=%d peakExposed=%d maxEdgeDepth=%.6f %s%n",first,peak,maxEdge,new Snapshot(g).diagnostics());
        ok(peak==0, "visible waterline against capacity boundary");
    }
    private static void lateStop() {
        Site site = new Site((x,z)->x==0 && z==0 ? FLAT : Ground.WALL);
        Runoff g=setup(site);
        int cell = g.find(0,0);
        g.depth[cell]=g.added=5;
        g.step(site,weather(1500,2000,0,false));
        ok(g.drainEnd==2000,"natural drain schedule");
        double previous=g.volume;
        for (int t=1501; t<1700 && !g.finished; t++) {
            g.step(site,weather(t,2000,0,true));
            ok(previous-g.volume<=.046,"abrupt stopped drain");
            previous=g.volume;
        }
        ok(g.finished && g.volume==0 && g.age<1670, "late stop did not shorten natural recession");
        close(g,1e-8,"late stop");
        System.out.println("late stop during natural recession: 5m column dry after "+(g.age-1500)+" ticks");
    }
    private static void checkFrame(Snapshot f) {
        int[] count={0}, covered={0};
        HashSet<Long> ids=new HashSet<>();
        f.forEach(-37,f.wetCount()+13,(x,z,bed,depth,u,v)->{
            ok(ids.add(Grid.key(x,z)) && f.wet(x,z),"cursor duplicates");
            ok(f.surface(x,z)==bed+depth && f.depth(x,z)==depth && f.flowX(x,z)==u && f.flowZ(x,z)==v,"sample disagreement");
            ok(f.sample(x,bed,z)!=null && f.sample(x,bed-.001,z)==null && f.sample(x,f.surface(x,z),z)==null, "vertical coverage");
            var c=f.column(x,z);
            ok(c.surface()-c.depth()==bed,"inexact column bed");
            ok(Math.hypot(u,v)<=.360001 && Double.isFinite(c.surface()),"unbounded speed/surface");
            count[0]++;
        });
        f.forEachTile((x,z)->{
            for(int i=x;i<x+16;i++) for(int j=z;j<z+16;j++) if(f.wet(i,j)) covered[0]++;
        });
        ok(count[0]==f.wetCount() && covered[0]==count[0],"tile/cursor count");
    }
    private static void scenario(Source src,int duration,double rise,boolean stop) {
        Site site=new Site(switch(src) {
            case RAIN -> (x,z)->FLAT;
            case RIVER -> (x,z)-> Math.abs(z)<=4 ? SEA : FLAT;
            case COAST -> (x,z)-> x <= 0 ? SEA : new Ground(64,false);
        });
        Runoff g=new Runoff(0,63,0,src);
        int first=-1,stopAt=stop?duration/2:Integer.MAX_VALUE,downstream=0,last=0;
        double worst=0,prev=0,peak=0,top=0,near=0,stopVolume=0;
        long[] timings=new long[duration+700];
        for(int t=0;t<timings.length;t++) {
            long start=System.nanoTime();
            site.calls=0;
            g.step(site,weather(t,duration,rise,t>=stopAt));
            Snapshot f=new Snapshot(g);
            timings[t]=System.nanoTime()-start;
            ok(site.calls<=1536,"terrain read budget");
            ok(t>Math.min(100,duration/10) || f.wetCount()==0,"wet during warning");
            ok(f.revision()==t+1,"revision gap");
            if(f.wetCount()>0 && first<0) first=t;
            if(t==duration/2-1) {
                checkFrame(f);
                System.out.printf(Locale.ROOT,"%s mid: %s%n",src,f.diagnostics());
                stopVolume=f.volume();
            }
            if(t>=stopAt) ok(f.volume()<=prev+1e-7,"cancellation creates water");
            prev=f.volume();
            worst=Math.max(worst,Math.abs(g.residual));
            peak=Math.max(peak,g.peakSpeed);
            top=Math.max(top,f.maxDepth());
            downstream=Math.max(downstream,f.maxX());
            near=Math.max(near,f.depth(5,0));
            if(f.finished()) {
                ok(f.wetCount()==0 && f.volume()==0 && f.column(0,0)==null && f.maxDepth()==0,"phantom water");
                last=t;
                break;
            }
        }
        ok(last>0 && (stop ? last>stopAt && last<stopAt+650 : last>=duration),"failed drain");
        ok(first>0 && stopVolume>0,"no flood");
        ok(worst<1e-5,"ledger error "+worst);
        ok(src!=Source.COAST || rise<3 || near>.02,"coast failed to inundate land");
        Arrays.sort(timings,0,last);
        System.out.printf(Locale.ROOT,"%s start=%d end=%d peakDepth=%.3f x5=%.3f peakSpeed=%.4f peakWet=%d reach=%d balance=%.3g syntheticMs p50=%.2f p95=%.2f%n",src,first,last,top,near,peak,g.highest,downstream,worst,timings[last/2]/1e6,timings[last*95/100]/1e6);
    }
    public static void main(String[] args) {
        if (args.length>0 && args[0].equals("quality")) { QualityCheck.main(args); return; }
        if (args.length>0 && args[0].equals("surface")) { SurfaceCheck.main(args); return; }
        if (args.length>0 && args[0].equals("stress")) {
            scenario(Source.RAIN,200,.3,false);
            scenario(Source.COAST,3000,16,true);
            scenario(Source.RIVER,3600,12,false);
            scenario(Source.RAIN,4000,14,false);
            cap();
            System.out.println("STRESS PASS "+checks+" assertions");
            return;
        }
        conservation();
        wall();
        expansion();
        inlet();
        lateStop();
        scenario(Source.RAIN,1100,5,false);
        scenario(Source.RIVER,1100,5,true);
        scenario(Source.COAST,1100,9,false);
        System.out.println("PASS "+checks+" assertions");
    }
}
