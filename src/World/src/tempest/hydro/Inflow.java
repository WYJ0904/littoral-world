package tempest.hydro;

import java.util.Arrays;
import tempest.Basin.Source;

/** The catchment and the inlet are forcing terms only. No mask is applied to moving water. */
final class Inflow {
    private static final int REACH = 31;
    final float[] weights;
    private final int[] inlet = new int[(2 * REACH + 1) * (2 * REACH + 1)];
    private final short[] path;
    int size;
    double normalX, normalZ, stressX, stressZ, stage;
    private final Runoff g;

    Inflow(Runoff grid) {
        g = grid;
        weights = new float[g.bed.length];
        path = new short[g.bed.length];
    }

    private int dx(int i) { return g.x(i) - g.originX; }
    private int dz(int i) { return g.z(i) - g.originZ; }

    private void add(int i, double weight) {
        if (weight <= .0001) return;
        weights[i] = (float)weight;
        inlet[size++] = i;
    }

    private void survey(Runoff.Weather w) {
        Arrays.fill(weights, 0);
        g.supplyDirty = false;
        normalX = w.windX();
        normalZ = w.windZ();
        size = 0;
        if (g.source == Source.RAIN) {
            for (int z = -REACH; z <= REACH; z++) for (int x = -REACH; x <= REACH; x++) {
                int i = g.find(g.originX + x, g.originZ + z);
                if (!g.open(i)) continue;
                // Elongated cell with an upwind lobe. Rain falls locally, including on dry slopes.
                double along = x * normalX + z * normalZ, across = z * normalX - x * normalZ;
                double a = Math.max(0, 1 - along * along / 729 - across * across / 256);
                double b = Math.max(0, 1 - (along + 13) * (along + 13) / 256 - (across - 8) * (across - 8) / 121);
                double high = Math.max(0, g.bed[i] - g.originY - 2);
                add(i, (.88 * a * a + .55 * b * b) / (1 + high * high * .3));
            }
            return;
        }
        // Climate already identified this inlet. Losing it to a block or an unload must
        // never transfer the boundary condition to an unrelated pool behind a barrier.
        int first = g.find(g.originX, g.originZ);
        if (!g.open(first) || !g.nativeWater[first] || Math.abs(g.bed[first] - g.originY) > 1.5) return;
        // Connected vanilla water only. An isolated well behind a seawall is not an inlet.
        Arrays.fill(path, (short)-1);
        int[] queue = inlet; // compact the visited prefix in place
        int count = 1;
        queue[0] = first;
        path[first] = 0;
        double shoreX = 0, shoreZ = 0;
        for (int p = 0; p < count; p++) {
            int i = queue[p];
            for (int d = 0; d < 4; d++) {
                int j = switch (d) { case 0 -> g.east[i]; case 1 -> g.west[i]; case 2 -> g.south[i]; default -> g.north[i]; };
                if (!g.open(j) || Math.abs(dx(j)) > REACH || Math.abs(dz(j)) > REACH) continue;
                if (!g.nativeWater[j]) {
                    double proximity = 1. / (1 + path[i] * path[i] * .005);
                    shoreX += (dx(j) - dx(i)) * proximity;
                    shoreZ += (dz(j) - dz(i)) * proximity;
                } else if (path[j] == -1 && Math.abs(g.bed[i] - g.bed[j]) < 1.5) {
                    path[j] = (short)(path[i] + 1);
                    queue[count++] = j;
                }
            }
        }
        double normal = Math.hypot(shoreX, shoreZ);
        if (g.source == Source.COAST && normal > .2) {
            normalX = shoreX / normal;
            normalZ = shoreZ / normal;
        }
        for (int p = 0; p < count; p++) {
            int i = queue[p];
            if (g.source == Source.RIVER) {
                // Path distance follows bends. Narrow channels receive a larger discharge per face.
                double taper = Math.max(0, 1 - path[i] / 32.);
                add(i, taper * (2 - taper));
            } else {
                double across = dz(i) * normalX - dx(i) * normalZ;
                double sea = -(dx(i) * normalX + dz(i) * normalZ);
                double reach = Math.max(0, 1 - path[i] * path[i] / 1600.);
                double band = Math.max(0, 1 - (sea - 9) * (sea - 9) / 400 - across * across / 961);
                add(i, reach * band);
            }
        }
    }

    void supply(Runoff.Weather w) {
        if (g.supplyDirty && !w.draining()) survey(w);
        double age = w.age() - w.warning();
        double life = age / Math.max(1., w.duration() - w.warning());
        double envelope = (age <= 0 || w.draining()) ? 0 : w.phase() * (1 - smooth((life - .53) / .15));
        boolean coast = g.source == Source.COAST;
        double pulse = coast ? 1 + .16 * Math.sin(age * .043) + .06 * Math.sin(age * .087) : 1;
        stage = w.crest() * envelope * pulse;
        double stress = (coast ? .0028 : .00019) * (w.compound() ? 1.65 : 1) * envelope * pulse;
        stressX = normalX * stress;
        stressZ = normalZ * stress;
        if (stage <= 0) return;
        // The inlet is a finite head boundary: once submerged it stops injecting water.
        // Short downpours are more intense, but cannot teleport a high column in one tick.
        double rainRate = Math.min(.022, 6.5 / Math.min(1400, w.duration()));
        double recharge = coast ? .016 : .031, admitted = 0;
        for (int k = 0; k < size; k++) {
            int i = inlet[k];
            if (!g.open(i)) continue;
            double deficit, rate;
            if (g.source == Source.RAIN) {
                deficit = Math.max(0, 1 - g.depth[i] / Math.max(.25, w.crest() * 1.2));
                rate = stage * weights[i] * rainRate * deficit;
            } else {
                deficit = Math.max(0, stage * weights[i] - g.depth[i]);
                rate = Math.min(.24, deficit * recharge);
            }
            g.depth[i] += rate;
            admitted += rate;
        }
        g.added += admitted;
    }

    private static double smooth(double x) {
        double s = Math.clamp(x, 0, 1);
        return s * s * (3 - 2 * s);
    }
}
