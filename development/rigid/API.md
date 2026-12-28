# LW3 rigid-body kernel

Package `dynamics.rigid` uses JOML double precision. One solver per server world,
called exactly once per game tick with a stable list. The solver mutates those
bodies in place and returns additional bodies from fractures. The caller owns
block states and IDs, world reads, placement, networking, and saves.

```java
RigidSolver solver = new RigidSolver();
List<RigidBody> fragments = solver.step(activeBodies, (x, y, z, out) -> {
    // World-space AABBs of the collision shape owned by block x,y,z.
    // The callback is synchronous and is called at most once per cell per tick.
    // No boxes for empty space. Do not create or force-load chunks.
    out.box(minX, minY, minZ, maxX, maxY, maxZ, friction, restitution);
});
activeBodies.addAll(fragments);
```

Public API

```java
public final class RigidSolver {
    public interface World { void boxes(int x, int y, int z, Sink out); }
    public interface Sink { void box(double minX, double minY, double minZ,
        double maxX, double maxY, double maxZ, double friction, double restitution); }
    public List<RigidBody> step(List<RigidBody> bodies, World world);
    public int substeps();
    public int contacts();
    public int narrowPairs();
    public int worldReads();
    public int refinements();
    public int sweepFallbacks();
}
public final class RigidBody {
    public record Part(long key, int x, int y, int z, double mass, double friction,
        double restitution, double cohesion) {}
    public RigidBody(List<Part> parts);
    public List<Part> parts();
    public Vector3d center(Part p);
    public Vector3d center(Part p, Vector3d dest);
    public boolean overlaps(int x, int y, int z, double tolerance);
    public Vector3dc position();
    public Vector3dc velocity();
    public Vector3dc angularVelocity();
    public Quaterniondc rotation();
    public double mass();
    public double radius();
    public double impact();
    public boolean grounded();
    public boolean sleeping();
    public int age();
    public int restTicks();
    public void restore(Vector3dc position, Quaterniondc rotation, Vector3dc velocity,
        Vector3dc angularVelocity, int age, int restTicks);
    public void impulse(double jx, double jy, double jz, double worldX, double worldY, double worldZ);
    public void force(double fx, double fy, double fz, double worldX, double worldY, double worldZ);
}
```

Original block coordinates are integral corner coordinates. Every part is a unit
cube with initial center (x+.5,y+.5,z+.5). Parts use face connections. Give each
one a unique persistent key. Save the original part list in order, all four pose
and velocity values, age and restTicks. Read-only views are live. Copy them
before passing a snapshot to another thread. `position()` is the mass center,
`rotation()` starts at identity and transforms local coordinates into world
coordinates. Use XYZW, world-space angular velocity and right-handed axes.

Lengths are in blocks, time in ticks, angular velocity in radians/tick, gravity
is -0.04 blocks/tick². A force is applied for one tick at a world-space point.
An impulse at the mass center does not induce torque. Suggested mass values
are wood 1, stone 2.5 and iron 7.8. Suggested cohesion values in blocks/tick
are glass 0.25, wood 0.8, stone 1.2 and iron 2.5. Friction is in [0,2],
restitution in [0,1]. Use 4–16 parts per group, maximum 64. Suggested
launch speed ≤6 blocks/tick. Numerical safety limits are 8 at the center
and 4 at the rotating outer radius.

Read `impact()` for peak normal approach speed during the current tick.
Only consider placement after `grounded() && sleeping()` following a step
with current world collision shapes. A restored body must be stepped before
placement. Never use age as a placement timer. A broken body retains the
component containing its first part. Returned fragments contain all remaining
keys once each, with the same world pose and rigid point velocity at fracture.

Before placing a full block at integer coordinates, call
`other.overlaps(x,y,z,.003)` for other active bodies. This checks COM range
and per-part AABBs, then the three body and nine edge axes. Contact within
the tolerance is allowed. A part is an obstruction only when every SAT
projection penetrates by more than the tolerance in blocks.
