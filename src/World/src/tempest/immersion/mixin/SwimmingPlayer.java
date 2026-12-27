package tempest.immersion.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import tempest.immersion.Immersion;

@Mixin(Player.class)
abstract class SwimmingPlayer {
    @Redirect(method="travel",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
    private FluidState littoral$swimUp(Level level, BlockPos ahead) {
        return Immersion.swimFluid(level,ahead,(Player)(Object)this,.9);
    }
}
