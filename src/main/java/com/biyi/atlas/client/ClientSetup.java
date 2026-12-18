package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = BiyiAtlas.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ClientSetup {

    private ClientSetup() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        ClientBridge.setAtlasOpener(AtlasScreen::open);
        ClientBridge.setAuthorOpener(AtlasScreen::openAuthor);
        ClientBridge.setWaypointHooks(AtlasWaypoints::placeAt, AtlasWaypoints::cycleType);
        ClientBridge.setBestiaryAdder(AtlasBestiary::addEntry);
        event.enqueueWork(ClientSetup::registerMenuOverlayRule);
    }

    // FancyMenu's authoring strip otherwise captures the top row of map controls.
    private static void registerMenuOverlayRule() {
        if (!net.minecraftforge.fml.ModList.get().isLoaded("fancymenu")) return;
        try {
            var overlay = Class.forName("de.keksuccino.fancymenu.customization.overlay.CustomizationOverlay");
            var callback = Class.forName("de.keksuccino.fancymenu.util.ConsumingSupplier");
            java.util.function.Predicate<Object> allow = screen -> screen == null
                    || (!screen.getClass().getPackageName().equals(AtlasScreen.class.getPackageName())
                    // GuiQuestModern casts children().get(0) to GuiButtonNop while rendering.
                    && !screen.getClass().getName().equals("noppes.npcs.client.gui.player.moderngui.GuiQuestModern"));
            var test = java.lang.invoke.MethodHandles.lookup().bind(allow, "test",
                    java.lang.invoke.MethodType.methodType(boolean.class, Object.class));
            overlay.getMethod("registerOverlayVisibilityController", callback).invoke(null,
                    java.lang.invoke.MethodHandleProxies.asInterfaceInstance(callback, test));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            com.mojang.logging.LogUtils.getLogger().warn("FancyMenu overlay integration unavailable", e);
        }
    }

    @SubscribeEvent
    public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(AtlasStyle.INSTANCE);
        event.registerReloadListener(AtlasContentReloadListener.INSTANCE);
    }
}
