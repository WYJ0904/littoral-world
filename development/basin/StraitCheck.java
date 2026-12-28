package tempest.hydro;

import java.io.*;
import java.util.Arrays;
import java.util.Locale;
import tempest.Basin;

/** Extracted occupancy masks only. No MC runtime, save access, or generated terrain. */
final class StraitCheck {
    private static int checks;
    private static void ok(boolean v,String message) {
        checks++;
        if (!v) throw new AssertionError(message);
    }
    private static class Mask implements SurfaceBand {
        int reads;
        final byte[] type=new byte[384];
        @Override public boolean emptySection(int y) { return false; }
        @Override public boolean air(int x,int y,int z){reads++;return type[y+64]==0;}
        @Override public boolean blocks(int x,int y,int z){reads++;return type[y+64]!=0 && type[y+64]!=4;}
        int top(int highest,int datum) {
            reads=0;
            return SurfaceBand.top(this,0,0,highest,datum,-64);
        }
        void put(int y,int value){type[y+64]=(byte)value;}
    }
    private static void negative() {
        Mask m=new Mask();
        ok(m.top(215,216)==215 && m.reads==0,"rainfall on top of island");
        ok(m.top(215,Integer.MAX_VALUE)==215 && m.reads==0,"reference beyond build height");
        ok(m.top(62,63)==62 && m.reads==0,"ordinary river");
        ok(m.top(98,63)==98 && m.reads==0,"low bridge");
        ok(m.top(250,63)==250 && m.reads==68,"no lower bed");
        m.put(63,1);
        ok(m.top(215,63)==63,"low bank hidden by island");
        m.put(65,1);
        ok(m.top(215,63)==65,"artificial levee");
        m.put(67,1);
        ok(m.top(215,63)==67,"preserve first rooftop");
        m.put(69,4);
        ok(m.top(215,63)==67,"ignore foliage above rooftop");
        m.put(75,3);
        ok(m.top(215,63)==75,"no tunneling through unknown liquid/solid");
        for(int y=87;y<119;y++) {
            m.put(y,1);
            ok(m.top(215,63)==215,"obstructed clearance");
            m.put(y,0);
        }
        Arrays.fill(m.type,(byte)1);
        ok(m.top(240,63)==240 && m.reads==1,"solid mountain");
        Arrays.fill(m.type,(byte)0);
        m.put(-52,1);
        ok(m.top(100,-51)==-52,"negative Y section clipping");
        System.out.println("fixtures: mountain, normal river, island rain, empty void, low bridge, roof/levee, foliage, all 32 obstructed positions and negative Y passed");
    }

    private static final int X=177*16, Z=-206*16, SIZE=112;
    private static final class Real implements Runoff.Terrain,SurfaceBand {
        final short[] height=new short[SIZE*SIZE];
        final byte[] top=new byte[SIZE*SIZE], empty=new byte[SIZE*SIZE], type=new byte[SIZE*SIZE*68];
        int active,cx,cz,missing;
        boolean legacy;
        Real(String file)throws IOException {
            try(var in=new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
                for(int k=0;k<SIZE*SIZE;k++) {
                    int x=in.readInt(),z=in.readInt(),i=id(x,z);
                    height[i]=in.readShort();empty[i]=in.readByte();top[i]=in.readByte();
                    in.readFully(type,68*i,68);
                }
                ok(in.read()==-1,"fixture size");
            }
        }
        int id(int x,int z) { return (z-Z)*SIZE+(x-X); }
        public boolean select(int chunkX,int chunkZ) {
            cx=chunkX;cz=chunkZ;
            boolean loaded=cx>=177 && cx<=183 && cz>=-206 && cz<=-200;
            if(!loaded)missing++;
            return loaded;
        }
        public boolean emptySection(int y) { return (empty[active] & (1<<((y>>4)-3)))!=0; }
        public boolean air(int x,int y,int z) { return type[active*68+y-51]==0; }
        public boolean blocks(int x,int y,int z) {
            byte c=type[active*68+y-51]; return c!=0 && c!=4;
        }
        int surface(int x,int z) {
            active=id(x,z);
            int raw=height[active];
            return (legacy?raw:SurfaceBand.top(this,x,z,raw,63,-64))+1;
        }
        public Runoff.Ground column(int x,int z) {
            if((x>>4)!=cx || (z>>4)!=cz || x<X || z<Z || x>=X+SIZE || z>=Z+SIZE)
                throw new AssertionError("read outside extracted loaded chunk");
            int y=surface(x,z)-1;
            byte b=height[active]==y ? top[active] : type[active*68+y-51];
            if(b==1)return new Runoff.Ground(y+1,false);
            if(b==2)return new Runoff.Ground(y+8f/9,true);
            return Runoff.Ground.WALL;
        }
    }

    private static void real(Real r) {
        int elevated=0, corrected=0, sources=0, unchanged=0;
        for(int x=X;x<X+SIZE;x++)for(int z=Z;z<Z+SIZE;z++){
            int raw=r.height[r.id(x,z)]+1;
            int sampled=r.surface(x,z);
            if(raw<120) {ok(raw==sampled,"low column changed");unchanged++;}
            else elevated++;
            if(raw!=sampled) {
                corrected++;
                if(r.type[r.active*68+sampled-52]==2)sources++;
            }
        }
        ok(r.surface(2889,-3246)==63,"source moved");
        ok(r.surface(2893,-3224)==63,"hidden sea");
        ok(r.surface(2898,-3226)==68,"tent canopy");
        ok(r.surface(2899,-3226)==64,"andesite floor");
        ok(r.surface(2890,-3226)==64,"pier");
        ok(SurfaceBand.top(r,2898,-3226,215,216,-64)==215,"upper source");
        System.out.printf(Locale.ROOT,"Strait cells=%d unchangedOrdinary=%d elevated=%d corrected=%d underIslandSources=%d seaTop=63 woolTop=68 andesiteTop=64 pierTop=64%n",
                SIZE*SIZE,unchanged,elevated,corrected,sources);
        ok(sources>2000 && corrected<=elevated,"actual sample count");
    }

    private static void replay(Real r,boolean legacy) {
        r.legacy=legacy;
        r.missing=0;
        var g=new Runoff(2889,63,-3246,Basin.Source.COAST,2);
        double peak=0,bank=0,roof=0,residual=0;
        int first=-1,covered=0;
        for(int t=0;t<=670;t++) {
            var w=new Runoff.Weather(t,100,1240,16,Math.clamp((t-100)/95.,0,1),-.229,-.973,true,false);
            g.step(r,w);
            Snapshot f=new Snapshot(g);
            if(t<=100)ok(f.wetCount()==0,"warning");
            if(first<0 && f.wet(2893,-3224))first=t;
            peak=Math.max(peak,f.depth(2893,-3224));
            bank=Math.max(bank,f.depth(2899,-3226));
            roof=Math.max(roof,f.depth(2898,-3226));
            ok(f.sample(2898.5,65.,-3225.5)==null,"wet under low canopy");
            if(t%100==0) {
                int count=0;
                for(int x=X;x<X+SIZE;x++)for(int z=Z;z<Z+SIZE;z++)
                    if (r.height[r.id(x,z)]>=119 && f.wet(x,z))count++;
                covered=Math.max(covered,count);
            }
            residual=Math.max(residual,Math.abs(f.residual()));
        }
        System.out.printf(Locale.ROOT,"%s at 670t hiddenSeaFirst=%d peakAdditional=%.4f landedBankPeak=%.4f canopyTopPeak=%.4f wetHighFootprint=%d unselectedRequests=%d maxResidual=%.3g%n",
                legacy?"legacy":"fixed",first,peak,bank,roof,covered,r.missing,residual);
        ok(legacy ? peak==0 && bank==0 && first<0 : peak>.1 && bank>.1 && first>100,"under-island transfer");
        ok(g.tiles<=49 && r.missing>0 && residual<1e-6,"out-of-bounds tile or mass");
    }

    public static void main(String[] args)throws IOException {
        negative();
        Real r=new Real(args[0]);
        real(r);
        replay(r,true);
        replay(r,false);
        System.out.println("STRAIT PASS "+checks+" assertions");
    }
}
