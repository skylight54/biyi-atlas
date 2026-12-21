package com.biyi.atlas.server;

import com.mojang.serialization.Codec;
import com.biyi.atlas.map.SurveyLight;
import net.minecraft.core.BlockPos;

import net.minecraft.nbt.*;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import java.util.function.ToIntFunction;

/** Decode only existing FULL block/biome palettes. No chunk tickets, POI, entities or world writes. */
public final class StoredSurveyChunk {
    private static final Codec<PalettedContainer<BlockState>> STATES=PalettedContainer.codecRW(
            Block.BLOCK_STATE_REGISTRY,BlockState.CODEC,PalettedContainer.Strategy.SECTION_STATES,Blocks.AIR.defaultBlockState());

    // Resolve the subclass on the Forge server thread before the first asynchronous disk read.
    static void initialize() { LitChunk.class.getSuperclass(); }

    private static final class LitChunk extends ProtoChunk {
        ToIntFunction<BlockPos> light;
        LitChunk(ChunkPos pos,net.minecraft.world.level.LevelHeightAccessor height,net.minecraft.core.Registry<Biome> biomes){
            super(pos,UpgradeData.EMPTY,height,biomes,null);
        }
    }

    static ToIntFunction<BlockPos> snapshotLight(ChunkAccess chunk){
        if(!(chunk instanceof LitChunk stored))throw new IllegalArgumentException("Expected a stored chunk");
        return stored.light;
    }
    public static ToIntFunction<BlockPos> light(ChunkAccess chunk,net.minecraft.world.level.Level level){
        return chunk instanceof LitChunk stored?stored.light:SurveyLight.live(level);
    }
    public static ChunkAccess read(net.minecraft.world.level.LevelHeightAccessor height, net.minecraft.core.Registry<Biome> registry,
                            ChunkPos pos,CompoundTag tag) {
        if (!tag.getString("Status").equals("minecraft:full") && !tag.getString("Status").equals("full")) return null;
        if(tag.getInt("xPos")!=pos.x || tag.getInt("zPos")!=pos.z)throw new IllegalArgumentException("Chunk coordinates");

        var biomes=PalettedContainer.codecRO(registry.asHolderIdMap(),registry.holderByNameCodec(),
                PalettedContainer.Strategy.SECTION_BIOMES,registry.getHolderOrThrow(Biomes.PLAINS));
        LitChunk chunk=new LitChunk(pos,height,registry);
        for(var item:tag.getList("sections",Tag.TAG_COMPOUND)){
            var section=(CompoundTag)item;
            int index=height.getSectionIndexFromSectionY(section.getByte("Y"));
            if(index<0 || index>=chunk.getSectionsCount() || !section.contains("block_states"))continue;
            var states=STATES.parse(NbtOps.INSTANCE,section.getCompound("block_states")).result().orElseThrow();
            var values=biomes.parse(NbtOps.INSTANCE,section.getCompound("biomes")).result().orElseThrow();
            chunk.getSections()[index]=new LevelChunkSection(states,values);
        }
        chunk.setStatus(ChunkStatus.FULL);
        var maps = tag.getCompound("Heightmaps");
        for (var type : new net.minecraft.world.level.levelgen.Heightmap.Types[]{
                net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES}) {
            if (maps.contains(type.getSerializationKey(), Tag.TAG_LONG_ARRAY))
                chunk.setHeightmap(type, maps.getLongArray(type.getSerializationKey()));
        }
        chunk.light=SurveyLight.stored(chunk,tag,true);
        return chunk;
    }
}
