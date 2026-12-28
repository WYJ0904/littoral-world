import java.util.*;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
public final class StackTrace {
    public static void main(String[] args){
        Locale.setDefault(Locale.ROOT);
        for(int n:new int[]{14,8}){
            var s=new RigidSolver();var a=new ArrayList<RigidBody>();
            for(int i=0;i<n;i++)a.add(BodyReview.cube(i,.5,1.5+i,.5,n==8&&i%2==1?19.3:1,0,0,0));
            for(int j=1;j<=20;j++){
                s.step(a,BodyReview.FLOOR);
                var first=a.getFirst(); var top=a.getLast();
                System.out.printf("n=%d tick=%d grounded=%d contact=%d rest=%d..%d vy=(%.6f,%.6f) baseY=%.7f topY=%.7f%n",n,j,a.stream().filter(RigidBody::grounded).count(),s.contacts(),first.restTicks(),top.restTicks(),first.velocity().y(),top.velocity().y(),first.position().y(),top.position().y());
            }
        }
    }
}
