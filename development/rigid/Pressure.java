package dynamics.rigid;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public final class Pressure {
    static final RigidSolver.World FLOOR = (x,y,z,out) -> {
        if (y == -1) out.box(x,y,z,x+1,0,z+1,.73,.105);
    };
    static RigidBody cube(int x,int y,int z) {
        return new RigidBody(List.of(new RigidBody.Part((((long)x)<<32) ^ (y<<12) ^ z,x,y,z,
            1,.56,.17,.8)));
    }
    static double ground(RigidBody b) {
        return b.position().y()-b.extent.y;
    }
    static void run(int count,int layers,int step,int ticks, boolean retire) {
        var bodies = new ArrayList<RigidBody>();
        var solver = new RigidSolver();
        var rng = new Random(52918);
        for (int i=0;i<count;++i) {
            int side = (int)Math.sqrt((double)count/layers);
            int x = (i/layers)%side, z = i/layers/side, y = i%layers;
            var b = cube(x*step,4+y*step,z*step);
            if (step>1) {
                b.restore(b.position(),new Quaterniond().rotateXYZ(rng.nextDouble(),rng.nextDouble(),rng.nextDouble()),
                    new Vector3d(rng.nextDouble()*.16-.08,rng.nextDouble()*.2,rng.nextDouble()*.16-.08),
                    new Vector3d(rng.nextDouble()*.35-.175,rng.nextDouble()*.35-.175,rng.nextDouble()*.35-.175),0,0);
            }
            bodies.add(b);
        }
        System.out.printf("Grid n=%d layers=%d spacing=%d retire=%b%n",count,layers,step,retire);
        double[] ms = new double[ticks];
        double minGround = 5, minSleep = 5;
        int done = 0, i = 0, maxContacts = 0, maxSteps = 0;
        for (; i<ticks && !bodies.isEmpty();++i) {
            long before = System.nanoTime();
            solver.step(bodies,FLOOR);
            ms[i] = (System.nanoTime()-before)*1e-6;
            maxContacts = Math.max(maxContacts,solver.contacts());
            maxSteps = Math.max(maxSteps,solver.substeps());
            int asleep = 0;
            double maxSpeed = 0;
            for (var b : bodies) {
                minGround = Math.min(minGround,ground(b));
                maxSpeed = Math.max(maxSpeed,b.speed());
                if (!b.position().isFinite() || !b.rotation().isFinite() || !b.velocity().isFinite() ||
                        !b.angularVelocity().isFinite() || ground(b)<-.02)
                    throw new AssertionError("nonfinite or buried "+b.position()+" "+ground(b));
                if (b.sleeping()) {
                    ++asleep;
                    minSleep = Math.min(minSleep,ground(b));
                    if (!b.grounded() || ground(b)<-.004) throw new AssertionError("unsafe rest");
                }
            }
            if (i==0 || i%10==9 || i==14 || i==15 || i==16 || i==17)
                System.out.printf("t=%03d %6.2f ms awake=%3d resting=%3d vmax=%.3f sub=%d contacts=%d reads=%d minFloor=%.5f%n",
                    i+1,ms[i],bodies.size()-asleep,asleep+done,maxSpeed,solver.substeps(),solver.contacts(),solver.worldReads(),minGround);
            if (retire) {
                bodies.removeIf(RigidBody::sleeping);
                done += asleep;
            } else if (asleep == bodies.size()) { ++i; break; }
        }
        double avg = Arrays.stream(ms,0,i).average().orElseThrow();
        Arrays.sort(ms,0,i);
        long settled = done + bodies.stream().filter(RigidBody::sleeping).count();
        if (maxSteps>83 || settled<(step==2 ? count*3/4 : count)) throw new AssertionError("unstable pile or step count");
        System.out.printf("PASS grid n=%d layers=%d spacing=%d ticks=%d settled=%d meanMs=%.3f p50Ms=%.3f p95Ms=%.3f peakMs=%.3f contactsMax=%d substepsMax=%d minGround=%.5f sleepingMin=%.5f%n",
            count,layers,step,i,settled,avg,ms[i/2],ms[(int)(.95*i)],ms[i-1],maxContacts,maxSteps,minGround,minSleep);
    }
    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        run(64,1,3,80,true);
        run(256,1,1,80,false);
        run(256,4,1,80,false);
        run(256,1,3,120,true);
        run(128,2,2,160,false);
    }
}
