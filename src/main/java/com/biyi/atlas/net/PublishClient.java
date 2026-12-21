package com.biyi.atlas.net;

import com.biyi.atlas.client.AtlasAuthoring;
import com.biyi.atlas.map.AreaPublishReceipt;
import com.biyi.atlas.map.AtlasContent;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import java.util.Arrays;
import java.util.UUID;

/** One outstanding project operation per connection. Only its acknowledgement advances our edit base. */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid = "biyi_atlas", value = net.minecraftforge.api.distmarker.Dist.CLIENT)
public final class PublishClient {
    private static String base;
    private static UUID operation;
    private static byte[] sent, queued, accepted;
    private static java.util.Set<String> retiring=java.util.Set.of();
    private static AreaPublishReceipt last;
    private static String pauseReason;
    private static String pendingExport,pendingPass;
    public static boolean issueWhenSaved(String area){
        if(base==null||!AtlasAuthoring.confirmed()||pendingPass!=null)return false;
        pendingPass=area;
        submit(AtlasContent.get().exportAuthoredBytes());
        flushPass();
        return true;
    }
    private static void flushPass(){
        if(operation!=null||pendingPass==null)return;
        if(AtlasAuthoring.confirmed())AtlasNetwork.sendGiveLicense(pendingPass);
        pendingPass=null;
    }
    private PublishClient() {}

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) { reset(); }

    public static void reset() {
        base = null;
        operation = null;
        queued = sent = accepted = null;
        retiring=java.util.Set.of();
        last = null;
        pauseReason = pendingExport = pendingPass = null;
        AreaTerrainMessage.resetRevisions();
    }
    public static void install(String json, String revision) {
        reset();
        if (!AtlasAuthoring.confirmed()) return;
        if (!json.isEmpty()) {
            AtlasContent.get().installProjectJson(json);
            accepted = AtlasContent.get().exportAuthoredBytes();
        }
        base = revision;
    }
    public static void submit(byte[] content) {
        if (!AtlasAuthoring.confirmed() || base == null) return;
        if (operation != null) {
            queued = content;
            return;
        }
        if (Arrays.equals(accepted, content)) return;
        operation = UUID.randomUUID();
        sent = content;
        retiring=java.util.Set.of();
        try{
            retiring=AtlasContent.get().editHistory().expired();
            if(!retiring.isEmpty()){
                var doc=com.google.gson.JsonParser.parseString(new String(content,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                var names=new com.google.gson.JsonArray();
                retiring.forEach(names::add);
                doc.add(com.biyi.atlas.map.RegionAssets.EXPIRED,names);
                content=doc.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
        }catch(Exception ex){
            retiring=java.util.Set.of();
            com.mojang.logging.LogUtils.getLogger().warn("撤销历史不可读，跳过文件回收",ex);
        }
        AuthoringUploadMessage.sendAll(content, base, operation);
    }
    public static AreaPublishReceipt lastReceipt() { return last; }

    /** Wait for the last queued project write. A rejected or interrupted write cancels the export. */
    public static boolean exportProject(String name, boolean playable) {
        var player = Minecraft.getInstance().player;
        if (player == null || !AtlasAuthoring.confirmed()) return false;
        if (base == null || pendingExport != null) {
            String reason = pauseReason != null ? pauseReason : pendingExport != null ? "已有导出在等待同步" : "请等待工程同步完成";
            player.displayClientMessage(Component.literal("[避役图志] " + reason), false);
            return false;
        }
        submit(AtlasContent.get().exportAuthoredBytes());
        pendingExport = "biyi_atlas project " + (playable ? "export_play " : "export ") + name;
        if (operation != null) player.displayClientMessage(Component.literal("[避役图志] 同步成功后将自动导出"), false);
        flushExport();
        return true;
    }
    private static void flushExport() {
        if (operation != null || pendingExport == null) return;
        var command = pendingExport;
        pendingExport = null;
        var player = Minecraft.getInstance().player;
        if (player != null && AtlasAuthoring.confirmed() && base != null) player.connection.sendCommand(command);
    }
    public static String status(String area) {
        if (pauseReason != null) return pauseReason;
        if (operation != null) return "正在同步工程…";
        if (last == null || (area != null && !area.equals(last.areaId()) && !"project".equals(last.areaId()))) return "";
        return label(last);
    }
    public static String terrainStatus(String area) {
        if (pauseReason != null) return pauseReason;
        if (AreaTerrainMessage.publishing(area)) return "等待服务端确认…";
        if (last == null || !area.equals(last.areaId())) return "";
        return last.reason().isBlank() ? label(last) : last.reason();
    }
    public static boolean paused() { return pauseReason != null; }
    private static String label(AreaPublishReceipt r) {
        boolean project = "project".equals(r.areaId());
        return switch (r.outcome()) {
            case PUBLISHED -> project ? "工程已同步" : "地图已发布";
            case CONFLICT -> project ? "工程版本冲突" : "底图版本冲突";
            case FAILED -> project ? "工程同步失败" : "底图发布失败";
        };
    }
    public static void receive(AreaPublishReceipt receipt) {
        String message = label(receipt);
        if (!receipt.reason().isBlank()) message += " · " + receipt.reason();
        if (operation == null || !"project".equals(receipt.areaId()) || !receipt.operationId().equals(operation.toString())) {
            if (!AreaTerrainMessage.acknowledge(receipt)) return;
        } else {
            UUID completed = operation;
            operation = null;
            if (receipt.outcome() == AreaPublishReceipt.Outcome.PUBLISHED) {
                base = receipt.currentRevision();
                accepted = sent;
                if(!retiring.isEmpty())try{
                    var history=AtlasContent.get().editHistory();
                    var done=history.expired();
                    done.retainAll(retiring);
                    if(com.biyi.atlas.map.RegionAssets.clean(com.biyi.atlas.client.AtlasStorage.dataDir(),done,false))
                        history.acknowledge(done);
                }catch(Exception ex){com.mojang.logging.LogUtils.getLogger().warn("本地缓存清理等待重试",ex);}
                retiring=java.util.Set.of();
                byte[] pending = queued;
                queued = null;
                if (pending != null) submit(pending);
                flushPass();
                flushExport();
            } else {
                base = pendingExport = pendingPass = null;
                pauseReason = label(receipt) + " · 同步暂停，请重进世界";
                try {
                    var path = AtlasContent.get().saveConflict(completed, queued != null ? queued : sent);
                    message += "。本次提交草稿已另存到 " + path;
                } catch (java.io.IOException | RuntimeException failure) {
                    pauseReason = "同步和草稿备份失败，请勿退出";
                    message += "。草稿备份失败，请先保留本地编辑文件";
                    com.mojang.logging.LogUtils.getLogger().warn("Cannot preserve rejected atlas draft", failure);
                }
                queued = sent = null;
            }
        }
        last = receipt;
        var player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(Component.literal("[避役图志] " + message), false);
    }
}
