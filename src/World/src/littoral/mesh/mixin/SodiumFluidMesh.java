package littoral.mesh.mixin;

import littoral.Config;
import littoral.mesh.FluidPatch;
import net.caffeinemc.mods.sodium.client.model.color.ColorProvider;
import net.caffeinemc.mods.sodium.client.model.light.data.QuadLightData;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.DefaultFluidRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.Material;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.TranslucentGeometryCollector;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep Sodium's exposure tests and Iris' vertex writer on both sides of every new quad. */
@Mixin(value = DefaultFluidRenderer.class, remap = false)
abstract class SodiumFluidMesh {
    @Shadow @Final private int[] quadColors;
    @Shadow @Final private float[] brightness;
    @Shadow @Final private QuadLightData quadLightData;

    @Shadow private void writeQuad(ChunkModelBuilder builder, TranslucentGeometryCollector collector,
                                   Material material, BlockPos offset, ModelQuadView quad,
                                   ModelQuadFacing facing, boolean flipped) {
        throw new AssertionError();
    }

    @Unique private final FluidPatch littoral$patch = new FluidPatch();

    @Inject(method = "render", at = @At("HEAD"))
    private void littoral$beginFluid(CallbackInfo ci) {
        littoral$patch.reset();
    }

    // Sodium 0.9.4 has three forward writes and an optional reverse write after each.
    @Redirect(method = "render", require = 6, allow = 6, at = @At(value = "INVOKE", target =
        "Lnet/caffeinemc/mods/sodium/client/render/chunk/compile/pipeline/DefaultFluidRenderer;writeQuad(" +
        "Lnet/caffeinemc/mods/sodium/client/render/chunk/compile/buffers/ChunkModelBuilder;" +
        "Lnet/caffeinemc/mods/sodium/client/render/chunk/translucent_sorting/TranslucentGeometryCollector;" +
        "Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/material/Material;" +
        "Lnet/minecraft/core/BlockPos;Lnet/caffeinemc/mods/sodium/client/model/quad/ModelQuadView;" +
        "Lnet/caffeinemc/mods/sodium/client/model/quad/properties/ModelQuadFacing;Z)V"))
    private void littoral$writeFluid(DefaultFluidRenderer renderer, ChunkModelBuilder builder,
            TranslucentGeometryCollector collector, Material material, BlockPos offset,
            ModelQuadView quad, ModelQuadFacing facing, boolean flipped,
            LevelSlice level, BlockState block, FluidState fluid, BlockPos pos, BlockPos origin,
            TranslucentGeometryCollector sorter, ChunkModelBuilder buffer, Material layer,
            ColorProvider<FluidState> colors, FluidModel model) {
        FluidPatch patch = littoral$patch;
        if (!flipped) {
            patch.prepare(Config.current().fluids(), level, block, fluid, pos, quad, facing,
                          quadColors, brightness, quadLightData.lm);
        }
        if (patch.size() == 0) {
            writeQuad(builder, collector, material, offset, quad, facing, flipped);
            return;
        }
        for (int i = 0; i < patch.size(); i++) {
            ModelQuadView sub = patch.quad(i, quadColors, brightness, quadLightData.lm);
            writeQuad(builder, collector, material, offset, sub, ModelQuadFacing.UNASSIGNED, flipped);
        }
        patch.restore(quadColors, brightness, quadLightData.lm);
    }
}
