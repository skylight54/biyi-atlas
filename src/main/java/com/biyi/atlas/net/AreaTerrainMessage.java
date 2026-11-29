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
    private record Assembly(int total,long created,Map<Integer,byte[]> parts){}
    // 集成服务端的客户端/服务端线程共享类静态字段，传输池必须支持并发。
    private static final Map<String,Assembly> ASSEMBLIES=new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<UUID,String> ACTIVE=new HashMap<>();
    private static final Map<String,String> HEADS = new HashMap<>();
    private static final Map<String,UUID> PENDING = new HashMap<>();

    public static void resetRevisions() { HEADS.clear(); PENDING.clear(); }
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
    public static void request(String area){AtlasNetwork.CHANNEL.sendToServer(new AreaTerrainMessage(0,area,0,0,1,new byte[0]));}
    public static void publish(String area,CompoundTag tag){
        String head = HEADS.get(area);
        if (head == null) throw new IllegalStateException("请先选择区域并等候当前底图版本");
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
    public static void publishArt(String area,CompoundTag tag){send(6,area,tag,null);}
    public static void selectArt(String area,String id){AtlasNetwork.CHANNEL.sendToServer(new AreaTerrainMessage(8,area,0,0,1,id.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
    public static void prepare(String area){AtlasNetwork.CHANNEL.sendToServer(new AreaTerrainMessage(4,area,0,0,1,new byte[0]));}
    public static void cancelPrepare(){AtlasNetwork.CHANNEL.sendToServer(new AreaTerrainMessage(5,"",0,0,1,new byte[0]));}
    public static void progress(ServerPlayer player,String area,String text){
        AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),new AreaTerrainMessage(7,area,0,0,1,text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    public static void encode(AreaTerrainMessage m,FriendlyByteBuf b){
        b.writeByte(m.mode);b.writeUtf(m.area,256);b.writeInt(m.transfer);b.writeVarInt(m.index);b.writeVarInt(m.total);b.writeByteArray(m.payload);
    }
    public static AreaTerrainMessage decode(FriendlyByteBuf b){return new AreaTerrainMessage(b.readUnsignedByte(),b.readUtf(256),b.readInt(),b.readVarInt(),b.readVarInt(),b.readByteArray(CHUNK));}
    private static void send(int mode,String area,CompoundTag tag,ServerPlayer player){
        try{
            ByteArrayOutputStream out=new ByteArrayOutputStream();NbtIo.writeCompressed(tag,out);
            byte[] bytes=out.toByteArray();int count=(bytes.length+CHUNK-1)/CHUNK;
            if(count>MAX_PARTS)throw new IOException("区域底图过大，请拆分区域");
            int id=java.util.concurrent.ThreadLocalRandom.current().nextInt();
            for(int i=0;i<count;i++){
                var m=new AreaTerrainMessage(mode,area,id,i,count,Arrays.copyOfRange(bytes,i*CHUNK,Math.min(bytes.length,(i+1)*CHUNK)));
                if(player==null)AtlasNetwork.CHANNEL.sendToServer(m);
                else AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),m);
            }
        }catch(Exception e){
            if(player!=null)player.displayClientMessage(net.minecraft.network.chat.Component.literal("区域底图传输失败："+e.getMessage()),false);
            else throw new IllegalStateException("区域底图传输失败："+e.getMessage(),e);
        }
    }
    public static void handle(AreaTerrainMessage m,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();boolean server=ctx.getDirection().getReceptionSide().isServer();
        ctx.enqueueWork(()->{
            ServerPlayer player=ctx.getSender();
            if(server){
                if(player==null||m.mode==2)return;
                if(m.mode==5){RegionPreparation.cancel(player);return;}
                AtlasRegionRegistry.refreshIfStale(player.server);
                var area=AtlasRegionRegistry.entry(m.area);
                if(area==null||!area.mapArea()){
                    if(m.mode==4)progress(player,m.area,"加载失败：请先设为地图范围");
                    if(m.mode==1 && m.index==0)AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new AreaTerrainMessage(10,m.area,m.transfer,0,1,new byte[0]));
                    if(m.mode==1 && m.index==0)player.displayClientMessage(net.minecraft.network.chat.Component.literal("区域定义尚未同步或不是地图范围，请稍后重新发布"),false);
                    return;
                }
                if(m.mode==4){if(!player.isCreative()&&!player.hasPermissions(2))return;ACTIVE.put(player.getUUID(),m.area);
                    var task = RegionPreparation.progress(player);
                    if (task != null && task.area().equals(m.area) && (task.state()==RegionPreparation.State.PAUSED || task.state()==RegionPreparation.State.PARTIAL))
                        RegionPreparation.resume(player,task.task());
                    else RegionPreparation.start(player,m.area);return;}
                if(m.mode==8){
                    try{PresentationStore.select(player,m.area,new String(m.payload,java.nio.charset.StandardCharsets.UTF_8));
                        for(var online:player.server.getPlayerList().getPlayers())if(m.area.equals(ACTIVE.get(online.getUUID())))download(online,m.area);
                    }catch(Exception error){player.displayClientMessage(net.minecraft.network.chat.Component.literal("切换方案失败："+error.getMessage()),false);}
                    return;
                }
                if(m.mode==0){

                    if(!player.isCreative()&&!player.hasPermissions(2)&&!AtlasVisibilityService.visibleFor(player).contains(m.area))return;
                    ACTIVE.put(player.getUUID(),m.area);download(player,m.area);return;
                }
                if(m.mode!=1&&m.mode!=6)return;
                if(!player.isCreative()&&!player.hasPermissions(2)){
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal("底图发布被拒绝：需要创造模式或权限等级2"),false);return;
                }
            }else if(m.mode==10){PENDING.remove(m.area); HEADS.remove(m.area); return;}
            else if(m.mode==7){
                String status = new String(m.payload,java.nio.charset.StandardCharsets.UTF_8);
                com.biyi.atlas.client.AtlasMapSession.preparation(status);
                return;
            }
            else if(m.mode==3){HEADS.put(m.area, ProjectRevision.EMPTY);com.biyi.atlas.client.AtlasMapSession.unpublished(m.area);return;}
            else if(m.mode!=2&&m.mode!=9)return;
            if(!server&&m.mode!=9){var active=com.biyi.atlas.client.AtlasMapSession.active();if(active==null||!active.id().equals(m.area))return;}
            String key=(server?player.getUUID():"client")+"/"+m.mode+"/"+m.area+"/"+m.transfer;
            ASSEMBLIES.entrySet().removeIf(e->System.currentTimeMillis()-e.getValue().created>30000);
            if(m.total<1||m.total>MAX_PARTS||m.index<0||m.index>=m.total||m.payload.length>CHUNK)return;
            if(!ASSEMBLIES.containsKey(key)&&ASSEMBLIES.size()>=16)return;
            var a=ASSEMBLIES.computeIfAbsent(key,k->new Assembly(m.total,System.currentTimeMillis(),new HashMap<>()));
            if(a.total!=m.total){ASSEMBLIES.remove(key);return;}
            a.parts.put(m.index,m.payload);if(a.parts.size()!=m.total)return;
            ASSEMBLIES.remove(key);
            try{
                ByteArrayOutputStream out=new ByteArrayOutputStream();for(int i=0;i<m.total;i++)out.writeBytes(a.parts.get(i));
                byte[] raw;
                try(var in=new java.util.zip.GZIPInputStream(new ByteArrayInputStream(out.toByteArray()))){raw=in.readNBytes(MAX_RAW+1);}
                if(raw.length>MAX_RAW)return;
                CompoundTag tag=NbtIo.read(new DataInputStream(new ByteArrayInputStream(raw)),new NbtAccounter(32L*1024*1024));
                if(!server&&m.mode==9){
                    PublishClient.install(new String(tag.getByteArray("project"),java.nio.charset.StandardCharsets.UTF_8),tag.getString("revision"));return;
                }
                if(server&&m.mode==6){
                    PresentationStore.store(player,m.area,tag);
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal("展示成品图已发布："+m.area),false);
                    for(var online:player.server.getPlayerList().getPlayers())if(m.area.equals(ACTIVE.get(online.getUUID())))download(online,m.area);
                    return;
                }
                if(server){
                    commitTerrain(player, m.area, tag);
                } else {
                    if (tag.contains("revision")) HEADS.put(m.area, tag.getString("revision"));
                    com.biyi.atlas.client.AtlasMapSession.receive(m.area,tag);
                }
            }catch(Exception e){
                com.mojang.logging.LogUtils.getLogger().error("区域底图处理失败 area={} mode={}",m.area,m.mode,e);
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
                reply(player, area, operation, AreaPublishReceipt.Outcome.PUBLISHED, history.getString(key), "");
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
            var data = new TerrainSurvey();
            boolean sameShape = stored != null && shape.equals(stored.getString("shape"));
            if (useDraft) {
                if (sameShape && !prepared.getBoolean("complete")) data.load(stored);
                var projected = new TerrainSurvey();
                projected.load(prepared);
                data.mergeFrom(projected);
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
            String version = UUID.randomUUID().toString();
            history.putString(key, version);
            next.put("operations", history);
            next.putString("revision", version);
            next.putString("shape", shape);
            next.putBoolean("complete", (useDraft && prepared.getBoolean("complete")) || (sameShape && stored.getBoolean("complete")));
            writeTag(path,next);
            reply(player, area, operation, AreaPublishReceipt.Outcome.PUBLISHED, version, "");
            for (var online : player.server.getPlayerList().getPlayers())
                if (area.equals(ACTIVE.get(online.getUUID()))) download(online,area);
        } catch (Exception error) {
            reply(player, area, operation, AreaPublishReceipt.Outcome.FAILED, head, "保存失败：" + error.getMessage());
        }
    }

    private static void reply(ServerPlayer player, String area, UUID operation, AreaPublishReceipt.Outcome outcome, String head, String reason) {
        AuthoringUploadMessage.receipt(player, new AreaPublishReceipt(operation.toString(), area, outcome, head, reason));
    }

    public static String terrainRevision(ServerPlayer player, String id) throws IOException {
        return terrainRevision(file(player,id));
    }

    private static String terrainRevision(Path path) throws IOException {
        return revision(Files.exists(path) ? NbtIo.readCompressed(path.toFile()) : null);
    }

    /** Persist the author's cumulative projection before releasing its source tiles. */
    public static void storePrepared(ServerPlayer player, String id, TerrainSurvey data,
                                     String baseRevision, boolean complete) throws IOException {
        var area = AtlasRegionRegistry.entry(id);
        if (area == null || (!player.isCreative() && !player.hasPermissions(2)))
            throw new IOException("区域或编辑权限已改变");
        var tag = persistDraft(file(player,id), PresentationSpec.shape(area.dimension(),area.layer(),area.outline()),
                data, baseRevision, complete);
        if (id.equals(ACTIVE.get(player.getUUID()))) send(2,id,tag,player);
    }

    static CompoundTag persistDraft(Path published, String shape, TerrainSurvey data,
                                    String baseRevision, boolean complete) throws IOException {
        if (!terrainRevision(published).equals(baseRevision))
            throw new java.util.ConcurrentModificationException("发布版本已改变，请重新采样");
        var tag = data.save();
        tag.putString("shape", shape);
        tag.putString("baseRevision", baseRevision);
        tag.putBoolean("complete", complete);
        tag.putBoolean("draft", true);
        tag.putString("revision", baseRevision);
        writeTag(draft(published), tag);
        return tag;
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
            if (author && Files.exists(draft(file))) {
                var prepared = NbtIo.readCompressed(draft(file).toFile());
                var region = AtlasRegionRegistry.entry(id);
                String head = revision(Files.exists(file) ? NbtIo.readCompressed(file.toFile()) : null);
                if (head.equals(prepared.getString("baseRevision")) && prepared.getString("shape").equals(
                        PresentationSpec.shape(region.dimension(),region.layer(),region.outline()))) {
                    prepared.putString("revision",head);
                    send(2,id,prepared,p);
                    return;
                }
            }
            if(!Files.exists(file)){
                AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new AreaTerrainMessage(3,id,0,0,1,new byte[0]));return;
            }
            CompoundTag stored=NbtIo.readCompressed(file.toFile());
            var view = visibleTerrain(stored, AtlasRegionRegistry.entry(id), AtlasRegionRegistry.entries(),
                    AtlasVisibilityService.visibleFor(p), p.isCreative() || p.hasPermissions(2));
            var delivery = view.data();
            var hidden = view.hidden();
            try{com.biyi.atlas.server.PresentationStore.attach(p,id,delivery,hidden);}
            catch(Exception optionalFailure){com.mojang.logging.LogUtils.getLogger().warn("可选展示图读取失败，继续发送保底地形 area={}",id,optionalFailure);}
            send(2,id,delivery,p);
        }catch(Exception error){
            com.mojang.logging.LogUtils.getLogger().error("读取区域底图失败 area={}",id,error);
            p.displayClientMessage(net.minecraft.network.chat.Component.literal("读取区域底图失败："+error.getMessage()),false);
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
            CompoundTag delivery=filtered.save();delivery.putString("revision",revision(stored));delivery.putBoolean("complete",stored.getBoolean("complete")&&stored.getString("shape").equals(PresentationSpec.shape(region.dimension(),region.layer(),region.outline())));
            return new TerrainView(delivery, hidden);
    }
    public static void forget(UUID id){ACTIVE.remove(id);ASSEMBLIES.keySet().removeIf(k->k.startsWith(id.toString()+"/"));}
    public static void clearClient(){ASSEMBLIES.keySet().removeIf(k->k.startsWith("client/"));}
}
