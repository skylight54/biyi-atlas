package com.biyi.atlas.map;

import com.google.gson.JsonObject;
import net.minecraft.util.GsonHelper;
import java.util.*;

public record NpcBinding(Mode mode,String condition,UUID entity,QuestDisplay quest){
    public NpcBinding(Mode mode,String condition,UUID entity){this(mode,condition,entity,QuestDisplay.NONE);}
    public enum Mode {
        FIXED("固定位置"),FOLLOW("实体跟随"),STORY("剧情驱动");
        public final String label;
        Mode(String label){this.label=label;}
    }
    public static final NpcBinding FIXED=new NpcBinding(Mode.FIXED,"",null);
    public NpcBinding {condition=condition==null?"":condition.strip();}
    public boolean valid(){
        if(mode==Mode.FOLLOW)return entity!=null;
        if(mode!=Mode.STORY)return true;
        if(condition.length()>120||!quest.valid())return false;
        if(condition.isBlank())return quest.source()!=QuestDisplay.Source.LEGACY;
        var seen=new HashSet<String>();
        for(String raw:condition.split("[,，、]",-1)){
            String part=raw.strip();
            if(!part.matches("!?[A-Za-z0-9_.+\\-]{1,64}"))return false;
            if(seen.contains(part.startsWith("!")?part.substring(1):"!"+part))return false;
            seen.add(part);
        }
        return true;
    }
    public java.util.function.Predicate<Set<String>> conditionTest(){
        if(!valid())return tags->false;
        if(mode!=Mode.STORY||condition.isBlank())return tags->true;
        Set<String> required=new HashSet<>(),excluded=new HashSet<>();
        for(String raw:condition.split("[,，、]")){
            String part=raw.strip();
            if(part.startsWith("!"))excluded.add(part.substring(1));else required.add(part);
        }
        return tags->tags.containsAll(required)&&Collections.disjoint(tags,excluded);
    }
    public JsonObject json(){
        var out=new JsonObject();out.addProperty("mode",mode.name());
        if(!condition.isEmpty())out.addProperty("condition",condition);
        if(entity!=null)out.addProperty("entity",entity.toString());
        if(!quest.equals(QuestDisplay.NONE))out.add("quest",quest.json());
        return out;
    }
    public static NpcBinding read(JsonObject obj){
        if(!obj.has("npcBinding"))return FIXED;
        try{
            var b=obj.getAsJsonObject("npcBinding");
            return new NpcBinding(Mode.valueOf(b.get("mode").getAsString()),GsonHelper.getAsString(b,"condition",""),
                    b.has("entity")?UUID.fromString(b.get("entity").getAsString()):null,QuestDisplay.read(b));
        }catch(RuntimeException invalid){return new NpcBinding(Mode.STORY,"",null);}
    }
}
