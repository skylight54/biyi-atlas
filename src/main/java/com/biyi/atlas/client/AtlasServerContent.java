package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasPlace;
import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.net.RegionGeometryMessage;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务端下发的**区域几何**（A6 第②步）。
 *
 * <p>收到后写进 {@link AtlasContent} 的**内存视图**（不写盘、不覆盖作者数据）：
 * 联机玩家即使没有作者的 {@code content.json}，也能看到区域边界/层级/名称。
 * 作者模式下这些几何仍与本地内容合并展示。</p>
 */
public final class AtlasServerContent {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 当前连接的服务端区域（不参与本地保存，避免把服务端下的数据写回作者文件）。 */
    private static final Map<String,AtlasRegion> SERVER_REGIONS = new LinkedHashMap<>();
    private static final java.util.Map<String,List<net.minecraft.core.BlockPos>> entrances = new java.util.HashMap<>();
    static List<net.minecraft.core.BlockPos> entrances(AtlasRegion region) {
        return AtlasAuthoring.confirmed() ? region.entranceMarks() : entrances.getOrDefault(region.id(), List.of());
    }

    private static final java.util.Map<String,java.util.SortedMap<Integer,AtlasRegion.LocalFloor>> localFloors = new java.util.HashMap<>();
    static List<AtlasRegion.LocalFloor> localFloors(AtlasRegion region) {
        if(AtlasAuthoring.confirmed() || !AtlasServerView.authoritative())return region.localFloors();
        var floors=localFloors.get(region.id());
        return floors==null?List.of():List.copyOf(floors.values());
    }

    private static final java.util.Map<String,String> models=new java.util.HashMap<>();
    static String modelRevision(String region){return models.get(region);}

    private AtlasServerContent() {
    }
    private static List<RegionGeometryMessage.Payload> pendingRegions;
    private static final java.util.Set<String> hiddenNames=new java.util.HashSet<>();
    static boolean conceal(AtlasRegion r){
        return r.isChild()&&(!r.pass().showLockedName()||!AtlasAuthoring.confirmed()&&hiddenNames.contains(r.id()));
    }
    private record Pending(String json,boolean reset){}
    private static final List<Pending> pendingElements=new ArrayList<>();
    public static void flushPending(){
        if(pendingRegions!=null){var p=pendingRegions;pendingRegions=null;applyRegions(p);}
        var batches=new ArrayList<>(pendingElements);pendingElements.clear();
        for(var p:batches)applyElements(p.json(),p.reset());
    }

    public static void applyRegions(List<RegionGeometryMessage.Payload> payloads) {
        if(!AtlasAuthoring.known()){pendingRegions=List.copyOf(payloads);return;}
        List<AtlasRegion> built = new ArrayList<>(payloads.size());
        for (RegionGeometryMessage.Payload payload : payloads) {
            if (payload.outline().size() < 3) {
                continue;
            }
            built.add(new AtlasRegion(
                    payload.id(),
                    payload.name(),
                    java.util.Optional.ofNullable(ResourceLocation.tryParse(payload.dimension())).orElseGet(() -> net.minecraft.world.level.Level.OVERWORLD.location()),
                    payload.layer(),
                    new ArrayList<>(payload.outline()),
                    payload.lineRgb(),
                    payload.fillRgb(),
                    payload.fillAlpha(),
                    payload.labelText(),
                    payload.labelX(),
                    payload.labelZ(),
                    payload.showOutlineWhenLocked(),
                    payload.unlockType(),
                    payload.unlockId(),
                    payload.defaultUnlocked(),
                    payload.image(),
                    new ArrayList<>(),
                    payload.parent(),
                    payload.mapArea(),
                    payload.childLocksContent()).withModelSlot(payload.modelSlot()).withPass(new com.biyi.atlas.map.RegionPass("","",true,payload.unlockHint())));
        }
        AtlasContent content = AtlasContent.get();
        if(AtlasAuthoring.allowed())content.removeServerRegions(new ArrayList<>(SERVER_REGIONS.keySet()));
        else content.discardRemoteView(new ArrayList<>(SERVER_REGIONS.keySet()),java.util.List.of(),java.util.List.of());
        SERVER_REGIONS.clear();
        int added = 0;
        for (AtlasRegion region : built) {
            if(!AtlasAuthoring.allowed()){
                content.acceptServerRegion(region);SERVER_REGIONS.put(region.id(),region);added++;continue;
            }
            if (content.addServerRegion(region)) {
                SERVER_REGIONS.put(region.id(),region);   // 只记录"确实由服务端加进来的"，本地已有的不动
                added++;
            }
        }
        LOGGER.info("[BiyiAtlas] 收到服务端区域几何：{} 个区域（新增 {}，其余本地已有则保留本地版本）",
                built.size(), added);
    }

    private static final Map<String,AtlasPlace> SERVER_PLACES = new LinkedHashMap<>();

    /** 应用服务端下发的地标（已按本玩家过滤；reset=true 时先清上一轮）。 */
    public static void applyElements(String json, boolean reset) {
        if(!AtlasAuthoring.known()){
            if(reset)pendingElements.clear();
            if(pendingElements.size()<256)pendingElements.add(new Pending(json,reset));return;
        }
        AtlasContent content = AtlasContent.get();
        if (reset) {
            PlayerMarkers.clear();
            entrances.clear();
            models.clear();
            localFloors.clear();hiddenNames.clear();
            if(!AtlasAuthoring.allowed())content.discardRemoteView(java.util.List.of(),java.util.List.of(),new ArrayList<>(SERVER_PLACES.keySet()));
            content.clearServerElements(java.util.List.of(), new ArrayList<>(SERVER_PLACES.keySet()));
            SERVER_PLACES.clear();
        }
        if (json == null || json.isEmpty()) {
            return;
        }
        com.google.gson.JsonArray array;
        try {
            array = com.google.gson.JsonParser.parseString(json).getAsJsonArray();
        } catch (Exception error) {
            LOGGER.warn("[BiyiAtlas] 解析服务端元素失败: {}", error.toString());
            return;
        }
        int places = 0;
        for (com.google.gson.JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            com.google.gson.JsonObject object = element.getAsJsonObject();
            String kind = net.minecraft.util.GsonHelper.getAsString(object, "kind", "");
            if("questSource".equals(kind)&&AtlasAuthoring.confirmed()){
                PlayerMarkers.resetCatalog();
                PlayerMarkers.questStatus=object.get("status").getAsString();
            }else if("questLink".equals(kind)&&AtlasAuthoring.confirmed()){
                PlayerMarkers.autoLinks.computeIfAbsent(object.get("key").getAsString(),k->new java.util.HashMap<>())
                        .put(object.get("id").getAsInt(),object.get("role").getAsString());
                PlayerMarkers.catalogRevision++;
            }else if("questEntry".equals(kind)&&AtlasAuthoring.confirmed()){
                int id=object.get("id").getAsInt();
                PlayerMarkers.quests.put(id,object.get("title").getAsString());
                if(object.has("incoming")){
                    var ids=new java.util.ArrayList<Integer>();
                    for(var parent:object.getAsJsonArray("incoming"))ids.add(parent.getAsInt());
                    PlayerMarkers.incoming.put(id,java.util.List.copyOf(ids));
                    for(int parent:ids)PlayerMarkers.nextQuest.put(parent,id);
                }
                if(object.has("recipient"))PlayerMarkers.recipients.put(id,object.get("recipient").getAsString());
                if(object.has("instant")&&object.get("instant").getAsBoolean())PlayerMarkers.instant.add(id);
                PlayerMarkers.catalogRevision++;
            } else if("hideLockedName".equals(kind)){
                hiddenNames.add(object.get("region").getAsString());
            } else if ("entrance".equals(kind)) {
                var xyz = object.getAsJsonArray("xyz");
                entrances.computeIfAbsent(object.get("region").getAsString(), key -> new ArrayList<>())
                        .add(new net.minecraft.core.BlockPos(xyz.get(0).getAsInt(),xyz.get(1).getAsInt(),xyz.get(2).getAsInt()));
            } else if ("publishedModel".equals(kind)) {
                String id=net.minecraft.util.GsonHelper.getAsString(object,"region","");
                String revision=net.minecraft.util.GsonHelper.getAsString(object,"revision","");
                if(!id.isEmpty()&&!revision.isEmpty())models.put(id,revision);
            } else if ("localFloor".equals(kind)) {
                try{
                    String owner=object.get("region").getAsString();
                    var floor=new AtlasRegion.LocalFloor(object.get("number").getAsInt(),object.get("name").getAsString(),
                            object.get("minY").getAsInt(),object.get("maxY").getAsInt());
                    localFloors.computeIfAbsent(owner,key->new java.util.TreeMap<>()).put(floor.number(),floor);
                }catch(RuntimeException badFloor){
                    LOGGER.warn("[BiyiAtlas] 无效的服务端楼层定义：{}",badFloor.toString());
                }
            } else if ("npcRemove".equals(kind)) {
                PlayerMarkers.remove(object.get("key").getAsString());
            } else if ("place".equals(kind)) {
                AtlasPlace place = AtlasPlace.fromJson(object);
                if (place == null) {
                    continue;
                }
                PlayerMarkers.permission(place,net.minecraft.util.GsonHelper.getAsBoolean(object,"markerTravel",false));
                if(place.isNpc()){
                    PlayerMarkers.put(place,object.has("npcNameColor")?object.get("npcNameColor").getAsInt():null,
                            net.minecraft.util.GsonHelper.getAsString(object,"questStage",""),
                            net.minecraft.util.GsonHelper.getAsString(object,"questTitle",""),
                            net.minecraft.util.GsonHelper.getAsString(object,"questGroup",""),
                            net.minecraft.util.GsonHelper.getAsInt(object,"npcRuntimeId",0),object);
                    continue;
                }
                SERVER_PLACES.put(place.key(),place);
                if(!AtlasAuthoring.allowed()){content.acceptServerPlace(place);places++;continue;}
                if (content.addServerPlace(place)) {
                    places++;
                }
            }
        }
        LOGGER.debug("[BiyiAtlas] 收到服务端地标 {} 个", places);
    }

    // Resource packs may reload long after login. Reattach only the current connection's
    // filtered objects, leaving live NPCs and quest progress untouched.
    static void restoreAfterReload() {
        if (!AtlasAuthoring.known()) return;
        AtlasContent content = AtlasContent.get();
        if (AtlasAuthoring.confirmed()) {
            SERVER_REGIONS.values().forEach(content::addServerRegion);
            SERVER_PLACES.values().forEach(content::addServerPlace);
        } else {
            SERVER_REGIONS.values().forEach(content::acceptServerRegion);
            SERVER_PLACES.values().forEach(content::acceptServerPlace);
        }
    }

    public static void clear() {
        PlayerMarkers.resetCatalog();
        PlayerMarkers.clear();
        entrances.clear();
        models.clear();
        localFloors.clear();hiddenNames.clear();
        pendingRegions=null;pendingElements.clear();
        AtlasContent.get().removeServerRegions(SERVER_REGIONS.keySet());
        AtlasContent.get().clearServerElements(java.util.List.of(),
                new ArrayList<>(SERVER_PLACES.keySet()));
        SERVER_REGIONS.clear();
        SERVER_PLACES.clear();
    }

    public static int size() {
        return SERVER_REGIONS.size();
    }
}
