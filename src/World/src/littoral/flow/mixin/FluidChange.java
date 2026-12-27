package littoral.flow.mixin;

import littoral.flow.Flow;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
abstract class FluidChange {
    // Level.setBlock calls this after installing the actual state, even for updates without
    // a client notification. Observe it without changing POI, block or neighbour processing.
    @Inject(method="updatePOIOnBlockStateChange", at=@At("HEAD"))
    private void littoral$changed(BlockPos pos, BlockState before, BlockState after, CallbackInfo ci) {
        Flow.changed((ServerLevel)(Object)this, pos, before, after);
        tempest.Tempest.terrainChanged((ServerLevel)(Object)this,pos,before,after);
    }
}
