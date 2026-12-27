package dynamics;

import dynamics.rigid.RigidBody;
import java.util.*;
import java.util.function.ToDoubleBiFunction;
import littoral.Config;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;

/** Single writer on the integrated server. The renderer receives immutable, dimension-specific poses. */
public final class Dynamics implements ClientModInitializer {
    static final Solver solver = new Solver();
    private static final Map<ServerLevel, MotionWorld> worlds = new IdentityHashMap<>();
    private record Publication(Map<ResourceKey<Level>, List<Sample>> frames, long nanos) {}
    private static final Publication EMPTY = new Publication(Map.of(), 0);
    private static volatile Publication publication = EMPTY;
    private static volatile int active, peakActive, moving, groups, pending, recovering;
    private static volatile long lastStepNanos, peakStepNanos;
    private static volatile int worldReads, contacts, substeps;
    static volatile long settled, drops, impacts, fractures, debris;
    private static long sequence;
    private static boolean committing;

    public record Pose(double x, double y, double z, double qx, double qy, double qz, double qw) {}
    public record Sample(long key, BlockState state, Pose previous, Pose current, Vec3 localOffset) {}
    public static List<Sample> snapshot(ResourceKey<Level> dimension) {
        return publication.frames.getOrDefault(dimension, List.of());
    }
    public static long publicationNanos(List<Sample> samples) {
        var view = publication;
        for (var list : view.frames.values()) if (list == samples) return view.nanos;
        return 0;
    }

    @FunctionalInterface public interface ForceField {
        Vec3 force(ServerLevel level, Vec3 point, Vec3 velocity, double mass);
    }
    static volatile ForceField forces = (level, point, velocity, mass) -> Vec3.ZERO;
    public static void setForces(ForceField field) { forces = Objects.requireNonNull(field); }
    static volatile ForceField current = (level, point, velocity, mass) -> Vec3.ZERO;
    /** Current is sampled at the geometric center using the velocity at the center of the wetted face. */
    public static void setCurrent(ForceField field) { current = Objects.requireNonNull(field); }
    private static volatile ToDoubleBiFunction<ServerLevel, Vec3> inundation = (level, point) -> 0;
    public static void setInundation(ToDoubleBiFunction<ServerLevel, Vec3> depth) {
        inundation = Objects.requireNonNull(depth);
    }
    static double submerged(ServerLevel level, Vec3 point, double nativeDepth) {
        double extra = inundation.applyAsDouble(level, point);
        return Math.min(1, nativeDepth + (Double.isFinite(extra) ? Math.max(0, extra) : 0));
    }

    /** Occupied slots count individual voxels, including sleeping saves and undelivered drops. */
    public static int active() { return active; }
    public static int recovering() { return recovering; }
    public static int peakActive() { return peakActive; }
    public static int moving() { return moving; }
    public static int groups() { return groups; }
    public static int pending() { return pending; }
    public static int scanned() { return Budget.scannedLast; }
    public static int created() { return Budget.createdLast; }
    public static int peakScanned() { return Budget.peakScanned; }
    public static int peakCreated() { return Budget.peakCreated; }
    public static long totalCreated() { return Budget.totalCreated; }
    public static long totalBlocked() { return Budget.totalBlocked; }
    public static long totalLimited() { return Budget.totalLimited; }
    public static long totalSettled() { return settled; }
    public static long totalDrops() { return drops; }
    public static long totalImpacts() { return impacts; }
    public static long totalFractures() { return fractures; }
    public static long totalDebris() { return debris; }
    public static long lastStepNanos() { return lastStepNanos; }
    public static long peakStepNanos() { return peakStepNanos; }
    public static int worldReads() { return worldReads; }
    public static int contacts() { return contacts; }
    public static int substeps() { return substeps; }

    @Override public void onInitializeClient() {
        Budget.limits = Budget.Limits.load();
        ServerLevelEvents.LOAD.register((server, level) -> {
            if (!server.isSingleplayer()) return;
            var data = level.getDataStorage().get(BodyStore.TYPE);
            if (data != null) {
                worlds.put(level, new MotionWorld(level, data));
                sequence = Math.max(sequence, data.highestKey());
                recount();
            }
        });
        ServerLevelEvents.UNLOAD.register((server, level) -> {
            worlds.remove(level);
            solver.clear();
            publication = EMPTY;
            recount();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            worlds.clear();
            solver.clear();
            BlastTransfer.reset();
            publication = EMPTY;
            worldReads = contacts = substeps = 0;
            active = peakActive = moving = groups = pending = recovering = 0;
            settled = drops = impacts = fractures = debris = 0;
            sequence = lastStepNanos = peakStepNanos = 0;
            committing = false;
            Budget.clear();
        });
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (world instanceof ServerLevel level && enabled(level, Vec3.atCenterOf(pos))
                    && Solver.support(level, pos, state)) {
                solver.check(new Budget(level, Vec3.atCenterOf(pos)), Map.of(pos.immutable(), state));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(Dynamics::tick);
    }

    private static boolean single(MinecraftServer server) {
        return server.isSingleplayer() && !server.isPublished() && server.getPlayerCount() == 1;
    }

    private static void tick(MinecraftServer server) {
        if (server.isPaused() || !server.tickRateManager().runsNormally()) return;
        long start = System.nanoTime();
        var cfg = Config.current();
        boolean solo = single(server);
        if (!solo || cfg.physics() == 0) solver.clear();
        else {
            if (cfg.disaster() < 2) solver.cancelDisasters();
            solver.tick();
        }

        int count = 0, pieces = 0, reads = 0, hits = 0, steps = 0;
        var published = new HashMap<ResourceKey<Level>, List<Sample>>();
        if (solo && !worlds.isEmpty()) {
            for (var world : List.copyOf(worlds.values())) {
                if (world.data.size() == 0) continue;
                var visible = world.tick(cfg);
                if (!visible.isEmpty()) published.put(world.level.dimension(), visible);
                count += world.groupCount;
                pieces += visible.size();
                if (world.stepped) {
                    reads += world.rigid.worldReads();
                    hits += world.rigid.contacts();
                    steps += world.rigid.substeps();
                }
            }
        }
        publication = published.isEmpty() ? EMPTY : new Publication(Map.copyOf(published), System.nanoTime());
        worldReads = reads;
        contacts = hits;
        substeps = steps;
        groups = count;
        moving = pieces;
        pending = solver.size();
        recount();
        Budget.publish();
        lastStepNanos = System.nanoTime() - start;
        peakStepNanos = Math.max(peakStepNanos, lastStepNanos);
    }

    private static void recount() {
        int count = 0, reserved = 0;
        for (var world : worlds.values()) {
            count += world.data.size();
            reserved += world.data.recovering();
        }
        recovering = reserved;
        active = Math.min(BodyStore.HARD_LIMIT, count);
        peakActive = Math.max(peakActive, active);
    }

    static boolean enabled(ServerLevel level, Vec3 point) {
        var cfg = Config.current();
        if (cfg.physics() == 0 || !single(level.getServer()) || level.players().size() != 1) return false;
        return level.players().getFirst().distanceToSqr(point) <= cfg.radius() * cfg.radius();
    }

    /** BlockItem.place has returned success. Re-read the actual state, including properties from the stack. */
    public static void placed(ServerLevel level, BlockPos pos, Block placed) {
        var center = Vec3.atCenterOf(pos);
        if (!enabled(level, center) || !available(level, pos)) return;
        var state = level.getBlockState(pos);
        if (state.is(placed) && Solver.material(state))
            solver.placed(new Budget(level, center), pos.immutable(), state);
    }

    /** Only an actual removal starts a structural search. Adjacent washed-out piers share a budget. */
    public static boolean supportLost(ServerLevel level, BlockPos pos, BlockState before) {
        return supportLost(level, Map.of(pos.immutable(), before));
    }

    public static boolean supportLost(ServerLevel level, Map<BlockPos, BlockState> removed) {
        if (Config.current().disaster() < 2 || removed.isEmpty() || removed.size() > 3) return false;
        var center = Vec3.atCenterOf(removed.keySet().iterator().next());
        var budget = new Budget(level, center, Config.current().disaster() == 3 ? 64 : 32, true);
        budget.hydraulic = true;
        return supportLost(level, removed, budget);
    }

    static boolean supportLost(ServerLevel level, Map<BlockPos, BlockState> removed, Budget budget) {
        if (Config.current().disaster() < 2 || removed.isEmpty() || removed.size() > 3
                || budget.level != level || !budget.disaster || !budget.hydraulic
                || !enabled(level, budget.origin)) return false;
        // The caller has just completed the removals. Solver.Survey rechecks every missing cell
        // against the live world under its own tick budget, including any intervening repairs.
        var affected = new LinkedHashMap<BlockPos, BlockState>();
        for (var e : removed.entrySet()) {
            var p = e.getKey();
            if (available(level, p) && enabled(level, Vec3.atCenterOf(p))
                    && Solver.support(level, p, e.getValue())) affected.put(p.immutable(), e.getValue());
        }
        return !affected.isEmpty() && solver.check(budget, affected);
    }

    public static void cancelDisasterChecks() {
        solver.cancelDisasters();
        pending = solver.size();
    }

    static boolean available(ServerLevel level, BlockPos p) {
        return level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)
            && level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) != null
            && level.isPositionEntityTicking(p);
    }

    static boolean safeToExpose(Budget budget, BlockPos pos, int minimumOpenSides) {
        var level = budget.level;
        int open = 0;
        for (var direction : Direction.values()) {
            var side = pos.relative(direction);
            if (!level.isInsideBuildHeight(side)) continue;
            if (!available(level, side) || !budget.scan()) return false;
            var state = level.getBlockState(side);
            if (!exposable(state, budget.hydraulic)
                    || direction == Direction.UP && state.getBlock() instanceof FallingBlock) return false;
            if (direction.getAxis().isHorizontal() && state.isAir()) open++;
        }
        return open >= minimumOpenSides;
    }

    static boolean exposable(BlockState state, boolean hydraulic) {
        if (state.hasBlockEntity()) return false;
        var fluid = state.getFluidState();
        return fluid.isEmpty() || hydraulic && state.is(Blocks.WATER) && fluid.is(Fluids.WATER);
    }

    static boolean movableShape(BlockGetter level, BlockPos p, BlockState state, boolean allowStairs) {
        if (state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
        // Dry stairs retain their real render shape, mass and displacement. The dynamic collider
        // is their conservative outer unit cube. Explosions still require a full collision shape.
        return state.isCollisionShapeFullBlock(level, p)
            || allowStairs && state.getBlock() instanceof StairBlock && !state.getValue(StairBlock.WATERLOGGED);
    }

    static Iterable<RigidBody> bodies(ServerLevel level) {
        var world = worlds.get(level);
        return world == null ? List.of() : world.simulated();
    }

    static boolean release(Budget budget, Map<BlockPos, BlockState> sources, Vec3 velocity, Vec3 spin) {
        return admit(budget, sources, velocity, spin, false, true);
    }

    /** BlastTransfer retains vanilla's drop until this returns true. No-drop debris can never settle as loot. */
    static boolean debris(Budget budget, BlockPos pos, BlockState state, Vec3 velocity, Vec3 spin,
                          boolean recoverable) {
        return admit(budget, Map.of(pos.immutable(), state), velocity, spin, true, recoverable);
    }

    private static boolean admit(Budget budget, Map<BlockPos, BlockState> sources,
                                 Vec3 velocity, Vec3 spin, boolean cleared, boolean recoverable) {
        int n = sources.size();
        if (committing || n == 0 || n > BodyStore.MAX_PARTS || n > budget.slots()
                || active + n > BodyStore.HARD_LIMIT || !velocity.isFinite() || !spin.isFinite()) return false;
        var level = budget.level;
        // Do not take custody if world rules would preclude the fallback to an owned item.
        // For explosion hits, vanilla's actual loot callback already decided recoverability.
        if (!cleared && (!level.getGameRules().get(GameRules.BLOCK_DROPS)
                || !level.getGameRules().get(GameRules.ENTITY_DROPS))) return false;
        var cells = new ArrayList<BodyStore.Cell>(n);
        for (var e : sources.entrySet()) {
            var p = e.getKey().immutable();
            var state = e.getValue();
            if (!enabled(level, Vec3.atCenterOf(p)) || !available(level, p)
                    || !Solver.material(state) || !budget.scan()
                    || !(cleared ? level.getBlockState(p).isAir() : level.getBlockState(p) == state)
                    || !movableShape(level, p, state, !cleared)
                    || recoverable && state.getBlock().asItem() == Items.AIR
                    || !cleared && !BlockTransfer.neighborsLoaded(level, p)
                    || !cleared && budget.disaster && !safeToExpose(budget, p, 0)) return false;
            cells.add(new BodyStore.Cell(++sequence, p, state, recoverable));
        }
        if (n > 1 && !BlockTransfer.connected(sources.keySet())) return false;

        var world = worlds.computeIfAbsent(level, l ->
            new MotionWorld(l, l.getDataStorage().computeIfAbsent(BodyStore.TYPE)));
        // Recheck permission and capacity at the ownership boundary, including nested write hooks.
        if (n > budget.slots() || !enabled(level, budget.origin)) return false;
        committing = true;
        try {
            if (!BlockTransfer.take(level, world.data, cells, velocity, spin, cleared)) return false;
            for (int i = 0; i < n; i++) budget.launched();
            if (!recoverable) debris += n;
        } finally {
            committing = false;
            recount();
        }
        if (!cleared) world.transfer.notifyRemoved(cells);
        return true;
    }
}
