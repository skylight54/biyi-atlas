package com.biyi.atlas.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;

import java.util.*;

/** Object-space batches stay on the GPU while the camera moves. */
final class RegionModelMesh implements AutoCloseable {
    private static final int BATCH_BLOCKS=1024;
    static long budgetNanos(int frameLimit){
        // At low user-selected frame caps spend at most a fifth of the interval on uploads.
        return Math.max(4_000_000L,Math.min(8_000_000L,200_000_000L/Math.max(1,frameLimit)));
    }
    private record Batch(RenderType type,VertexBuffer buffer){}
    private final List<Batch> batches=new ArrayList<>();
    private final Map<RenderType,BufferBuilder> pending=new LinkedHashMap<>();
    private final MultiBufferSource source=type->{
        var builder=pending.computeIfAbsent(type,t->new BufferBuilder(65536));
        if(!builder.building())builder.begin(type.mode(),type.format());
        return builder;
    };
    private final PoseStack pose=new PoseStack();
    private int batchStart;
    private long bufferBytes;
    long bufferBytes(){return bufferBytes;}
    int processed;
    void advance(List<BlockPos> faces,Map<BlockPos,BlockState> blocks,it.unimi.dsi.fastutil.longs.Long2ByteMap lighting,BlockPos origin,Integer cutY){
        if(processed==faces.size())return;
        var renderer=Minecraft.getInstance().getBlockRenderer();
        long deadline=System.nanoTime()+budgetNanos(Minecraft.getInstance().options.framerateLimit().get());
        while(processed<faces.size()){
            var p=faces.get(processed++);
            pose.setIdentity();pose.translate(p.getX()-origin.getX(),p.getY()-origin.getY(),p.getZ()-origin.getZ());
            int light=Byte.toUnsignedInt(lighting.get(p.asLong()));
            int blockLight=light&15;
            // The original light sample was taken inside the solid model. Only lift newly exposed cuts.
            if(cutY!=null&&p.getY()==cutY&&blocks.containsKey(p.above()))blockLight=Math.max(blockLight,9);
            renderer.renderSingleBlock(blocks.get(p),pose,source,LightTexture.pack(blockLight,light>>>4),OverlayTexture.NO_OVERLAY);
            if(processed-batchStart==BATCH_BLOCKS||processed==faces.size())uploadBatch();
            if(processed==faces.size())pending.clear();
            if((processed&31)==0&&System.nanoTime()>deadline)return;
        }
    }
    private void uploadBatch(){
        pending.forEach((type,b)->{
            if(!b.building())return;
            var data=b.endOrDiscardIfEmpty();
            if(data!=null){
                bufferBytes+=data.vertexBuffer().remaining();
                if(!data.drawState().sequentialIndex())bufferBytes+=data.indexBuffer().remaining();
                var buffer=new VertexBuffer(VertexBuffer.Usage.STATIC);
                buffer.bind();buffer.upload(data);batches.add(new Batch(type,buffer));
            }
        });
        batchStart=processed;
        VertexBuffer.unbind();
    }
    void draw(Matrix4f pose){
        var model=new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose);
        for(var batch:batches){
            batch.type.setupRenderState();
            batch.buffer.bind();
            batch.buffer.drawWithShader(model,RenderSystem.getProjectionMatrix(),RenderSystem.getShader());
            batch.type.clearRenderState();
        }
        VertexBuffer.unbind();
    }
    public void close(){
        for(var batch:batches)batch.buffer.close();
        batches.clear();
        pending.clear();
        processed=batchStart=0;
        bufferBytes=0;
    }
}
