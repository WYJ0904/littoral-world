package survey.hydrocheck;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import tempest.Tempest;

/** An optional single row of numbered, initially empty cells above an existing dry surface. */
public final class Barrier {
    static final Block MATERIAL = Blocks.CRYING_OBSIDIAN;
    private final ServerLevel level;
    private final Map<BlockPos, Integer> placed = new LinkedHashMap<>();
    private final int x, z, top, distance;
    final int half;
    final Direction face;
    private String stage = "closed";
    private int gapWidth, edits;

    private Barrier(ServerLevel level, int x, int z, int top, int distance, int half, Direction face) {
        this.level = level;
        this.x = x;
        this.z = z;
        this.top = top;
        this.distance = distance;
        this.half = half;
        this.face = face;
    }
    BlockPos point(int downstream, int across) {
        return new BlockPos(x, top, z).relative(face, distance + downstream)
                .relative(face.getClockWise(), across);
    }
    private int surface(BlockPos column) {
        int x = column.getX(), z = column.getZ();
        if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null ||
                !level.getWorldBorder().isWithinBounds(column)) return Integer.MIN_VALUE;
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
    }
    private boolean clear(boolean low) {
        for (int along = -3; along <= 3; along++) {
            var col = point(along, 0);
            int h = surface(col);
            if (h < top - 10 || h > top - 4 || !level.getFluidState(new BlockPos(col.getX(), h-1, col.getZ())).isEmpty())
                return false;
        }
        for (int i = -half; i <= half; i++) {
            var p = point(0, i);
            int y = surface(p);
            if (y < top - 10 || y > top - 4 || !level.isPositionEntityTicking(p)) return false;
            var floor = new BlockPos(p.getX(), y - 1, p.getZ());
            var state = level.getBlockState(floor);
            if (!state.isFaceSturdy(level, floor, Direction.UP) || !state.getFluidState().isEmpty() ||
                    state.hasBlockEntity() || !level.getEntities(null, new AABB(floor.above()).expandTowards(0, top-y, 0)).isEmpty())
                return false;
            for (int j = 1; j <= top - y; j++) {
                var cell = floor.above(j);
                if (!level.getBlockState(cell).is(Blocks.AIR)) return false;
                if (!low || i != 0 || j <= 2) placed.put(cell, i);
            }
        }
        if (low) stage = "low2";
        return true;
    }
    public static Barrier place(ServerLevel level, int x, int base, int z, String direction, boolean low) {
        var orientations = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
        String selection = direction.toLowerCase(Locale.ROOT);
        if (base < level.getMinY() + 5 || base + 8 >= level.getMaxY())
            throw new IllegalArgumentException("insufficient headroom");
        for (int radius : new int[]{7, 6, 5, 4, 3}) {
            for (int d = 7; d <= 23; d++) for (var face : orientations) {
                if (!selection.equals("auto") && !selection.equals(face.getName())) continue;
                var b = new Barrier(level, x, z, base + 7, d, radius, face);
                if (!b.clear(low)) continue;
                var entries = new LinkedHashMap<>(b.placed);
                b.placed.clear();
                try {
                    for (var e : entries.entrySet()) {
                        var pos = e.getKey();
                        if (!level.getBlockState(pos).is(Blocks.AIR) ||
                                !level.setBlockAndUpdate(pos, MATERIAL.defaultBlockState()))
                            throw new IllegalStateException("placement failed at " + pos);
                        b.placed.put(pos, e.getValue());
                    }
                    return b;
                } catch (RuntimeException ex) {
                    b.restore();
                    throw ex;
                }
            }
        }
        throw new IllegalStateException("no open dry site; no blocks placed");
    }
    BlockPos centreBlock() {
        return placed.entrySet().stream().filter(e -> e.getValue() == 0).map(Map.Entry::getKey)
                .max(Comparator.comparingInt(BlockPos::getY)).orElse(null);
    }
    void interacted(BlockPos target, boolean raised) {
        if (raised) placed.put(target.immutable(), 0); else placed.remove(target);
        stage = (raised ? "raise" : "dig") + (++edits);
    }
    public String summary() {
        return "DAM direction=" + face + " centreBlock=" + centreBlock() + " crestY=" + top + " distance=" + distance +
                " width=" + (2 * half + 1) + " material=crying_obsidian stage=" + stage + " tracked=" + remaining();
    }
    public String report() {
        var storm = Tempest.serverStorm();
        var f = storm == null || storm.basin() == null ? null : storm.basin().frame();
        var result = new StringBuilder(summary()).append(" revision=").append(f == null ? -1 : f.revision());
        String[] names = {"up","gap","down","tail","left","right","leftReturn","rightReturn"};
        int side = half + 1;
        int[] along = {-1,0,1,3,0,0,2,2}, across = {0,0,0,0,-side,side,1-half,half-1};
        for (int i = 0; i < names.length; i++) {
            var p = point(along[i], across[i]);
            int x = p.getX(), z = p.getZ(), h = surface(p);
            result.append(' ').append(names[i]).append('[').append(x).append(',').append(z)
                    .append(" top=").append(h == Integer.MIN_VALUE ? "unloaded" : h);
            if (f != null) result.append(" bed=").append(f.bed(x,z)).append(" depth=").append(f.depth(x,z))
                    .append(" surface=").append(f.surface(x,z)).append(" flow=").append(f.flowX(x,z))
                    .append(',').append(f.flowZ(x,z)).append(" normal=")
                    .append(f.flowX(x,z)*face.getStepX()+f.flowZ(x,z)*face.getStepZ());
            result.append(']');
        }
        return result.toString();
    }
    public int remaining() { return placed.size(); }
    String stage() { return stage; }
    private String remove(int width, String next) {
        int removed = 0, unavailable = 0, changed = 0;
        for (var iter = placed.entrySet().iterator(); iter.hasNext(); ) {
            var entry = iter.next();
            if (Math.abs(entry.getValue()) > width / 2) continue;
            var pos = entry.getKey();
            if (!level.hasChunkAt(pos)) { unavailable++; continue; }
            if (!level.getBlockState(pos).is(MATERIAL)) changed++;
            else if (level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())) removed++;
            else { unavailable++; continue; }
            iter.remove();
        }
        stage = unavailable == 0 ? next : "incomplete";
        return summary() + " removed=" + removed + " unavailable=" + unavailable + " alreadyChanged=" + changed;
    }
    public String breach(int width) {
        if (width < 1 || width > half * 2 - 1 || width % 2 == 0)
            throw new IllegalArgumentException("odd opening width 1.." + (half * 2 - 1));
        if (width <= gapWidth || remaining() == 0)
            throw new IllegalArgumentException("opening must widen the remaining barrier");
        String event = remove(width, "gap" + width);
        if (!stage.equals("incomplete")) gapWidth = width;
        return event;
    }
    public String restore() { return remove(2 * half + 1, "removed"); }
}
