package tempest.hydro;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;
import java.util.Locale;
import tempest.Basin;
import tempest.Basin.Sample;

/**
 * Frozen, column-aligned server output. No references to a level, solver, mutable tile or
 * previous frame. The same active index drives physics, wet-tile rendering and erosion budgets.
 */
public class Snapshot {
    @FunctionalInterface public interface Visitor {
        void accept(int x, int z, float bed, float depth, float flowX, float flowZ);
    }
    @FunctionalInterface public interface TileVisitor { void accept(int minX, int minZ); }

    private final Long2IntOpenHashMap index;
    private final int[] x0, z0;
    private final float[] bed, depth, vx, vz, risk, corners;
    private final char[] wet;
    private final boolean[] wetTiles;
    private final int minX, minZ, maxX, maxZ, age, drainTicks, warning, duration;
    private final float minY, maxY, maxDepth;
    private final long revision;
    private final boolean finished;
    private final Budget budget;

    private record Budget(Basin.Source source, int tiles, int tileLimit, int inlets, int peak, int front,
                          double input, double soil, double drained, double exported,
                          double volume, double residual, double speed, int edits, int changes,
                          int reviewed, int deferred, long nanos) {}

    protected Snapshot(Runoff g) {
        age = g.age;
        warning = g.warning;
        duration = g.duration;
        revision = g.revision;
        finished = g.finished;
        drainTicks = g.drainTicks();
        int cells = g.tiles << 8;
        index = g.index.clone();
        x0 = Arrays.copyOf(g.x0, g.tiles);
        z0 = Arrays.copyOf(g.z0, g.tiles);
        bed = Arrays.copyOf(g.bed, cells);
        depth = new float[cells];
        vx = new float[cells];
        vz = new float[cells];
        risk = new float[cells];
        corners = new float[cells * 4];
        wetTiles = new boolean[g.tiles];
        wet = new char[g.active];
        int x1 = Integer.MAX_VALUE, x2 = Integer.MIN_VALUE, z1 = x1, z2 = x2, n = 0;
        float y1 = Float.POSITIVE_INFINITY, y2 = Float.NEGATIVE_INFINITY, largest = 0;
        for (int t = 0; t < g.tiles; t++) {
            if (!g.loaded[t]) {
                Arrays.fill(bed, t << 8, (t + 1) << 8, Float.POSITIVE_INFINITY);
                continue;
            }
            for (int i = t << 8, end = i + 256; i < end; i++) {
                float h = (float)g.depth[i];
                if (g.drainEnd < 0) {
                    // A bounded estimate for evacuation. Only local source and rising trend
                    // are extrapolated. A high bed still blocks neighbouring water.
                    float lead = Math.clamp(g.trend[i] * 60, 0, 1.8f);
                    risk[i] = Math.max(h + lead, (float)(g.feed.weights[i] * g.crest * .37));
                }
                if (h < Basin.WET) continue;
                wet[n++] = (char)i;
                wetTiles[t] = true;
                depth[i] = h;
                int corner = i << 2;
                corners[corner] = corners[corner + 1] = corners[corner + 2] = corners[corner + 3] = bed[i] + h;
                vx[i] = (float)g.vx[i];
                vz[i] = (float)g.vz[i];
                largest = Math.max(largest, h);
                int x = g.x(i), z = g.z(i);
                x1 = Math.min(x1, x);
                x2 = Math.max(x2, x);
                z1 = Math.min(z1, z);
                z2 = Math.max(z2, z);
                y1 = Math.min(y1, bed[i]);
                y2 = Math.max(y2, bed[i] + h);
            }
        }
        stitch(g);
        minX = n == 0 ? g.originX : x1;
        minZ = n == 0 ? g.originZ : z1;
        maxX = n == 0 ? g.originX : x2;
        maxZ = n == 0 ? g.originZ : z2;
        minY = n == 0 ? g.originY : y1;
        maxY = n == 0 ? g.originY : y2;
        maxDepth = largest;
        budget = new Budget(g.source, g.tiles, g.tileLimit, g.feed.size, g.highest, g.front, g.added,
                g.infiltrated, g.drained, g.exported + g.displacedOut, g.volume, g.residual,
                g.peakSpeed, g.edited, g.reshaped, g.surveyed, g.deferred, g.nanos);
    }

    public int age() { return age; }
    public long revision() { return revision; }
    public int minX() { return minX; }
    public int minZ() { return minZ; }
    public int maxX() { return maxX; }
    public int maxZ() { return maxZ; }
    public float minY() { return minY; }
    public float maxY() { return maxY; }
    public float maxDepth() { return maxDepth; }
    public int wetCount() { return wet.length; }
    public int tileCount() { return budget.tiles; }
    public int tileLimit() { return budget.tileLimit; }
    public boolean finished() { return finished; }
    public int drainTicks() { return drainTicks; }
    public double volume() { return budget.volume; }
    public double residual() { return budget.residual; }

    private int find(int x, int z) {
        int t = index.get(Grid.key(x >> 4, z >> 4));
        return t < 0 ? -1 : (t << 8) | ((z & 15) << 4) | (x & 15);
    }

    public boolean wet(int x, int z) { return depth(x, z) >= Basin.WET; }
    public float bed(int x, int z) {
        int i = find(x, z);
        return i < 0 ? Float.POSITIVE_INFINITY : bed[i];
    }
    public float depth(int x, int z) {
        int i = find(x, z);
        return i < 0 ? 0 : depth[i];
    }
    public float flowX(int x, int z) {
        int i = find(x, z);
        return i < 0 ? 0 : vx[i];
    }
    public float flowZ(int x, int z) {
        int i = find(x, z);
        return i < 0 ? 0 : vz[i];
    }
    public float surface(int x, int z) {
        int i = find(x, z);
        return i < 0 || depth[i] == 0 ? Float.NEGATIVE_INFINITY : bed[i] + depth[i];
    }

    private boolean active(int i) { return i >= 0 && depth[i] > 0; }

    private boolean overlaps(int a, int b) {
        return a >= 0 && b >= 0 && bed[a] + depth[a] > bed[b] && bed[b] + depth[b] > bed[a];
    }

    // Four columns around one vertex, ordered clockwise. Only face-connected water
    // shares a height. Diagonal contact across a wall cannot erase a waterfall.
    private void vertex(int a, int b, int c, int d) {
        int edges = (overlaps(a,b) ? 1 : 0) | (overlaps(b,c) ? 2 : 0)
                  | (overlaps(c,d) ? 4 : 0) | (overlaps(d,a) ? 8 : 0);
        if (edges == 0) return;
        int ai = (a << 2) + 3, bi = (b << 2) + 2, ci = c << 2, di = (d << 2) + 1;
        if (Integer.bitCount(edges) >= 3) {
            float floor = Math.max(Math.max(bed[a], bed[b]), Math.max(bed[c], bed[d]));
            float avg = (corners[ai] + corners[bi] + corners[ci] + corners[di]) * .25f;
            corners[ai] = corners[bi] = corners[ci] = corners[di] = Math.max(floor + Basin.WET, avg);
        } else if (edges == 3) blend(ai, bi, ci);
        else if (edges == 6) blend(bi, ci, di);
        else if (edges == 12) blend(ci, di, ai);
        else if (edges == 9) blend(di, ai, bi);
        else {
            if ((edges & 1) != 0) blend(ai, bi);
            if ((edges & 2) != 0) blend(bi, ci);
            if ((edges & 4) != 0) blend(ci, di);
            if ((edges & 8) != 0) blend(di, ai);
        }
    }

    private void blend(int a, int b) {
        float floor = Math.max(bed[a >> 2], bed[b >> 2]);
        corners[a] = corners[b] = Math.max(floor + Basin.WET, (corners[a] + corners[b]) * .5f);
    }

    private void blend(int a, int b, int c) {
        float floor = Math.max(bed[a >> 2], Math.max(bed[b >> 2], bed[c >> 2]));
        corners[a] = corners[b] = corners[c] = Math.max(floor + Basin.WET, (corners[a] + corners[b] + corners[c]) / 3);
    }

    // Visit each shared vertex once, starting with the north-westernmost wet owner.
    // The grid's direct face indices avoid a hash lookup for each neighbour of every corner.
    private void stitch(Runoff g) {
        for (int i : wet) {
            int east = active(g.east[i]) ? g.east[i] : -1;
            int south = active(g.south[i]) ? g.south[i] : -1;
            if (east >= 0 || south >= 0) {
                int se = east >= 0 ? g.south[east] : g.east[south];
                vertex(i, east, active(se) ? se : -1, south);
            }
            if (south >= 0 && !active(g.west[i])) {
                int sw = g.west[south];
                vertex(-1, i, south, active(sw) ? sw : -1);
            }
            if (east >= 0 && !active(g.north[i]) && !active(g.north[east]) && overlaps(i, east))
                blend((i << 2) + 1, east << 2);
        }
    }

    /** dx and dz are local corner offsets 0 or 1. Coordinates are absolute elevations. */
    public float corner(int x, int z, int dx, int dz) {
        int i = find(x, z);
        return i < 0 || depth[i] == 0 ? Float.NEGATIVE_INFINITY : corners[(i << 2) + dx + 2 * dz];
    }

    /** Copy NW, NE, SW, SE with one column lookup. */
    public void corners(int x, int z, float[] target, int offset) {
        int i = find(x, z);
        if (i < 0 || depth[i] == 0) Arrays.fill(target, offset, offset + 4, Float.NEGATIVE_INFINITY);
        else System.arraycopy(corners, i << 2, target, offset, 4);
    }

    /** Point query on exactly the rendered 2 x 2 triangles per column. */
    public float surface(double x, double z) {
        int ix = (int)Math.floor(x), iz = (int)Math.floor(z);
        int i = find(ix, iz);
        if (i < 0 || depth[i] == 0) return Float.NEGATIVE_INFINITY;
        return point(i, (float)(x - ix), (float)(z - iz));
    }

    private float point(int i, float x, float z) {
        int k = i << 2;
        float a = corners[k], b = corners[k + 1], c = corners[k + 2], d = corners[k + 3];
        float north = (a + b) * .5f, south = (c + d) * .5f;
        float west = (a + c) * .5f, east = (b + d) * .5f;
        float mid = (north + south) * .5f;
        if (z < .5f) {
            if (x < .5f) return triangle(a, north, west, mid, x * 2, z * 2);
            return triangle(north, b, mid, east, x * 2 - 1, z * 2);
        }
        if (x < .5f) return triangle(west, mid, c, south, x * 2, z * 2 - 1);
        return triangle(mid, east, south, d, x * 2 - 1, z * 2 - 1);
    }

    private static float triangle(float a, float b, float c, float d, float u, float v) {
        return u + v <= 1 ? a + (b - a) * u + (c - a) * v
                          : d + (c - d) * (1 - u) + (b - d) * (1 - v);
    }

    public Sample column(double x, double z) {
        int ix = (int)Math.floor(x), iz = (int)Math.floor(z);
        int i = find(ix, iz);
        if (i < 0 || depth[i] == 0) return null;
        double top = point(i, (float)(x - ix), (float)(z - iz));
        return new Sample(top, top - bed[i], vx[i], vz[i]);
    }

    public Sample sample(double x, double y, double z) {
        int ix = (int)Math.floor(x), iz = (int)Math.floor(z);
        int i = find(ix, iz);
        if (i < 0 || depth[i] == 0 || y < bed[i]) return null;
        double top = point(i, (float)(x - ix), (float)(z - iz));
        return y < top ? new Sample(top, top - y, vx[i], vz[i]) : null;
    }

    public Sample column(int x, int z) {
        int i = find(x, z);
        if (i < 0 || depth[i] == 0) return null;
        double top = bed[i] + depth[i];
        return new Sample(top, top - bed[i], vx[i], vz[i]);
    }

    public Sample sample(int x, double y, int z) {
        int i = find(x, z);
        if (i < 0 || depth[i] == 0 || y < bed[i]) return null;
        double top = bed[i] + depth[i];
        return y < top ? new Sample(top, top - y, vx[i], vz[i]) : null;
    }

    public Sample forecast(int x, double y, int z, int tick) {
        int i = find(x, z);
        if (i < 0 || !Float.isFinite(bed[i]) || y < bed[i]) return null;
        double lead = Math.clamp((tick - Math.max(age, warning)) / 60., 0, 1);
        if (lead <= 0 || tick >= duration) return sample(x, y, z);
        double h = risk[i];
        for (int side = 0; side < 4; side++) {
            int j = switch (side) {
                case 0 -> find(x - 1, z); case 1 -> find(x + 1, z);
                case 2 -> find(x, z - 1); default -> find(x, z + 1);
            };
            if (j < 0 || risk[j] < Basin.WET) continue;
            double over = bed[j] + risk[j] - bed[i];
            if (over > 0) h = Math.max(h, Math.min(risk[j], over) * .65);
        }
        h = Math.max(depth[i], depth[i] + (h - depth[i]) * lead);
        double top = bed[i] + h;
        return h >= Basin.WET && y < top ? new Sample(top, top - y, vx[i], vz[i]) : null;
    }

    public void forEach(Visitor visitor) { forEach(0, wet.length, visitor); }

    /** Cursor wraps once, never double-visiting a column in a single budget. */
    public void forEach(int offset, int count, Visitor visitor) {
        if (wet.length == 0 || count <= 0) return;
        int cursor = Math.floorMod(offset, wet.length);
        for (int k = Math.min(count, wet.length); k > 0; k--) {
            int i = wet[cursor++], t = i >> 8;
            visitor.accept(x0[t] + (i & 15), z0[t] + ((i >> 4) & 15),
                    bed[i], depth[i], vx[i], vz[i]);
            if (cursor == wet.length) cursor = 0;
        }
    }

    public void forEachTile(TileVisitor visitor) {
        for (int t = 0; t < wetTiles.length; t++) if (wetTiles[t]) visitor.accept(x0[t], z0[t]);
    }

    public String diagnostics() {
        Budget b = budget;
        return String.format(Locale.ROOT, "hydro=%s rev=%d tiles=%d inlets=%d wet=%d peakWet=%d front=%d " +
                "volume=%.5f input=%.5f soil=%.5f drain=%.5f out=%.5f residual=%.3g maxDepth=%.3f vmax=%.4f " +
                "edits=%d reshaped=%d review=%d deferred=%d solveMs=%.3f tileLimit=%d",
                b.source, revision, b.tiles, b.inlets, wet.length, b.peak, b.front, b.volume, b.input,
                b.soil, b.drained, b.exported, b.residual, maxDepth, b.speed, b.edits, b.changes,
                b.reviewed, b.deferred, b.nanos / 1e6, b.tileLimit);
    }
}
