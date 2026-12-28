import java.util.*;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
public final class NearLimits {
    static void corner(int n){
        var s=new RigidSolver();
        var a=new ArrayList<RigidBody>();var b=BodyReview.cube(0,-.54,1.42,.5,1,.9,.94,0);a.add(b);
        for(int i=1;i<=n;i++)a.add(BodyReview.cube(i,4.5+3*i,1.5+.002*i,.5,1,0,-.96,0));
        s.step(a,(x,y,z,o)->{if(y==0&&z==0&&(x==0||x>3))o.box(x,0,z,x+1,1,z+1,.6,.1);});
        System.out.printf("earlierImpacts=%d refinements=%d steps=%d affectedImpact=%.7f vx=%.7f vy=%.7f%n",n,s.refinements(),s.substeps(),b.impact(),b.velocity().x(),b.velocity().y());
    }
    static void spin(boolean extra){
        var s=new RigidSolver();var a=new ArrayList<RigidBody>();
        var b=BodyReview.cube(0,.5,1+Math.sqrt(.5)-.002,.5,1,0,.04,0);
        b.restore(b.position(),new Quaterniond().rotateZ(Math.PI/4-.1),b.velocity(),new Vector3d(0,0,.2),0,0);
        a.add(b);
        if(extra)a.add(BodyReview.cube(1,12,12,12,1,2,.04,0));
        s.step(a,BodyReview.FLOOR);
        System.out.printf("rotating extra=%s maxMidStepOverlap=.002 steps=%d contacts=%d impact=%.7f finalOmega=%.7f%n",extra,s.substeps(),s.contacts(),b.impact(),b.angularVelocity().z());
    }
    static void mixed(int n){
        var s=new RigidSolver();var b=BodyReview.cube(0,.5,1.5,.5,1,1.2,0,0);
        double dy=0,dz=0;
        for(int i=0;i<80;i++){
            s.step(List.of(b),(x,y,z,o)->{if(y==0)o.box(x,y,z,x+1,y+1,z+1,n==0?0:(x%2==0?.035:.56),x%2==0?.09:.17);});
            dy=Math.max(dy,Math.abs(b.position().y()-1.5));dz=Math.max(dz,Math.abs(b.position().z()-.5));
        }
        System.out.printf("alternatingFloor mode=%d travel=%.6f dy=%.6f dz=%.6f vx=%.6f%n",n,b.position().x()-.5,dy,dz,b.velocity().x());
    }
    public static void main(String[] args){
        Locale.setDefault(Locale.ROOT);
        for(int n:new int[]{0,8,15,16,17,20})corner(n);
        spin(false);spin(true);mixed(0);mixed(1);
    }
}
