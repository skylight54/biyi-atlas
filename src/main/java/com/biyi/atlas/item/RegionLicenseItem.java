package com.biyi.atlas.item;

import com.biyi.atlas.server.AtlasUnlockManager;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 区域许可证：右键使用即解锁对应章节区域（NBT {@code region}），物品消耗掉。
 *
 * <p>作者可以用它做"通行证/地图残页"之类的道具；也可以直接用
 * {@code /biyi_atlas unlock <区域id>}，方便 CNPC 脚本或任务链调用。</p>
 */
public class RegionLicenseItem extends Item {

    public static final String TAG_REGION = "region";

    public RegionLicenseItem(Properties properties) {
        super(properties);
    }

    public static ItemStack issue(ServerPlayer player,Item item,String regionId){
        com.biyi.atlas.server.AtlasRegionRegistry.refreshIfStale(player.server);
        var area=com.biyi.atlas.server.AtlasRegionRegistry.entry(regionId);
        if(area==null||!"license".equals(area.unlockType())||area.defaultUnlocked()){
            player.displayClientMessage(Component.literal("请先同步区域，并设为许可证解锁、关闭默认解锁"),false);
            return ItemStack.EMPTY;
        }
        return forRegion(item,regionId,area.name(),area.pass());
    }

    public static ItemStack forRegion(Item item,String regionId,String area,com.biyi.atlas.map.RegionPass pass) {
        ItemStack stack = new ItemStack(item);
        stack.getOrCreateTag().putString(TAG_REGION, regionId);
        stack.getOrCreateTag().putString("passTitle",pass.title(area.equals(regionId)?"":area));
        if(!pass.pixels().isEmpty())stack.getOrCreateTag().putString("passPixels",pass.pixels());
        return stack;
    }

    @Override public Component getName(ItemStack stack){
        var tag=stack.getTag();
        String title=tag==null?"":tag.getString("passTitle");
        return title.isBlank()?super.getName(stack):Component.literal(title);
    }

    @Override public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer){
        consumer.accept(new com.biyi.atlas.client.RegionPassRenderer.Extension());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        String region = stack.hasTag()?stack.getTag().getString(TAG_REGION):"";
        if (region == null || region.isEmpty()) {
            if (!level.isClientSide) {
                player.displayClientMessage(Component.literal("[避役图志] 这张许可证没有绑定区域")
                        .withStyle(ChatFormatting.RED), false);
            }
            return InteractionResultHolder.fail(stack);
        }
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
            com.biyi.atlas.server.AtlasRegionRegistry.refreshIfStale(serverPlayer.server);
            var entry=com.biyi.atlas.server.AtlasRegionRegistry.entry(region);
            if(entry==null||!"license".equals(entry.unlockType())||entry.defaultUnlocked()||
                    AtlasUnlockManager.unlocked(serverPlayer).contains(region)){
                player.displayClientMessage(Component.literal("区域已开放或许可证已失效"),true);
                return InteractionResultHolder.fail(stack);
            }
            AtlasUnlockManager.grant(serverPlayer,region);
            if(!AtlasUnlockManager.unlocked(serverPlayer).contains(region))return InteractionResultHolder.fail(stack);
            player.displayClientMessage(Component.literal(entry.pass().hint(entry.name().equals(region)?"已解锁区域":"已解锁区域 · "+entry.name())),false);
            stack.shrink(1);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        String region = stack.hasTag()?stack.getTag().getString(TAG_REGION):"";
        tooltip.add(Component.literal(region == null || region.isEmpty() ? "未绑定区域" : "右键解锁对应区域 · 消耗一张")
                .withStyle(ChatFormatting.GOLD));
    }
}
