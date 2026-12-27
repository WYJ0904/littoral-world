package dynamics.mixin;

import dynamics.Dynamics;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
abstract class Placement {
    @Inject(method = "place", at = @At("RETURN"))
    private void dynamics$placed(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> result) {
        if (result.getReturnValue().consumesAction() && context.getPlayer() instanceof ServerPlayer
                && context.getLevel() instanceof ServerLevel level) {
            Dynamics.placed(level, context.getClickedPos(), ((BlockItem)(Object)this).getBlock());
        }
    }
}
