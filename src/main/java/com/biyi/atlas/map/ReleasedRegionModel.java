package com.biyi.atlas.map;

import net.minecraft.nbt.*;
import net.minecraft.core.BlockPos;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.zip.GZIPInputStream;

/** Released model format and bounded decoding shared by hosts and clients. */
public final class ReleasedRegionModel {
    public static final String PUBLISHED="model-published";
    public static final String LEGACY="model-drafts";
    public static final int LIMIT=12*1024*1024, PART=32768;
    private static final int DECOMPRESSED_LIMIT=32*1024*1024, MAX_CELLS=1500000;
    private ReleasedRegionModel(){}
    public static String fileName(String dimension,String region,String slot){
        return fileName(dimension,slot.isEmpty()?region:region+"#"+java.util.UUID.fromString(slot));
    }
    public static String fileName(String dimension,String region){
        return UUID.nameUUIDFromBytes((dimension+"/"+region).getBytes(StandardCharsets.UTF_8))+".nbt";
    }
    public static CompoundTag decode(byte[] data)throws IOException{
        if(data.length>LIMIT)throw new IOException("模型传输体积超限");
        try(var gzip=new GZIPInputStream(new ByteArrayInputStream(data))){
            byte[] raw=gzip.readNBytes(DECOMPRESSED_LIMIT+1);
            if(raw.length>DECOMPRESSED_LIMIT)throw new IOException("模型解压体积超限");
            return NbtIo.read(new DataInputStream(new ByteArrayInputStream(raw)),new NbtAccounter(80L*1024*1024));
        }
    }
    public static byte[] filtered(byte[] input,BiPredicate<Double,Double> permit)throws IOException{
        var model=decode(input);var positions=model.getLongArray("positions");var states=model.getIntArray("states");
        byte[] lights=model.getByteArray("lights");
        if(!model.contains("palette",Tag.TAG_LIST)||positions.length==0||positions.length>MAX_CELLS||
                states.length!=positions.length||lights.length!=0&&lights.length!=positions.length)
            throw new IOException("区域模型格式不受支持，请用作者端重新发布");
        var palette=model.getList("palette",Tag.TAG_COMPOUND);
        var usedPalette=new ListTag();
        int[] remap=new int[palette.size()];java.util.Arrays.fill(remap,-1);
        var allowed=new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        var columns=new it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap();
        int n=0;
        for(int i=0;i<positions.length;i++){
            long pos=positions[i];int x=BlockPos.getX(pos),z=BlockPos.getZ(pos);
            long column=((long)x<<32)|(z&0xffffffffL);
            if(!columns.containsKey(column))columns.put(column,permit.test(x+.5,z+.5));
            if(!columns.get(column))continue;
            int state=states[i];
            if(state<0||state>=remap.length)throw new IOException("无效方块模型索引");
            if(remap[state]<0){remap[state]=usedPalette.size();usedPalette.add(palette.get(state));}
            allowed.add(pos);positions[n]=pos;states[n]=remap[state];
            if(lights.length!=0)lights[n]=lights[i];
            n++;
        }
        var safe=new CompoundTag();
        safe.putLong("origin",model.getLong("origin"));
        safe.put("palette",usedPalette);
        safe.putLongArray("positions",java.util.Arrays.copyOf(positions,n));
        safe.putIntArray("states",java.util.Arrays.copyOf(states,n));
        if(lights.length!=0)safe.putByteArray("lights",java.util.Arrays.copyOf(lights,n));
        var buildings=new ListTag();
        for(var entry:model.getList("buildings",Tag.TAG_COMPOUND)){
            var data=(CompoundTag)entry;
            // Omit a building's details if its designated entrance is in a locked section.
            if(data.contains("entrance",Tag.TAG_LONG)&&!allowed.contains(data.getLong("entrance")))continue;
            long[] cells=java.util.Arrays.stream(data.getLongArray("marked")).filter(allowed::contains).toArray();
            if(cells.length==0)continue;
            var building=new CompoundTag();
            if(data.hasUUID("id"))building.putUUID("id",data.getUUID("id"));
            building.putString("name",data.getString("name"));building.putString("description",data.getString("description"));
            if(data.contains("entrance",Tag.TAG_LONG))building.putLong("entrance",data.getLong("entrance"));
            building.putLongArray("marked",cells);buildings.add(building);
        }
        safe.put("buildings",buildings);
        var result=new ByteArrayOutputStream();NbtIo.writeCompressed(safe,result);
        if(result.size()>LIMIT)throw new IOException("区域模型大于下载上限，请拆分区域");
        return result.toByteArray();
    }
}
