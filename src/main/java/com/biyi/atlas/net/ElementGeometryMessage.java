package com.biyi.atlas.net;

import com.biyi.atlas.client.AtlasServerContent;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** 服务端向玩家分批发送可见元素，首批带 reset 标记。 */
public class ElementGeometryMessage {

    private final boolean reset;
    private final String json;

    public ElementGeometryMessage(boolean reset, String json) {
        this.reset = reset;
        this.json = json;
    }

    public static void encode(ElementGeometryMessage message, FriendlyByteBuf buffer) {
        buffer.writeBoolean(message.reset);
        buffer.writeUtf(message.json, 262144);
    }

    public static ElementGeometryMessage decode(FriendlyByteBuf buffer) {
        return new ElementGeometryMessage(buffer.readBoolean(), buffer.readUtf(262144));
    }

    public static void handle(ElementGeometryMessage message, Supplier<NetworkEvent.Context> context) {
        NetworkEvent.Context ctx = context.get();
        ctx.enqueueWork(() -> AtlasServerContent.applyElements(message.json, message.reset));
        ctx.setPacketHandled(true);
    }
}
