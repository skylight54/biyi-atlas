package com.biyi.atlas.client;

import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.ModList;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/** Manual check only. No credentials, world data, downloads, or server-side calls. */
final class AtlasUpdates {
    private AtlasUpdates(){}
    private static final String PAGE="https://github.com/skylight54/biyi-atlas/releases";
    private static final String ENDPOINT="https://api.github.com/repos/skylight54/biyi-atlas/releases?per_page=30";
    private static final Pattern VERSION=Pattern.compile("v?(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})(?:-preview\\.(\\d{1,6}))?");
    record Version(int major,int minor,int patch,int preview) implements Comparable<Version>{
        static Version parse(String text){
            var v=VERSION.matcher(text);
            if(!v.matches())return null;
            return new Version(Integer.parseInt(v.group(1)),Integer.parseInt(v.group(2)),Integer.parseInt(v.group(3)),
                    v.group(4)==null?Integer.MAX_VALUE:Integer.parseInt(v.group(4)));
        }
        @Override public int compareTo(Version other){
            return java.util.Comparator.comparingInt(Version::major).thenComparingInt(Version::minor)
                    .thenComparingInt(Version::patch).thenComparingInt(Version::preview).compare(this,other);
        }
    }
    static String latest(String raw,String installed){
        var current=Version.parse(installed);
        if(current==null)throw new IllegalArgumentException("version");
        Version best=null;
        String tag="";
        for(var el:JsonParser.parseString(raw).getAsJsonArray()){
            var row=el.getAsJsonObject();
            if(row.get("draft").getAsBoolean())continue;
            String name=row.get("tag_name").getAsString();
            var candidate=Version.parse(name);
            if(candidate==null)continue;
            if(current.preview==Integer.MAX_VALUE&&(candidate.preview!=Integer.MAX_VALUE||row.get("prerelease").getAsBoolean()))continue;
            if(best==null||candidate.compareTo(best)>0){best=candidate;tag=name;}
        }
        if(best==null)return "未找到适用的发行版";
        return best.compareTo(current)>0?"发现新版 "+tag:"暂无更新";
    }
    private static String check(String installed){
        HttpURLConnection connection=null;
        try{
            connection=(HttpURLConnection)URI.create(ENDPOINT).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent","Biyi-Atlas-Update-Check");
            connection.setConnectTimeout(5000);connection.setReadTimeout(8000);
            int status=connection.getResponseCode();
            if(status==403||status==429)return "请求受限，请稍后重试";
            if(status!=200)return "GitHub 暂不可用";
            try(var stream=connection.getInputStream()){
                byte[] bytes=stream.readNBytes(1048577);
                if(bytes.length>1048576)return "响应过大，请查看发行页";
                return latest(new String(bytes,StandardCharsets.UTF_8),installed);
            }
        }catch(Exception error){return "检查失败，请查看发行页";}
        finally{if(connection!=null)connection.disconnect();}
    }
    private static String result="";
    private static long retry;
    static String installed(){
        return ModList.get().getModContainerById("biyi_atlas").orElseThrow().getModInfo().getVersion().toString();
    }
    static String status(){return result.isBlank()?"v"+installed():result;}
    static void request(){
        if(System.currentTimeMillis()<retry)return;
        String installed=installed();
        result="正在检查…";retry=System.currentTimeMillis()+30000;
        CompletableFuture.supplyAsync(()->check(installed)).thenAccept(text->Minecraft.getInstance().execute(()->result=text));
    }
    static void releases(){net.minecraft.Util.getPlatform().openUri(PAGE);}
}
