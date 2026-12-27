package dynamics.visual;

import dynamics.Dynamics.Pose;
import dynamics.Dynamics.Sample;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/** Scratch values and the publication clock belong to the client extraction thread. */
final class RigidMotion {
    private final Quaterniond from = new Quaterniond(), to = new Quaterniond();
    private final Vector3d start = new Vector3d(), end = new Vector3d(), offset = new Vector3d();
    private List<Sample> publication;
    private long lastFrameNanos;
    private double progress;
    private boolean wasPaused;

    void reset() { publication = null; }

    // The integrated server publishes one immutable list per step. Client partial
    // ticks can wrap before that publication arrives. A late step must never
    // replay the preceding motion or extrapolate beyond a contact.
    float advance(List<Sample> samples, long publishedAt, long now, long tickNanos, boolean paused) {
        if (publication != samples) {
            publication = samples;
            // Zero means a concurrent server step superseded this list.
            progress = paused ? 1 : publishedAt == 0 ? 0
                : Math.clamp((double) (now - publishedAt) / tickNanos, 0, 1);
        } else if (!paused && !wasPaused) {
            progress = Math.min(1, progress + (double) (now - lastFrameNanos) / tickNanos);
        }
        wasPaused = paused;
        lastFrameNanos = now;
        return (float) progress;
    }

    Pose interpolate(Sample sample, float alpha) {
        Pose a = sample.previous(), b = sample.current();
        if (alpha <= 0) return a;
        if (alpha >= 1) return b;
        Vec3 local = sample.localOffset();
        from.set(a.qx(), a.qy(), a.qz(), a.qw()).normalize();
        to.set(b.qx(), b.qy(), b.qz(), b.qw()).normalize();
        // Interpolate the common pivot, then rotate each block's local offset.
        // A straight lerp of individual centres shrinks a rotating assembly.
        from.transform(local.x, local.y, local.z, start);
        to.transform(local.x, local.y, local.z, end);
        start.negate().add(a.x(), a.y(), a.z());
        end.negate().add(b.x(), b.y(), b.z());
        // The solver integrates signed quaternions continuously. A fast single
        // block can turn more than pi in a tick. Split at the signed midpoint
        // so JOML's shortest-arc slerp cannot reverse either half. Antipodes
        // represent the same pose and have no uniquely determined midpoint.
        double dot = from.dot(to);
        double turn = alpha;
        if (dot <= 0 && dot > -1 + 1e-12) {
            if (alpha <= .5f) {
                to.add(from).normalize();
                turn *= 2;
            } else {
                from.add(to).normalize();
                turn = turn * 2 - 1;
            }
        }
        from.slerp(to, turn).normalize().transform(local.x, local.y, local.z, offset);
        start.lerp(end, alpha).add(offset);
        return new Pose(start.x, start.y, start.z, from.x, from.y, from.z, from.w);
    }

    static Matrix4f modelTransform(Pose pose) {
        var q = new Quaternionf((float) pose.qx(), (float) pose.qy(),
            (float) pose.qz(), (float) pose.qw()).normalize();
        // World coordinates stay double until the dispatcher subtracts the camera.
        return new Matrix4f().rotation(q).translate(-.5f, -.5f, -.5f);
    }
}
