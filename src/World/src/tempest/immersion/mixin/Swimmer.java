package tempest.immersion.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tempest.immersion.Immersion;

@Mixin(Entity.class)
abstract class Swimmer {
    @Shadow @Final protected EntityFluidInteraction fluidInteraction;

    // Fast falls can cross the entire pool between two baseTicks. Feed the actual landing
    // cell to the same fall multiplier as a vanilla block fluid before damage is checked.
    @Inject(method="updateFallDistanceAndCheckFallDamage",at=@At("HEAD"))
    private void littoral$land(double dy, boolean ground, BlockState state, BlockPos pos, CallbackInfo ci) {
        Entity e=(Entity)(Object)this;
        if (dy<0 && (ground || e.fallDistance>1) && Immersion.contact(e)!=null)
            fluidInteraction.visitedFluidDuringMovement(Fluids.WATER);
    }

    @Redirect(method="updateSwimming",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
    private FluidState littoral$swim(Level level, BlockPos feet) {
        return Immersion.swimFluid(level,feet,(Entity)(Object)this,0.);
    }

    @Redirect(method="doWaterSplashEffect",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/material/FluidState;getHeight(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"))
    private float littoral$splash(FluidState real, BlockGetter world, BlockPos pos) {
        if (world instanceof Level level) {
            var entity=(Entity)(Object)this;
            var c=Immersion.column(level,entity.getX(),entity.getZ());
            if (c!=null && Math.floor(Math.nextDown(c.surface()))==pos.getY())
                return (float)(c.surface()-pos.getY());
        }
        return real.getHeight(world,pos);
    }
}
