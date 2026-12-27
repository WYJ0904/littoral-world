package tempest.boats;

import littoral.Config;
import littoral.flow.Flow;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat.Status;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluids;
import tempest.Basin;
import tempest.Tempest;
import tempest.immersion.Immersion;

/** Each hull owns its local surface samples. Only the integrated server ejects riders. */
public final class Swell {
    private Swell() {}
    public interface View {
        State littoral$current();
        State littoral$previous();
    }
    public interface Pose {
        void littoral$setAngles(float pitch, float roll);
        float littoral$pitch();
        float littoral$roll();
    }

    public record State(boolean active, boolean flood, boolean authoritative, double surface,
                        double wave, double pitch, double roll, double flowX, double flowZ,
                        double impulseX, double impulseZ, double vertical, double rudder) {
        public static final State DRY = new State(false,false,false,0,0,0,0,0,0,0,0,0,0);
        public static State dry(Hull.Stability attitude) {
            if (Math.abs(attitude.pitch())+Math.abs(attitude.heel())<.001) return DRY;
            return new State(false,false,false,0,0,attitude.pitch(),attitude.heel(),0,0,0,0,0,0);
        }
        public static State of(Hull.Surface s, Hull.Motion m) {
            return new State(true,s.flood(),m!=null,s.y(),s.wave(),s.pitch(),s.roll(),s.flowX(),s.flowZ(),
                m==null?0:m.impulseX(), m==null?0:m.impulseZ(),m==null?0:m.vertical(),m==null?0:m.rudder());
        }
    }

    public static State observe(AbstractBoat boat) { return ((View)boat).littoral$current(); }

    private static double slope(Basin.Sample a, Basin.Sample b) {
        if (a==null || b==null) return 0;
        return Math.toDegrees(Math.atan(Math.clamp(a.surface()-b.surface(),-.42,.42)));
    }

    private static Basin.Sample adjacent(Level level, Basin.Frame frame, Basin.Sample center, double x, double z) {
        var side=Immersion.column(level,frame,x,z);
        // A wet rooftop or the far side of a dry sill cannot exert torque on this hull.
        if (side==null || side.surface()<=center.surface()-center.depth()
                || center.surface()<=side.surface()-side.depth()) return null;
        return side;
    }

    private static Hull.Surface flooded(Level level, Basin.Frame frame, double x, double z,
                                        double yaw, Basin.Sample center) {
        double h = Math.toRadians(yaw), c = .5*Math.cos(h), s = .5*Math.sin(h);
        var bow = adjacent(level,frame,center,x-s,z+c);
        var stern = adjacent(level,frame,center,x+s,z-c);
        double pitch = slope(bow,stern);
        double roll = slope(adjacent(level,frame,center,x-c,z-s),adjacent(level,frame,center,x+c,z+s));
        double shear = bow==null || stern==null ? 0 :
            2*((bow.flowX()-stern.flowX())*c+(bow.flowZ()-stern.flowZ())*s);
        return new Hull.Surface(center.surface(),0,pitch,roll,center.flowX(),center.flowZ(),true,false,shear);
    }

    /** A reversible capsize is restricted to an occupied, freely moving hull in deep water.
     * The server never destroys or replaces the boat or its inventory. */
    public static boolean canCapsize(AbstractBoat boat, Hull.Surface water) {
        var cfg=Config.current();
        if (water==null || water.river() || cfg.fluids()==0 || cfg.disaster()!=3 || boat.isLeashed()
                || !(boat.getControllingPassenger() instanceof Player p) || p.isCreative() || p.isSpectator())
            return false;
        // An explicit stop leaves runoff in the world. Keep buoyancy and any righting
        // motion in progress, but retire the hazard as soon as the server disarms it.
        var storm=Tempest.serverStorm();
        if (storm==null || storm.draining()) return false;
        if (!water.flood() && Tempest.stormPower(boat.getX(),boat.getZ())<.85) return false;
        double y=water.y()-1.2;
        var pos=BlockPos.containing(boat.getX(),y,boat.getZ());
        var level=boat.level();
        return level.isLoaded(pos) && (Basin.sample(level,boat.getX(),y,boat.getZ())!=null
                || level.getFluidState(pos).getType()==Fluids.WATER);
    }

    // Retain vanilla translation and flotation in rivers. EntityFluidInteraction already
    // applies flowing water's push. Use its local cross-current for heel and steering only.
    private static Hull.Surface river(AbstractBoat boat) {
        Level level = boat.level();
        var pos = boat.blockPosition();
        if (!level.isLoaded(pos)) return null;
        var water = level.getFluidState(pos);
        if (water.getType()!=Fluids.WATER) return null;
        var sample = Flow.sample(level,pos,water);
        double u = Math.clamp(sample.depth()/.7,0.,1.);
        double weight = u*u*(3-2*u);
        double vx = weight*sample.flowX(), vz = weight*sample.flowZ();
        if (vx*vx+vz*vz<1e-6) return null;
        double yaw = Math.toRadians(boat.getYRot());
        double cross = vx*Math.cos(yaw)+vz*Math.sin(yaw);
        return new Hull.Surface(pos.getY()+sample.height(),0,0,-14*cross,vx,vz,false,true,cross);
    }

    /** Dampen involuntary drift before a dry drop. Paddle input is applied afterwards. */
    public static boolean exposedEdge(AbstractBoat boat, double vx, double vz) {
        double speed = Math.hypot(vx,vz);
        if (speed<.001) return false;
        double ahead = Math.max(.75,3*speed)/speed;
        double x = boat.getX()+vx*ahead, z = boat.getZ()+vz*ahead, y = boat.getY()-.75;
        var pos = BlockPos.containing(x,y,z);
        var level = boat.level();
        if (!level.isLoaded(pos)) return true;
        if (!level.getBlockState(pos).isAir()) return false;
        return Basin.sample(level,x,y,z)==null;
    }

    public static Hull.Surface sample(AbstractBoat boat, Status vanilla) {
        Level level = boat.level();
        if (level.dimension()!=Level.OVERWORLD || boat.isPassenger() || !level.isLoaded(boat.blockPosition())
            || !boat.isAlive() || boat.isNoGravity() || vanilla==Status.UNDER_WATER
            || vanilla==Status.UNDER_FLOWING_WATER || boat.isInLava()) return null;
        double x = boat.getX(), y = boat.getY(), z = boat.getZ();
        // The integrated server may publish during this client tick. Use one immutable
        // water surface for the centre of buoyancy and all four hull probes.
        var frame=Basin.frame(level);
        var flood = Immersion.contact(boat,frame);
        // The keel needs .24 m of water. A hull already in real water can cross the
        // original waterline continuously. A dry centre never borrows a prior wave.
        if (flood!=null && (flood.depth()>=.24 || vanilla==Status.IN_WATER))
            return flooded(level,frame,x,z,boat.getYRot(),flood);
        if (frame!=null && frame.wet(boat.getBlockX(),boat.getBlockZ()) && vanilla==Status.IN_AIR)
            return null;
        if (Config.current().fluids()==0 || vanilla==Status.ON_LAND
                || Math.abs(boat.getDeltaMovement().y)>.3) return null;
        int sea = level.getSeaLevel();
        if (y>=sea-.7 && y<=sea+.46) {
            var pos = new BlockPos(boat.getBlockX(),sea-1,boat.getBlockZ());
            if (!level.isLoaded(pos)) return null;
            var water = level.getFluidState(pos);
            if (water.isSourceOfType(Fluids.WATER) && level.canSeeSky(pos.above())) {
                // Physics runs before move(SELF). Sample the continuous wave at the
                // expected end of this tick, but test real water support at the hull.
                var velocity = boat.getDeltaMovement();
                x += Math.clamp(.9*velocity.x,-.45,.45);
                z += Math.clamp(.9*velocity.z,-.45,.45);
                var wind = Tempest.sea(level,x,z,1);
                if (wind.z>0) return Hull.ocean(x,z,boat.getYRot(),sea-1+water.getHeight(level,pos),
                    wind.x,wind.y,wind.z,wind.w,Tempest.stormPower(x,z),boat.isVehicle());
            }
        }
        return vanilla==Status.IN_WATER ? river(boat) : null;
    }
}

