package com.biyi.atlas.map;

import net.minecraft.nbt.CompoundTag;

/** Optional mapY records the projected surface hit of a private pin. It is not a safe teleport height. */
public record AtlasWaypoint(String name, String type, int layer, double x, double z, String icon,
                            String description, Double mapY) {
    public AtlasWaypoint(String name,String type,int layer,double x,double z,String icon,String description){
        this(name,type,layer,x,z,icon,description,null);
    }
    public AtlasWaypoint {
        if(mapY!=null&&!Double.isFinite(mapY))mapY=null;
    }

    public static final String DEFAULT_ICON = "pin";

    public static AtlasWaypoint of(String name, double x, double z) {
        return new AtlasWaypoint(name, WaypointType.CUSTOM.name(), 0, x, z, DEFAULT_ICON, "");
    }

    public WaypointType waypointType() {
        return WaypointType.byId(type);
    }

    /** 显示用图标：作者指定的 icon 优先，否则用类型自带图标。 */
    public String displayIcon() {
        if (icon != null && !icon.isEmpty()) {
            return icon;
        }
        return waypointType().icon();
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("name", name);
        tag.putString("type", type);
        tag.putInt("layer", layer);
        tag.putDouble("x", x);
        tag.putDouble("z", z);
        if(mapY!=null)tag.putDouble("mapY",mapY);
        tag.putString("icon", icon);
        tag.putString("description", description);
        return tag;
    }

    public static AtlasWaypoint load(CompoundTag tag) {
        return new AtlasWaypoint(
                tag.getString("name"),
                tag.contains("type") ? tag.getString("type") : WaypointType.CUSTOM.name(),
                tag.contains("layer") ? tag.getInt("layer") : 0,
                tag.getDouble("x"),
                tag.getDouble("z"),
                tag.contains("icon") ? tag.getString("icon") : DEFAULT_ICON,
                tag.contains("description") ? tag.getString("description") : "",
                tag.contains("mapY",net.minecraft.nbt.Tag.TAG_ANY_NUMERIC)?tag.getDouble("mapY"):null);
    }
}
