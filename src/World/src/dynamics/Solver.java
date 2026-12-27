package dynamics;

import dynamics.structure.Frame;
import dynamics.structure.Frame.Member;
import dynamics.structure.Frame.Point;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Collect only the frame touched by a real event. Server thread only. */
final class Solver {
    private static final Direction[] DIR = Direction.values();
    private static final Pattern STRUCTURAL = Pattern.compile(
        ".*_(planks|log|wood|hyphae|concrete|stained_glass)|(stripped_)?(crimson|warped)_stem|" +
        "glass|tinted_glass|bricks|.*_bricks|deepslate_tiles|white_terracotta|cyan_terracotta|calcite|" +
        "cobblestone|mossy_cobblestone|smooth_stone|quartz_block|quartz_pillar|smooth_quartz|" +
        "(waxed_)?(exposed_|weathered_|oxidized_)?cut_copper|copper_block|gold_block|iron_block|" +
        "sea_lantern|.*_froglight|dark_prismarine");
    private static final Map<Block, Boolean> materials = new IdentityHashMap<>();

    static boolean material(BlockState state) {
        if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
        return materials.computeIfAbsent(state.getBlock(), block -> {
            var id = BuiltInRegistries.BLOCK.getKey(block);
            return id.getNamespace().equals("minecraft") && !id.getPath().startsWith("infested_")
                    && (block instanceof StairBlock || STRUCTURAL.matcher(id.getPath()).matches());
        });
    }

    static boolean support(ServerLevel level, BlockPos pos, BlockState state) {
        return !state.isAir() && !state.is(BlockTags.LEAVES)
                && (material(state) || state.isFaceSturdy(level, pos, Direction.UP));
    }

    static boolean crafted(BlockState s) {
        return material(s) && !s.is(Blocks.CALCITE) && (!s.is(BlockTags.LOGS)
                || BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath().startsWith("stripped_"));
    }

    private record Check(Budget budget, Map<BlockPos, BlockState> removed, BlockPos added, BlockState expected,
                         WindLoad.Gust gust, boolean deferred) {}
    private final Deque<Check> checks = new ArrayDeque<>();

    int size() { return checks.size(); }
    void clear() { checks.clear(); }
    void cancelDisasters() { checks.removeIf(job -> job.budget.disaster); }

    private boolean enqueue(Check job) {
        if (checks.size() >= Budget.limits.queue()) {
            Budget.totalLimited++;
            return false;
        }
        checks.addLast(job);
        return true;
    }

    boolean check(Budget budget, Map<BlockPos, BlockState> removed) {
        if (removed.isEmpty()) return false;
        if (removed.size() > 128) {
            Budget.totalLimited++;
            return false;
        }
        return enqueue(new Check(budget, new LinkedHashMap<>(removed), null, null, null, false));
    }

    boolean placed(Budget budget, BlockPos pos, BlockState state) {
        if (!material(state)) return false;
        for (var job : checks)
            if (job.budget.level == budget.level && pos.equals(job.added) && job.expected == state) return false;
        return enqueue(new Check(budget, Map.of(), pos.immutable(), state, null, false));
    }

    boolean wind(Budget budget, BlockPos roof, BlockState state, WindLoad.Gust gust) {
        if (!checks.isEmpty() || budget.slots() == 0) return false;
        return solve(new Check(budget, Map.of(), roof, state, gust, false));
    }

    void tick() {
        var job = checks.pollFirst();
        if (job == null) return;
        job.budget.refresh();
        // An explosion can have consumed the whole tick on debris. Its structural
        // pass shares the event budget but may use the next fresh tick once.
        if (Budget.busyTick() && !job.deferred) {
            checks.addFirst(new Check(job.budget, job.removed, job.added, job.expected, job.gust, true));
            return;
        }
        if (job.budget.slots() == 0) {
            Budget.totalLimited++;
            return;
        }
        solve(job);
    }

    private boolean solve(Check job) {
        var survey = new Survey(job);
        if (!survey.collect()) return false;
        var result = Frame.solve(survey.prior, survey.current, survey.bearings, job.budget.slots());
        if (result.limited()) Budget.totalLimited++;
        var departed = new LinkedHashMap<BlockPos, BlockState>();
        for (var part : result.fragments()) {
            var group = new LinkedHashMap<BlockPos, BlockState>();
            boolean built = false;
            for (var p : part.cells()) {
                var pos = new BlockPos(p.x(), p.y(), p.z());
                var state = survey.live.get(pos);
                built |= crafted(state);
                group.put(pos, state);
            }
            if (!built) continue;
            var velocity = new Vec3(part.vx(), part.vy(), part.vz());
            var spin = new Vec3(part.wx(), part.wy(), part.wz());
            if (Dynamics.release(job.budget, group, velocity, spin)) departed.putAll(group);
        }
        if (departed.isEmpty()) return false;
        BlastTransfer.collapsed(job.budget, departed.size());
        if (result.remaining()) {
            // Replay just the prior load paths. Read the live graph again next tick:
            // a new brace, a landing or an occupied source can stop propagation.
            var removed = new LinkedHashMap<>(job.removed);
            removed.putAll(departed);
            if (removed.size() > Frame.MAX_CELLS) Budget.totalLimited++;
            else enqueue(new Check(job.budget, removed, null, null, null, false));
        }
        return true;
    }

    private static final class Survey {
        private final Check job;
        private final Budget budget;
        private final ServerLevel level;
        private final Map<BlockPos, BlockState> live = new HashMap<>(), missing = new HashMap<>();
        private final Map<Point, Member> prior = new LinkedHashMap<>(), current = new LinkedHashMap<>();
        private final Map<Point, Double> bearings = new HashMap<>();
        private final Set<BlockPos> seen = new HashSet<>();
        private final Deque<BlockPos> todo = new ArrayDeque<>();
        private boolean oversized, local;

        Survey(Check job) {
            this.job = job;
            budget = job.budget;
            level = budget.level;
        }

        private BlockState read(BlockPos p) {
            var known = live.get(p);
            if (known != null) return known;
            if (!Dynamics.available(level, p) || !budget.scan()) return null;
            var state = level.getBlockState(p);
            live.put(p, state);
            return state;
        }

        private boolean add(BlockPos p) {
            if (seen.contains(p)) return true;
            var point = new Point(p.getX(), p.getY(), p.getZ());
            if (bearings.containsKey(point)) return true;
            var center = Vec3.atCenterOf(p);
            int range = Budget.limits.chain();
            if (!Dynamics.enabled(level, center)) {
                Budget.totalLimited++;
                return false;
            }
            if (center.distanceToSqr(budget.origin) > range * range) {
                oversized = true;
                return false;
            }
            // Preserve the joint to the actual floor, but do not traverse a street
            // through unchanged floor tiles resting directly on solid ground.
            if (!missing.containsKey(p) && !p.equals(job.added)) {
                var under = p.below();
                var below = read(under);
                if (below == null) return false;
                boolean fixed = !missing.containsKey(under) && !material(below) && support(level, under, below);
                if (fixed || local && intactColumn(p, range)) {
                    bearings.put(point, Material.of(live.get(p)).cohesion());
                    return true;
                }
            }
            if (seen.size() >= Frame.MAX_CELLS) {
                oversized = true;
                return false;
            }
            seen.add(p);
            todo.addLast(p);
            return true;
        }

        /** Only cut a large, connected district at a verified load-bearing column.
         * Never treat an unexplored or unloaded continuation as air or as a support. */
        private boolean intactColumn(BlockPos p, int range) {
            int margin = Math.max(4, Budget.limits.eventRadius() / 2);
            double dx = p.getX() + .5 - budget.origin.x, dz = p.getZ() + .5 - budget.origin.z;
            if (dx * dx + dz * dz < margin * margin) return false;
            for (int step = 0; step <= Math.min(range, 12); step++, p = p.below()) {
                if (missing.containsKey(p) || p.equals(job.added) || seen.contains(p)) return false;
                var center = Vec3.atCenterOf(p);
                if (center.distanceToSqr(budget.origin) > range * range || !Dynamics.enabled(level, center)) return false;
                var state = read(p);
                if (state == null || state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
                if (!material(state)) return support(level, p, state);
                if (state.getBlock() instanceof StairBlock || !crafted(state)
                        || Material.of(state).cohesion() < .75) return false;
            }
            return false;
        }

        boolean collect() {
            if (traverse()) return true;
            if (!oversized) return false;
            Budget.totalLimited++;
            // Reuse every sampled state and the same read budget. A second overflow
            // or an unprovable boundary leaves all sources in the world.
            local = true;
            prior.clear();
            current.clear();
            bearings.clear();
            seen.clear();
            todo.clear();
            return traverse();
        }

        private boolean traverse() {
            if (job.added != null) {
                if (read(job.added) != job.expected || !add(job.added)) return false;
            }
            for (var entry : job.removed.entrySet()) {
                var p = entry.getKey();
                var state = read(p);
                if (state == null) return false;
                // A surge may refill a broken footing before the queued pass.
                // Waterlogged blocks and replacement solids are still occupied.
                var former = entry.getValue();
                if ((state.isAir() || budget.hydraulic && state.is(Blocks.WATER))
                        && former.getFluidState().isEmpty() && !former.hasBlockEntity()) missing.put(p, former);
            }
            for (var p : job.removed.keySet()) {
                var original = missing.get(p);
                if (original == null) continue;
                if (material(original)) {
                    if (!add(p)) return false;
                } else if (support(level, p, original)) {
                    var above = p.above();
                    var top = read(above);
                    if (top == null || material(missing.getOrDefault(above, top)) && !add(above)) return false;
                }
            }
            boolean built = false;
            while (!todo.isEmpty()) {
                var p = todo.removeFirst();
                var state = missing.getOrDefault(p, live.get(p));
                boolean present = !missing.containsKey(p);
                boolean existed = job.gust != null || !p.equals(job.added);
                var under = p.below();
                var below = read(under);
                if (below == null) return false;
                var oldBelow = missing.getOrDefault(under, below);
                boolean base = !material(below) && support(level, under, below);
                boolean wasBase = !material(oldBelow) && support(level, under, oldBelow);
                // No force is transmitted farther through a verified, unchanged footing.
                boolean terminal = base && wasBase && present;
                boolean log = state.is(BlockTags.LOGS) && !crafted(state), foliage = false;
                if (!terminal) {
                    for (var d : DIR) {
                        var q = p.relative(d);
                        if (!level.isInsideBuildHeight(q)) continue;
                        var neighbor = read(q);
                        if (neighbor == null) return false;
                        if (log && neighbor.is(BlockTags.LEAVES)) foliage = true;
                        if (material(missing.getOrDefault(q, neighbor)) && !add(q)) return false;
                    }
                }
                var material = Material.of(state);
                var key = new Point(p.getX(), p.getY(), p.getZ());
                if (existed) prior.put(key, new Member(material.mass(), material.cohesion(), wasBase || foliage, 0, 0));
                if (!present) continue;
                built |= crafted(state);
                Vec3 wind = job.gust == null || terminal ? Vec3.ZERO : job.gust.pressure(p, live);
                current.put(key, new Member(material.mass(), material.cohesion(), base || foliage, wind.x, wind.z));
            }
            return built;
        }
    }
}
