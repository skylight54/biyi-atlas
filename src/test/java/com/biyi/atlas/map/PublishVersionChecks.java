package com.biyi.atlas.map;

import com.google.gson.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class PublishVersionChecks {
    public static void main(String[] args) throws Exception {
        JsonObject fixture = JsonParser.parseString(Files.readString(Path.of("src/test/resources/foundation/atlas.json"))).getAsJsonObject();
        com.biyi.atlas.net.PublishWireChecks.run(fixture);
        Path root = Files.createTempDirectory(Path.of("build"), "publish-check-");
        Path world = root.resolve("world-A.json");
        JsonObject original = new JsonObject();
        original.addProperty("ProjectSnapshot", true);
        for (String key : new String[]{"Regions","Roads","Places","Maps"}) {
            JsonObject section = new JsonObject();
            section.add("list", key.equals("Regions") ? fixture.getAsJsonArray("regions") : new JsonArray());
            original.add(key, section);
        }
        Files.writeString(world, original.toString());
        String base = ProjectRevision.revision(original);
        JsonObject deleted = original.deepCopy();
        deleted.getAsJsonObject("Regions").getAsJsonArray("list").remove(1);
        byte[] payload = deleted.toString().getBytes(StandardCharsets.UTF_8);
        UUID op = UUID.randomUUID();
        var first = ProjectRevision.commit(world, op, base, payload);
        require(first.changed());
        var replay = ProjectRevision.commit(world, op, base, payload);
        require(!replay.changed() && first.receipt().equals(replay.receipt()));
        var stale = ProjectRevision.commit(world, UUID.randomUUID(), base, original.toString().getBytes(StandardCharsets.UTF_8));
        require(stale.receipt().outcome() == AreaPublishReceipt.Outcome.CONFLICT);
        require(JsonParser.parseString(Files.readString(world)).getAsJsonObject().getAsJsonObject("Regions").getAsJsonArray("list").size()==1);
        Path other = root.resolve("world-B.json");
        Files.writeString(other, original.toString());
        require(ProjectRevision.commit(other, UUID.randomUUID(),first.receipt().currentRevision(),payload).receipt().outcome()==AreaPublishReceipt.Outcome.CONFLICT);
        var restored=ProjectRevision.commit(world,UUID.randomUUID(),first.receipt().currentRevision(),original.toString().getBytes(StandardCharsets.UTF_8));
        require(restored.changed());
        var delayed=ProjectRevision.commit(world,op,base,payload);
        require(!delayed.changed() && delayed.receipt().outcome()==AreaPublishReceipt.Outcome.CONFLICT);
        require(delayed.receipt().currentRevision().equals(restored.receipt().currentRevision()));
        require(JsonParser.parseString(Files.readString(world)).getAsJsonObject().getAsJsonObject("Regions").getAsJsonArray("list").size()==2);
        var folder=Files.createDirectories(root.resolve("biyi_atlas_terrain"));
        var active=Files.createFile(folder.resolve(RegionAssets.terrain("bay")));
        var expired=Files.createFile(folder.resolve(RegionAssets.terrain("archive")));
        var gc=deleted.deepCopy();
        gc.add(RegionAssets.EXPIRED,RegionAssets.array(java.util.Set.of(active.getFileName().toString(),expired.getFileName().toString())));
        var gcBytes=gc.toString().getBytes(StandardCharsets.UTF_8);
        require(!ProjectRevision.commit(world,UUID.randomUUID(),base,gcBytes).changed()&&Files.exists(expired));
        require(ProjectRevision.commit(world,UUID.randomUUID(),restored.receipt().currentRevision(),gcBytes).changed());
        require(Files.exists(active)&&!Files.exists(expired));
        require(!JsonParser.parseString(Files.readString(world)).getAsJsonObject().has(RegionAssets.EXPIRED));
        System.out.println("PASS foundation bay/archive: delete, durable duplicate receipt, stale author conflict, disk reopen, other world and explicit restore");
    }
    private static void require(boolean ok) { if (!ok) throw new AssertionError(); }
}
