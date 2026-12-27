package tempest.immersion.mixin;

import java.util.List;
import littoral.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.material.FluidIds;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tempest.FloatSafety;
import tempest.immersion.Immersion;

@Mixin(EntityFluidInteraction.class)
abstract class FloodContact {
    @Shadow @Final private List<?> fluidTrackers;
    @Unique private int littoral$carriedTick = Integer.MIN_VALUE;

    // Include early returns for sections containing no block fluids. Vanilla clears this
    // same tracker on its next update, including on the first dry or unloaded tick.
    @Inject(method="update",at=@At("RETURN"),cancellable=true)
    private void littoral$wet(Entity e, boolean skip, CallbackInfoReturnable<Boolean> ci) {
        var c = Immersion.contact(e);
        if (c==null) return;
        double nativeDepth = 0;
        double depth = c.surface()-e.getY();
        boolean eyes = Immersion.contains(c,e.getEyeY());
        var interaction = (EntityFluidInteraction)(Object)this;
        interaction.visitedFluidDuringMovement(Fluids.WATER);
        for (Object entry : fluidTrackers) {
            WaterTracker tracker = (WaterTracker)entry;
            if (!tracker.littoral$fluid().is(FluidIds.WATER)) continue;
            nativeDepth=tracker.littoral$waterDepth();
            if (depth>nativeDepth) {
                tracker.littoral$height(depth);
                tracker.littoral$pos(BlockPos.containing(e.getX(),Math.nextDown(c.surface()),e.getZ()));
            }
            if (eyes) tracker.littoral$eyes(true);
            break;
        }
        ci.setReturnValue(true);
        if (!e.level().isClientSide()) {
            if (e.isOnFire()) e.extinguishFire();
            FloatSafety.held(e);
        }
        // Items refresh their tracker again after movement. Piloted entities are driven
        // locally. Native water has its own current and hulls have their own integrator.
        if (skip || nativeDepth>0 || e instanceof AbstractBoat || e.isPassenger()
                || e.isNoGravity() || !e.isLocalInstanceAuthoritative()
                || littoral$carriedTick==e.tickCount) return;
        littoral$carriedTick=e.tickCount;
        Immersion.carry(e,c,Config.current().difficulty());
    }
}
