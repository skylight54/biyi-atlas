package com.biyi.atlas.map;

import net.minecraft.world.level.ChunkPos;
import java.util.*;
import java.util.function.BiPredicate;

/** Only cells that would survive the publish clip are required. Never blend old and new samples in a rescanned chunk. */
public record TerrainReuse(String revision,TerrainSurvey retained,Set<ChunkPos> skip) {
    public static TerrainReuse plan(String revision,TerrainSurvey old,List<ChunkPos> targets,List<double[]> outline){
        BiPredicate<Double,Double> inside=(x,z)->MapPolygon.contains(outline,x,z);
        Set<ChunkPos> reusable=new HashSet<>();
        chunks: for(ChunkPos chunk:targets){
            for(int i=0;i<16;i++){
                int x=chunk.x*4+(i&3), z=chunk.z*4+(i>>2);
                if(!old.has(x,z)&&TerrainSurvey.coversCell(inside,x,z))continue chunks;
            }
            reusable.add(chunk);
        }
        TerrainSurvey clipped=old.selectCells((x,z)->reusable.contains(new ChunkPos(x>>2,z>>2))
                &&TerrainSurvey.coversCell(inside,x,z));
        return new TerrainReuse(revision,clipped,reusable);
    }
}
