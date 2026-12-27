package survey.mixin;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import survey.Lab;

@Mixin(Minecraft.class)
class Loop {
    @Inject(method="showWindow",at=@At("HEAD"),cancellable=true)
    private void survey$hide(CallbackInfo ci){ci.cancel();}
    @Inject(method="renderFrame",at=@At(value="INVOKE",target="Lcom/mojang/renderpearl/api/device/GpuSurface;present()V",shift=At.Shift.AFTER))
    private void survey$present(boolean render,CallbackInfo ci){survey.Telemetry.present();}
    @Inject(method="runTick",at=@At("RETURN"))
    private void survey$sample(boolean render,CallbackInfo ci){survey.Telemetry.frame();Lab.tick(Minecraft.getInstance());}
}

