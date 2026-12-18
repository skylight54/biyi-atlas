package com.biyi.atlas.map;

import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

/** Read-only comparison for a saved singleplayer region. Outputs aggregate counts only. */
public final class SavedLandmarkCheck {
    public static void main(String[] args) throws Exception {
        var rows=JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject()
                .getAsJsonObject("Regions").getAsJsonArray("list");
        for(var row:rows) {
            var area=AtlasRegion.fromJson(row.getAsJsonObject());
            if(!area.id().equals(args[2]))continue;
            var survey=new LandmarkSurvey(area);
            for(var pos:survey.chunks()) survey.accept(pos,read(Path.of(args[1]),pos));
            System.out.println("STRUCTURE_SUMMARY "+survey.summary());
            return;
        }
        throw new IllegalArgumentException("Unknown region");
    }
    private static CompoundTag read(Path dir,ChunkPos pos) throws IOException {
        Path file=dir.resolve("r."+Math.floorDiv(pos.x,32)+"."+Math.floorDiv(pos.z,32)+".mca");
        if(!Files.exists(file))return null;
        try(var region=new RandomAccessFile(file.toFile(),"r")){
            long key=4*((pos.z&31)*32+(pos.x&31));
            region.seek(key);
            int location=region.readInt();
            if(location==0)return null;
            region.seek((location>>>8)*4096L);
            int length=region.readInt()-1;
            int codec=region.readUnsignedByte();
            if(length<=0 || length>(location&255)*4096-5)throw new IOException("Invalid region record");
            byte[] data=new byte[length];region.readFully(data);
            region.seek(key);
            if(region.readInt()!=location)throw new IOException("Chunk changed during read");
            var input=new ByteArrayInputStream(data);
            try(var decoded=new DataInputStream(switch(codec){
                case 1 -> new GZIPInputStream(input);
                case 2 -> new InflaterInputStream(input);
                case 3 -> input;
                default -> throw new IOException("Unsupported compression "+codec);
            })){return NbtIo.read(decoded);}
        }
    }
}
