package dynamics.structure;

import java.util.*;

/**
 * Local, quasi-static face joints. Loads are in block weights and moments in
 * block weights times blocks. Each member sends its wrench towards footings
 * along the least-cost paths, sharing ties in proportion to joint stiffness.
 * Re-equilibrate after independent local stress peaks fracture. This is a discrete frame model,
 * without an elastic displacement field or permanent sub-block cracks.
 */
public final class Frame {
    public static final int MAX_CELLS = 384, MAX_GROUP = 16;
    private static final int INF = Integer.MAX_VALUE;
    private static final int[] DX = {1,-1,0,0,0,0}, DY = {0,0,1,-1,0,0}, DZ = {0,0,0,0,1,-1};
    // From a support outwards. Direct compression beats detours and hanging members.
    private static final int[] COST = {4,4,1,8,4,4};

    public record Point(int x, int y, int z) {
        Point step(int d) { return new Point(x + DX[d], y + DY[d], z + DZ[d]); }
    }

    public record Member(double mass, double cohesion, boolean fixed, double windX, double windZ) {}
    public record Fragment(List<Point> cells, double vx, double vy, double vz,
                           double wx, double wy, double wz) {}
    public record Result(List<Fragment> fragments, int fractures, double peak, boolean remaining,
                         boolean limited) {}

    /** Joint limits use the weaker interface, with separate axial, transverse and bending limits. */
    private record Section(double compression, double tension, double shear, double bending) {
        private static final Section GLASS = new Section(18, 2, 2.85, 2.35);
        private static final Section TIMBER = new Section(84, 11, 9, 16);
        private static final Section MASONRY = new Section(185, 10, 15, 26);
        private static final Section METAL = new Section(540, 68, 56, 120);
        static Section of(double cohesion) {
            return cohesion < .45 ? GLASS : cohesion < 1 ? TIMBER : cohesion < 1.6 ? MASONRY : METAL;
        }
    }

    private record Visit(int node, int cost) implements Comparable<Visit> {
        public int compareTo(Visit other) {
            return cost == other.cost ? Integer.compare(node, other.node) : Integer.compare(cost, other.cost);
        }
    }

    private static final class Wrench {
        double x, y, z, mx, my, mz, windMx, windMz;
        void reset(Member m) {
            x = m.windX;
            y = -m.mass;
            z = m.windZ;
            mx = my = mz = windMx = windMz = 0;
        }

        double transmit(Wrench parent, int d, double share, Section section, int braces) {
            double fx = x * share, fy = y * share, fz = z * share;
            double normal = DX[d] * fx + DY[d] * fy + DZ[d] * fz;
            double shear2 = Math.max(0, fx * fx + fy * fy + fz * fz - normal * normal);
            // r x F, with r from the parent's centre to this centre.
            double rx = DZ[d] * fy - DY[d] * fz;
            double ry = DX[d] * fz - DZ[d] * fx;
            double rz = DY[d] * fx - DX[d] * fy;
            parent.x += fx;
            parent.y += fy;
            parent.z += fz;
            parent.mx += mx * share + rx;
            parent.my += my * share + ry;
            parent.mz += mz * share + rz;
            parent.windMx += windMx * share - DY[d] * fz;
            parent.windMz += windMz * share + DY[d] * fx;
            // Test the shared face, half a cell closer than the receiving centre.
            double bx = mx * share + rx * .5, by = my * share + ry * .5, bz = mz * share + rz * .5;
            // A tied column retains bearing contact under gravity even if its bond
            // yields. Crushing and lateral wind can still break the braced wall.
            if (braces > 0 && DY[d] != 0 && normal > 0) {
                bx = windMx * share - DY[d] * fz * .5;
                bz = windMz * share + DY[d] * fx * .5;
            }
            double moment = Math.sqrt(bx * bx + by * by + bz * bz);
            double bending = Math.max(0, moment - .45 * Math.max(0, normal)) / section.bending;
            double axial = normal >= 0 ? normal / section.compression : -normal / section.tension;
            double transverse = Math.max(Math.sqrt(shear2) / section.shear, bending);
            return Math.max(axial, transverse / (1 + .25 * braces));
        }
    }

    private final int n;
    private final Point[] points;
    private final Member[] before, after;
    private final int[] neighbor, distance, order, weakest;
    private final Wrench[] loads;
    private final double[] originalStress, stress, reaction, footing;
    private final Wrench ground = new Wrench();
    private final boolean[] broken;
    private final int[] failedFaces;
    private final PriorityQueue<Visit> frontier = new PriorityQueue<>();
    private double peak;

    private Frame(Map<Point, Member> prior, Map<Point, Member> current, Map<Point, Double> bearings) {
        // A native explosion provides no stable block order. Keep tie-breaking and
        // the partition of a large component independent of the caller's map.
        var union = new HashSet<>(current.keySet());
        union.addAll(prior.keySet());
        n = union.size();
        points = union.toArray(Point[]::new);
        Arrays.sort(points, Comparator.comparingInt(Point::y).thenComparingInt(Point::x).thenComparingInt(Point::z));
        var ids = new HashMap<Point, Integer>();
        for (int i = 0; i < n; i++) ids.put(points[i], i);
        neighbor = new int[n * 6];
        originalStress = new double[n * 6];
        stress = new double[n * 6];
        reaction = new double[n * 6];
        footing = new double[n * 6];
        weakest = new int[n];
        broken = new boolean[n * 6];
        distance = new int[n];
        order = new int[n];
        loads = new Wrench[n];
        before = new Member[n];
        after = new Member[n];
        failedFaces = new int[n];
        for (int i = 0; i < n; i++) {
            var p = points[i];
            before[i] = prior.get(p);
            after[i] = current.get(p);
            loads[i] = new Wrench();
            for (int d = 0; d < 6; d++) {
                int edge = i * 6 + d;
                var other = p.step(d);
                neighbor[edge] = ids.getOrDefault(other, -1);
                if (neighbor[edge] < 0) footing[edge] = bearings.getOrDefault(other, 0.);
            }
        }
    }

    /** Only intact closed squares can share transverse load with a parallel face. */
    private int braces(int i, int j, int d, Member[] members) {
        int count = 0;
        for (int t = 0; t < 6; t++) {
            if ((t >> 1) == (d >> 1)) continue;
            int k = neighbor[i * 6 + t];
            if (k < 0 || members[k] == null || broken[i * 6 + t] || broken[k * 6 + d]) continue;
            if (j < 0) {
                if (footing[k * 6 + d] > 0) count++;
            } else {
                int l = neighbor[j * 6 + t];
                if (!broken[j * 6 + t] && l >= 0 && members[l] != null) count++;
            }
        }
        return count;
    }

    private boolean balance(Member[] members, boolean initial) {
        Arrays.fill(distance, INF);
        Arrays.fill(weakest, -1);
        for (int i = 0; i < n; i++) {
            if (members[i] == null) continue;
            loads[i].reset(members[i]);
            if (members[i].fixed) distance[i] = 0;
            else for (int d = 0; d < 6; d++) {
                int edge = i * 6 + d;
                if (footing[edge] > 0 && !broken[edge]) distance[i] = Math.min(distance[i], COST[d ^ 1]);
            }
            if (distance[i] != INF) frontier.add(new Visit(i, distance[i]));
        }
        int count = 0;
        while (!frontier.isEmpty()) {
            var v = frontier.remove();
            if (v.cost != distance[v.node]) continue;
            order[count++] = v.node;
            for (int d = 0; d < 6; d++) {
                int edge = v.node * 6 + d, j = neighbor[edge];
                if (j < 0 || members[j] == null || broken[edge]) continue;
                int cost = v.cost + COST[d];
                if (cost >= distance[j]) continue;
                distance[j] = cost;
                frontier.add(new Visit(j, cost));
            }
        }

        boolean overloaded = false;
        double[] weights = new double[6];
        while (count > 0) {
            int i = order[--count];
            if (distance[i] == 0) break;
            double sum = 0;
            for (int d = 0; d < 6; d++) {
                int edge = i * 6 + d, j = neighbor[edge];
                int parentCost = j < 0 ? 0 : distance[j];
                weights[d] = !broken[edge] && parentCost == distance[i] - COST[d ^ 1]
                        ? Math.min(members[i].cohesion, j < 0 ? footing[edge] : members[j].cohesion) : 0;
                sum += weights[d];
            }
            for (int d = 0; d < 6; d++) {
                if (weights[d] == 0) continue;
                int edge = i * 6 + d, j = neighbor[edge];
                double ratio = loads[i].transmit(j < 0 ? ground : loads[j], d, weights[d] / sum, Section.of(weights[d]),
                        braces(i, j, d, members));
                if (initial) {
                    originalStress[edge] = ratio;
                    if (j >= 0 && after[j] == null) {
                        failedFaces[i] |= 1 << d;
                        reaction[edge] = -loads[i].y * weights[d] / sum;
                    }
                } else if (ratio > 1 && ratio > originalStress[edge] + 1e-6) {
                    overloaded = true;
                    stress[edge] = ratio;
                    reaction[edge] = -loads[i].y * weights[d] / sum;
                    if (weakest[i] < 0 || ratio > stress[weakest[i]]) weakest[i] = edge;
                    if (j >= 0 && (weakest[j] < 0 || ratio > stress[weakest[j]])) weakest[j] = edge;
                }
                if (!initial) peak = Math.max(peak, ratio);
            }
        }
        return overloaded;
    }

    public static Result solve(Map<Point, Member> prior, Map<Point, Member> current, int slots) {
        return solve(prior, current, Map.of(), slots);
    }

    /** Unchanged footings receive reactions at their actual faces. They transmit no
     * load to other members and do not need an active vertex or a queue entry. */
    public static Result solve(Map<Point, Member> prior, Map<Point, Member> current,
                               Map<Point, Double> bearings, int slots) {
        if (slots <= 0 || prior.size() > MAX_CELLS || current.size() > MAX_CELLS)
            return new Result(List.of(), 0, 0, false, true);
        var frame = new Frame(prior, current, bearings);
        if (frame.n > MAX_CELLS) return new Result(List.of(), 0, 0, false, true);
        return frame.fracture(slots);
    }

    private Result fracture(int slots) {
        balance(before, true);
        boolean[] attached = new boolean[n];
        for (int i = 0; i < n; i++) {
            attached[i] = distance[i] < INF;
            if (after[i] != null && before[i] != null && before[i].fixed && !after[i].fixed) {
                failedFaces[i] |= 1 << 3;
                reaction[i * 6 + 3] = -loads[i].y;
            }
        }
        boolean overloaded = balance(after, false);
        for (int i = 0; i < n; i++) attached[i] |= distance[i] < INF;
        int cuts = 0, maxPasses = Math.min(32, 6144 / Math.max(1, n));
        for (int pass = 0; overloaded && pass < maxPasses; pass++) {
            for (int i = 0; i < n; i++) {
                int edge = weakest[i];
                if (edge < 0 || edge / 6 != i) continue;
                int d = edge % 6, j = neighbor[edge];
                if (j >= 0 && weakest[j] != edge) continue;
                failedFaces[i] |= 1 << d;
                broken[edge] = true;
                if (j >= 0) broken[j * 6 + (d ^ 1)] = true;
                cuts++;
            }
            overloaded = balance(after, false);
        }
        // Unknown and already-floating members are never inferred to be new damage.
        boolean[] loose = new boolean[n];
        int left = 0;
        for (int i = 0; i < n; i++) {
            loose[i] = after[i] != null && attached[i] && distance[i] == INF;
            if (loose[i]) left++;
        }
        var fragments = new ArrayList<Fragment>();
        while (left > 0 && slots > 0) {
            int root = -1;
            for (int i = 0; i < n; i++) if (loose[i]) {
                if (root < 0) root = i;
                if (failedFaces[i] != 0) { root = i; break; }
            }
            // Traverse intact faces only. Do not silently join two adjacent fracture surfaces.
            int size = 1, cap = Math.min(slots, MAX_GROUP);
            order[0] = root;
            loose[root] = false;
            for (int k = 0; k < size && size < cap; k++) {
                for (int d = 0; d < 6 && size < cap; d++) {
                    int side = order[k] * 6 + d, j = neighbor[side];
                    if (j < 0 || !loose[j] || broken[side]) continue;
                    loose[j] = false;
                    order[size++] = j;
                }
            }
            fragments.add(launch(size, root));
            left -= size;
            slots -= size;
        }
        return new Result(fragments, cuts, peak, left > 0, overloaded);
    }

    /** Estimate the short yield rotation from work about the failed face.
     * I includes the unit cube's own inertia. Free, balanced fragments get no spin. */
    private Fragment launch(int size, int root) {
        var cells = new ArrayList<Point>(size);
        // A simultaneous removal has one resultant support reaction. Give a
        // subsequent overload at a surviving abutment priority over the old gap.
        boolean hinged = false;
        double px = 0, py = 0, pz = 0, weight = 0, cohesion = 0;
        var origin = points[root];
        for (int k = 0; k < size; k++) {
            int i = order[k];
            for (int d = 0; d < 6; d++) {
                if ((failedFaces[i] & (1 << d)) == 0) continue;
                int edge = i * 6 + d;
                if (broken[edge]) {
                    if (neighbor[edge] >= 0 && distance[neighbor[edge]] == INF) continue;
                    if (!hinged) {
                        px = py = pz = weight = cohesion = 0;
                        hinged = true;
                    }
                } else if (hinged) continue;
                double w = reaction[edge];
                px += (points[i].x - origin.x + DX[d] * .5) * w;
                py += (points[i].y - origin.y + DY[d] * .5) * w;
                pz += (points[i].z - origin.z + DZ[d] * .5) * w;
                cohesion += after[i].cohesion * w;
                weight += w;
            }
        }
        px = origin.x + (weight > 0 ? px / weight : 0);
        py = origin.y + (weight > 0 ? py / weight : 0);
        pz = origin.z + (weight > 0 ? pz / weight : 0);
        double mass = 0, cx = 0, cy = 0, cz = 0, tx = 0, ty = 0, tz = 0, fx = 0, fz = 0;
        for (int k = 0; k < size; k++) {
            int i = order[k];
            var p = points[i];
            var m = after[i];
            cells.add(p);
            double x = p.x - px, y = p.y - py, z = p.z - pz;
            mass += m.mass;
            cx += x * m.mass;
            cy += y * m.mass;
            cz += z * m.mass;
            fx += m.windX;
            fz += m.windZ;
            tx += y * m.windZ + z * m.mass;
            ty += z * m.windX - x * m.windZ;
            tz -= x * m.mass + y * m.windX;
        }
        double gravity = .04, torque = Math.sqrt(tx * tx + ty * ty + tz * tz);
        double vx = gravity * fx / mass, vz = gravity * fz / mass;
        if (weight == 0 || torque < 1e-8) return new Fragment(cells, vx, 0, vz, 0, 0, 0);
        tx /= torque;
        ty /= torque;
        tz /= torque;
        double inertia = 0, radius2 = 0;
        for (int k = 0; k < size; k++) {
            int i = order[k];
            var p = points[i];
            double x = p.x - px, y = p.y - py, z = p.z - pz;
            double axial = tx * x + ty * y + tz * z;
            double perpendicular2 = x * x + y * y + z * z - axial * axial;
            radius2 = Math.max(radius2, perpendicular2);
            inertia += after[i].mass * (perpendicular2 + 1.0 / 6);
        }
        double yield = Math.min(.06, .02 + .02 * cohesion / weight);
        double speed = Math.min(.22 / Math.sqrt(radius2 + .25), Math.sqrt(2 * gravity * torque * yield / inertia));
        double wx = tx * speed, wy = ty * speed, wz = tz * speed;
        return new Fragment(cells, vx + (wy * cz - wz * cy) / mass,
                (wz * cx - wx * cz) / mass, vz + (wx * cy - wy * cx) / mass, wx, wy, wz);
    }
}
