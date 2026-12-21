package com.biyi.atlas.map;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.Level;

/** 服务端准备区域和作者客户端调查共用同一采样规则。 */
public final class SurfaceSurvey {
    private SurfaceSurvey(){}
    public static boolean sample(Level level, TerrainSurvey data, int cx, int cz) {
        var chunk = level.getChunkSource().getChunkNow(cx,cz);
        if(chunk==null)return false;
        var relief = new ReliefBlocks.Sampler(chunk,level.getSeaLevel());
        var light=SurveyLight.live(level);
        var columns=new NativeSurfaceTile.Column[256];
        boolean complete=true;
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var column=NativeSurfaceTile.read(chunk,cx*16+x,cz*16+z,
                    level.getMinBuildHeight(),level.getMaxBuildHeight()-1,light);
            columns[z*16+x]=column;
            if(column==null)complete=false;
        }
        var tile=new NativeSurfaceTile(cx,cz,columns);
        var projected=tile.terrain();
        for(int z=0;z<4;z++)for(int x=0;x<4;x++){
            int gx=cx*4+x,gz=cz*4+z;
            if(projected.has(gx,gz))projected.putRelief(gx,gz,relief.sample(chunk,gx,gz,tile));
        }
        data.mergeFrom(projected);
        return complete;
    }

    static int kind(net.minecraft.world.level.block.state.BlockState state, net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome, BlockPos pos) {
        String id = biome.unwrapKey().map(k -> k.location().getPath()).orElse("");
        int kind = TerrainSurvey.LAND;
        if (!state.blocksMotion()&&state.getFluidState().is(FluidTags.LAVA)) kind = TerrainSurvey.LAVA;
        else if (!state.blocksMotion()&&state.getFluidState().is(FluidTags.WATER)) kind = TerrainSurvey.WATER;
        else if (state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.POWDER_SNOW)
                || biome.value().coldEnoughToSnow(pos) || id.contains("snow") || id.contains("frozen")) kind = TerrainSurvey.SNOW;
        else if (biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) || biome.is(BiomeTags.IS_JUNGLE)) kind = TerrainSurvey.FOREST;
        else if (id.contains("desert") || id.contains("beach") || id.contains("badlands")) kind = TerrainSurvey.SAND;
        if(isBuilding(state))kind=TerrainSurvey.BUILDING;
        return kind;
    }
    static boolean isBuilding(net.minecraft.world.level.block.state.BlockState state){
        if(!state.blocksMotion()&&!state.getFluidState().isEmpty())return false;
        String id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return state.is(BlockTags.PLANKS)||com.biyi.atlas.map.BuildingMaterials.matches(id);
    }
}
