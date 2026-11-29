package com.biyi.atlas.client;

import net.minecraft.resources.ResourceLocation;
import java.nio.file.Files;
import java.util.UUID;

public final class PlayerPinChecks {
    public static void main(String[] args) throws Exception {
        checkMapFixtures();
        var root = Files.createTempDirectory("atlas-pins");
        var owner = UUID.randomUUID();
        var dim = ResourceLocation.tryParse("minecraft:overworld");
        var store = new PlayerPinStore(root,"world",owner,dim);
        var pin = store.data.addWaypoint("gate",-12,81);
        store.save();
        var loaded = new PlayerPinStore(root,"world",owner,dim);
        if (!loaded.data.waypoints().contains(pin)) throw new AssertionError("reload");
        if (!new PlayerPinStore(root,"world",UUID.randomUUID(),dim).data.waypoints().isEmpty()
                || !new PlayerPinStore(root,"other",owner,dim).data.waypoints().isEmpty()
                || !new PlayerPinStore(root,"world",owner,ResourceLocation.tryParse("minecraft:the_nether")).data.waypoints().isEmpty())
            throw new AssertionError("scope");
        loaded.data.removeWaypoint(pin);
        loaded.save();
        var deleted = new PlayerPinStore(root,"world",owner,dim);
        if (!deleted.data.waypoints().isEmpty() || !deleted.data.restoreDeletedWaypoint()
                || !deleted.data.waypoints().contains(pin)) throw new AssertionError("restore");
        System.out.println("PlayerPinChecks PASS");
    }

    private static void checkMapFixtures() throws Exception {
        for (int width : new int[]{240, 320, 640}) {
            int height=180;
            for(int ax : new int[]{0,width/2,width}) for(int ay : new int[]{0,height/2,height}) {
                var p=PlayerMapLayout.card(width,height,154,88,ax,ay);
                if(p.x()<0 || p.x()+154>width || p.y()<22 || p.y()+88>height-14)
                    throw new AssertionError("pin card outside map");
            }
        }
        for(double zoom : new double[]{.001,.37,1,8}){
            double pixels=PlayerMapLayout.scaleBlocks(zoom)*zoom;
            if(pixels<20 || pixels>65)throw new AssertionError("scale bar");
        }
        try(var reader=new java.io.InputStreamReader(PlayerPinChecks.class.getResourceAsStream("/foundation/atlas.json"),
                java.nio.charset.StandardCharsets.UTF_8)){
            var fixture=com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
            var bay=com.biyi.atlas.map.AtlasRegion.fromJson(fixture.getAsJsonArray("regions").get(0).getAsJsonObject());
            var data=new com.biyi.atlas.map.AtlasMapData();
            var gate=com.biyi.atlas.map.AtlasPlace.poi("gate",bay.dimension(),0,"bay",-18,12,"gate",0,"");
            var archive=com.biyi.atlas.map.AtlasPlace.poi("archive",bay.dimension(),0,"archive",16,16,"tower",0,"");
            var places=java.util.List.of(gate,archive);
            AtlasServerView.apply(java.util.Set.of("bay"));
            try {
                java.util.function.Predicate<com.biyi.atlas.map.AtlasPlace> visible=p->AtlasVisibility.regionVisible(p.region());
                if(!PlayerMapLayout.progress(places,bay,visible,data).endsWith("0 / 1"))throw new AssertionError("unexplored");
                data.put(-2,0,1,64);
                if(!PlayerMapLayout.progress(places,bay,visible,data).endsWith("1 / 1"))throw new AssertionError("locked landmark");
                if(!PlayerMapLayout.progress(java.util.List.of(),bay,visible,data).equals("暂无可见地标"))throw new AssertionError("empty");
            } finally {AtlasServerView.clear();}
        }
    }
}
