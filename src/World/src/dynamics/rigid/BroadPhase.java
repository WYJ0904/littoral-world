package dynamics.rigid;

import java.util.Arrays;
import java.util.List;
import org.joml.Vector3d;

/** Dynamic spatial hash rebuilt per substep, world voxel cache rebuilt per tick. */
final class BroadPhase implements RigidSolver.Sink {
    private final NarrowPhase narrow;
    private final RigidSolver solver;
    private Collider[] moving = new Collider[256];
    private int[] buckets = new int[1024];
    private Voxel[] voxels = new Voxel[1024];
    private Collider[] boxes = new Collider[256];
    private Collider[] local = new Collider[32];
    private final Window[] windows = new Window[512];
    private int activeWindows;
    private Voxel current;
    private RigidSolver.World world;
    private int boxCount;
    int reads;

    private static final class Voxel {
        int x, y, z, next;
        Collider head;
    }

    // Within a tick lookup() has immutable results, including empty voxels.
    // The bounds and the moving-cell index select a list in original XYZ order.
    private static final class Window {
        int x0, y0, z0, x1, y1, z1, count = -1;
        final Collider[] heads = new Collider[4 * 4 * 4];
    }

    BroadPhase(RigidSolver solver) {
        this.solver = solver;
        narrow = new NarrowPhase(solver);
    }

    void begin(RigidSolver.World world, int count) {
        this.world = world;
        while (moving.length < count * 4) moving = new Collider[moving.length * 2];
        activeWindows = Math.min(count, windows.length);
        for (int i = 0; i < activeWindows; ++i)
            if (windows[i] == null) windows[i] = new Window();
        Arrays.fill(buckets, 0);
        boxCount = reads = 0;
    }

    void end(List<RigidBody> bodies) {
        world = null;
        current = null;
        for (int i = 0; i < activeWindows; ++i) {
            windows[i].count = -1;
            Arrays.fill(windows[i].heads, null);
        }
        Arrays.fill(moving, null);
        for (RigidBody body : bodies)
            for (Collider cell : body.cells) cell.next = null;
    }

    void detect(List<RigidBody> bodies) {
        Arrays.fill(moving, null);
        int index = 0;
        for (RigidBody body : bodies) {
            for (Collider cell : body.cells) {
                body.center(cell.part, cell.center);
                worldPairs(cell, index < activeWindows ? windows[index] : null);
                ++index;
                dynamicPairs(cell);
            }
        }
    }

    private static int hash(int x, int y, int z) {
        int h = x * 73856093 ^ y * 19349663 ^ z * 83492791;
        return h ^ (h >>> 16);
    }

    private void dynamicPairs(Collider c) {
        Vector3d p = c.center, h = c.extent;
        // Any rotated unit cube projects to at most sqrt(3)/2 on an axis.
        double pad = .867 + (solver.swept ? 2 * RigidSolver.MAX_TRAVEL : 0);
        int x1 = (int)Math.floor((p.x + h.x + pad)*.5);
        int y1 = (int)Math.floor((p.y + h.y + pad)*.5);
        int z1 = (int)Math.floor((p.z + h.z + pad)*.5);
        for (int x = (int)Math.floor((p.x - h.x - pad)*.5); x <= x1; ++x)
            for (int y = (int)Math.floor((p.y - h.y - pad)*.5); y <= y1; ++y)
                for (int z = (int)Math.floor((p.z - h.z - pad)*.5); z <= z1; ++z) {
                    int slot = hash(x,y,z) & (moving.length - 1);
                    for (Collider other = moving[slot]; other != null; other = other.next)
                        if (other.body != c.body && other.gx == x && other.gy == y && other.gz == z)
                            narrow.collide(c, other);
                }
        c.gx = (int)Math.floor(p.x * .5);
        c.gy = (int)Math.floor(p.y * .5);
        c.gz = (int)Math.floor(p.z * .5);
        int slot = hash(c.gx, c.gy, c.gz) & (moving.length - 1);
        c.next = moving[slot];
        moving[slot] = c;
    }

    private void worldPairs(Collider c, Window window) {
        Vector3d p = c.center, h = c.extent;
        Vector3d p0 = solver.swept ? c.start : p;
        Vector3d h0 = solver.swept ? c.body.startExtent : h;
        double xlo = Math.min(p.x-h.x, p0.x-h0.x) - NarrowPhase.SKIN;
        double ylo = Math.min(p.y-h.y, p0.y-h0.y) - NarrowPhase.SKIN;
        double support = Math.min(p.y-h.y, p0.y-h0.y) - c.body.supportRange;
        double zlo = Math.min(p.z-h.z, p0.z-h0.z) - NarrowPhase.SKIN;
        double xhi = Math.max(p.x+h.x, p0.x+h0.x) + NarrowPhase.SKIN;
        double yhi = Math.max(p.y+h.y, p0.y+h0.y) + NarrowPhase.SKIN;
        double zhi = Math.max(p.z+h.z, p0.z+h0.z) + NarrowPhase.SKIN;
        // Vanilla collision boxes can project outside the owning cell, e.g.
        // a wall or fence extends half a block above its voxel.
        int x1 = (int)Math.floor(xhi+.5), y1 = (int)Math.floor(yhi+.5), z1 = (int)Math.floor(zhi+.5);
        int x0 = (int)Math.floor(xlo-.5), y0 = (int)Math.floor(ylo-.5), z0 = (int)Math.floor(zlo-.5);
        int count = 0;
        if (window != null && window.count >= 0 && window.x0 == x0 && window.y0 == y0 && window.z0 == z0 &&
                window.x1 == x1 && window.y1 == y1 && window.z1 == z1) {
            for (int i = 0; i < window.count; ++i)
                count = collect(window.heads[i], count, xlo, support, zlo, xhi, yhi, zhi);
        } else {
            // Larger ranges and cells beyond the cache budget use the full scan.
            if (window != null && (x1-x0 >= 4 || y1-y0 >= 4 || z1-z0 >= 4)) window = null;
            if (window != null) {
                window.x0 = x0; window.y0 = y0; window.z0 = z0;
                window.x1 = x1; window.y1 = y1; window.z1 = z1;
                window.count = 0;
            }
            for (int x = x0; x <= x1; ++x)
                for (int y = y0; y <= y1; ++y)
                    for (int z = z0; z <= z1; ++z) {
                        Collider head = lookup(x,y,z);
                        if (head == null) continue;
                        if (window != null) window.heads[window.count++] = head;
                        count = collect(head, count, xlo, support, zlo, xhi, yhi, zhi);
                    }
        }
        // Remove face and edge seams only when the union is exactly a box.
        // Different materials, holes and stair profiles remain distinct.
        if (count > 1 && count <= 64) {
            for (int axis = 2; axis >= 0; --axis) {
                for (int i = 0; i < count; ++i)
                    for (int j = i+1; j < count;) {
                        if (join(local[i],local[j],axis)) {
                            Collider unused = local[j];
                            local[j] = local[--count];
                            local[count] = unused;
                            j = i+1;
                        } else ++j;
                    }
            }
        }
        for (int i = 0; i < count; ++i) narrow.collide(c,local[i]);
    }

    /** Always retest exact swept bounds and rebuild merged boxes for the new pose. */
    private int collect(Collider head, int count, double xlo, double ylo, double zlo,
                        double xhi, double yhi, double zhi) {
        for (Collider box = head; box != null; box = box.next) {
            Vector3d q = box.center, r = box.half;
            if (q.x+r.x < xlo || q.y+r.y < ylo || q.z+r.z < zlo ||
                q.x-r.x > xhi || q.y-r.y > yhi || q.z-r.z > zhi) continue;
            if (count == local.length) local = Arrays.copyOf(local, count*2);
            if (local[count] == null) local[count] = new Collider(null, null);
            Collider copy = local[count++];
            copy.center.set(q);
            copy.half.set(r);
            copy.friction = box.friction;
            copy.restitution = box.restitution;
        }
        return count;
    }

    private static boolean join(Collider a, Collider b, int axis) {
        if (a.friction != b.friction || a.restitution != b.restitution) return false;
        for (int i = 0; i < 3; ++i) {
            if (i != axis && (a.center.get(i) != b.center.get(i) || a.half.get(i) != b.half.get(i)))
                return false;
        }
        double distance = b.center.get(axis)-a.center.get(axis);
        double length = a.half.get(axis)+b.half.get(axis);
        if (Math.abs(distance) != length) return false;
        a.center.setComponent(axis, a.center.get(axis)+Math.copySign(b.half.get(axis),distance));
        a.half.setComponent(axis,length);
        return true;
    }

    /** Do not resolve against an interior face between neighboring solids.
     * Sample just across the face, inset from its tangential edges. */
    boolean internalFace(Collider box, Vector3d n, Vector3d point) {
        int i = Math.abs(n.x) > .999 ? 0 : Math.abs(n.y) > .999 ? 1 : Math.abs(n.z) > .999 ? 2 : -1;
        if (i < 0) return false;
        double x = sample(box, point, n, 0, i);
        double y = sample(box, point, n, 1, i);
        double z = sample(box, point, n, 2, i);
        Collider adjacent = lookup((int)Math.floor(x), (int)Math.floor(y), (int)Math.floor(z));
        for (; adjacent != null; adjacent = adjacent.next) {
            if (adjacent != box && Math.abs(adjacent.center.x-x) <= adjacent.half.x &&
                Math.abs(adjacent.center.y-y) <= adjacent.half.y &&
                Math.abs(adjacent.center.z-z) <= adjacent.half.z) return true;
        }
        return false;
    }

    private static double sample(Collider box, Vector3d point, Vector3d n, int i, int face) {
        double mid = box.center.get(i), half = box.half.get(i);
        if (i == face) return mid + Math.copySign(half + 1e-6, n.get(i));
        double inner = Math.max(0, half - 1e-6);
        return Math.clamp(point.get(i), mid-inner, mid+inner);
    }

    private Collider lookup(int x, int y, int z) {
        int slot = hash(x,y,z) & (buckets.length - 1);
        for (int i = buckets[slot]; i != 0;) {
            Voxel voxel = voxels[i-1];
            if (voxel.x == x && voxel.y == y && voxel.z == z) return voxel.head;
            i = voxel.next;
        }
        if (reads == voxels.length) {
            voxels = Arrays.copyOf(voxels, reads * 2);
            buckets = new int[voxels.length];
            for (int i = 0; i < reads; ++i) {
                Voxel v = voxels[i];
                int index = hash(v.x, v.y, v.z) & (buckets.length - 1);
                v.next = buckets[index];
                buckets[index] = i+1;
            }
            slot = hash(x,y,z) & (buckets.length - 1);
        }
        if (voxels[reads] == null) voxels[reads] = new Voxel();
        current = voxels[reads];
        current.x = x;
        current.y = y;
        current.z = z;
        current.next = buckets[slot];
        buckets[slot] = ++reads;
        current.head = null;
        world.boxes(x,y,z,this);
        return current.head;
    }

    @Override public void box(double x0, double y0, double z0, double x1, double y1, double z1,
                              double friction, double restitution) {
        if (!(x0 < x1 && y0 < y1 && z0 < z1)) return;
        if (boxCount == boxes.length) boxes = Arrays.copyOf(boxes, boxCount * 2);
        if (boxes[boxCount] == null) boxes[boxCount] = new Collider(null, null);
        Collider box = boxes[boxCount++];
        box.center.set((x0+x1)*.5, (y0+y1)*.5, (z0+z1)*.5);
        box.half.set((x1-x0)*.5, (y1-y0)*.5, (z1-z0)*.5);
        box.friction = friction;
        box.restitution = restitution;
        box.next = current.head;
        current.head = box;
    }
}
