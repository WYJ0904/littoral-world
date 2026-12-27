package tempest.hydro;

import java.util.Arrays;
import tempest.Basin;
import tempest.Basin.Source;

/**
 * Unit-area, local-inertial shallow water. One signed discharge per shared east/south
 * face. All faces are proposed from the same old surface before any volume is moved.
 * Units are blocks and 1/20-second ticks, so g = 9.81 / 400.
 */
public final class Runoff extends Grid {
    public interface Terrain {
        boolean select(int chunkX, int chunkZ);
        Ground column(int x, int z);
    }
    public record Ground(float bed, boolean water) {
        public static final Ground WALL = new Ground(Float.POSITIVE_INFINITY, false);
    }
    public record Weather(int age, int warning, int duration, double crest, double phase,
                          double windX, double windZ, boolean compound, boolean draining) {}

    private static final double GRAVITY = 9.81 / 400, MAX_SPEED = .36, MAX_DRAIN = .045;
    private final double[] outgoing = new double[bed.length];
    private final float[] change = new float[bed.length];
    final double[] vx = new double[bed.length], vz = new double[bed.length];
    final float[] trend = new float[bed.length], previous = new float[bed.length];
    final Source source;
    final Inflow feed;
    int age = -1, drainEnd = -1, front, active, highest, warning, duration;
    long revision, nanos;
    double volume, added, infiltrated, drained, exported, peakSpeed, largest, residual;
    double crest;
    boolean finished, interrupted;

    public Runoff(int x, int y, int z, Source source) {
        this(x, y, z, source, 3);
    }

    public Runoff(int x, int y, int z, Source source, int quality) {
        super(x, y, z, quality);
        this.source = source;
        feed = new Inflow(this);
    }

    public void step(Terrain terrain, Weather weather) {
        step(terrain, weather, 0);
    }

    public void step(Terrain terrain, Weather weather, long averageNanos) {
        if (weather.age() <= age || finished) return;
        long start = System.nanoTime();
        age = weather.age();
        warning = weather.warning();
        duration = weather.duration();
        crest = weather.crest();
        prepare(terrain, age, age <= warning ? 0 : averageNanos);
        feed.supply(weather);
        int span = duration - warning;
        if (weather.draining() && !interrupted) {
            int stop = age + (int)Math.ceil(Math.max(90, largest / .032));
            drainEnd = drainEnd < 0 ? stop : Math.min(drainEnd, stop);
            interrupted = true;
        } else if (drainEnd < 0 && age >= warning + .63 * span) drainEnd = duration;
        conserve();
        settle();
        finished = (weather.draining() || age >= duration) && volume == 0;
        revision++;
        nanos = System.nanoTime() - start;
    }

    int drainTicks() {
        if (largest <= 0) return 0;
        if (drainEnd >= 0) return Math.max(Math.max(0, drainEnd - age), (int)Math.ceil(largest / MAX_DRAIN));
        return (int)Math.ceil(Math.max(90, largest / .032));
    }

    private double propose(int a, int b, double prior, double stress) {
        if (b < 0 || !loaded[b >> 8] || (depth[a] <= 0 && depth[b] <= 0)) return 0;
        double sill = Math.max(bed[a], bed[b]);
        double left = bed[a] + depth[a], right = bed[b] + depth[b];
        double h = Math.max(left, right) - sill;
        if (!(h > 1e-8)) return 0;
        // Hydrostatic reconstruction at the higher bed. Limit the pressure depth in
        // very deep pools to keep the explicit wave speed below the 2-D CFL limit.
        double area = Math.min(h, 7.5);
        double drag = (nativeWater[a] && nativeWater[b] ? .010 : .024) + .045 * Math.abs(prior) / (h + .02);
        // Pressure-rate damping acts on the divergence of last tick's accepted flux.
        // It targets short waves reflected by narrow channels, preserving a constant
        // water level, a steady gradient and any common rise on the two sides.
        double damping = Math.min(.09, .018 * area) * (change[a] - change[b]);
        double q = (prior + area * (GRAVITY * (left - right) + stress) + damping) / (1 + drag);
        // Inertia may run uphill but cannot draw from below the crest of a weir.
        double head = (q > 0 ? left : right) - sill;
        if (head <= 0) return 0;
        double accepted = Math.min(Math.abs(q), MAX_SPEED * head);
        outgoing[q > 0 ? a : b] += accepted;
        return Math.copySign(accepted, q);
    }

    private double transfer(int a, int b, double q, double[] velocity) {
        double flux = q * outgoing[q > 0 ? a : b];
        depth[a] -= flux;
        depth[b] += flux;
        velocity[a] += flux;
        velocity[b] += flux;
        return flux;
    }

    void conserve() {
        int cells = tiles << 8;
        Arrays.fill(outgoing, 0, cells, 0);
        Arrays.fill(vx, 0, cells, 0);
        Arrays.fill(vz, 0, cells, 0);
        for (int t = 0; t < tiles; t++) if (loaded[t]) {
            for (int i = t << 8, end = i + 256; i < end; i++) {
                qx[i] = propose(i, east[i], qx[i], feed.stressX);
                qz[i] = propose(i, south[i], qz[i], feed.stressZ);
            }
        }
        // Convert the four proposed outward discharges to a common donor limiter.
        // The limiter is frozen before applying any pair, independent of traversal order.
        for (int i = 0; i < cells; i++) {
            if (outgoing[i] > 0) outgoing[i] = Math.min(1, depth[i] * .97 / outgoing[i]);
        }
        for (int i = 0; i < cells; i++) {
            if (qx[i] != 0) qx[i] = transfer(i, east[i], qx[i], vx);
            if (qz[i] != 0) qz[i] = transfer(i, south[i], qz[i], vz);
        }
    }

    private void settle() {
        double drainFraction = drainEnd < 0 ? 0 : Math.min(1, 1.4 / Math.max(1, drainEnd - age));
        double soilLoss = 0, removal = 0, outfall = 0;
        volume = largest = peakSpeed = 0;
        active = front = 0;
        for (int t = 0; t < tiles; t++) {
            int base = t << 8;
            // The outermost stencil at the memory budget acts as a permeable outfall.
            // It is not an event radius. Lost volume is reported separately from soil loss.
            boolean boundary = tiles == tileLimit && loaded[t];
            boolean l = boundary && west[base] < 0, r = boundary && east[base + 15] < 0;
            boolean n = boundary && north[base] < 0, s = boundary && south[base + 240] < 0;
            for (int i = base; i < base + 256; i++) {
                double h = depth[i];
                if (h == 0 && previous[i] == 0) {
                    change[i] = trend[i] = 0;
                    continue;
                }
                if (l || r || n || s) {
                    int x = i & 15, z = i >> 4 & 15;
                    int edge = Math.min(Math.min(l ? x : 16, r ? 15 - x : 16), Math.min(n ? z : 16, s ? 15 - z : 16));
                    if (edge < 8) {
                        // A graded open boundary absorbs incoming discharge, while water
                        // already present before the budget was reached recedes gradually.
                        double a = (8 - edge) * .125;
                        double lost = Math.min(MAX_DRAIN + Math.max(0, h - previous[i]), h * a * a * a);
                        h -= lost;
                        outfall += lost;
                    }
                }
                if (loaded[t]) {
                    double soil = Math.min(h, (nativeWater[i] ? .00024 : .000075) * (1 + h));
                    h -= soil;
                    soilLoss += soil;
                }
                if (drainFraction > 0) {
                    double sink = Math.min(MAX_DRAIN, h * drainFraction);
                    h -= sink;
                    removal += sink;
                }
                depth[i] = h;
                volume += h;
                largest = Math.max(largest, h);
                change[i] = Math.clamp((float)(h - previous[i]), -.5f, .5f);
                trend[i] = (float)(.82 * trend[i] + .18 * (h - previous[i]));
                previous[i] = (float)h;
                if (!loaded[t] || (float)h < Basin.WET) continue;
                active++;
                if (!wet(east[i]) || !wet(west[i]) || !wet(north[i]) || !wet(south[i])) front++;
                // Average the actual through-flux across opposing faces. Never create an
                // independent visual or entity velocity field near a wall.
                double u = vx[i] / (2 * h), v = vz[i] / (2 * h);
                double speed2 = u * u + v * v;
                if (speed2 > MAX_SPEED * MAX_SPEED) {
                    double scale = MAX_SPEED / Math.sqrt(speed2);
                    u *= scale;
                    v *= scale;
                    speed2 = MAX_SPEED * MAX_SPEED;
                }
                peakSpeed = Math.max(peakSpeed, speed2);
                vx[i] = u;
                vz[i] = v;
            }
        }
        infiltrated += soilLoss;
        drained += removal;
        exported += outfall;
        peakSpeed = Math.sqrt(peakSpeed);
        highest = Math.max(highest, active);
        residual = added - infiltrated - exported - displacedOut - drained - volume;
    }

    private boolean wet(int i) { return i >= 0 && loaded[i >> 8] && (float)depth[i] >= Basin.WET; }
}
