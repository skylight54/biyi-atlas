package com.biyi.atlas.map;

import com.google.gson.JsonObject;
import java.util.Base64;
import java.util.Objects;

/** Canonical RGBA, no file paths, compressed image decoders or arbitrary NBT on the receiving side. */
public record RegionPass(String name,String pixels,boolean showLockedName,String unlockHint){
    public RegionPass(String name,String pixels,boolean showLockedName){this(name,pixels,showLockedName,"");}
    public String hint(String fallback){return unlockHint.isBlank()?fallback:unlockHint;}
    public static final int SIZE=32, BYTES=SIZE*SIZE*4;
    public static final RegionPass DEFAULT=new RegionPass("","",true);
    public RegionPass{
        name=Objects.requireNonNullElse(name,"").strip();
        if(name.length()>48||name.chars().anyMatch(Character::isISOControl))name="";
        unlockHint=Objects.requireNonNullElse(unlockHint,"").strip();
        if(unlockHint.length()>64||unlockHint.indexOf('§')>=0||unlockHint.chars().anyMatch(Character::isISOControl))unlockHint="";
        if(!valid(pixels))pixels="";
    }
    public static boolean valid(String s){
        if(s==null||s.length()!=(BYTES+2)/3*4)return false;
        try{return Base64.getDecoder().decode(s).length==BYTES;}
        catch(IllegalArgumentException bad){return false;}
    }
    public String title(String area){
        return !name.isBlank()?name:area.isBlank()?"区域许可证":area+"通行证";
    }
    public void save(JsonObject region){
        if(!name.isBlank())region.addProperty("passName",name);
        if(!pixels.isEmpty())region.addProperty("passPixels",pixels);
        if(!unlockHint.isBlank())region.addProperty("unlockHint",unlockHint);
        if(!showLockedName)region.addProperty("showLockedName",false);
    }
    public static RegionPass read(JsonObject region){
        return new RegionPass(net.minecraft.util.GsonHelper.getAsString(region,"passName",""),
                net.minecraft.util.GsonHelper.getAsString(region,"passPixels",""),
                net.minecraft.util.GsonHelper.getAsBoolean(region,"showLockedName",true),net.minecraft.util.GsonHelper.getAsString(region,"unlockHint",""));
    }
}
