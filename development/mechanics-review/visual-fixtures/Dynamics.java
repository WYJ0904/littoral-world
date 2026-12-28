package dynamics;
import net.minecraft.world.phys.Vec3;
// Data containers only. No initialization, world or renderer.
public final class Dynamics {
    public record Pose(double x,double y,double z,double qx,double qy,double qz,double qw){}
    public record Sample(long key,Object state,Pose previous,Pose current,Vec3 localOffset){}
}
