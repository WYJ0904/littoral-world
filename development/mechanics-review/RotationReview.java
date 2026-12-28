import java.util.*;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
public final class RotationReview {
    static void faceImpulse(double j){
        var s=new RigidSolver();var b=BodyReview.cube(1,.5,3.5,.5,1,0,0,0);
        b.impulse(j,j,0,.5-.46,3.5,.5);
        var initial=new Quaterniond(b.rotation());
        s.step(List.of(b),BodyReview.EMPTY);
        var actualMid=new Quaterniond().rotateZ(.5*b.angularVelocity().z()).transform(new Vector3d(1,0,0));
        var renderedMid=initial.slerp(b.rotation(),.5).normalize().transform(new Vector3d(1,0,0));
        System.out.printf("movingFace j=%.3f wz=%.6f expectedMidXY=(%.6f,%.6f) shortestArcXY=(%.6f,%.6f) dot=%.7f%n",j,b.angularVelocity().z(),actualMid.x,actualMid.y,renderedMid.x,renderedMid.y,actualMid.dot(renderedMid));
    }
    public static void main(String[] args){Locale.setDefault(Locale.ROOT);faceImpulse(.75);faceImpulse(1.35);faceImpulse(1.48);}
}
