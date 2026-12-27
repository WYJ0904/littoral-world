package tempest.hydro;

/** Pick one surface in the water source's altitude band beneath very high overhangs. */
interface SurfaceBand {
    boolean emptySection(int y);
    boolean air(int x, int y, int z);
    boolean blocks(int x, int y, int z);

    static int top(SurfaceBand terrain, int x, int z, int highest, int datum, int minY) {
        // Heights here denote the occupied block, not the free surface one above it.
        // Low canopies, ordinary banks, and a source on the island keep their original bed.
        if (datum < minY || datum > highest - 56) return highest;
        // Require two full sections' worth of uninterrupted clearance above the flood
        // band. The common solid mountain case fails on the first occupied voxel.
        for (int y = datum + 24; y < datum + 56; ) {
            int end = Math.min((y | 15) + 1, datum + 56);
            if (terrain.emptySection(y)) y = end;
            else for (; y < end; y++) if (!terrain.air(x, y, z)) return highest;
        }
        // Keep the FIRST true lower roof, dyke, bank or vanilla surface. Do not dig
        // down through a building, select a remote cave floor, or invent a seabed.
        int lowest = Math.max(minY, datum - 12);
        for (int y = datum + 23; y >= lowest; ) {
            int start = Math.max(y & ~15, lowest);
            if (terrain.emptySection(y)) y = start - 1;
            else for (; y >= start; y--) if (terrain.blocks(x, y, z)) return y;
        }
        return highest;
    }
}
