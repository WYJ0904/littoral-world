package tempest.immersion;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import tempest.Basin;
import tempest.boats.Hull;

/** The centre column decides contact. No support borrowed from adjacent cells or past frames. */
public final class Immersion {
    private Immersion() {}

    public static Basin.Sample column(Level level, double x, double z) {
        return column(level,Basin.frame(level),x,z);
    }

    public static Basin.Sample column(Level level, Basin.Frame frame, double x, double z) {
        if (frame==null) return null;
        var c=frame.column(x,z);
        return c!=null && level.getChunkSource().hasChunk((int)Math.floor(x)>>4,(int)Math.floor(z)>>4) ? c : null;
    }

    public static boolean contains(Basin.Sample c, double y) {
        return c != null && y >= c.surface()-c.depth() && y < c.surface();
    }

    /** A vanilla river's free surface forms the bed of the overlay. Let a partly submerged
     * body straddle that interface, but never wet anything underneath a solid floor. */
    public static Basin.Sample contact(Entity e) {
        return contact(e,Basin.frame(e.level()));
    }

    public static Basin.Sample contact(Entity e, Basin.Frame frame) {
        if (frame==null) return null;
        if (!(e instanceof LivingEntity || e instanceof ItemEntity || e instanceof AbstractBoat)
                || e.isSpectator() || !e.isAlive()) return null;
        var level = e.level();
        var c = column(level,frame,e.getX(),e.getZ());
        if (c == null || e.getY() >= c.surface() || e.isInLava()) return null;
        double bed = c.surface()-c.depth();
        if (e.getY()<bed && (e.getBoundingBox().maxY<=bed
                || level.getFluidState(e.blockPosition()).getType()!=Fluids.WATER
                || level.getFluidState(BlockPos.containing(e.getX(),Math.nextDown(bed),e.getZ()))
                        .getType()!=Fluids.WATER)) return null;
        if (e.isPassenger()) {
            var box = e.getFluidInteractionBox();
            if (box==null || box.minY>=c.surface()) return null;
        }
        return c;
    }

    /** The block lookup stays vanilla. The overlay's triangulated waterline must be
     * evaluated at the swimmer, never at the block's northwest corner. */
    public static FluidState swimFluid(Level level, BlockPos pos, Entity swimmer, double offset) {
        if (!level.isLoaded(pos)) return Fluids.EMPTY.defaultFluidState();
        var real = level.getFluidState(pos);
        if (!real.isEmpty() || !contains(column(level,swimmer.getX(),swimmer.getZ()),swimmer.getY()+offset)) return real;
        return Fluids.WATER.defaultFluidState();
    }

    record Impulse(double x, double y, double z) {}

    static Impulse impulse(Basin.Sample c, double y, double height, boolean item,
                           double vx, double vy, double vz, int difficulty) {
        double depth = c.surface()-y;
        double wet = Math.clamp(depth/(item ? .11 : Math.clamp(height*.5,.18,1.0)),0.,1.);
        double exchange = wet*(item ? .20 : .155);
        double drive = Hull.difficulty(difficulty);
        double dx = (drive*c.flowX()-vx)*exchange;
        double dz = (drive*c.flowZ()-vz)*exchange;
        double limit = Math.min(1.,.065/Math.max(1.e-8,Math.hypot(dx,dz)));
        // Dampen a plunging stack. Vanilla supplies its positive water buoyancy above .1 m.
        double dy = item && depth>.1 && vy<0 ? -.36*vy : 0;
        return new Impulse(dx*limit,dy,dz*limit);
    }

    /** One velocity correction before vanilla water travel. The engine handles gravity,
     * swimming, buoyancy, collision and drag. No spring suspends a living entity at a fixed Y. */
    public static void carry(Entity e, Basin.Sample c, int difficulty) {
        var v=e.getDeltaMovement();
        var a=impulse(c,e.getY(),e.getBbHeight(),e instanceof ItemEntity,v.x,v.y,v.z,difficulty);
        e.setDeltaMovement(v.x+a.x,v.y+a.y,v.z+a.z);
        if (!e.level().isClientSide() && (a.x*a.x+a.z*a.z+a.y*a.y)>1.e-6) e.syncVelocity=true;
    }
}
