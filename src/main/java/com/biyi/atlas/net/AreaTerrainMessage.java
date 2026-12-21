package com.biyi.atlas.net;

import com.biyi.atlas.map.*;
import com.biyi.atlas.server.*;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;

/** 有界区域底图传输：0请求，1作者发布，2服务端下发。双方均限制压缩与解压大小。 */
public record AreaTerrainMessage(int mode,String area,int transfer,int index,int total,byte[] payload){
    private static final int CHUNK=16384,MAX_PARTS=384,MAX_RAW=16*1024*1024;
    // Negotiated only on server-to-client terrain downloads. Legacy peers and uploads keep their bounds.
    private static final int DETAIL_PARTS=512,DETAIL_RAW=24*1024*1024;
    private static final Set<UUID> DETAIL_CLIENTS=new HashSet<>();
    // Modes 0/4 have no multipart transfer. Use that field to advertise planar run support.
    private static final int PLANAR_REQUEST=1;
    private static final Set<UUID> PLANAR_CLIENTS=new HashSet<>();
    private record Assembly(int total,long created,Map<Integer,byte[]> parts){}
    // 集成服务端的客户端/服务端线程共享类静态字段，传输池必须支持并发。
    private static final Map<String,Assembly> ASSEMBLIES=new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<UUID,String> ACTIVE=new HashMap<>();
    private static final Map<String,String> HEADS = new HashMap<>();
    private static final Map<String,UUID> PENDING = new HashMap<>();

    public static void resetRevisions() { HEADS.clear(); PENDING.clear(); clearClient(); }
    // Reuse the existing packet layout. Older clients ignore this status mode.
    private static final int DOWNLOAD_FAILED=11;
    private static void downloadFailed(ServerPlayer player,String area){
        AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),
                new AreaTerrainMessage(DOWNLOAD_FAILED,area,0,0,1,new byte[0]));
    }
    static boolean acknowledge(AreaPublishReceipt receipt) {
        UUID operation = PENDING.get(receipt.areaId());
        if (operation == null || !operation.toString().equals(receipt.operationId())) return false;
        PENDING.remove(receipt.areaId());
        if (receipt.outcome() == AreaPublishReceipt.Outcome.PUBLISHED)
            HEADS.put(receipt.areaId(), receipt.currentRevision());
        return true;
    }
    public static void projectSnapshot(ServerPlayer player, String json) {
        if (!player.isCreative() && !player.hasPermissions(2)) return;
        var doc = json == null ? null : com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        CompoundTag tag = new CompoundTag();
        tag.putString("revision", ProjectRevision.revision(doc));
        if (doc != null) {
            doc.remove(ProjectRevision.META);
            tag.putByteArray("project", doc.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        send(9, "project", tag, player);
    }
    public static void request(String area){AtlasNetwork.CHANNEL.sendToServer(new AreaTerrainMessage(0,area,PLANAR_REQUEST,0,1,new byte[]{1}));}
    public static boolean publishing(String area){return PENDING.containsKey(area);}
    public static void publish(String area,CompoundTag tag){
        if (PublishClient.paused()) throw new IllegalStateException(PublishClient.status(null));
        String head = HEADS.get(area);
        if (head == null) throw new IllegalStateException("请先选择区域并等候当前底图版本");
        if (tag.contains(InkStyle.KEY) && !head.equals(tag.getString("styleBase")))
            throw new IllegalStateException("底图版本已改变，请重新打开风格");
        if (PENDING.containsKey(area)) throw new IllegalStateException("正在等待上一次发布回执");
        var region = AtlasContent.get().regionById(area);
        if (region == null) throw new IllegalStateException("区域已删除");
        UUID operation = UUID.randomUUID();
        tag.putUUID("operation", operation);
        tag.putString("baseRevision", head);
        tag.putString("shape", PresentationSpec.shape(region.dimension().toString(),region.layer(),region.outline()));
        send(1, area, tag, null);
        PENDING.put(area, operation);
    }
    public static void prepare(String area){prepare(area,false);}
    public static void prepare(String area,boolean full){
        AtlasNetwork.CHANNEL.sendToServer(new AreaTerrainMessage(4,area,PLANAR_REQUEST,0,1,new byte[]{(byte)(full?2:1)}));
    }
    public static void cancelPrepare(){AtlasNetwork.CHANNEL.sendToServer(new AreaTerrainMessage(5,"",0,0,1,new byte[0]));}
    public static void progress(ServerPlayer player,String area,String text){
        AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),new AreaTerrainMessage(7,area,0,0,1,text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    public static void encode(AreaTerrainMessage m,FriendlyByteBuf b){
        b.writeByte(m.mode);b.writeUtf(m.area,256);b.writeInt(m.transfer);b.writeVarInt(m.index);b.writeVarInt(m.total);b.writeByteArray(m.payload);
    }
    public static AreaTerrainMessage decode(FriendlyByteBuf b){return new AreaTerrainMessage(b.readUnsignedByte(),b.readUtf(256),b.readInt(),b.readVarInt(),b.readVarInt(),b.readByteArray(CHUNK));}
    private static final class TerrainGzip extends java.util.zip.GZIPOutputStream {
        TerrainGzip(OutputStream out,int level) throws IOException {
            super(out,65536);
            def.setLevel(level);
        }
        long rawSize(){return def.getBytesRead();}
    }
    record Encoded(byte[] bytes,long raw){
        boolean fits(boolean detailed){
            return raw<=(detailed?DETAIL_RAW:MAX_RAW)&&bytes.length<=(detailed?DETAIL_PARTS:MAX_PARTS)*CHUNK;
        }
    }
    // Coalesce the many individual ints in terrain NBT before calling the native deflater.
    static Encoded compress(CompoundTag tag,int level) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var gzip=new TerrainGzip(bytes,level)){
            var data=new DataOutputStream(new BufferedOutputStream(gzip,65536));
            NbtIo.write(tag,data);
            data.flush();
            gzip.finish();
            return new Encoded(bytes.toByteArray(),gzip.rawSize());
        }
    }
    private static byte[] encodeTag(CompoundTag tag,boolean detailed) throws IOException {
        var encoded=compress(tag,3);
        if(encoded.raw>(detailed?DETAIL_RAW:MAX_RAW))return null;
        if(!encoded.fits(detailed))encoded=compress(tag,6);
        return encoded.fits(detailed)?encoded.bytes:null;
    }
    private static CompoundTag without(CompoundTag tag,Set<String> omitted){
        var copy=new CompoundTag();
        for(String key:tag.getAllKeys()){
            if(!omitted.contains(key))copy.put(key,java.util.Objects.requireNonNull(tag.get(key)));
        }
        return copy;
    }
    private static void sendBytes(int mode,String area,byte[] bytes,ServerPlayer player){
        int count=(bytes.length+CHUNK-1)/CHUNK;
        int id=java.util.concurrent.ThreadLocalRandom.current().nextInt();
        for(int i=0;i<count;i++){
            var m=new AreaTerrainMessage(mode,area,id,i,count,Arrays.copyOfRange(bytes,i*CHUNK,Math.min(bytes.length,(i+1)*CHUNK)));
            if(player==null)AtlasNetwork.CHANNEL.sendToServer(m);
            else AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),m);
        }
    }
    private static void send(int mode,String area,CompoundTag tag,ServerPlayer player){
        try{
            boolean detailed=mode==2&&player!=null&&DETAIL_CLIENTS.contains(player.getUUID());
            if(mode==2&&player!=null){
                if(PLANAR_CLIENTS.contains(player.getUUID()))TerrainSurvey.packRuns(tag);
                else TerrainSurvey.unpackRuns(tag);
            }
            byte[] bytes=encodeTag(tag,detailed);
            if(bytes==null&&mode==2&&tag.contains("sceneRelief")){
                tag=without(tag,Set.of("sceneRelief"));
                tag.putBoolean("reduced",true);
                bytes=encodeTag(tag,detailed);
            }
            if(bytes==null&&mode==2&&tag.contains("groundRelief")){
                tag=without(tag,Set.of("groundRelief"));
                bytes=encodeTag(tag,detailed);
            }
            if(bytes==null&&mode==2&&tag.contains("reliefMaterials")){
                tag=without(tag,Set.of("reliefMaterials","reliefMaterialIds","reliefPackedIds"));
                bytes=encodeTag(tag,detailed);
            }
            if(bytes==null&&mode==2&&(tag.contains("reliefRuns")||tag.contains("reliefPlanes"))){
                // Keep the stored geometry intact if a large overview exceeds the network budget.
                bytes=encodeTag(without(tag,Set.of("reliefKeys","reliefEnds","reliefRuns","reliefPlanes")),detailed);
                com.mojang.logging.LogUtils.getLogger().debug("Using coarse terrain for oversized relief {}",area);
            }
            if(bytes==null)throw new IOException("区域底图过大，请拆分区域");
            sendBytes(mode,area,bytes,player);
        }catch(Exception e){
            if(player!=null&&mode==2){
                com.mojang.logging.LogUtils.getLogger().warn("区域底图传输失败 area={}",area,e);
                downloadFailed(player,area);
            }
            else if(player!=null)player.displayClientMessage(net.minecraft.network.chat.Component.literal("区域底图传输失败："+e.getMessage()),false);
            else throw new IllegalStateException("区域底图传输失败："+e.getMessage(),e);
        }
    }
    public static void handle(AreaTerrainMessage m,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();boolean server=ctx.getDirection().getReceptionSide().isServer();
        ctx.enqueueWork(()->{
            ServerPlayer player=ctx.getSender();
            if(server){
                if(player==null||m.mode==2||m.mode==6||m.mode==8)return; // Retired modes stay reserved.
                if(m.mode==0||m.mode==4){
                    if(m.transfer==PLANAR_REQUEST)PLANAR_CLIENTS.add(player.getUUID());
                    else PLANAR_CLIENTS.remove(player.getUUID());
                    if(m.payload.length==1&&(m.payload[0]==1||m.mode==4&&m.payload[0]==2))DETAIL_CLIENTS.add(player.getUUID());
                    else DETAIL_CLIENTS.remove(player.getUUID());
                }
                if(m.mode==5){RegionPreparation.cancel(player);return;}
                AtlasRegionRegistry.refreshIfStale(player.server);
                var area=AtlasRegionRegistry.entry(m.area);
                if(area==null||!area.mapArea()){
                    if(m.mode==0)downloadFailed(player,m.area);
                    if(m.mode==4)progress(player,m.area,"加载失败：请先设为地图范围");
                    if(m.mode==1 && m.index==0)AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new AreaTerrainMessage(10,m.area,m.transfer,0,1,new byte[0]));
                    if(m.mode==1 && m.index==0)player.displayClientMessage(net.minecraft.network.chat.Component.literal("区域定义尚未同步或不是地图范围，请稍后重新发布"),false);
                    return;
                }
                if(m.mode==4){if(!player.isCreative()&&!player.hasPermissions(2))return;ACTIVE.put(player.getUUID(),m.area);
                    var task = RegionPreparation.progress(player);
                    boolean full=m.payload.length==1&&m.payload[0]==2;
                    if (!full && task != null && task.area().equals(m.area) && (task.state()==RegionPreparation.State.PAUSED || task.state()==RegionPreparation.State.PARTIAL))
                        RegionPreparation.resume(player,task.task());
                    else RegionPreparation.start(player,m.area,false,full);return;}
                if(m.mode==0){

                    if(!player.isCreative()&&!player.hasPermissions(2)&&!AtlasVisibilityService.visibleFor(player).contains(m.area)){
                        downloadFailed(player,m.area);return;
                    }
                    ACTIVE.put(player.getUUID(),m.area);download(player,m.area);return;
                }
                if(m.mode!=1)return;
                if(!player.isCreative()&&!player.hasPermissions(2)){
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal("底图发布被拒绝：需要创造模式或权限等级2"),false);return;
                }
            }else if(m.mode==10){PENDING.remove(m.area); HEADS.remove(m.area); return;}
            else if(m.mode==7){
                String status = new String(m.payload,java.nio.charset.StandardCharsets.UTF_8);
                com.biyi.atlas.client.AtlasMapSession.preparation(m.area,status);
                return;
            }
            else if(m.mode==DOWNLOAD_FAILED){com.biyi.atlas.client.AtlasMapSession.failed(m.area,"服务器未能提供区域底图");return;}
            else if(m.mode==3){HEADS.put(m.area, ProjectRevision.EMPTY);com.biyi.atlas.client.AtlasMapSession.unpublished(m.area);return;}
            else if(m.mode!=2&&m.mode!=9)return;
            if(!server&&m.mode!=9){var active=com.biyi.atlas.client.AtlasMapSession.active();if(active==null||!active.id().equals(m.area))return;}
            String key=(server?player.getUUID():"client")+"/"+m.mode+"/"+m.area+"/"+m.transfer;
            ASSEMBLIES.entrySet().removeIf(e->System.currentTimeMillis()-e.getValue().created>30000);
            boolean detailed=!server&&m.mode==2;
            int maxRaw=detailed?DETAIL_RAW:MAX_RAW;
            if(m.total<1||m.total>(detailed?DETAIL_PARTS:MAX_PARTS)||m.index<0||m.index>=m.total||m.payload.length>CHUNK)return;
            if(!ASSEMBLIES.containsKey(key)&&ASSEMBLIES.size()>=16)return;
            var a=ASSEMBLIES.computeIfAbsent(key,k->new Assembly(m.total,System.currentTimeMillis(),new HashMap<>()));
            if(a.total!=m.total){ASSEMBLIES.remove(key);return;}
            if(a.parts.put(m.index,m.payload)==null && !server && m.mode==2)
                com.biyi.atlas.client.AtlasMapSession.receivedPart(m.area);
            if(a.parts.size()!=m.total)return;
            ASSEMBLIES.remove(key);
            try{
                ByteArrayOutputStream out=new ByteArrayOutputStream();for(int i=0;i<m.total;i++)out.writeBytes(a.parts.get(i));
                byte[] raw;
                try(var in=new java.util.zip.GZIPInputStream(new ByteArrayInputStream(out.toByteArray()))){raw=in.readNBytes(maxRaw+1);}
                if(raw.length>maxRaw)throw new IOException("区域数据超出大小限制");
                CompoundTag tag=NbtIo.read(new DataInputStream(new ByteArrayInputStream(raw)),new NbtAccounter(32L*1024*1024));
                if(!server&&m.mode==9){
                    PublishClient.install(new String(tag.getByteArray("project"),java.nio.charset.StandardCharsets.UTF_8),tag.getString("revision"));return;
                }
                if(server){
                    commitTerrain(player, m.area, tag);
                } else {
                    if (tag.contains("revision")) HEADS.put(m.area, tag.getString("revision"));
                    com.biyi.atlas.client.AtlasMapSession.receive(m.area,tag);
                }
            }catch(Exception e){
                com.mojang.logging.LogUtils.getLogger().error("区域底图处理失败 area={} mode={}",m.area,m.mode,e);
                if(!server&&m.mode==2)com.biyi.atlas.client.AtlasMapSession.failed(m.area,"无法解析区域底图");
                if(server)player.displayClientMessage(net.minecraft.network.chat.Component.literal("区域底图处理失败："+e.getMessage()),false);
            }
        });ctx.setPacketHandled(true);
    }
    private static Path file(ServerPlayer p,String id){
        String hash=HexFormat.of().formatHex(com.google.common.hash.Hashing.sha256().hashString(id,java.nio.charset.StandardCharsets.UTF_8).asBytes());
        return p.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data/biyi_atlas_terrain/"+hash+".nbt");
    }
    private static String revision(CompoundTag stored) {
        if (stored == null) return ProjectRevision.EMPTY;
        if (stored.contains("revision")) return stored.getString("revision");
        var terrain = new TerrainSurvey();
        terrain.load(stored);
        return terrain.fingerprint();
    }

    private static Path draft(Path path) { return path.resolveSibling(path.getFileName()+".draft"); }

    private static void writeTag(Path path, CompoundTag tag) throws IOException {
        var out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag, out);
        AtomicIo.writeAtomic(path, out.toByteArray());
    }

    private static void commitTerrain(ServerPlayer player, String area, CompoundTag upload) {
        UUID operation = upload.getUUID("operation");
        String head = "";
        try {
            Path path = file(player, area);
            CompoundTag stored = Files.exists(path) ? NbtIo.readCompressed(path.toFile()) : null;
            head = revision(stored);
            var history = stored == null ? new CompoundTag() : stored.getCompound("operations");
            String key = operation.toString();
            var region = AtlasRegionRegistry.entry(area);
            String shape = PresentationSpec.shape(region.dimension(), region.layer(), region.outline());
            if (history.contains(key)) {
                if (head.equals(history.getString(key)) && shape.equals(upload.getString("shape"))) {
                    reply(player, area, operation, AreaPublishReceipt.Outcome.PUBLISHED, head, "");
                } else {
                    reply(player, area, operation, AreaPublishReceipt.Outcome.CONFLICT, head, "该次发布后底图或边界已改变，请重新选择区域");
                    download(player, area);
                }
                return;
            }
            if (!head.equals(upload.getString("baseRevision")) || !shape.equals(upload.getString("shape"))) {
                reply(player, area, operation, AreaPublishReceipt.Outcome.CONFLICT, head, "底图或边界已改变，请重新选择区域");
                download(player, area);
                return;
            }
            CompoundTag prepared = Files.exists(draft(path)) ? NbtIo.readCompressed(draft(path).toFile()) : null;
            boolean useDraft = prepared != null && prepared.getString("baseRevision").equals(head)
                    && shape.equals(prepared.getString("shape"));
            boolean sameShape = stored != null && shape.equals(stored.getString("shape"));
            if(RegionPreparation.collecting(player,area))
                throw new IOException("采集仍在进行，请等待完成");
            if(useDraft&&!prepared.getBoolean("complete"))
                throw new IOException("采集未完成，请继续采集");
            if(upload.getBoolean("draftOnly")){
                if(!useDraft)throw new IOException("草稿已失效，请重新选择大区域");
                validateDraft(prepared,upload.getString("draftId"));
            }
            if(upload.getBoolean("styleOnly")){
                try{validateStyle(stored,shape,useDraft,upload);}
                catch(IOException invalid){download(player,area);throw invalid;}
                // Preserve every stored terrain field even if the uploader only received a coarse view.
                InkStyle.read(upload).write(stored);
                commitAndNotify(player,area,operation,path,stored,history);
                return;
            }
            var data = new TerrainSurvey();
            if (useDraft) {
                data.load(prepared);
            }
            else {
                if (sameShape) data.load(stored);
                var delta = new TerrainSurvey();
                delta.load(upload);
                data.mergeFrom(delta);
            }
            data = data.filtered((x,z) -> MapPolygon.contains(region.outline(),x,z));
            if (data.size() == 0) throw new IOException("区域内没有采样");
            CompoundTag next = data.save();
            InkStyle.read(upload.contains(InkStyle.KEY) ? upload : stored).write(next);
            next.putString("shape", shape);
            next.putString("sampleDimension",region.dimension());
            next.putBoolean("complete", (useDraft && prepared.getBoolean("complete")) || (sameShape && stored.getBoolean("complete")));
            commitAndNotify(player,area,operation,path,next,history);
            if(useDraft)try{Files.deleteIfExists(draft(path));}
            catch(IOException ex){com.mojang.logging.LogUtils.getLogger().warn("清理已发布草稿失败",ex);}
        } catch (Exception error) {
            reply(player, area, operation, AreaPublishReceipt.Outcome.FAILED, head, "保存失败：" + error.getMessage());
        }
    }

    static void validateStyle(CompoundTag stored,String shape,boolean useDraft,CompoundTag upload) throws IOException {
        if(stored==null)throw new IOException("尚未发布地形，请先采集");
        if(!shape.equals(stored.getString("shape")))throw new IOException("大区域边界已改变，请增量采集后与风格一起发布");
        if(useDraft)throw new IOException("已有地形草稿，请随 2.5D 地图一起发布");
        if(!stored.getBoolean("complete"))throw new IOException("当前地形不完整，请先完成采集");
        if(!revision(stored).equals(upload.getString("styleBase")))throw new IOException("风格版本已改变，请重新打开风格");
        if(upload.getIntArray(InkStyle.KEY).length!=5)throw new IOException("风格参数不完整，请重新保存风格");
    }

    static void validateDraft(CompoundTag draft,String expected) throws IOException {
        if(!draft.getBoolean("draft")||!draft.getBoolean("complete")||!draft.getString("draftId").equals(expected))
            throw new IOException("草稿不完整或已更换，请重新检查");
        if(!draft.contains("sceneRelief",Tag.TAG_BYTE_ARRAY)||!draft.contains("groundRelief",Tag.TAG_BYTE_ARRAY))
            throw new IOException("旧版地形缺少精细采样，请重新采集");
    }

    private static void commitAndNotify(ServerPlayer player,String area,UUID operation,Path path,
                                        CompoundTag next,CompoundTag history) throws IOException {
        String version = UUID.randomUUID().toString();
        if(history.getAllKeys().size()>=256)history.remove(history.getAllKeys().iterator().next());
        history.putString(operation.toString(),version);
        next.put("operations",history);
        next.putString("revision",version);
        TerrainSurvey.packRuns(next);
        var packed=compress(next,6);
        if(!packed.fits(true))throw new IOException("精细地图超过传输上限，请拆分大区域后重新采集");
        AtomicIo.writeAtomic(path,packed.bytes);
        reply(player,area,operation,AreaPublishReceipt.Outcome.PUBLISHED,version,"");
        for(var online:player.server.getPlayerList().getPlayers())
            if(area.equals(ACTIVE.get(online.getUUID()))) download(online,area);
    }

    private static void reply(ServerPlayer player, String area, UUID operation, AreaPublishReceipt.Outcome outcome, String head, String reason) {
        AuthoringUploadMessage.receipt(player, new AreaPublishReceipt(operation.toString(), area, outcome, head, reason));
    }

    public static java.util.concurrent.CompletableFuture<TerrainReuse> prepareReuse(ServerPlayer player,String id,
            java.util.List<net.minecraft.world.level.ChunkPos> targets,java.util.List<double[]> outline,boolean full){
        Path path=file(player,id);
        String dimension=player.level().dimension().location().toString();
        // Only immutable geometry and a file path cross onto the worker.
        return java.util.concurrent.CompletableFuture.supplyAsync(()->{
            try{
                var tag=Files.exists(path)?NbtIo.readCompressed(path.toFile()):null;
                String head=revision(tag);
                var old=new TerrainSurvey();
                if(full||tag==null||!tag.getBoolean("complete")||!tag.contains("sceneRelief",Tag.TAG_BYTE_ARRAY)
                        ||!tag.contains("groundRelief",Tag.TAG_BYTE_ARRAY)
                        ||!dimension.equals(tag.contains("sampleDimension")?tag.getString("sampleDimension"):"minecraft:overworld"))
                    return new TerrainReuse(head,old,Set.of());
                old.load(tag);
                return TerrainReuse.plan(head,old,targets,outline);
            }catch(IOException error){throw new java.io.UncheckedIOException(error);}
        });
    }

    public static String terrainRevision(ServerPlayer player, String id) throws IOException {
        return terrainRevision(file(player,id));
    }

    private static String terrainRevision(Path path) throws IOException {
        return revision(Files.exists(path) ? NbtIo.readCompressed(path.toFile()) : null);
    }

    // Encode off-thread. The server thread still owns revision validation, the atomic swap and delivery.
    private record Stamp(Object key,long size,java.nio.file.attribute.FileTime modified){}
    private static Stamp stamp(Path file)throws IOException{
        try{
            var attrs=Files.readAttributes(file,java.nio.file.attribute.BasicFileAttributes.class);
            return new Stamp(attrs.fileKey(),attrs.size(),attrs.lastModifiedTime());
        }catch(NoSuchFileException absent){return null;}
    }
    public record Prepared(Path path,Stamp source,CompoundTag tag,Encoded encoded){}
    public static java.util.concurrent.CompletableFuture<Prepared> prepareDraft(ServerPlayer p,String id,
            TerrainSurvey snapshot,String revision,boolean complete){
        Path path=file(p,id);
        var region=AtlasRegionRegistry.entry(id);
        String shape=PresentationSpec.shape(region.dimension(),region.layer(),region.outline());
        return java.util.concurrent.CompletableFuture.supplyAsync(()->{
            try{
                var source=stamp(path);
                var tag=draftTag(path,shape,snapshot,revision,complete);
                TerrainSurvey.packRuns(tag);
                var packed=compress(tag,3);
                if(!packed.fits(true))packed=compress(tag,6);
                return new Prepared(path,source,tag,packed);
            }catch(IOException e){throw new UncheckedIOException(e);}
        });
    }
    public static void acceptPrepared(ServerPlayer p,String id,Prepared prepared)throws IOException{
        Path path=file(p,id);
        if(!path.equals(prepared.path)||!Objects.equals(stamp(path),prepared.source))
            throw new ConcurrentModificationException("发布版本已改变");
        AtomicIo.writeAtomic(draft(path),prepared.encoded.bytes);
        if(!id.equals(ACTIVE.get(p.getUUID())))return;
        // No repeated multi-megabyte client updates while collecting. Progress is a small status packet.
        if(!prepared.tag.getBoolean("complete"))return;
        if(PLANAR_CLIENTS.contains(p.getUUID())&&prepared.encoded.fits(DETAIL_CLIENTS.contains(p.getUUID())))
            sendBytes(2,id,prepared.encoded.bytes,p);
        else send(2,id,prepared.tag,p);
    }

    static CompoundTag persistDraft(Path published, String shape, TerrainSurvey data,
                                    String baseRevision, boolean complete) throws IOException {
        var tag=draftTag(published,shape,data,baseRevision,complete);
        writeTag(draft(published),tag);
        return tag;
    }
    private static CompoundTag draftTag(Path published,String shape,TerrainSurvey data,
                                        String baseRevision,boolean complete)throws IOException{
        var previous = Files.exists(published) ? NbtIo.readCompressed(published.toFile()) : null;
        if (!revision(previous).equals(baseRevision))
            throw new java.util.ConcurrentModificationException("发布版本已改变，请重新采样");
        var tag = data.save();
        InkStyle.read(previous).write(tag);
        tag.putString("shape", shape);
        tag.putString("baseRevision", baseRevision);
        tag.putBoolean("complete", complete);
        tag.putBoolean("draft", true);
        tag.putString("draftId", UUID.randomUUID().toString());
        describePublished(tag,previous);
        tag.putString("revision", baseRevision);
        return tag;
    }

    private static void describePublished(CompoundTag draft,CompoundTag published){
        draft.putBoolean("boundaryChanged",published!=null&&!draft.getString("shape").equals(published.getString("shape")));
        draft.putBoolean("publishedDetail",published!=null&&published.contains("sceneRelief")&&published.contains("groundRelief"));
    }

    public static void refreshActive(ServerPlayer player) {
        String id = ACTIVE.get(player.getUUID());
        if (id == null) return;
        if (AtlasRegionRegistry.entry(id) != null && (player.isCreative() || player.hasPermissions(2)
                || AtlasVisibilityService.visibleFor(player).contains(id))) download(player,id);
        else ACTIVE.remove(player.getUUID());
    }
    private static void download(ServerPlayer p,String id){
        try{
            boolean author = p.isCreative() || p.hasPermissions(2);
            if (!author && !AtlasVisibilityService.visibleFor(p).contains(id)) return;
            Path file=file(p,id);
            CompoundTag published=Files.exists(file)?NbtIo.readCompressed(file.toFile()):null;
            if (author && Files.exists(draft(file))) {
                var prepared = NbtIo.readCompressed(draft(file).toFile());
                var region = AtlasRegionRegistry.entry(id);
                String head = revision(published);
                describePublished(prepared,published);
                if (head.equals(prepared.getString("baseRevision")) && prepared.getString("shape").equals(
                        PresentationSpec.shape(region.dimension(),region.layer(),region.outline()))) {
                    prepared.putString("revision",head);
                    send(2,id,prepared,p);
                    return;
                }
            }
            if(published==null){
                AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new AreaTerrainMessage(3,id,0,0,1,new byte[0]));return;
            }
            var view = visibleTerrain(published, AtlasRegionRegistry.entry(id), AtlasRegionRegistry.entries(),
                    AtlasVisibilityService.visibleFor(p), p.isCreative() || p.hasPermissions(2));
            var delivery = view.data();
            send(2,id,delivery,p);
        }catch(Exception error){
            com.mojang.logging.LogUtils.getLogger().error("读取区域底图失败 area={}",id,error);
            downloadFailed(p,id);
        }
    }
    record TerrainView(CompoundTag data, List<AtlasRegionRegistry.Entry> hidden) {}
    static TerrainView visibleTerrain(CompoundTag stored, AtlasRegionRegistry.Entry region,
                                      Collection<AtlasRegionRegistry.Entry> entries, Set<String> visible, boolean author) {
            TerrainSurvey data=new TerrainSurvey();data.load(stored);
            double minX=region.outline().stream().mapToDouble(v->v[0]).min().orElse(0),maxX=region.outline().stream().mapToDouble(v->v[0]).max().orElse(0);
            double minZ=region.outline().stream().mapToDouble(v->v[1]).min().orElse(0),maxZ=region.outline().stream().mapToDouble(v->v[1]).max().orElse(0);
            var hidden=entries.stream().filter(r->r.dimension().equals(region.dimension())&&r.layer()==region.layer()
                    &&!author&&!visible.contains(r.id())&&(!r.parent().isEmpty()?r.childLocksContent():true)
                    &&MapPolygon.intersectsRect(r.outline(),minX,minZ,maxX,maxZ)).toList();
            var filtered=data.filtered((x,z)->MapPolygon.contains(region.outline(),x,z)
                    &&hidden.stream().noneMatch(r -> MapPolygon.contains(r.outline(),x,z)
                            || (Math.floorMod((int)Math.floor(x),4)==2 && Math.floorMod((int)Math.floor(z),4)==2
                            && MapPolygon.intersectsRect(r.outline(),x-2,z-2,x+2,z+2))));
            CompoundTag delivery=filtered.save();
            delivery.putString("revision",revision(stored));
            if(author)delivery.putString("shape",stored.getString("shape"));
            boolean changed=!stored.getString("shape").equals(PresentationSpec.shape(region.dimension(),region.layer(),region.outline()));
            delivery.putBoolean("boundaryChanged",changed);
            delivery.putBoolean("complete",stored.getBoolean("complete")&&!changed);
            InkStyle.read(stored).write(delivery);
            return new TerrainView(delivery, hidden);
    }
    static void cancelUploads(UUID id){ASSEMBLIES.keySet().removeIf(k->k.startsWith(id+"/"));}
    public static void forget(UUID id){PLANAR_CLIENTS.remove(id);DETAIL_CLIENTS.remove(id);ACTIVE.remove(id);cancelUploads(id);}
    public static void clearTerrain(){ASSEMBLIES.keySet().removeIf(k->k.startsWith("client/2/"));}
    public static void clearClient(){ASSEMBLIES.keySet().removeIf(k->k.startsWith("client/"));}
}
