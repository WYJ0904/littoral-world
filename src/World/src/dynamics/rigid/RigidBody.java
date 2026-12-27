package dynamics.rigid;

import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * A face-bonded aggregate of full blocks. Distances in blocks, time in game
 * ticks, angular velocity in world radians/tick. Only the simulation thread
 * may use the live views returned by this class.
 */
public final class RigidBody {
    public static final int MAX_PARTS = 64;
    public static final int SLEEP_TICKS = 12;
    public static final double MAX_SPEED = 8.0, MAX_TIP_SPEED = 4.0;

    public record Part(long key, int x, int y, int z, double mass, double friction,
                       double restitution, double cohesion) {
        public Part {
            if (!(mass >= 1e-5 && mass <= 1e6 && friction >= 0 && friction <= 2 &&
                  restitution >= 0 && restitution <= 1 && cohesion >= 0 && Double.isFinite(cohesion)))
                throw new IllegalArgumentException("Invalid rigid block material");
        }

        private long distance(Part other) {
            return Math.abs((long)x - other.x) + Math.abs((long)y - other.y) + Math.abs((long)z - other.z);
        }
    }

    private List<Part> parts;
    private final Vector3d original = new Vector3d();
    private final Quaterniond rotation = new Quaterniond();
    private final Matrix3d inertia = new Matrix3d(), inverseLocal = new Matrix3d();
    private final Matrix3d orientation = new Matrix3d(), transposed = new Matrix3d();
    private final Vector3d scratch = new Vector3d(), momentum = new Vector3d();
    private final Quaterniond midpoint = new Quaterniond();
    private final Quaterniond startRotation = new Quaterniond();
    private final Vector3d startPosition = new Vector3d(), startOmega = new Vector3d();
    private double radius;

    final Vector3d position = new Vector3d(), velocity = new Vector3d(), omega = new Vector3d();
    final Vector3d translation = new Vector3d(), turn = new Vector3d();
    final Matrix3d inverse = new Matrix3d();
    final Vector3d[] axes = {new Vector3d(), new Vector3d(), new Vector3d()};
    final Vector3d[] startAxes = {new Vector3d(), new Vector3d(), new Vector3d()};
    final Vector3d extent = new Vector3d(), startExtent = new Vector3d();
    Collider[] cells;
    Contact below, above;
    boolean mixedContacts;
    double inverseMass, impact, penetration, supportRange;
    boolean supported, aligned, touchingFloor;
    private int age, rest;

    public RigidBody(List<Part> parts) {
        configure(parts);
        position.set(original);
        orient();
    }

    public List<Part> parts() { return parts; }
    public Vector3dc position() { return position; }
    public Vector3dc velocity() { return velocity; }
    public Vector3dc angularVelocity() { return omega; }
    public Quaterniondc rotation() { return rotation; }
    public double mass() { return 1.0 / inverseMass; }
    public double radius() { return radius; }
    public double impact() { return impact; }
    public boolean grounded() { return supported; }
    public boolean sleeping() { return supported && rest >= SLEEP_TICKS; }
    public int age() { return age; }
    public int restTicks() { return rest; }

    public Vector3d center(Part part) { return center(part, new Vector3d()); }

    public Vector3d center(Part part, Vector3d dest) {
        return rotation.transform(dest.set(part.x + .5, part.y + .5, part.z + .5).sub(original)).add(position);
    }

    /** Would placing a full block here intrude into any constituent by more
     * than tolerance blocks? Touching and numerical contact slop are allowed. */
    public boolean overlaps(int x, int y, int z, double tolerance) {
        if (!(tolerance >= 0 && Double.isFinite(tolerance)))
            throw new IllegalArgumentException("Invalid overlap tolerance");
        double cx = x + .5, cy = y + .5, cz = z + .5;
        double reach = radius + .5 - tolerance;
        if (Math.abs(position.x-cx) >= reach || Math.abs(position.y-cy) >= reach ||
                Math.abs(position.z-cz) >= reach) return false;
        for (Part part : parts) {
            Vector3d d = center(part, scratch).sub(cx,cy,cz);
            // The three world-axis tests also form the constituent AABB cull.
            if (extent.x+.5-Math.abs(d.x) <= tolerance || extent.y+.5-Math.abs(d.y) <= tolerance ||
                    extent.z+.5-Math.abs(d.z) <= tolerance) continue;
            if (aligned || NarrowPhase.overlapsGrid(d,axes,tolerance)) return true;
        }
        return false;
    }

    /** Restored support is deliberately unknown until contacts have been recomputed. */
    public void restore(Vector3dc position, Quaterniondc rotation, Vector3dc velocity,
                        Vector3dc angularVelocity, int age, int restTicks) {
        if (!position.isFinite() || !rotation.isFinite() || !velocity.isFinite() ||
            !angularVelocity.isFinite() || !(rotation.lengthSquared() > 1e-12) ||
            !Double.isFinite(rotation.lengthSquared()) || age < 0 || restTicks < 0 ||
            Math.max(Math.abs(position.x()), Math.max(Math.abs(position.y()), Math.abs(position.z()))) > 4e7)
            throw new IllegalArgumentException("Invalid rigid body state");
        this.position.set(position);
        this.rotation.set(rotation).normalize();
        this.velocity.set(velocity);
        omega.set(angularVelocity);
        this.age = age;
        rest = Math.min(SLEEP_TICKS, restTicks);
        supported = false;
        impact = 0;
        for (Collider cell : cells) cell.load.zero();
        orient();
        limit();
    }

    /** A world-space force integrated over one whole tick. */
    public void force(double fx, double fy, double fz, double x, double y, double z) {
        apply(fx, fy, fz, x, y, z);
    }

    /** Apply J and (point - COM) x J. The nearest constituent receives the local load. */
    public void impulse(double jx, double jy, double jz, double x, double y, double z) {
        apply(jx, jy, jz, x, y, z);
        if (jx != 0 || jy != 0 || jz != 0) rest = 0;
    }

    private void apply(double jx, double jy, double jz, double x, double y, double z) {
        if (jx == 0 && jy == 0 && jz == 0) return;
        if (!(Math.abs(jx) <= 1e12 && Math.abs(jy) <= 1e12 && Math.abs(jz) <= 1e12 &&
              Math.abs(x) <= 4e7 && Math.abs(y) <= 4e7 && Math.abs(z) <= 4e7))
            throw new IllegalArgumentException("Invalid rigid body impulse");
        velocity.add(jx * inverseMass, jy * inverseMass, jz * inverseMass);
        scratch.set(x, y, z).sub(position).cross(jx, jy, jz);
        omega.add(inverse.transform(scratch));
        if (cells.length > 1) {
            Collider nearest = null;
            double best = Double.POSITIVE_INFINITY;
            for (Collider cell : cells) {
                double d = center(cell.part, scratch).distanceSquared(x, y, z);
                if (d < best) { best = d; nearest = cell; }
            }
            nearest.load.add(jx, jy, jz);
        }
    }

    private void configure(List<Part> source) {
        if (source.isEmpty() || source.size() > MAX_PARTS)
            throw new IllegalArgumentException("Invalid rigid body size");
        parts = List.copyOf(source);
        cells = new Collider[parts.size()];
        double mass = 0;
        Part first = parts.getFirst();
        original.zero();
        for (int i = 0; i < parts.size(); ++i) {
            Part p = parts.get(i);
            if (p.distance(first) >= parts.size())
                throw new IllegalArgumentException("Disconnected rigid body");
            for (int j = 0; j < i; ++j) {
                Part other = parts.get(j);
                if (p.key == other.key || p.distance(other) == 0)
                    throw new IllegalArgumentException("Duplicate rigid body part");
            }
            mass += p.mass;
            original.add(p.mass * (p.x - first.x), p.mass * (p.y - first.y), p.mass * (p.z - first.z));
        }
        inverseMass = 1.0 / mass;
        original.mul(inverseMass).add(first.x + .5, first.y + .5, first.z + .5);
        // Parallel-axis theorem, including each cube's intrinsic m/6 inertia.
        double xx = mass / 6, yy = xx, zz = xx, xy = 0, xz = 0, yz = 0;
        radius = 0;
        for (int i = 0; i < parts.size(); ++i) {
            Part p = parts.get(i);
            double x = p.x + .5 - original.x, y = p.y + .5 - original.y, z = p.z + .5 - original.z;
            xx += p.mass * (y*y + z*z);
            yy += p.mass * (x*x + z*z);
            zz += p.mass * (x*x + y*y);
            xy -= p.mass * x*y;
            xz -= p.mass * x*z;
            yz -= p.mass * y*z;
            double far = scratch.set(Math.abs(x) + .5, Math.abs(y) + .5, Math.abs(z) + .5).length();
            radius = Math.max(radius, far);
            cells[i] = new Collider(this, p);
            for (int j = 0; j < i; ++j) {
                if (p.distance(parts.get(j)) == 1) {
                    cells[i].bonds |= 1L << j;
                    cells[j].bonds |= 1L << i;
                }
            }
        }
        if (component(1L) != mask()) throw new IllegalArgumentException("Disconnected rigid body");
        inertia.set(xx, xy, xz, xy, yy, yz, xz, yz, zz).invert(inverseLocal);
    }

    private void worldTensor(Quaterniond pose) {
        orientation.rotation(pose).transpose(transposed);
        orientation.mul(inverseLocal, inverse).mul(transposed);
    }

    private void orient() {
        aligned = rotation.x == 0 && rotation.y == 0 && rotation.z == 0;
        worldTensor(rotation);
        orientation.getColumn(0, axes[0]);
        orientation.getColumn(1, axes[1]);
        orientation.getColumn(2, axes[2]);
        extent.set(0,0,0);
        for (Vector3d a : axes) extent.add(.5*Math.abs(a.x), .5*Math.abs(a.y), .5*Math.abs(a.z));
    }

    void limit() {
        if (velocity.lengthSquared() > MAX_SPEED * MAX_SPEED) velocity.normalize(MAX_SPEED);
        if (omega.lengthSquared() * radius * radius > MAX_TIP_SPEED * MAX_TIP_SPEED)
            omega.normalize(MAX_TIP_SPEED / radius);
    }

    double speed() { return velocity.length() + radius * omega.length(); }

    void advance(double dt) {
        startPosition.set(position);
        startRotation.set(rotation);
        startOmega.set(omega);
        startExtent.set(extent);
        for (int i = 0; i < 3; ++i) startAxes[i].set(axes[i]);
        for (Collider c : cells) center(c.part, c.start);
        // Re-solve gravity and all applied loads even on a sleeping body.
        // A changed support polygon must be allowed to tip it immediately.
        if (sleeping() && speed() < .012) {
            velocity.zero();
            omega.zero();
            return;
        }
        position.fma(dt, velocity);
        if (omega.lengthSquared() < 1e-22) return;
        if (cells.length == 1) {
            rotation.integrate(dt, omega.x, omega.y, omega.z).normalize();
            orient();
            return;
        }
        // Hold world angular momentum constant through a free rotation. Evaluate
        // omega = R I^-1 R^T L at the midpoint to avoid a long beam gaining spin.
        transposed.transform(omega, momentum);
        orientation.transform(inertia.transform(momentum));
        rotation.integrate(.5 * dt, omega.x, omega.y, omega.z, midpoint).normalize();
        worldTensor(midpoint);
        inverse.transform(momentum, scratch);
        rotation.integrate(dt, scratch.x, scratch.y, scratch.z).normalize();
        orient();
        inverse.transform(momentum, omega);
        limit();
    }

    /** Retry a provisional integration at an earlier time of impact. */
    void rewind() {
        position.set(startPosition);
        rotation.set(startRotation);
        omega.set(startOmega);
        orient();
    }

    void correct() {
        position.add(translation);
        if (turn.lengthSquared() > 1e-22) {
            rotation.integrate(1, turn.x, turn.y, turn.z).normalize();
            orient();
        }
    }

    void finish(List<RigidBody> fragments) {
        if (age < Integer.MAX_VALUE) ++age;
        if (cells.length > 1 && fracture(fragments)) return;
        if (supported && penetration < .004 && speed() < .012) {
            rest = Math.min(SLEEP_TICKS, rest + 1);
            if (sleeping()) {
                velocity.zero();
                omega.zero();
            }
        } else rest = 0;
    }

    private long mask() { return -1L >>> (64 - cells.length); }

    private long component(long seed) {
        long seen = seed, frontier = seed;
        while (frontier != 0) {
            int index = Long.numberOfTrailingZeros(frontier);
            long adjacent = cells[index].bonds & ~seen;
            seen |= adjacent;
            frontier = (frontier & (frontier - 1)) | adjacent;
        }
        return seen;
    }

    /** Bond stress is the differential impulse per unit mass across a face.
     * Uniform translation, including free fall, produces no internal stress. */
    private boolean fracture(List<RigidBody> fragments) {
        boolean overloaded = false;
        for (Collider cell : cells) cell.load.div(cell.part.mass);
        for (int i = 0; i < cells.length; ++i) {
            Collider cell = cells[i];
            long neighbors = cell.bonds & ((1L << i) - 1);
            while (neighbors != 0) {
                int j = Long.numberOfTrailingZeros(neighbors);
                neighbors &= neighbors - 1;
                Collider other = cells[j];
                double strength = Math.min(cell.part.cohesion, other.part.cohesion);
                if (cell.load.distanceSquared(other.load) <= strength * strength) continue;
                cell.bonds &= ~(1L << j);
                other.bonds &= ~(1L << i);
                overloaded = true;
            }
        }
        for (Collider cell : cells) cell.load.zero();
        if (!overloaded) return false;
        long kept = component(1L), remaining = mask() & ~kept;
        if (remaining == 0) {
            // A bypass still ties the two faces together. Rebuild bonds so
            // there is no hidden, non-persistent damage in a connected group.
            for (int i = 0; i < cells.length; ++i)
                for (int j = 0; j < i; ++j)
                    if (cells[i].part.distance(cells[j].part) == 1) {
                        cells[i].bonds |= 1L << j;
                        cells[j].bonds |= 1L << i;
                    }
            return false;
        }
        Vector3d parent = new Vector3d(original);
        while (remaining != 0) {
            long group = component(Long.lowestOneBit(remaining));
            RigidBody fragment = new RigidBody(subset(group));
            fragment.rotation.set(rotation);
            fragment.position.set(position);
            fragment.velocity.set(velocity);
            fragment.omega.set(omega);
            fragment.age = age;
            fragment.recenter(parent);
            fragments.add(fragment);
            remaining &= ~group;
        }
        configure(subset(kept));
        recenter(parent);
        return true;
    }

    private List<Part> subset(long mask) {
        List<Part> group = new ArrayList<>(Long.bitCount(mask));
        while (mask != 0) {
            group.add(parts.get(Long.numberOfTrailingZeros(mask)));
            mask &= mask - 1;
        }
        return group;
    }

    private void recenter(Vector3d parent) {
        rotation.transform(original.sub(parent, scratch));
        position.add(scratch);
        velocity.add(omega.cross(scratch, momentum));
        rest = 0;
        supported = false;
        orient();
    }
}
