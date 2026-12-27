package dynamics.mixin;

import dynamics.BlastTransfer;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerExplosion.class)
abstract class Blast {
    @Unique private BlastTransfer dynamics$transfer;

    // The server has already applied its damage calculator and shuffled the approved
    // positions. Do not edit this list. Vanilla reuses it for fire and event size.
    @Inject(method = "interactWithBlocks", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/util/Util;shuffle(Ljava/util/List;Lnet/minecraft/util/RandomSource;)V",
        shift = At.Shift.AFTER))
    private void dynamics$prepare(List<BlockPos> blocks, CallbackInfo ci) {
        dynamics$transfer = BlastTransfer.begin((ServerExplosion)(Object)this, blocks);
    }

    @Redirect(method = "interactWithBlocks", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/block/state/BlockState;onExplosionHit(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/Explosion;Ljava/util/function/BiConsumer;)V"))
    private void dynamics$hit(BlockState state, ServerLevel level, BlockPos pos, Explosion blast,
                              BiConsumer<ItemStack, BlockPos> drops) {
        if (dynamics$transfer == null) state.onExplosionHit(level, pos, blast, drops);
        else dynamics$transfer.hit(state, pos, blast, drops);
    }

    @Inject(method = "interactWithBlocks", at = @At("RETURN"))
    private void dynamics$finish(List<BlockPos> blocks, CallbackInfo ci) {
        if (dynamics$transfer != null) dynamics$transfer.finish();
        dynamics$transfer = null;
    }
}
