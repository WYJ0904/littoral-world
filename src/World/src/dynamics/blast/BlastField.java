package dynamics;

import java.util.function.ToDoubleFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Game-space impulse at the exposed face of a unit block. Distances are in blocks. */
final class BlastField {
    record Hit(Vec3 velocity, Vec3 spin, Vec3 point, double exposure) {}

    private final Vec3 origin;
    final double reach;
    private final ToDoubleFunction<BlockPos> transmission;

    BlastField(Vec3 origin, double reach, ToDoubleFunction<BlockPos> transmission) {
        this.origin = origin;
        this.reach = reach;
        this.transmission = transmission;
    }

    private final class Ray {
        final BlockPos target;
        double light = 1;

        Ray(BlockPos target) { this.target = target; }

        Double step(BlockPos p) {
            if (p.equals(target)) return light;
            light *= transmission.applyAsDouble(p);
            if (light < .01) return 0.0;
            return null;
        }
    }

    // A stationary source block shields the next block, never its own front face.
    // For live bodies the face rotates with the body and no occupied voxel is exempt.
    Hit sample(Vec3 center, double mass, double cohesion, Quaterniondc rotation) {
        Vec3 out = center.subtract(origin);
        double distance = out.length();
        if (distance >= reach) return new Hit(Vec3.ZERO, Vec3.ZERO, center, 0);
        out = distance < 1e-6 ? new Vec3(0, 1, 0) : out.scale(1 / distance);
        var normal = new Vector3d(out.x, out.y, out.z);
        if (rotation != null) rotation.transformInverse(normal);
        int axis = normal.maxComponent();
        double face = -Math.copySign(.46, normal.get(axis));
        var target = rotation == null ? BlockPos.containing(center) : null;
        Vec3 arm = Vec3.ZERO;
        double sum = 0;
        for (int i = 0; i < 4; i++) {
            var probe = new Vector3d().setComponent(axis, face)
                .setComponent((axis + 1) % 3, (i & 1) == 0 ? .26 : -.26)
                .setComponent((axis + 2) % 3, (i & 2) == 0 ? .26 : -.26);
            if (rotation != null) rotation.transform(probe);
            var offset = new Vec3(probe.x, probe.y, probe.z);
            double weight = BlockGetter.traverseBlocks(origin, center.add(offset), new Ray(target),
                Ray::step, ray -> ray.light);
            sum += weight;
            arm = arm.add(offset.scale(weight));
        }
        double exposure = sum * .25;
        double push = 2.15 * Math.pow(1 - distance / reach, 1.35) * exposure;
        if (rotation == null) push -= .075 * cohesion;
        if (push <= .01 * mass) return new Hit(Vec3.ZERO, Vec3.ZERO, center, exposure);
        arm = arm.scale(1 / sum);
        Vec3 velocity = out.scale(Math.min(2.2, push / mass));
        // A unit cube's moment of inertia is mass / 6. One-sided cover shifts the
        // resultant, so even a normally incident hit can impart angular momentum.
        Vec3 spin = arm.cross(velocity).scale(6);
        if (spin.lengthSqr() > .65 * .65) spin = spin.scale(.65 / spin.length());
        return new Hit(velocity, spin, center.add(arm), exposure);
    }
}
