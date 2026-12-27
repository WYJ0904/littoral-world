package littoral.mesh;

/**
 * One patch in block-local coordinates. The four corners follow Sodium's winding,
 * so that u runs 0 -> 3 and v runs 0 -> 1 on every face, including rotated tops.
 * Each corner reads its own 2x2 footprint in world order. No camera, tick, or
 * chunk-relative input is allowed to affect the position of a shared edge.
 */
final class Surface {
    static final int ABOVE = 9, BELOW = 18;
    static final float SOLID = -1, OTHER = -2;
    static final float EPSILON = 0.001f;
    // 3x3 layers at y, y+1, y-1. Air = 0, pure fluid = its own height.
    final float[] cells = new float[27];
    final int[] x = new int[4], z = new int[4];
    final float[] y = new float[4], dx = new float[4], dz = new float[4];
    private final float[] lipX = new float[4], lipZ = new float[4];
    private final float[] edgeX = new float[4], edgeZ = new float[4];
    private final boolean[] bank = new boolean[4];
    private float north, south, west, east, center, weight, driftX, driftZ;
    private boolean side, freeEdge;

    /** Return a clockwise-independent occupancy mask, or -1 on a solid or mixed boundary. */
    private int mask(int base) {
        int mask = 0;
        for (int bit = 0; bit < 4; bit++) {
            float h = cells[base + (bit & 1) + (bit >> 1) * 3];
            if (h < 0) return -1;
            if (h > 0) mask |= 1 << bit;
        }
        return mask;
    }

    // A shared vertical seam may move only when BOTH layers agree on the outline.
    // A grounded footprint is free to round on dry terrain.
    private boolean continuous(int corner, int shape, boolean floor) {
        int base = corner + (floor ? BELOW : ABOVE);
        for (int bit = 0; bit < 4; bit++) {
            float h = cells[base + (bit & 1) + (bit >> 1) * 3];
            if (h > 0 || h == OTHER) return mask(base) == shape;
        }
        return true;
    }

    boolean corner(int i, int cx, float h, int cz, boolean floor) {
        x[i] = cx;
        y[i] = h;
        z[i] = cz;
        dx[i] = dz[i] = lipX[i] = lipZ[i] = 0;
        bank[i] = false;
        int base = cx + cz * 3;
        int shape = mask(base);
        if (shape <= 0 || shape == 6 || shape == 9) return false; // Diagonal pools do not share a face.
        int wet = Integer.bitCount(shape);
        if (wet == 1 && continuous(base, shape, floor)) {
            // Round ONLY into the occupied cell. Three wet cells keep their
            // concave junction fixed horizontally, never invading the dry cell.
            dx[i] = (shape & 5) != 0 ? -0.166f : 0.166f;
            dz[i] = (shape & 3) != 0 ? -0.166f : 0.166f;
        }
        if (!floor && h >= 0.998f && h < 1) {
            // Sodium lowers visible tops by epsilon. Close that gap at the foot
            // of a vertical column, only where the upper footprint is clear.
            int above = mask(base + ABOVE);
            if (above > 0 && (above & shape) != 0) y[i] = 1;
        }
        if (!floor && h < 0.998f && wet > 1) {
            float low = 1, high = 0, total = 0;
            for (int bit = 0; bit < 4; bit++) {
                float a = cells[base + (bit & 1) + (bit >> 1) * 3];
                if (a <= 0) continue;
                low = Math.min(low, a);
                high = Math.max(high, a);
                total += a;
            }
            // Relax the source-biased corner only where actual liquid levels differ.
            float limit = Math.min(0.085f, (high - low) * 0.32f);
            y[i] += Math.clamp((total / wet - EPSILON - h) * 0.55f, -limit, limit);
        }
        if (!floor && wet < 4 && h < 0.998f) {
            float downstream = SOLID;
            boolean supported = true;
            for (int bit = 0; bit < 4; bit++) {
                int cell = base + (bit & 1) + (bit >> 1) * 3;
                float below = cells[BELOW + cell];
                if (cells[cell] > 0) supported &= below == SOLID;
                else downstream = Math.max(downstream, below);
            }
            bank[i] = true;
            float falloff = runout(supported, downstream);
            y[i] *= 1 - (wet == 3 ? 0.57f : 1) * falloff;
            float lip = Math.min(0.22f, (0.09f + h * 0.22f) * (0.45f + falloff));
            if (wet == 1 && dx[i] != 0) {
                // At a steep drop a very thin corner must not retreat farther
                // sideways than its own available head can support.
                float foot = continuous(base, shape, true) ? 0.166f : 0;
                float reach = Math.min(0.166f + lip * 0.48f, foot + 0.20f*y[i]);
                dx[i] = Math.copySign(Math.min(0.166f, reach), dx[i]);
                dz[i] = Math.copySign(Math.min(0.166f, reach), dz[i]);
                lipX[i] = Math.copySign(Math.max(0, reach - 0.166f), dx[i]);
                lipZ[i] = Math.copySign(Math.max(0, reach - 0.166f), dz[i]);
            } else if (wet == 2) {
                if (shape == 3 || shape == 12) lipZ[i] = shape == 3 ? -lip : lip;
                else lipX[i] = shape == 5 ? -lip : lip;
            }
        }
        return dx[i] != 0 || lipX[i] != 0 || lipZ[i] != 0 || y[i] != h;
    }

    // A thin tongue spreads on dry support. A feeding column keeps more of
    // its head as it turns over a drop or joins an occupied cell one step down.
    private static float runout(boolean supported, float downstream) {
        if (!supported) return 0.13f;
        if (downstream < 0) return 0.52f;
        return 0.32f - 0.16f * downstream;
    }

    /** Edge curvature depends only on the endpoints and the pair of cells astride it. */
    private float bow(int edge, int a, int b) {
        int nx = x[a] + x[b] - 1, nz = z[a] + z[b] - 1;
        int neighbor = 4 + nx + 3*nz;
        float adjacent = cells[neighbor];
        if (adjacent < 0 || cells[4 + ABOVE] > 0 || cells[neighbor + ABOVE] > 0) return 0;
        float mid = (y[a] + y[b]) * 0.5f;
        if (adjacent == 0) {
            if (mid >= 0.998f) return 0;
            freeEdge = true;
            float falloff = runout(cells[BELOW + 4] == SOLID, cells[BELOW + neighbor]);
            // Wall-constrained endpoints stay fixed. Pull only the exposed
            // span back into its own cell, matching its side strip exactly.
            float existing = -nx * (0.5f * (lipX[a]+lipX[b]) + 0.125f * (dx[a]+dx[b]))
                             -nz * (0.5f * (lipZ[a]+lipZ[b]) + 0.125f * (dz[a]+dz[b]));
            float width = Math.min(0.22f, (0.09f + cells[4] * 0.22f) * (0.45f + falloff));
            float inset = Math.clamp(width - existing, 0, 0.16f);
            edgeX[edge] = -nx * inset;
            edgeZ[edge] = -nz * inset;
            float target = cells[4] * (1 - falloff);
            return Math.clamp((target - mid) * 0.8f, -Math.min(0.28f, mid * 0.46f), 0.10f);
        }
        float target = (cells[4] + adjacent) * 0.5f - EPSILON;
        float limit = bank[a] || bank[b] ? 0.21f : Math.min(0.075f, Math.abs(y[a] - y[b]) * 0.22f);
        return Math.clamp((target-mid)*0.70f, -Math.min(limit, mid*0.4f), limit);
    }

    boolean boundaries(boolean vertical, boolean bottom) {
        side = vertical;
        freeEdge = false;
        for (int i = 0; i < 4; i++) edgeX[i] = edgeZ[i] = 0;
        north = bottom ? 0 : bow(0, 0, 3);
        south = bottom || side ? 0 : bow(1, 1, 2);
        west = bottom || side ? 0 : bow(2, 0, 1);
        east = bottom || side ? 0 : bow(3, 3, 2);
        center = weight = driftX = driftZ = 0;
        return freeEdge;
    }

    boolean rollsOver() {
        return freeEdge || bank[0] || bank[3] || dx[0]!=dx[1] || dx[2]!=dx[3]
            || dz[0]!=dz[1] || dz[2]!=dz[3];
    }

    void interior(float height, float flowX, float flowZ) {
        float speed = Math.min(1, (float)Math.sqrt(flowX * flowX + flowZ * flowZ) / 0.22f);
        center = height - EPSILON;
        weight = 0.70f + 0.16f * speed;
        driftX = flowX * 0.42f;
        driftZ = flowZ * 0.42f;
    }

    static float mix(float a, float b, float c, float d, float u, float v) {
        return (a * (1-u) + d * u) * (1-v) + (b * (1-u) + c * u) * v;
    }

    float horizontal(int[] axis, float[] displacement, float u, float v) {
        if (side) v = v * (2-v);
        float p = mix(axis[0], axis[1], axis[2], axis[3], u, v);
        float[] lip = axis == x ? lipX : lipZ;
        p += mix(lip[0], lip[1], lip[2], lip[3], u, v);
        float[] edge = axis == x ? edgeX : edgeZ;
        p += 4*u*(1-u) * ((1-v)*edge[0] + v*edge[1]) + 4*v*(1-v) * ((1-u)*edge[2] + u*edge[3]);
        // Cubic falloff leaves the centres of long straight runs undisturbed.
        // The side reaches its wider footprint through a quadratic profile.
        float a = 1-u, b = 1-v;
        float top = displacement[0] * a*a*a + displacement[3] * u*u*u;
        float bottom = displacement[1] * a*a*a + displacement[2] * u*u*u;
        return p + (side ? b*top + v*bottom : b*b*b*top + v*v*v*bottom);
    }

    float height(float u, float v) {
        float h = mix(y[0], y[1], y[2], y[3], u, v);
        float w = 4*u*(1-u), t = 4*v*(1-v);
        h += w * ((1-v)*north + v*south) + t * ((1-u)*west + u*east);
        if (weight > 0 && w*t > 0) {
            float rx = mix(x[0], x[1], x[2], x[3], u, v) - 0.5f;
            float rz = mix(z[0], z[1], z[2], z[3], u, v) - 0.5f;
            float target = Math.clamp(center - rx * driftX - rz * driftZ, 0.02f, 0.999f);
            h += w*t * weight * (target - h);
        }
        return Math.clamp(h, 0, 1);
    }
}
