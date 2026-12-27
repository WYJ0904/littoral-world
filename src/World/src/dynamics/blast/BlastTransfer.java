package dynamics;

import java.util.*;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/** One transfer per destructive server explosion. No extra damage pass or loot roll. */
public final class BlastTransfer {
    /** Secondary counts accepted support checks. Collapsed counts actual released
     * cells from those checks, including any continued propagation on later ticks. */
    public record Stats(long events, long candidates, long admitted, long recoverable,
                        long fragments, long impulse, long secondary, long collapsed,
                        long occluded, long fallback, long spinning, double peakSpeed, double peakSpin) {}

    private static int tick, thisTick;
    private static long events, candidates, admitted, recoverable, fragments, impulse;
    private static long secondary, collapsed, occluded, fallback, spinning;
    private static double peakSpeed, peakSpin;
    private static volatile Stats published = snapshot();

    private static Stats snapshot() {
        return new Stats(events, candidates, admitted, recoverable, fragments, impulse,
            secondary, collapsed, occluded, fallback, spinning, peakSpeed, peakSpin);
    }

    public static Stats stats() { return published; }

    static void reset() {
        tick = thisTick = 0;
        events = candidates = admitted = recoverable = fragments = impulse = 0;
        secondary = collapsed = occluded = fallback = spinning = 0;
        peakSpeed = peakSpin = 0;
        published = snapshot();
    }

    static void collapsed(Budget budget, int released) {
        if (!budget.blast) return;
        collapsed += released;
        published = snapshot();
    }

    private static final int MAX_APPROVED = 2048, MAX_SUPPORTS = 128;
    private record Plan(BlockState state, BlastField.Hit hit) {}
    private record Drop(ItemStack stack, BlockPos at) {}
    private final ServerLevel level;
    private final Budget budget;
    private final BlastField field;
    private final Set<BlockPos> approved = new HashSet<>();
    private final Map<BlockPos, BlockState> sampled = new HashMap<>();
    private final Map<BlockPos, Plan> plans = new HashMap<>();
    private final Map<BlockPos, BlockState> structure = new LinkedHashMap<>();
    private final Map<BlockPos, BlockState> supports = new LinkedHashMap<>();
    private final int launchLimit;
    private int launched;
    private boolean exhausted;

    public static BlastTransfer begin(ServerExplosion blast, List<BlockPos> blocks) {
        var mode = blast.getBlockInteraction();
        if (mode != Explosion.BlockInteraction.DESTROY &&
                mode != Explosion.BlockInteraction.DESTROY_WITH_DECAY) return null;
        if (!(blast.radius() > 0) || !Float.isFinite(blast.radius()) ||
                !Dynamics.enabled(blast.level(), blast.center())) return null;
        int now = blast.level().getServer().getTickCount();
        if (tick != now) {
            tick = now;
            thisTick = 0;
        }
        if (thisTick >= Budget.limits.blasts()) {
            Budget.totalLimited++;
            return null;
        }
        thisTick++;
        events++;
        return new BlastTransfer(blast, blocks);
    }

    private BlastTransfer(ServerExplosion blast, List<BlockPos> blocks) {
        level = blast.level();
        budget = new Budget(level, blast.center());
        budget.blast = true;
        int slots = budget.slots();
        // Reserve capacity for actual loss of support after the block loop.
        launchLimit = Math.min(16, slots == 1 ? 1 : slots * 3 / 4);
        double reach = Math.min(Budget.limits.eventRadius(), 2.0 * blast.radius());
        field = new BlastField(budget.origin, reach, this::transmission);
        int visited = 0;
        for (var pos : blocks) {
            if (++visited > MAX_APPROVED) break;
            if (pos.distToCenterSqr(budget.origin) < reach * reach) approved.add(pos.immutable());
        }
        // All paths are sampled against the same, intact world. Existing bodies must
        // receive this hit only once, before any new ones enter the runtime.
        if (slots > 0) plan(slots);
        pushMoving();
    }

    private BlockState read(BlockPos pos) {
        var state = sampled.get(pos);
        if (state != null) return state;
        if (exhausted || !Dynamics.available(level, pos)) return null;
        if (!budget.scan()) {
            exhausted = true;
            return null;
        }
        state = level.getBlockState(pos);
        sampled.put(pos.immutable(), state);
        return state;
    }

    private double transmission(BlockPos pos) {
        var state = read(pos);
        if (state == null || state.hasBlockEntity() || !state.getFluidState().isEmpty()) return 0;
        if (state.isAir() || state.getCollisionShape(level, pos).isEmpty()) return 1;
        if (!approved.contains(pos)) return 0;
        return 1 / (1 + .28 * Math.max(0, state.getBlock().getExplosionResistance()));
    }

    private boolean structural(BlockState state, BlockPos pos) {
        if (Solver.crafted(state)) return true;
        if (!state.is(BlockTags.LOGS) || !Solver.material(state)) return false;
        for (var face : Direction.values()) {
            var neighbor = read(pos.relative(face));
            if (neighbor != null && Solver.crafted(neighbor)) return true;
        }
        return false;
    }

    private void plan(int slots) {
        var nearest = new ArrayList<>(approved);
        nearest.sort(Comparator.comparingDouble(pos -> pos.distToCenterSqr(budget.origin)));
        int inspect = Math.min(512, 24 * slots);
        for (var pos : nearest) {
            if (exhausted || inspect-- <= 0 || plans.size() >= 3 * launchLimit) break;
            var state = read(pos);
            if (state == null || !structural(state, pos)) continue;
            var center = Vec3.atCenterOf(pos);
            if (!Dynamics.enabled(level, center) || !state.isCollisionShapeFullBlock(level, pos)) continue;
            candidates++;
            var material = Material.of(state);
            var hit = field.sample(center, material.mass(), material.cohesion(), null);
            if (hit.exposure() < .999) occluded++;
            if (hit.velocity().lengthSqr() > 0 && !exhausted) plans.put(pos, new Plan(state, hit));
        }
    }

    private void pushMoving() {
        int samples = 48;
        for (var body : Dynamics.bodies(level)) {
            if (exhausted || samples <= 0) break;
            var origin = budget.origin;
            double radius = field.reach + body.radius();
            if (body.position().distanceSquared(origin.x, origin.y, origin.z) > radius * radius) continue;
            boolean affected = false;
            for (var part : body.parts()) {
                var center = body.center(part);
                if (center.distanceSquared(origin.x, origin.y, origin.z) >= field.reach * field.reach) continue;
                if (samples-- <= 0 || exhausted) break;
                var point = new Vec3(center.x, center.y, center.z);
                if (!Dynamics.available(level, BlockPos.containing(point)) || !Dynamics.enabled(level, point)) continue;
                var hit = field.sample(point, part.mass(), part.cohesion(), body.rotation());
                if (hit.velocity().lengthSqr() == 0 || exhausted) continue;
                var j = hit.velocity().scale(part.mass());
                var p = hit.point();
                body.impulse(j.x, j.y, j.z, p.x, p.y, p.z);
                affected = true;
            }
            if (affected) impulse++;
        }
    }

    public void hit(BlockState state, BlockPos pos, Explosion blast, BiConsumer<ItemStack, BlockPos> drops) {
        boolean eligible = launchLimit > 0 && !state.isAir() && approved.contains(pos)
            && !state.hasBlockEntity() && state.getFluidState().isEmpty() && Dynamics.available(level, pos);
        if (eligible) {
            if (Solver.material(state)) {
                if (structure.size() < MAX_SUPPORTS) structure.put(pos.immutable(), state);
            } else if (supports.size() < MAX_SUPPORTS && Solver.support(level, pos, state)) {
                supports.put(pos.immutable(), state);
            }
        }
        var plan = plans.remove(pos);
        if (!eligible || plan == null || plan.state != state || launched >= launchLimit
                || budget.slots() == 0 || !Dynamics.safeToExpose(budget, pos, 0)) {
            state.onExplosionHit(level, pos, blast, drops);
            return;
        }

        // Let vanilla decide removal, decay, loot tables, source attribution and
        // neighbor reactions. Hold this one callback's output until admission.
        var loot = new ArrayList<Drop>(1);
        state.onExplosionHit(level, pos, blast, (stack, at) -> loot.add(new Drop(stack, at.immutable())));
        boolean single = loot.size() == 1 && pos.equals(loot.getFirst().at)
            && ItemStack.matches(loot.getFirst().stack, new ItemStack(state.getBlock()));
        boolean ownsItem = single && level.getGameRules().get(GameRules.BLOCK_DROPS);
        var hit = plan.hit;
        if ((loot.isEmpty() || single) && Dynamics.debris(budget, pos, state, hit.velocity(), hit.spin(), ownsItem)) {
            launched++;
            admitted++;
            if (ownsItem) recoverable++;
            else fragments++;
            if (hit.spin().lengthSqr() > 1e-8) spinning++;
            peakSpeed = Math.max(peakSpeed, hit.velocity().length());
            peakSpin = Math.max(peakSpin, hit.spin().length());
        } else {
            fallback++;
            for (var drop : loot) drops.accept(drop.stack, drop.at);
        }
    }

    private void confirm(Map<BlockPos, BlockState> before, Map<BlockPos, BlockState> missing) {
        for (var entry : before.entrySet()) {
            if (missing.size() >= MAX_SUPPORTS || !budget.scan()) break;
            var pos = entry.getKey();
            if (Dynamics.available(level, pos) && level.getBlockState(pos).isAir()) missing.put(pos, entry.getValue());
        }
    }

    public void finish() {
        var missing = new LinkedHashMap<BlockPos, BlockState>();
        confirm(structure, missing);
        confirm(supports, missing);
        if (!missing.isEmpty() && Dynamics.solver.check(budget, missing)) secondary++;
        published = snapshot();
    }
}
