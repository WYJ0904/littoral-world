package tempest.hydro;

import java.util.Arrays;
import java.util.Locale;
import tempest.Basin;
import tempest.Basin.Source;

/** Fixed-area tiers and server load controls, using the production solver and frames. */
final class QualityCheck {
    private static int checks;
    private static void ok(boolean value, String reason) {
        checks++;
        if (!value) throw new AssertionError(reason);
    }
    private static final Runoff.Ground WATER = new Runoff.Ground(62.875f, true);
    private static final Runoff.Ground LAND = new Runoff.Ground(63, false);
    private static final Runoff.Ground WALL = new Runoff.Ground(66, false);
    private static final class Site implements Runoff.Terrain {
        boolean hide, levee;
        int cx, cz;
        public boolean select(int x, int z) {
            cx=x; cz=z;
            return !(hide && cx==0 && Math.abs(cz)<=1);
        }
        public Runoff.Ground column(int x, int z) {
            if ((x>>4)!=cx || (z>>4)!=cz || (hide && cx==0 && Math.abs(cz)<=1))
                throw new AssertionError("unselected or unloaded terrain");
            if (levee && x==1 && z==1) return WALL;
            return Math.abs(z)<7 ? WATER : LAND;
        }
    }
    private static Runoff.Weather force(int age, boolean stop) {
        return new Runoff.Weather(age,100,12000,16,Math.clamp((age-100)/95.,0,1),1,0,false,stop);
    }

    private static void budget() {
        Site site=new Site();
        Runoff g=new Runoff(0,63,0,Source.RIVER,1);
        for(int t=0;t<=9;t++) {
            g.step(site,force(t,false),120_000_000L);
            ok(g.tiles==Math.min(25,3*(t+1)),"initial survey was throttled");
        }
        // Queue growth on all sides simultaneously. No source or drain during this fixture.
        for(int i=0;i<g.tiles*256;i++) {
            g.depth[i]=1;
            g.added++;
        }
        long[] load={0,44_999_999,45_000_000,69_999_999,70_000_000,110_000_000,0};
        int[] expected={0,3,2,2,1,1,3};
        for(int k=0;k<load.length;k++) {
            int before=g.tiles, reviewed=g.surveyed;
            if(k==4) {
                site.levee=true;
                g.changed(1,1);
                for(int j=0;j<519;j++)g.changed((j%32)-25,(j/32)-24);
            }
            g.step(site,new Runoff.Weather(12+k,9,12000,0,0,1,0,false,false),load[k]);
            ok(g.tiles-before==expected[k],"new chunk budget at "+load[k]+" ns");
            ok(g.surveyed-reviewed==256,"periodic review changed");
            if(k==4) ok(g.edited==512 && g.deferred==8 && g.bed[g.find(1,1)]==66,"high-load edit budget");
            if(k==5) ok(g.edited==520 && g.deferred==0,"edit starvation");
            ok(Math.abs(g.residual)<1e-7,"displaced mass");
        }
        site.hide=true;
        g.step(site,force(19,false),120_000_000L);
        int held=g.tiles;
        Snapshot hidden=new Snapshot(g);
        for(int z=-1;z<=1;z++) ok(!Float.isFinite(hidden.bed(2,z*16)),"unload remained visible");
        site.hide=false;
        g.step(site,force(20,false),120_000_000L);
        Snapshot live=new Snapshot(g);
        ok(g.tiles==held,"reload lost precedence to newly allocated tiles");
        for(int z=-1;z<=1;z++) ok(Float.isFinite(live.bed(2,z*16)),"reload throttled");
        ok(live.bed(1,1)==66 && !live.wet(1,1),"levee invalidated by reload");
        System.out.println("load controls: warning 25 tiles in 9 steps; additions normal/45ms/70ms = 3/2/1; edits 512+8; full 3-tile reload at 120ms");
    }

    private static int seams(Snapshot f) {
        int[] count={0};
        f.forEach((x,z,bed,h,vx,vz)->{
            if((x&15)==15 && f.wet(x+1,z) && Math.min(f.surface(x,z),f.surface(x+1,z))>Math.max(bed,f.bed(x+1,z))) {
                ok(f.corner(x,z,1,0)==f.corner(x+1,z,0,0) && f.corner(x,z,1,1)==f.corner(x+1,z,0,1),"east seam");
                count[0]++;
            }
            if((z&15)==15 && f.wet(x,z+1) && Math.min(f.surface(x,z),f.surface(x,z+1))>Math.max(bed,f.bed(x,z+1))) {
                ok(f.corner(x,z,0,1)==f.corner(x,z+1,0,0) && f.corner(x,z,1,1)==f.corner(x,z+1,1,0),"south seam");
                count[0]++;
            }
        });
        return count[0];
    }

    private static double[] saturate(int quality, int limit) {
        Basin event=new Basin(0,63,0,Source.RIVER,quality);
        ok(event.frame().tileLimit()==limit && event.frame().tileCount()==0,"event limit");
        Runoff g=new Runoff(0,63,0,Source.RIVER,quality);
        ok(g.tileLimit==limit && g.depth.length==256*limit && g.feed.weights.length==g.depth.length,"allocated size");
        Site site=new Site();
        int first=-1, endpoints=0, edgeWet=0, dry=-1;
        double worst=0, source=-1, prior=0, edgeMax=0;
        double[] parity=new double[400*6];
        for(int t=0;t<3400;t++) {
            boolean stop=t>=2500;
            long avg=t<100?120_000_000L:t%90<30?48_000_000L:t%90<60?86_000_000L:18_000_000L;
            int before=g.tiles;
            g.step(site,force(t,stop),avg);
            ok(g.tiles<=limit && g.tiles>=before,"capacity overflow or clipping");
            ok(g.tiles-before<=(t<=100?3:avg>=70_000_000?1:avg>=45_000_000?2:3),"growth not throttled");
            ok(Double.isFinite(g.volume) && g.volume>=0 && g.peakSpeed<=.360001,"state bounds");
            worst=Math.max(worst,Math.abs(g.residual));
            if(t<400) {
                int p=t*6;
                parity[p]=g.added; parity[p+1]=g.volume; parity[p+2]=g.largest;
                parity[p+3]=g.peakSpeed; parity[p+4]=g.depth[g.find(12,0)]; parity[p+5]=g.qx[g.find(12,0)];
            }
            if(!stop) source=g.added;
            else ok(g.added==source && g.volume<=prior+1e-7,"stop created water");
            prior=g.volume;
            if(g.tiles==limit && first<0) first=t;
            if(g.tiles<limit) ok(g.exported==0,"premature outfall");
            if(first>=0 && (t==first || t%100==0 || t==2499)) {
                Snapshot f=new Snapshot(g);
                ok(f.tileLimit()==limit && f.tileCount()==limit && f.wetCount()<=limit*256,"frame budget");
                endpoints+=seams(f);
                for(int i=0;i<g.tiles*256;i++) {
                    if(g.west[i]>=0 && g.east[i]>=0 && g.north[i]>=0 && g.south[i]>=0)continue;
                    edgeMax=Math.max(edgeMax,g.depth[i]);
                    if(g.depth[i]>=Basin.WET)edgeWet++;
                }
            }
            if(g.finished) {
                dry=t;
                ok(new Snapshot(g).wetCount()==0 && g.volume==0,"stopped frame not dry");
                break;
            }
        }
        ok(first>400 && first<2500 && g.exported>0,"did not saturate");
        ok(endpoints>500 && edgeWet==0,"edge or seam failure");
        ok(worst<1e-6 && dry>2500,"mass or drain failure");
        System.out.printf(Locale.ROOT,"quality=%d tiles=%d capacityAt=%d peakWet=%d seams=%d exposedWet=%d edgeMax=%.6f out=%.4f worstResidual=%.3g drainTicks=%d%n",
                quality,limit,first,g.highest,endpoints,edgeWet,edgeMax,g.exported,worst,dry-2500);
        return parity;
    }

    public static void main(String[] args) {
        ok(new Basin(0,63,0,Source.RIVER).frame().tileLimit()==256,"old Basin constructor");
        ok(new Runoff(0,63,0,Source.RIVER).tileLimit==256,"old Runoff constructor");
        budget();
        double[] first=saturate(1,128);
        ok(Arrays.equals(first,saturate(2,192)),"medium altered pre-cap physics");
        ok(Arrays.equals(first,saturate(3,256)),"high altered pre-cap physics");
        System.out.println("bit-identical supply, volume, peak depth, peak speed, probe depth and discharge for all tiers across initial 400 steps");
        System.out.println("QUALITY PASS "+checks+" assertions");
    }
}
