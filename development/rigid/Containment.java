package dynamics.rigid;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Seeded tumbling, wall impacts, body impacts and rest in a closed test chamber. */
public final class Containment {
    private static final int SIZE = 12;
    private static final RigidSolver.World CHAMBER = (x,y,z,out) -> {
        if (x == -1 || y == -1 || z == -1 || x == SIZE || y == SIZE || z == SIZE)
            out.box(x,y,z,x+1,y+1,z+1,.72,.18);
    };

    private static double clearance(RigidBody body) {
        // Project all eight corners independently of the solver's cached AABB.
        double low = Double.POSITIVE_INFINITY;
        Vector3d v = new Vector3d();
        for (int mask=0; mask<8; ++mask) {
            v.set((mask&1)==0?-.5:.5,(mask&2)==0?-.5:.5,(mask&4)==0?-.5:.5);
            body.rotation().transform(v).add(body.position());
            low = Math.min(low,Math.min(Math.min(v.x,v.y),v.z));
            low = Math.min(low,SIZE-Math.max(Math.max(v.x,v.y),v.z));
        }
        return low;
    }

    private static void chamber(long seed) {
        Random random = new Random(seed);
        var bodies = new ArrayList<RigidBody>();
        for (int i=0;i<36;++i) {
            int x=1+3*(i%4), y=2+3*(i/12), z=1+4*(i/4%3);
            var part = new RigidBody.Part(i,x,y,z,i%3==0?2.5:1,.64,.18,2);
            var b = new RigidBody(List.of(part));
            b.restore(b.position(),new Quaterniond().rotateXYZ(random.nextDouble(),random.nextDouble(),random.nextDouble()),
                new Vector3d(random.nextDouble(-2.2,2.2),random.nextDouble(-1.9,1.9),random.nextDouble(-2.2,2.2)),
                new Vector3d(random.nextDouble(-.38,.38),random.nextDouble(-.38,.38),random.nextDouble(-.38,.38)),0,0);
            bodies.add(b);
        }
        RigidSolver solver = new RigidSolver();
        double low = Double.POSITIVE_INFINITY;
        double sleepLow = Double.POSITIVE_INFINITY;
        int maxSteps = 0;
        long hits = 0;
        for (int tick=0;tick<150;++tick) {
            if (!solver.step(bodies,CHAMBER).isEmpty()) throw new AssertionError("single fractured");
            maxSteps = Math.max(maxSteps,solver.substeps());
            if (solver.substeps()>83 || solver.refinements()>16) throw new AssertionError("step bound");
            for (var b : bodies) {
                double gap = clearance(b);
                low = Math.min(low,gap);
                if (!(gap>=-.02) || !b.velocity().isFinite() || !b.angularVelocity().isFinite())
                    throw new AssertionError("seed="+seed+" t="+tick+" id="+b.parts().getFirst().key()+
                        " gap="+gap+" p="+b.position()+" v="+b.velocity());
                if (b.impact()>.15) ++hits;
                if (b.sleeping()) {
                    sleepLow = Math.min(sleepLow,gap);
                    if (!b.grounded() || gap<-.004) throw new AssertionError("unsafe sleep "+gap);
                }
            }
        }
        long asleep = bodies.stream().filter(RigidBody::sleeping).count();
        if (hits<36 || asleep<18) throw new AssertionError("chamber did not settle");
        System.out.printf("PASS chamber seed=%d count=%d ticks=150 hits=%d peakSteps=%d minClearance=%.6f minSleepClearance=%.6f sleeping=%d%n",
            seed,bodies.size(),hits,maxSteps,low,sleepLow,asleep);
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        for (long seed : new long[]{71L,191L,911L}) chamber(seed);
    }
}
