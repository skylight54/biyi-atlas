package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasPlace;
import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.WaypointType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;

/** Read-only scan. Only explicitly chosen entities become authored map markers. */
public final class NpcScanner {
    private NpcScanner() {}

    static boolean canEdit(){
        var mc=Minecraft.getInstance();
        return mc.level!=null&&mc.player!=null&&mc.player.isCreative()&&AtlasAuthoring.confirmed();
    }

    public static String scan(double radius) {
        if(!canEdit())return "需要作者权限及创造模式";
        var mc=Minecraft.getInstance();
        var editor=mc.screen instanceof EditorAtlasScreen screen?screen:new EditorAtlasScreen();
        if(mc.screen!=editor)mc.setScreen(editor);
        var directory=new MarkerDirectoryScreen(editor,mc.level.dimension().location(),0);
        mc.setScreen(directory);
        directory.scan(radius);
        return "请在候选列表中确认要标注的 NPC";
    }

    static List<Entity> nearby(double radius){
        if(!canEdit())return List.of();
        var mc=Minecraft.getInstance();
        AABB box=mc.player.getBoundingBox().inflate(radius);
        return mc.level.getEntities(mc.player,box).stream()
                .filter(e->!(e instanceof Player)&&e instanceof LivingEntity&&e.isAlive()
                        &&mc.player.distanceToSqr(e)<=radius*radius&&isNpcCandidate(e))
                .sorted(java.util.Comparator.comparingDouble(e->mc.player.distanceToSqr(e))).toList();
    }

    // Stable across scans without sending entity UUIDs to players.
    static String id(Entity entity){
        return java.util.UUID.nameUUIDFromBytes(("biyi:npc:"+entity.getUUID()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    static AtlasPlace record(Entity e,WaypointType category){
        return record(e,category,0);
    }

    static AtlasPlace record(Entity e,WaypointType category,int defaultLayer){
        if(!canEdit()||!(e instanceof LivingEntity)||e instanceof Player||!e.isAlive()||e.level()!=Minecraft.getInstance().level)return null;
        String id=id(e);
        var content=AtlasContent.get();
        var old=content.placeByKey("marker:"+id);
        if(old!=null&&!old.isNpc())return null;
        var dim=e.level().dimension().location();
        int layer=old==null?defaultLayer:old.layer();
        var owner=content.regionInnermostAt(dim,layer,e.getX(),e.getZ());
        var place=new AtlasPlace(old==null?e.getName().getString():old.name(),AtlasPlace.TYPE_NPC,dim,layer,
                owner==null?"":owner.id(),e.getX(),e.getZ(),old==null?"npc":old.icon(),
                old==null?0x9d6259:old.rgb(),old==null?"":old.description(),old==null||old.alwaysLabel(),
                old==null||old.interactive(),id,old==null?(category==null?"":category.label()):old.tags(),e.getBlockY(),new com.biyi.atlas.map.NpcBinding(
                        old==null?com.biyi.atlas.map.NpcBinding.Mode.FIXED:old.binding().mode(),
                        old==null?"":old.binding().condition(),e.getUUID(),
                        old==null?com.biyi.atlas.map.QuestDisplay.NONE:old.binding().quest()));
        if(!place.equals(old)){content.addPlace(place);content.saveAuthored();}
        return place;
    }

    /** CNPC 的 NPC 或"有自定义名字的生物"都算候选。 */
    private static boolean isNpcCandidate(Entity entity) {
        var key = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
        if (key != null && "customnpcs".equals(key.getNamespace())) {
            return true;
        }
        return entity.hasCustomName();
    }
}
