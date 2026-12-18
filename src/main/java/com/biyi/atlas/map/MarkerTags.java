package com.biyi.atlas.map;

import com.google.gson.*;
import java.util.*;

/** Ordered project labels. Name matching is case-insensitive, display spelling is preserved. */
public final class MarkerTags {
    private MarkerTags(){}
    public record Rule(String name, boolean visible, Integer color,boolean teleport){
        public Rule(String name,boolean visible,Integer color){this(name,visible,color,false);}
        public Rule {
            name=name.strip();
            if(name.isEmpty()||split(name).size()!=1||!split(name).get(0).equals(name))
                throw new IllegalArgumentException("请输入单个标签名称");
            if(color!=null)color &= 0xffffff;
        }
        public String hex(){return color==null?"":String.format(Locale.ROOT,"%06X",color);}
    }
    public record Style(boolean visible,Integer color){}
    public static String key(String name){return name.strip().toLowerCase(Locale.ROOT);}
    public static List<String> split(String text){
        var names=new LinkedHashMap<String,String>();
        if(text!=null)for(String n:text.split("[,，、;；\\r\\n]+")){
            if(!n.isBlank())names.putIfAbsent(key(n),n.strip());
        }
        return List.copyOf(names.values());
    }
    public static String replace(String tags,String old,String replacement){
        var list=new ArrayList<String>();
        for(String name:split(tags)){
            if(key(name).equals(key(old)))name=replacement;
            if(!name.isBlank())list.add(name);
        }
        return String.join("、",split(String.join("、",list)));
    }
    public static List<Rule> complete(List<Rule> saved,Collection<AtlasPlace> places){
        var rules=new LinkedHashMap<String,Rule>();
        for(var rule:saved)rules.putIfAbsent(key(rule.name),rule);
        for(var place:places)for(var name:split(place.tags()))
            rules.computeIfAbsent(key(name),k->new Rule(name,true,null));
        return List.copyOf(rules.values());
    }
    public static Style resolve(List<Rule> rules,String tags){
        Integer color=null;
        var keys=new HashSet<String>();
        for(String tag:split(tags))keys.add(key(tag));
        for(var rule:rules)if(keys.contains(key(rule.name))){
            if(!rule.visible)return new Style(false,null);
            if(color==null)color=rule.color;
        }
        return new Style(true,color);
    }
    public static boolean permitsTeleport(List<Rule> rules,String tags){
        var keys=new HashSet<String>();
        for(var tag:split(tags))keys.add(key(tag));
        return rules.stream().anyMatch(r->r.teleport&&keys.contains(key(r.name)));
    }
    public static JsonArray json(List<Rule> rules){
        var out=new JsonArray();
        for(var r:rules){
            var obj=new JsonObject();
            obj.addProperty("name",r.name);obj.addProperty("visible",r.visible);
            if(r.teleport)obj.addProperty("teleport",true);
            if(r.color!=null)obj.addProperty("color",r.hex());
            out.add(obj);
        }
        return out;
    }
    public static List<Rule> read(JsonObject root){
        if(!root.has("MarkerTags"))return List.of();
        var rules=new ArrayList<Rule>();
        for(var el:root.getAsJsonArray("MarkerTags")){
            var obj=el.getAsJsonObject();
            Integer color=null;
            if(obj.has("color")&&obj.get("color").getAsString().matches("[a-fA-F0-9]{6}"))
                color=Integer.parseInt(obj.get("color").getAsString(),16);
            rules.add(new Rule(obj.get("name").getAsString(),!obj.has("visible")||obj.get("visible").getAsBoolean(),color,new JsonPrimitive(true).equals(obj.get("teleport"))));
        }
        return List.copyOf(rules);
    }
}
