package dynamics.visual.mixin;

import dynamics.visual.RigidView;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShadowRenderer.class, remap = false)
abstract class RigidShadows {
    @Inject(method = "extractVisibleEntities", at = @At("RETURN"), require = 0)
    private void littoral$rigidCasters(Camera camera, Frustum frustum, DeltaTracker delta,
                                      LevelRenderState shadow, CallbackInfo ci) {
        RigidView.addShadows(frustum, shadow);
    }
}
