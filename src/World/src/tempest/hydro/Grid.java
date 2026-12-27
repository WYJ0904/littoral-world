package tempest.hydro;

import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.Arrays;

/** Sparse chunk topology. Slot numbers do not encode distance to the storm. */
abstract class Grid {
    static final int MAX_TILES = 256;
    private static final int NEW_PER_STEP = 3, EDITS_PER_STEP = 512;
    private static final int MAX_EDITS = EDITS_PER_STEP + (NEW_PER_STEP + 1) * 256;
    final int originX, originY, originZ, tileLimit;
    final int[] x0, z0, east, south, west, north;
    final boolean[] loaded, nativeWater;
    final float[] bed;
    final double[] depth, qx, qz;
    final Long2IntOpenHashMap index;
    private final LongLinkedOpenHashSet pending = new LongLinkedOpenHashSet();
    private final IntLinkedOpenHashSet edits = new IntLinkedOpenHashSet();
    private final int[] raised = new int[MAX_EDITS];
    private final double[] oldTop = new double[MAX_EDITS], displaced = new double[MAX_EDITS];
    private int changes;
    private int review;
    int tiles, edited, surveyed, reshaped, deferred;
    double displacedOut;
    boolean supplyDirty = true;

    Grid(int x, int y, int z, int quality) {
        originX = x;
        originY = y;
        originZ = z;
        tileLimit = quality <= 1 ? 128 : quality == 2 ? 192 : MAX_TILES;
        int cells = tileLimit << 8;
        x0 = new int[tileLimit];
        z0 = new int[tileLimit];
        loaded = new boolean[tileLimit];
        east = new int[cells];
        south = new int[cells];
        west = new int[cells];
        north = new int[cells];
        bed = new float[cells];
        nativeWater = new boolean[cells];
        depth = new double[cells];
        qx = new double[cells];
        qz = new double[cells];
        index = new Long2IntOpenHashMap(tileLimit);
        index.defaultReturnValue(-1);
        // The rain catchment / inlet survey is finite. Ordinary wet edges grow independently.
        for (int r = 0; r <= 2; r++)
            for (int dz = -r; dz <= r; dz++)
                for (int dx = -r; dx <= r; dx++)
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == r) request((x >> 4) + dx, (z >> 4) + dz);
    }

    static long key(int cx, int cz) { return (long)cx << 32 | (cz & 0xffffffffL); }

    public final int originX() { return originX; }
    public final int originY() { return originY; }
    public final int originZ() { return originZ; }

    final int find(int x, int z) {
        int tile = index.get(key(x >> 4, z >> 4));
        return tile < 0 ? -1 : (tile << 8) | ((z & 15) << 4) | (x & 15);
    }

    final int x(int i) { return x0[i >> 8] + (i & 15); }
    final int z(int i) { return z0[i >> 8] + ((i >> 4) & 15); }
    final boolean open(int i) { return i >= 0 && loaded[i >> 8] && Float.isFinite(bed[i]); }

    /** Ignore notifications outside the allocated field. New tiles read current terrain on entry. */
    public final void changed(int x, int z) {
        int i = find(x, z);
        if (i >= 0) edits.add(i);
    }

    private void request(int cx, int cz) {
        long k = key(cx, cz);
        if (tiles < tileLimit && !index.containsKey(k)) pending.add(k);
    }

    private void attach(int cx, int cz, Runoff.Terrain terrain) {
        int t = tiles++;
        index.put(key(cx, cz), t);
        x0[t] = 16 * cx;
        z0[t] = 16 * cz;
        loaded[t] = true;
        for (int i = t << 8, end = i + 256; i < end; i++) {
            int x = x(i), z = z(i);
            Runoff.Ground c = terrain.column(x, z);
            bed[i] = c.bed();
            nativeWater[i] = c.water();
            east[i] = find(x + 1, z);
            west[i] = find(x - 1, z);
            north[i] = find(x, z - 1);
            south[i] = find(x, z + 1);
            if (east[i] >= 0) west[east[i]] = i;
            if (west[i] >= 0) east[west[i]] = i;
            if (north[i] >= 0) south[north[i]] = i;
            if (south[i] >= 0) north[south[i]] = i;
        }
        if (inSurvey(t)) supplyDirty = true;
    }

    private boolean inSurvey(int t) {
        return Math.abs((x0[t] >> 4) - (originX >> 4)) <= 2 &&
               Math.abs((z0[t] >> 4) - (originZ >> 4)) <= 2;
    }

    final void prepare(Runoff.Terrain terrain, int age, long averageNanos) {
        int budget = NEW_PER_STEP;
        for (int t = 0; t < tiles; t++) {
            boolean live = terrain.select(x0[t] >> 4, z0[t] >> 4);
            if (loaded[t] == live) continue;
            if (live && budget == 0) continue;
            loaded[t] = live;
            if (live) {
                budget--;
                // Never reuse old elevations when a chunk returns after being unloaded.
                for (int i = t << 8, end = i + 256; i < end; i++) resample(i, terrain);
            } else {
                Arrays.fill(qx, t << 8, (t + 1) << 8, 0);
                Arrays.fill(qz, t << 8, (t + 1) << 8, 0);
            }
            if (inSurvey(t)) supplyDirty = true;
        }
        // Revalidation above always has first use of the normal budget. Only new
        // territory is throttled, with the initial inlet survey exempted by step().
        if (averageNanos >= 70_000_000L) budget = Math.min(budget, 1);
        else if (averageNanos >= 45_000_000L) budget = Math.min(budget, 2);
        int tries = Math.min(16, pending.size());
        while (budget > 0 && tries-- > 0 && tiles < tileLimit) {
            long k = pending.removeFirstLong();
            int cx = (int)(k >> 32), cz = (int)k;
            if (!terrain.select(cx, cz)) {
                // No tickets, no heightmap requests. Retry a missing source, or the next wet edge.
                if (Math.abs(cx - (originX >> 4)) <= 2 && Math.abs(cz - (originZ >> 4)) <= 2) pending.add(k);
                continue;
            }
            attach(cx, cz, terrain);
            budget--;
        }
        int n = Math.min(EDITS_PER_STEP, edits.size());
        for (int k = 0; k < n; k++) {
            int i = edits.removeFirstInt();
            if (loaded[i >> 8] && terrain.select(x(i) >> 4, z(i) >> 4)) {
                resample(i, terrain);
                edited++;
            }
        }
        deferred = edits.size();
        if (tiles == 0) return;
        // One full chunk per tick catches changes from mods without block notifications.
        int t = review++ % tiles;
        if (loaded[t] && terrain.select(x0[t] >> 4, z0[t] >> 4)) {
            for (int i = t << 8, end = i + 256; i < end; i++) resample(i, terrain);
            surveyed += 256;
        }
        // All new elevations are committed before routing any displaced volume. A row
        // of blocks placed together cannot shuttle one column up a staircase of new beds.
        for (int k = 0; k < changes; k++) redistribute(raised[k], oldTop[k], displaced[k]);
        changes = 0;
        if (tiles < tileLimit && age % 3 == 0) expand();
    }

    private void expand() {
        for (int t = 0; t < tiles; t++) {
            if (!loaded[t]) continue;
            int base = t << 8, cx = x0[t] >> 4, cz = z0[t] >> 4;
            for (int m = 0; m < 16; m++) {
                int i = base + m, j = base + 16 * m;
                if (north[i] < 0 && Math.max(depth[i], depth[i + 16]) > .001) request(cx, cz - 1);
                if (south[i + 240] < 0 && Math.max(depth[i + 240], depth[i + 224]) > .001) request(cx, cz + 1);
                if (west[j] < 0 && Math.max(depth[j], depth[j + 1]) > .001) request(cx - 1, cz);
                if (east[j + 15] < 0 && Math.max(depth[j + 15], depth[j + 14]) > .001) request(cx + 1, cz);
            }
        }
    }

    private void resample(int i, Runoff.Terrain terrain) {
        Runoff.Ground c = terrain.column(x(i), z(i));
        if (c.bed() == bed[i] && c.water() == nativeWater[i]) return;
        reshaped++;
        if (inSurvey(i >> 8)) supplyDirty = true;
        double oldSurface = bed[i] + depth[i];
        double occupied = Math.min(depth[i], Math.max(0, (double)c.bed() - bed[i]));
        bed[i] = c.bed();
        nativeWater[i] = c.water();
        // Sealed faces carry no old momentum through a new levee.
        qx[i] = qz[i] = 0;
        if (west[i] >= 0) qx[west[i]] = 0;
        if (north[i] >= 0) qz[north[i]] = 0;
        if (!(occupied > 0)) return;
        depth[i] -= occupied;
        oldTop[changes] = oldSurface;
        displaced[changes] = occupied;
        raised[changes++] = i;
    }

    private void redistribute(int i, double oldSurface, double displaced) {
        // Raising ground ejects the occupied volume into adjacent water, favouring the
        // already flooded side. Lowering it conserves the column and exposes the new gap.
        int[] near = {west[i], east[i], north[i], south[i]};
        int wet = 0, outlets = 0;
        for (int j : near) if (open(j) && bed[j] < oldSurface) {
            outlets++;
            if (depth[j] > 0) wet++;
        }
        if (outlets > 0) {
            double share = displaced / (wet > 0 ? wet : outlets);
            for (int j : near) if (open(j) && bed[j] < oldSurface && (wet == 0 || depth[j] > 0))
                depth[j] += share;
        } else {
            // An isolated cell filled with solid material has no open face to accept
            // the displaced volume. Book it as an external sink, never lift it to a roof.
            displacedOut += displaced;
        }
    }
}
