package com.biyi.atlas.net;

import com.biyi.atlas.client.*;
import com.biyi.atlas.map.*;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.nio.file.*;

/** Enabled only in the isolated two-client Forge verification run. */
@Mod.EventBusSubscriber(modid="biyi_atlas", value=Dist.CLIENT)
public final class PublishLiveProbe {
    private static boolean selected, submitted;
    private static int phase;
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) throws Exception {
        String directory = System.getProperty("atlas.publish.qa");
        if (directory == null || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || !AtlasAuthoring.known() || mc.player.tickCount % 20 != 0) return;
        var area = AtlasContent.get().regionById("bay");
        if (area == null) return;
        Path root = Path.of(directory);
        if (!selected) { AtlasMapSession.select(area); selected = true; return; }
        if (!AtlasAuthoring.confirmed() && Boolean.getBoolean("atlas.publish.switchWorlds")) {
            if (phase == 1 && AtlasMapSession.baseMapStatus().state() == AreaMapStatus.State.UNPUBLISHED
                    && AtlasMapSession.terrain().size() == 0) {
                Files.writeString(root.resolve("world-B-pass"), "same bay id; unpublished, zero samples");
                phase = 2; connect(mc, 27855);
            } else if (phase != 1 && AtlasMapSession.terrain().has(-1,0) && !AtlasMapSession.terrain().has(4,4)) {
                if (phase == 0) { phase = 1; connect(mc, 27856); }
                else Files.writeString(root.resolve("world-A-return-pass"), "returned to published bay; visible sample restored, hidden sample absent");
            }
            return;
        }
        if (!AtlasAuthoring.confirmed()) {
            Files.writeString(root.resolve("player-ready"), "visible=" + AtlasServerView.ids());
            var data = AtlasMapSession.terrain();
            if (data.has(-1,0) && !data.has(4,4))
                Files.writeString(root.resolve("player-pass"), "AtlasPlayer received visible sample, no locked sample; " + AtlasMapSession.status());
        } else if (Files.exists(root.resolve("player-ready")) && !submitted) {
            var data = new TerrainSurvey();
            data.put(-1,0,64,1); data.put(4,4,66,1);
            try { AreaTerrainMessage.publish("bay", data.save()); submitted = true; }
            catch (IllegalStateException waitingForVersion) { return; }
        } else if (submitted && PublishClient.lastReceipt() != null)
            Files.writeString(root.resolve("author-receipt"), PublishClient.lastReceipt().toString());
    }
    private static void connect(Minecraft mc, int port) {
        selected = false;
        mc.level.disconnect();
        mc.clearLevel();
        String address = "127.0.0.1:" + port;
        net.minecraft.client.gui.screens.ConnectScreen.startConnecting(new net.minecraft.client.gui.screens.TitleScreen(),
                mc, net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(address),
                new net.minecraft.client.multiplayer.ServerData("QA", address, false), false);
    }
}
