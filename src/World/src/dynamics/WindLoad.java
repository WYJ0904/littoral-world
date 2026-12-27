package dynamics;

import java.util.Map;
import littoral.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

public final class WindLoad {
    private WindLoad() {}

    /** A local vortex. Drag scales with speed squared and exposed projected area. */
    record Gust(double cx, double cz, double pressure, double radius) {
        Vec3 pressure(BlockPos p, Map<BlockPos, BlockState> around) {
            double dx = p.getX() + .5 - cx, dz = p.getZ() + .5 - cz;
            double r = Math.hypot(dx, dz);
            if (r > radius) return Vec3.ZERO;
            double nx = r < .001 ? 1 : dx / r, nz = r < .001 ? 0 : dz / r;
            double ux = .92 * nz - .39 * nx, uz = -.92 * nx - .39 * nz;
            double area = around.get(ux > 0 ? p.west() : p.east()).isAir() ? Math.abs(ux) : 0;
            if (around.get(uz > 0 ? p.north() : p.south()).isAir()) area += Math.abs(uz);
            double q = pressure * area * (1 - .75 * r * r / (radius * radius));
            return new Vec3(ux * q, 0, uz * q);
        }
    }

    public static boolean fracture(ServerLevel level, double cx, double cz, int index) {
        return fracture(level, cx, cz, index, 1);
    }

    /** Probe one already-loaded roof, then ask the normal structural solver to find the failure.
     * The storm counter advances only after a real transfer to moving bodies. */
    public static boolean fracture(ServerLevel level, double cx, double cz, int index, double power) {
        var cfg = Config.current();
        if (cfg.disaster() < 2 || cfg.physics() == 0 || Dynamics.solver.size() != 0
                || Dynamics.active() >= cfg.maxBodies() || level.players().size() != 1
                || !Double.isFinite(cx) || !Double.isFinite(cz) || !Double.isFinite(power) || power <= 0) return false;
        double angle = index * 2.399963;
        double radius = index % 17 == 0 ? 0 : Math.sqrt(Math.floorMod(index, 97)) * 1.24;
        if (radius > Budget.limits.eventRadius()) return false;
        int x = (int)Math.floor(cx + Math.cos(angle) * radius);
        int z = (int)Math.floor(cz + Math.sin(angle) * radius);
        if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return false;
        int roof = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        var top = new BlockPos(x, roof, z);
        if (!Dynamics.available(level, top) || !Dynamics.enabled(level, Vec3.atCenterOf(top))) return false;
        var budget = new Budget(level, Vec3.atCenterOf(top), Math.min(24, Budget.limits.eventBodies()), true);
        if (budget.slots() == 0 || !budget.scan()) return false;
        var state = level.getBlockState(top);
        if (!Solver.material(state) || state.is(BlockTags.LOGS)) return false;
        double speed = Math.min(2, power * cfg.severity() / 65.);
        double pressure = speed * speed * (cfg.disaster() == 3 ? 3.1 : 1.55);
        return Dynamics.solver.wind(budget, top, state, new Gust(cx, cz, pressure, Budget.limits.eventRadius()));
    }
}
