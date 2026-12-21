package com.biyi.atlas.server;

import com.biyi.atlas.BiyiAtlas;
import com.biyi.atlas.map.AtomicIo;
import com.biyi.atlas.map.ProjectBundle;
import com.biyi.atlas.map.MapPolygon;
import com.biyi.atlas.map.ReleasedRegionModel;
import com.biyi.atlas.net.RegionModelDownload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

@Mod.EventBusSubscriber(modid=BiyiAtlas.MODID)
public final class RegionModelServer {
    private static final int BURST=4, MAX_JOBS=6;
    private static final Semaphore WORKERS=new Semaphore(2);
    private static final Map<ServerPlayer,Job> jobs=new ConcurrentHashMap<>();
    private static final Map<ServerPlayer,Long> lastRequest=Collections.synchronizedMap(new WeakHashMap<>());
    private record Source(Path file,String revision){}
    private record Scope(AtlasRegionRegistry.Entry area,List<AtlasRegionRegistry.Entry> hidden){}
    private static final class Job {
        final int request;final Scope scope;final Source source;
        final CompletableFuture<byte[]> data;
        int next;
        Job(int request,Scope scope,Source source,CompletableFuture<byte[]> data){
            this.request=request;this.scope=scope;this.source=source;this.data=data;
        }
    }
    private RegionModelServer(){}

    private static Path directory(MinecraftServer server){
        return server.getWorldPath(LevelResource.ROOT).resolve("data/biyi_atlas_models");
    }
    private static Source source(MinecraftServer server,AtlasRegionRegistry.Entry region){
        String file=ReleasedRegionModel.fileName(region.dimension(),region.id(),region.modelSlot());
        var stored=directory(server).resolve(file);
        if(!server.isDedicatedServer()){
            var save=server.getWorldPath(LevelResource.LEVEL_DATA_FILE).getParent().getFileName().toString();
            var local=FMLPaths.GAMEDIR.get().resolve("biyi_atlas/data/sp_"+save).resolve(ReleasedRegionModel.PUBLISHED).resolve(file);
            if(Files.isRegularFile(local))stored=local;
        }
        if(!Files.isRegularFile(stored))return null;
        try{
            long bytes=Files.size(stored);
            if(bytes==0||bytes>ReleasedRegionModel.LIMIT)return null;
            return new Source(stored,Files.getLastModifiedTime(stored)+"/"+bytes);
        }catch(IOException ex){return null;}
    }
    static String revision(MinecraftServer server,AtlasRegionRegistry.Entry region){
        var source=source(server,region);return source==null?"":source.revision;
    }
    private static Scope scope(ServerPlayer player,String id){
        var visible=AtlasVisibilityService.visibleFor(player);
        var area=AtlasRegionRegistry.entry(id);
        if(area==null||area.layer()!=0||!visible.contains(id))return null;
        var hidden=AtlasRegionRegistry.entries().stream()
                .filter(r->r.layer()==0&&r.dimension().equals(area.dimension())&&!visible.contains(r.id())&&
                        (r.parent().isEmpty()||r.childLocksContent())).toList();
        return new Scope(area,hidden);
    }
    public static void request(ServerPlayer player,String id,int request){
        long now=System.currentTimeMillis();
        long previous=lastRequest.getOrDefault(player,0L);
        if(now-previous<750){RegionModelDownload.failure(player,id,request,"请稍候再打开模型");return;}
        lastRequest.put(player,now);
        if(jobs.size()>=MAX_JOBS){RegionModelDownload.failure(player,id,request,"服务器下载队列已满");return;}
        if(jobs.containsKey(player)){RegionModelDownload.failure(player,id,request,"已有模型正在下载");return;}
        var scope=scope(player,id);
        var source=scope==null?null:source(player.server,scope.area);
        if(source==null){RegionModelDownload.failure(player,id,request,"区域模型不可下载");return;}
        if(!WORKERS.tryAcquire()){RegionModelDownload.failure(player,id,request,"服务器正在准备其他模型，请稍后重试");return;}
        var data=CompletableFuture.supplyAsync(()->{
            try(var in=Files.newInputStream(source.file)){
                return ReleasedRegionModel.filtered(in.readNBytes(ReleasedRegionModel.LIMIT+1),(x,z)->
                        MapPolygon.contains(scope.area.outline(),x,z)&&scope.hidden.stream().noneMatch(r->MapPolygon.contains(r.outline(),x,z)));
            }catch(IOException ex){throw new CompletionException(ex);}
        }).whenComplete((bytes,error)->WORKERS.release());
        jobs.put(player,new Job(request,scope,source,data));
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event){
        if(event.phase!=TickEvent.Phase.END||jobs.isEmpty())return;
        for(var entry:jobs.entrySet()){
            var player=entry.getKey();var job=entry.getValue();
            if(player.server!=event.getServer())continue;
            if(player.server.getPlayerList().getPlayer(player.getUUID())!=player){jobs.remove(player);continue;}
            if(!job.data.isDone())continue;
            String id=job.scope.area.id();
            var current=scope(player,id);
            if(!job.scope.equals(current)||!job.source.equals(source(player.server,job.scope.area))){
                jobs.remove(player);RegionModelDownload.failure(player,id,job.request,"发布版本或区域权限已变化，请重新打开");continue;
            }
            final byte[] data;
            try{data=job.data.join();}
            catch(CompletionException ex){
                jobs.remove(player);RegionModelDownload.failure(player,id,job.request,"服务器无法读取发布模型");
                com.mojang.logging.LogUtils.getLogger().warn("Could not prepare region model {}",id,ex.getCause());continue;
            }
            for(int i=0;i<BURST && job.next<data.length;i++){
                int end=Math.min(data.length,job.next+ReleasedRegionModel.PART);
                RegionModelDownload.send(player,id,job.request,job.source.revision,data.length,job.next,Arrays.copyOfRange(data,job.next,end));
                job.next=end;
            }
            if(job.next==data.length)jobs.remove(player);
        }
    }

    @SubscribeEvent public static void stopped(net.minecraftforge.event.server.ServerStoppedEvent event){
        jobs.keySet().removeIf(p->p.server==event.getServer());
        lastRequest.keySet().removeIf(p->p.server==event.getServer());
    }

    /** Installs only the released copies for regions already defined on this host. */
    public static int importPublished(MinecraftServer server,Path archive)throws Exception{
        var files=ProjectBundle.inspect(archive);AtlasRegionRegistry.refreshIfStale(server);
        var writes=new LinkedHashMap<Path,byte[]>();
        for(var area:AtlasRegionRegistry.entries()){
            String name=ReleasedRegionModel.fileName(area.dimension(),area.id(),area.modelSlot());
            var bytes=files.get("local/"+ReleasedRegionModel.PUBLISHED+"/"+name);
            if(bytes==null)continue;
            ReleasedRegionModel.decode(bytes);
            writes.put(directory(server).resolve(name),bytes);
        }
        for(var file:writes.entrySet())AtomicIo.writeAtomic(file.getKey(),file.getValue());
        return writes.size();
    }
}
