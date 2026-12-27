package dynamics.rigid;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.joml.Vector3d;

/** One instance per world. A step always consumes one full game tick. */
public final class RigidSolver {
    public static final double GRAVITY = .04;
    static final double MAX_TRAVEL = .18;
    private static final int MAX_REFINEMENTS = 16;
    private static final int PASSES = 12;

    @FunctionalInterface
    public interface World {
        /** Submit each world-space collision box belonging to this voxel. */
        void boxes(int x, int y, int z, Sink out);
    }

    @FunctionalInterface
    public interface Sink {
        void box(double minX, double minY, double minZ, double maxX, double maxY,
                 double maxZ, double friction, double restitution);
    }

    private final BroadPhase broad = new BroadPhase(this);
    private Contact[] contacts = new Contact[256];
    private int count, used, substeps, contactCount;
    private boolean correcting, switched, deep;
    boolean swept;
    double fraction;
    private int refinements, secondary, fallbacks;
    int narrowPairs;

    public int substeps() { return substeps; }
    public int contacts() { return contactCount; }
    public int narrowPairs() { return narrowPairs; }
    public int worldReads() { return broad.reads; }
    public int refinements() { return refinements; }
    public int sweepFallbacks() { return fallbacks; }

    /**
     * Update each supplied body in place and return any new fracture components.
     * The caller appends them after this method returns. The input list is never edited.
     */
    public List<RigidBody> step(List<RigidBody> bodies, World world) {
        count = used = substeps = contactCount = narrowPairs = refinements = secondary = fallbacks = 0;
        int cells = 0;
        for (RigidBody body : bodies) {
            cells += body.cells.length;
            body.impact = 0;
            // Vanilla-style semi-implicit tick. Substeps only subdivide travel,
            // so neither impacts elsewhere nor a quality setting slow a fall.
            body.velocity.y -= GRAVITY;
            body.limit();
        }
        broad.begin(world, cells);
        if (bodies.isEmpty()) { broad.end(bodies); return List.of(); }
        try {
            swept = false;
            resolve(bodies);
            secondaryImpacts(bodies);
            double remaining = 1;
            while (remaining > 1e-12) {
                double maxSpeed = 0, curvature = 0;
                for (RigidBody body : bodies) {
                    maxSpeed = Math.max(maxSpeed, body.speed());
                    curvature = Math.max(curvature, body.radius() * body.omega.lengthSquared());
                }
                double dt = maxSpeed * remaining > MAX_TRAVEL ? MAX_TRAVEL / maxSpeed : remaining;
                // Bound the deviation between a rotating corner and its chord
                // by r*omega²*dt²/8, in addition to limiting linear travel.
                if (curvature * dt * dt > .0052) dt = Math.sqrt(.0052 / curvature);
                swept = true;
                boolean largeCorrection;
                while (true) {
                    for (RigidBody body : bodies) body.advance(dt);
                    largeCorrection = resolve(bodies);
                    if (fraction >= 1) break;
                    for (RigidBody body : bodies) body.rewind();
                    dt *= fraction;
                    ++refinements;
                }
                remaining -= dt;
                ++substeps;
                swept = false;
                secondaryImpacts(bodies);
                // Rotation during depenetration can expose a different corner.
                // Recheck the final pose before reporting support to the caller.
                if (remaining <= 1e-12) {
                    for (int pass = 0; pass < 6 && (deep || (pass < 2 && largeCorrection)); ++pass)
                        largeCorrection = resolve(bodies);
                }
            }
            support(bodies);
        } finally {
            broad.end(bodies);
            for (int i = 0; i < used; ++i) contacts[i].clear();
            for (RigidBody body : bodies) body.above = body.below = null;
        }
        List<RigidBody> fragments = new ArrayList<>();
        for (RigidBody body : bodies) body.finish(fragments);
        return fragments;
    }

    boolean canRefine() { return swept && refinements < MAX_REFINEMENTS; }

    private void secondaryImpacts(List<RigidBody> bodies) {
        while (switched && secondary < 8) {
            ++secondary;
            resolve(bodies);
        }
    }

    private void support(List<RigidBody> bodies) {
        // Require an upward contact chain reaching an actual static shape.
        for (RigidBody body : bodies) body.supported = false;
        boolean changed;
        do {
            changed = false;
            for (int i = 0; i < count; ++i) changed |= contacts[i].support();
        } while (changed);
    }

    void contact(Collider a, Collider b, Vector3d normal, Vector3d point, double depth) {
        contact(a,b,normal,point,depth,0);
    }

    void contact(Collider a, Collider b, Vector3d normal, Vector3d point, double depth, double remaining) {
        if (remaining == 0 && depth < -NarrowPhase.SKIN && (b.body != null || normal.y <= .95)) return;
        if (b.body == null && broad.internalFace(b,normal,point)) return;
        // A previous pair has already requested a shorter step. Keep scanning
        // for an even earlier impact, but do not prepare rows that will be discarded.
        if (fraction < 1) return;
        if (b.body == null && normal.y > .95 && depth >= -NarrowPhase.SKIN) a.body.touchingFloor = true;
        if (remaining > 0) ++fallbacks;
        a.body.penetration = Math.max(a.body.penetration,depth);
        if (b.body != null) b.body.penetration = Math.max(b.body.penetration,depth);
        if (count == contacts.length) contacts = Arrays.copyOf(contacts, count * 2);
        if (contacts[count] == null) contacts[count] = new Contact();
        Contact c = contacts[count++];
        c.init(a, b, normal, point, depth, remaining);
        c.link();
        if (depth > Contact.SLOP) correcting = true;
        if (depth > .008) deep = true;
        used = Math.max(used, count);
    }

    private boolean resolve(List<RigidBody> bodies) {
        count = 0;
        fraction = 1;
        switched = false;
        boolean initial = substeps == 0 && !swept && secondary == 0;
        for (RigidBody body : bodies) {
            body.above = body.below = null;
            body.mixedContacts = false;
            body.penetration = 0;
            body.touchingFloor = false;
            body.supportRange = initial && body.cells.length > 1 && body.speed() <= 2*GRAVITY
                ? .016 : NarrowPhase.SKIN;
        }
        correcting = deep = false;
        broad.detect(bodies);
        if (fraction < 1 || count == 0) return false;
        if (correcting) {
            for (RigidBody body : bodies) {
                body.translation.zero();
                body.turn.zero();
            }
        }
        for (int i = 0; i < count; ++i) contacts[i].preload();
        // Distribute the gravity impulse over a compound's supporting points
        // before friction sees the transient spin of the first corner alone.
        if (initial) {
            for (int pass = 0; pass < 8; ++pass) {
                boolean changed = false;
                for (int i = 0; i < count; ++i) changed |= contacts[i].loadSupport();
                if (!changed) break;
            }
        }
        // Symmetric traversal limits directional bias across stacks.
        for (int pass = 0; pass < PASSES; ++pass) {
            int step = (pass & 1) == 0 ? 1 : -1;
            boolean changed = false;
            for (int i = step == 1 ? 0 : count-1; i >= 0 && i < count; i += step) {
                Contact c = contacts[i];
                changed |= c.solve();
                if (correcting) c.separate();
            }
            if (!changed && !correcting) break;
        }
        for (int i = 0; i < count; ++i) {
            if (contacts[i].speculative) continue;
            ++contactCount;
            contacts[i].recordLoad();
            switched |= contacts[i].closingAgain();
        }
        boolean large = false;
        for (RigidBody body : bodies) {
            if (correcting) {
                large |= body.translation.lengthSquared() > .004 * .004 ||
                    body.turn.lengthSquared() * body.radius() * body.radius() > .004 * .004;
                body.correct();
            }
            body.limit();
        }
        return large;
    }
}
