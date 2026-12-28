package dynamics.visual;

import java.util.List;
import dynamics.Dynamics.Pose;
import dynamics.Dynamics.Sample;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public final class VisualReview {
    static Pose pose(double x,double y,double z,Quaterniond q) {
        return new Pose(x,y,z,q.x,q.y,q.z,q.w);
    }
    static void check(double j){
        var b=new RigidBody(List.of(new RigidBody.Part(1,0,3,0,1,.56,.17,.8)));
        var a=new Quaterniond(b.rotation());
        b.impulse(j,j,0,.5-.46,3.5,.5);
        new RigidSolver().step(List.of(b),(x,y,z,out)->{});
        var p=b.position();
        var sample=new Sample(1,null,pose(.5,3.5,.5,a),pose(p.x(),p.y(),p.z(),new Quaterniond(b.rotation())),new Vec3(0,0,0));
        var renderer=new RigidMotion();
        double maxErr=0;
        for(int i=1;i<20;i++){
            float t=i/20f;var at=renderer.interpolate(sample,t);
            var visual=new Quaterniond(at.qx(),at.qy(),at.qz(),at.qw()).transform(new Vector3d(1,0,0));
            var physical=new Quaterniond().rotateZ(t*b.angularVelocity().z()).transform(new Vector3d(1,0,0));
            maxErr=Math.max(maxErr,physical.distance(visual));
        }
        System.out.printf("actualInterpolation j=%.3f omega=%.6f maxAxisDistance=%.9f%n",j,b.angularVelocity().z(),maxErr);
    }
    static void clock(){
        var r=new RigidMotion();
        var p=pose(0,0,0,new Quaterniond());var s=List.of(new Sample(1,null,p,p,new Vec3(0,0,0)));
        float a=r.advance(s,1000,1010,50,false);
        float b=r.advance(s,1000,1020,50,false);
        float c=r.advance(s,1000,1025,50,true);
        float d=r.advance(s,1000,3200,50,true);
        float e=r.advance(s,1000,3300,50,false);
        float f=r.advance(s,1000,3310,50,false);
        float g=r.advance(s,1000,3700,50,false);
        System.out.printf("publication first=%.3f next=%.3f paused=%.3f same=%.3f resumed=%.3f after=%.3f late=%.3f%n",a,b,c,d,e,f,g);
    }
    public static void main(String[] args){
        java.util.Locale.setDefault(java.util.Locale.ROOT);
        check(.75);check(1.35);check(1.48);clock();
    }
}
