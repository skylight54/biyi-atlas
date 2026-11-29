package com.biyi.atlas.net;

import com.biyi.atlas.map.AreaPublishReceipt;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

public record PublishReceiptMessage(AreaPublishReceipt receipt) {
    public static void encode(PublishReceiptMessage message, FriendlyByteBuf buf) {
        var r = message.receipt;
        buf.writeUtf(r.operationId());
        buf.writeUtf(r.areaId());
        buf.writeEnum(r.outcome());
        buf.writeUtf(r.currentRevision());
        buf.writeUtf(r.reason());
    }
    public static PublishReceiptMessage decode(FriendlyByteBuf buf) {
        return new PublishReceiptMessage(new AreaPublishReceipt(buf.readUtf(64), buf.readUtf(256),
                buf.readEnum(AreaPublishReceipt.Outcome.class), buf.readUtf(128), buf.readUtf(1024)));
    }
    public static void handle(PublishReceiptMessage message, Supplier<NetworkEvent.Context> ctx) {
        var context = ctx.get();
        context.enqueueWork(() -> PublishClient.receive(message.receipt));
        context.setPacketHandled(true);
    }
}
