package com.biyi.atlas.map;

import com.google.gson.*;
import net.minecraft.world.level.ChunkPos;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

final class RegionLifecycleChecks {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static double[] p(double x,double z){return new double[]{x,z};}
    private static List<double[]> rect(double x,double z,double right,double bottom){
        return List.of(p(x,z),p(right,z),p(right,bottom),p(x,bottom));
    }
    private static void geometry(){
        var notch=List.of(p(0,0),p(10,0),p(10,10),p(7,10),p(7,4),p(3,4),p(3,10),p(0,10));
        var child=rect(1,1,9,9);
        var clipped=RegionPartition.fit(notch,child);
        check(RegionPartition.encloses(notch,clipped)&&clipped.size()==8,"chord across notch");
        check(RegionPartition.fit(notch,clipped)==clipped,"idempotent fit");
        for(var invalid:List.of(rect(1,5,9,9),rect(-10,-10,-5,-5))){
            try{RegionPartition.fit(notch,invalid);throw new AssertionError("split or lost child");}
            catch(IllegalArgumentException expected){}
        }
        check(!RegionPartition.overlap(child,rect(9,2,10,5)),"shared edge");
        check(RegionPartition.overlap(child,child)&&RegionPartition.overlap(rect(0,4,10,6),rect(4,0,6,10)),"cross/duplicate");
        var r=AtlasRegion.fromJson(JsonParser.parseString("{'id':'r','outline':[[0,0],[8,0],[8,8],[0,8]]}").getAsJsonObject());
        check(Arrays.equals(RegionPartition.snap(List.of(r),"",8.2,4,1),p(8,4)),"snap to segment");
        var updated=r.withModelSlot(UUID.randomUUID().toString()).withPass(new RegionPass("令牌","",false,"已抵达河湾"));
        var restored=AtlasRegion.fromJson(updated.toJson());
        check(restored.modelSlot().equals(updated.modelSlot())&&restored.pass().hint("").equals("已抵达河湾"),"pass & model");
    }
    private static void reuse(){
        var old=new TerrainSurvey();
        for(int x=-4;x<4;x++)for(int z=0;z<4;z++)old.put(x,z,70,1);
        old.putScene(-1,1,new int[16]);old.putGround(-1,1,new int[16]);
        var targets=List.of(new ChunkPos(-1,0),new ChunkPos(0,0),new ChunkPos(1,0));
        var plan=TerrainReuse.plan("one",old,targets,rect(-16,0,32,17));
        check(plan.skip().equals(Set.copyOf(targets.subList(0,2)))&&plan.retained().size()==32,"expand only one chunk");
        var shrink=TerrainReuse.plan("one",old,targets.subList(0,2),rect(-8,0,5,17));
        check(shrink.skip().size()==2&&shrink.retained().size()==12,"shrink clip without scan");
        check(shrink.retained().sceneAt(-1,1)!=null&&shrink.retained().groundAt(-1,1)!=null,"retain per-block detail");
        var partial=TerrainReuse.plan("two",shrink.retained(),targets.subList(0,2),rect(-8,0,15,17));
        check(partial.skip().equals(Set.of(targets.get(0)))&&!partial.retained().has(0,0),"rescan changed boundary");
    }
    private static byte[] doc(int n,String slot){
        JsonObject root=new JsonObject(),regions=new JsonObject();
        var list=new JsonArray();regions.add("list",list);root.add("Regions",regions);
        root.addProperty("revisionNumber",n);
        if(slot!=null){
            var r=new JsonObject();r.addProperty("id","r");r.addProperty("modelSlot",slot);list.add(r);
        }
        return root.toString().getBytes(StandardCharsets.UTF_8);
    }
    private static void history() throws Exception{
        var dir=Files.createTempDirectory("atlas-retention");
        try{
            var path=dir.resolve("content.json");var history=new EditHistory(path);
            var slot=UUID.randomUUID().toString();
            var first=ReleasedRegionModel.fileName("minecraft:overworld","r");
            var second=ReleasedRegionModel.fileName("minecraft:overworld","r",slot);
            var terrain=RegionAssets.terrain("r");
            history.write(doc(0,""));history.write(doc(1,slot));
            check(history.move(false)&&Arrays.equals(Files.readAllBytes(path),doc(0,"")),"undo delete model");
            check(history.move(true)&&history.expired().isEmpty(),"redo holds model");
            for(int i=2;i<=50;i++)history.write(doc(i,slot));
            check(history.expired().isEmpty(),"held through 50");
            history.write(doc(51,slot));
            check(history.expired().equals(Set.of(first)),"only retired model expires");
            history.acknowledge(Set.of(first));
            history.write(doc(52,null));
            for(int i=53;i<=102;i++)history.write(doc(i,null));
            check(history.expired().equals(Set.of(terrain,second)),"region expires");
            var folder=Files.createDirectories(dir.resolve("biyi_atlas_terrain"));
            var draft=Files.createFile(folder.resolve(terrain+".draft"));
            var file=Files.createFile(folder.resolve(terrain));
            var sibling=Files.createFile(folder.resolve(RegionAssets.terrain("other")));
            var model=Files.createFile(Files.createDirectories(dir.resolve("model-workspace")).resolve(second));
            var keys=history.expired();keys.add("../content.json");
            check(RegionAssets.clean(dir,keys,true)&&RegionAssets.clean(dir,keys,false),"clean");
            check(!Files.exists(file)&&!Files.exists(draft)&&!Files.exists(model)&&Files.exists(sibling)&&Files.exists(path),"bounded cleanup");
            history.acknowledge(keys);
            history.write(doc(103,slot));history.move(false);history.write(doc(104,null));
            check(history.expired().equals(Set.of(terrain,second)),"discard redo branch");
        }finally{
            try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
        }
    }
    static void run(){
        geometry();reuse();
        try{history();}catch(Exception e){throw new AssertionError(e);}
        System.out.println("RegionLifecycleChecks PASS");
    }
}
