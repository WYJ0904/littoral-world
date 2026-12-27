package tempest.boats;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import tempest.Tempest;
import tempest.WeatherView;

/** In a private integrated world a creature's interpolated model can lag behind its physical
 * position. Publish only the actual nearby bodies, with no borrowed world or entity references. */
public final class BoatContacts {
    private BoatContacts() {}
    private record Body(int id, UUID uuid, AABB box) {}
    private record Frame(long event, long tick, UUID boat, List<Body> bodies) {}
    private record Pose(long tick, UUID boat, Hull.Stability.Attitude attitude) {}
    private static volatile Frame latest;
    private static volatile Pose piloted;

    public static void init() {
        ServerTickEvents.START_SERVER_TICK.register(server -> latest=null);
        ServerTickEvents.END_SERVER_TICK.register(server -> latest=capture(server));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> { latest=null; piloted=null; });
    }

    /** Reconcile the piloted hull's actual angle and momentum, including the transition
     * from a client-driven vehicle to a server-driven, unoccupied hull. */
    public static Hull.Stability.Event advance(AbstractBoat boat, Hull.Surface water, Hull.Stability model) {
        var level=boat.level();
        boolean eligible=Swell.canCapsize(boat,water);
        long time=level.getGameTime();
        if (level.isClientSide()) {
            var pose=piloted;
            if (pose!=null && level.dimension()==Level.OVERWORLD && pose.boat.equals(boat.getUUID())
                    && (pose.tick==time || pose.tick==time+1)) {
                model.adopt(pose.attitude);
                if (pose.tick==time+1) return Hull.Stability.Event.NONE;
            }
        }
        boolean track=eligible || model.recovering();
        var result=model.tick(water,boat.getYRot(),eligible);
        if (!level.isClientSide() && track && level.dimension()==Level.OVERWORLD)
            piloted=new Pose(time,boat.getUUID(),model.attitude());
        return result;
    }

    private static boolean solid(AbstractBoat boat, Entity e) {
        return e instanceof LivingEntity && e.isAlive() && !e.isSpectator() && boat.canCollideWith(e);
    }

    private static Frame capture(MinecraftServer server) {
        var storm=Tempest.serverStorm();
        if (storm==null || !storm.hydraulic() || !server.isSingleplayer() || server.isPublished()) return null;
        var level=server.overworld();
        if (!level.tickRateManager().runsNormally() || level.players().size()!=1) return null;
        var pilot=level.players().getFirst();
        if (!(pilot.getVehicle() instanceof AbstractBoat boat) || boat.getControllingPassenger()!=pilot
                || !Swell.observe(boat).flood()) return null;
        var near=level.getEntities(boat,boat.getBoundingBox().inflate(1),e->solid(boat,e));
        if (near.isEmpty()) return null;
        var bodies=new ArrayList<Body>(near.size());
        for (var e:near) bodies.add(new Body(e.getId(),e.getUUID(),e.getBoundingBox()));
        return new Frame(storm.basin().id(),level.getGameTime(),boat.getUUID(),List.copyOf(bodies));
    }

    // Restrict to horizontal encounters that would actually overlap at the proposed endpoint.
    // Never treat a creature as a forecast obstacle, vertical support or an enlarged hitbox.
    static boolean enters(AABB start, AABB end, AABB creature) {
        return start.minY<creature.maxY && start.maxY>creature.minY
                && !start.intersects(creature) && end.intersects(creature);
    }

    public static List<VoxelShape> include(AbstractBoat boat, Vec3 move, AABB hull, List<VoxelShape> local) {
        var f=latest;
        var level=boat.level();
        // Minecraft.tick moves entities BEFORE ClientLevel.tick increments game time.
        // A server end-of-tick observation must match this same client tick's end.
        if (f==null || !level.isClientSide() || level.dimension()!=Level.OVERWORLD
                || !level.tickRateManager().runsNormally() || f.tick!=level.getGameTime()+1 || !f.boat.equals(boat.getUUID())
                || !boat.isLocalInstanceAuthoritative() || !boat.isVehicle() || !Swell.observe(boat).flood()) return local;
        var storm=WeatherView.localStorm();
        if (storm==null || !storm.hydraulic() || f.event!=storm.basin().id()) return local;
        var end=hull.move(move);
        ArrayList<VoxelShape> result=null;
        for (Body body:f.bodies) {
            if (!enters(hull,end,body.box)) continue;
            var e=level.getEntity(body.id);
            if (!solid(boat,e) || !body.uuid.equals(e.getUUID()) || e.getBoundingBox().equals(body.box)) continue;
            if (result==null) result=new ArrayList<>(local);
            result.add(Shapes.create(body.box));
        }
        return result==null?local:result;
    }
}
