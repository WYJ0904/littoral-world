package tempest.hydro;
import java.util.Arrays;
import tempest.Basin;
import static tempest.hydro.FloodReview.*;
public final class QualityReview {
    static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void compare(Runoff a,Runoff b) {
        int n=a.tiles*256;
        require(a.tiles==b.tiles && a.added==b.added && a.volume==b.volume && a.active==b.active
             && a.feed.size==b.feed.size && a.exported==b.exported && a.drainEnd==b.drainEnd
             && Arrays.equals(a.x0,0,a.tiles,b.x0,0,b.tiles)&&Arrays.equals(a.z0,0,a.tiles,b.z0,0,b.tiles)
             && Arrays.equals(a.depth,0,n,b.depth,0,n) && Arrays.equals(a.qx,0,n,b.qx,0,n)
             && Arrays.equals(a.qz,0,n,b.qz,0,n) && Arrays.equals(a.vx,0,n,b.vx,0,n)
             && Arrays.equals(a.vz,0,n,b.vz,0,n),"different before cap at "+a.age);
    }
    static class TierTerrain extends MapDef {
        int tick;
        Basin.Source source;
        TierTerrain(Basin.Source source){this.source=source;}
        public boolean select(int cx,int cz){return super.select(cx,cz)&&!(cx==0&&cz==1&&tick>=118&&tick<126);}
        public Runoff.Ground at(int x,int z){
            if(x==4&&z==-3&&tick>=100&&tick<115)return HIGH;
            if(source==Basin.Source.RIVER&&Math.abs(x)<5)return WATER;
            if(source==Basin.Source.COAST&&x<=0)return WATER;
            if(source==Basin.Source.RAIN)return new Runoff.Ground((float)Math.max(-18,Math.floorDiv(-x,6)),false);
            return LOW;
        }
    }
    static void run(Basin.Source src,boolean preload){
        int[] limit={128,192,256},max={0,0,0},reached={-1,-1,-1};
        int[] identical={0,0},seeded={0,0,0};
        var g=new Runoff[3];
        var t=new TierTerrain(src);
        for(int j=0;j<3;j++){
            g[j]=new Runoff(0,0,0,src,j+1);
            require(g[j].tileLimit==limit[j]&&g[j].depth.length==256*limit[j],"allocation");
        }
        int stop=preload?165:210;
        double[] inputs=new double[3];
        double residual=0;
        for(int age=0;age<=1000;age++){
            t.tick=age;
            long load=(age%80<14?80:age%80<36?55:15)*1000000L;
            for(int j=0;j<3;j++){
                var a=g[j];
                int before=a.tiles;
                if(age==100||age==115)a.changed(4,-3);
                if(age==stop)inputs[j]=a.added;
                if(preload&&age<stop){
                    // A controlled wet frontier accelerates the budget transition for a small offline test.
                    for(int k=seeded[j]*256;k<a.tiles*256;k++)if(a.bed[k]<10){
                        a.depth[k]+=.75;
                        a.added+=.75;
                    }
                    seeded[j]=a.tiles;
                }
                a.step(t,new Runoff.Weather(age,20,1200,preload?0:6,1,.8,.6,true,age>=stop),load);
                if(age>20&&age<stop)require(a.tiles-before<=(load>=70000000L?1:load>=45000000L?2:3),"throttle");
                require(a.tiles<=a.tileLimit&&a.peakSpeed<.36001,"physical limit");
                if(a.tiles==a.tileLimit&&reached[j]<0)reached[j]=age;
                if(age>=stop)require(a.added==inputs[j],"supply after stop");
                max[j]=Math.max(max[j],a.active);
                residual=Math.max(residual,Math.abs(a.residual));
                if(age%24==0||age==stop||age==reached[j]){
                    var s=new Snapshot(a);
                    require(s.wetCount()==a.active&&s.wetCount()<=a.tileLimit*256,"snapshot range");
                    if(age>=stop||!preload)check(a);
                }
            }
            for(int j=0;j<2;j++)if(g[j].tiles<limit[j]){compare(g[j],g[j+1]);identical[j]++;}
            if(g[0].finished&&g[1].finished&&g[2].finished)break;
        }
        require(residual<1.e-6&&max[0]>0,"budget residual");
        for(int j=0;j<3;j++)require(g[j].finished&&g[j].volume==0&&(!preload||reached[j]>=0),"termination");
        System.out.printf("%s%s identical ticks low/medium and medium/high=%s cap ticks=%s peak wet=%s clear ages=[%d,%d,%d] max residual=%.5g%n",src,preload?" seeded frontier":"",Arrays.toString(identical),Arrays.toString(reached),Arrays.toString(max),g[0].age,g[1].age,g[2].age,residual);
    }
    public static void main(String... args){
        for(var src:Basin.Source.values())run(src,false);
        run(Basin.Source.COAST,true);
    }
}
