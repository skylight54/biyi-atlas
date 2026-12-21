package com.biyi.atlas.map;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

/** The revision and successful operations move atomically with the authority document. */
public final class ProjectRevision {
    public static final String META = "ServerCommit";
    public static final String EMPTY = "empty";
    public record Result(AreaPublishReceipt receipt, boolean changed) {}
    private ProjectRevision() {}

    public static String digest(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static String revision(JsonObject root) {
        if (root == null) return EMPTY;
        if (root.has(META)) return root.getAsJsonObject(META).get("revision").getAsString();
        return digest(root.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static synchronized Result commit(Path path, UUID operation, String base, byte[] raw) throws Exception {
        JsonObject prior = Files.notExists(path) ? null : JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        String head = revision(prior);
        JsonObject ledger = prior != null && prior.has(META)
                ? prior.getAsJsonObject(META).getAsJsonObject("operations") : new JsonObject();
        String id = operation.toString();
        String fingerprint = digest(raw);
        if (ledger.has(id)) {
            var entry = ledger.getAsJsonObject(id);
            if (entry.get("base").getAsString().equals(base) && entry.get("digest").getAsString().equals(fingerprint)) {
                if (!head.equals(entry.get("revision").getAsString()))
                    return result(id, AreaPublishReceipt.Outcome.CONFLICT, head, "该次提交后工程已更新，请重新进入后编辑", false);
                return result(id, AreaPublishReceipt.Outcome.PUBLISHED, head, "", false);
            }
            return result(id, AreaPublishReceipt.Outcome.CONFLICT, head, "操作编号已用于其他内容", false);
        }
        if (!head.equals(base)) return result(id, AreaPublishReceipt.Outcome.CONFLICT, head, "工程已更新，请重新进入后编辑", false);
        JsonObject doc = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
        if (!doc.has("ProjectSnapshot") || !doc.get("ProjectSnapshot").getAsBoolean())
            throw new IllegalArgumentException("需要完整工程快照");
        for (String key : java.util.List.of("Regions", "Roads", "Places", "Maps"))
            if (!doc.getAsJsonObject(key).get("list").isJsonArray()) throw new IllegalArgumentException("无效工程段 " + key);
        int fileVersion = doc.has("DataVersion") ? doc.get("DataVersion").getAsInt() : 0;
        var regions = doc.getAsJsonObject("Regions");
        var roads = doc.getAsJsonObject("Roads");
        int regionVersion = regions.has("schema") ? regions.get("schema").getAsInt() : 0;
        int roadVersion = roads.has("schema") ? roads.get("schema").getAsInt() : 0;
        if (BiyiSchema.tooNew(fileVersion, regionVersion, roadVersion) || BiyiSchema.interrupted(regionVersion, roadVersion))
            throw new IllegalArgumentException("工程版本不支持写入");
        // Only a successful, current-base project commit can retire generated files.
        var expired=RegionAssets.names(doc,RegionAssets.EXPIRED);
        doc.remove(RegionAssets.EXPIRED);
        if(prior!=null&&prior.has(META))
            expired.addAll(RegionAssets.names(prior.getAsJsonObject(META),RegionAssets.EXPIRED));
        expired.removeAll(RegionAssets.keys(doc));
        doc.remove(META);
        String next = UUID.randomUUID().toString();
        JsonObject entry = new JsonObject();
        entry.addProperty("base", base);
        entry.addProperty("digest", fingerprint);
        entry.addProperty("revision", next);
        ledger.add(id, entry);
        while(ledger.size()>256)ledger.remove(ledger.keySet().iterator().next());
        JsonObject meta = new JsonObject();
        meta.addProperty("revision", next);
        meta.add("operations", ledger);
        doc.add(META, meta);
        AtomicIo.writeAtomic(path, doc.toString().getBytes(StandardCharsets.UTF_8));
        if(!expired.isEmpty()&&!RegionAssets.clean(path.getParent(),expired,true)){
            // The project was committed. Retry locked files on the next accepted edit.
            meta.add(RegionAssets.EXPIRED,RegionAssets.array(expired));
            try{AtomicIo.writeAtomic(path,doc.toString().getBytes(StandardCharsets.UTF_8));}
            catch(java.io.IOException e){com.mojang.logging.LogUtils.getLogger().warn("未能持久化缓存清理队列",e);}
        }
        return result(id, AreaPublishReceipt.Outcome.PUBLISHED, next, "", true);
    }

    private static Result result(String id, AreaPublishReceipt.Outcome outcome, String revision, String reason, boolean changed) {
        return new Result(new AreaPublishReceipt(id, "project", outcome, revision, reason), changed);
    }
}
