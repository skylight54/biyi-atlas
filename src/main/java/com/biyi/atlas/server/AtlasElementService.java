package com.biyi.atlas.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.GsonHelper;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 按玩家筛选可见地标、任务与已发布模型。
 * <p>输出按约 16 KB 一批的多段 JSON 字符串，避免单个网络包过大。</p>
 */
public final class AtlasElementService {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int BATCH_CHARS = 16 * 1024;

    private AtlasElementService() {
    }

    /** 一批一批的元素 JSON（每批是一个 JSON 数组字符串）。 */
    public static List<String> buildBatches(ServerPlayer player) {
        return buildBatches(player,false);
    }

    public static List<String> buildBatches(ServerPlayer player,boolean subscribe) {
        List<String> batches = new ArrayList<>();
        if (player == null) {
            return batches;
        }
        MinecraftServer server = player.server;
        AtlasRegionRegistry.refreshIfStale(server);
        String text = AtlasRegionRegistry.rawContentText(server);
        JsonObject root=new JsonObject();
        if(text!=null && !text.isEmpty()){
            try{root=GsonHelper.parse(text);}
            catch(Exception error){LOGGER.warn("[BiyiAtlas] 解析服务端内容失败: {}",error.toString());}
        }
        Set<String> visible = AtlasVisibilityService.visibleFor(player);
        List<JsonElement> out = new ArrayList<>();
        JsonElement regions = section(root, "Regions", "regions");
        if (regions != null && regions.isJsonArray()) for (var item : regions.getAsJsonArray()) {
            if (!item.isJsonObject()) continue;
            var region = item.getAsJsonObject();
            String owner = GsonHelper.getAsString(region, "id", "");
            if(!GsonHelper.getAsBoolean(region,"showLockedName",true)&&!GsonHelper.getAsString(region,"parent","").isBlank()){
                var flag=new JsonObject();flag.addProperty("kind","hideLockedName");flag.addProperty("region",owner);out.add(flag);
            }
            if (!visible.contains(owner)) continue;
            if (!GsonHelper.getAsString(region,"parent","").isBlank() && region.has("localFloors") && region.get("localFloors").isJsonArray()){
                for(var floor:region.getAsJsonArray("localFloors")){
                    if(!floor.isJsonObject())continue;
                    var entry=floor.getAsJsonObject().deepCopy();
                    entry.addProperty("kind","localFloor");
                    entry.addProperty("region",owner);
                    out.add(entry);
                }
            }
            if(!region.has("entranceMarks") || !region.get("entranceMarks").isJsonArray())continue;
            String dimension=GsonHelper.getAsString(region,"dimension","minecraft:overworld");
            int layer=GsonHelper.getAsInt(region,"layer",0);
            for (var mark : region.getAsJsonArray("entranceMarks")) {
                if(!mark.isJsonArray() || mark.getAsJsonArray().size()!=3)continue;
                var xyz = mark.getAsJsonArray();
                boolean numeric=true;
                for(var coordinate:xyz)numeric &= coordinate.isJsonPrimitive() && coordinate.getAsJsonPrimitive().isNumber();
                if(!numeric)continue;
                String inner = innermostRegion(xyz.get(0).getAsInt()+.5, xyz.get(2).getAsInt()+.5,dimension,layer);
                if (inner != null && !visible.contains(inner)) continue;
                var entry = new JsonObject();
                entry.addProperty("kind", "entrance");
                entry.addProperty("region", owner);
                entry.add("xyz", xyz);
                out.add(entry);
            }
        }

        for(var region:AtlasRegionRegistry.entries()){
            if(region.layer()!=0 || !visible.contains(region.id()))continue;
            String revision=RegionModelServer.revision(server,region);
            if(revision.isEmpty())continue;
            var item=new JsonObject();item.addProperty("kind","publishedModel");
            item.addProperty("region",region.id());item.addProperty("revision",revision);out.add(item);
        }

        var audience=new NpcAudience(root,visible);
        JsonElement places = section(root, "Places", "places");
        if (places != null && places.isJsonArray()) {
            for (JsonElement item : places.getAsJsonArray()) {
                if (!item.isJsonObject()) {
                    continue;
                }
                JsonObject place = item.getAsJsonObject().deepCopy();
                if("npc".equals(GsonHelper.getAsString(place,"type",""))){
                    audience.include(player,com.biyi.atlas.map.AtlasPlace.fromJson(place),out);
                    continue;
                }
                String region = GsonHelper.getAsString(place, "region", "");
                if (!region.isEmpty() && !visible.contains(region)) {
                    continue;
                }
                // 关键：还要按**坐标**判一次（元素可能挂在父区域上，但实际落在未解锁的子区域里）
                double px = GsonHelper.getAsDouble(place, "x", 0.0D);
                double pz = GsonHelper.getAsDouble(place, "z", 0.0D);
                String innermost = innermostRegion(px, pz,GsonHelper.getAsString(place,"dimension","minecraft:overworld"),
                        GsonHelper.getAsInt(place,"layer",0));
                if (innermost != null && !innermost.isEmpty() && !visible.contains(innermost)) {
                    continue;
                }
                place.addProperty("kind", "place");
                place.addProperty("markerTravel",audience.permitsTravel(GsonHelper.getAsString(place,"tags","")));
                out.add(place);
            }
        }

        if(subscribe)audience.install(player);
        // 分批
        JsonArray batch = new JsonArray();
        int size = 2;
        for (JsonElement element : out) {
            int elementSize = element.toString().length();
            if (size + elementSize > BATCH_CHARS && batch.size() > 0) {
                batches.add(batch.toString());
                batch = new JsonArray();
                size = 2;
            }
            batch.add(element);
            size += elementSize + 1;
        }
        if (batch.size() > 0) {
            batches.add(batch.toString());
        }
        return batches;
    }

    /** Read the published project on explicit admin request only. A prefix must identify just one quest. */
    public static java.util.Map<String,Integer> dualQuests(MinecraftServer server){
        AtlasRegionRegistry.refreshIfStale(server);
        var result=new java.util.TreeMap<String,Integer>();
        String text=AtlasRegionRegistry.rawContentText(server);
        if(text==null||text.isBlank())return result;
        var places=section(GsonHelper.parse(text),"Places","places");
        if(places==null)return result;
        for(var item:places.getAsJsonArray()){
            var p=com.biyi.atlas.map.AtlasPlace.fromJson(item.getAsJsonObject());
            if(p==null||!p.isNpc()||p.binding().mode()!=com.biyi.atlas.map.NpcBinding.Mode.STORY)continue;
            var quest=p.binding().quest();
            if(quest.source()!=com.biyi.atlas.map.QuestDisplay.Source.DUAL)continue;
            if(!p.binding().valid())throw new IllegalArgumentException("无效的任务绑定 "+p.name());
            var existing=result.putIfAbsent(quest.prefix(),quest.id());
            if(existing!=null&&existing!=quest.id())throw new IllegalArgumentException("多个任务共用前缀 "+quest.prefix());
        }
        return result;
    }

    static JsonElement section(JsonObject root, String newKey, String legacyKey) {
        if (root.has(newKey) && root.get(newKey).isJsonObject()) {
            JsonObject section = root.getAsJsonObject(newKey);
            if (section.has("list")) {
                return section.get("list");
            }
        }
        return root.get(legacyKey);
    }

    /** 坐标处**最内层**区域 id（没有则 null）。 */
    public static String innermostRegion(double x, double z) {
        return innermostRegion(x,z,null,0);
    }
    static String innermostRegion(double x,double z,String dimension,int layer) {
        String best = null;
        int bestDepth = -1;
        for (AtlasRegionRegistry.Entry entry : AtlasRegionRegistry.entries()) {
            if(dimension!=null && (!dimension.equals(entry.dimension()) || layer!=entry.layer()))continue;
            List<double[]> outline = entry.outline();
            if (outline.size() < 3 || !contains(outline, x, z)) {
                continue;
            }
            int depth = AtlasRegionRegistry.ancestors(entry.id()).size();
            if (depth > bestDepth) {
                bestDepth = depth;
                best = entry.id();
            }
        }
        return best;
    }

    static boolean contains(List<double[]> outline, double x, double z) {
        boolean inside = false;
        for (int i = 0, j = outline.size() - 1; i < outline.size(); j = i++) {
            double xi = outline.get(i)[0];
            double zi = outline.get(i)[1];
            double xj = outline.get(j)[0];
            double zj = outline.get(j)[1];
            if ((zi > z) != (zj > z) && x < (xj - xi) * (z - zi) / (zj - zi) + xi) {
                inside = !inside;
            }
        }
        return inside;
    }

    /** 供日志/调试：某玩家可见的元素数量。 */
    public static Set<String> visibleRegionIds(ServerPlayer player) {
        return new LinkedHashSet<>(AtlasVisibilityService.visibleFor(player));
    }
}
