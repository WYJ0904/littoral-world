package tempest.mixin;

import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.shaderpack.properties.PackDirectives;
import net.irisshaders.iris.uniforms.CommonUniforms;
import net.irisshaders.iris.uniforms.FrameUpdateNotifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tempest.WeatherView;

/** Iris 1.12.5. Supply render inputs without changing the server's global rain or day cycle. */
@Mixin(value=CommonUniforms.class,remap=false)
abstract class LittoralSky {
    @Inject(method="generalCommonUniforms",at=@At("TAIL"))
    private static void lw$atmosphere(UniformHolder holder,FrameUpdateNotifier notifier,PackDirectives pack,CallbackInfo ci){
        holder.uniform4f(UniformUpdateFrequency.PER_FRAME,"lwStorm",WeatherView::lighting);
        holder.uniform4f(UniformUpdateFrequency.PER_FRAME,"lwCell",WeatherView::cell);
        holder.uniform4f(UniformUpdateFrequency.PER_FRAME,"lwSea",WeatherView::sea);
    }
}

