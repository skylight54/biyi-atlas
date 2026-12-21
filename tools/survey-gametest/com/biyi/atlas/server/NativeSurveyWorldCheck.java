package com.biyi.atlas.server;

import com.biyi.atlas.map.NativeSurfaceTile;
import com.biyi.atlas.map.TerrainSurvey;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("biyi_atlas")
@PrefixGameTestTemplate(false)
public final class NativeSurveyWorldCheck {
    @GameTest(template="empty", timeoutTicks=400)
    public static void standaloneRoof(GameTestHelper helper) {
        var level=helper.getLevel();
        checkPrivateExamples(level);
        var center=helper.absolutePos(new BlockPos(2,4,2));
        int x=center.getX(), z=center.getZ(), y=level.getMaxBuildHeight()-8;
        for(int dz=0;dz<4;dz++)for(int dx=0;dx<7;dx++)
            level.setBlockAndUpdate(new BlockPos(x+dx,y,z+dz),Blocks.BRICKS.defaultBlockState());
        int roofs=0;
        for(int dz=-1;dz<=4;dz++)for(int dx=-1;dx<=7;dx++){
            int wx=x+dx,wz=z+dz;
            var chunk=level.getChunkSource().getChunkNow(wx>>4,wz>>4);
            var c=NativeSurfaceTile.read(chunk,wx,wz,y-1,y+1);
            boolean inside=dx>=0&&dx<7&&dz>=0&&dz<4;
            helper.assertTrue((c!=null)==inside,"roof outline "+wx+","+wz);
            if(inside){
                helper.assertTrue(c.building() && c.kind()==TerrainSurvey.BUILDING && c.topY()==y
                        && c.groundY()==y && c.topMaterial().equals("minecraft:bricks") && c.rgba()!=0,"roof material");
                roofs++;
            }
        }
        helper.assertTrue(roofs==28,"roof coverage");
        int edge=(x>>4)*16;
        int row=(z>>4)*16;
        // Exercise the same named-map path as the author, with real world height maps and fluids.
        var surveyChunk=level.getChunk(edge>>4,row>>4);
        for(int depth=1;depth<=16;depth++){
            int wx=edge+depth-1,wz=row+12;
            level.setBlock(new BlockPos(wx,y-depth,wz),Blocks.STONE.defaultBlockState(),2);
            for(int h=0;h<depth;h++)level.setBlock(new BlockPos(wx,y-h,wz),Blocks.WATER.defaultBlockState(),2);
            var sample=NativeSurfaceTile.readTerrain(surveyChunk,wx,wz,pos->240);
            helper.assertTrue(sample!=null&&sample.water()&&sample.topY()==y&&sample.groundY()==y-depth
                    &&com.biyi.atlas.map.ReliefScene.depth(sample.scene())==Math.min(15,depth),"water depth "+depth);
        }
        level.setBlock(new BlockPos(edge,y,row+14),Blocks.LAVA.defaultBlockState(),2);
        level.setBlock(new BlockPos(edge,y-1,row+14),Blocks.BASALT.defaultBlockState(),2);
        var lava=NativeSurfaceTile.readTerrain(surveyChunk,edge,row+14,pos->240);
        helper.assertTrue(lava.kind()==TerrainSurvey.LAVA&&lava.groundStyle()==com.biyi.atlas.map.ReliefGround.LAVA,"molten lake");
        level.setBlock(new BlockPos(edge+2,y,row+14),Blocks.STONE_STAIRS.defaultBlockState()
                .setValue(net.minecraft.world.level.block.StairBlock.WATERLOGGED,true),2);
        var stairs=NativeSurfaceTile.readTerrain(surveyChunk,edge+2,row+14,pos->240);
        helper.assertTrue(!stairs.water()&&stairs.building(),"waterlogged stair classified as a lake");
        System.out.println("SURVEY_FLUID_QA measured depths 1..16, lava and waterlogged stairs passed");
        // Two adjacent columns distinguish canopy and water from the ground below.
        for(int dx=0;dx<2;dx++)level.setBlockAndUpdate(new BlockPos(edge+dx,y-1,row),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(edge,y,row),Blocks.WATER.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(edge+1,y+3,row),Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT,true));
        var left=new net.minecraft.world.level.ChunkPos((edge>>4)-1,row>>4);
        var right=new net.minecraft.world.level.ChunkPos(edge>>4,row>>4);
        var unknown=new net.minecraft.world.level.ChunkPos(-1700000,-1700000);
        var shape=java.util.List.of(new double[]{edge-16,row},new double[]{edge+16,row},
                new double[]{edge+16,row+16},new double[]{edge-16,row+16});
        var job=new RegionPreparation.Job(java.util.UUID.randomUUID(),level,"",shape,false,java.util.List.of(left,right,unknown));
        long[] peak={0}; boolean[] partial={false};
        helper.onEachTick(()->{
            long start=System.nanoTime();
            RegionPreparation.step(job);
            peak[0]=Math.max(peak[0],System.nanoTime()-start);
            if(job.tiles.size()==1&&!partial[0]){
                partial[0]=true;
                job.state=RegionPreparation.State.PAUSED;
                int queued=job.queue.size();
                RegionPreparation.step(job);
                helper.assertTrue(queued==job.queue.size() && job.tiles.size()==1,"pause keeps draft");
                job.state=RegionPreparation.State.RUNNING;
            }
            if(job.state!=RegionPreparation.State.PARTIAL)return;
            helper.assertTrue(partial[0] && job.tiles.size()==2 && job.missing.contains(unknown),"partial and missing");
            helper.assertTrue(!level.hasChunk(unknown.x,unknown.z),"no generated chunk");
            try{
                var bytes=job.tiles.get(right);
                var tag=net.minecraft.nbt.NbtIo.readCompressed(new java.io.ByteArrayInputStream(bytes));
                var draft=NativeSurfaceTile.load(tag);
                var water=draft.at(edge,row);var leaves=draft.at(edge+1,row);
                helper.assertTrue(water.water() && water.topY()==y && water.groundY()==y-1,"water and bed");
                helper.assertTrue(leaves.canopy() && leaves.topY()==y+3 && leaves.groundY()==y-1,"canopy and ground");
                java.nio.file.Files.write(java.nio.file.Path.of("surface-fixture.nbt.gz"),bytes);
                System.out.println("SURVEY_QA roof=28 ready=2 missing=1 paused=true maxStepNs="+peak[0]+" serverMeanTickMs="+level.getServer().getAverageTickTime());
            }catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
            helper.succeed();
        });
    }
    private static void checkPrivateExamples(net.minecraft.server.level.ServerLevel level) {
        var dir=java.nio.file.Path.of(System.getProperty("atlas.survey.samples","."));
        var manifest=dir.resolve("manifest.json");
        if(!java.nio.file.Files.isRegularFile(manifest))return;
        try(var reader=java.nio.file.Files.newBufferedReader(manifest)){
            var cases=com.google.gson.JsonParser.parseReader(reader).getAsJsonArray();
            for(var entry:cases){
                var item=entry.getAsJsonObject();
                var shape=new java.util.ArrayList<double[]>();
                for(var point:item.getAsJsonArray("outline")){
                    var p=point.getAsJsonArray();
                    shape.add(new double[]{p.get(0).getAsDouble(),p.get(1).getAsDouble()});
                }
                int cx=item.get("cx").getAsInt(),cz=item.get("cz").getAsInt();
                var tag=net.minecraft.nbt.NbtIo.readCompressed(dir.resolve(cx+"_"+cz+".nbt.gz").toFile());
                var chunk=StoredSurveyChunk.read(level,level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.BIOME),new net.minecraft.world.level.ChunkPos(cx,cz),tag);
                var image=new java.awt.image.BufferedImage(16,16,java.awt.image.BufferedImage.TYPE_INT_ARGB);
                int known=0, inside=0, buildings=0, canopy=0, water=0;
                for(int z=cz*16;z<cz*16+16;z++)for(int x=cx*16;x<cx*16+16;x++){
                    if(!com.biyi.atlas.map.MapPolygon.contains(shape,x+.5,z+.5))continue;
                    inside++;
                    var c=NativeSurfaceTile.read(chunk,x,z,level.getMinBuildHeight(),level.getMaxBuildHeight()-1);
                    if(c!=null){
                        int color=c.rgba();
                        image.setRGB(x&15,z&15,(color&0xff00ff00)|((color&255)<<16)|((color>>16)&255));
                        known++;if(c.building())buildings++;if(c.canopy())canopy++;if(c.water())water++;
                    }
                }
                var output=dir.resolve("pixels").resolve(item.get("id").getAsString().replace("/", "_"));
                java.nio.file.Files.createDirectories(output);
                javax.imageio.ImageIO.write(image,"png",output.resolve(cx+"_"+cz+".png").toFile());
                System.out.println("CHAPTER_QA "+item.get("id").getAsString()+" "+cx+","+cz+" inside="+inside+" known="+known
                        +" building="+buildings+" canopy="+canopy+" water="+water);
                if(inside>0 && known==0)throw new AssertionError("no native columns");
            }
        }catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
    }
}
