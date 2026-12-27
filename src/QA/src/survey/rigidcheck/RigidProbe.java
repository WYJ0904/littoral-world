package dynamics;

import dynamics.rigid.RigidBody;
import net.minecraft.server.level.ServerLevel;

/** QA-only, package-level observation. No mutation or simulation entry point. */
public final class RigidProbe {
    public static Iterable<RigidBody> bodies(ServerLevel world) { return Dynamics.bodies(world); }
    public static int tickBlocks() { return Budget.limits.tickBodies(); }
    public static int tickReads() { return Budget.limits.tickScans(); }
    public static int eventBlocks() { return Budget.limits.eventBodies(); }
    public static int eventReads() { return Budget.limits.eventScans(); }
    public static int blastsPerTick() { return Budget.limits.blasts(); }
}
