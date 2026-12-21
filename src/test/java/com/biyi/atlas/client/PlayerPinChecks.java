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
        AtlasTracker.trackPin(dim,pin,true);
        if(!AtlasTracker.trackingPin(dim,pin,true)||AtlasTracker.trackingPin(dim,pin,false)
                ||AtlasTracker.trackingPin(ResourceLocation.tryParse("minecraft:the_nether"),pin,true))
            throw new AssertionError("tracking identity");
        AtlasTracker.clear();
        if(AtlasTracker.trackingPin(dim,pin,true))throw new AssertionError("tracking not cleared");
        var high=new com.biyi.atlas.map.AtlasWaypoint("gate","CUSTOM",0,-12,81,"pin","",-17.25);
        if(pin.save().contains("mapY")||!high.equals(com.biyi.atlas.map.AtlasWaypoint.load(high.save())))
            throw new AssertionError("waypoint height codec");
        store.data.addWaypoint(high);
        store.data.removeWaypoint(high);
        if(!store.data.restoreDeletedWaypoint()||!store.data.removeWaypoint(high))
            throw new AssertionError("same XZ on another floor");
        AtlasTracker.trackPin(dim,high,true);
        // Resolving the live target also requires Forge's config directory and region visibility.
        if(!AtlasTracker.estimatedHeight())throw new AssertionError("tracked pin height");
        AtlasTracker.clear();
        if(AtlasTracker.estimatedHeight())throw new AssertionError("stale pin height");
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
        for(int width=320;width<=960;width++){
            var normal=PlayerMapLayout.toolbar(width,false,false);
            if(normal.compact()||normal.start()!=width-189)throw new AssertionError("toolbar "+width);
            for(boolean remote:new boolean[]{false,true}){
                var bar=PlayerMapLayout.toolbar(width,true,remote);
                int limit=width-(remote?232:162);
                if(bar.wrapped()){
                    if(bar.regions()+28>limit||bar.close()+28>limit||bar.lowerRow()<21||bar.menuTop()<45)
                        throw new AssertionError("two-row collision "+width);
                }else{
                    boolean small=bar.compact();
                    if(bar.start()<(small?31:41)||bar.start()+(small?29:37)>bar.regions()
                            ||bar.regions()+(small?29:38)>bar.overview()||bar.overview()+(small?29:58)>bar.more()
                            ||bar.more()+(small?20:27)>bar.close()||bar.close()+(small?19:26)>limit)
                        throw new AssertionError("toolbar overlap "+width);
                }
                int cardWidth=Math.min(154,width/2-13);
                var npc=PlayerMapLayout.card(width,240,cardWidth,83,width/2,120,22,145,bar.menuTop(),162);
                if(npc.x()<3||npc.x()+cardWidth>width-162||npc.y()<bar.menuTop())
                    throw new AssertionError("NPC under notifications "+width);
            }
        }
        var crowded=PlayerMapLayout.card(454,254,154,73,276,184);
        var nearPlayer=PlayerMapLayout.card(680,380,154,73,266,135,280,160);
        if(nearPlayer.x()+154>266)throw new AssertionError("card covers player");
        var occupied=new java.util.ArrayList<int[]>();
        occupied.add(new int[]{174,85,205,116});
        var label=PlayerMapLayout.regionLabel(454,254,190,100,40,occupied,(x,y)->y>118);
        if(label==null||label.y()-3<116&&label.y()+13>85)throw new AssertionError("label overlaps avatar");
        var locked=PlayerMapLayout.regionLabel(454,254,441,138,90,occupied,null);
        if(locked==null||locked.x()+45>450)throw new AssertionError("locked label clipped");
        if(PlayerMapLayout.regionLabel(454,254,480,138,90,occupied,null)!=null)throw new AssertionError("offscreen label");
        if(crowded.x()+154>342&&crowded.y()+73>192)throw new AssertionError("card covers zoom");
        for(int width:new int[]{320,321,454,680,854}){
            for(int h:new int[]{73,125,127})for(int x=0;x<width;x+=3){
                int w=Math.min(h==127?165:154,width/2-13);
                var card=PlayerMapLayout.card(width,180,w,h,x,145);
                if(card.x()<3||card.x()+w>width-3||card.y()<23||card.y()+h>165)
                    throw new AssertionError("panel clipped");
                if(x>=card.x()-7&&x<card.x()+w+7)throw new AssertionError("panel obscures anchor");
            }
        }
        if(PlayerMapLayout.fitsRegion(150,120,.08,45)||!PlayerMapLayout.fitsRegion(150,120,1,45))
            throw new AssertionError("hide labels wider than their projected region");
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
            var content=com.biyi.atlas.map.AtlasContent.get();
            AtlasAuthoring.apply(true);
            try {
                var geometry=new com.biyi.atlas.net.RegionGeometryMessage.Payload("bay","Test Bay","","","",true,true,true,
                        0,0,0,1,1,false,java.util.List.of(new double[]{0,0},new double[]{4,0},new double[]{0,4}),"",
                        "minecraft:overworld",0,"Test Bay","","");
                AtlasServerContent.applyRegions(java.util.List.of(geometry));
                var marker=gate.toJson();
                marker.addProperty("kind","place");
                var retired = com.google.gson.JsonParser.parseString("""
                        {"kind":"road","id":"archived","points":[[0,0],[4,0]]}
                        """).getAsJsonObject();
                var road = com.biyi.atlas.map.AtlasRoad.fromJson(retired);
                AtlasServerContent.applyElements("["+retired+","+marker+"]",true);
                assert !content.roads().contains(road);
                assert content.roadByKey(road.key()) == null;
                content.addRoad(road);
                try {
                    var before = content.exportAuthoredBytes();
                    var snapshot = content.bridgeSnapshot();
                    assert !snapshot.has("Roads") && !snapshot.has("Maps") && !snapshot.has("ImageTransforms");
                    assert snapshot.getAsJsonObject("Places").getAsJsonArray("list").size() > 0;
                    assert snapshot.getAsJsonObject("Regions").getAsJsonArray("list").size() > 0;
                    assert content.roadByKey(road.key()) != null;
                    assert java.util.Arrays.equals(before, content.exportAuthoredBytes());
                } finally {
                    content.removeRoad(road);
                }
                var empty=java.util.List.<String>of();
                content.discardRemoteView(java.util.List.of("bay"),empty,java.util.List.of(gate.key()));
                AtlasServerContent.restoreAfterReload();
                AtlasServerContent.restoreAfterReload();
                if(content.regionById("bay")==null||content.placeByKey(gate.key())==null)
                    throw new AssertionError("reload dropped server map");
                AtlasServerContent.applyElements("[]",true);
                AtlasServerContent.restoreAfterReload();
                if(content.placeByKey(gate.key())!=null)throw new AssertionError("stale server point");
                AtlasServerContent.clear();
                AtlasServerContent.restoreAfterReload();
                if(content.regionById("bay")!=null)throw new AssertionError("map leaked across connections");
            } finally {AtlasServerContent.clear();AtlasAuthoring.reset();}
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
