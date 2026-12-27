package littoral.mesh;

import littoral.flow.Flow;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuad;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadViewMutable;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/** Per-renderer scratch space. Nothing here owns a level, a chunk or a mutable block position. */
public final class FluidPatch {
    final Surface shape = new Surface();
    private final ModelQuad part = new ModelQuad();
    private final Point[] grid = new Point[16];
    private int quality, columns, rows;
    private boolean sampled;

    public FluidPatch() {
        for (int i = 0; i < grid.length; i++) grid[i] = new Point();
    }

    public void reset() {
        quality = -1;
        sampled = false;
        columns = rows = 0;
    }

    private void sample(LevelSlice level, BlockPos pos, Fluid type) {
        for (int layer = 0; layer < 3; layer++) {
            int y = pos.getY() + (layer == 0 ? 0 : layer == 1 ? 1 : -1);
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    BlockState block = level.getBlockState(pos.getX() + x, y, pos.getZ() + z);
                    FluidState cell = block.getFluidState();
                    float height;
                    if (block.isAir()) height = 0;
                    else if (cell.isEmpty()) height = Surface.SOLID;
                    else if (cell.getType() == type && block.getBlock() instanceof LiquidBlock)
                        height = cell.getOwnHeight();
                    else height = Surface.OTHER;
                    shape.cells[layer * 9 + 4 + x + 3*z] = height;
                }
            }
        }
        sampled = true;
    }

    public void prepare(int mode, LevelSlice level, BlockState block, FluidState fluid, BlockPos pos,
                        ModelQuadView source, ModelQuadFacing facing, int[] color, float[] ao, int[] light) {
        columns = rows = 0;
        if (quality == -1) quality = mode;
        if (quality == 0 || !(block.getBlock() instanceof LiquidBlock)) return;
        Fluid type = fluid.getType();
        if (type != Fluids.WATER && type != Fluids.LAVA) return;
        boolean top = facing == ModelQuadFacing.POS_Y || facing == ModelQuadFacing.UNASSIGNED;
        boolean bottom = facing == ModelQuadFacing.NEG_Y;
        boolean side = !top && !bottom;
        if (top && fluid.isSource() && facing == ModelQuadFacing.POS_Y) {
            float flat = fluid.getOwnHeight() - Surface.EPSILON;
            boolean plateau = true;
            for (int i = 0; i < 4; i++) plateau &= Math.abs(source.sodium$getY(i) - flat) < 0.00001f;
            if (plateau) return; // Interior ocean and lava lake: no additional neighbourhood reads.
        }

        if (!sampled) sample(level, pos, type);
        if (side) {
            int dx = Math.round(source.sodium$getX(0)) + Math.round(source.sodium$getX(3)) - 1;
            int dz = Math.round(source.sodium$getZ(0)) + Math.round(source.sodium$getZ(3)) - 1;
            if (shape.cells[4 + dx + 3*dz] != 0) return; // Keep overlays and solid contacts intact.
        }
        boolean changed = false;
        float low = 1, high = 0;
        for (int i = 0; i < 4; i++) {
            boolean floor = bottom || (side && (i == 1 || i == 2));
            float h = source.sodium$getY(i);
            changed |= shape.corner(i, Math.round(source.sodium$getX(i)), h,
                                     Math.round(source.sodium$getZ(i)), floor);
            if (!floor) {
                low = Math.min(h, low);
                high = Math.max(h, high);
            }
        }
        changed |= shape.boundaries(side, bottom);
        // Flat walls and the middle of a wide waterfall stay single quads.
        if (!changed && high - low < 0.0001f) {
            // The 0.001 inset avoids z-fighting at a block contact. Here the
            // neighbour is air, and a curved strip may abut this straight face.
            // Snap the reusable face for both writes without losing aligned culling.
            if (side && source instanceof ModelQuadViewMutable face) {
                for (int i = 0; i < 4; i++) {
                    face.setX(i, shape.x[i]);
                    face.setZ(i, shape.z[i]);
                }
            }
            return;
        }

        if (top && quality > 1) {
            Flow.Sample current = Flow.surface(level, pos, fluid);
            shape.interior((float)current.height(), (float)current.flowX(), (float)current.flowZ());
        }
        int rows = side ? (quality > 1 && shape.rollsOver() ? 2 : 1) : quality;
        tessellate(source, quality, rows, color, ao, light);
    }

    void tessellate(ModelQuadView source, int width, int height, int[] color, float[] ao, int[] light) {
        columns = width;
        rows = height;
        part.setSprite(source.sodium$getSprite());
        for (int row = 0; row <= rows; row++) {
            float v = (float)row / rows;
            for (int col = 0; col <= columns; col++) {
                float u = (float)col / columns;
                Point p = grid[row * (columns+1) + col];
                p.x = shape.horizontal(shape.x, shape.dx, u, v);
                p.z = shape.horizontal(shape.z, shape.dz, u, v);
                p.y = shape.height(u, v);
                p.u = Surface.mix(source.sodium$getTexU(0), source.sodium$getTexU(1),
                                  source.sodium$getTexU(2), source.sodium$getTexU(3), u, v);
                p.v = Surface.mix(source.sodium$getTexV(0), source.sodium$getTexV(1),
                                  source.sodium$getTexV(2), source.sodium$getTexV(3), u, v);
                p.ao = Surface.mix(ao[0], ao[1], ao[2], ao[3], u, v);
                p.color = interpolate(color, u, v);
                p.light = interpolate(light, u, v);
            }
        }
    }

    // Sodium stores ABGR and packed block/sky light in independent byte lanes.
    private static int interpolate(int[] values, float u, float v) {
        if (values[0] == values[1] && values[1] == values[2] && values[2] == values[3]) return values[0];
        int value = 0;
        for (int s = 0; s < 32; s += 8) {
            value |= Math.round(Surface.mix((values[0] >>> s) & 255, (values[1] >>> s) & 255,
                                            (values[2] >>> s) & 255, (values[3] >>> s) & 255, u, v)) << s;
        }
        return value;
    }

    public int size() { return rows * columns; }

    public ModelQuadView quad(int index, int[] color, float[] ao, int[] light) {
        int a = (index / columns) * (columns + 1) + index % columns;
        for (int i = 0; i < 4; i++) {
            Point p = grid[a + (i == 1 || i == 2 ? columns + 1 : 0) + (i >= 2 ? 1 : 0)];
            part.setX(i, p.x);
            part.setY(i, p.y);
            part.setZ(i, p.z);
            part.setTexU(i, p.u);
            part.setTexV(i, p.v);
            p.attributes(i, color, ao, light);
        }
        part.setFaceNormal(part.sodium$calculateNormal());
        return part;
    }

    public void restore(int[] color, float[] ao, int[] light) {
        int lastRow = rows * (columns+1);
        grid[0].attributes(0, color, ao, light);
        grid[lastRow].attributes(1, color, ao, light);
        grid[lastRow + columns].attributes(2, color, ao, light);
        grid[columns].attributes(3, color, ao, light);
    }

    private static final class Point {
        float x, y, z, u, v, ao;
        int color, light;
        void attributes(int i, int[] colors, float[] brightness, int[] lights) {
            colors[i] = color;
            brightness[i] = ao;
            lights[i] = light;
        }
    }
}
