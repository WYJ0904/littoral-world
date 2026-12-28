package dynamics;

import dynamics.rigid.RigidBody;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/** Standalone numerical checks. Uses the game's vector and voxel traversal classes only. */
public final class BlastFieldCheck {
    static void require(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    static void close(double actual, double expected, String name) {
        require(Math.abs(actual - expected) <= 1e-8, name + " " + actual + " expected " + expected);
    }

    public static void main(String[] args) {
        var origin = new Vec3(.5, .5, .5);
        var center = new Vec3(3.5, .5, .5);
        var field = new BlastField(origin, 8, p -> 1);
        var wood = field.sample(center, 1, .8, null);
        var stone = field.sample(center, 2.5, 1.2, null);
        var iron = field.sample(center, 7.8, 2.5, null);
        require(wood.velocity().x > stone.velocity().x && stone.velocity().x > iron.velocity().x
            && iron.velocity().x > 0, "material ordering");
        require(field.sample(center, 1, 1.2, null).velocity().x < wood.velocity().x, "bond strength");
        require(field.sample(center.add(2, 0, 0), 1, .8, null).velocity().x < wood.velocity().x,
            "distance attenuation");
        close(wood.spin().length(), 0, "central incidence");
        close(field.sample(center.add(5,0,0), 1, .8, null).velocity().length(), 0, "range boundary");
        require(field.sample(origin, 1, .8, null).velocity().isFinite(), "coincident origin");
        var screen = new BlastField(origin, 8, p -> p.getX() == 1 ? 0 : 1);
        close(screen.sample(center, 1, .8, null).velocity().length(), 0, "opaque barrier");
        var wall = new BlastField(origin, 8, p -> p.getX() == 1 ? .45 : 1);
        close(wall.sample(center, 1, .8, null).exposure(), .45, "one charge per voxel");
        var self = new BlastField(origin, 8, p -> p.getX() == 3 ? 0 : 1);
        close(self.sample(center, 1, .8, null).exposure(), 1, "own position does not occlude");
        var tilted = center.add(0, 1, 0);
        var half = new BlastField(origin, 8, p -> p.getX() == 1 && p.getY() == 1 ? 0 : 1);
        var open = field.sample(tilted, 1, .8, null);
        var partial = half.sample(tilted, 1, .8, null);
        close(partial.exposure(), .5, "partial cover");
        require(partial.point().y < open.point().y && partial.velocity().length() < open.velocity().length(),
            "center of pressure follows visible quadrant");
        require(open.spin().length() > .01 && open.spin().length() <= .6500001, "glancing impact");

        var body = new RigidBody(List.of(
            new RigidBody.Part(10, 3, 0, 0, 1, .56, .17, .8),
            new RigidBody.Part(11, 3, 1, 0, 1, .56, .17, .8)));
        var hit = field.sample(center, 1, .8, body.rotation());
        var j = hit.velocity();
        var p = hit.point();
        body.impulse(j.x, j.y, j.z, p.x, p.y, p.z);
        close(body.velocity().x(), j.x / 2, "aggregate linear impulse");
        require(body.angularVelocity().z() > 0, "off-center hit torques existing body");
        close(self.sample(center, 1, .8, new Quaterniond()).exposure(), 0, "live part has no voxel exemption");
        var rotated = field.sample(center, 1, .8, new Quaterniond().rotateY(Math.PI / 6));
        require(Math.abs(rotated.point().z - center.z) > .1 && rotated.spin().length() > 0,
            "moving block uses its actual orientation");
        var shift = new Vec3(-29_999_950, -50, 29_999_950);
        var shifted = new BlastField(origin.add(shift), 8, cell -> 1).sample(tilted.add(shift), 1, .8, null);
        close(shifted.velocity().distanceTo(open.velocity()), 0, "translation invariant at world edge");
        close(shifted.spin().distanceTo(open.spin()), 0, "world-edge torque");
        int count = 0;
        for (int x = -7; x <= 7; x++) for (int y = -7; y <= 7; y++) for (int z = -7; z <= 7; z++) {
            var target = origin.add(x, y, z);
            var k = field.sample(target, 1, .8, null);
            require(k.velocity().isFinite() && k.spin().isFinite() && k.point().isFinite(), "finite");
            require(k.velocity().dot(target.subtract(origin)) >= 0, "outward motion");
            require(k.spin().length() <= .65000001 && k.velocity().length() <= 2.20000001, "bounded");
            count++;
        }
        System.out.printf("PASS vectors=%d wood=%.5f stone=%.5f iron=%.5f partial=%.3f angular=%.5f liveAngular=%.5f%n",
            count, wood.velocity().x, stone.velocity().x, iron.velocity().x, partial.exposure(),
            open.spin().length(), body.angularVelocity().z());
    }
}
