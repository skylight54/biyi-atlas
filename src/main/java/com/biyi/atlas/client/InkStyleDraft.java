package com.biyi.atlas.client;

import com.biyi.atlas.map.AtomicIo;
import com.biyi.atlas.map.InkStyle;
import com.biyi.atlas.map.ProjectRevision;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/** Local author adjustment. A new server revision always supersedes an old draft. */
final class InkStyleDraft {
    private static Path file(String id) {
        String key = ProjectRevision.digest(id.getBytes(StandardCharsets.UTF_8));
        return AtlasStorage.dataDir().resolve("ink-drafts").resolve(key+".nbt");
    }

    static InkStyle read(String id, String revision, InkStyle fallback) {
        if (!AtlasAuthoring.confirmed() || revision.isEmpty()) return fallback;
        try {
            Path path = file(id);
            if (!Files.isRegularFile(path) || Files.size(path)>1024) return fallback;
            try (var input = new DataInputStream(Files.newInputStream(path))) {
                var tag = NbtIo.read(input);
                if (revision.equals(tag.getString("base")) && tag.contains(InkStyle.KEY))
                    return InkStyle.read(tag);
            }
        } catch (IOException | RuntimeException ex) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not load terrain style draft",ex);
        }
        return fallback;
    }

    static void save(String id, String revision, InkStyle style) throws IOException {
        var tag = new CompoundTag();
        tag.putString("base", revision);
        style.write(tag);
        var out = new ByteArrayOutputStream();
        NbtIo.write(tag,new DataOutputStream(out));
        AtomicIo.writeAtomic(file(id),out.toByteArray());
    }
}
