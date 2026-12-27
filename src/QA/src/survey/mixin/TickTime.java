package survey.mixin;

import java.util.function.BooleanSupplier;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import survey.Telemetry;

/** Real wall time around the integrated server override, excluding inter-tick sleep. */
@Mixin(IntegratedServer.class)
abstract class TickTime {
    @Inject(method="tickServer(Ljava/util/function/BooleanSupplier;)V", at=@At("HEAD"))
    private void survey$beginTick(BooleanSupplier hasTime, CallbackInfo ci) {
        Telemetry.tickHead();
    }

    @Inject(method="tickServer(Ljava/util/function/BooleanSupplier;)V", at=@At("RETURN"))
    private void survey$finishTick(BooleanSupplier hasTime, CallbackInfo ci) {
        Telemetry.tickReturn((IntegratedServer)(Object)this);
    }
}
