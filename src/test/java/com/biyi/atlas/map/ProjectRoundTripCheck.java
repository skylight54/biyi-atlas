package com.biyi.atlas.map;

import java.nio.file.*;
import java.util.*;
import com.google.gson.*;

/** Real exported bundle -> renamed world -> exported bundle, without touching the running game. */
public final class ProjectRoundTripCheck {
    public static void main(String[] args)throws Exception{
        Path source=Path.of(args[0]);var before=ProjectBundle.inspect(source);
        Path parent=Path.of("build/qa/v16").toAbsolutePath();Files.createDirectories(parent);
        Path root=Files.createTempDirectory(parent,"roundtrip-");
        Path game=root.resolve("receiver"),world=game.resolve("saves/different-world-name");
        Path privatePins=game.resolve("biyi_atlas/data/sp_different-world-name/players/test/minecraft/overworld.nbt");
        Files.createDirectories(privatePins.getParent());
        Files.writeString(privatePins,"receiver-only");
        ProjectBundle.install(source,world,game);
        if (!Files.readString(privatePins).equals("receiver-only")) throw new AssertionError("Receiver pins overwritten");
        Path again=root.resolve("reexport.biyi.zip");ProjectBundle.export(world,game,again);
        var after=ProjectBundle.inspect(again);
        if(!before.keySet().equals(after.keySet()))throw new AssertionError("Bundle inventory changed after world rename");
        int checked=0;
        for(var e:before.entrySet())if(!e.getKey().equals("manifest.json")){
            if(!Arrays.equals(e.getValue(),after.get(e.getKey())))throw new AssertionError("Bundle bytes changed: "+e.getKey());checked++;
        }
        Path document=world.resolve("data/biyi_atlas_content.json");
        var json=JsonParser.parseString(Files.readString(document)).getAsJsonObject();
        var regions=json.getAsJsonObject("Regions").getAsJsonArray("list");
        if(regions.size()==0)throw new AssertionError("Expected real regions for deletion replay");
        checkHandoff(root,game,world,regions.get(0).getAsJsonObject());
        String deleted=regions.remove(0).getAsJsonObject().get("id").getAsString();
        var removed=json.has("Removed")?json.getAsJsonObject("Removed"):new JsonObject();
        var ids=removed.has("regions")?removed.getAsJsonArray("regions"):new JsonArray();ids.add(deleted);removed.add("regions",ids);json.add("Removed",removed);
        AtomicIo.writeAtomic(document,json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var registry=new LinkedHashMap<String,com.biyi.atlas.server.AtlasRegionRegistry.Entry>();
        com.biyi.atlas.server.AtlasRegionRegistry.mergeDocument(new String(before.get("content.json"),java.nio.charset.StandardCharsets.UTF_8),registry);
        com.biyi.atlas.server.AtlasRegionRegistry.mergeDocument(Files.readString(document),registry);
        if(registry.containsKey(deleted))throw new AssertionError("Deleted borrowed region returned on registry replay");
        Files.writeString(root.resolve("report.txt"),"PASS: "+checked+" payload files byte-identical after renamed-world install/reexport.\nPASS: disk deletion/tombstone registry replay for "+deleted+".\nOriginal game untouched.\n");
        System.out.println("ProjectRoundTripCheck PASS: "+checked+" payload files, renamed world, persistent deletion replay; evidence="+root);
    }
    private static void checkHandoff(Path root,Path game,Path world,JsonObject region)throws Exception{
        String id=region.get("id").getAsString();
        String model=ReleasedRegionModel.fileName(region.get("dimension").getAsString(),id);
        String published="local/model-published/"+model;
        Path data=world.resolve("data"),host=data.resolve("biyi_atlas_models").resolve(model);
        Path local=game.resolve("biyi_atlas/data/sp_different-world-name");
        byte[] official={1,2,3},override={4,5,6};
        Files.createDirectories(host.getParent());
        Files.write(host,official);
        Files.writeString(host.resolveSibling("unrelated.nbt"),"unused");
        Files.createDirectories(data.resolve("biyi_atlas_terrain"));
        Files.writeString(data.resolve("biyi_atlas_terrain/check.nbt.draft"),"draft");
        for(String dir:List.of("ink-drafts","model-workspace","model-drafts")){
            Files.createDirectories(local.resolve(dir));
            Files.writeString(local.resolve(dir).resolve(model),"draft");
        }
        var handoff=ProjectBundle.exportForPlayers(world,game,root.resolve("player.zip"));
        var player=ProjectBundle.inspect(handoff);
        if(!Arrays.equals(official,player.get(published)) || player.keySet().stream().anyMatch(n->
                n.endsWith(".draft")||n.startsWith("local/model-workspace/")||n.startsWith("local/ink-drafts/")||
                n.startsWith("local/players/")||n.equals("local/model-drafts/"+model)||n.endsWith("unrelated.nbt")||n.equals("history.json")))
            throw new AssertionError("Player bundle scope mismatch");
        Files.createDirectories(local.resolve("model-published"));
        Files.write(local.resolve("model-published").resolve(model),override);
        var full=ProjectBundle.inspect(ProjectBundle.export(world,game,root.resolve("author.zip")));
        if(!Arrays.equals(override,full.get(published))||!full.containsKey("terrain/check.nbt.draft")
                ||!full.containsKey("local/ink-drafts/"+model)||!full.containsKey("local/model-workspace/"+model))
            throw new AssertionError("Author override or drafts missing");
        var server=ProjectBundle.inspect(ProjectBundle.export(world,game,root.resolve("server.zip"),true,true));
        if(!Arrays.equals(official,server.get(published))||server.keySet().stream().anyMatch(n->n.startsWith("authoring/")))
            throw new AssertionError("Dedicated server used local data");
        var backup=ProjectBundle.install(handoff,world,game);
        if(Files.exists(host)||!Files.readString(backup.resolve("restore-index.json")).contains("biyi_atlas_models")
                ||!Arrays.equals(official,Files.readAllBytes(local.resolve("model-published").resolve(model))))
            throw new AssertionError("Old models not backed up or published model missing");
        System.out.println("PASS author, player and server bundle scope, model precedence and backup");
    }
}
