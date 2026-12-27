package survey.rigidcheck;

import java.util.*;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static survey.RigidChecks.log;

/** Automate the test player's position and materials. Every use starts with a vanilla world ray. */
final class Builder {
    private final ServerPlayer player;
    private final ServerLevel world;
    private int placements, moves, pillarJumps, missedFaces;
    private double maxReach;
    private BlockHitResult mining;
    private ItemStack oldTool;
    private long miningSince;

    Builder(ServerPlayer player) { this.player = player; world = player.level(); }
    String stats() {
        return "placements=" + placements + " moves=" + moves + " pillarJumps=" + pillarJumps
            + " rejectedRays=" + missedFaces + " reach=" + maxReach;
    }

    void face(BlockPos feet, Vec3 focus) {
        Vec3 pos = Vec3.atBottomCenterOf(feet);
        if (!clear(pos)) throw new IllegalStateException("occupied viewpoint " + feet);
        move(pos, focus);
    }

    private void move(Vec3 feet, Vec3 look) {
        Vec3 d = look.subtract(feet.add(0, player.getEyeHeight(), 0));
        float yaw = (float)Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float)-Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
        if (!player.teleportTo(world, feet.x, feet.y, feet.z, Set.of(), yaw, pitch, true))
            throw new IllegalStateException("QA movement refused " + feet);
        player.resetFallDistance();
        moves++;
    }

    private boolean clear(Vec3 feet) {
        var box = player.getBoundingBox().move(feet.subtract(player.position())).deflate(.0001);
        return world.noCollision(player, box);
    }

    private BlockHitResult ray(Vec3 eye, Vec3 target) {
        return world.clip(new ClipContext(eye, target, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
    }

    private BlockHitResult aim(Vec3 feet, BlockPos support, Direction side, BlockPos destination) {
        Vec3 target = Vec3.atCenterOf(support).relative(side, .499);
        Vec3 eye = feet.add(0, player.getEyeHeight(), 0);
        if (eye.distanceTo(target) > player.blockInteractionRange()) return null;
        if (destination != null && player.getBoundingBox().move(feet.subtract(player.position())).deflate(.0001)
                .intersects(new AABB(destination))) return null;
        var hit = ray(eye, target);
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(support) || hit.getDirection() != side)
            return null;
        if (!clear(feet)) return null;
        if (feet.distanceToSqr(player.position()) > .0001) move(feet, target);
        else player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
        Vec3 actualEye=player.getEyePosition();
        var actual = ray(actualEye, actualEye.add(player.getViewVector(1).scale(player.blockInteractionRange())));
        double distance = player.getEyePosition().distanceTo(actual.getLocation());
        if (actual.getType() != HitResult.Type.BLOCK || !actual.getBlockPos().equals(support)
                || actual.getDirection() != side || distance > player.blockInteractionRange()) {
            // A diagonal may graze a neighbour after conversion to the player's float yaw/pitch.
            // Reject this stance and continue searching. Never use the idealized hit to place a block.
            if (++missedFaces<=3) log("RETRY_RAY eye="+actualEye+" expected="+support+"/"+side
                +" real="+actual.getType()+" "+actual.getBlockPos()+"/"+actual.getDirection()+" distance="+distance);
            return null;
        }
        maxReach = Math.max(maxReach, distance);
        return actual;
    }

    private BlockHitResult select(BlockPos target, boolean place) {
        // Prefer the current stance. Otherwise find a legal adjacent standing surface.
        for (int pass = 0; pass < 2; pass++) for (Direction side : Direction.values()) {
            BlockPos clicked = place ? target.relative(side.getOpposite()) : target;
            if (!world.getBlockState(clicked).isCollisionShapeFullBlock(world, clicked)) continue;
            if (pass == 0) {
                var hit = aim(player.position(), clicked, side, place ? target : null);
                if (hit != null) return hit;
                continue;
            }
            for (int dy : new int[]{0, -1, 1, -2, 2, -3, -4}) {
                for (int r = 1; r <= 3; r++) for (int diagonal=0;diagonal<=1;diagonal++)
                        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                    if (Math.max(Math.abs(x),Math.abs(z)) != r) continue;
                    if ((x==0 || z==0)!=(diagonal==0)) continue;
                    var stand = target.offset(x,dy,z);
                    if (!world.getBlockState(stand.below()).isCollisionShapeFullBlock(world, stand.below())
                            || !world.getBlockState(stand).isAir() || !world.getBlockState(stand.above()).isAir()) continue;
                    var hit = aim(Vec3.atBottomCenterOf(stand), clicked, side, place ? target : null);
                    if (hit != null) return hit;
                }
            }
        }
        if (place) {
            // A builder can stand at the edge to extend a floor, or jump to add the next pillar block.
            for (Direction side : Direction.Plane.HORIZONTAL) {
                var clicked = target.relative(side.getOpposite());
                if (!world.getBlockState(clicked).isCollisionShapeFullBlock(world, clicked)) continue;
                var feet = Vec3.atBottomCenterOf(clicked.above()).relative(side, .65);
                var hit = aim(feet, clicked, side, target);
                if (hit != null) return hit;
            }
            if (world.getBlockState(target.below()).isCollisionShapeFullBlock(world, target.below())) {
                var hit = aim(Vec3.atBottomCenterOf(target).add(0, 1.1, 0), target.below(), Direction.UP, target);
                if (hit != null) { pillarJumps++; return hit; }
            }
        }
        throw new IllegalStateException("no valid " + (place ? "placement" : "action") + " face at " + target);
    }

    private void use(BlockHitResult hit, Item item) {
        ItemStack old = player.getMainHandItem(), stack = new ItemStack(item);
        player.setItemInHand(MAIN_HAND, stack);
        try {
            var result = player.gameMode.useItemOn(player, world, stack, MAIN_HAND, hit);
            if (!result.consumesAction() || !(item == Items.FLINT_AND_STEEL ? stack.getDamageValue() == 1 : stack.isEmpty()))
                throw new IllegalStateException("survival use failed " + item + " on " + hit.getBlockPos() + " " + result);
        } finally { player.setItemInHand(MAIN_HAND, old); }
    }

    void place(BlockPos target, Block block) {
        if (!world.isPositionEntityTicking(target) || !world.getBlockState(target).isAir())
            throw new IllegalStateException("occupied placement " + target + " " + world.getBlockState(target));
        use(select(target, true), block.asItem());
        if (!world.getBlockState(target).is(block)) throw new IllegalStateException("missing " + block + " " + target);
        placements++;
    }

    void startBreak(BlockPos target) {
        mining = select(target, false);
        miningSince = world.getGameTime();
        oldTool = player.getMainHandItem();
        player.setItemInHand(MAIN_HAND,new ItemStack(Items.DIAMOND_PICKAXE));
        player.gameMode.handleBlockBreakAction(target,Action.START_DESTROY_BLOCK,mining.getDirection(),world.getMaxY(),0);
    }

    boolean mined() {
        var target = mining.getBlockPos();
        long elapsed = world.getGameTime()-miningSince;
        if (elapsed>120 || !player.isWithinBlockInteractionRange(target,0))
            throw new IllegalStateException("mining lost support " + target);
        float speed = world.getBlockState(target).getDestroyProgress(player,world,target);
        if (elapsed*speed < 1) return false;
        player.gameMode.handleBlockBreakAction(target,Action.STOP_DESTROY_BLOCK,mining.getDirection(),world.getMaxY(),0);
        int used=player.getMainHandItem().getDamageValue();
        if (!world.getBlockState(target).isAir() || used==0) throw new IllegalStateException("support break refused " + target);
        log("survival break " + target + " ticks=" + elapsed + " reach=" + player.getEyePosition().distanceTo(mining.getLocation())
            + " durabilityUsed=" + used);
        player.setItemInHand(MAIN_HAND, oldTool);
        mining=null;
        return true;
    }

    void restore() {
        if (mining==null) return;
        player.gameMode.handleBlockBreakAction(mining.getBlockPos(),Action.ABORT_DESTROY_BLOCK,mining.getDirection(),world.getMaxY(),0);
        player.setItemInHand(MAIN_HAND,oldTool);
        mining=null;
    }

    PrimedTnt lightTnt(BlockPos target) {
        place(target, Blocks.TNT);
        use(select(target, false), Items.FLINT_AND_STEEL);
        var results = world.getEntitiesOfClass(PrimedTnt.class, new AABB(target).inflate(.5));
        if (results.size() != 1 || !world.getBlockState(target).isAir() || results.getFirst().getOwner() != player)
            throw new IllegalStateException("missing player-primed TNT " + target);
        return results.getFirst();
    }

    Creeper lightCreeper(BlockPos target) {
        // Place a normal egg via its supporting top face. Keep ordinary AI and fuse settings.
        var stand = target.north(2).below();
        var hit = aim(Vec3.atBottomCenterOf(stand), target.below(), Direction.UP, target);
        if (hit == null) throw new IllegalStateException("no spawn egg line of sight " + target);
        use(hit, Items.CREEPER_SPAWN_EGG);
        var entities = world.getEntitiesOfClass(Creeper.class, new AABB(target).inflate(.4));
        if (entities.size() != 1) throw new IllegalStateException("expected one spawned creeper " + target);
        var mob = entities.getFirst();
        Vec3 point = mob.getBoundingBox().getCenter();
        player.lookAt(EntityAnchorArgument.Anchor.EYES,point);
        if (!player.isWithinEntityInteractionRange(mob, 0) || ray(player.getEyePosition(), point).getType() != HitResult.Type.MISS)
            throw new IllegalStateException("creeper out of reach");
        var old = player.getMainHandItem();
        var flint = new ItemStack(Items.FLINT_AND_STEEL);
        player.setItemInHand(MAIN_HAND, flint);
        try {
            if (!player.interactOn(mob, MAIN_HAND, point.subtract(mob.position())).consumesAction()
                    || !mob.isIgnited() || flint.getDamageValue() != 1)
                throw new IllegalStateException("creeper did not ignite");
        } finally { player.setItemInHand(MAIN_HAND, old); }
        return mob;
    }
}
