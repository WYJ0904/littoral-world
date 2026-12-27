package tempest.hydro;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;

/** Server-thread, loaded-only terrain adapter. A selection is valid for this simulation step only. */
public final class VoxelTerrain implements Runoff.Terrain, SurfaceBand {
    private final ServerLevel level;
    private final int referenceY;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private LevelChunk chunk;

    public VoxelTerrain(ServerLevel level, int referenceY) {
        this.level = level;
        this.referenceY = referenceY;
    }

    @Override public boolean select(int cx, int cz) {
        chunk = level.getChunkSource().getChunkNow(cx, cz);
        return chunk != null;
    }

    @Override public boolean emptySection(int y) {
        return chunk.getSection(chunk.getSectionIndex(y)).hasOnlyAir();
    }

    @Override public boolean air(int x, int y, int z) {
        return chunk.getSection(chunk.getSectionIndex(y)).getBlockState(x & 15, y & 15, z & 15).isAir();
    }

    @Override public boolean blocks(int x, int y, int z) {
        var state = chunk.getSection(chunk.getSectionIndex(y)).getBlockState(x & 15, y & 15, z & 15);
        return Heightmap.Types.MOTION_BLOCKING_NO_LEAVES.isOpaque().test(state);
    }

    public int top(int x, int z) {
        int highest = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        return SurfaceBand.top(this, x, z, highest, referenceY, level.getMinY());
    }

    @Override public Runoff.Ground column(int x, int z) {
        if (!level.getWorldBorder().isWithinBounds(x + .5, z + .5)) return Runoff.Ground.WALL;
        // ChunkAccess reports the top occupied block, Level.getHeight reports one higher.
        int top = top(x, z);
        for (int y = top; y >= level.getMinY() && y >= top - 12; y--) {
            var state = chunk.getBlockState(pos.set(x, y, z));
            var liquid = state.getFluidState();
            if (liquid.getType() == Fluids.LAVA) return Runoff.Ground.WALL;
            boolean water = liquid.getType() == Fluids.WATER;
            if (water && state.getBlock() instanceof LiquidBlock)
                return new Runoff.Ground(y + liquid.getOwnHeight(), true);
            if (state.hasProperty(BlockStateProperties.OPEN) && state.getValue(BlockStateProperties.OPEN)) continue;
            // Dynamic collision can read neighbouring chunks. Treat it as a solid crest instead.
            float height = 1;
            if (!state.getBlock().hasDynamicShape()) {
                var shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, pos);
                height = shape.isEmpty() ? 0 : (float)shape.max(Direction.Axis.Y);
            }
            if (water && liquid.getOwnHeight() > height)
                return new Runoff.Ground(y + liquid.getOwnHeight(), true);
            if (height > 0) return new Runoff.Ground(y + height, false);
        }
        return Runoff.Ground.WALL;
    }
}


