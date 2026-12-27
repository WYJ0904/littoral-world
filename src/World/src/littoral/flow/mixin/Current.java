package littoral.flow.mixin;

import littoral.flow.Flow;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityFluidInteraction.class)
abstract class Current {
    @Unique private int littoral$samples;
    @Unique private double littoral$gain;

    @Inject(method="update", at=@At("HEAD"))
    private void littoral$begin(Entity entity, boolean skip, CallbackInfoReturnable<Boolean> ci) {
        littoral$samples = 0;
        littoral$gain = 0;
    }

    @Redirect(method="update", at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/material/FluidState;getFlow(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 littoral$flow(FluidState fluid, BlockGetter view, BlockPos pos, Entity entity, boolean skip) {
        var vanilla = fluid.getFlow(view, pos);
        var adjusted = Flow.current(entity, pos, fluid, vanilla);
        if (!(entity instanceof Player) && adjusted != vanilla && adjusted != Vec3.ZERO) {
            littoral$gain += adjusted.horizontalDistance();
            littoral$samples++;
        }
        return adjusted;
    }

    // Vanilla normalizes the accumulated current for non-players. Restore its speed on that
    // existing horizontal impulse, after fluid-specific scaling. Never double-push the entity.
    @ModifyArg(method="applyCurrentsTo", at=@At(value="INVOKE",
        target="Lnet/minecraft/world/entity/Entity;addDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"), index=0)
    private Vec3 littoral$momentum(Vec3 impulse) {
        if (littoral$samples == 0 || impulse.y != 0) return impulse;
        double gain = littoral$gain / littoral$samples;
        return new Vec3(impulse.x * gain, impulse.y, impulse.z * gain);
    }
}
