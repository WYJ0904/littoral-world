package tempest.hydroview;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import tempest.Basin;

/** Render-thread only. Never modify vanilla/Iris world depth or read back the GPU. */
public final class FloodRaster implements AutoCloseable {
    private RenderPipeline pipeline;
    private MappableRingBuffer mesh;
    private Basin.Frame uploaded;
    private int faces;
    private volatile long draws,revision;
    private volatile int visibleWet,submitted;
    private volatile boolean under,culled;

    public String diagnostics(){
        return " hydroRevision="+revision+" hydroWet="+visibleWet+" hydroFaces="+submitted+
                " hydroDraws="+draws+" hydroUnder="+under+" hydroCulled="+culled;
    }

    /** A conservative test of the whole committed volume, including the far edges of its last cells.
     * The one-block guard avoids any dependence on the currently captured terrain culling frustum. */
    public boolean outsideView(Basin.Frame water,Matrix4fc projection,Vec3 eye){
        if(projection.testAab((float)(water.minX()-1.-eye.x),(float)(water.minY()-1.-eye.y),
                (float)(water.minZ()-1.-eye.z),(float)(water.maxX()+2.-eye.x),
                (float)(water.maxY()+1.-eye.y),(float)(water.maxZ()+2.-eye.z)))return false;
        revision=water.revision();
        visibleWet=water.wetCount();
        submitted=0;
        under=false;
        culled=true;
        return true;
    }

    private static RenderPipeline pipeline(){
        var id=Identifier.fromNamespaceAndPath("tempest","core/flood");
        var faces=VertexFormat.builder(1)
                .addAttribute("Cell",GpuFormat.RG32_SINT)
                .addAttribute("Heights",GpuFormat.RGBA32_FLOAT)
                .addAttribute("Current",GpuFormat.RGBA16_FLOAT)
                .addAttribute("GradientX",GpuFormat.RGBA8_SNORM)
                .addAttribute("GradientZ",GpuFormat.RGBA8_SNORM).build();
        var layout=BindGroupLayout.builder()
                .withUniform("Atmosphere",UniformType.UNIFORM_BUFFER)
                .withUniform("Depth",UniformType.COMBINED_IMAGE_SAMPLER)
                .withUniform("Scene",UniformType.COMBINED_IMAGE_SAMPLER).build();
        return RenderPipeline.builder().withLocation(id).withVertexShader(id).withFragmentShader(id)
                .withBindGroupLayout(layout).withVertexBinding(0,faces)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLE_STRIP).withCull(false)
                .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN,true))
                .withColorTargetState(ColorTargetState.DEFAULT).build();
    }

    private void upload(Basin.Frame water,ClientChunkCache chunks){
        if(uploaded==water)return;
        int required=WaterMesh.capacity(water.wetCount());
        if(mesh==null || mesh.size()<required){
            if(mesh!=null)mesh.close();
            int columns=Integer.highestOneBit(Math.max(1023,water.wetCount()-1))<<1;
            mesh=new MappableRingBuffer(()->"Tempest flood faces",
                    GpuBuffer.USAGE_MAP_WRITE|GpuBuffer.USAGE_VERTEX,WaterMesh.capacity(columns));
        }else{
            // Fence after the LAST draw of a snapshot. More than one video frame can use it.
            mesh.rotate();
        }
        try(var mapped=mesh.currentBuffer().map(0,required,false,true)){
            faces=WaterMesh.write(water,mapped.data(),chunks::hasChunk);
        }
        uploaded=water;
    }

    public boolean draw(Basin.Frame water,ClientChunkCache chunks,boolean immersed,
                        GpuBuffer atmosphere,RenderTarget main,RenderTarget result){
        if(pipeline==null)pipeline=pipeline();
        upload(water,chunks);
        revision=water.revision();
        visibleWet=water.wetCount();
        submitted=0;
        under=immersed;
        culled=false;
        if(faces==0)return false;
        result.copyColorFrom(main);
        result.copyDepthFrom(main);
        var encoder=RenderSystem.getDevice().createCommandEncoder();
        var nearest=RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        try(var pass=encoder.createRenderPass(()->"Tempest flood",RenderPassLayouts.COLOR_DEPTH,
                result.getColorTextureView(),result.getDepthTextureView())){
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline,pass.activeSubpass()));
            pass.setUniform("Atmosphere",atmosphere);
            pass.setUniform("Scene",main.getColorTextureView(),nearest);
            pass.setUniform("Depth",main.getDepthTextureView(),nearest);
            pass.setVertexBuffer(0,mesh.currentBuffer().slice(0,(long)faces*WaterMesh.STRIDE));
            pass.draw(WaterMesh.VERTICES,faces,0,0);
        }
        submitted=faces;
        draws++;
        return true;
    }

    @Override public void close(){
        if(mesh!=null){mesh.close();mesh=null;}
        uploaded=null;
        under=culled=false;
        submitted=visibleWet=faces=0;
        revision=0;
    }
}
