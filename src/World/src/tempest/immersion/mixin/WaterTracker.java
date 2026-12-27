package tempest.immersion.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Access only the water entry created by vanilla's visitedFluidDuringMovement. */
@Mixin(targets="net.minecraft.world.entity.EntityFluidInteraction$Tracker")
public interface WaterTracker {
    @Accessor("fluidType") Holder<Fluid> littoral$fluid();
    @Accessor("height") double littoral$waterDepth();
    @Accessor("height") void littoral$height(double height);
    @Accessor("pos") void littoral$pos(BlockPos pos);
    @Accessor("eyesInside") void littoral$eyes(boolean eyes);
}
