package tempest.hydro;
import java.util.*;
import tempest.Basin;
public class SurfaceReview {
    public static double triangulate(double[] h,double x,double z) {
        double sx=Math.floor(2*x)/2,sz=Math.floor(2*z)/2;
        double u=2*(x-sx),v=2*(z-sz);
        double total=0;
        for(int j=0;j<=1;j++)for(int i=0;i<=1;i++){
            double cornerX=sx+i*.5,cornerZ=sz+j*.5;
            double height=h[0]*(1-cornerX)*(1-cornerZ)+h[1]*cornerX*(1-cornerZ)+h[2]*(1-cornerX)*cornerZ+h[3]*cornerX*cornerZ;
            double weight=switch(2*j+i){
                case 0->Math.max(0.,1-u-v);
                case 1->Math.min(u,1-v);
                case 2->Math.min(1-u,v);
                default->Math.max(0.,u+v-1);
            };
            total+=height*weight;
        }
        return total;
    }
    static void verify(int x0,int z0) {
        var s=SurfaceScene.make(x0,z0);
        var rng=new Random(45);
        double[] worst={0,0,0};int[] count={0,0};
        s.forEach((x,z,bed,h,vx,vz)->{
            var levels=new double[4];
            for(int k=0;k<4;k++){
                double corner=s.corner(x,z,k&1,k>>1);
                if(!(corner>bed&&corner<=s.maxY()+1.e-4))throw new AssertionError("bad vertex");
                levels[k]=corner;
            }
            for(int axis=0;axis<2;axis++){
                int a=x+1-axis,b=z+axis;
                if(!s.wet(a,b)||s.surface(a,b)<=bed||s.bed(a,b)>=bed+h)continue;
                count[1]++;
                for(int k=0;k<2;k++){
                    double left=s.corner(x,z,axis==0?1:k,axis==0?k:1);
                    double right=s.corner(a,b,axis==0?0:k,axis==0?k:0);
                    worst[1]=Math.max(worst[1],Math.abs(left-right));
                }
            }
            for(int i=0;i<70;i++){
                double px=x+(i<2?i*.5:rng.nextDouble()),pz=z+(i<2?i*.5:rng.nextDouble());
                double expected=triangulate(levels,px-x,pz-z);
                var c=s.column(px,pz);
                if(c==null||c.surface()!=s.surface(px,pz)||s.sample(px,c.surface(),pz)!=null
                  ||s.sample(px,Math.nextDown(c.surface()),pz)==null||s.sample(px,Math.nextDown((double)bed),pz)!=null)
                  throw new AssertionError("surface/contact mismatch");
                worst[0]=Math.max(worst[0],Math.abs(c.surface()-expected));
                worst[2]=Math.max(worst[2],Math.abs(c.surface()-s.surface(x,z)));
                count[0]++;
            }
        });
        if(worst[1]>0||worst[0]>1.e-4)throw new AssertionError("discrepancy "+Arrays.toString(worst));
        System.out.printf("scene (%d,%d) point checks=%d seam pairs=%d meshHeightError=%.8g seamError=%.7f maxPointVsAverage=%.4f%n",
            x0,z0,count[0],count[1],worst[0],worst[1],worst[2]);
    }
    public static void main(String[] args){verify(0,0);verify(-29999001,29999015);}
}
