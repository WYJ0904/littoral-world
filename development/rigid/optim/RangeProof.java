package candidate;

import java.util.List;

/** Artificially oversize one broad-phase range to exercise the bounded fallback. */
public final class RangeProof {
    public static void main(String[] args) {
        var solver=new RigidSolver();
        var phase=new BroadPhase(solver);
        var body=new RigidBody(List.of(new RigidBody.Part(1,0,0,0,1,.56,.17,.8)));
        var group=List.of(body);
        var filled=new int[1];
        solver.swept=true;
        body.startExtent.set(.5);
        body.cells[0].start.set(-12.5,.5,.5);
        phase.begin((x,y,z,out)->{
            if (x<=-2) {
                ++filled[0];
                out.box(x,y,z,x+1,y+1,z+1,.56,.17);
            }
        },1);
        try {
            phase.detect(group);
            phase.detect(group);
            if (phase.reads!=144 || filled[0]!=117) throw new AssertionError("truncated broad phase");
            System.out.printf("PASS oversize range cells=%d nonempty=%d full scan, no truncation%n",phase.reads,filled[0]);
        } finally { phase.end(group); }
    }
}
