package dynamics;

import dynamics.BodyStore.Cell;
import dynamics.BodyStore.Drop;
import dynamics.rigid.RigidBody;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** The only writer of structural source cells, landing cells and owned item drops. */
final class BlockTransfer {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
        | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SUPPRESS_DROPS;
    private static final EntityTypeTest<Entity, Entity> ENTITIES = EntityTypeTest.forClass(Entity.class);
    private final ServerLevel level;
    private final BodyStore data;

    BlockTransfer(ServerLevel level, BodyStore data) {
        this.level = level;
        this.data = data;
    }

    static boolean connected(Set<BlockPos> sources) {
        var unseen = new HashSet<>(sources);
        var queue = new ArrayDeque<BlockPos>();
        BlockPos first = sources.iterator().next();
        unseen.remove(first);
        queue.add(first);
        while (!queue.isEmpty()) {
            var p = queue.removeFirst();
            for (var d : Direction.values()) {
                var next = p.relative(d);
                if (unseen.remove(next)) queue.addLast(next);
            }
        }
        return unseen.isEmpty();
    }

    static boolean neighborsLoaded(ServerLevel level, BlockPos pos) {
        int x = pos.getX(), z = pos.getZ();
        for (int cx = (x - 1) >> 4; cx <= (x + 1) >> 4; cx++)
            for (int cz = (z - 1) >> 4; cz <= (z + 1) >> 4; cz++)
                if (level.getChunkSource().getChunkNow(cx, cz) == null) return false;
        return true;
    }

    /** Construct before making world changes. No neighbor reaction can see a partly removed group. */
    static boolean take(LevelAccessor level, BodyStore data, List<Cell> cells, Vec3 velocity,
                        Vec3 spin, boolean alreadyCleared) {
        var body = new RigidBody(cells.stream().map(Cell::part).toList());
        body.restore(body.position(), body.rotation(), BodyStore.vector(velocity), BodyStore.vector(spin), 0, 0);
        var air = Blocks.AIR.defaultBlockState();
        int attempted = 0;
        boolean committed = false;
        try {
            if (!alreadyCleared) {
                for (var cell : cells) {
                    var p = cell.source();
                    if (level.getBlockState(p) != cell.state()) return false;
                    attempted++;
                    if (!level.setBlock(p, air, QUIET) || level.getBlockState(p) != air) return false;
                }
            }
            for (var cell : cells) data.cells.put(cell.key(), cell);
            data.bodies.add(body);
            data.setDirty();
            committed = true;
            return true;
        } finally {
            if (!committed) {
                for (int i = attempted - 1; i >= 0; i--) {
                    var cell = cells.get(i);
                    var p = cell.source();
                    if (level.getBlockState(p) == air) level.setBlock(p, cell.state(), QUIET);
                    // Never replace a third party's block if a write hook took the vacated spot.
                    if (level.getBlockState(p) != cell.state()) {
                        data.pending.addLast(new Drop(cell.state(), Vec3.atCenterOf(p), Vec3.ZERO));
                        data.setDirty();
                    }
                    // Quiet writes still schedule a vanilla block update. No direct packet went
                    // out during admission, so a rejected transaction never flashes a source hole.
                }
            }
        }
    }

    void notifyRemoved(List<Cell> cells) {
        var air = Blocks.AIR.defaultBlockState();
        for (var cell : cells) {
            var p = cell.source();
            sync(p);
            if (level.getBlockState(p) != air) continue;
            level.updateNeighborsAt(p, cell.state().getBlock());
            cell.state().updateIndirectNeighbourShapes(level, p, Block.UPDATE_CLIENTS);
            air.updateNeighbourShapes(level, p, Block.UPDATE_CLIENTS);
            air.updateIndirectNeighbourShapes(level, p, Block.UPDATE_CLIENTS);
        }
    }

    private void sync(BlockPos p) {
        // END_SERVER_TICK follows vanilla's chunk packet batch.
        var packet = new ClientboundBlockUpdatePacket(p, level.getBlockState(p));
        for (var player : level.getChunkSource().chunkMap.getPlayers(ChunkPos.containing(p), false))
            player.connection.send(packet);
    }

    /** Each constituent terminates in exactly one place. A failed placement becomes an owned drop. */
    void finish(RigidBody body, boolean settle) {
        var order = new ArrayList<>(body.parts());
        if (settle) order.sort(Comparator.comparingDouble(p -> body.center(p).y));
        for (var part : order) {
            var cell = data.cells.get(part.key());
            var center = BodyStore.point(body.center(part));
            if (cell.recoverable()) {
                if (settle && place(body, cell.state(), center)) Dynamics.settled++;
                else {
                    if (settle) Budget.totalBlocked++;
                    var velocity = MotionWorld.velocity(body, center).scale(.35);
                    data.pending.addLast(new Drop(cell.state(), center, velocity));
                }
            }
            data.cells.remove(part.key());
        }
        data.floatRest.remove(body);
        data.bodies.remove(body);
        data.setDirty();
    }

    static boolean occupied(BodyStore data, RigidBody settling, BlockPos p) {
        // The store also contains suspended bodies, sleeping bodies and this tick's new fragments.
        // Compare geometry, not their former grid cells. Face contact is legal.
        for (var other : data.bodies) {
            if (other != settling && other.overlaps(p.getX(), p.getY(), p.getZ(), .003)) return true;
        }
        return false;
    }

    static BlockState landingState(LevelAccessor level, BlockPos p, BlockState state, Quaterniondc rotation) {
        if (state.getBlock() instanceof StairBlock) {
            if (state.getValue(StairBlock.WATERLOGGED)) return null;
            var up = rotation.transform(new Vector3d(0, 1, 0));
            // An upright or inverted stair has a grid representation. A side-lying stair does not.
            if (Math.abs(up.y) < Math.sqrt(.5)) return null;
            var original = state.getValue(StairBlock.FACING);
            var facing = rotation.transform(new Vector3d(original.getStepX(), 0, original.getStepZ()));
            state = state.setValue(StairBlock.FACING, Direction.getApproximateNearest(facing.x, 0, facing.z));
            if (up.y < 0) state = state.setValue(StairBlock.HALF,
                    state.getValue(StairBlock.HALF) == Half.TOP ? Half.BOTTOM : Half.TOP);
            // One horizontal neighbor notification invokes vanilla's complete corner calculation.
            var side = p.north();
            return state.updateShape(level, level, p, Direction.NORTH, side, level.getBlockState(side), level.getRandom());
        }
        if (Material.woodenPillar(state)) {
            var axis = state.getValue(RotatedPillarBlock.AXIS);
            var dir = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE);
            var v = rotation.transform(new Vector3d(dir.getStepX(), dir.getStepY(), dir.getStepZ()));
            return state.setValue(RotatedPillarBlock.AXIS,
                    Direction.getApproximateNearest(v.x, v.y, v.z).getAxis());
        }
        return state;
    }

    private boolean place(RigidBody body, BlockState state, Vec3 center) {
        var p = BlockPos.containing(center);
        if (Math.abs(p.getY() + .5 - center.y) > .20 || occupied(data, body, p)
                || !Dynamics.available(level, p)
                || !neighborsLoaded(level, p) || !level.getBlockState(p).isAir()
                || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)) return false;
        var landing = landingState(level, p, state, body.rotation());
        if (landing == null || !landing.is(state.getBlock()) || !landing.canSurvive(level, p)) return false;
        if (level.hasEntities(ENTITIES, new AABB(p),
                e -> !e.isSpectator() && (e.blocksBuilding || e instanceof LivingEntity))) return false;
        if (!level.setBlock(p, landing, Block.UPDATE_ALL)) return false;
        // The write has transferred ownership even if a neighbor reacted by breaking it immediately.
        sync(p);
        return true;
    }

    void deliver() { Dynamics.drops += data.deliver(this::spawn); }

    private boolean spawn(Drop drop) {
        var p = drop.point();
        var pos = BlockPos.containing(p);
        if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null
                || !level.isPositionEntityTicking(pos)) return false;
        var item = new ItemEntity(level, p.x, Math.max(level.getMinY() + .1, p.y), p.z,
            new ItemStack(drop.state().getBlock()));
        item.setDefaultPickUpDelay();
        item.setDeltaMovement(drop.velocity());
        // Accepted items belong to the game, even if an arrival callback consumed one.
        return level.addFreshEntity(item);
    }
}
