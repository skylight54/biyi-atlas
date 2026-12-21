package com.biyi.atlas.server;

import com.biyi.atlas.BiyiAtlas;
import com.biyi.atlas.map.*;
import com.biyi.atlas.net.AreaTerrainMessage;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Game-thread draft session. Named areas merge directly. Only external rectangle consumers need compressed tiles. */
@Mod.EventBusSubscriber(modid=BiyiAtlas.MODID)
public final class RegionPreparation {
    public enum State { RUNNING, PAUSED, PARTIAL, COMPLETE }
    public record Progress(UUID task, String area, int done, int total, int missing, int failed, State state) {}
    private static final int MAX_BYTES = 32*1024*1024;
    private static Job job;
    private static final int LOOKAHEAD=16;
    private static final java.util.concurrent.Executor SAMPLERS=java.util.concurrent.Executors.newFixedThreadPool(
            Math.max(1,Math.min(3,Runtime.getRuntime().availableProcessors()/4)),task->{
                var thread=new Thread(task,"biyi-stored-surface");
                thread.setDaemon(true);
                return thread;
            });
    static final class Job {
        final UUID id=UUID.randomUUID(), author;
        final ServerLevel level;
        final String area;
        final List<double[]> outline;
        final boolean expand;
        final Deque<ChunkPos> queue;
        final Map<ChunkPos,byte[]> tiles=new LinkedHashMap<>();
        final Set<ChunkPos> missing=new LinkedHashSet<>(), failed=new LinkedHashSet<>();
        final int total;
        State state=State.RUNNING;
        TerrainSurvey projection = new TerrainSurvey();
        String baseRevision;
        boolean finalized, dirty;
        int checkpointed, reused;
        CompletableFuture<TerrainReuse> reuse;
        final Map<ChunkPos,CompletableFuture<TerrainSurvey>> ahead=new HashMap<>();
        final java.awt.geom.Path2D.Double bounds=new java.awt.geom.Path2D.Double(java.awt.geom.Path2D.WIND_EVEN_ODD);
        CompletableFuture<AreaTerrainMessage.Prepared> saving;
        TerrainSurvey frozen;
        State afterSave;
        int savedCount;
        boolean interior;
        int bytes, column, reliefCell, acknowledged;
        NativeSurfaceTile.Column[] columns=new NativeSurfaceTile.Column[256];
        NativeSurfaceTile snapshot;
        TerrainSurvey tileProjection;
        ReliefBlocks.Sampler reliefSampler;
        CompletableFuture<byte[]> encoding;
        CompletableFuture<com.mojang.datafixers.util.Either<ChunkAccess,net.minecraft.server.level.ChunkHolder.ChunkLoadingFailure>> generation;
        CompletableFuture<ChunkAccess> stored;
        Job(UUID author,ServerLevel level,String area,List<double[]> shape,boolean expand,List<ChunkPos> targets) {
            this.author=author; this.level=level; this.area=area;
            this.outline=shape.stream().map(double[]::clone).toList(); this.expand=expand;
            for(var vertex:outline){
                if(bounds.getCurrentPoint()==null)bounds.moveTo(vertex[0],vertex[1]);
                else bounds.lineTo(vertex[0],vertex[1]);
            }
            bounds.closePath();
            this.queue=new ArrayDeque<>(targets); this.total=targets.size();
        }
        Progress progress(){return new Progress(id,area,acknowledged+tiles.size(),total,missing.size(),failed.size(),state);}
    }

    private static boolean authorized(ServerPlayer p){return p.isCreative() || p.hasPermissions(2);}
    private static boolean owner(ServerPlayer p){
        return job!=null && authorized(p) && job.level==p.serverLevel() && job.author.equals(p.getUUID());
    }
    public static boolean collecting(ServerPlayer p,String area){
        return job!=null&&job.level.getServer()==p.server&&job.area.equals(area)&&job.state==State.RUNNING;
    }
    public static Progress progress(ServerPlayer p){return owner(p)?job.progress():null;}
    public static List<ChunkPos> ready(ServerPlayer p,UUID task){
        return owner(p) && job.id.equals(task)?List.copyOf(job.tiles.keySet()):List.of();
    }
    public static List<double[]> outline(ServerPlayer p,UUID task){
        return owner(p)&&job.id.equals(task)?job.outline.stream().map(double[]::clone).toList():List.of();
    }
    /** Reorder untouched tiles around the author's current view. Keep the active tile and its encoder. */
    public static void prioritize(ServerPlayer p,UUID task,int worldX,int worldZ){
        if(!owner(p)||!job.id.equals(task)||job.queue.size()<2)return;
        ChunkPos active=job.queue.remove();
        var rest=new ArrayList<>(job.queue);
        rest.sort(Comparator.comparingDouble(c->Math.hypot((double)c.getMiddleBlockX()-worldX,(double)c.getMiddleBlockZ()-worldZ)));
        job.queue.clear();job.queue.add(active);job.queue.addAll(rest);
        var window=rest.subList(0,Math.min(rest.size(),LOOKAHEAD-1));
        job.ahead.keySet().removeIf(pos->!pos.equals(active)&&!window.contains(pos));
    }
    public static byte[] tile(ServerPlayer p,UUID task,ChunkPos pos){
        byte[] bytes=owner(p)&&job.id.equals(task)?job.tiles.get(pos):null;
        return bytes==null?null:bytes.clone();
    }
    /** Call after the draft store has durably accepted this tile. Repeated acknowledgements are harmless. */
    public static void acknowledge(ServerPlayer p,UUID task,ChunkPos pos){
        if(!owner(p)||!job.id.equals(task))return;
        byte[] bytes=job.tiles.remove(pos);
        if(bytes!=null){job.bytes-=bytes.length;job.acknowledged++;}
    }
    public static void start(ServerPlayer p,String id){start(p,id,false);}
    public static void start(ServerPlayer p,String id,boolean expand){start(p,id,expand,false);}
    public static void start(ServerPlayer p,String id,boolean expand,boolean full){
        var area=AtlasRegionRegistry.entry(id);
        if(area==null||!area.mapArea()||area.layer()!=0||!p.level().dimension().location().toString().equals(area.dimension()))return;
        begin(p,id,area.outline(),expand,full);
    }
    public static UUID rectangle(ServerPlayer p,int x1,int z1,int x2,int z2,boolean expand){
        if(x1>=x2 || z1>=z2)return null;
        return begin(p,"",List.of(new double[]{x1,z1},new double[]{x2,z1},new double[]{x2,z2},new double[]{x1,z2}),expand,true);
    }
    private static UUID begin(ServerPlayer p,String area,List<double[]> shape,boolean expand,boolean full){
        if(!authorized(p)||shape.size()<3)return null;
        if(job!=null && (job.state==State.RUNNING || (!owner(p) && !(job.finalized && job.state==State.COMPLETE)))){
            AreaTerrainMessage.progress(p,area,"请先结束当前采样任务");return null;
        }
        double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=-minX,maxZ=-minX;
        for(var v:shape){
            if(!Double.isFinite(v[0])||!Double.isFinite(v[1])||Math.abs(v[0])>30000000||Math.abs(v[1])>30000000)return null;
            minX=Math.min(minX,v[0]);maxX=Math.max(maxX,v[0]);minZ=Math.min(minZ,v[1]);maxZ=Math.max(maxZ,v[1]);
        }
        int left=(int)Math.floor(minX/16), right=(int)Math.ceil(maxX/16);
        int north=(int)Math.floor(minZ/16), south=(int)Math.ceil(maxZ/16);
        if((long)(right-left)*(south-north)>32768){AreaTerrainMessage.progress(p,area,"范围超过32768区块");return null;}
        var targets=new ArrayList<ChunkPos>();
        for(int z=north;z<south;z++)for(int x=left;x<right;x++)
            if(MapPolygon.intersectsRect(shape,x*16,z*16,x*16+16,z*16+16))targets.add(new ChunkPos(x,z));
        if(targets.isEmpty())return null;
        targets.sort(Comparator.comparingDouble(c->Math.hypot(c.getMiddleBlockX()-p.getX(),c.getMiddleBlockZ()-p.getZ())));
        job=new Job(p.getUUID(),p.serverLevel(),area,shape,expand,targets);
        if (!area.isEmpty()) {
            job.reuse=AreaTerrainMessage.prepareReuse(p,area,List.copyOf(targets),shape.stream().map(double[]::clone).toList(),full);
        }
        report(p);return job.id;
    }
    private static void report(ServerPlayer p){
        Progress s=job.progress();
        AreaTerrainMessage.progress(p,s.area(),"草稿 "+s.state()+" · "+s.done()+" / "+s.total()+(job.reused>0?" · 复用 "+job.reused:"")+" · 缺失 "+s.missing()+" · 失败 "+s.failed());
    }
    public static void cancel(ServerPlayer p){
        if(owner(p)&&job.state==State.RUNNING){job.state=State.PAUSED;report(p);}
    }
    public static void resume(ServerPlayer p,UUID task){
        if(!owner(p)||!job.id.equals(task)||job.state==State.RUNNING)return;
        if(job.saving!=null){job.state=State.RUNNING;report(p);return;}
        job.queue.addAll(job.missing);job.missing.clear();
        job.queue.addAll(job.failed);job.failed.clear();
        if(!job.queue.isEmpty() || !job.tiles.isEmpty() || !job.finalized && job.acknowledged>0){job.state=State.RUNNING;job.finalized=false;}
        report(p);
    }
    public static void discard(ServerPlayer p,UUID task){if(owner(p)&&job.id.equals(task))job=null;}
    @SubscribeEvent public static void start(net.minecraftforge.event.server.ServerStartedEvent event) {
        StoredSurveyChunk.initialize();
    }

    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event){
        if(event.phase!=TickEvent.Phase.END || job==null || job.level.getServer()!=event.getServer())return;
        var p=event.getServer().getPlayerList().getPlayer(job.author);
        if(p==null || !owner(p)){job=null;return;}
        if(!job.area.isEmpty()){
            var a=AtlasRegionRegistry.entry(job.area);
            if(a==null||!a.mapArea()||a.layer()!=0||!a.dimension().equals(job.level.dimension().location().toString())
                    ||!Arrays.deepEquals(a.outline().toArray(),job.outline.toArray())){
                AreaTerrainMessage.progress(p,job.area,"区域已改变，请重新采样");job=null;return;
            }
        }
        if(job.state!=State.RUNNING)return;
        if(job.saving!=null){
            if(job.saving.isDone()){
                if(!finishSave(p,job))return;
            }else if(job.queue.isEmpty()){
                if(event.getServer().getTickCount()%20==0)report(p);
                return;
            }
        }
        if(job.reuse!=null){
            if(!job.reuse.isDone())return;
            try{
                var plan=job.reuse.join();
                job.reuse=null;
                job.baseRevision=plan.revision();
                job.queue.removeIf(plan.skip()::contains);
                job.projection=plan.retained();
                job.reused=job.acknowledged=job.checkpointed=plan.skip().size();
                if(job.queue.isEmpty()&&job.projection.size()==0){
                    AreaTerrainMessage.progress(p,job.area,"区域内无完整采样格，请调整边界");job=null;return;
                }
                report(p);
            }catch(java.util.concurrent.CompletionException ex){
                AreaTerrainMessage.progress(p,job.area,"读取已发布地形失败，请检查文件");job=null;return;
            }
        }
        if (!job.queue.isEmpty()) {
            if(job.area.isEmpty())step(job);
            else{
                long deadline=System.nanoTime()+3_000_000L;
                prefetch(job);
                for(int i=0;i<LOOKAHEAD&&job.state==State.RUNNING;i++){
                    int previous=job.queue.size();
                    step(job,deadline);
                    if(job.queue.size()==previous||System.nanoTime()>=deadline)break;
                }
            }
        }
        else job.state = job.missing.isEmpty() && job.failed.isEmpty() ? State.COMPLETE : State.PARTIAL;
        boolean ended = job.state != State.RUNNING;
        if(!job.area.isEmpty()&&job.acknowledged>0&&!job.finalized){
            // Snapshot ownership moves to a worker. New samples accumulate separately.
            boolean checkpoint=job.dirty&&job.acknowledged-job.checkpointed>=256
                    &&job.queue.size()>LOOKAHEAD&&event.getServer().getTickCount()%300==0;
            if(job.saving==null&&(ended||checkpoint)){
                job.afterSave=job.state;
                job.savedCount=job.acknowledged;
                job.frozen=job.projection;
                job.projection=new TerrainSurvey();
                job.saving=AreaTerrainMessage.prepareDraft(p,job.area,job.frozen,job.baseRevision,job.state==State.COMPLETE);
            }
            if(job.saving!=null)job.state=State.RUNNING;
        }
        if(job.state!=State.RUNNING||event.getServer().getTickCount()%20==0)report(p);
    }
    private static boolean finishSave(ServerPlayer player,Job j){
        var future=j.saving;
        j.saving=null;
        try{
            AreaTerrainMessage.acceptPrepared(player,j.area,future.join());
            j.checkpointed=j.savedCount;
            j.dirty=j.acknowledged!=j.savedCount;
            j.state=j.afterSave;
            j.finalized=j.state!=State.RUNNING;
        }catch(Exception e){
            Throwable cause=e instanceof java.util.concurrent.CompletionException?e.getCause():e;
            if(cause instanceof ConcurrentModificationException){
                AreaTerrainMessage.progress(player,j.area,"发布版本已改变，请重新采样");
                job=null;return false;
            }
            j.state=State.PAUSED;
            AreaTerrainMessage.progress(player,j.area,"草稿未签收："+cause.getMessage());
        }
        if(j.state!=State.COMPLETE){
            j.frozen.mergeFrom(j.projection);
            j.projection=j.frozen;
        }
        j.frozen=null;
        if(j.finalized)report(player);
        return j.state==State.RUNNING;
    }
    private static CompletableFuture<ChunkAccess> read(Job j,ChunkPos pos){
        var height=net.minecraft.world.level.LevelHeightAccessor.create(j.level.getMinBuildHeight(),j.level.getHeight());
        var registry=j.level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.BIOME);
        return j.level.getChunkSource().chunkMap.read(pos).thenApplyAsync(tag->
                tag.map(t->StoredSurveyChunk.read(height,registry,pos,t)).orElse(null));
    }
    // The only chunks sampled off-thread are private snapshots decoded from saved FULL chunks.
    private static CompletableFuture<TerrainSurvey> readSurface(Job j,ChunkPos pos){
        var height=net.minecraft.world.level.LevelHeightAccessor.create(j.level.getMinBuildHeight(),j.level.getHeight());
        var registry=j.level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.BIOME);
        int sea=j.level.getSeaLevel();
        boolean interior=j.bounds.contains(pos.getMinBlockX(),pos.getMinBlockZ(),16,16);
        var outline=j.outline;
        return j.level.getChunkSource().chunkMap.read(pos).thenApplyAsync(tag->{
            if(tag.isEmpty())return null;
            var chunk=StoredSurveyChunk.read(height,registry,pos,tag.get());
            if(chunk==null)return null;
            var columns=new NativeSurfaceTile.Column[256];
            var light=StoredSurveyChunk.snapshotLight(chunk);
            for(int i=0;i<256;i++){
                int x=pos.getMinBlockX()+(i&15),z=pos.getMinBlockZ()+(i>>4);
                if(interior||MapPolygon.contains(outline,x+.5,z+.5))
                    columns[i]=NativeSurfaceTile.readTerrain(chunk,x,z,light);
            }
            var snapshot=new NativeSurfaceTile(pos.x,pos.z,columns);
            var result=snapshot.terrain();
            var sampler=new ReliefBlocks.Sampler(chunk,sea);
            for(int i=0;i<16;i++)sampleCell(chunk,snapshot,result,sampler,i);
            return result;
        },SAMPLERS);
    }
    private static void sampleCell(ChunkAccess chunk,NativeSurfaceTile tile,TerrainSurvey result,ReliefBlocks.Sampler sampler,int cell){
        int gx=tile.chunkX*4+(cell&3),gz=tile.chunkZ*4+(cell>>2);
        if(!result.has(gx,gz))return;
        result.putRelief(gx,gz,sampler.sample(chunk,gx,gz,tile));
        int x=gx*4+2,z=gz*4+2;
        int y=chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,x&15,z&15)+1;
        var biome=chunk.getNoiseBiome(gx,y>>2,gz).value();
        result.setPrecipitation(gx,gz,switch(biome.getPrecipitationAt(new net.minecraft.core.BlockPos(x,y,z))){
            case RAIN -> TerrainSurvey.RAIN;
            case SNOW -> TerrainSurvey.SNOWFALL;
            default -> TerrainSurvey.DRY;
        });
    }
    private static void prefetch(Job j){
        if(j.expand)return;
        int left=LOOKAHEAD;
        for(var pos:j.queue){
            if(left--==0||j.ahead.size()>=LOOKAHEAD)break;
            if(!j.ahead.containsKey(pos)&&j.level.getChunkSource().getChunkNow(pos.x,pos.z)==null){
                try{j.ahead.put(pos,readSurface(j,pos));}catch(RuntimeException ignored){break;}
            }
        }
    }
    static void step(Job job){step(job,System.nanoTime()+2_000_000L);}
    private static void step(Job job,long deadline){
        if(job.state!=State.RUNNING)return;
        var pos=job.queue.element();
        try{advance(job,pos,deadline);}
        catch(RuntimeException e){
            if(job.failed.size()<3)com.mojang.logging.LogUtils.getLogger().warn("草稿采样失败 {}",pos,e);
            job.failed.add(pos);finishTile(job);
        }
        if(job.queue.isEmpty())job.state=job.missing.isEmpty()&&job.failed.isEmpty()?State.COMPLETE:State.PARTIAL;

    }
    private static void finishTile(Job j){
        j.ahead.remove(j.queue.remove());j.column=0;j.columns=new NativeSurfaceTile.Column[256];j.encoding=null;j.generation=null;j.stored=null;
        j.reliefCell=0;j.snapshot=null;j.tileProjection=null;j.reliefSampler=null;
    }
    private static void advance(Job j,ChunkPos pos,long deadline){
        if(j.encoding!=null){
            if(!j.encoding.isDone())return;
            byte[] bytes=j.encoding.join();
            if(j.bytes+bytes.length>MAX_BYTES){j.failed.add(pos);j.state=State.PAUSED;}
            else {j.tiles.put(pos,bytes);j.bytes+=bytes.length;}
            finishTile(j);return;
        }
        ChunkAccess chunk=j.level.getChunkSource().getChunkNow(pos.x,pos.z);
        if(chunk==null && !j.expand){
            if(!j.area.isEmpty()){
                var ready=j.ahead.computeIfAbsent(pos,k->readSurface(j,k));
                if(!ready.isDone())return;
                var projected=ready.join();
                if(projected==null)j.missing.add(pos);
                else{j.projection.mergeFrom(projected);j.acknowledged++;j.dirty=true;}
                finishTile(j);return;
            }
            if(j.stored==null)j.stored=read(j,pos);
            if(!j.stored.isDone())return;
            chunk=j.stored.join();
        }
        if(chunk==null && j.expand){
            if(j.generation==null)j.generation=j.level.getChunkSource().getChunkFuture(pos.x,pos.z,ChunkStatus.FULL,true);
            if(!j.generation.isDone())return;
            chunk=j.generation.join().left().orElse(null);
        }
        if(chunk==null){j.missing.add(pos);finishTile(j);return;}
        if(j.column==0)j.interior=j.bounds.contains(pos.getMinBlockX(),pos.getMinBlockZ(),16,16);
        var light=StoredSurveyChunk.light(chunk,j.level);
        for(int n=0;n<(j.area.isEmpty()?64:256) && j.column<256;n++){
            int i=j.column++, x=pos.getMinBlockX()+(i&15), z=pos.getMinBlockZ()+(i>>4);
            if(j.interior||MapPolygon.contains(j.outline,x+.5,z+.5))
                j.columns[i]=j.area.isEmpty()
                        ?NativeSurfaceTile.read(chunk,x,z,j.level.getMinBuildHeight(),j.level.getMaxBuildHeight()-1,light)
                        :NativeSurfaceTile.readTerrain(chunk,x,z,light);
            if(System.nanoTime()>=deadline)return;
        }
        if(j.column<256)return;
        if (j.snapshot == null) {
            j.snapshot = new NativeSurfaceTile(pos.x, pos.z, j.columns);
            j.tileProjection = j.snapshot.terrain();
            j.reliefSampler = new ReliefBlocks.Sampler(chunk,j.level.getSeaLevel());
        }
        while (j.reliefCell < 16) {
            sampleCell(chunk,j.snapshot,j.tileProjection,j.reliefSampler,j.reliefCell++);
            if (System.nanoTime() >= deadline) return;
        }
        var snapshot = j.snapshot;
        var projection = j.tileProjection;
        if(!j.area.isEmpty()){
            j.projection.mergeFrom(projection);
            j.acknowledged++;j.dirty=true;
            finishTile(j);
            return;
        }
        j.encoding=CompletableFuture.supplyAsync(()->{
            try(var out=new ByteArrayOutputStream()){
                NbtIo.writeCompressed(snapshot.save(projection),out);return out.toByteArray();
            }catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        });
    }
    @SubscribeEvent public static void stop(net.minecraftforge.event.server.ServerStoppedEvent e){
        if(job!=null && job.level.getServer()==e.getServer())job=null;
    }
}
