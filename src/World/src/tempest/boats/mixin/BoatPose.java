package tempest.boats.mixin;

import net.minecraft.client.renderer.entity.state.BoatRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import tempest.boats.Swell;

@Mixin(BoatRenderState.class)
abstract class BoatPose implements Swell.Pose {
    @Unique private float littoral$p, littoral$r;
    @Override public void littoral$setAngles(float pitch, float roll) { littoral$p=pitch; littoral$r=roll; }
    @Override public float littoral$pitch() { return littoral$p; }
    @Override public float littoral$roll() { return littoral$r; }
}
