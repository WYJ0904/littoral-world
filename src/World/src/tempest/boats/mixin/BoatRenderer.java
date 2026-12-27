package tempest.boats.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.AbstractBoatRenderer;
import net.minecraft.client.renderer.entity.state.BoatRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tempest.boats.Swell;

@Mixin(AbstractBoatRenderer.class)
abstract class BoatRenderer {
    @Inject(method="extractRenderState(Lnet/minecraft/world/entity/vehicle/boat/AbstractBoat;Lnet/minecraft/client/renderer/entity/state/BoatRenderState;F)V",
        at=@At("TAIL"))
    private void littoral$extract(AbstractBoat boat, BoatRenderState state, float f, CallbackInfo ci) {
        var a = ((Swell.View)boat).littoral$previous();
        var b = Swell.observe(boat);
        ((Swell.Pose)(Object)state).littoral$setAngles((float)(a.pitch()+f*(b.pitch()-a.pitch())),
                                                     (float)(a.roll()+f*(b.roll()-a.roll())));
    }

    @Inject(method="submit(Lnet/minecraft/client/renderer/entity/state/BoatRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at=@At(value="INVOKE", target="Lcom/mojang/blaze3d/vertex/PoseStack;rotateDegrees(Lcom/mojang/math/Axis;F)V",
               ordinal=0, shift=At.Shift.AFTER))
    private void littoral$tilt(BoatRenderState state, PoseStack pose, SubmitNodeCollector collector,
                               CameraRenderState camera, CallbackInfo ci) {
        var angles = (Swell.Pose)(Object)state;
        if (angles.littoral$pitch()!=0) pose.rotateDegrees(Axis.XP,angles.littoral$pitch());
        if (angles.littoral$roll()!=0) pose.rotateDegrees(Axis.ZP,angles.littoral$roll());
    }
}
