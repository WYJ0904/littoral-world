package dynamics.rigid;

import java.nio.file.Path;
import java.util.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

/** Interleaved full-tick A/B, excluding fixture parsing, state preparation and comparison. */
public final class Bench {
    static final RigidSolver ref = new RigidSolver();
    static final candidate.RigidSolver alt = new candidate.RigidSolver();
    static final ThreadMXBean clock = ManagementFactory.getThreadMXBean();
    static final List<Row> rows = new ArrayList<>();
    static final int[] left = new int[3*65536], right = new int[3*65536];
    static int lc,rc,unknown;
    static long compared,parts,bodies,callbacks;
    record Row(int seq,int cells,int rounds,int contacts,int reads,int refinements,long a,long b,long cpuA,long cpuB) {}
    record Stamp(long elapsed,long cpu) {}
    static Stamp first,second;

    static void bench(ReplayCheck.Record f, boolean swap, boolean measure) {
        var a = f.bodies();
        var b = new ArrayList<candidate.RigidBody>();
        int size=0;
        for (var s:f.before) {
            var list = new ArrayList<candidate.RigidBody.Part>();
            for (var p:f.members.get(s.key())) {
                list.add(new candidate.RigidBody.Part(p.key(),p.x(),p.y(),p.z(),p.mass(),p.friction(),p.restitution(),p.cohesion()));
                ++size;
            }
            var body=new candidate.RigidBody(list);
            body.restore(s.p(),s.q(),s.v(),s.w(),s.age(),s.rest());
            b.add(body);
        }
        lc=rc=0;
        if (swap) { runB(f,b);runA(f,a); }
        else { runA(f,a);runB(f,b); }
        if (a.size()!=b.size() || lc!=rc || !Arrays.equals(left,0,lc,right,0,rc) ||
            ref.substeps()!=alt.substeps() || ref.contacts()!=alt.contacts() || ref.narrowPairs()!=alt.narrowPairs() ||
            ref.refinements()!=alt.refinements() || ref.sweepFallbacks()!=alt.sweepFallbacks() || ref.worldReads()!=alt.worldReads())
            throw new AssertionError("counter or callback divergence seq="+f.seq);
        for (int i=0;i<a.size();++i) {
            var x=a.get(i);var y=b.get(i);
            if (!x.position().equals(y.position()) || !x.rotation().equals(y.rotation()) ||
                !x.angularVelocity().equals(y.angularVelocity()) || !x.velocity().equals(y.velocity()) ||
                x.age()!=y.age() || x.restTicks()!=y.restTicks() || x.grounded()!=y.grounded() ||
                x.impact()!=y.impact() || x.sleeping()!=y.sleeping() || x.parts().size()!=y.parts().size())
                throw new AssertionError("pose or sleep divergence seq="+f.seq+" id="+x.parts().getFirst().key());
            for (int j=0;j<x.parts().size();++j) {
                var p=x.parts().get(j);var q=y.parts().get(j);
                if (p.key()!=q.key() || !x.center(p).equals(y.center(q)))
                    throw new AssertionError("fracture divergence seq="+f.seq);
            }
        }
        if (!measure) return;
        if (!f.missing.isEmpty()) throw new AssertionError("unrecorded geometry seq="+f.seq);
        ++compared; parts+=size; bodies+=a.size();callbacks+=lc/3;
        rows.add(new Row(f.seq,size,ref.substeps(),ref.contacts(),ref.worldReads(),ref.refinements(),
                         first.elapsed,second.elapsed,first.cpu,second.cpu));
    }

    static void runA(ReplayCheck.Record f, List<RigidBody> a) {
        RigidSolver.World w=(x,y,z,out)->{
            left[lc++]=x;left[lc++]=y;left[lc++]=z;
            var key=new ReplayCheck.Cell(x,y,z);
            var shapes=f.boxes.get(key);
            if (shapes==null) { f.missing.add(key);return; }
            for (var c:shapes) out.box(c.x0(),c.y0(),c.z0(),c.x1(),c.y1(),c.z1(),c.f(),c.e());
        };
        long c=clock.getCurrentThreadCpuTime(), t=System.nanoTime();
        var add=ref.step(a,w);
        first=new Stamp(System.nanoTime()-t,clock.getCurrentThreadCpuTime()-c);
        a.addAll(add);
    }
    static void runB(ReplayCheck.Record f, List<candidate.RigidBody> b) {
        candidate.RigidSolver.World w=(x,y,z,out)->{
            right[rc++]=x;right[rc++]=y;right[rc++]=z;
            var key=new ReplayCheck.Cell(x,y,z);
            var shapes=f.boxes.get(key);
            if (shapes==null) { f.missing.add(key);return; }
            for (var c:shapes) out.box(c.x0(),c.y0(),c.z0(),c.x1(),c.y1(),c.z1(),c.f(),c.e());
        };
        long c=clock.getCurrentThreadCpuTime(), t=System.nanoTime();
        var add=alt.step(b,w);
        second=new Stamp(System.nanoTime()-t,clock.getCurrentThreadCpuTime()-c);
        b.addAll(add);
    }
    static void report(String name,java.util.function.Predicate<Row> filter) {
        var q=rows.stream().filter(filter).toList();
        int n=q.size();
        if (n==0) return;
        long[] a=q.stream().mapToLong(Row::a).sorted().toArray();
        long[] b=q.stream().mapToLong(Row::b).sorted().toArray();
        double[] relative=q.stream().mapToDouble(r->(double)r.b/r.a).sorted().toArray();
        double ma=Arrays.stream(a).average().orElseThrow()/1e6,mb=Arrays.stream(b).average().orElseThrow()/1e6;
        System.out.printf("%-14s N=%4d mean=%.4f/%.4fms p50=%.4f/%.4f p95=%.4f/%.4f peak=%.4f/%.4f pairedMedianImprovement=%.2f%% meanImprovement=%.2f%% totalCPUms=%.3f/%.3f%n",
            name,n,ma,mb,a[n/2]/1e6,b[n/2]/1e6,a[(int)(.95*n)]/1e6,b[(int)(.95*n)]/1e6,
            a[n-1]/1e6,b[n-1]/1e6,100*(1-relative[n/2]),100*(1-mb/ma),q.stream().mapToLong(Row::cpuA).sum()/1e6,q.stream().mapToLong(Row::cpuB).sum()/1e6);
    }
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int warm=Integer.parseInt(args[1]), reps=Integer.parseInt(args[2]);
        var records=ReplayCheck.read(Path.of(args[0]),1204);
        if (records.size()!=242) throw new AssertionError("expected all 242 complete observations");
        System.out.printf("records=%d warm=%d reps=%d processors=%d%n",records.size(),warm,reps,Runtime.getRuntime().availableProcessors());
        for (int r=-warm;r<reps;++r) {
            var shuffled=new ArrayList<>(records);
            Collections.shuffle(shuffled,new Random(1309L+r));
            for (var f:shuffled) bench(f,((f.seq+r)&1)==1,r>=0);
        }
        System.out.printf("exact=%d bodies=%d cells=%d orderedWorldReads=%d unrecordedFrames=%d%n",compared,bodies,parts,callbacks,unknown);
        report("all",r->true);
        report("TNT",r->r.seq<=357);
        report("other",r->r.seq>357);
        report(">=80 cells",r->r.cells>=80);
        report(">=96 cells",r->r.cells>=96);
        report(">=10 substeps",r->r.rounds>=10);
        report(">=10 retries",r->r.refinements>=10);
        report("seq507",r->r.seq==507);
        try (var out=new PrintWriter(args[3])) {
            out.println("seq,cells,substeps,contacts,reads,retries,referenceNs,candidateNs,referenceCpuNs,candidateCpuNs");
            for (Row r:rows) out.printf("%d,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",r.seq,r.cells,r.rounds,r.contacts,r.reads,r.refinements,r.a,r.b,r.cpuA,r.cpuB);
        }
    }
}
