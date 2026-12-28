package tempest.hydro;

import java.util.Locale;
import java.util.Random;
import tempest.Basin;
import tempest.Basin.Source;

final class SurfaceCheck {
    private static int checks;
    private static void ok(boolean x,String reason) {
        checks++;
        if (!x) throw new AssertionError(reason);
    }
    private static final Runoff.Ground BED=new Runoff.Ground(63,false), WATER=new Runoff.Ground(62.889f,true);
    private static class Terrain implements Runoff.Terrain {
        public boolean select(int x,int z) { return true; }
        public Runoff.Ground column(int x,int z) { return BED; }
    }

    private static Runoff.Weather idle(int age) { return new Runoff.Weather(age,100,600,0,0,1,0,false,false); }

    private static Runoff pool(Terrain terrain) {
        Runoff g=new Runoff(0,63,0,Source.RAIN);
        for(int t=0;t<12;t++)g.step(terrain,idle(t));
        return g;
    }

    private static double interpolate(float[] f,double x,double z) {
        int sx=(int)(x*2),sz=(int)(z*2);
        double u=x*2-sx,v=z*2-sz;
        double[] a=new double[4];
        for(int k=0;k<4;k++) {
            double du=.5*(sx+(k&1)),dv=.5*(sz+(k>>1));
            a[k]=(f[0]*(1-du)+f[1]*du)*(1-dv)+(f[2]*(1-du)+f[3]*du)*dv;
        }
        if(u+v<=1)return a[0]*(1-u-v)+a[1]*u+a[2]*v;
        return a[3]*(u+v-1)+a[2]*(1-u)+a[1]*(1-v);
    }

    private static void seam() {
        Terrain terrain=new Terrain();
        Runoff g=pool(terrain);
        Random rnd=new Random(723);
        for(int i=0;i<256*g.tiles;i++){
            int x=g.x(i),z=g.z(i);
            if(Math.abs(x)>27 || Math.abs(z)>27)continue;
            g.bed[i]=62+rnd.nextInt(5);
            g.depth[i]=rnd.nextDouble()<.25?0:rnd.nextDouble(.02,6.0);
            if(g.depth[i]>0)g.active++;
        }
        Snapshot f=new Snapshot(g);
        float[] corners=new float[4];
        int edges=0,drops=0;
        double maxGap=0;
        for(int x=-28;x<=28;x++)for(int z=-28;z<=28;z++) {
            f.corners(x,z,corners,0);
            for(int k=0;k<4;k++){
                ok(corners[k]==f.corner(x,z,k&1,k>>1),"corner lookup mismatch");
                if(f.wet(x,z)) {
                    ok(corners[k]>=f.bed(x,z)+Basin.WET,"surface below bed");
                } else ok(corners[k]==Float.NEGATIVE_INFINITY,"phantom dry corner");
            }
            if(!f.wet(x,z)) {
                ok(f.column(x+.314,z+.817)==null,"dry diagonal");
                continue;
            }
            for(int k=0;k<5;k++) {
                double u=rnd.nextDouble(),v=rnd.nextDouble(),top=f.surface(x+u,z+v);
                var c=f.column(x+u,z+v);
                ok(c.surface()==top && c.surface()-c.depth()==f.bed(x,z),"point column disagrees");
                ok(f.sample(x+u,top,z+v)==null && f.sample(x+u,top-1e-4,z+v)!=null,"point half-open top");
                double gpu=interpolate(corners,u,v);
                maxGap=Math.max(maxGap,Math.abs(top-gpu));
            }
            for(int dir=0;dir<2;dir++) {
                int nx=x+(dir==0?1:0),nz=z+dir;
                if(!f.wet(nx,nz))continue;
                if(Math.min(f.surface(x,z),f.surface(nx,nz))<=Math.max(f.bed(x,z),f.bed(nx,nz))) { drops++; continue; }
                for(int side=0;side<2;side++) {
                    float a=dir==0?f.corner(x,z,1,side):f.corner(x,z,side,1);
                    float b=dir==0?f.corner(nx,nz,0,side):f.corner(nx,nz,side,0);
                    ok(a==b,"crack "+x+","+z+" axis "+dir+" side "+side);
                    edges++;
                }
            }
        }
        ok(maxGap<2e-5,"surface interpolation "+maxGap);
        System.out.printf(Locale.ROOT,"wet interfaces matched=%d free drops=%d point/triangle maxError=%.3g%n",edges,drops,maxGap);
    }

    private static void oscillation() {
        Terrain terrain=new Terrain() {
            public Runoff.Ground column(int x,int z) { return Math.abs(x)<12 && Math.abs(z)<12 ? BED:Runoff.Ground.WALL; }
        };
        Runoff g=pool(terrain);
        for(int i=0;i<256*g.tiles;i++) if(Float.isFinite(g.bed[i])) {
            int x=g.x(i);
            double disturbance=.58*Math.cos(Math.PI*x*.5);
            g.depth[i]=5+disturbance;
            g.previous[i]=(float)g.depth[i];
            g.added+=g.depth[i];
        }
        double hi=0,lo=100,step=0,prev=5;
        for(int t=12;t<42;t++){
            g.step(terrain,idle(t));
            double h=g.depth[g.find(0,0)];
            if(t>=26) {
                hi=Math.max(hi,h);lo=Math.min(lo,h);step=Math.max(step,Math.abs(h-prev));
            }
            prev=h;
        }
        System.out.printf(Locale.ROOT,"4m mode at 5m depth, ticks 15..30: range=%.5f largest step=%.5f residual=%.3g%n",hi-lo,step,g.residual);
        ok(Math.abs(g.residual)<1e-8,"seiche mass");
        ok(hi-lo<.2 && step<.08,"unresolved high-frequency oscillation");
    }
    private static void harbour(Source type) {
        Terrain terrain=new Terrain() {
            public Runoff.Ground column(int x,int z) {
                if (x>8 && x<28 && Math.floorMod(x,6)<2 && Math.floorMod(z,8)<4)
                    return new Runoff.Ground(69,false);
                if (type==Source.COAST ? x<=0 : Math.abs(z)<=10 && x<=7) return WATER;
                return x<=0?BED:new Runoff.Ground(64,false);
            }
        };
        Runoff g=new Runoff(0,63,0,type);
        double peak=0,maxStep=0,maxSpread=0,maxSmooth=0,rms=0,rmsSmooth=0,old=0,oldSmooth=0,h0=0,h1=0;
        int ticks=0;
        for(int t=0;t<=570;t++) {
            var w=new Runoff.Weather(t,100,1800,16,Math.clamp((t-100)/95.,0,1),.188,.982,true,false);
            g.step(terrain,w);
            Snapshot f=new Snapshot(g);
            double depth=f.depth(7,0),smooth=f.surface(7.5,.5)-f.bed(7,0);
            if(t>=285) {
                maxStep=Math.max(maxStep,Math.abs(depth-old));
                maxSmooth=Math.max(maxSmooth,Math.abs(smooth-oldSmooth));
                maxSpread=Math.max(maxSpread,Math.abs(depth-smooth));
                rms+=(depth-2*old+h0)*(depth-2*old+h0);
                rmsSmooth+=(smooth-2*oldSmooth+h1)*(smooth-2*oldSmooth+h1);
                ticks++;
            }
            peak=Math.max(peak,f.maxDepth());
            h0=old;h1=oldSmooth;old=depth;oldSmooth=smooth;
        }
        System.out.printf(Locale.ROOT,"%s harbour peak=%.4f, wet=%d, peakStep=%.4f pointStep=%.4f maxGap=%.4f accelerationRMS=%.5f pointRMS=%.5f budget=%.3g%n",
                type,peak,g.active,maxStep,maxSmooth,maxSpread,Math.sqrt(rms/ticks),Math.sqrt(rmsSmooth/ticks),g.residual);
        ok(peak>2 && g.active>500 && Math.abs(g.residual)<1e-6,"harbour instability");
        ok(maxSmooth<.1 && Math.sqrt(rmsSmooth/ticks)<.01,"high-frequency harbour spikes");
    }
    private static void terrain() {
        boolean[] filled={false};
        Terrain site=new Terrain(){
            public Runoff.Ground column(int x,int z){
                return !filled[0] && x==0 && Math.abs(z)<10 ? BED : new Runoff.Ground(103,false);
            }
        };
        for(int direction : new int[]{1,-1}) {
            filled[0]=false;
            Runoff g=pool(site);
            for(int z=-9;z<=9;z++){
                g.depth[g.find(0,z)]=5;
                g.added+=5;
                g.changed(0,direction*z);
            }
            filled[0]=true;
            g.step(site,idle(12));
            ok(g.volume==0 && g.displacedOut==95 && g.residual==0,"mass lifted above new fill");
        }
        Terrain river=new Terrain(){
            public Runoff.Ground column(int x,int z) {
                if(x==0 && z==0 && filled[0]) return new Runoff.Ground(86.889f,true);
                return WATER;
            }
        };
        filled[0]=false;
        Runoff g=new Runoff(0,63,0,Source.RIVER);
        for(int t=0;t<80;t++) g.step(river,new Runoff.Weather(t,10,800,8,1,1,0,false,false));
        double input=g.added;
        filled[0]=true;
        g.changed(0,0);
        for(int t=80;t<120;t++) g.step(river,new Runoff.Weather(t,10,800,8,1,1,0,false,false));
        ok(input>0 && g.added==input && !new Snapshot(g).wet(0,0),"inlet moved to bucket above origin");
        System.out.println("simultaneous fill in both orders: retained=0 out=95; raised bucket supplied=0");
    }
    public static void main(String[] args) {
        seam();
        terrain();
        oscillation();
        harbour(Source.RIVER);
        harbour(Source.COAST);
        System.out.println("SURFACE PASS "+checks+" assertions");
    }
}
