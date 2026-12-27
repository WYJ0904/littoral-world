package survey.hydrocheck;

import java.nio.file.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;

/**
 * Dedicated QA actor only. The initial observation pose is chosen once. Each later
 * operation must hit the tracked column using the actor's actual view and reach.
 */
public final class BarrierInteraction {
    private final Barrier dam;
    private final ServerPlayer actor;
    private final boolean wasFlying;
    private final Vec3 pose;
    private long due;
    private int pending;
    private boolean raising;

    private static void validate(ServerPlayer p) {
        var s = p.level().getServer();
        if (!Boolean.getBoolean("lw.disposable") || !Files.isRegularFile(Path.of(".test-sentinel")) ||
                !s.isSameThread() || !s.isSingleplayer() || s.isPublished() || s.getPlayerCount() != 1 ||
                p.level() != s.overworld() || !p.isCreative() || !p.getAbilities().mayfly || !p.isAlive() ||
                p.isPassenger() || p.isVehicle() || p.isSleeping() || p.isUsingItem())
            throw new IllegalStateException("private creative idle QA actor required");
    }
    public BarrierInteraction(ServerPlayer p, Barrier dam) {
        validate(p);
        this.dam = dam;
        actor = p;
        wasFlying = p.getAbilities().flying;
        var level = p.level();
        var b = dam.centreBlock();
        if (b == null || !level.hasChunkAt(b) || !level.getBlockState(b).is(Barrier.MATERIAL))
            throw new IllegalStateException("missing tracked centre");
        // From here a five-block creative reach spans both additions and the two original courses.
        pose = new Vec3(b.getX()+.5, b.getY()+3.10, b.getZ()+.5);
        var body = p.getBoundingBox().move(pose.subtract(p.position())).inflate(.08);
        if (body.maxY >= level.getMaxY() || !level.getWorldBorder().isWithinBounds(b) ||
                !level.isPositionEntityTicking(b) || !level.noCollision(p,body) ||
                !level.getEntities(p,body).isEmpty())
            throw new IllegalStateException("blocked or occupied above barrier");
        for (int h = 1; h <= 5; h++)
            if (!level.getBlockState(b.above(h)).isAir())
                throw new IllegalStateException("non-air above test column");
    }
    public Vec3 pose() { return pose; }
    public float yaw() { return dam.face.toYRot(); }
    public String arm() {
        validate(actor);
        actor.getAbilities().flying = true;
        actor.onUpdateAbilities();
        return "DOCK at=" + actor.position() + " eye=" + actor.getEyePosition() +
                " reach=" + actor.blockInteractionRange() + " target=" + dam.centreBlock() + " priorFlight=" + wasFlying;
    }
    public String queue(boolean raise, int count) {
        validate(actor);
        if (pending > 0 || count < 1 || count > (raise ? 2 : 4))
            throw new IllegalArgumentException("finish prior action, then raise 1..2 or dig 1..4");
        raising = raise;
        pending = count;
        due = Math.max(due, actor.level().getGameTime()+1);
        return "QUEUED " + (raise ? "raise" : "dig") + " count=" + count + " firstDue=" + due;
    }
    public String tick(ServerPlayer p) {
        if (pending == 0 || p.level().getGameTime() < due) return null;
        try {
            if (p != actor) throw new IllegalStateException("different actor");
            validate(p);
            String done = perform();
            pending--;
            due = p.level().getGameTime() + 5;
            return done + " remaining=" + pending;
        } catch (RuntimeException ex) {
            pending = 0;
            return "INTERACTION_REFUSED " + ex.getMessage();
        }
    }
    private String perform() {
        var level = actor.level();
        var expected = dam.centreBlock();
        if (expected == null || !level.hasChunkAt(expected) || !level.getBlockState(expected).is(Barrier.MATERIAL))
            throw new IllegalStateException("no remaining test block in centre column");
        double reach = actor.blockInteractionRange();
        if (!(actor.pick(reach,1,false) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK ||
                !expected.equals(hit.getBlockPos()) || hit.getDirection() != Direction.UP ||
                actor.getEyePosition().distanceTo(hit.getLocation()) > reach ||
                !actor.isWithinBlockInteractionRange(expected,0) || !actor.mayInteract(level,expected))
            throw new IllegalStateException("unreachable or obstructed target=" + expected + " eye=" +
                    actor.getEyePosition() + " pitch=" + actor.getXRot());
        var target = raising ? expected.above() : expected;
        if (!level.getWorldBorder().isWithinBounds(target) || !level.isPositionEntityTicking(target) ||
                !actor.mayInteract(level,target) || raising && (!level.getBlockState(target).is(Blocks.AIR) ||
                !level.getEntities(null,new AABB(target)).isEmpty()))
            throw new IllegalStateException("target unavailable or occupied " + target);
        var hand = InteractionHand.MAIN_HAND;
        var prior = actor.getMainHandItem();
        boolean accepted;
        try {
            actor.setItemInHand(hand, raising ? new ItemStack(Barrier.MATERIAL) : ItemStack.EMPTY);
            accepted = raising
                    ? actor.gameMode.useItemOn(actor, level, actor.getMainHandItem(), hand, hit).consumesAction()
                    : actor.gameMode.destroyBlock(target);
        } finally {
            actor.setItemInHand(hand, prior);
        }
        var after = level.getBlockState(target);
        boolean changed = raising ? after.is(Barrier.MATERIAL) : !after.is(Barrier.MATERIAL);
        if (changed) dam.interacted(target, raising);
        if (!changed || !accepted) throw new IllegalStateException("vanilla result=" + accepted + " actual=" + after);
        return "INTERACTION method=" + (raising ? "useItemOn" : "destroyBlock") + " target=" + target +
                " eyeDistance=" + actor.getEyePosition().distanceTo(hit.getLocation()) + " actual=" + after +
                " handRestored=" + (actor.getMainHandItem() == prior) + " stage=" + dam.stage();
    }
    public String release() {
        int cancelled = pending;
        pending = 0;
        if (!actor.isRemoved() && actor.isCreative() && actor.getAbilities().flying != wasFlying) {
            actor.getAbilities().flying = wasFlying;
            actor.onUpdateAbilities();
        }
        return "UNDOCK cancelledActions=" + cancelled + " priorFlight=" + wasFlying;
    }
}
