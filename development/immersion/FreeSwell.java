import tempest.boats.Hull;
import java.util.*;
/** Starting phases on an open ocean. Sample actual hull response with drift and rudder active. */
public class FreeSwell {
    public static void main(String[] args){
        int runs=0,warnings=0,tips=0;
        Map<Integer,Integer> angles=new TreeMap<>();
        int best=1000;
        for(int i=0;i<32;i++)for(int j=0;j<32;j++)for(int k=-60;k<=60;k+=5){
            double x=i*Math.TAU/32/.36,z=j*Math.TAU/32/.52,y=62.66,vx=0,vy=0,vz=0,yaw=k,turn=0;
            var m=new Hull.Stability();
            Hull.Surface last=null;
            boolean warned=false;
            ++runs;
            for(int t=0;t<80;t++){
                var surface=Hull.ocean(x+.9*vx,z+.9*vz,yaw,62.8888888888,1,0,.68,.05*t,1,true);
                var e=m.tick(surface,yaw,true);
                if(e==Hull.Stability.Event.WARN && !warned){warnings++;warned=true;}
                if(e==Hull.Stability.Event.CAPSIZE){
                    angles.merge(k,1,Integer::sum);tips++;
                    if(!warned)throw new AssertionError("unannounced ejection");
                    if(t<best){best=t;System.out.printf(Locale.ROOT,"t=%d heading=%d firstPhase=%.4f secondary=%.4f%n",t,k,i*Math.TAU/32,j*Math.TAU/32);}
                    break;
                }
                var step=Hull.step(surface,last,y,vy,yaw,2,true,false);
                turn=turn*.9+step.rudder();yaw+=turn;
                vx=vx*.9+step.impulseX();vz=vz*.9+step.impulseZ();vy=step.vertical();
                x+=vx;y+=vy;z+=vz;last=surface;
            }
        }
        System.out.println("runs="+runs+" warned="+warnings+" spilled="+tips+" by heading="+angles);
    }
}
