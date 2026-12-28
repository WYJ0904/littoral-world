import java.util.*;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
public final class ReboundReview {
    static void bounce(double aboveMass,double rest,double gap,boolean reverse){
        var s=new RigidSolver();
        var bottom=BodyReview.cube(1,.5,1.5,.5,1,0,-.96,0);
        var top=BodyReview.cube(2,.5,2.5+gap,.5,aboveMass,0,.04,0);
        var a=reverse?List.of(top,bottom):List.of(bottom,top);
        s.step(a,(x,y,z,o)->{if(y==0)o.box(x,0,z,x+1,1,z+1,.6,rest);});
        double gain=bottom.velocity().lengthSquared()+aboveMass*top.velocity().lengthSquared();
        System.out.printf("rebound topMass=%.1f eFloor=%.3f gap=%.5f reverse=%s energyRatio=%.7f bottomVy=%.5f topVy=%.5f%n",aboveMass,rest,gap,reverse,gain,bottom.velocity().y(),top.velocity().y());
    }
    public static void main(String[] args){
        Locale.setDefault(Locale.ROOT);
        for(double m:new double[]{1,7.8,19.3})for(double e:new double[]{.105,.92})for(double gap:new double[]{0,.001,.02})bounce(m,e,gap,false);
        bounce(19.3,.92,0,true);
    }
}
