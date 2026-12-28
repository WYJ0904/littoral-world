import com.mojang.blaze3d.pipeline.GlslCompiler;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.renderpearl.api.device.*;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.backend.opengl.GlConst;
import com.mojang.renderpearl.frontend.shaders.PipelineValidator;
import com.mojang.renderpearl.frontend.shaders.SPIRVModule;
import java.io.UncheckedIOException;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;
import tempest.hydroview.FloodRaster;
import tempest.WeatherView;

// Offline shaderc pass. No context, game or world is created.
public final class ShaderCheck implements ShaderSource {
    private final Map<Identifier,CachedIncludeSource> includes=new HashMap<>();
    private static final Path path=Path.of("../../src/World/resources/assets/tempest/shaders");
    public String getShader(Identifier id,ShaderType type){
        String file=id.getPath()+(type==ShaderType.VERTEX?".vsh":".fsh");
        try{
            if(id.getNamespace().equals("minecraft"))return minecraft(file);
            return Files.readString(path.resolve(file));
        }
        catch(IOException e){throw new UncheckedIOException(e);}
    }
    private static String minecraft(String path)throws IOException{
        try(var in=ShaderCheck.class.getResourceAsStream("/assets/minecraft/shaders/"+path)){
            return new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    public CachedIncludeSource getInclude(Identifier id){return includes.get(id);}
    public void close(){includes.values().forEach(CachedIncludeSource::close);}
    private void validate(DeviceInfo info)throws Exception{
        var method=FloodRaster.class.getDeclaredMethod("pipeline");
        method.setAccessible(true);
        var pipe=(RenderPipeline)method.invoke(null);
        var weather=WeatherView.class.getDeclaredMethod("pipeline",String.class,boolean.class);
        weather.setAccessible(true);
        int[] checked={0};
        var device=(GpuDevice)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{GpuDevice.class},
            (self,op,args)->switch(op.getName()){
                case "getDeviceInfo"->info;
                case "createSpvModule"->new SPIRVModule((String)args[0],(ByteBuffer)args[1],(ShaderType)args[2],(String)args[3]);
                case "compilePipeline"->{
                    var ci=(CompiledRenderPipeline.CreateInfo)args[0];
                    PipelineValidator.validatePipelineCreateInfo(info,ci);
                    int attrs=ci.name().endsWith("flood")?5:0;
                    int uniforms=ci.name().endsWith("flood")?3:ci.name().endsWith("resolve")?4:2;
                    if(ci.attribBindings().size()!=attrs||ci.uniforms().size()!=uniforms)
                        throw new AssertionError("Incorrect pipeline bindings "+ci);
                    for(var binding:ci.attribBindings()){
                        var type=binding.format();
                        GlConst.toGlType(type);
                        GlConst.glFormatChannelCount(GlConst.toGlExternalId(type));
                        GlConst.isFormatNormalized(type);
                    }
                    checked[0]++;
                    yield CompiledRenderPipeline.Pending.NULL;
                }
                default->throw new AssertionError(op);
            });
        try(var builder=new PipelineBuilder(device)){
            builder.compilePipeline(pipe,RenderPassLayouts.COLOR_DEPTH.subpass(0),this);
            for(String shader:List.of("volume","resolve")){
                var candidate=(RenderPipeline)weather.invoke(null,shader,shader.equals("resolve"));
                builder.compilePipeline(candidate,RenderPassLayouts.COLOR_ONLY.subpass(0),this);
            }
            if(checked[0]!=3)throw new AssertionError("Pipeline creation failed");
            System.out.println("PASS 3 RenderPearl pipelines, reflection, vertex and uniform bindings, OpenGL formats, zeroToOne="+info.isZZeroToOne());
        }
    }
    public static void main(String[] args)throws Exception{
        try(var src=new ShaderCheck();var compiler=new GlslCompiler()){
            for(String file:List.of("common.glsl","atmosphere.glsl")){
                var id=Identifier.fromNamespaceAndPath("tempest",file);
                src.includes.put(id,CachedIncludeSource.create(id,Files.readString(path.resolve("include/"+file))));
            }
            var fullscreen=Identifier.fromNamespaceAndPath("minecraft","fullscreen_triangle.glsl");
            src.includes.put(fullscreen,CachedIncludeSource.create(fullscreen,minecraft("include/fullscreen_triangle.glsl")));
            for(boolean zero:new boolean[]{true,false}){
                var info=new DeviceInfo("offline","test","none",zero,"offline",0,null,
                        new DeviceFeatures(false,false,false,false,false,false,false,false,false),
                        Set.of(),new HintsAndWorkarounds(false,false,false,false),null);
                for(String file:List.of("flood.vsh","flood.fsh","volume.fsh","resolve.fsh")){
                    String code=Files.readString(path.resolve("core/"+file));
                    ShaderType type=file.endsWith(".vsh")?ShaderType.VERTEX:ShaderType.FRAGMENT;
                    ByteBuffer bin=compiler.compileToSpv(file,code,type,ShaderDefines.EMPTY,src,info);
                    if(bin.remaining()<20||bin.getInt(0)!=0x07230203)throw new AssertionError("Invalid SPIR-V");
                    PipelineValidator.validateSPIRV(file,bin,type);
                    System.out.println("PASS zeroToOne="+zero+" "+file+" bytes="+bin.remaining());
                }
                src.validate(info);
            }
        }
    }
}
