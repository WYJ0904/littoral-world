package dynamics.rigid;

import java.util.*;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** The input list stays fixed while the callback's geometry changes between steps. */
public final class CacheProof {
    private static final int N = 520;
    private static ReplayCheck.Record matrix() {
        var f=new ReplayCheck.Record();
        for (int i=0;i<N;++i) {
            int x=i%26*3-36,z=i/26*3-30;
            long key=1+i;
            var part=new RigidBody.Part(key,x,0,z,1,.56,.17,.8);
            f.before.add(new ReplayCheck.State(key,0,0,new Vector3d(x+.5,.5,z+.5),
                new Quaterniond(),new Vector3d(),new Vector3d(),false));
            f.members.put(key,List.of(part));
            for (int xx=x-1;xx<=x+1;++xx) for (int yy=-1;yy<=1;++yy) for(int zz=z-1;zz<=z+1;++zz)
                f.boxes.put(new ReplayCheck.Cell(xx,yy,zz),List.of());
        }
        return f;
    }
    public static void main(String[] args) {
        var f=matrix();
        for (int pass=0;pass<12;++pass) {
            int mode=pass%4;
            for (int i=0;i<N;++i) {
                var p=f.members.get(i+1L).getFirst();
                int x=p.x(),z=p.z();
                boolean full=mode==0 || mode==2 && i>=512;
                List<ReplayCheck.Box> shapes=full ? List.of(new ReplayCheck.Box(x,-1,z,x+1,0,z+1,.73,.105)) :
                    mode==3 ? List.of(new ReplayCheck.Box(x,-1,z,x+.1,0,z+1,.6,.17),
                                      new ReplayCheck.Box(x+.9,-1,z,x+1,0,z+1,.6,.17)) : List.of();
                f.boxes.put(new ReplayCheck.Cell(x,-1,z),shapes);
            }
            f.seq=pass;
            Bench.bench(f,pass%2==1,true);
            int contacts=Bench.alt.contacts();
            if (mode==1 && contacts!=0 || mode==2 && contacts!=16 || mode==0 && contacts!=N*2 ||
                mode==3 && contacts<4*N || !f.missing.isEmpty()) throw new AssertionError("unexpected contacts "+contacts);
        }
        // An exception in the supplied world must not leave a partially populated window valid.
        var solver=new candidate.RigidSolver();
        var body=new candidate.RigidBody(List.of(new candidate.RigidBody.Part(1,0,0,0,1,.56,.17,.8)));
        try {
            solver.step(List.of(body),(x,y,z,out)->{
                if (y==-1) out.box(x,y,z,x+1,0,z+1,.73,.105);
                if(x==1 && y==0 && z==0) throw new IllegalStateException("interrupted");
            });
            throw new AssertionError("missing world failure");
        } catch (IllegalStateException e) {
            if (!e.getMessage().equals("interrupted")) throw e;
        }
        body.restore(new Vector3d(.5),new Quaterniond(),new Vector3d(),new Vector3d(),0,0);
        solver.step(List.of(body),(x,y,z,out)->{});
        if (body.grounded() || body.velocity().y()!=-.04 || solver.contacts()!=0)
            throw new AssertionError("stale collision after interrupted tick");
        System.out.printf("PASS changed geometry, multi-box, cells beyond 512, interrupted tick. exact=%d cells=%d orderedWorldReads=%d%n",
            Bench.compared,Bench.parts,Bench.callbacks);
    }
}
