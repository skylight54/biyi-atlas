package com.biyi.atlas.map;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Reachability of generated files. Undo/redo pins names, never copies the binary payloads. */
public final class RegionAssets {
    private RegionAssets(){}
    public static final String EXPIRED="ExpiredRegionAssets";
    private static final Pattern TERRAIN=Pattern.compile("[0-9a-f]{64}[.]nbt");
    private static final Pattern MODEL=Pattern.compile("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}[.]nbt");
    public static boolean managed(String name){
        return TERRAIN.matcher(name).matches()||MODEL.matcher(name).matches();
    }
    public static String terrain(String id){
        return ProjectRevision.digest(id.getBytes(StandardCharsets.UTF_8))+".nbt";
    }
    static Set<String> keys(JsonObject doc){
        var names=new HashSet<String>();
        var rows=doc.has("Regions")?doc.getAsJsonObject("Regions").getAsJsonArray("list"):doc.getAsJsonArray("regions");
        if(rows==null)return names;
        for(var e:rows){
            var r=e.getAsJsonObject();
            String id=r.get("id").getAsString();
            String dimension=r.has("dimension")?r.get("dimension").getAsString():"minecraft:overworld";
            String slot=r.has("modelSlot")?r.get("modelSlot").getAsString():"";
            names.add(terrain(id));
            names.add(ReleasedRegionModel.fileName(dimension,id,slot));
        }
        return names;
    }
    static Set<String> names(JsonObject root,String field){
        Set<String> names=new TreeSet<>();
        if(root.has(field))for(var value:root.getAsJsonArray(field)){
            String name=value.getAsString();
            if(managed(name))names.add(name);
        }
        return names;
    }
    static JsonArray array(Set<String> names){
        JsonArray a=new JsonArray();names.forEach(a::add);return a;
    }
    // A key in any historical state is either present today or crosses a step in the journal.
    static Set<String> changes(JsonObject step){
        if(step.has("changedFiles"))return names(step,"changedFiles");
        var before=keys(JsonParser.parseString(step.get("before").getAsString()).getAsJsonObject());
        var after=keys(JsonParser.parseString(step.get("after").getAsString()).getAsJsonObject());
        for(String name:after)if(!before.add(name))before.remove(name);
        step.add("changedFiles",array(before));
        return before;
    }
    static void retire(JsonObject journal,JsonObject current,Set<String> dropped){
        dropped.addAll(names(journal,EXPIRED));
        if(dropped.isEmpty())return;
        dropped.removeAll(keys(current));
        for(var step:journal.getAsJsonArray("steps"))dropped.removeAll(changes(step.getAsJsonObject()));
        if(dropped.isEmpty())journal.remove(EXPIRED);
        else journal.add(EXPIRED,array(dropped));
    }
    // Do not accept paths, follow directory links or touch maps, worlds, backups or player data.
    public static boolean clean(Path base,Set<String> expired,boolean server){
        boolean ok=true;
        for(String name:expired){
            if(!managed(name))continue;
            boolean terrain=TERRAIN.matcher(name).matches();
            var dirs=server?List.of(terrain?"biyi_atlas_terrain":"biyi_atlas_models")
                    :terrain?List.of("ink-drafts"):List.of("model-workspace",ReleasedRegionModel.PUBLISHED,ReleasedRegionModel.LEGACY);
            for(String dir:dirs){
                Path folder=base.resolve(dir);
                if(Files.isSymbolicLink(base)||Files.isSymbolicLink(folder)){ok=false;continue;}
                for(String suffix:terrain&&server?List.of("",".draft"):List.of("")){
                    Path f=folder.resolve(name+suffix);
                    try{
                        if(Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS))Files.deleteIfExists(f);
                    }catch(java.io.IOException ex){
                        ok=false;
                        com.mojang.logging.LogUtils.getLogger().warn("区域缓存清理失败 {}",f,ex);
                    }
                }
            }
        }
        return ok;
    }
}
