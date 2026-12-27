package survey.replay;

import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Disposable, non-performance runs only. A recording never makes an extra world read. */
public final class RigidReplay implements RigidSolver.World, RigidSolver.Sink {
    private static final boolean ENABLED = Boolean.getBoolean("lw.disposable") && Boolean.getBoolean("lw.replay");
    private static final int MAX_BYTES = 16 * 1024 * 1024, MAX_FRAMES = 320;
    private static Path file;
    private static int written, frames, sequence;
    private final RigidSolver.World source;
    private final StringBuilder text = new StringBuilder(16384);
    private RigidSolver.Sink sink;

    private RigidReplay(RigidSolver.World source) { this.source = source; }

    public static List<RigidBody> step(RigidSolver solver, List<RigidBody> bodies, RigidSolver.World world) {
        if (!ENABLED || written >= MAX_BYTES || frames >= MAX_FRAMES)
            return solver.step(bodies, world);
        ++sequence;
        int age = 0;
        for (RigidBody b : bodies) age = Math.max(age, b.age());
        // Include consecutive states so a missed support or recurrent impulse can be replayed.
        if (age < 96 || ((age & 127) >= 36 && (age & 31) != 0)) return solver.step(bodies, world);
        var capture = new RigidReplay(world);
        capture.text.append("T ").append(sequence).append(' ').append(age).append(' ').append(bodies.size()).append('\n');
        for (var b : bodies) capture.state('B',b);
        var extra = solver.step(bodies, capture);
        for (var b : bodies) capture.state('A',b);
        for (var b : extra) capture.state('A',b);
        capture.text.append("E ").append(solver.substeps()).append(' ').append(solver.contacts()).append(' ')
            .append(solver.worldReads()).append(' ').append(solver.refinements()).append(' ')
            .append(solver.sweepFallbacks()).append('\n');
        capture.save();
        return extra;
    }

    private void state(char type, RigidBody b) {
        var p = b.position();
        var q = b.rotation();
        var v = b.velocity();
        var w = b.angularVelocity();
        text.append(type).append(' ').append(b.parts().getFirst().key()).append(' ')
            .append(b.parts().size()).append(' ').append(b.age()).append(' ').append(b.restTicks()).append(' ')
            .append(p.x()).append(' ').append(p.y()).append(' ').append(p.z()).append(' ')
            .append(q.x()).append(' ').append(q.y()).append(' ').append(q.z()).append(' ').append(q.w()).append(' ')
            .append(v.x()).append(' ').append(v.y()).append(' ').append(v.z()).append(' ')
            .append(w.x()).append(' ').append(w.y()).append(' ').append(w.z()).append(' ')
            .append(b.grounded()).append(' ').append(b.sleeping()).append(' ').append(b.impact()).append('\n');
        if (type=='B') for (var part : b.parts())
            text.append("P ").append(part.key()).append(' ').append(part.x()).append(' ').append(part.y()).append(' ')
                .append(part.z()).append(' ').append(part.mass()).append(' ').append(part.friction()).append(' ')
                .append(part.restitution()).append(' ').append(part.cohesion()).append('\n');
    }

    @Override public void boxes(int x, int y, int z, RigidSolver.Sink out) {
        text.append("C ").append(x).append(' ').append(y).append(' ').append(z).append('\n');
        sink = out;
        source.boxes(x,y,z,this);
    }

    @Override public void box(double x0,double y0,double z0,double x1,double y1,double z1,double friction,double restitution) {
        text.append("X ").append(x0).append(' ').append(y0).append(' ').append(z0).append(' ')
            .append(x1).append(' ').append(y1).append(' ').append(z1).append(' ')
            .append(friction).append(' ').append(restitution).append('\n');
        sink.box(x0,y0,z0,x1,y1,z1,friction,restitution);
    }

    private void save() {
        if (written + text.length() > MAX_BYTES) { written = MAX_BYTES; return; }
        try {
            if (file == null) {
                String tag = System.getProperty("lw.tag");
                if (tag == null || tag.isBlank()) throw new IOException("Missing lw.tag");
                file = Path.of("observations",tag,"rigid-replay-"+System.currentTimeMillis()+".txt");
                Files.createDirectories(file.getParent());
                Files.createFile(file);
                System.out.println("[RigidReplay] "+file);
            }
            Files.writeString(file,text,StandardOpenOption.APPEND);
            written += text.length();
            ++frames;
        } catch (IOException | RuntimeException e) {
            written = MAX_BYTES;
            System.err.println("[RigidReplay] capture stopped: "+e);
        }
    }
}
