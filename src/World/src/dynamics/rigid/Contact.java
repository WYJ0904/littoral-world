package dynamics.rigid;

import org.joml.Vector3d;

/** Accumulated normal and disk-constrained Coulomb impulses at one contact point. */
final class Contact {
    static final double SLOP = .00012;
    private static final double BOUNCE_THRESHOLD = .125;
    private final Vector3d armA = new Vector3d(), armB = new Vector3d();
    private final Row normal = new Row(), tangent = new Row(), bitangent = new Row();
    private Collider ca, cb;
    private RigidBody a, b;
    private double approach, target, friction, penetration;
    private double jn, ju, jv, split;
    private boolean opening, supportLoad;
    boolean speculative;

    /** Precomputed J, M^-1 J^T and the inverse effective mass for one solver axis. */
    private final class Row {
        final Vector3d axis = new Vector3d();
        final Vector3d rotA = new Vector3d(), rotB = new Vector3d();
        final Vector3d deltaA = new Vector3d(), deltaB = new Vector3d();
        double mass;

        void build() {
            armA.cross(axis, rotA);
            a.inverse.transform(rotA, deltaA);
            double k = a.inverseMass + rotA.dot(deltaA);
            if (b != null) {
                armB.cross(axis, rotB);
                b.inverse.transform(rotB, deltaB);
                k += b.inverseMass + rotB.dot(deltaB);
            }
            mass = 1.0 / k;
        }

        double speed() {
            double s = axis.dot(a.velocity) + rotA.dot(a.omega);
            if (b != null) s -= axis.dot(b.velocity) + rotB.dot(b.omega);
            return s;
        }

        void apply(double j) {
            if (j == 0) return;
            a.velocity.fma(j * a.inverseMass, axis);
            a.omega.fma(j, deltaA);
            if (b != null) {
                b.velocity.fma(-j * b.inverseMass, axis);
                b.omega.fma(-j, deltaB);
            }
        }
    }

    void init(Collider first, Collider second, Vector3d n, Vector3d point, double depth, double remaining) {
        ca = first;
        cb = second;
        a = ca.body;
        b = cb.body;
        armA.set(point).sub(a.position);
        if (b != null) armB.set(point).sub(b.position);
        if (remaining > 0) {
            armA.fma(remaining,ca.center).fma(-remaining,ca.start);
            if (b != null) armB.fma(remaining,cb.center).fma(-remaining,cb.start);
        }
        normal.axis.set(n);
        if (Math.abs(n.y) > .7) tangent.axis.set(n.y, -n.x, 0).normalize();
        else tangent.axis.set(-n.z, 0, n.x).normalize();
        n.cross(tangent.axis, bitangent.axis);
        normal.build();
        tangent.build();
        bitangent.build();
        approach = -normal.speed();
        opening = approach < -1e-5;
        supportLoad = !opening && b == null && n.y > .95 && a.supportRange > NarrowPhase.SKIN;
        target = approach > BOUNCE_THRESHOLD ? Math.max(ca.restitution, cb.restitution) * approach : 0;
        // A nearby point is allowed to close its whole gap in one tick.
        // It cannot generate friction, support, fracture or restitution.
        speculative = remaining == 0 && depth < -NarrowPhase.SKIN;
        if (speculative) target = depth;
        friction = Math.sqrt(ca.friction * cb.friction);
        penetration = Math.max(0, depth - SLOP);
        jn = ju = jv = split = 0;
    }

    boolean loadSupport() {
        return supportLoad && a.touchingFloor && solveNormal();
    }

    private boolean solveNormal() {
        double next = Math.max(0, jn + (target - normal.speed()) * normal.mass);
        boolean changed = next != jn;
        normal.apply(next - jn);
        jn = next;
        return changed;
    }

    boolean solve() {
        // An opening contact cannot transmit a rebound from a different
        // collision. It can become a new impact after that rebound is solved.
        if (opening || (speculative && !a.touchingFloor)) return false;
        boolean changed = solveNormal();
        if (speculative || friction == 0 || (jn == 0 && ju == 0 && jv == 0)) return changed;
        double u = ju - tangent.mass * tangent.speed();
        double v = jv - bitangent.mass * bitangent.speed();
        double limit = friction * jn;
        double norm = u*u + v*v;
        if (norm > limit * limit) {
            double scale = limit / Math.sqrt(norm);
            u *= scale;
            v *= scale;
        }
        changed |= u != ju || v != jv;
        tangent.apply(u - ju);
        bitangent.apply(v - jv);
        ju = u;
        jv = v;
        return changed;
    }

    private RigidBody upper() { return normal.axis.y > 0 ? a : b; }
    private RigidBody lower() { return normal.axis.y > 0 ? b : a; }

    void link() {
        if (opening || speculative) return;
        if (Math.abs(normal.axis.y) != 1 || normal.rotA.lengthSquared() != 0 ||
                (b != null && normal.rotB.lengthSquared() != 0) || upper() == null) {
            a.mixedContacts = true;
            if (b != null) b.mixedContacts = true;
            return;
        }
        RigidBody top = upper(), bottom = lower();
        if (top.below != null) top.mixedContacts = true;
        top.below = this;
        if (bottom != null) {
            if (bottom.above != null) bottom.mixedContacts = true;
            bottom.above = this;
        }
    }

    boolean closingAgain() { return !speculative && opening && normal.speed() < -.01; }

    /** Exact initial solution of a fully compressed axial stack. Propagate
     * the relative speed constraints up, then sum the required impulses down.
     * A branch, off-center contact or separating body uses the general solver. */
    void preload() {
        if (b != null || a.above == null || a.below != this) return;
        double speed = 0, distance = 0;
        Contact last = this;
        for (Contact c = this; c != null; c = c.upper().above) {
            RigidBody top = c.upper();
            speed += c.target;
            distance += .995 * c.penetration;
            if (top.mixedContacts || top.velocity.y > speed + 1e-12) return;
            last = c;
        }
        double impulse = 0, correction = 0;
        for (Contact c = last; c != null; c = c.lower().below) {
            RigidBody top = c.upper();
            impulse += top.mass() * (speed - top.velocity.y);
            correction += top.mass() * distance;
            c.jn = Math.max(0, impulse);
            c.split = Math.max(0, correction);
            top.velocity.y = speed;
            top.translation.y = distance;
            speed -= c.target;
            distance -= .995 * c.penetration;
            if (c == this) break;
        }
    }

    /** Non-energetic correction, separate from linear and angular momentum. */
    void separate() {
        if (speculative) return;
        Vector3d n = normal.axis;
        double moved = n.dot(a.translation) + normal.rotA.dot(a.turn);
        if (b != null) moved -= n.dot(b.translation) + normal.rotB.dot(b.turn);
        double next = Math.max(0, split + (.995 * penetration - moved) * normal.mass);
        double j = next - split;
        if (j == 0) return;
        a.translation.fma(j * a.inverseMass, n);
        a.turn.fma(j, normal.deltaA);
        if (b != null) {
            b.translation.fma(-j * b.inverseMass, n);
            b.turn.fma(-j, normal.deltaB);
        }
        split = next;
    }

    void recordLoad() {
        a.impact = Math.max(a.impact, approach);
        if (b != null) b.impact = Math.max(b.impact, approach);
        if (a.cells.length > 1)
            ca.load.fma(jn, normal.axis).fma(ju, tangent.axis).fma(jv, bitangent.axis);
        if (b != null && b.cells.length > 1)
            cb.load.fma(-jn, normal.axis).fma(-ju, tangent.axis).fma(-jv, bitangent.axis);
    }

    boolean support() {
        if (speculative) return false;
        if (normal.axis.y > .5 && !a.supported && (b == null || b.supported)) {
            a.supported = true;
            return true;
        }
        if (normal.axis.y < -.5 && b != null && !b.supported && a.supported) {
            b.supported = true;
            return true;
        }
        return false;
    }

    void clear() {
        ca = cb = null;
        a = b = null;
    }
}
