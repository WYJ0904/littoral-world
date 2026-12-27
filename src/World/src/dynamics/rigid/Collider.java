package dynamics.rigid;

import org.joml.Vector3d;

/** One moving cube or one world collision box. Moving cubes share their parent frame. */
final class Collider {
    private static final Vector3d[] WORLD = {
        new Vector3d(1,0,0), new Vector3d(0,1,0), new Vector3d(0,0,1)
    };
    final RigidBody body;
    final RigidBody.Part part;
    final Vector3d center = new Vector3d(), half = new Vector3d(.5);
    final Vector3d[] axes;
    final Vector3d extent, load, start;
    double friction, restitution;
    long bonds;
    int gx, gy, gz;
    Collider next;

    Collider(RigidBody body, RigidBody.Part part) {
        this.body = body;
        this.part = part;
        axes = body == null ? WORLD : body.axes;
        extent = body == null ? half : body.extent;
        start = body == null ? center : new Vector3d();
        load = body == null ? null : new Vector3d();
        if (part != null) {
            friction = part.friction();
            restitution = part.restitution();
        }
    }
}
