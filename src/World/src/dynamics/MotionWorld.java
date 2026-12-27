package dynamics;

import dynamics.Dynamics.Pose;
import dynamics.Dynamics.Sample;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
import java.util.*;
import littoral.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** One solver per dimension; each step consumes a complete game tick, independent of render rate. */
final class MotionWorld implements RigidSolver.World {
    final ServerLevel level;
    final BodyStore data;
    final BlockTransfer transfer;
    final RigidSolver rigid = new RigidSolver();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final ActorContacts actors = new ActorContacts();
    private int lastX, lastZ;
    private LevelChunk lastChunk;
    int groupCount;
    boolean stepped;

    MotionWorld(ServerLevel level, BodyStore data) {
        this.level = level;
        this.data = data;
        transfer = new BlockTransfer(level, data);
    }

    private boolean ticking(RigidBody body) {
        for (var part : body.parts()) {
            var c = body.center(part);
            var p = BlockPos.containing(c.x, c.y, c.z);
            if (level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) == null
                    || !level.isPositionEntityTicking(p)) return false;
        }
        return true;
    }

    List<RigidBody> simulated() {
        if (level.players().isEmpty()) return List.of();
        return data.bodies.stream().filter(this::ticking).toList();
    }

    List<Sample> tick(Config cfg) {
        groupCount = 0;
        stepped = false;
        if (cfg.physics() == 0) {
            // Transfer each actual constituent at its current pose. Unloaded drops stay in SavedData.
            for (var body : List.copyOf(data.bodies)) transfer.finish(body, false);
            transfer.deliver();
            return List.of();
        }
        if (level.players().isEmpty()) return List.of();
        var player = level.players().getFirst();
        var active = new ArrayList<RigidBody>();
        var previous = new HashMap<Long, Pose>();
        var wet = new HashSet<Long>();
        for (var body : List.copyOf(data.bodies)) {
            if (!ticking(body)) continue; // No rendering or integration of unloaded groups.
            var position = BodyStore.point(body.position());
            double range = cfg.radius() + body.radius() + 4;
            if (player.distanceToSqr(position) > range * range
                    || !level.getWorldBorder().isWithinBounds(BlockPos.containing(position))) {
                transfer.finish(body, false);
                continue;
            }
            active.add(body);
            // Sample all fields from one velocity state. Sequential application must not bias
            // drag towards the first member of a beam or manufacture a torque in uniform flow.
            var linear = BodyStore.point(body.velocity());
            var angular = BodyStore.point(body.angularVelocity());
            for (var part : body.parts()) {
                var p = body.center(part);
                previous.put(part.key(), pose(body, p));
                var point = BodyStore.point(p);
                var velocity = linear.add(angular.cross(point.subtract(position)));
                var force = Dynamics.forces.force(level, point, velocity, part.mass());
                if (force.isFinite() && force.lengthSqr() > 1e-14)
                    body.force(force.x, force.y, force.z, point.x, point.y, point.z);
                double depth = immersion(point);
                if (depth > 0) {
                    if (depth > .08) wet.add(part.key());
                    waterForces(level, body, part, point, velocity, angular, depth,
                            Material.volume(data.cells.get(part.key()).state()));
                }
            }
        }
        if (active.isEmpty()) {
            transfer.deliver();
            return List.of();
        }

        List<RigidBody> fragments;
        try {
            fragments = rigid.step(active, this);
            stepped = true;
        } finally {
            lastChunk = null;
        }
        Dynamics.fractures += fragments.size();
        active.addAll(fragments);
        data.bodies.addAll(fragments);
        data.setDirty();

        // A lower, stable constituent can support a higher one in this same settlement pass.
        active.sort(Comparator.comparingDouble(b -> b.position().y()));
        var result = new ArrayList<Sample>(previous.size());
        int placements = 0;
        actors.step(level, active, previous);
        for (var body : active) {
            if (body.impact() > .08) Dynamics.impacts++;
            boolean inWater = false;
            for (var part : body.parts()) inWater |= wet.contains(part.key());

            var first = body.parts().getFirst();
            boolean spent = !data.cells.get(first.key()).recoverable();
            boolean broken = body.parts().size() == 1 && body.impact() > 1.9 * first.cohesion();
            if (broken || data.floatingAtRest(body, inWater)
                    || (spent && (body.impact() > .08 || body.age() > 100))
                    || body.position().y() < level.getMinY() || body.age() > 600) {
                transfer.finish(body, false);
            } else if (body.grounded() && body.sleeping() && placements + body.parts().size() <= 48) {
                placements += body.parts().size();
                transfer.finish(body, true);
            } else {
                groupCount++;
                for (var part : body.parts()) {
                    var center = body.center(part);
                    var local = body.rotation().transformInverse(new Vector3d(center).sub(body.position()));
                    result.add(new Sample(part.key(), data.cells.get(part.key()).state(), previous.get(part.key()),
                        pose(body, center), BodyStore.point(local)));
                }
            }
        }
        transfer.deliver();
        return List.copyOf(result);
    }

    private static Pose pose(RigidBody body, Vector3d p) {
        var q = body.rotation();
        return new Pose(p.x, p.y, p.z, q.x(), q.y(), q.z(), q.w());
    }

    static Vec3 velocity(RigidBody body, Vec3 point) {
        var lever = point.subtract(BodyStore.point(body.position()));
        return BodyStore.point(body.velocity()).add(BodyStore.point(body.angularVelocity()).cross(lever));
    }

    private double immersion(Vec3 point) {
        double bottom = point.y - .5;
        var base = BlockPos.containing(point.x, bottom, point.z);
        var above = base.above();
        var lower = level.getFluidState(base);
        var upper = level.getFluidState(above);
        double nativeDepth = immersedFraction(bottom - base.getY(),
            lower.is(Fluids.WATER) ? lower.getHeight(level, base) : 0,
            upper.is(Fluids.WATER) ? upper.getHeight(level, above) : 0);
        return Dynamics.submerged(level, point, nativeDepth);
    }

    static double immersedFraction(double bottomInCell, double lower, double upper) {
        // The contact solver may place a bottom just inside the solid voxel under a water layer.
        return Math.max(0, lower - bottomInCell) + Math.min(bottomInCell, upper);
    }

    static void waterForces(ServerLevel level, RigidBody body, RigidBody.Part part, Vec3 point,
                            Vec3 velocity, Vec3 angular, double depth, double volume) {
        double drag = .14 * depth * part.mass();
        double lift = RigidSolver.GRAVITY * 1.15 * depth * volume - drag * velocity.y;
        body.force(0, lift, 0, point.x, point.y, point.z);
        // The horizontal current and its counteracting drag share one line of action.
        // A voxel moving with the water gains neither extra thrust nor an artificial torque.
        double offset = .5 * (depth - 1);
        var faceVelocity = velocity.add(-angular.z * offset, 0, angular.x * offset);
        var current = Dynamics.current.force(level, point, faceVelocity, part.mass());
        if (!current.isFinite()) current = Vec3.ZERO;
        body.force(current.x - drag * faceVelocity.x, 0, current.z - drag * faceVelocity.z,
                point.x, point.y + offset, point.z);
        if (angular.lengthSqr() < 1e-14) return;
        // Integrate rotational drag over this cube too. Opposite forces a quarter block from
        // its center contribute -drag * omega / 6 (unit cube inertia), with zero net translation.
        var arm = Math.abs(angular.x) > Math.abs(angular.z)
            ? new Vec3(-angular.y, angular.x, 0) : new Vec3(0, -angular.z, angular.y);
        arm = arm.scale(.25 / arm.length());
        var couple = angular.cross(arm).scale(-drag * 4 / 3);
        var a = point.add(arm);
        var b = point.subtract(arm);
        body.force(couple.x, couple.y, couple.z, a.x, a.y, a.z);
        body.force(-couple.x, -couple.y, -couple.z, b.x, b.y, b.z);
    }

    @Override public void boxes(int x, int y, int z, RigidSolver.Sink out) {
        cursor.set(x, y, z);
        int cx = x >> 4, cz = z >> 4;
        if (lastChunk == null || cx != lastX || cz != lastZ) {
            lastX = cx;
            lastZ = cz;
            lastChunk = level.getChunkSource().getChunkNow(cx, cz);
            if (lastChunk != null && !level.isPositionEntityTicking(cursor)) lastChunk = null;
        }
        if (lastChunk == null || !level.getWorldBorder().isWithinBounds(cursor)) {
            // Unknown space is a closed frontier; crossing it must not request a ticket.
            out.box(x, y, z, x + 1, y + 1, z + 1, .55, 0);
            return;
        }
        if (!level.isInsideBuildHeight(y)) return;
        var state = lastChunk.getBlockState(cursor);
        if (state.isAir()) return;
        var shape = state.getCollisionShape(level, cursor);
        if (shape.isEmpty()) return;
        var m = Material.of(state);
        shape.forAllBoxes((x0, y0, z0, x1, y1, z1) ->
            out.box(x+x0, y+y0, z+z0, x+x1, y+y1, z+z1, m.friction(), m.restitution()));
    }
}
