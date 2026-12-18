package com.biyi.atlas.client;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** Snapshot of one north-up chunk. No live level or texture is retained by the column data. */
final class ReferenceChunk {
    interface Light { int at(BlockPos pos); }
    final BlockState[] surface = new BlockState[256];
    final int[] tint = new int[256], fallback = new int[256], height = new int[256], ground = new int[256];
    final byte[] light = new byte[256];
    final boolean[] water = new boolean[256];

    static ReferenceChunk sample(ChunkAccess chunk, Light lighting) {
        var result = new ReferenceChunk();
        var pos = new BlockPos.MutableBlockPos();
        var origin = chunk.getPos();
        for (int i = 0; i < 256; i++) {
            int x = origin.getMinBlockX() + (i & 15), z = origin.getMinBlockZ() + (i >> 4);
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
            for (; y >= chunk.getMinBuildHeight(); y--) {
                pos.set(x, y, z);
                var state = chunk.getBlockState(pos);
                var color = state.getMapColor(chunk, pos);
                if (state.isAir() || color == MapColor.NONE) continue;
                var biome = chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2).value();
                result.surface[i] = state;
                result.fallback[i] = color.col;
                boolean water = state.getFluidState().is(FluidTags.WATER) && !state.blocksMotion();
                result.water[i] = water;
                result.tint[i] = water ? biome.getWaterColor()
                        : state.is(BlockTags.LEAVES) ? biome.getFoliageColor()
                        : state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.GRASS) || state.is(Blocks.TALL_GRASS)
                        ? biome.getGrassColor(x, z) : 0xffffff;
                result.height[i] = y;
                // The network chunk does not carry MOTION_BLOCKING_NO_LEAVES.
                // Derive the height from actual blocks for both network and stored chunks.
                int ground = y;
                var below = state;
                while (ground > chunk.getMinBuildHeight() && (below.is(BlockTags.LEAVES)
                        || !below.blocksMotion() && below.getFluidState().isEmpty())) {
                    pos.setY(--ground);
                    below = chunk.getBlockState(pos);
                }
                result.ground[i] = ground;
                pos.setY(y);
                result.light[i] = (byte)Math.max(state.getLightEmission(chunk, pos), lighting.at(pos.move(0, 1, 0)));
                break;
            }
        }
        return result;
    }

    static Light storedLight(CompoundTag chunk) {
        return storedLight(chunk, "BlockLight", pos -> 0);
    }

    static Light storedLight(CompoundTag chunk, String layer, Light fallback) {
        return com.biyi.atlas.map.SurveyLight.layer(chunk,layer,fallback::at)::applyAsInt;
    }
}
