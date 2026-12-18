package com.biyi.atlas.net;

import com.biyi.atlas.server.MarkerTravel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

/** Coordinate-only travel is reserved for creative legacy waypoints and road nodes. */
public record TeleportRequestMessage(String key, boolean author, ResourceLocation dimension, double x, double z) {
    public TeleportRequestMessage(ResourceLocation dim,double x,double z){this("",true,dim,x,z);}
    public static void encode(TeleportRequestMessage m,FriendlyByteBuf b){
        b.writeUtf(m.key,1024);b.writeBoolean(m.author);
        if(m.key.isEmpty()){b.writeResourceLocation(m.dimension);b.writeDouble(m.x);b.writeDouble(m.z);}
    }
    public static TeleportRequestMessage decode(FriendlyByteBuf b){
        String key=b.readUtf(1024);boolean author=b.readBoolean();
        return key.isEmpty()?new TeleportRequestMessage(key,author,b.readResourceLocation(),b.readDouble(),b.readDouble())
                :new TeleportRequestMessage(key,author,null,0,0);
    }
    public static void handle(TeleportRequestMessage m,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();
        ctx.enqueueWork(()->{
            var player=ctx.getSender();
            if(player==null)return;
            String problem=MarkerTravel.request(player,m.key,m.author,m.dimension,m.x,m.z);
            player.displayClientMessage(Component.literal(problem.isEmpty()?"已传送至路标附近":problem),true);
        });
        ctx.setPacketHandled(true);
    }
}
