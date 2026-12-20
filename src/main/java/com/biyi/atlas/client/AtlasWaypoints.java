package com.biyi.atlas.client;

import com.biyi.atlas.item.WaypointWandItem;
import com.biyi.atlas.map.WaypointType;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

/**
 * 路标魔杖的逻辑：右键 NPC/实体 → 在地图上按当前类型标一个路标。
 * 类型作为首次标记的标签，魔杖不会创建传送权限。
 */
public final class AtlasWaypoints {

    private AtlasWaypoints() {
    }

    /** 右键实体：按当前位置与名称生成路标。 */
    public static void placeAt(Entity entity) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || entity==null) {
            return;
        }
        ItemStack stack = minecraft.player.getMainHandItem();
        WaypointType type = WaypointWandItem.typeOf(stack);
        if(!NpcScanner.canEdit()){message("需要创造模式和作者权限");return;}
        var marker=com.biyi.atlas.map.AtlasContent.get().places().stream()
                .filter(p->p.isNpc()&&entity.getUUID().equals(p.binding().entity())
                        &&p.dimension().equals(entity.level().dimension().location()))
                .min(java.util.Comparator.comparingDouble(p->entity.distanceToSqr(p.x(),entity.getY(),p.z())))
                .orElseGet(()->NpcScanner.record(entity,type));
        if(marker==null){message("请在创造模式下以作者身份选择 NPC");return;}
        var editor=new EditorAtlasScreen();
        minecraft.setScreen(editor);
        editor.focusMarker(marker,null);
        minecraft.setScreen(new MarkerEditScreen(editor,marker));
    }

    private static void message(String text) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.literal("[避役图志] " + text), false);
        }
    }
}
