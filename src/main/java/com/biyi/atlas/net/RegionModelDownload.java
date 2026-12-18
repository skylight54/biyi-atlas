package com.biyi.atlas.net;

import com.biyi.atlas.client.RegionModelScreen;
import com.biyi.atlas.map.ReleasedRegionModel;
import com.biyi.atlas.server.RegionModelServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import java.util.function.Supplier;

public record RegionModelDownload(String region,int request,String revision,int size,int offset,byte[] bytes) {
    public record Request(String region,int request) {
        public static void encode(Request msg,FriendlyByteBuf buffer){buffer.writeUtf(msg.region,256);buffer.writeInt(msg.request);}
        public static Request decode(FriendlyByteBuf buffer){return new Request(buffer.readUtf(256),buffer.readInt());}
        public static void handle(Request msg,Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->{if(ctx.getSender()!=null)RegionModelServer.request(ctx.getSender(),msg.region,msg.request);});
            ctx.setPacketHandled(true);
        }
    }
    public static void encode(RegionModelDownload msg,FriendlyByteBuf buffer){
        buffer.writeUtf(msg.region,256);buffer.writeInt(msg.request);buffer.writeUtf(msg.revision,180);
        buffer.writeInt(msg.size);buffer.writeVarInt(msg.offset);buffer.writeByteArray(msg.bytes);
    }
    public static RegionModelDownload decode(FriendlyByteBuf buffer){
        return new RegionModelDownload(buffer.readUtf(256),buffer.readInt(),buffer.readUtf(180),
                buffer.readInt(),buffer.readVarInt(),buffer.readByteArray(ReleasedRegionModel.PART));
    }
    public static void handle(RegionModelDownload msg,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();
        ctx.enqueueWork(()->RegionModelScreen.acceptDownload(msg));
        ctx.setPacketHandled(true);
    }
    public static void send(ServerPlayer to,String region,int request,String revision,int size,int offset,byte[] bytes){
        AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->to),new RegionModelDownload(region,request,revision,size,offset,bytes));
    }
    public static void failure(ServerPlayer to,String region,int request,String message){
        send(to,region,request,message,-1,0,new byte[0]);
    }
}
