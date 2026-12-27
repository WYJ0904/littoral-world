package littoral.flow;

import littoral.Config;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import littoral.flow.Hydraulics.Motion;

/** Integrated-server flow overlay. Never changes a block, schedules a fluid tick or saves a cell. */
public final class Flow implements ModInitializer {
    /** Height relative to the supplied position. Horizontal velocities in blocks/tick. */
    public record Sample(double height, double flowX, double flowZ, double depth) {}
    private static final Sample DRY = new Sample(0, 0, 0, 0);
    private static final Direction[] SIDES = {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH};
    private static volatile FlowField field;
    private static FlowLimits limits;

    @Override public void onInitialize() {
        limits = FlowLimits.load();
        ServerTickEvents.START_SERVER_TICK.register(Flow::begin);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var f = field;
            if (f != null) f.step();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> field = null);
    }

    private static void begin(MinecraftServer server) {
        int quality = Config.current().fluids();
        if (quality == 0 || !server.isSingleplayer() || server.isPublished() || server.getPlayerCount() != 1) {
            field = null;
            return;
        }
        var player = server.getPlayerList().getPlayers().getFirst();
        var f = field;
        if (f == null || f.level != player.level()) f = new FlowField(player.level(), limits);
        f.begin(player.blockPosition(), quality, server.getAverageTickTimeNanos());
        field = f;
    }

    public static String diagnostics() {
        var f = field;
        return f == null ? "off" : f.diagnostics;
    }

    static boolean supported(FluidState fluid) {
        return fluid.getType() == Fluids.WATER || fluid.getType() == Fluids.LAVA;
    }

    // Includes every column visited by the five-cell stencil. Do not request missing chunks.
    static boolean loaded(Level level, BlockPos pos) {
        if (!level.isInsideBuildHeight(pos)) return false;
        int x = pos.getX(), z = pos.getZ();
        for (int cx = (x - 1) >> 4; cx <= (x + 1) >> 4; cx++)
            for (int cz = (z - 1) >> 4; cz <= (z + 1) >> 4; cz++)
                if (level.getChunkSource().getChunkNow(cx, cz) == null) return false;
        return true;
    }

    /** Deterministic equilibrium for a chunk mesher. No access to live simulation or other chunks. */
    public static Sample surface(BlockGetter view, BlockPos pos, FluidState state) {
        if (!supported(state) || view instanceof Level level && !loaded(level, pos)) return DRY;
        Motion m = solve(view, pos, state, null);
        return new Sample(m.height(), m.x(), m.z(), m.height());
    }

    /** Gameplay view for boat motion. Depth is bounded to this cell and the next three below. */
    public static Sample sample(Level level, BlockPos pos, FluidState state) {
        var f = field;
        if (f == null || Config.current().fluids() == 0 || !supported(state) ||
                !f.contains(level, pos) || !f.sampleSlot(level, pos, state) || !loaded(level, pos)) return DRY;
        var m = f.motion(pos, state);
        if (m == null) m = solve(level, pos, state, null);
        double depth = m.height();
        for (int i = 1; i <= 3 && level.getFluidState(pos.below(i)).getType() == state.getType(); i++) depth++;
        return new Sample(m.height(), m.x(), m.z(), depth);
    }

    static Motion solve(BlockGetter view, BlockPos pos, FluidState state, FlowField previous) {
        double rest = state.getHeight(view, pos);
        var centre = view.getBlockState(pos);
        if (!(centre.getBlock() instanceof LiquidBlock) ||
                state.isFalling() && view.getFluidState(pos.below()).getType() == state.getType())
            return new Motion(rest, 0, 0);
        Motion old = previous == null ? null : previous.history(pos, state);
        var stencil = new Hydraulics(state.getType() == Fluids.LAVA, state.isSource() || rest >= 1 || state.isFalling(), rest, old);
        var q = new BlockPos.MutableBlockPos();
        for (var side : SIDES) {
            q.setWithOffset(pos, side);
            var block = view.getBlockState(q);
            var other = block.getFluidState();
            int dx = side.getStepX(), dz = side.getStepZ();
            if (other.getType() == state.getType()) {
                // Partial waterlogged faces retain their native collision barriers. Dynamic
                // neighbour-dependent shapes are left to vanilla to avoid out-of-slice reads.
                if (!(block.getBlock() instanceof LiquidBlock) &&
                        (block.getBlock().hasDynamicShape() || Shapes.mergedFaceOccludes(
                            Shapes.empty(), block.getCollisionShape(view, q), side))) continue;
                double height = other.getHeight(view, q);
                Motion upstream = previous == null ? null : previous.motion(q, other);
                if (state.isSource() && other.isSource()) {
                    // Different amounts of overburden in a lake do not imply a through-current.
                    height = rest;
                    upstream = null;
                } else if (!state.isFalling() && other.isFalling() &&
                        view.getFluidState(q.below()).getType() == state.getType()) {
                    height = rest - .32;
                    upstream = null;
                }
                stencil.face(dx, dz, height, upstream);
            } else if (block.isAir()) {
                var below = view.getFluidState(q.below());
                if (below.getType() == state.getType()) stencil.face(dx, dz, below.getOwnHeight() - 1, null);
                else if (!state.isSource()) stencil.freeEdge(dx, dz);
            }
        }
        return stencil.finish(old == null);
    }

    /** Called after a real block mutation, including filling, draining and waterlogging. */
    public static void changed(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {
        var f = field;
        if (f == null || f.level != level || before == after || !level.getServer().isSameThread()) return;
        var old = before.getFluidState();
        var next = after.getFluidState();
        if (!supported(old) && !supported(next)) return;
        // Preserve momentum across ordinary level changes. Emptying a bucket, draining,
        // waterlogging or contact with the other fluid cannot inherit a stale current.
        boolean retain = old.getType() == next.getType() && !old.isFalling() && !next.isFalling()
            && before.getBlock() instanceof LiquidBlock && after.getBlock() instanceof LiquidBlock;
        f.changed(pos, retain);
    }

    /** Replace only the current already being accumulated by vanilla, never add a second push. */
    public static Vec3 current(Entity entity, BlockPos pos, FluidState fluid, Vec3 vanilla) {
        var f = field;
        if (f == null || Config.current().fluids() == 0 || vanilla.y != 0 || fluid.isFalling() ||
                entity instanceof AbstractBoat || entity.isPassenger() || entity.isSpectator() ||
                !(entity instanceof Mob || entity instanceof ItemEntity || entity instanceof Player) ||
                entity instanceof Player p && p.isCreative() || !supported(fluid) ||
                !f.contains(entity.level(), pos)) return vanilla;
        Motion m;
        if (entity.level().isClientSide()) {
            if (!(entity instanceof Player)) return vanilla;
            m = f.motion(pos, fluid);
        } else m = f.contact(pos, fluid, vanilla);
        if (m == null) return vanilla;
        double speed = Math.sqrt(m.x() * m.x() + m.z() * m.z());
        if (speed < .004) return Vec3.ZERO;
        double gain = Math.min(1.26 / speed, fluid.getType() == Fluids.LAVA ? 24 : 8);
        return new Vec3(m.x() * gain, vanilla.y, m.z() * gain);
    }
}
