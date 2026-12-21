package com.biyi.atlas.map;

import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.block.state.BlockState;

/** Compact column samples for natural ground in the close-up map. */
public final class ReliefGround {
    public static final int NONE=Integer.MIN_VALUE;
    public static final int GRASS=0,FOREST=1,WATER=2,SNOW=3,SAND=4,ROCK=5,SOIL=6,ICE=7,LAVA=8;
    // 15 is reserved for an absent column in the on-disk ground stream.
    public static final int MYCELIUM=9,GRAVEL=10,OBSIDIAN=11,COAL=12,PATH=13,FARMLAND=14;
    private ReliefGround(){}

    public static int pack(int y,int style){return style<<16|(y&65535);}
    public static int height(int sample){return (short)sample;}
    public static int style(int sample){return sample>>>16;}

    public static int style(BlockState state,MapColor color,int kind){
        if(!state.blocksMotion()&&state.getFluidState().is(FluidTags.WATER))return WATER;
        if(!state.blocksMotion()&&state.getFluidState().is(FluidTags.LAVA))return LAVA;
        if(state.is(Blocks.MYCELIUM))return MYCELIUM;
        if(state.is(Blocks.GRAVEL))return GRAVEL;
        if(state.is(Blocks.OBSIDIAN))return OBSIDIAN;
        if(state.is(Blocks.COAL_BLOCK))return COAL;
        if(state.is(Blocks.DIRT_PATH))return PATH;
        if(state.is(Blocks.FARMLAND))return FARMLAND;
        if(color==MapColor.SNOW)return SNOW;
        if(color==MapColor.ICE)return ICE;
        if(color==MapColor.STONE || color==MapColor.DEEPSLATE)return ROCK;
        if(color==MapColor.SAND)return SAND;
        if(color==MapColor.DIRT || color==MapColor.CLAY)return SOIL;
        if(color==MapColor.GRASS || color==MapColor.PLANT)return kind==TerrainSurvey.FOREST?FOREST:GRASS;
        return fallback(kind);
    }

    static int fallback(int kind){
        return switch(kind){
            case TerrainSurvey.WATER -> WATER;
            case TerrainSurvey.FOREST -> FOREST;
            case TerrainSurvey.SNOW -> SNOW;
            case TerrainSurvey.SAND -> SAND;
            case TerrainSurvey.LAVA -> LAVA;
            default -> GRASS;
        };
    }
}
