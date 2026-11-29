package com.biyi.atlas.net;

import com.biyi.atlas.client.AtlasAuthoring;
import com.biyi.atlas.map.AreaPublishReceipt;
import com.biyi.atlas.map.AtlasContent;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import java.util.Arrays;
import java.util.UUID;

/** One outstanding project operation per connection. Only its acknowledgement advances our edit base. */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid = "biyi_atlas", value = net.minecraftforge.api.distmarker.Dist.CLIENT)
public final class PublishClient {
    private static String base;
    private static UUID operation;
    private static byte[] sent, queued, accepted;
    private static AreaPublishReceipt last;
    private PublishClient() {}

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) { reset(); }

    public static void reset() {
        base = null;
        operation = null;
        queued = sent = accepted = null;
        last = null;
        AreaTerrainMessage.resetRevisions();
    }
    public static void install(String json, String revision) {
        reset();
        if (!AtlasAuthoring.confirmed()) return;
        if (!json.isEmpty()) {
            AtlasContent.get().installProjectJson(json);
            accepted = AtlasContent.get().exportAuthoredBytes();
        }
        base = revision;
    }
    public static void submit(byte[] content) {
        if (!AtlasAuthoring.confirmed() || base == null) return;
        if (operation != null) {
            queued = content;
            return;
        }
        if (Arrays.equals(accepted, content)) return;
        operation = UUID.randomUUID();
        sent = content;
        AuthoringUploadMessage.sendAll(content, base, operation);
    }
    public static AreaPublishReceipt lastReceipt() { return last; }
    public static void receive(AreaPublishReceipt receipt) {
        if (!receipt.operationId().equals(String.valueOf(operation))) {
            if (!AreaTerrainMessage.acknowledge(receipt)) return;
        } else {
            operation = null;
            if (receipt.outcome() == AreaPublishReceipt.Outcome.PUBLISHED) {
                base = receipt.currentRevision();
                accepted = sent;
                byte[] pending = queued;
                queued = null;
                if (pending != null) submit(pending);
            } else {
                queued = null;
                base = null;
            }
        }
        last = receipt;
        var player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(Component.literal("[避役图志] " + receipt.areaId()
                + " " + receipt.outcome() + " " + receipt.currentRevision() + " " + receipt.reason()), false);
    }
}
