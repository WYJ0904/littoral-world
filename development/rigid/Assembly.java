package dynamics.rigid;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Random;
import org.joml.Vector3d;

/** A mixed-material release of 120 persistent keys in fifteen 2x2x2 aggregates. */
public final class Assembly {
    private static final RigidSolver.World FLOOR = (x,y,z,out) -> {
        if (y==-1) out.box(x,-1,z,x+1,0,z+1,.73,.105);
        if (y==0 && Math.floorMod(x,4)==0 && Math.floorMod(z,3)==0)
            out.box(x,0,z,x+1,.5,z+1,.73,.105);
    };

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        var rng = new Random(72587);
        var active = new ArrayList<RigidBody>();
        int count = 0;
        double expectedMass = 0;
        for (int group=0;group<15;++group) {
            var parts = new ArrayList<RigidBody.Part>();
            for (int k=0;k<8;++k) {
                int x=3*(group%5)+(k&1), y=6+(k>>1&1), z=3*(group/5)+(k>>2);
                boolean heavy=k%3==2;
                var p = new RigidBody.Part(++count,x,y,z,heavy?2.5:1,heavy?.73:.56,heavy?.105:.17,heavy?1.2:.8);
                expectedMass += p.mass();
                parts.add(p);
            }
            var body = new RigidBody(parts);
            body.restore(body.position(),body.rotation(),new Vector3d(rng.nextDouble(-.035,.035),0,rng.nextDouble(-.035,.035)),
                new Vector3d(rng.nextDouble(-.04,.04),0,rng.nextDouble(-.04,.04)),0,0);
            active.add(body);
        }
        var solver = new RigidSolver();
        double minFloor = Double.POSITIVE_INFINITY;
        int maxSteps = 0, splits = 0, maxContacts = 0;
        for (int tick=1;tick<=120;++tick) {
            var fragments = solver.step(active,FLOOR);
            splits += fragments.size();
            active.addAll(fragments);
            maxSteps = Math.max(maxSteps,solver.substeps());
            maxContacts = Math.max(maxContacts,solver.contacts());
            double mass=0;
            var keys = new HashSet<Long>();
            for (var b : active) {
                mass += b.mass();
                if (b.age()!=tick || !b.rotation().isFinite() || !b.velocity().isFinite() ||
                    !b.angularVelocity().isFinite()) throw new AssertionError("invalid fragment state");
                for (var p : b.parts()) {
                    if (!keys.add(p.key())) throw new AssertionError("duplicate key "+p.key());
                    double floor = b.center(p).y-b.extent.y;
                    if (!(floor>-.04)) throw new AssertionError("t="+tick+" key="+p.key()+" floor="+floor);
                    minFloor=Math.min(minFloor,floor);
                }
            }
            if (keys.size()!=120 || Math.abs(mass-expectedMass)>1e-9)
                throw new AssertionError("lost constituent or mass");
        }
        if (splits<1 || active.size()!=15+splits || maxSteps>83) throw new AssertionError("fracture or bound");
        long resting = active.stream().filter(RigidBody::sleeping).mapToInt(b->b.parts().size()).sum();
        System.out.printf("PASS assembly ticks=120 keys=%d mass=%.3f groups=15 fragments=%d finalGroups=%d sleepingParts=%d minFloor=%.6f peakContacts=%d peakSteps=%d%n",
            count,expectedMass,splits,active.size(),resting,minFloor,maxContacts,maxSteps);
    }
}
