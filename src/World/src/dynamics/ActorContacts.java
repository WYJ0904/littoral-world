package dynamics;

import dynamics.Dynamics.Pose;
import dynamics.rigid.RigidBody;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Bounded contact impulses only. Living entities retain vanilla motion, control and health. */
final class ActorContacts {
    private static final int MAX_ACTORS = 48, MAX_PUSHES = 24, MAX_TESTS = 1536;
    private static final double OUTER = Math.sqrt(.75);
    private static final EntityTypeTest<Entity, LivingEntity> LIVING =
        EntityTypeTest.forClass(LivingEntity.class);
    private static final Vector3d[] WORLD = {new Vector3d(1,0,0), new Vector3d(0,1,0), new Vector3d(0,0,1)};

    record Sweep(RigidBody body, RigidBody.Part part, Pose start, double arc, int steps, AABB bounds) {}
    record Hit(Vec3 impulse, Vec3 point) {}
    private final List<Sweep> sweeps = new ArrayList<>();
    private final List<LivingEntity> actors = new ArrayList<>();
    private final Vector3d[] axes = {new Vector3d(), new Vector3d(), new Vector3d()};
    private final Vector3d origin = new Vector3d(), local = new Vector3d(), center = new Vector3d();
    private final Vector3d delta = new Vector3d(), normal = new Vector3d(), cross = new Vector3d();
    private final Vector3d actor = new Vector3d(), half = new Vector3d();
    private final Quaterniond rotation = new Quaterniond();
    private double least;
    private int remaining = MAX_TESTS;

    void step(ServerLevel level, List<RigidBody> active, Map<Long, Pose> previous) {
        AABB area = null;
        for (var b : active) {
            if (b.sleeping()) continue;
            for (var part : b.parts()) {
                var path = sweep(b, part, previous.get(part.key()));
                if (path == null) continue;
                sweeps.add(path);
                area = area == null ? path.bounds : area.minmax(path.bounds);
            }
        }
        if (area == null) return;
        // One bounded entity query per dimension. Empty space requires no OBB calculations.
        for (var player : level.players())
            if (eligible(player) && !player.isCreative() && player.getBoundingBox().intersects(area)) actors.add(player);
        level.getEntities(LIVING, area, e -> !(e instanceof Player) && eligible(e), actors, MAX_ACTORS);
        remaining = MAX_TESTS;
        int pushed = 0;
        for (var entity : actors) {
            if (remaining == 0 || pushed >= MAX_PUSHES) break;
            var box = entity.getBoundingBox();
            for (var path : sweeps) {
                if (!path.bounds.intersects(box)) continue;
                var hit = contact(path, box, entity.getDeltaMovement());
                if (hit == null) continue;
                var impulse = hit.impulse;
                if (entity instanceof Player && impulse.lengthSqr() > .16*.16) impulse = impulse.normalize().scale(.16);
                entity.push(impulse.scale(1/1.8));
                entity.syncVelocity = true;
                path.body.impulse(-impulse.x, -impulse.y, -impulse.z, hit.point.x, hit.point.y, hit.point.z);
                pushed++;
                break;
            }
        }
        sweeps.clear();
        actors.clear();
    }

    private static boolean eligible(LivingEntity e) {
        return e.isAlive() && !e.isSpectator() && !e.noPhysics && !e.isPassenger() && e.isPushable();
    }

    static Sweep sweep(RigidBody body, RigidBody.Part part, Pose a) {
        var end = body.center(part);
        var q = body.rotation();
        double dot = Math.clamp(q.x()*a.qx()+q.y()*a.qy()+q.z()*a.qz()+q.w()*a.qw(), -1, 1);
        double distance = end.distance(a.x(), a.y(), a.z());
        if (distance < .015 && dot > .99996) return null;
        // Include the rotating cube and the sagitta of the center's arc about the mass center.
        double sagitta = end.distance(body.position()) * (1-dot);
        var bounds = new AABB(a.x(), a.y(), a.z(), end.x, end.y, end.z).inflate(OUTER+sagitta);
        double arc = Math.acos(dot);
        int steps = Math.clamp((int)Math.ceil((distance + 2*arc*body.radius())/.14), 1, 32);
        return new Sweep(body,part,a,arc,steps,bounds);
    }

    Hit contact(Sweep path, AABB box, Vec3 actorVelocity) {
        if (remaining == 0 || !path.bounds.intersects(box)) return null;
        var b = path.body;
        var a = path.start;
        actor.set((box.minX+box.maxX)/2,(box.minY+box.maxY)/2,(box.minZ+box.maxZ)/2);
        half.set(box.maxX-box.minX,box.maxY-box.minY,box.maxZ-box.minZ).mul(.5);
        b.rotation().transformInverse(b.center(path.part,local).sub(b.position()));
        rotation.set(a.qx(),a.qy(),a.qz(),a.qw()).transform(local,origin);
        origin.negate().add(a.x(),a.y(),a.z());
        boolean inside = false;
        for (int i=0; i<=path.steps && remaining>0; i++) {
            double t = (double)i/path.steps;
            if (!overlap(path,t)) { inside = false; continue; }
            // Resolve the entering face, not the opposite face after a fast corner crossing.
            if (!inside && i>0 && remaining>=5) {
                double lo = (double)(i-1)/path.steps;
                for (int j=0; j<4; j++) {
                    double mid = .5*(lo+t);
                    if (overlap(path,mid)) t=mid;
                    else lo=mid;
                }
                if (!overlap(path,t)) continue;
            }
            inside = true;
            // Clamp the actor center into the sampled cube and use the resulting moment arm.
            var point = rotation.transformInverse(delta.set(actor).sub(center));
            point.set(Math.clamp(point.x,-.5,.5),Math.clamp(point.y,-.5,.5),Math.clamp(point.z,-.5,.5));
            rotation.transform(point.add(local));
            var at = BodyStore.point(point.add(b.position()));
            var n = BodyStore.point(normal);
            double drive = MotionWorld.velocity(b,at).dot(n);
            double closing = drive - actorVelocity.dot(n);
            if (drive < .015 || closing < .02) continue;
            double j = Math.min(.28, closing * path.part.mass() / (path.part.mass()+1.8));
            return new Hit(n.scale(j), at);
        }
        return null;
    }

    private boolean overlap(Sweep path, double t) {
        remaining--;
        var q = path.body.rotation();
        var a = path.start;
        double u=1-t, v=t;
        if (path.arc > 1e-6 && path.arc < Math.PI-1e-6) {
            double scale = 1/Math.sin(path.arc);
            u = Math.sin((1-t)*path.arc)*scale;
            v = Math.sin(t*path.arc)*scale;
        }
        rotation.set(u*a.qx()+v*q.x(),u*a.qy()+v*q.y(),u*a.qz()+v*q.z(),u*a.qw()+v*q.w()).normalize();
        origin.lerp(path.body.position(),t,center);
        center.add(rotation.transform(local,delta));
        delta.set(actor).sub(center);
        for (int i=0; i<3; i++) rotation.transform(WORLD[i],axes[i]);
        least = Double.POSITIVE_INFINITY;
        for (int i=0; i<3; i++) if (!axis(WORLD[i]) || !axis(axes[i])) return false;
        for (var a1 : axes) for (var a2 : WORLD) if (!axis(a1.cross(a2,cross))) return false;
        return true;
    }

    private boolean axis(Vector3d n) {
        double length2 = n.lengthSquared();
        if (length2 < 1e-14) return true;
        double distance = delta.dot(n);
        double reach = half.x*Math.abs(n.x) + half.y*Math.abs(n.y) + half.z*Math.abs(n.z)
            + .5*(Math.abs(axes[0].dot(n))+Math.abs(axes[1].dot(n))+Math.abs(axes[2].dot(n)));
        double depth = (reach-Math.abs(distance))/Math.sqrt(length2);
        if (depth <= .002) return false;
        if (depth < least) {
            least = depth;
            normal.set(n).normalize(distance<0 ? -1 : 1);
        }
        return true;
    }
}
