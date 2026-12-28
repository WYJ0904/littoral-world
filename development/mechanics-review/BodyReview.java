import java.util.*;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
public final class BodyReview {
    static final RigidSolver.World EMPTY=(x,y,z,o)->{};
    static final RigidSolver.World FLOOR=(x,y,z,o)->{if(y==0)o.box(x,0,z,x+1,1,z+1,.73,.105);};
    static RigidBody cube(int id,double x,double y,double z,double m,double vx,double vy,double vz){
        var b=new RigidBody(List.of(new RigidBody.Part(id,0,0,0,m,.56,.17,.8)));
        b.restore(new Vector3d(x,y,z),new Quaterniond(),new Vector3d(vx,vy,vz),new Vector3d(),0,0);
        return b;
    }
    static void stack(int n,boolean reverse){
        var s=new RigidSolver(); var a=new ArrayList<RigidBody>();
        for(int i=0;i<n;i++)a.add(cube(i,.5,1.5+i,.5,1,0,0,0));
        if(reverse)Collections.reverse(a);
        double error=0;
        for(int j=0;j<40;j++){
            s.step(a,FLOOR);
            for(var b:a) error=Math.max(error,Math.abs(b.position().y()-1.5-b.parts().getFirst().key()));
        }
        long sleeping=a.stream().filter(RigidBody::sleeping).count();
        s.step(a,EMPTY);
        System.out.printf("stack n=%d reverse=%s maxErr=%.7f sleeping=%d afterRemovalGrounded=%d vyTop=%.6f%n",n,reverse,error,sleeping,a.stream().filter(RigidBody::grounded).count(),a.get(reverse?0:n-1).velocity().y());
    }
    static void floor(double h,boolean narrow){
        var s=new RigidSolver(); var b=cube(10,.5,6.5,.5,1,0,-7,0);
        RigidSolver.World surface=(x,y,z,o)->{if(x==0&&y==0&&z==0)o.box(narrow?.375:0,0,narrow?.375:0,narrow?.625:1,h,narrow?.625:1,.73,.105);};
        double min=100,impact=0;
        for(int j=0;j<120;j++){
            s.step(List.of(b),surface);min=Math.min(min,b.position().y()-.5-h);impact=Math.max(impact,b.impact());
        }
        System.out.printf("surface h=%.5f narrow=%s minGap=%.8f yFinal=%.8f sleeping=%s impact=%.4f%n",h,narrow,min,b.position().y(),b.sleeping(),impact);
    }
    static void centered(double ma,double mb){
        var s=new RigidSolver(); var a=cube(1,-1,.5,.5,ma,1,.04,0); var b=cube(2,1,.5,.5,mb,-1,.04,0);
        s.step(List.of(a,b),EMPTY);
        double px=ma*a.velocity().x()+mb*b.velocity().x(),e=(b.velocity().x()-a.velocity().x())/2;
        System.out.printf("normal mA=%.2f mB=%.2f pxErr=%.4g restitution=%.7f spinTotal=%.5g%n",ma,mb,Math.abs(px-(ma-mb)),e,a.angularVelocity().length()+b.angularVelocity().length());
    }
    static void torque(){
        var b=cube(1,.5,.5,.5,2.5,0,0,0);b.impulse(1,0,0,.5,1,.5);
        System.out.printf("oneCube vx=%.7f expected=.4 wz=%.7f expected=-1.2%n",b.velocity().x(),b.angularVelocity().z());
    }
    static Vector3d angularMomentum(RigidBody b){
        var L=new Vector3d();
        for(var p:b.parts()){
            var r=b.center(p).sub(b.position());
            L.add(new Vector3d(b.angularVelocity()).mul(p.mass()/6));
            L.add(new Vector3d(r).cross(new Vector3d(b.angularVelocity()).cross(r)).mul(p.mass()));
        }
        return L;
    }
    static void freeRotor(int n){
        var parts=new ArrayList<RigidBody.Part>();
        for(int i=0;i<n;i++)parts.add(new RigidBody.Part(i,i/2,i%2,0,i%3==0?2.5:1,.56,.17,100));
        var s=new RigidSolver(); var b=new RigidBody(parts);
        b.restore(b.position(),new Quaterniond().rotateXYZ(.3,1,-.6),new Vector3d(),new Vector3d(.15,.1,.23),0,0);
        var L0=angularMomentum(b);double E0=L0.dot(b.angularVelocity());double dL=0,dE=0;
        for(int i=0;i<100;i++){
            s.step(List.of(b),EMPTY);
            var L=angularMomentum(b);dL=Math.max(dL,L.distance(L0)/L0.length());dE=Math.max(dE,Math.abs(L.dot(b.angularVelocity())/E0-1));
        }
        System.out.printf("rotor n=%d maxRelAngularMomentum=%.4g maxRelEnergy=%.4g%n",n,dL,dE);
    }
    public static void main(String[] args){
        Locale.setDefault(Locale.ROOT);
        for(int n:new int[]{2,8,16,32})for(boolean reverse:new boolean[]{false,true})stack(n,reverse);
        for(double h:new double[]{.0625,.5,1,1.5})floor(h,h==1.5);
        centered(1,1);centered(19.3,.95);torque();freeRotor(4);freeRotor(16);
    }
}
