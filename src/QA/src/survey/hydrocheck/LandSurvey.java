package survey.hydrocheck;

import harbour.Settlements;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.chunk.LevelChunk;
import tempest.*;
import static net.minecraft.world.level.block.Blocks.*;

/**
 * Compare real block identities, never predicted placements. Properties such as crop growth,
 * moisture, door state and lamp power are intentionally not counted as lost blocks.
 */
public final class LandSurvey {
    private static final int R = 48, SIDE = 2 * R + 1, INTERVAL = 20;
    private enum Group {
        AIR, WATER, CONTAINER, ROAD, ROADBED, DECK, PIER, FOUNDATION, UNDERFOOT,
        MASONRY, FRAME, ROOF, CROP, FIELD, SANDSTONE, SHORE, EARTH, OTHER
    }
    private record Watched(BlockPos pos, Group group, Block before, Block after) {}
    private static String name(Block b) { return BuiltInRegistries.BLOCK.getKey(b).getPath(); }
    private static boolean empty(Block b) { return b == AIR || b == CAVE_AIR || b == VOID_AIR; }
    private static boolean absent(Block b) { return empty(b) || b == WATER; }
    private static boolean roadSurface(Block b) { return b == ANDESITE || b == POLISHED_ANDESITE || b == STONE_BRICKS; }
    private static boolean container(Block b) { return b == CHEST || b == BARREL || b == TRAPPED_CHEST; }
    private static boolean timber(Block b) {
        return b == STRIPPED_SPRUCE_LOG || b == STRIPPED_OAK_LOG || b.defaultBlockState().is(BlockTags.PLANKS);
    }

    private final ServerLevel level;
    private final Settlements.Found port;
    private final int x0, y0, z0, height;
    private final Block[] initial, latest;
    private final boolean[] sampled = new boolean[SIDE * SIDE];
    private final BitSet touched = new BitSet(), containers = new BitSet(), affected = new BitSet();
    private final EnumMap<Group, Integer> baseline = new EnumMap<>(Group.class);
    private final Writer changes;
    private int missing, phase, observed, transitions, partial;
    private long lastScan = -1;

    public LandSurvey(ServerLevel level, int x, int base, int z, Settlements.Found port, Writer changes)
            throws IOException {
        this.level = level;
        this.port = port;
        this.changes = changes;
        x0 = x - R;
        z0 = z - R;
        y0 = Math.max(level.getMinY(), base - 12);
        height = Math.min(level.getMaxY(), base + 22) - y0 + 1;
        initial = new Block[SIDE * SIDE * height];
        latest = new Block[initial.length];
        changes.write("observedTick,age,x,y,z,group,initial,previous,actual,bed,depth,flowX,flowZ,stage\n");
        scan(true, true, null);
        for (int i = 0; i < initial.length; i++) {
            Block b = initial[i];
            if (b == null || absent(b)) continue;
            if (container(b)) containers.set(i);
            baseline.merge(group(i), 1, Integer::sum);
        }
    }
    public String baseline() {
        return "actualSolidCounts=" + baseline + " columns=" + observed + " unsampled=" + missing +
                " bounds=[" + x0 + "," + y0 + "," + z0 + "]..[" + (x0 + 2*R) + "," +
                (y0 + height - 1) + "," + (z0 + 2*R) + "]";
    }
    private BlockPos position(int i) {
        return new BlockPos(x0 + i / height % SIDE, y0 + i % height, z0 + i / height / SIDE);
    }
    private boolean wetNeighbour(int i) {
        int col = i / height, k = i % height;
        for (int v : new int[]{1,-1,SIDE,-SIDE}) {
            int j = col + v;
            if (j < 0 || j >= sampled.length || Math.abs(col % SIDE - j % SIDE) > 1) continue;
            for (int n = Math.max(0,k-1); n <= Math.min(height-1,k+1); n++)
                if (initial[j*height+n] == WATER) return true;
        }
        return false;
    }
    // Only assign a port role when the actual block material, site orientation and grade agree.
    private Group group(int i) {
        Block b = initial[i];
        if (empty(b)) return Group.AIR;
        if (b == WATER) return Group.WATER;
        if (container(b)) return Group.CONTAINER;
        if (b instanceof CropBlock || b == PUMPKIN_STEM || b == MELON_STEM) return Group.CROP;
        if (b == FARMLAND) return Group.FIELD;
        int h = i % height;
        Block above = h + 1 < height ? initial[i+1] : AIR;
        if (port != null) {
            int dx = x0 + i / height % SIDE - port.center().getX();
            int dz = z0 + i / height / SIDE - port.center().getZ();
            int a = y0 + h - port.center().getY();
            Direction d = port.rotation().rotate(Direction.SOUTH);
            int seaward = dx * d.getStepX() + dz * d.getStepZ();
            int cross = Math.abs(dx * d.getStepZ() - dz * d.getStepX());
            boolean lane = (seaward >= 3 && seaward <= 5 && cross <= 26) ||
                    (seaward >= 6 && seaward <= 7 && cross <= 20) ||
                    (seaward >= -12 && seaward <= -10 && cross <= 20) ||
                    (seaward >= -10 && seaward <= 3 && (cross <= 1 || cross >= 18 && cross <= 20));
            if (a == 0 && lane && roadSurface(b)) return Group.ROAD;
            if (a == -1 && lane && roadSurface(above)) return Group.ROADBED;
            if (seaward >= 8 && seaward <= 26 && cross <= 20) {
                if (a == 0 && timber(b)) return Group.DECK;
                if (a < 0 && b == SPRUCE_LOG) return Group.PIER;
            }
            if (seaward <= 2 && seaward >= -25 && cross <= 30) {
                if (a == 0 && b == STONE_BRICKS && (above == STONE_BRICKS || timber(above))) return Group.FOUNDATION;
                if (a == -1 && above == STONE_BRICKS && i + 2 < initial.length &&
                        (initial[i+2] == STONE_BRICKS || timber(initial[i+2]))) return Group.UNDERFOOT;
            }
        }
        if (b == STONE_BRICKS || b == BRICKS || b == COBBLESTONE) return Group.MASONRY;
        if (timber(b)) return Group.FRAME;
        if (b == DEEPSLATE_TILES || b == DEEPSLATE_TILE_STAIRS || b == ACACIA_STAIRS) return Group.ROOF;
        if (b == SANDSTONE || b == DIRT || b == MUD || b == DIRT_PATH || b == COARSE_DIRT ||
                b == GRASS_BLOCK || b == ROOTED_DIRT || b == SAND || b == RED_SAND || b == GRAVEL) {
            if (wetNeighbour(i)) return Group.SHORE;
            return b == SANDSTONE ? Group.SANDSTONE : Group.EARTH;
        }
        return Group.OTHER;
    }
    private void scan(boolean first, boolean full, Basin.Frame frame) throws IOException {
        lastScan = level.getGameTime();
        if (full) partial = 0;
        for (int col = full ? 0 : phase; col < sampled.length; col += full ? 1 : INTERVAL) {
            if (!first && !sampled[col]) continue;
            int x = x0 + col % SIDE, z = z0 + col / SIDE;
            LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) {
                if (first) missing++;
                else if (full) partial++;
                continue;
            }
            if (first) { sampled[col] = true; observed++; }
            for (int dy = 0; dy < height; dy++) {
                int y = y0 + dy, i = col * height + dy;
                var section = chunk.getSection(chunk.getSectionIndex(y));
                Block b = section.getBlockState(x & 15, y & 15, z & 15).getBlock();
                if (first) { initial[i] = latest[i] = b; continue; }
                Block prev = latest[i];
                if (prev == b) continue;
                latest[i] = b;
                if (prev == Barrier.MATERIAL || b == Barrier.MATERIAL) continue;
                transitions++;
                touched.set(i);
                if (initial[i] == b) affected.clear(i); else affected.set(i);
                String f = frame == null ? "NaN,0,0,0" :
                        frame.bed(x,z) + "," + frame.depth(x,z) + "," + frame.flowX(x,z) + "," + frame.flowZ(x,z);
                changes.write(lastScan + "," + Tempest.serverAge() + "," + x + "," + y + "," + z + "," + group(i) +
                        "," + name(initial[i]) + "," + name(prev) + "," + name(b) + "," + f +
                        "," + (b == initial[i] ? "returned" : "changed") + "\n");
            }
        }
    }
    public void observe(Basin.Frame f) throws IOException {
        scan(false, false, f);
        phase = (phase + 1) % INTERVAL;
    }
    public Checkpoint checkpoint(String label, Path dir, boolean finish) throws IOException {
        var s = Tempest.serverStorm();
        scan(false, true, s == null || s.basin() == null ? null : s.basin().frame());
        var rows = new ArrayList<Watched>();
        var net = new EnumMap<Group,Integer>(Group.class);
        var lost = new EnumMap<Group,Integer>(Group.class);
        var cut = new HashMap<Integer,Integer>();
        var saved = (BitSet)touched.clone();
        saved.or(containers);
        int unavailable = 0;
        for (int i = saved.nextSetBit(0); i >= 0; i = saved.nextSetBit(i+1)) {
            var p = position(i);
            if (!level.hasChunkAt(p)) { unavailable++; continue; }
            Group group = group(i);
            var a = initial[i];
            var b = latest[i];
            rows.add(new Watched(p, group, a, b));
            if (a == b) continue;
            net.merge(group, 1, Integer::sum);
            if (absent(a) || !absent(b)) continue;
            lost.merge(group, 1, Integer::sum);
            switch (group) {
                case ROAD, ROADBED, EARTH, SHORE, SANDSTONE, UNDERFOOT -> cut.merge(i / height, 1, Integer::sum);
            }
        }
        String summary = "blockTransitions=" + transitions + " touched=" + touched.cardinality() +
                " backToOriginal=" + (touched.cardinality() - affected.cardinality()) + " netChanged=" + net +
                " missingSolid=" + lost + " multiLayerCuts=" + cut.values().stream().filter(n -> n > 1).count() +
                " deepestCut=" + cut.values().stream().max(Integer::compare).orElse(0) +
                " containers=" + containers.cardinality() + " unavailableColumns=" + partial +
                " unavailablePoints=" + unavailable;
        var result = new Checkpoint(label, level.getSeed(), dir, summary, rows);
        if (finish) result.write();
        return result;
    }
    public record Checkpoint(String label, long seed, Path dir, String summary, List<Watched> rows) {
        void write() throws IOException {
            try (var out = Files.newBufferedWriter(dir.resolve("final.csv"))) {
                out.write("x,y,z,group,initial,final\n");
                for (var r : rows)
                    out.write(r.pos.getX()+","+r.pos.getY()+","+r.pos.getZ()+","+r.group+","+name(r.before)+","+name(r.after)+"\n");
            }
        }
        public String verify(ServerLevel level) throws IOException {
            if (level.getSeed() != seed) return label + " different seed; skipped";
            int skipped = 0, retained = 0, original = 0, changed = 0, mismatches = 0, intact = 0;
            try (var out = Files.newBufferedWriter(dir.resolve("recheck-" + level.getGameTime() + ".csv"))) {
                out.write("x,y,z,group,initial,final,recheck\n");
                for (var r : rows) {
                    var p = r.pos;
                    var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                    Block now = chunk == null ? null : chunk.getBlockState(p).getBlock();
                    out.write(p.getX()+","+p.getY()+","+p.getZ()+","+r.group+","+name(r.before)+","+name(r.after)+
                            ","+(now == null ? "unloaded" : name(now))+"\n");
                    if (now == null) { skipped++; continue; }
                    if (now != r.after) mismatches++;
                    if (r.group == Group.CONTAINER && now == r.before) intact++;
                    if (r.before == r.after) continue;
                    changed++;
                    if (now == r.after) retained++;
                    if (now == r.before) original++;
                }
            }
            return label + " seed=" + seed + " sealedPoints=" + rows.size() + " unloaded=" + skipped +
                    " mismatches=" + mismatches + " persistedChanges=" + retained + "/" + changed +
                    " backToOriginal=" + original + " containerBlocksIntact=" + intact;
        }
    }
}
