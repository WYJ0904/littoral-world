package dynamics.visual;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Transformation;
import dynamics.Dynamics.Pose;
import dynamics.Dynamics.Sample;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Algebra and handoff tests only. Does not create a Minecraft client, level or entity. */
public final class RigidMotionTest {
    private static int assertions;
    private static double maxPositionError, maxSeamError, maxGpuError, maxSpinError;

    private static void require(boolean valid, String condition) {
        if (!valid) throw new AssertionError(condition);
        ++assertions;
    }

    private static Pose endpoint(double origin, double angle, double localX, int sign) {
        return new Pose(origin + Math.cos(angle) * localX, 80 + Math.sin(angle) * localX, -origin,
            0, 0, sign * Math.sin(angle / 2), sign * Math.cos(angle / 2));
    }

    private static Sample point(double world, double a, double b, double x, int sign) {
        // Flipping BOTH samples preserves the continuous quaternion path.
        return new Sample(1, null, endpoint(world, a, x, sign), endpoint(world + 2.75, b, x, sign),
            new Vec3(x, 0, 0));
    }

    private static void geometry(RigidMotion motion) {
        for (double origin : new double[] {0, 3978.35, -29999000.75, 29999000.125})
        for (double x : new double[] {-31.5, -1.5, 0, .25, 30.5})
        for (double a : new double[] {0, 1.7, Math.toRadians(179)})
        for (double turn : new double[] {0, .04, Math.PI / 2, -.5, Math.PI - .01,
                Math.PI, Math.PI + .01, -3.726, 4.0848, -RigidBody.MAX_TIP_SPEED / Math.sqrt(.75)})
        for (int sign : new int[] {-1, 1}) {
            var left = point(origin, a, a + turn, x, sign);
            var right = point(origin, a, a + turn, x + 1, sign);
            for (int i = 0; i <= 32; i++) {
                float t = i / 32f;
                Pose l = motion.interpolate(left, t);
                Pose r = motion.interpolate(right, t);
                Pose exact = endpoint(origin + 2.75 * t, a + turn * t, x, 1);
                double error = Math.max(Math.max(Math.abs(l.x() - exact.x()), Math.abs(l.y() - exact.y())),
                    Math.abs(l.z() - exact.z()));
                maxPositionError = Math.max(error, maxPositionError);
                require(error < 2e-8, "mass-centre orbit");
                double gap = Math.abs(Math.hypot(l.x() - r.x(), l.y() - r.y()) - 1);
                maxSeamError = Math.max(gap, maxSeamError);
                require(gap < 2e-8, "adjacent rigid centres");
                double dot = l.qz() * exact.qz() + l.qw() * exact.qw();
                require(Math.abs(Math.abs(dot) - 1) < 1e-10, "continuous quaternion arc");
                var transform = RigidMotion.modelTransform(l);
                Vector3f centre = transform.transformPosition(new Vector3f(.5f));
                require(centre.length() < 2e-6, "half-block pivot");
                Vector3f normal = transform.transformDirection(new Vector3f(1, 0, 0));
                double normalError = Math.hypot(normal.x - Math.cos(a + turn * t), normal.y - Math.sin(a + turn * t));
                maxGpuError = Math.max(normalError, maxGpuError);
                require(normalError < 2e-6, "oriented model normal");
                require(transform.determinant3x3() > .999998, "right-handed model");
            }
        }
        double s = Math.sqrt(.5);
        var pitch = new Pose(10, 11, 12, s, 0, 0, s);
        var yaw = new Pose(10, 11, 12, 0, s, 0, s);
        var up = RigidMotion.modelTransform(pitch).transformDirection(new Vector3f(0, 1, 0));
        var east = RigidMotion.modelTransform(yaw).transformDirection(new Vector3f(1, 0, 0));
        require(up.distance(0, 0, 1) < 2e-6, "pitch");
        require(east.distance(0, 0, -1) < 2e-6, "yaw");
        var pos = new BlockPos(-50, 7, -40);
        require(RigidView.onGrid(new Pose(-49.5, 7.5, -39.5, 0, 0, 0, 1), pos), "same-cell suppression");
        require(!RigidView.onGrid(new Pose(-49.46, 7.5, -39.5, 0, 0, 0, 1), pos), "moved cell");
        var opposite = new Sample(1, null, endpoint(0, 0, 0, 1), endpoint(0, 0, 0, -1), Vec3.ZERO);
        require(Math.abs(motion.interpolate(opposite, .5f).qw()) == 1, "antipodal static orientation");
    }

    private static void impact(RigidMotion motion) {
        for (double j : new double[] {.75, 1.35, 1.48, 2, -1.35, -1.48, -2}) {
            var body = new RigidBody(List.of(new RigidBody.Part(1, 0, 3, 0, 1, .56, .17, .8)));
            body.impulse(j, j, 0, .5 - .46, 3.5, .5);
            new RigidSolver().step(List.of(body), (x, y, z, sink) -> {});
            var q = body.rotation();
            var p = body.position();
            var first = new Pose(.5, 3.5, .5, 0, 0, 0, 1);
            var last = new Pose(p.x(), p.y(), p.z(), q.x(), q.y(), q.z(), q.w());
            var sample = new Sample(1, null, first, last, Vec3.ZERO);
            if (Math.abs(j) > 1) require(Math.abs(body.angularVelocity().z()) > Math.PI, "high-spin fixture");
            for (int i = 1; i < 20; ++i) {
                float t = i / 20f;
                var pose = motion.interpolate(sample, t);
                var axis = new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw())
                    .transform(new Vector3d(1, 0, 0));
                double angle = body.angularVelocity().z() * t;
                double error = axis.distance(Math.cos(angle), Math.sin(angle), 0);
                maxSpinError = Math.max(maxSpinError, error);
                require(error < 1e-9, "solver impulse axis");
                require(Math.abs(pose.x() - (.5 + t * (p.x() - .5))) < 1e-10, "independent translation");
            }
        }
    }

    private static void timing(RigidMotion motion) {
        var block = point(0, 0, 1, 0, 1);
        var first = List.of(block);
        var next = List.of(block);
        require(motion.advance(first, 100, 112, 48, false) == .25f, "first receipt time");
        require(motion.advance(first, 100, 124, 48, false) == .5f, "fractional time");
        require(motion.advance(first, 100, 600, 48, true) == .5f, "pause");
        require(motion.advance(first, 100, 700, 48, false) == .5f, "resume");
        require(motion.advance(first, 100, 712, 48, false) == .75f, "after resume");
        require(motion.advance(first, 100, 900, 48, false) == 1, "clamped stalled server");
        require(motion.advance(first, 100, 901, 48, false) == 1, "no stale replay");
        require(motion.advance(next, 900, 906, 48, false) == .125f, "equal poses, distinct publication");
        motion.reset();
        require(motion.advance(next, 0, 940, 48, false) == 0, "world switch and raced publication");
        require(motion.advance(first, 950, 950, 48, true) == 1, "frozen step");
    }

    private static void poseStack() {
        // A 120-degree turn around (1,1,1) cycles X -> Y -> Z -> X.
        var pose = new Pose(29999000.125, 50.875, -29999000.625, .5, .5, .5, .5);
        var stack = new PoseStack();
        stack.pushPose();
        stack.translate(pose.x() - 29999000.375, pose.y() - 51, pose.z() + 29999001.25);
        stack.mulPose(new Transformation(RigidMotion.modelTransform(pose)));
        var pivot = stack.last().pose().transformPosition(new Vector3f(.5f));
        require(pivot.distance(-.25f, -.125f, .625f) < 2e-6, "camera-relative position");
        var normal = stack.last().transformNormal(0, 1, 0, new Vector3f());
        require(normal.distance(0, 0, 1) < 2e-6, "vanilla normal matrix");
        stack.popPose();
        require(stack.last().pose().transformPosition(new Vector3f()).length() == 0, "no pose leakage");
    }

    public static void main(String[] args) {
        var motion = new RigidMotion();
        geometry(motion);
        impact(motion);
        timing(motion);
        poseStack();
        System.out.printf("PASS assertions=%d maxCentreError=%.8g maxSeamError=%.8g maxFloatNormalError=%.8g maxSpinAxisError=%.8g%n",
            assertions, maxPositionError, maxSeamError, maxGpuError, maxSpinError);
    }
}
