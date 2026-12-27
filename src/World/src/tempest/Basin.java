package tempest;

import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import tempest.hydro.Runoff;
import tempest.hydro.VoxelTerrain;

/** One event, one server writer. The client receives an event id and reads only the published frame. */
public final class Basin {
    public enum Source { RAIN, RIVER, COAST }
    public static final float WET = 1f / 64;
    public record Sample(double surface, double depth, double flowX, double flowZ) {}

    public static final class Frame extends tempest.hydro.Snapshot {
        private Frame(Runoff grid) { super(grid); }
    }

    private static final AtomicLong IDS = new AtomicLong();
    private final long id = IDS.incrementAndGet();
    private final Source source;
    private final Runoff grid;
    private volatile Frame frame;

    public Basin(int x, int y, int z, Source source) {
        this(x, y, z, source, 3);
    }

    /** Latch the fluid area budget for this event. A live setting change cannot cut away water. */
    public Basin(int x, int y, int z, Source source, int quality) {
        this.source = source;
        grid = new Runoff(x, y, z, source, quality);
        frame = new Frame(grid);
    }

    public long id() { return id; }
    public Source source() { return source; }
    public int originX() { return grid.originX(); }
    public int originY() { return grid.originY(); }
    public int originZ() { return grid.originZ(); }
    public Frame frame() { return frame; }
    public boolean finished() { return frame.finished(); }
    public int drainTicks() { return frame.drainTicks(); }
    public String diagnostics() { return frame.diagnostics(); }

    /** First free Y in the inlet's altitude band. Never obtains a ticket for missing terrain. */
    public static int surface(ServerLevel level, int x, int z, int referenceY) {
        VoxelTerrain terrain = new VoxelTerrain(level, referenceY);
        if (!level.getWorldBorder().isWithinBounds(x + .5, z + .5) || !terrain.select(x >> 4, z >> 4))
            return level.getMinY();
        return terrain.top(x, z) + 1;
    }

    /** Called by the server's block-change hook. No level access or chunk acquisition here. */
    public void changed(BlockPos pos) { grid.changed(pos.getX(), pos.getZ()); }

    public void tick(ServerLevel level, Storm s, int age) {
        if (s.basin() != this || age <= frame.age()) return;
        double phase = Math.clamp(s.power(age) * 100 / Math.max(1, s.strength()), 0, 1);
        grid.step(new VoxelTerrain(level, grid.originY()), new Runoff.Weather(age, s.warningTicks(), s.duration(),
                s.rise() * s.strength() * .01, phase, s.wind().x(), s.wind().z(), s.compound(), s.draining()),
                level.getServer().getAverageTickTimeNanos());
        frame = new Frame(grid);
    }

    private static Storm local(Level level) {
        if (level.dimension() != Level.OVERWORLD) return null;
        return level.isClientSide() ? WeatherView.localStorm() : Tempest.serverStorm();
    }

    /** Hold this reference while probing several points on the same hull. */
    public static Frame frame(Level level) {
        Storm s = local(level);
        return s == null || !s.hydraulic() ? null : s.basin().frame;
    }

    /** Entire overlay column. For vanilla rivers and oceans the bed is the original free surface. */
    public static Sample column(Level level, double x, double z) {
        return column(local(level), x, z);
    }

    public static Sample column(Storm s, double x, double z) {
        if (s == null || s.basin() == null || s.kind() != 4) return null;
        return s.basin().frame.column(x, z);
    }

    public static Sample sample(Level level, double x, double y, double z) {
        return sample(local(level), 0, x, y, z);
    }

    /** Both callers see exactly [bed, surface) in the last committed simulation tick. */
    public static Sample sample(Storm s, int age, double x, double y, double z) {
        if (s == null || s.basin() == null || s.kind() != 4) return null;
        return s.basin().frame.sample(x, y, z);
    }

    /** Short-horizon risk for route selection only. Never provides buoyancy or damages blocks. */
    public static Sample forecast(Storm s, int age, double x, double y, double z) {
        if (s == null || s.basin() == null || s.kind() != 4) return null;
        Frame f = s.basin().frame;
        int ix = (int)Math.floor(x), iz = (int)Math.floor(z);
        if (s.draining() || age <= f.age()) return f.sample(x, y, z);
        return f.forecast(ix, y, iz, Math.min(s.duration(), age));
    }
}

