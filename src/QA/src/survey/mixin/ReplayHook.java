package survey.mixin;

import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import survey.replay.RigidReplay;

/** QA only. The same world callback supplies both the simulation and its record. */
@Mixin(targets="dynamics.MotionWorld", remap=false)
abstract class ReplayHook {
    @Redirect(method="tick", at=@At(value="INVOKE",
        target="Ldynamics/rigid/RigidSolver;step(Ljava/util/List;Ldynamics/rigid/RigidSolver$World;)Ljava/util/List;"))
    private List<RigidBody> survey$replay(RigidSolver solver, List<RigidBody> bodies, RigidSolver.World world) {
        return RigidReplay.step(solver, bodies, world);
    }
}
