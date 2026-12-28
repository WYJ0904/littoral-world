package dynamics.rigid;
import java.util.*;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** A sampled Run E block pose, tested against synthetic rectangular groups.
 * Only the reference point and orientation came from the log. */
public final class RestWatch {
    static final Quaterniond ROT = new Quaterniond(-.70558657709249,-.705630574219829,.04599760680220886,.04601407525494431);
    static final Vector3d POS = new Vector3d(52.334749847669,96.4998577903955,-49.28625571363008);
    static RigidBody shape(int height,int depth,int width) {
        var parts=new ArrayList<RigidBody.Part>();
        for(int x=0;x<height;++x) for(int y=0;y<depth;++y) for(int z=0;z<width;++z)
            parts.add(new RigidBody.Part(20+parts.size(),x,y,z,1,.56,.17,.8));
        var b=new RigidBody(parts);
        Vector3d diff=new Vector3d(b.position()).sub(.5,.5,.5);
        var c=ROT.transform(diff).add(POS);
        b.restore(c,ROT,new Vector3d(-.00006,0,.000428),new Vector3d(0,.00026,0),398,0);
        return b;
    }
    static final RigidSolver.World FLOOR=(x,y,z,out)->{
        if(y==95)out.box(x,y,z,x+1,96,z+1,.73,.105);
    };
    static void run(int h,int d,int w, boolean verbose) {
        var b=shape(h,d,w); var s=new RigidSolver();
        int t=0,air=0,fast=0,deep=0,good=0;
        double drift=0,peak=0;
        for(;t<180&&!b.sleeping();++t) {
            s.step(List.of(b),FLOOR);
            if(!b.grounded())++air;
            if(b.speed()>=.012)++fast;
            if(b.penetration>=.004)++deep;
            good=Math.max(good,b.restTicks());
            var p=b.center(b.parts().getFirst());
            drift=Math.max(drift,p.distance(POS));
            peak=Math.max(peak,b.speed());
            if(verbose && t<45)System.out.printf("t=%d rest=%d G=%b speed=%.6f dep=%.6f cnt=%d dy=%.6f vx=%.6f vy=%.6f vz=%.6f wx=%.6f wy=%.6f wz=%.6f%n",
                t+1,b.restTicks(),b.grounded(),b.speed(),b.penetration,s.contacts(),p.y-96.5,b.velocity.x,b.velocity.y,b.velocity.z,b.omega.x,b.omega.y,b.omega.z);
        }
        System.out.printf("h=%d d=%d w=%d t=%d air=%d fast=%d deep=%d best=%d drift=%.6f peak=%.6f%n",h,d,w,t,air,fast,deep,good,drift,peak);
        if (!b.sleeping() || t>36 || drift>.01) throw new AssertionError("unsettled floor contact");
    }
    public static void main(String[] a) {
        Locale.setDefault(Locale.ROOT);
        if (a.length>0) run(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),true);
        else {
            int count=0;
            for(int h=1;h<=8;++h)for(int d=1;d<=5;++d)for(int w=1;w<=8;++w)if(h*d*w<=16) {
                run(h,d,w,false);
                ++count;
            }
            System.out.printf("PASS sampled pose / %d synthetic support groups%n",count);
        }
    }
}
