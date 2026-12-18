package com.biyi.atlas.client;

import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.IdentityHashMap;
import java.util.Map;

final class ModelWorkspaceWriter {
    /** Geometry is read-only after being installed in the author screen; markings are copied at submission. */
    record Snapshot(long origin, Integer captureMaxY, ListTag buildings, Map<BlockPos, BlockState> blocks, Long2ByteMap lighting) {}
    record Result(boolean draftSaved, String failure) {}

    static Result write(Snapshot snapshot, Path draft, Path release) {
        try {
            atomicWrite(draft, path -> NbtIo.writeCompressed(encode(snapshot), path.toFile()));
        } catch (IOException | RuntimeException ex) {
            return new Result(false, "草稿保存失败：" + ex.getMessage());
        }
        if (release != null) {
            try {
                atomicWrite(release, path -> Files.copy(draft, path, StandardCopyOption.REPLACE_EXISTING));
            } catch (IOException | RuntimeException ex) {
                return new Result(true, "草稿已保存，发布失败：" + ex.getMessage());
            }
        }
        return new Result(true, null);
    }

    private static CompoundTag encode(Snapshot snapshot) {
        var tag = new CompoundTag();
        tag.putLong("origin", snapshot.origin);
        if(snapshot.captureMaxY!=null)tag.putInt("captureMaxY",snapshot.captureMaxY);
        tag.put("buildings", snapshot.buildings);
        var palette = new ListTag();
        var ids = new IdentityHashMap<BlockState, Integer>();
        long[] positions = new long[snapshot.blocks.size()];
        int[] states = new int[positions.length];
        byte[] lights = new byte[positions.length];
        int index = 0;
        for (var entry : snapshot.blocks.entrySet()) {
            positions[index] = entry.getKey().asLong();
            lights[index] = snapshot.lighting.get(positions[index]);
            states[index++] = ids.computeIfAbsent(entry.getValue(), state -> {
                palette.add(NbtUtils.writeBlockState(state));
                return palette.size() - 1;
            });
        }
        tag.put("palette", palette);
        tag.putLongArray("positions", positions);
        tag.putIntArray("states", states);
        tag.putByteArray("lights", lights);
        return tag;
    }

    private static void atomicWrite(Path target, TempWriter writer) throws IOException {
        Files.createDirectories(target.getParent());
        var temporary = Files.createTempFile(target.getParent(), "model-", ".tmp");
        try {
            writer.write(temporary);
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @FunctionalInterface
    private interface TempWriter { void write(Path path) throws IOException; }
}
