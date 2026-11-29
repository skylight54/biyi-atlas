package com.biyi.atlas.server;

import com.mojang.serialization.Codec;

import net.minecraft.nbt.*;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;

/** Decode only existing FULL block/biome palettes. No chunk tickets, POI, entities or world writes. */
final class StoredSurveyChunk {
    private static final Codec<PalettedContainer<BlockState>> STATES=PalettedContainer.codecRW(
            Block.BLOCK_STATE_REGISTRY,BlockState.CODEC,PalettedContainer.Strategy.SECTION_STATES,Blocks.AIR.defaultBlockState());
    static ChunkAccess read(net.minecraft.world.level.LevelHeightAccessor height, net.minecraft.core.Registry<Biome> registry,
                            ChunkPos pos,CompoundTag tag) {
        if (!tag.getString("Status").equals("minecraft:full") && !tag.getString("Status").equals("full")) return null;
        if(tag.getInt("xPos")!=pos.x || tag.getInt("zPos")!=pos.z)throw new IllegalArgumentException("Chunk coordinates");

        var biomes=PalettedContainer.codecRO(registry.asHolderIdMap(),registry.holderByNameCodec(),
                PalettedContainer.Strategy.SECTION_BIOMES,registry.getHolderOrThrow(Biomes.PLAINS));
        var chunk=new ProtoChunk(pos,UpgradeData.EMPTY,height,registry,null);
        for(var item:tag.getList("sections",Tag.TAG_COMPOUND)){
            var section=(CompoundTag)item;
            int index=height.getSectionIndexFromSectionY(section.getByte("Y"));
            if(index<0 || index>=chunk.getSectionsCount() || !section.contains("block_states"))continue;
            var states=STATES.parse(NbtOps.INSTANCE,section.getCompound("block_states")).result().orElseThrow();
            var values=biomes.parse(NbtOps.INSTANCE,section.getCompound("biomes")).result().orElseThrow();
            chunk.getSections()[index]=new LevelChunkSection(states,values);
        }
        chunk.setStatus(ChunkStatus.FULL);
        return chunk;
    }
}
