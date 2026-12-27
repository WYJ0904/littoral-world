package dynamics.rigid;

import org.joml.Vector3d;

/**
 * Box SAT, clipped incident face polygons and finite edge-edge contacts.
 * The normal always points from B toward A. Scratch space is solver-local.
 */
final class NarrowPhase {
    static final double SKIN = .00025;
    private static final double EPS = 1e-8;
    private final RigidSolver solver;
    private final Vector3d delta = new Vector3d(), cross = new Vector3d(), normal = new Vector3d();
    private final Vector3d startDelta = new Vector3d();
    private final Vector3d entryNormal = new Vector3d();
    private final Vector3d outward = new Vector3d(), point = new Vector3d();
    private final Vector3d edgeA = new Vector3d(), edgeB = new Vector3d();
    private final Vector3d[][] polygon = new Vector3d[2][12];
    private double depth, entry, enterTime, exitTime, skin;
    private int feature;

    NarrowPhase(RigidSolver solver) {
        this.solver = solver;
        for (Vector3d[] buffer : polygon)
            for (int i = 0; i < buffer.length; ++i) buffer[i] = new Vector3d();
    }

    /** Remaining SAT axes for a moving unit cube versus a proposed full
     * world cell. The caller has already checked the three world axes. */
    static boolean overlapsGrid(Vector3d delta, Vector3d[] axes, double tolerance) {
        for (Vector3d axis : axes) {
            double span = .5 * (1 + Math.abs(axis.x) + Math.abs(axis.y) + Math.abs(axis.z));
            if (span - Math.abs(delta.dot(axis)) <= tolerance) return false;
            for (int j = 0; j < 3; ++j) {
                int u = (j+1)%3, v = (j+2)%3;
                // axis x world[j] has just two nonzero coordinates.
                double nu = axis.get(v), nv = -axis.get(u);
                double length2 = nu*nu + nv*nv;
                if (length2 < 1e-20) continue;
                double extent = Math.abs(nu) + Math.abs(nv);
                for (Vector3d a : axes) extent += Math.abs(nu*a.get(u) + nv*a.get(v));
                double distance = Math.abs(nu*delta.get(u) + nv*delta.get(v));
                if (.5 * extent - distance <= tolerance * Math.sqrt(length2)) return false;
            }
        }
        return true;
    }

    void collide(Collider a, Collider b) {
        delta.set(a.center).sub(b.center);
        double dx = a.extent.x + b.extent.x - Math.abs(delta.x);
        double dy = a.extent.y + b.extent.y - Math.abs(delta.y);
        double dz = a.extent.z + b.extent.z - Math.abs(delta.z);
        skin = b.body == null ? a.body.supportRange : SKIN;
        boolean separated = dx < -SKIN || dy < -skin || dz < -SKIN;
        boolean aligned = a.body.aligned && (b.body == null || b.body.aligned);
        if (separated && (!solver.swept || dx < -.36 || dy < -.36 || dz < -.36)) return;
        if (solver.swept) startDelta.set(a.start).sub(b.start);
        if (solver.swept && (aligned || separated)) sweep(a,b,aligned);
        if (separated) return;
        ++solver.narrowPairs;
        entry = -1;
        if (aligned) {
            aligned(a, b, dx, dy, dz);
            return;
        }
        depth = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 3; ++i)
            if (!axis(a, b, a.axes[i], i) || !axis(a, b, b.axes[i], i + 3)) {
                if (solver.swept) sweep(a,b,false);
                return;
            }
        for (int i = 0; i < 3; ++i) {
            for (int j = 0; j < 3; ++j) {
                a.axes[i].cross(b.axes[j], cross);
                if (cross.lengthSquared() > 1e-12 &&
                        !axis(a, b, cross.normalize(), 6 + i * 3 + j)) {
                    if (solver.swept) sweep(a,b,false);
                    return;
                }
            }
        }
        if (feature < 6) faces(a, b);
        else edges(a, b);
    }

    /** Intersect all swept projection intervals. This catches a cube entering
     * and leaving a corner between two samples. Translation is exact. For a
     * rotating box the short-step projections are interpolated, and a retry
     * always rebuilds the actual OBBs at the estimated event time. */
    private void sweep(Collider a, Collider b, boolean aligned) {
        enterTime = 0;
        exitTime = 1;
        if (aligned) {
            for (int i = 0; i < 3; ++i) {
                double radius = a.half.get(i) + b.half.get(i);
                double from = startDelta.get(i), to = delta.get(i);
                if (Math.abs(to-from) < 1e-12 && Math.abs(from) >= radius-EPS) return;
                double before = enterTime;
                if (!interval(from, to, radius, radius)) return;
                if (enterTime > before) entryNormal.zero().setComponent(i,Math.copySign(1,from));
            }
        } else {
            for (int i = 0; i < 3; ++i)
                if (!sweptAxis(a,b,a.axes[i]) || !sweptAxis(a,b,b.axes[i])) return;
            for (int i = 0; i < 3; ++i)
                for (int j = 0; j < 3; ++j) {
                    a.axes[i].cross(b.axes[j],cross);
                    if (cross.lengthSquared() > 1e-12 && !sweptAxis(a,b,cross.normalize())) return;
                }
        }
        if (enterTime <= 1e-6 || exitTime-enterTime <= 1e-6 || enterTime >= 1-1e-6) return;
        if (solver.canRefine()) solver.fraction = Math.min(solver.fraction,enterTime);
        else if (exitTime < 1) conservativeContact(a,b,aligned);
    }

    private boolean sweptAxis(Collider a, Collider b, Vector3d n) {
        double before = enterTime;
        double from = startDelta.dot(n);
        if (!interval(from,delta.dot(n),initialProjection(a,n)+initialProjection(b,n),
                         project(a,n)+project(b,n))) return false;
        if (enterTime > before) entryNormal.set(n).mul(Math.copySign(1,from));
        return true;
    }

    /** Once the global event subdivision budget is exhausted, still constrain
     * a transient crossing at its local entry point. No body loses tick time. */
    private void conservativeContact(Collider a, Collider b, boolean aligned) {
        double depth = project(a,entryNormal) + project(b,entryNormal) - delta.dot(entryNormal);
        a.start.lerp(a.center,enterTime,edgeA);
        b.start.lerp(b.center,enterTime,edgeB);
        if (!aligned) {
            point.set(edgeA).fma(-project(a,entryNormal),entryNormal);
            for (int i = 0; i < 3; ++i) {
                double d = point.sub(edgeB,cross).dot(b.axes[i]), half = b.half.get(i);
                point.fma(Math.clamp(d,-half,half)-d,b.axes[i]);
            }
            solver.contact(a,b,entryNormal,point,depth,1-enterTime);
            return;
        }
        int i = entryNormal.x != 0 ? 0 : entryNormal.y != 0 ? 1 : 2;
        int u = (i+1)%3, v = (i+2)%3;
        double u0 = Math.max(edgeA.get(u)-a.half.get(u),edgeB.get(u)-b.half.get(u));
        double u1 = Math.min(edgeA.get(u)+a.half.get(u),edgeB.get(u)+b.half.get(u));
        double v0 = Math.max(edgeA.get(v)-a.half.get(v),edgeB.get(v)-b.half.get(v));
        double v1 = Math.min(edgeA.get(v)+a.half.get(v),edgeB.get(v)+b.half.get(v));
        point.setComponent(i,edgeA.get(i)-entryNormal.get(i)*a.half.get(i));
        for (int k=0;k<4;++k) {
            point.setComponent(u,k==0 || k==3 ? u0 : u1).setComponent(v,k<2 ? v0 : v1);
            solver.contact(a,b,entryNormal,point,depth,1-enterTime);
        }
    }

    private boolean interval(double from, double to, double r0, double r1) {
        for (int sign = -1; sign <= 1; sign += 2) {
            double d0 = sign*from-r0, d1 = sign*to-r1;
            if (d0 > 0 && d1 > 0) return false;
            if (d0 > 0) enterTime = Math.max(enterTime,d0/(d0-d1));
            else if (d1 > 0) exitTime = Math.min(exitTime,d0/(d0-d1));
        }
        return enterTime < exitTime;
    }

    private void aligned(Collider a, Collider b, double dx, double dy, double dz) {
        int i = dx < dy ? (dx < dz ? 0 : 2) : (dy < dz ? 1 : 2);
        // The smallest remaining overlap can be the width of a narrow ledge.
        // Prefer the axis on which the boxes actually entered this substep.
        if (solver.swept) for (int k = 0; k < 3; ++k) {
            double gap = Math.abs(startDelta.get(k)) - a.half.get(k) - b.half.get(k);
            if (gap <= SKIN) continue;
            double t = gap / (gap + Math.max(0, k == 0 ? dx : k == 1 ? dy : dz));
            if (t > entry) { i = k; entry = t; }
        }
        int u = (i+1)%3, v = (i+2)%3;
        double u0 = Math.max(a.center.get(u)-a.half.get(u), b.center.get(u)-b.half.get(u));
        double u1 = Math.min(a.center.get(u)+a.half.get(u), b.center.get(u)+b.half.get(u));
        double v0 = Math.max(a.center.get(v)-a.half.get(v), b.center.get(v)-b.half.get(v));
        double v1 = Math.min(a.center.get(v)+a.half.get(v), b.center.get(v)+b.half.get(v));
        if (u1-u0 <= EPS || v1-v0 <= EPS) return;
        double sign = Math.copySign(1, delta.get(i));
        double overlap = i == 0 ? dx : i == 1 ? dy : dz;
        RigidBody first = a.body, second = b.body;
        boolean translating = first.omega.lengthSquared() == 0 &&
                              (second == null || second.omega.lengthSquared() == 0);
        double vn = first.velocity.get(i) - (second == null ? 0 : second.velocity.get(i));
        // Parallel sliding along an uncompressed seam carries no normal load.
        if (translating && i != 1 && overlap <= EPS && vn * sign >= 0) return;
        normal.zero().setComponent(i, sign);
        point.setComponent(i, a.center.get(i) - sign * (a.half.get(i) - .5 * overlap));
        // A centered pure normal impact has one exact resultant through both
        // centers. Preserve that symmetry instead of accumulating corner bias.
        double up = first.position.get(u), vp = first.position.get(v);
        // A full, flat support can shift its center of pressure by up to
        // half a block. With mu <= 1 it can balance the frictional moment
        // of an upright sliding cube. The resultant passes through the COM.
        if (translating && second == null && i == 1 && sign > 0 && first.cells.length == 1 &&
            u1-u0 >= 1-EPS && v1-v0 >= 1-EPS && a.friction*b.friction <= 1 && vn >= -.125) {
            solver.contact(a,b,normal,first.position,overlap);
            return;
        }
        if (translating && Math.abs(up-(u0+u1)*.5) < EPS && Math.abs(vp-(v0+v1)*.5) < EPS &&
            (a.friction*b.friction == 0 ||
                (first.velocity.get(u) == (second == null ? 0 : second.velocity.get(u)) &&
                 first.velocity.get(v) == (second == null ? 0 : second.velocity.get(v)))) &&
            (second == null || (Math.abs(up-second.position.get(u)) < EPS &&
                                Math.abs(vp-second.position.get(v)) < EPS))) {
            point.setComponent(u, up).setComponent(v, vp);
            solver.contact(a,b,normal,point,overlap);
            return;
        }
        for (int k = 0; k < 4; ++k) {
            point.setComponent(u, k == 0 || k == 3 ? u0 : u1).setComponent(v, k < 2 ? v0 : v1);
            solver.contact(a,b,normal,point,overlap);
        }
    }

    private static double project(Collider box, Vector3d n) {
        if (box.body == null)
            return box.half.x*Math.abs(n.x)+box.half.y*Math.abs(n.y)+box.half.z*Math.abs(n.z);
        return box.half.x * Math.abs(n.dot(box.axes[0]))
             + box.half.y * Math.abs(n.dot(box.axes[1]))
             + box.half.z * Math.abs(n.dot(box.axes[2]));
    }

    private static double initialProjection(Collider box, Vector3d n) {
        if (box.body == null) return project(box,n);
        Vector3d[] axes = box.body.startAxes;
        return .5 * (Math.abs(n.dot(axes[0])) + Math.abs(n.dot(axes[1])) + Math.abs(n.dot(axes[2])));
    }

    private boolean axis(Collider a, Collider b, Vector3d n, int index) {
        double signed = delta.dot(n);
        double overlap = project(a, n) + project(b, n) - Math.abs(signed);
        if (overlap < -skin) return false;
        double t = -1;
        if (solver.swept) {
            double gap = Math.abs(startDelta.dot(n)) - initialProjection(a,n) - initialProjection(b,n);
            if (gap > SKIN) t = gap / (gap + Math.max(0, overlap));
        }
        // Interpolate the opening of each separating axis over this short
        // rotational substep. Break near-ties in favor of a face manifold.
        if (t > entry + EPS || (Math.abs(t-entry) <= EPS && overlap < depth - (index < 6 ? EPS : .00005))) {
            entry = t;
            depth = overlap;
            feature = index;
            normal.set(n);
            if (signed < 0) normal.negate();
        }
        return true;
    }

    private void faces(Collider a, Collider b) {
        Collider ref = feature < 3 ? a : b;
        Collider inc = feature < 3 ? b : a;
        outward.set(normal);
        if (ref == a) outward.negate();
        int face = feature % 3;
        int i = 0;
        for (int j = 1; j < 3; ++j)
            if (Math.abs(outward.dot(inc.axes[j])) > Math.abs(outward.dot(inc.axes[i]))) i = j;
        int u = (i+1)%3, v = (i+2)%3;
        // Work relative to the reference center, including at the world border.
        point.set(inc.center).sub(ref.center)
            .fma(-Math.copySign(inc.half.get(i), outward.dot(inc.axes[i])), inc.axes[i]);
        for (int k = 0; k < 4; ++k) {
            polygon[0][k].set(point)
                .fma(k == 0 || k == 3 ? inc.half.get(u) : -inc.half.get(u), inc.axes[u])
                .fma(k < 2 ? inc.half.get(v) : -inc.half.get(v), inc.axes[v]);
        }
        u = (face+1)%3;
        v = (face+2)%3;
        int count = 4;
        for (int side = 0; side < 4; ++side) {
            int axis = side < 2 ? u : v;
            count = clip(polygon[side & 1], polygon[1 - (side & 1)], count,
                         ref.axes[axis], ref.half.get(axis), (side & 1) == 0 ? 1 : -1);
            if (count < 3) return;
        }
        Vector3d[] vertices = polygon[0];
        // A shared voxel edge is not a second solid face at a floor seam.
        double area = 0;
        for (int k = 0; k < count; ++k)
            area += vertices[k].cross(vertices[(k+1)%count], cross).dot(outward);
        if (Math.abs(area) <= EPS) return;
        for (int k = 0; k < count; ++k) {
            Vector3d p = vertices[k];
            double penetration = ref.half.get(face) - outward.dot(p);
            if (penetration < -skin || p.distanceSquared(vertices[(k+1)%count]) < 1e-16) continue;
            point.set(ref.center).add(p).fma(.5 * penetration, outward);
            solver.contact(a, b, normal, point, penetration);
        }
    }

    private static int clip(Vector3d[] from, Vector3d[] into, int count, Vector3d axis, double half, int sign) {
        Vector3d prev = from[count-1];
        double d0 = sign * axis.dot(prev) - half;
        int size = 0;
        for (int k = 0; k < count; ++k) {
            Vector3d curr = from[k];
            double d1 = sign * axis.dot(curr) - half;
            if ((d0 > 0) != (d1 > 0)) prev.lerp(curr, d0 / (d0-d1), into[size++]);
            if (d1 <= 0) into[size++].set(curr);
            prev = curr;
            d0 = d1;
        }
        return size;
    }

    private void edges(Collider a, Collider b) {
        int i = (feature-6)/3, j = (feature-6)%3;
        Vector3d u = a.axes[i], v = b.axes[j];
        edgeA.set(a.center);
        edgeB.set(b.center);
        for (int k = 0; k < 3; ++k) {
            if (k != i) edgeA.fma(-Math.copySign(a.half.get(k), normal.dot(a.axes[k])), a.axes[k]);
            if (k != j) edgeB.fma(Math.copySign(b.half.get(k), normal.dot(b.axes[k])), b.axes[k]);
        }
        delta.set(edgeA).sub(edgeB);
        double d = u.dot(delta), e = v.dot(delta), c = u.dot(v);
        double hu = a.half.get(i), hv = b.half.get(j);
        double s = Math.clamp((c*e - d) / (1 - c*c), -hu, hu);
        double t = Math.clamp(e + c*s, -hv, hv);
        s = Math.clamp(c*t - d, -hu, hu);
        point.set(edgeA).fma(s, u).add(edgeB).fma(t, v).mul(.5);
        solver.contact(a, b, normal, point, depth);
    }
}
