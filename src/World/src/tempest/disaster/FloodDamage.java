package tempest.disaster;

import dynamics.Dynamics;
import dynamics.HydraulicLoad;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import littoral.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import tempest.Basin;
import tempest.Storm;
import tempest.disaster.DamageBudget.Kind;
import tempest.disaster.HydraulicStress.Material;
import static tempest.disaster.FloodMaterials.*;

/** Integrated server only. Erosion changes the real bed, including during the current surge. */
public final class FloodDamage {
    private static FloodDamage event;
    private static volatile String report = "floodDamage=0";

    private final Basin basin;
    private final DamageBudget budget = new DamageBudget();
    private final ArrayDeque<Contact> watching = new ArrayDeque<>();
    private final Long2ObjectOpenHashMap<Contact> positions = new Long2ObjectOpenHashMap<>();
    private final Long2IntOpenHashMap lowest = new Long2IntOpenHashMap();
    private final Map<BlockPos, BlockState> supports = new LinkedHashMap<>();
    private HydraulicLoad batch;
    private int cursor, lastAge = -1, mode, severity, banks;
    private boolean physics;
    private int probes, readings, refused, checks, recuts, coast, maxWrites, throttled;
    private int drift, driftAttempts, driftDeferred;
    private long deadline;

    private static final class Contact {
        final Kind kind;
        final BlockPos pos, source;
        final BlockState before, above;
        final Material material;
        final Direction face;
        final HydraulicStress stress = new HydraulicStress();
        int sampled;
        double incidentX, incidentZ, impactDepth;

        Contact(Kind kind, BlockPos pos, BlockState before, BlockState above, Material material,
                BlockPos source, Direction face) {
            this.kind = kind;
            this.pos = pos;
            this.before = before;
            this.above = above;
            this.material = material;
            this.source = source;
            this.face = face;
        }
    }

    private FloodDamage(Basin basin) {
        this.basin = basin;
        lowest.defaultReturnValue(Integer.MAX_VALUE);
    }

    public static String diagnostics() {
        return report;
    }

    /** Server-thread route planning must not send a villager onto a failing road or pier. */
    public static boolean unstable(BlockPos p) {
        var c = event == null ? null : event.positions.get(p.asLong());
        return c != null && c.stress.unstable(c.material);
    }

    public static void reset() {
        event = null;
        report = "floodDamage=0";
    }

    public static void tick(ServerLevel level, Storm storm, int age) {
        if (storm == null || storm.kind() != 4 || storm.basin() == null || storm.draining()
                || age < 0 || age >= storm.duration() || level.dimension() != Level.OVERWORLD
                || !level.getServer().isSingleplayer() || level.getServer().isPublished()
                || level.getServer().getPlayerCount() != 1 || level.players().size() != 1) {
            if (event != null) reset();
            return;
        }
        if (event == null || event.basin != storm.basin() || age < event.lastAge) {
            event = new FloodDamage(storm.basin());
            event.publish();
        }
        if (age != event.lastAge) event.advance(level, age, Config.current());
    }

    private void publish() {
        int toes = budget.count(Kind.TOE);
        report = "floodDamage=" + budget.total + " floodCrops=" + budget.count(Kind.CROP)
                + " floodFarmland=" + budget.count(Kind.FIELD) + " floodErosion=" + (budget.count(Kind.BANK) + toes)
                + " floodToes=" + toes + " floodUndercuts=" + budget.count(Kind.FOOTING)
                + " floodPiers=" + budget.count(Kind.PIER) + " floodMasonry=" + budget.count(Kind.MASONRY)
                + " floodRoads=" + budget.count(Kind.ROAD) + " floodDecks=" + budget.count(Kind.DECK)
                + " floodDrift=" + drift + " floodDriftDeferred=" + driftDeferred
                + " floodRecuts=" + recuts + " floodCoast=" + coast + " floodChecks=" + checks
                + " floodProbes=" + probes + " floodReadings=" + readings + " floodProtected=" + refused
                + " floodPeakWrites=" + maxWrites + " floodThrottled=" + throttled;
    }

    private void clearContacts() {
        watching.clear();
        positions.clear();
        banks = 0;
    }

    private void advance(ServerLevel level, int age, Config cfg) {
        batch = null;
        if (age != lastAge + 1 || mode != cfg.disaster() || severity != cfg.severity()
                || physics != (cfg.physics() > 0)) {
            clearContacts();
            mode = cfg.disaster();
            severity = cfg.severity();
            physics = cfg.physics() > 0;
        }
        lastAge = age;
        if (mode == 0) return;
        var f = basin.frame();
        budget.begin(mode, age, level.getServer().getAverageTickTimeNanos());
        if (budget.survey == 0 || f.wetCount() == 0) {
            if (!watching.isEmpty()) clearContacts();
            return;
        }
        deadline = System.nanoTime() + budget.nanos;
        driftAttempts = 0;
        int initial = budget.total;
        int limit = budget.readings;
        // Round robin: no event quota, no permanently exhausted column. Already
        // saturated contacts still need a fresh wet reading before a deferred cut.
        while (limit-- > 0 && !watching.isEmpty() && System.nanoTime() < deadline) {
            var c = watching.getFirst();
            if (age - c.sampled < HydraulicStress.PERIOD) break;
            watching.removeFirst();
            if (measure(level, f, cfg, c)) watching.addLast(c);
            else {
                positions.remove(c.pos.asLong());
                if (c.kind == Kind.BANK) --banks;
            }
        }
        if (!supports.isEmpty()) {
            if (Config.current() == cfg && batch.supportLost(level, supports)) checks++;
            supports.clear();
        }
        batch = null;
        maxWrites = Math.max(maxWrites, budget.total - initial);
        int first = cursor;
        f.forEach(first, budget.survey, (x, z, bed, depth, vx, vz) -> {
            if (System.nanoTime() >= deadline) return;
            ++cursor;
            if (depth > .04 && watching.size() < 1536 && margin(level, x, z, 4))
                inspect(level, f, cfg, x, z, bed, depth, vx, vz);
        });
        if (System.nanoTime() >= deadline) ++throttled;
        cursor = Math.floorMod(cursor, f.wetCount());
        if (budget.total != initial || age % 20 == 0) publish();
    }

    private static boolean margin(ServerLevel level, int x, int z, int pad) {
        var chunks = level.getChunkSource();
        int x0 = (x-pad) >> 4, x1 = (x+pad) >> 4, z0 = (z-pad) >> 4, z1 = (z+pad) >> 4;
        return chunks.getChunkNow(x0, z0) != null && (x0 == x1 || chunks.getChunkNow(x1, z0) != null)
                && (z0 == z1 || chunks.getChunkNow(x0, z1) != null)
                && (x0 == x1 || z0 == z1 || chunks.getChunkNow(x1, z1) != null);
    }

    private static boolean local(ServerLevel level, BlockPos p) {
        return level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)
                && level.isPositionEntityTicking(p);
    }

    private void inspect(ServerLevel level, Basin.Frame f, Config cfg, int x, int z,
                         double bed, double depth, double vx, double vz) {
        ++probes;
        var water = new BlockPos(x, (int)Math.ceil(bed), z);
        if (!local(level, water)) return;
        var top = water.below();
        var ground = level.getBlockState(top);
        var plant = level.getBlockState(water);
        if (ground.is(Blocks.FARMLAND)) {
            if (plant.is(BlockTags.CROPS)) add(level, f, cfg, Kind.CROP, water, Material.CROP, water, null);
            else if (plant.isAir()) add(level, f, cfg, Kind.FIELD, top, Material.FURROW, water, null);
        } else if (open(plant)) {
            // Vanilla water forms the initial free surface. Shear also reaches the
            // actual bed in a shallow estuary, with attenuation through that column.
            boolean sea = ground.is(Blocks.WATER);
            for (int i = 0; i < 3 && ground.is(Blocks.WATER) && mode >= 2; ++i) {
                top = top.below();
                ground = level.getBlockState(top);
            }
            if (!positions.containsKey(top.asLong())) {
                Material road = sea ? null : road(level, top, ground);
                Material soil = soil(ground);
                if (road != null && mode >= 2) add(level, f, cfg, Kind.ROAD, top, road, water, null);
                else if (soil != null && (mode >= 2 || soil == Material.LOOSE || soil == Material.MUD))
                    add(level, f, cfg, Kind.BANK, top, soil, water, null);
                else if (mode >= 2 && physics && timber(level, top, ground))
                    add(level, f, cfg, Kind.DECK, top, Material.PLANK, water, null);
            }
        }
        if (mode < 2 || depth < .15 || !open(plant)) return;
        // Attack the first real obstacle at the water line, not the heightmap roof.
        // A channel beside a house can reach a post under an eave. No tunnelling.
        boolean seawater = level.getBlockState(water.below()).is(Blocks.WATER);
        for (var face : SIDES) {
            int dx = face.getStepX(), dz = face.getStepZ();
            if (incident(f, x, z, dx, dz, vx, vz) < .004) continue;
            if (seawater) trace(level, f, cfg, water.below(), face);
            if (!f.wet(x + dx, z + dz) || f.bed(x + dx, z + dz) > bed + .1) {
                trace(level, f, cfg, water, face);
                // The bed can drop while the jet still hits the original wall.
                // Sample the lower submerged facade as well as its newly exposed foot.
                if (depth > 1.35 && open(level.getBlockState(water.above())))
                    trace(level, f, cfg, water.above(), face);
            }
        }
    }

    private void trace(ServerLevel level, Basin.Frame f, Config cfg, BlockPos source, Direction face) {
        for (int step = 1; step <= 3; ++step) {
            var p = source.relative(face, step);
            var state = level.getBlockState(p);
            if (open(state)) continue;
            if (positions.containsKey(p.asLong())) return;
            var above = p.above();
            var cap = level.getBlockState(above);
            var earth = soil(state);
            if (earth != null) {
                if (built(level, above, cap)) add(level, f, cfg, Kind.FOOTING, p, earth, source, face);
                else if (open(cap)) add(level, f, cfg, Kind.BANK, p, earth, source, face);
            } else if (physics && built(level, p, state)) {
                if (masonry(state)) {
                    if (!open(cap) || built(level, p.above(2), level.getBlockState(p.above(2))))
                        add(level, f, cfg, Kind.MASONRY, p, Material.MASONRY, source, face);
                } else {
                    boolean deck = state.is(BlockTags.PLANKS) && open(cap);
                    add(level, f, cfg, deck ? Kind.DECK : Kind.PIER, p,
                            deck ? Material.PLANK : Material.TIMBER, source, face);
                }
                // Expose the toe independently, so the next wet frame can enter
                // the trench and carry momentum into the support underneath.
                var toe = p.relative(face.getOpposite()).below();
                var lip = level.getBlockState(toe);
                var mat = soil(lip);
                if (mat != null && open(level.getBlockState(toe.above())))
                    add(level, f, cfg, Kind.TOE, toe, mat, source, face);
            }
            return;
        }
    }

    private void add(ServerLevel level, Basin.Frame f, Config cfg, Kind kind, BlockPos p, Material material,
                     BlockPos source, Direction face) {
        // Reserve measurements for buildings and fields even on extensive mud flats.
        if (positions.containsKey(p.asLong()) || kind == Kind.BANK && banks >= 896 || watching.size() >= 1536
                || !local(level, p) || kind.structural() && !canReach(level, p, cfg)) return;
        var before = level.getBlockState(p);
        if (before.hasBlockEntity() || !before.getFluidState().isEmpty()) return;
        var c = new Contact(kind, p, before, level.getBlockState(p.above()), material, source, face);
        load(level, f, c);
        if (!c.stress.stressedSince(lastAge)) return;
        watching.addLast(c);
        positions.put(p.asLong(), c);
        if (kind == Kind.BANK) ++banks;
    }

    private boolean canReach(ServerLevel level, BlockPos p, Config cfg) {
        return physics && mode >= 2 && level.players().getFirst().distanceToSqr(
                p.getX() + .5, p.getY() + .5, p.getZ() + .5) <= cfg.radius() * cfg.radius();
    }

    // At a closed face the normal velocity in the boundary cell may be almost
    // zero. Use incident momentum from the connected cell immediately upstream.
    private static double incident(Basin.Frame f, int x, int z, int dx, int dz, double vx, double vz) {
        double local = vx * dx + vz * dz;
        int u = x - dx, v = z - dz;
        if (local < -.004 || !f.wet(u, v) || f.surface(u, v) <= f.bed(x, z)
                || f.surface(x, z) <= f.bed(u, v)) return local;
        return Math.max(local, .72 * (f.flowX(u, v) * dx + f.flowZ(u, v) * dz));
    }

    private boolean load(ServerLevel level, Basin.Frame f, Contact c) {
        int x = c.source.getX(), z = c.source.getZ(), dx = 0, dz = 0;
        double vx = f.flowX(x, z), vz = f.flowZ(x, z);
        double depth = f.depth(x, z);
        double resistance = 1;
        if (c.face != null) {
            dx = c.face.getStepX();
            dz = c.face.getStepZ();
            double forward = incident(f, x, z, dx, dz, vx, vz);
            vx = forward * dx;
            vz = forward * dz;
            depth = Math.min(depth, f.surface(x, z) - c.source.getY());
        } else {
            // Bed drag is concentrated at steps and channels. Momentum at the
            // sea floor falls off with the intervening vanilla water depth.
            double bed = f.bed(x, z);
            for (var side : SIDES) {
                int nx = x + side.getStepX(), nz = z + side.getStepZ();
                if (f.wet(nx, nz)) resistance -= .075 * Math.min(1, Math.abs(bed - f.bed(nx, nz)));
            }
            resistance *= 1 + .48 * Math.max(0, bed - c.pos.getY() - 1);
        }
        if (c.kind.structural()) {
            int braces = 0;
            for (var side : SIDES) {
                var q = c.pos.relative(side);
                if (level.getBlockState(q).isFaceSturdy(level, q, side.getOpposite())) ++braces;
            }
            resistance *= HydraulicStress.footingResistance(c.material, braces);
        }
        ++readings;
        c.sampled = lastAge;
        if (!c.stress.sample(lastAge, depth, vx, vz, dx, dz, c.material, resistance, mode, severity)) return false;
        // Retain this measurement only. A side hit transfers the incident normal
        // component at the elevation of the face, a top hit the full bed current.
        c.incidentX = vx;
        c.incidentZ = vz;
        c.impactDepth = depth;
        return true;
    }

    private static boolean exposed(ServerLevel level, Basin.Frame f, Contact c) {
        int x = c.source.getX(), z = c.source.getZ();
        if (!f.wet(x, z) || f.depth(x, z) <= .04 || f.surface(x, z) <= c.source.getY()) return false;
        int y = (int)Math.ceil(f.bed(x, z));
        if (c.face == null && y != c.source.getY()) return false;
        if (c.source.getY() < y && (y != c.source.getY() + 1
                || !level.getBlockState(c.source).is(Blocks.WATER))) return false;
        if (c.source.getY() > y + 2) return false;
        if (c.kind == Kind.CROP) return level.getBlockState(c.pos.below()).is(Blocks.FARMLAND);
        if (c.face == null) {
            for (int h = c.pos.getY() + 1; h <= y; ++h)
                if (!open(level.getBlockState(new BlockPos(x, h, z)))) return false;
            return true;
        }
        int length = Math.abs(c.pos.getX() - x) + Math.abs(c.pos.getZ() - z);
        for (int n = 0; n < Math.max(1, length); ++n)
            if (!open(level.getBlockState(c.source.relative(c.face, n)))) return false;
        return true;
    }

    private boolean measure(ServerLevel level, Basin.Frame f, Config cfg, Contact c) {
        var p = c.pos;
        if (!margin(level, c.source.getX(), c.source.getZ(), 4) || !local(level, p)
                || !local(level, c.source) || level.getBlockState(p) != c.before
                || level.getBlockState(p.above()) != c.above || !exposed(level, f, c)) return false;
        if (!load(level, f, c)) return c.stress.stressedSince(lastAge - 36);
        if (budget.remaining <= 0) return true;
        if (c.kind.structural()) {
            if (!canReach(level, p, cfg)) return false;
            if (Dynamics.pending() > 0 || Dynamics.active() >= cfg.maxBodies() || supports.size() >= 3
                    || !supports.isEmpty() && supports.keySet().iterator().next().distSqr(p) > 64) return true;
        }
        if (!margin(level, p.getX(), p.getZ(), 2) || !safe(level, p, c.kind)) {
            ++refused;
            return false;
        }
        boolean shore = false;
        for (var face : SIDES)
            if (level.getFluidState(p.relative(face)).is(FluidTags.WATER)) shore = true;
        if (level.getFluidState(p.above()).is(FluidTags.WATER)) shore = true;
        if (Config.current() != cfg) return false;
        // One event budget covers both this tick's timber transfers and the
        // consequent support check, including stone and soil footings.
        if (c.kind.structural()) {
            if (batch == null) batch = new HydraulicLoad();
            if (!batch.allows(level, p)) return true;
        }
        if (mode == 1 && c.kind == Kind.FIELD) {
            var dirt = Block.pushEntitiesUp(c.before, Blocks.DIRT.defaultBlockState(), level, p);
            if (!level.setBlock(p, dirt, Block.UPDATE_ALL, 1)) return false;
        } else if (c.kind == Kind.PIER || c.kind == Kind.DECK) {
            // Transfer the original block exactly once. A refused admission leaves the
            // static structure intact and must pass a fresh load/geometry check later.
            if (driftAttempts >= 3) return true;
            if (c.before.hasBlockEntity() || !c.before.getFluidState().isEmpty()
                    || !c.before.isCollisionShapeFullBlock(level, p)
                    || !(c.before.is(BlockTags.PLANKS) || c.before.is(BlockTags.LOGS))) return false;
            ++driftAttempts;
            if (!batch.detach(level, p, c.before, c.incidentX, c.incidentZ, c.impactDepth, c.face)) {
                ++driftDeferred;
                return true;
            }
            ++drift;
        } else {
            // Use normal world updates, but only the crop harvest spawns item stacks.
            if (!level.destroyBlock(p, c.kind == Kind.CROP, null, 2)) return false;
        }
        if (c.kind.structural()) supports.put(p, c.before);
        basin.changed(p);
        if (shore) ++coast;
        if (c.kind.terrain()) {
            long column = BlockPos.asLong(p.getX(), 0, p.getZ());
            int previous = lowest.get(column);
            if (p.getY() < previous) {
                if (previous != Integer.MAX_VALUE) ++recuts;
                lowest.put(column, p.getY());
            }
        }
        budget.record(c.kind);
        return false;
    }
}
