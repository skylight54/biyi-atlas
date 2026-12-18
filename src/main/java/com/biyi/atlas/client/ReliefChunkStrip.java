package com.biyi.atlas.client;

import com.biyi.atlas.server.StoredSurveyChunk;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.concurrent.CompletableFuture;

/** Read saved geometry a strip at a time without keeping a whole region's chunks resident. */
final class ReliefChunkStrip {
    private final HashMap<ChunkPos,CompletableFuture<ChunkAccess>> reads=new HashMap<>();
    private final LinkedHashSet<ChunkPos> needed=new LinkedHashSet<>();
    private int row=-1;
    private boolean ready;
    boolean prepare(ReliefSurface surface,int z){
        var mc=Minecraft.getInstance();
        var server=mc.getSingleplayerServer();
        if(server==null)return true;
        if(row==z && ready)return true;
        if(row!=z){
            row=z;ready=false;needed.clear();
            int wz=surface.originZ+z*surface.step+surface.step/2;
            for(int i=0;i<surface.nx;i++){
                int wx=surface.originX+i*surface.step+surface.step/2;
                if(!surface.visible(wx+.5,wz+.5))continue;
                needed.add(new ChunkPos(wx>>4,wz>>4));
                needed.add(new ChunkPos((wx+(surface.angle<0?-surface.step:surface.step))>>4,wz>>4));
                needed.add(new ChunkPos(wx>>4,(wz+surface.step)>>4));
            }
            // Keep adjacent rows for reuse, including areas with narrow outlines.
            reads.keySet().removeIf(p->p.z<(wz>>4)||p.z>((wz+surface.step)>>4));
        }
        int pending=0;
        for(var p:needed){
            if(mc.level.getChunkSource().getChunkNow(p.x,p.z)!=null)continue;
            var read=reads.get(p);
            if(read==null){
                var dimension=mc.level.dimension();
                read=server.submit(()->{
                    var world=server.getLevel(dimension);
                    if(world==null)return CompletableFuture.<ChunkAccess>completedFuture(null);
                    var height=LevelHeightAccessor.create(world.getMinBuildHeight(),world.getHeight());
                    var biomes=world.registryAccess().registryOrThrow(Registries.BIOME);
                    return world.getChunkSource().chunkMap.read(p).thenApplyAsync(opt->opt.map(tag->
                            StoredSurveyChunk.read(height,biomes,p,tag)).orElse(null));
                }).thenCompose(f->f).exceptionally(error->null);
                reads.put(p,read);
            }
            if(!read.isDone() && ++pending>=8)return false;
        }
        ready=pending==0;
        return ready;
    }
    ChunkAccess get(int x,int z){
        var live=Minecraft.getInstance().level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(live!=null)return live;
        var read=reads.get(new ChunkPos(x>>4,z>>4));
        return read==null?null:read.getNow(null);
    }
    void clear(){reads.clear();needed.clear();row=-1;ready=false;}
}
