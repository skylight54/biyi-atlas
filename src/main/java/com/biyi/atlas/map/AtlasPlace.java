package com.biyi.atlas.map;

import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;

/**
 * 地图上的一个地点。作者用魔杖放置，或写在 places.json 里随整合包分发。
 *
 * @param type   {@link #TYPE_POI} 普通地点（主城/副本/商店…）或 {@link #TYPE_TELEPORT} 传送点
 * @param layer  深度层：0 地表（默认）、-1 地下、+1 上层…
 * @param region 所属区域 id（留空时仍检查坐标落入的锁区）
 * @param markerId 稳定标识，旧数据留空时沿用维度、层与名称组成的键
 * @param blockY 可选世界方块高度，独立于地图层
 */
public record AtlasPlace(String name, String type, ResourceLocation dimension, int layer, String region,
                         double x, double z, String icon, int rgb, String description, boolean alwaysLabel,
                         boolean interactive, String markerId, String tags, Integer blockY, NpcBinding binding) {
    public AtlasPlace(String name,String type,ResourceLocation dimension,int layer,String region,double x,double z,
                      String icon,int rgb,String description,boolean alwaysLabel,boolean interactive,String markerId,String tags,Integer blockY){
        this(name,type,dimension,layer,region,x,z,icon,rgb,description,alwaysLabel,interactive,markerId,tags,blockY,NpcBinding.FIXED);
    }
    public AtlasPlace bound(NpcBinding next){
        return new AtlasPlace(name,type,dimension,layer,region,x,z,icon,rgb,description,alwaysLabel,interactive,markerId,tags,blockY,next);
    }
    public static final String TYPE_NPC = "npc";
    public static final String TYPE_MARKER = "author_waypoint";
    public AtlasPlace(String name,String type,ResourceLocation dimension,int layer,String region,
                      double x,double z,String icon,int rgb,String description,boolean alwaysLabel,boolean interactive){
        this(name,type,dimension,layer,region,x,z,icon,rgb,description,alwaysLabel,interactive,"","",null);
    }
    public AtlasPlace {
        markerId = markerId == null ? "" : markerId.strip();
        tags = tags == null ? "" : tags.strip();
    }
    public boolean isNpc(){return TYPE_NPC.equals(type);}
    public String category(){return isNpc()?"NPC":isTeleport()?"传送点":TYPE_MARKER.equals(type)?"路标":"地标";}
    public String coordinates(){
        return "X "+(int)Math.floor(x)+(blockY==null?"":"  Y "+blockY)+"  Z "+(int)Math.floor(z);
    }
    public AtlasPlace identified(String id,String labels,Integer height){
        return new AtlasPlace(name,type,dimension,layer,region,x,z,icon,rgb,description,alwaysLabel,interactive,id,labels,height,binding);
    }

    public static final String TYPE_POI = "poi";
    public static final String TYPE_TELEPORT = "teleport";

    public static AtlasPlace poi(String name, ResourceLocation dimension, int layer, String region,
                                 double x, double z, String icon, int rgb, String description) {
        return new AtlasPlace(name, TYPE_POI, dimension, layer, region, x, z, icon, rgb, description, true, true);
    }

    public static AtlasPlace teleport(String name, ResourceLocation dimension, int layer, String region,
                                      double x, double z, String description) {
        return new AtlasPlace(name, TYPE_TELEPORT, dimension, layer, region, x, z,
                "portal", 0x3F5C9E, description, true, true);
    }

    public boolean isTeleport() {
        return TYPE_TELEPORT.equals(type);
    }

    /** 改所属区域（区域被删时用它把引用置空，避免悬空引用）。 */
    public AtlasPlace withRegion(String newRegion) {
        return new AtlasPlace(name, type, dimension, layer, newRegion, x, z, icon, rgb, description,
                alwaysLabel, interactive,markerId,tags,blockY,binding);
    }

    /** 改名称/描述（编辑界面用）。 */
    public AtlasPlace withBasic(String newName, String newDescription) {
        return new AtlasPlace(newName, type, dimension, layer, region, x, z, icon, rgb, newDescription,
                alwaysLabel, interactive,markerId,tags,blockY,binding);
    }

    /** 是否可交互：false = 纯装饰（玩家不能追踪/传送/规划路线，也不可点选）。 */
    public AtlasPlace withInteractive(boolean newInteractive) {
        return new AtlasPlace(name, type, dimension, layer, region, x, z, icon, rgb, description,
                alwaysLabel, newInteractive,markerId,tags,blockY,binding);
    }

    /** Retain old resource keys and tombstones until the author edits a legacy record. */
    public String key() {
        if(!markerId.isEmpty()) return "marker:"+markerId;
        return dimension + "|" + layer + "|" + name;
    }

    public JsonObject toJson() {
        JsonObject object = new JsonObject();
        object.addProperty("name", name);
        object.addProperty("type", type);
        object.addProperty("dimension", dimension.toString());
        object.addProperty("layer", layer);
        object.addProperty("region", region == null ? "" : region);
        object.addProperty("x", x);
        object.addProperty("z", z);
        object.addProperty("icon", icon);
        object.addProperty("color", String.format("%06X", rgb & 0xFFFFFF));
        object.addProperty("description", description);
        object.addProperty("alwaysLabel", alwaysLabel);
        object.addProperty("interactive", interactive);
        if(!markerId.isEmpty())object.addProperty("markerId",markerId);
        if(!tags.isEmpty())object.addProperty("tags",tags);
        if(blockY!=null)object.addProperty("blockY",blockY);
        if(isNpc()&&!binding.equals(NpcBinding.FIXED))object.add("npcBinding",binding.json());
        return object;
    }

    public static AtlasPlace fromJson(JsonObject object) {
        ResourceLocation dimension = ResourceLocation.tryParse(
                GsonHelper.getAsString(object, "dimension", "minecraft:overworld"));
        if (dimension == null) {
            return null;
        }
        return new AtlasPlace(
                GsonHelper.getAsString(object, "name", "地点"),
                GsonHelper.getAsString(object, "type", TYPE_POI),
                dimension,
                GsonHelper.getAsInt(object, "layer", 0),
                GsonHelper.getAsString(object, "region", ""),
                GsonHelper.getAsDouble(object, "x", 0.0D),
                GsonHelper.getAsDouble(object, "z", 0.0D),
                GsonHelper.getAsString(object, "icon", "flag"),
                parseRgb(GsonHelper.getAsString(object, "color", "8C4A44")),
                GsonHelper.getAsString(object, "description", ""),
                !object.has("alwaysLabel") || object.get("alwaysLabel").getAsBoolean(),
                !object.has("interactive") || object.get("interactive").getAsBoolean(),
                GsonHelper.getAsString(object,"markerId",""), GsonHelper.getAsString(object,"tags",""),
                object.has("blockY")?object.get("blockY").getAsInt():null,NpcBinding.read(object));
    }

    public static int parseRgb(String text) {
        String hex = text.startsWith("#") ? text.substring(1) : text;
        if (hex.length() == 8) {
            hex = hex.substring(2);
        }
        try {
            return Integer.parseInt(hex, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return 0x8C4A44;
        }
    }
}
