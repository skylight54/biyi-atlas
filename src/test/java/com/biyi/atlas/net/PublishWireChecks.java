package com.biyi.atlas.net;

import com.biyi.atlas.map.*;
import com.biyi.atlas.server.AtlasRegionRegistry;
import com.google.gson.JsonObject;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.nbt.NbtIo;
import java.io.*;
import java.util.*;

public final class PublishWireChecks {
    public static void run(JsonObject fixture) throws Exception {
        var regions = new LinkedHashMap<String,AtlasRegionRegistry.Entry>();
        var wireFixture=fixture.deepCopy();
        var example=wireFixture.getAsJsonArray("regions").get(0).getAsJsonObject();
        example.getAsJsonArray("outline").get(0).getAsJsonArray().set(0,new com.google.gson.JsonPrimitive(-160.1234567));
        String slot=UUID.randomUUID().toString();
        example.addProperty("modelSlot",slot);
        example.addProperty("unlockHint","已抵达河湾");
        AtlasRegionRegistry.mergeDocument(wireFixture.toString(), regions);
        var geometry=RegionGeometryMessage.of(regions.values());
        for(boolean customLabel:new boolean[]{false,true}){
            var rows=new ArrayList<>(geometry.regions());
            var first=rows.get(0);
            if(customLabel)rows.set(0,first.withLabel("亚当"));
            var wire=new FriendlyByteBuf(Unpooled.buffer());
            try{
                RegionGeometryMessage.encode(new RegionGeometryMessage(rows),wire);
                var decoded=RegionGeometryMessage.decode(wire).regions().get(0);
                if(!slot.equals(decoded.modelSlot())||!"已抵达河湾".equals(decoded.unlockHint())
                        ||!Arrays.deepEquals(first.outline().toArray(),decoded.outline().toArray()))
                    throw new AssertionError("model, hint and exact boundary roundtrip");
                if(!decoded.name().equals(first.name())||!decoded.labelText().equals(customLabel?"亚当":first.labelText()))
                    throw new AssertionError("region label roundtrip");
            }finally{wire.release();}
        }
        // Every bit of the original runs must survive both storage and delivery, including signed Y.
        int[] runs=new java.util.Random(31).ints(65537).toArray();
        var packed=new net.minecraft.nbt.CompoundTag();
        packed.putIntArray("reliefRuns",runs);
        TerrainSurvey.packRuns(packed);
        if(!packed.contains("reliefPlanes")||packed.contains("reliefRuns"))throw new AssertionError("planar runs");
        for(int level:new int[]{3,6}){
            var bytes=AreaTerrainMessage.compress(packed,level);
            var restored=net.minecraft.nbt.NbtIo.readCompressed(new java.io.ByteArrayInputStream(bytes.bytes()));
            TerrainSurvey.unpackRuns(restored);
            if(!Arrays.equals(runs,restored.getIntArray("reliefRuns")))throw new AssertionError("lossy terrain");
        }
        var samples = new TerrainSurvey();
        samples.put(-1,0,64,1);
        samples.put(4,4,66,1);
        var styled = samples.save();
        if (!InkStyle.read(styled).equals(InkStyle.ORIGINAL)) throw new AssertionError("legacy style");
        var custom = new InkStyle(10, 30, -80, 18, 70);
        custom.write(styled);
        var live=styled.copy();
        live.putString("revision","r1");live.putString("shape","original");live.putBoolean("complete",true);
        var styleOnly=styled.copy();styleOnly.putString("styleBase","r1");
        AreaTerrainMessage.validateStyle(live,"original",false,styleOnly);
        try{
            AreaTerrainMessage.validateStyle(live,"adjusted",false,styleOnly);
            throw new AssertionError("style-only accepted a changed region");
        }catch(IOException expected){if(!expected.getMessage().contains("增量采集"))throw expected;}
        for (boolean author : new boolean[]{true,false}) {
            var delivery = AreaTerrainMessage.visibleTerrain(styled, regions.get("bay"), regions.values(),
                    Set.of("bay"), author);
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(delivery.data(),bytes);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                AreaTerrainMessage.encode(new AreaTerrainMessage(2,"bay",1,0,1,bytes.toByteArray()),buffer);
                var decoded = AreaTerrainMessage.decode(buffer);
                var client = new TerrainSurvey();
                var tag = NbtIo.readCompressed(new ByteArrayInputStream(decoded.payload()));
                if (!custom.equals(InkStyle.read(tag))) throw new AssertionError("lost terrain grade");
                client.load(tag);
                if (!client.has(-1,0) || client.has(4,4)!=author) throw new AssertionError("visibility mismatch");
            } finally { buffer.release(); }
        }
        checkDraftHandoff();
        var draft=new net.minecraft.nbt.CompoundTag();
        draft.putBoolean("draft",true);
        draft.putString("draftId","one");
        for(int phase=0;phase<4;phase++){
            if(phase==1)draft.putBoolean("complete",true);
            if(phase==2) {
                draft.putByteArray("groundRelief",new byte[]{1});
                draft.putByteArray("sceneRelief",new byte[]{2});
            }
            try{
                AreaTerrainMessage.validateDraft(draft,phase==2?"superseded":"one");
                if(phase!=3)throw new AssertionError("accepted a partial, legacy, or superseded draft");
            }catch(IOException expected){if(phase==3)throw expected;}
        }
        var scheduler = new CoalescedSave();
        scheduler.changed();
        if (!scheduler.poll(0)) throw new AssertionError();
        for (long now=50;now<=60000;now+=50) if (scheduler.poll(now)) throw new AssertionError("idle upload");
        System.out.println("PASS Forge area payload encode/decode: author 2 samples, player 1; idle 1200 ticks 0 uploads");
    }
    private static void checkDraftHandoff() throws Exception {
        try (var input = PublishWireChecks.class.getResourceAsStream("/survey/surface-fixture.nbt.gz")) {
            if (input == null) throw new AssertionError("missing native survey fixture");
            var projected = new TerrainSurvey();
            projected.load(NbtIo.readCompressed(input).getCompound("terrain"));
            if (projected.size()==0) throw new AssertionError("native tile has no fallback samples");
            var dir=java.nio.file.Files.createTempDirectory("atlas-draft");
            var path=dir.resolve("bay.nbt");
            var draft=dir.resolve("bay.nbt.draft");
            try {
                var partial=AreaTerrainMessage.persistDraft(path,"shape",projected,ProjectRevision.EMPTY,false);
                if (java.nio.file.Files.exists(path) || partial.getBoolean("complete")) throw new AssertionError("draft auto-published");
                AreaTerrainMessage.persistDraft(path,"shape",projected,ProjectRevision.EMPTY,true);
                var stored=NbtIo.readCompressed(draft.toFile());
                if (!stored.getBoolean("draft") || !stored.getBoolean("complete")) throw new AssertionError("final draft");
                var reloaded=new TerrainSurvey();
                reloaded.load(stored);
                if (!projected.fingerprint().equals(reloaded.fingerprint())) throw new AssertionError("draft sample loss");
                var published=projected.save();
                var style=InkStyle.PRESETS.get(3).style();
                style.write(published);
                published.putString("revision","newer");
                NbtIo.writeCompressed(published,path.toFile());
                try {
                    AreaTerrainMessage.persistDraft(path,"shape",projected,ProjectRevision.EMPTY,false);
                    throw new AssertionError("stale draft accepted");
                } catch (ConcurrentModificationException expected) {
                    if (!NbtIo.readCompressed(draft.toFile()).equals(stored)) throw new AssertionError("stale draft replaced");
                }
                if (!style.equals(InkStyle.read(AreaTerrainMessage.persistDraft(path,"shape",projected,"newer",true))))
                    throw new AssertionError("preparing reset the prior grade");
            } finally {
                java.nio.file.Files.deleteIfExists(draft);
                java.nio.file.Files.deleteIfExists(path);
                java.nio.file.Files.deleteIfExists(dir);
            }
        }
    }
}
