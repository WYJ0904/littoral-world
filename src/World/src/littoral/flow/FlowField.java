package littoral.flow;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import littoral.flow.Hydraulics.Motion;

/**
 * The server thread owns both queues. Publication uses immutable cell values so local player
 * prediction and the piloted hull can use them without accessing the server world.
 */
final class FlowField {
    private record Cell(long key, FluidState state, Motion motion, int tick, int expiry) {}
    private record Window(BlockPos centre, int radius, int tick, int sampleCap, AtomicInteger samples) {
        boolean contains(BlockPos p) {
            double dx = p.getX() - centre.getX(), dy = p.getY() - centre.getY(), dz = p.getZ() - centre.getZ();
            return radius > 0 && dx*dx + dy*dy + dz*dz <= radius*radius;
        }
    }
    private static final Direction[] SIDES = Direction.values();
    private final ConcurrentHashMap<Long, Cell> cells = new ConcurrentHashMap<>();
    private final CellQueue queue;
    private final ArrayList<Cell> staged = new ArrayList<>();
    private final ArrayList<Cell> added = new ArrayList<>();
    final ServerLevel level;
    private final ResourceKey<Level> dimension;
    private final FlowLimits limits;
    private volatile Window window;
    volatile String diagnostics = "starting";
    private int tick, cap, signals, contacts, work, probe, peak;
    private long dropped, unloaded, solved, hits, changes;

    FlowField(ServerLevel level, FlowLimits limits) {
        this.level = level;
        this.dimension = level.dimension();
        this.limits = limits;
        queue = new CellQueue(limits.queue(), limits.cells());
    }

    void begin(BlockPos centre, int quality, long nanos) {
        tick++;
        cap = limits.budget(quality, nanos);
        window = new Window(centre.immutable(), cap == 0 ? 0 : limits.range(quality), tick,
            Math.min(cap, limits.samples()), new AtomicInteger());
        signals = contacts = work = 0;
        if (cap == 0 && (queue.queued() != 0 || !cells.isEmpty())) {
            // No world access during overload. Never replay stale impulses after recovery.
            queue.clear();
            cells.clear();
        }
    }

    boolean contains(Level world, BlockPos p) {
        return (world == level || world.isClientSide() && world.dimension() == dimension)
            && window.contains(p);
    }

    Motion motion(BlockPos pos, FluidState actual) {
        var cell = cells.get(pos.asLong());
        if (cell == null || cell.state != actual) return null;
        return recent(pos, cell);
    }

    Motion history(BlockPos pos, FluidState actual) {
        var cell = cells.get(pos.asLong());
        if (cell == null || cell.state.getType() != actual.getType()) return null;
        return recent(pos, cell);
    }

    private Motion recent(BlockPos pos, Cell cell) {
        var w = window;
        if (cell.expiry <= w.tick || w.tick - cell.tick > 20 || !w.contains(pos)) return null;
        return cell.motion;
    }

    void changed(BlockPos p, boolean retain) {
        if (!window.contains(p)) return;
        changes++;
        long key = p.asLong();
        if (!retain) {
            cells.remove(key);
            queue.invalidate(key);
        }
        signal(key);
    }

    private void signal(long key) {
        if (signals >= limits.wakes()) {
            dropped++;
            return;
        }
        signals++;
        enqueue(key);
        // Wake a single ring for either a mutation or first contact. No recursive propagation.
        for (var side : SIDES) {
            long neighbour = BlockPos.offset(key, side);
            if (window.contains(BlockPos.of(neighbour))) enqueue(neighbour);
        }
    }

    private void enqueue(long key) {
        if (!queue.wake(key)) dropped++;
    }

    boolean sampleSlot(Level world, BlockPos pos, FluidState state) {
        var w = window;
        if (w.samples.incrementAndGet() > w.sampleCap) return false;
        if (world == level && level.getServer().isSameThread() && !state.isSource() && motion(pos, state) == null)
            signal(pos.asLong());
        return true;
    }

    Motion contact(BlockPos pos, FluidState state, Vec3 vanilla) {
        if (contacts >= limits.contacts() || !level.getServer().isSameThread()) return null;
        contacts++;
        long key = pos.asLong();
        Cell c = cells.get(key);
        if (c == null && state.isSource() && vanilla.horizontalDistanceSqr() < 1e-8) return null;
        Motion m = c != null && c.state == state ? recent(pos, c) : null;
        if (m == null || c.expiry - tick <= limits.idle() / 2) signal(key);
        if (m != null) hits++;
        return m;
    }

    private void solve(long key, boolean signalled) {
        var p = BlockPos.of(key);
        var old = cells.get(key);
        if (!window.contains(p) || !signalled && (old == null || old.expiry <= tick)) {
            cells.remove(key);
            return;
        }
        if (!Flow.loaded(level, p)) {
            unloaded++;
            cells.remove(key);
            return;
        }
        var block = level.getBlockState(p);
        var fluid = block.getFluidState();
        if (!Flow.supported(fluid) || !(block.getBlock() instanceof LiquidBlock)) {
            cells.remove(key);
            return;
        }
        var motion = Flow.solve(level, p, fluid, this);
        int expiry = signalled ? tick + limits.idle() : old.expiry;
        (old == null ? added : staged).add(new Cell(key, fluid, motion, tick, expiry));
        solved++;
    }

    private void discover() {
        // Deterministic, low-cost probes keep pre-existing waterfalls and channels live near a
        // moving player, without searching the entire sphere or ticking the whole ocean.
        int count = Math.min(16, cap / 10);
        int r = Math.min(12, window.radius);
        int width = 2*r + 1;
        for (int i = 0; i < count && signals < limits.wakes(); i++) {
            work++;
            int k = Math.floorMod(probe++ * 137, width * width * 7);
            var p = window.centre.offset(k % width - r, k / (width*width) - 3, (k / width) % width - r);
            if (!window.contains(p) || !Flow.loaded(level, p)) continue;
            var state = level.getFluidState(p);
            if (Flow.supported(state) && !state.isSource()) signal(p.asLong());
        }
    }

    void step() {
        discover();
        // Keep a share of every busy tick for cells already in motion. Read all old values
        // before publishing any new values so opposite arms of a fork advance symmetrically.
        work += queue.visit(cap - work, tick, this::solve);
        // Restore the retained cells before admitting newcomers, even when a custom
        // maxActiveCells is lower than the number of visits allowed per tick.
        for (var cell : staged) publish(cell);
        for (var cell : added) publish(cell);
        staged.clear();
        added.clear();
        peak = Math.max(peak, work);
        if (tick == 1 || tick % 20 == 0) {
            diagnostics = "radius=" + window.radius + " work=" + work + "/" + cap + " peak=" + peak
                + " active=" + cells.size() + " queued=" + queue.queued() + " changed=" + changes
                + " solved=" + solved + " contacts=" + hits + " limited=" + dropped + " unloaded=" + unloaded;
        }
    }

    private void publish(Cell cell) {
        Long evicted = queue.publish(cell.key);
        if (evicted != null) {
            cells.remove(evicted);
            dropped++;
        }
        cells.put(cell.key, cell);
    }
}
