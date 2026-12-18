package com.biyi.atlas.map;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.HashMap;
import java.util.function.ToIntFunction;

/** Read-only lighting for world chunks and author snapshots made from Anvil files. */
public final class SurveyLight {
    private SurveyLight(){}

    public static ToIntFunction<BlockPos> live(Level level){
        return pos->level.getBrightness(LightLayer.SKY,pos)<<4|level.getBrightness(LightLayer.BLOCK,pos);
    }

    public static ToIntFunction<BlockPos> stored(ChunkAccess chunk,CompoundTag tag,boolean hasSky){
        var block=layer(tag,"BlockLight",pos->0);
        var sky=layer(tag,"SkyLight",pos->hasSky&&pos.getY()>chunk.getHeight(
                Heightmap.Types.WORLD_SURFACE,pos.getX()&15,pos.getZ()&15)?15:0);
        return pos->sky.applyAsInt(pos)<<4|block.applyAsInt(pos);
    }

    public static ToIntFunction<BlockPos> layer(CompoundTag tag,String name,ToIntFunction<BlockPos> fallback){
        var sections=new HashMap<Integer,byte[]>();
        for(var item:tag.getList("sections",Tag.TAG_COMPOUND)){
            var section=(CompoundTag)item;
            byte[] values=section.getByteArray(name);
            if(values.length==2048)sections.put((int)section.getByte("Y"),values);
        }
        return pos->{
            byte[] values=sections.get(pos.getY()>>4);
            if(values==null)return fallback.applyAsInt(pos);
            int index=(pos.getY()&15)*256+(pos.getZ()&15)*16+(pos.getX()&15);
            return (values[index>>1]>>((index&1)*4))&15;
        };
    }
}
