package tempest;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.particles.*;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import littoral.Config;
import com.mojang.blaze3d.pipeline.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.*;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import java.util.Random;
import tempest.hydroview.FloodRaster;

public final class WeatherView implements ClientModInitializer {
    private static final Random rng=new Random();
    private static volatile Storm storm;
    private static volatile Wind wind=Wind.DEFAULT;
    private static volatile long localWindHits,localFloodHits;
    private static volatile int age;
    private static volatile boolean sheltered,reduceFlash;
    private static float daylight=1,marine;
    private static RenderPipeline volume,resolve;
    private static TextureTarget sky,scene;
    private static MappableRingBuffer frame;
    private static final FloodRaster flood=new FloodRaster();
    private static volatile boolean weatherFailed,hydroFailed;
    private static final Vector4f tint=new Vector4f(), location=new Vector4f(), ocean=new Vector4f();
    /** Once a wet scene cannot be shown, neither side may apply unseen water in this process. */
    public static boolean hydroAvailable(){return !hydroFailed;}
    public static Storm localStorm(){
        var s=storm;
        return s!=null&&s.hydraulic()&&!hydroAvailable()?null:s;
    }
    public static int localAge(){return age;}
    public static String diagnostics(){
        return Tempest.diagnostics()+" localWindHits="+localWindHits+" localFloodHits="+localFloodHits+
                " gpuFailed="+(weatherFailed||hydroFailed)+" hydroFailed="+hydroFailed+
                " weatherFailed="+weatherFailed+flood.diagnostics();
    }

    public static Vector4f sea(){
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null)return ocean.set(.8f,.6f,0,0);
        var pos=mc.gameRenderer.mainCamera().position();
        return ocean.set(Tempest.sea(mc.level,pos.x,pos.z,mc.getDeltaTracker().getGameTimeDeltaPartialTick(false)));
    }

    // Iris requests these on the render thread even in menus and other dimensions.
    public static Vector4f lighting(){
        var mc=Minecraft.getInstance();
        var s=localStorm();
        if(s==null || mc.level==null || mc.player==null || mc.level.dimension()!=Level.OVERWORLD)return tint.zero();
        float ticks=age+mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        float t=ticks*.05f;
        var pos=mc.gameRenderer.mainCamera().position();
        float power=(float)s.power(ticks)*Math.clamp((float)((232-Math.hypot(pos.x-s.x()-s.driftX(t),pos.z-s.z()-s.driftZ(t)))/64),0f,1f);
        float pulse=t%4.2f;
        float flash=reduceFlash||!s.thunder() ? 0 : power*(float)(Math.exp(-pulse*6)+.6*Math.exp(-Math.abs(pulse-.22)*26));
        return tint.set(s.tornado()?power:0,s.thunder()?power:0,s.kind()==3?power:0,flash);
    }
    public static Vector4f cell(){
        var s=localStorm();
        if(s==null)return location.zero();
        float t=(age+Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false))*.05f;
        return location.set((float)(s.x()+s.driftX(t)),(float)s.y(),(float)(s.z()+s.driftZ(t)),t);
    }

    public void onInitializeClient(){
        ClientPlayNetworking.registerGlobalReceiver(Storm.TYPE,(s,context)->{
            if(Minecraft.getInstance().getSingleplayerServer()==null ||
                    !(Math.abs(Math.hypot(s.wind().x(),s.wind().z())-1)<.001))return;
            wind=s.wind();
            if(s.kind()<1 || s.kind()>5){storm=null;age=0;return;}
            if(s.kind()==4&&(!s.hydraulic()||!hydroAvailable()))return;
            if(s.duration()<200||s.duration()>36000||s.age()<0||(!s.draining()&&s.age()>=s.endTick())||
                    s.drainStart()< -1||s.drainStart()>s.age()||
                    s.quality()<1||s.quality()>3||s.strength()<10||s.strength()>100||
                    s.radius()<1||s.radius()>256||s.rise()<(s.hydraulic()?1:0)||s.rise()>16||
                    !Double.isFinite(s.x()+s.y()+s.z())||!Float.isFinite(s.heat()))return;
            if(storm==null||s.age()==0||s.drainStart()!=storm.drainStart()||Math.abs(age-s.age())>4)age=s.age();
            storm=s;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->{
            storm=null;age=0;wind=Wind.DEFAULT;localWindHits=localFloodHits=0;
        });
        ClientTickEvents.END_CLIENT_TICK.register(WeatherView::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc->release());
    }

    private static void tick(Minecraft mc){
        var s=localStorm();
        var l=mc.level;
        var server=mc.getSingleplayerServer();
        if(l==null || mc.player==null || mc.isPaused() || server==null || server.isPublished() || l.dimension()!=Level.OVERWORLD)return;
        var p=mc.player;
        int flags=Flow.apply(p,s,age,wind,Config.current().fluids());
        if((flags&Flow.WIND)!=0)localWindHits++;
        if((flags&Flow.FLOOD)!=0){
            localFloodHits++;
            if(l.getGameTime()%18==0)
                l.playLocalSound(p.getX(),p.getY(),p.getZ(),SoundEvents.WATER_AMBIENT,SoundSource.WEATHER,.46f,.79f,false);
        }
        if(s==null)return;
        // The integrated server owns the drain, including any water left after the weather ends.
        if(++age>=s.endTick()&&!s.hydraulic()){storm=null;return;}
        sheltered=!l.canSeeSky(p.blockPosition().above());
        reduceFlash=mc.options.hideLightningFlash().get();
        daylight=Math.clamp((float)(.58+1.75*Math.sin(Math.floorMod(l.getOverworldClockTime(),24000L)*Math.PI/12000.)),0f,1f);
        if(s.draining() || age<s.warningTicks() || age>=s.duration())return;
        double t=age*.05,x=s.x()+s.driftX(t),z=s.z()+s.driftZ(t);
        if(Math.hypot(p.getX()-x,p.getZ()-z)>232)return;
        var water=s.hydraulic()?s.basin().frame():null;
        var bed=BlockPos.containing(x,s.y()-.5,z);
        boolean sea=s.tornado() && (l.getChunkSource().hasChunk(bed.getX()>>4,bed.getZ()>>4) && l.getFluidState(bed).is(FluidTags.WATER)
                || water!=null && water.depth(bed.getX(),bed.getZ())>.5);
        marine=age<=s.warningTicks()+2?(sea?1:0):marine*.87f+(sea?.13f:0);
        if(s.thunder() && age>84 && age%168==16)
            l.playLocalSound(x,s.y()+35,z,SoundEvents.LIGHTNING_BOLT_THUNDER,SoundSource.WEATHER,10f,.84f,false);
        if(sheltered)return;
        if(age%26==0 && s.thunder())
            l.playLocalSound(p.getX(),p.getY(),p.getZ(),SoundEvents.WEATHER_RAIN,SoundSource.WEATHER,.55f,.85f,false);
        if(age%38==0 && (s.tornado()||s.kind()==3||s.kind()==5))
            l.playLocalSound(p.getX(),p.getY(),p.getZ(),SoundEvents.WEATHER_RAIN_ABOVE,SoundSource.WEATHER,.4f,.54f,false);
        for(int i=0;i<s.quality()*3*s.strength()/100.+1;i++){
            double a=rng.nextDouble()*6.283,d=rng.nextDouble();
            if(s.tornado() && (!s.compound() || i%3==0)){
                double r=5+d*13,h=rng.nextDouble()*14;
                l.addParticle((s.compound()?i/3:i)%3==0?ParticleTypes.CLOUD:sea?ParticleTypes.SPLASH:new BlockParticleOption(ParticleTypes.BLOCK,Blocks.DIRT.defaultBlockState()),
                    true,false,x+r*Math.cos(a),s.y()+h,z+r*Math.sin(a),.9*Math.sin(a),.34,-.9*Math.cos(a));
            }else if(s.kind()==3){
                l.addParticle(ParticleTypes.DUST_PLUME,p.getX()-10+d*20,p.getY()+Math.sin(a)*4,p.getZ()+Math.cos(a)*12,wind.x()*.72,.02,wind.z()*.72);
            }else if(s.kind()==5){
                l.addParticle(ParticleTypes.SNOWFLAKE,p.getX()+Math.sin(a)*9,p.getY()+7*d,p.getZ()+Math.cos(a)*9,wind.x()*.36,-.16,wind.z()*.36);
            }else if(s.kind()==2 || s.kind()==4 && (s.compound()?i%3==1:i%2==0)){
                l.addParticle(ParticleTypes.RAIN,p.getX()+Math.sin(a)*10,p.getY()+6*d,p.getZ()+Math.cos(a)*10,wind.x()*.25,-.65,wind.z()*.25);
            }else if(water!=null){
                double fx=p.getX()+Math.sin(a)*11*d,fz=p.getZ()+Math.cos(a)*11*d;
                double fy=water.surface(fx,fz);
                if(!Double.isFinite(fy))continue;
                var shore=BlockPos.containing(fx,fy,fz);
                if(l.getChunkSource().hasChunk(shore.getX()>>4,shore.getZ()>>4) && l.canSeeSky(shore))
                    l.addParticle(ParticleTypes.SPLASH,fx,fy,fz,.07*wind.x(),.06,.07*wind.z());
            }
        }
    }
    private static RenderPipeline pipeline(String name,boolean composite){
        var layout=BindGroupLayout.builder()
            .withUniform("Depth",UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("Atmosphere",UniformType.UNIFORM_BUFFER);
        if(composite)layout.withUniform("Scene",UniformType.COMBINED_IMAGE_SAMPLER)
                           .withUniform("Cloud",UniformType.COMBINED_IMAGE_SAMPLER);
        var id=Identifier.fromNamespaceAndPath("tempest","core/"+name);
        return RenderPipeline.builder().withLocation(id)
            .withVertexShader("core/screentriangle").withFragmentShader(id)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withCull(false)
            .withBindGroupLayout(layout.build()).withColorTargetState(ColorTargetState.DEFAULT).build();
    }
    static void release(){
        flood.close();
        if(sky!=null){sky.destroyBuffers();sky=null;}
        if(scene!=null){scene.destroyBuffers();scene=null;}
        if(frame!=null){frame.close();frame=null;}
    }
    public static void draw(RenderTarget main,LevelRenderState level){
        Storm s=localStorm();
        var world=Minecraft.getInstance().level;
        if(s==null||world==null||world.dimension()!=Level.OVERWORLD){
            if(scene!=null)release();
            return;
        }
        var cam=level.cameraRenderState;
        var water=s.hydraulic()?s.basin().frame():null;
        boolean wet=water!=null&&water.wetCount()>0;
        if(!wet)flood.close();
        float ticks=age+level.worldPartialTicks,t=ticks*.05f;
        float dx=(float)s.driftX(t),dz=(float)s.driftZ(t);
        // Flood terrain stays fixed. Only the funnel moves within the basin.
        float x=(float)(cam.pos.x-s.x())-(s.kind()==1?dx:0),y=(float)(cam.pos.y-s.y());
        float z=(float)(cam.pos.z-s.z())-(s.kind()==1?dz:0);
        float power=(float)s.power(ticks)
            *Math.clamp((float)((232-Math.hypot(x,z))/64),0f,1f);
        boolean weather=!weatherFailed&&!s.draining()&&power>.001f;
        if(!weather&&!wet)return;
        int bx=(int)Math.floor(cam.pos.x),bz=(int)Math.floor(cam.pos.z);
        boolean under=wet&&world.getChunkSource().hasChunk(bx>>4,bz>>4)
                &&cam.pos.y>=water.bed(bx,bz)&&cam.pos.y<water.surface(cam.pos.x,cam.pos.z);
        if(under)weather=false;
        var projection=new Matrix4f(cam.projectionMatrix).mul(cam.viewRotationMatrix);
        if(wet&&!under&&flood.outsideView(water,projection,cam.pos)){
            if(!weather)return;
            wet=false;
        }
        try {
            int w=main.width,h=main.height,scale=5-s.quality();
            var format=main.getColorTexture().getFormat();
            var depthFormat=main.getDepthTexture().getFormat();
            if(scene==null||frame==null||scene.width!=w||scene.height!=h
                    ||scene.getColorTexture().getFormat()!=format
                    ||wet&&(!scene.hasDepth()||scene.getDepthTexture().getFormat()!=depthFormat)){
                release();
                scene=new TextureTarget("Tempest Scene",w,h,format,wet?depthFormat:null);
                frame=new MappableRingBuffer(()->"Atmosphere",GpuBuffer.USAGE_MAP_WRITE|GpuBuffer.USAGE_UNIFORM,256);
            }
            try(var mapped=frame.currentBuffer().map(false,true)){
                var b=mapped.data();
                projection.get(160,b);
                projection.invert().get(0,b);
                b.position(64);
                b.putFloat(x).putFloat(y).putFloat(z).putFloat(t);
                b.putFloat(!weather?7:s.compound()?6:s.kind()).putFloat(power).putFloat(s.quality()).putFloat(s.heat());
                b.putFloat(wet?1:0).putFloat(under?1:0).putFloat(sheltered?0:1).putFloat(reduceFlash?0:1);
                b.putFloat(w).putFloat(h).putFloat(1f/w).putFloat(1f/h);
                b.putFloat(daylight).putFloat(marine).putFloat(s.compound()?dx:0).putFloat(s.compound()?dz:0);
                b.putFloat(s.wind().x()).putFloat(s.wind().z()).putFloat(0).putFloat(0);
                b.position(224);
                b.putInt(bx).putInt(bz).putInt(0).putInt(0);
                b.putFloat((float)(cam.pos.x-bx)).putFloat((float)cam.pos.y).putFloat((float)(cam.pos.z-bz)).putFloat(0);
            }
            if(wet)wet=flood.draw(water,world.getChunkSource(),under,frame.currentBuffer(),main,scene);
            if(wet&&(weatherFailed||!weather&&!under)){
                main.copyColorFrom(scene);
            }else if(weather||wet){
                try{
                    if(sky==null||sky.width!=Math.max(1,w/scale)||sky.height!=Math.max(1,h/scale)){
                        if(sky!=null)sky.destroyBuffers();
                        sky=new TextureTarget("Tempest Weather",Math.max(1,w/scale),Math.max(1,h/scale),format,null);
                    }
                    if(volume==null){volume=pipeline("volume",false);resolve=pipeline("resolve",true);}
                    // Composite once, after the closest wet face has replaced the weather depth.
                    RenderTarget input=wet?scene:main;
                    if(weather)pass(volume,sky,input,false);
                    pass(resolve,wet?main:scene,input,true);
                    if(!wet)main.copyColorFrom(scene);
                }catch(RuntimeException ex){
                    // The wet scene is complete even without clouds or the underwater post-effect.
                    gpuFailure(false,ex);
                    if(wet)main.copyColorFrom(scene);
                }
            }
            frame.rotate();
        }catch(RuntimeException ex){
            // Includes depth/target allocation, mesh submission and the direct-copy fallback.
            gpuFailure(wet,ex);
        }
    }
    private static void gpuFailure(boolean water,RuntimeException ex){
        if(water)hydroFailed=true;
        else weatherFailed=true;
        Tempest.LOG.error(water?"Flood rendering disabled after GPU error":"Weather rendering disabled after GPU error",ex);
    }
    private static void pass(RenderPipeline pipe,RenderTarget target,RenderTarget main,boolean composite){
        var encoder=RenderSystem.getDevice().createCommandEncoder();
        var samplers=RenderSystem.getSamplerCache();
        var nearest=samplers.getClampToEdge(FilterMode.NEAREST);
        try(var pass=encoder.createRenderPass(()->"Tempest",RenderPassLayouts.COLOR_ONLY,target.getColorTextureView())){
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipe,pass.activeSubpass()));
            pass.setUniform("Atmosphere",frame.currentBuffer());
            pass.setUniform("Depth",main.getDepthTextureView(),nearest);
            if(composite){
                pass.setUniform("Scene",main.getColorTextureView(),nearest);
                pass.setUniform("Cloud",sky.getColorTextureView(),samplers.getClampToEdge(FilterMode.LINEAR));
            }
            pass.draw(3,1,0,0);
        }
    }
}
