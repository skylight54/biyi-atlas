package com.biyi.atlas.item;

import com.biyi.atlas.client.ClientBridge;
import com.biyi.atlas.map.WaypointType;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 路标魔杖（作者用）：右键 NPC/实体 → 在地图上按当前类型标一个路标；
 * 潜行右键空气切换类型；右键空气打开地图。玩家不需要它（路标由作者设置）。
 */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid="biyi_atlas")
public class WaypointWandItem extends Item {

    public static final String TAG_TYPE = "waypoint_type";

    public WaypointWandItem(Properties properties) {
        super(properties);
    }

    public static WaypointType typeOf(ItemStack stack) {
        return stack.hasTag()&&stack.getTag().contains(TAG_TYPE)?WaypointType.byId(stack.getTag().getString(TAG_TYPE)):WaypointType.CUSTOM;
    }

    public static void setType(ItemStack stack, WaypointType type) {
        stack.getOrCreateTag().putString(TAG_TYPE, type.name());
    }

    // Consume before CNPC opens a conversation. The regular entity event also covers
    // servers/clients that skip the position-specific interaction.
    @net.minecraftforge.eventbus.api.SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onEntity(net.minecraftforge.event.entity.player.PlayerInteractEvent.EntityInteractSpecific event){
        mark(event,event.getTarget());
    }
    @net.minecraftforge.eventbus.api.SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onEntityFallback(net.minecraftforge.event.entity.player.PlayerInteractEvent.EntityInteract event){
        mark(event,event.getTarget());
    }
    private static void mark(net.minecraftforge.event.entity.player.PlayerInteractEvent event,
                             net.minecraft.world.entity.Entity target){
        var player=event.getEntity();
        if(event.getHand()!=InteractionHand.MAIN_HAND||!(event.getItemStack().getItem() instanceof WaypointWandItem)
                ||!player.isCreative()||!(target instanceof LivingEntity)||target instanceof Player)return;
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        if(player.level().isClientSide)ClientBridge.placeWaypoint(target);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if(!player.isCreative()||hand!=InteractionHand.MAIN_HAND)return InteractionResultHolder.pass(stack);
        if(player.isShiftKeyDown()){
            if(!level.isClientSide){
                var next=typeOf(stack).next();
                setType(stack,next);
                player.displayClientMessage(Component.literal("新路标标签 · "+next.label()),true);
            }
        }else if(level.isClientSide)ClientBridge.openAuthorAtlas();
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("新路标标签：" + typeOf(stack).label()).withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.literal("创造模式 · 主手右键 NPC 标注并编辑").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("右键空气打开工作台 · 潜行右键切换标签").withStyle(ChatFormatting.GRAY));
    }
}
