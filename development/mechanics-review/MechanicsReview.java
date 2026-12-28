import java.util.*;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
import dynamics.structure.Frame;
import dynamics.structure.Frame.*;
public final class MechanicsReview {
    private static final RigidSolver.World EMPTY=(x,y,z,o)->{};
    private static final RigidSolver.World BOX=(x,y,z,o)->{if(x==0&&y==0&&z==0)o.box(0,0,0,1,1,1,.6,.1);};
    private static final RigidSolver.World FLOOR=(x,y,z,o)->{if(y==0)o.box(x,0,z,x+1,1,z+1,.6,.1);};
    private static RigidBody cube(long id,double x,double y,double z,double vx,double vy,double vz){
        RigidBody b=new RigidBody(List.of(new RigidBody.Part(id,0,0,0,1,.56,.17,.8)));
        b.restore(new Vector3d(x,y,z),new Quaterniond(),new Vector3d(vx,vy,vz),new Vector3d(),0,0);
        return b;
    }
    private static void corner(boolean extra, boolean dynamic){
        var s=new RigidSolver();
        var b=cube(1,-.54,1.42,.5,.9,.94,0);
        var bodies=new ArrayList<RigidBody>();bodies.add(b);
        if(dynamic)bodies.add(cube(2,.5,.5,.5,0,.04,0));
        if(extra)bodies.add(cube(3,50.5,50.5,50.5,8,.04,0));
        s.step(bodies,dynamic?EMPTY:BOX);
        System.out.printf("corner_dynamic=%s extra=%s overlapAt1over15=.02 contacts=%d steps=%d x=%.8f y=%.8f vx=%.8f vy=%.8f%n",dynamic,extra,s.contacts(),s.substeps(),b.position().x(),b.position().y(),b.velocity().x(),b.velocity().y());
    }
    private static void gravity(boolean extra){
        var s=new RigidSolver();
        var b=cube(4,.5,100.5,.5,0,0,0);
        var bodies=new ArrayList<RigidBody>();bodies.add(b);
        if(extra)bodies.add(cube(5,50.5,50.5,50.5,8,.04,0));
        double e=0;
        for(int i=1;i<=60;i++){
            s.step(bodies,EMPTY);
            e=Math.max(e, Math.abs(b.position().y()-(100.5-.02*i*(i+1))));
        }
        System.out.printf("gravity extra=%s maxError=%.4g finalVy=%.9f%n",extra,e,b.velocity().y());
    }
    private static void friction(double f) {
        var s=new RigidSolver();
        var b=cube(6,.5,1.5,.5,1.2,0,0);
        RigidSolver.World floor=(x,y,z,o)->{if(y==0)o.box(x,0,z,x+1,1,z+1,f,.1);};
        double dz=0,dy=0;
        for(int i=0;i<80;i++) {
            s.step(List.of(b),floor);
            dz=Math.max(dz,Math.abs(b.position().z()-.5));
            dy=Math.max(dy,Math.abs(b.position().y()-1.5));
        }
        System.out.printf("floorFriction=%.3f travel=%.6f driftZ=%.6f driftY=%.6f finalVx=%.7f sleep=%s%n",f,b.position().x()-.5,dz,dy,b.velocity().x(),b.sleeping());
    }
    private static void frame(int span,int slots,boolean twoEnds){
        var prior=new LinkedHashMap<Point,Member>();
        var after=new LinkedHashMap<Point,Member>();
        var anchor=new Member(1,.8,true,0,0);
        var beam=new Member(1,.8,false,0,0);
        for(int i=0;i<=span;i++){
            var p=new Point(i,0,0);
            prior.put(p,i==0||i==span?anchor:beam);
            after.put(p,twoEnds&&i==0?anchor:beam);
        }
        var result=Frame.solve(prior,after,slots);
        System.out.printf("beam span=%d slots=%d retainedAnchor=%s peak=%.2f fractures=%d groups=%s remaining=%s limited=%s%n",span,slots,twoEnds,result.peak(),result.fractures(),result.fragments().stream().map(f->f.cells().size()).toList(),result.remaining(),result.limited());
    }
    private static void perf(int count,boolean sliding){
        var s=new RigidSolver();
        var bodies=new ArrayList<RigidBody>();
        for(int i=0;i<count;i++)bodies.add(cube(i,4*(i%16)+.5,sliding?1.5:10.5,4*(i/16)+.5,sliding?1.2:0,sliding?0:-2,0));
        var ran=new double[11];
        int maxReads=0,maxContacts=0,maxSteps=0;
        for(int i=0;i<ran.length;i++) {
            for(var b:bodies)b.restore(new Vector3d(4*(b.parts().getFirst().key()%16)+.5,sliding?1.5:10.5,4*(b.parts().getFirst().key()/16)+.5),new Quaterniond(),new Vector3d(sliding?1.2:0,sliding?0:-2,0),new Vector3d(),0,0);
            long t=System.nanoTime();s.step(bodies,FLOOR);ran[i]=(System.nanoTime()-t)*1e-6;
            maxReads=Math.max(maxReads,s.worldReads());maxContacts=Math.max(maxContacts,s.contacts());maxSteps=Math.max(maxSteps,s.substeps());
        }
        Arrays.sort(ran);
        System.out.printf("perf count=%d sliding=%s worldReads=%d contacts=%d steps=%d medianMs=%.3f bestMs=%.3f%n", count,sliding,maxReads,maxContacts,maxSteps,ran[5],ran[0]);
    }
    public static void main(String[] args){
        Locale.setDefault(Locale.ROOT);
        for(boolean extra:new boolean[]{false,true}){
            gravity(extra);corner(extra,false);corner(extra,true);
        }
        for(double f:new double[]{0,.035,.56,.9})friction(f);
        for(int n:new int[]{3,5,6,10,19}){frame(n,16,true);frame(n,16,false);}
        for(int c:new int[]{96,320}){perf(c,false);perf(c,true);}
    }
}
