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
        AtlasRegionRegistry.mergeDocument(fixture.toString(), regions);
        var samples = new TerrainSurvey();
        samples.put(-1,0,64,1);
        samples.put(4,4,66,1);
        for (boolean author : new boolean[]{true,false}) {
            var delivery = AreaTerrainMessage.visibleTerrain(samples.save(), regions.get("bay"), regions.values(),
                    Set.of("bay"), author);
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(delivery.data(),bytes);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                AreaTerrainMessage.encode(new AreaTerrainMessage(2,"bay",1,0,1,bytes.toByteArray()),buffer);
                var decoded = AreaTerrainMessage.decode(buffer);
                var client = new TerrainSurvey();
                client.load(NbtIo.readCompressed(new ByteArrayInputStream(decoded.payload())));
                if (!client.has(-1,0) || client.has(4,4)!=author) throw new AssertionError("visibility mismatch");
            } finally { buffer.release(); }
        }
        checkDraftHandoff();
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
                published.putString("revision","newer");
                NbtIo.writeCompressed(published,path.toFile());
                try {
                    AreaTerrainMessage.persistDraft(path,"shape",projected,ProjectRevision.EMPTY,false);
                    throw new AssertionError("stale draft accepted");
                } catch (ConcurrentModificationException expected) {
                    if (!NbtIo.readCompressed(draft.toFile()).equals(stored)) throw new AssertionError("stale draft replaced");
                }
            } finally {
                java.nio.file.Files.deleteIfExists(draft);
                java.nio.file.Files.deleteIfExists(path);
                java.nio.file.Files.deleteIfExists(dir);
            }
        }
    }
}
