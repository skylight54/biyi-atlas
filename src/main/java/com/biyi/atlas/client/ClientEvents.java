package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import com.biyi.atlas.map.AtlasContent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = BiyiAtlas.MODID, value = Dist.CLIENT)
public final class ClientEvents {

    private ClientEvents() {
    }

    @SubscribeEvent
    public static void onWorldRendered(net.minecraftforge.client.event.RenderLevelStageEvent event) {
        // In Forge 47 AFTER_LEVEL supplies the projection setup stack, without camera rotation.
        if (event.getStage() == net.minecraftforge.client.event.RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            NavigationHud.capture(event);
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
        while (AtlasKeys.OPEN.consumeClick()) {
            if (client.screen == null && client.player != null && client.level != null) {
                AtlasScreen.openForMapKey();
            }
        }
        TerrainSurveyor.tick();
        RegionModelScreen.expireViewerCache(net.minecraft.Util.getMillis());
        AtlasMapSession.tick();
        AtlasUnlockReveal.tick();
        AtlasAiBridge.tick();
        if (client.getConnection()!=null && AtlasAuthoring.allowed()&&contentSync.poll(System.currentTimeMillis())) {
            uploadContent();
        }
        AtlasStorage.tickAutosave();
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        contentSync.reset();
        uploaded.reset();
        AtlasContentReloadListener.reloadNow();
        CustomIcons.loadAll();
        // 保存后同步区域定义与可见性。
        AtlasContent.setInstanceSaveListener(() -> {
            net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
            if (minecraft == null || minecraft.getConnection() == null) {
                return;
            }
            if(AtlasAuthoring.allowed())contentSync.changed();
        });
    }

    private static final com.biyi.atlas.map.CoalescedSave contentSync=new com.biyi.atlas.map.CoalescedSave();
    private static final com.biyi.atlas.map.ContentFingerprint uploaded=new com.biyi.atlas.map.ContentFingerprint();
    public static void uploadContent(){
        byte[] bytes=AtlasContent.get().exportAuthoredBytes();
        if(!uploaded.changed(bytes))return;
        com.biyi.atlas.net.AtlasNetwork.sendAuthoringUpload(bytes);
        uploaded.sent(bytes);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        EditorSurfaceReference.INSTANCE.close();
        AtlasContent.setInstanceSaveListener(null);
        contentSync.reset();
        uploaded.reset();
        RegionModelScreen.clearViewerCache();
        AtlasMapSession.reset();
        AtlasUnlockReveal.clear();
        AtlasFogRenderer.reset();
        PlayerPinStore.clearSession();
        AtlasHud.clearSession();
        AtlasTerrainTiles.reset();
        TerrainSurveyor.reset();
        if (AtlasAuthoring.confirmed()) AtlasContent.get().saveAuthored();
        AtlasStorage.flushAndReset();
        AtlasTracker.clear();
        AtlasServerView.clear();             // 服务端下发的可见性只对当前连接有效
        AtlasServerContent.clear();          // 服务端下发的区域几何同理
        AtlasAuthoring.reset();              // 权限状态只对当前连接有效
    }
}
