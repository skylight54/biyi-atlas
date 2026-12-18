package com.biyi.atlas.map;

import com.google.gson.*;
import java.util.*;

/** Per-NPC quest mapping. Only the resolved stage and appearance are sent to a player. */
public record QuestDisplay(Source source,int id,String prefix,List<Style> styles,Gate gate,List<Integer> prerequisites) {
    public enum Gate {
        AUTO("跟随 CNPC"), ALL("全部完成"), ANY("任一完成"), NONE("无前置");
        public final String label;
        Gate(String label){this.label=label;}
    }
    public QuestDisplay(Source source,int id,String prefix,List<Style> styles){
        this(source,id,prefix,styles,Gate.AUTO,List.of());
    }
    public static final int MAX_REQUIREMENTS=32;
    public boolean allowsOffer(Collection<Integer> incoming,java.util.function.IntPredicate finished){
        if(!usesCnpc()||gate==Gate.NONE)return true;
        if(gate==Gate.AUTO)return incoming.isEmpty()||incoming.stream().anyMatch(finished::test);
        if(prerequisites.isEmpty())return false;
        return gate==Gate.ALL?prerequisites.stream().allMatch(finished::test)
                :prerequisites.stream().anyMatch(finished::test);
    }
    public enum Source {
        LEGACY("仅条件"), TAG("原版 Tag"), CNPC("CNPC"), DUAL("双源");
        public final String label;
        Source(String label){this.label=label;}
    }
    public enum Stage {
        AVAILABLE("可接取","quest_offer",0xffcf6a), ACTIVE("进行中","quest_active",0x91caff),
        READY("可交付","quest_ready",0x87ebc1), DONE("已完成","quest_done",0xb6c0c5);
        public final String label,icon;
        public final int color;
        Stage(String label,String icon,int color){this.label=label;this.icon=icon;this.color=color;}
    }
    public record Style(boolean visible,String icon,Integer color){}
    public static final List<Style> DEFAULTS=Arrays.stream(Stage.values()).map(s->new Style(true,s.icon,s.color)).toList();
    public static final QuestDisplay NONE=new QuestDisplay(Source.LEGACY,-1,"",DEFAULTS);
    public QuestDisplay{
        styles=List.copyOf(styles);prefix=prefix.strip();
        prerequisites=List.copyOf(prerequisites);
        if(styles.size()!=Stage.values().length)throw new IllegalArgumentException("需要四个阶段");
    }
    public boolean valid(){
        boolean manual=gate==Gate.ANY||gate==Gate.ALL;
        if(manual&&(!usesCnpc()||prerequisites.isEmpty()))return false;
        if(!manual&&!prerequisites.isEmpty()||prerequisites.size()>MAX_REQUIREMENTS)return false;
        if(prerequisites.stream().anyMatch(n->n<0||n==id)||new HashSet<>(prerequisites).size()!=prerequisites.size())return false;
        return (source!=Source.CNPC&&source!=Source.DUAL||id>=0)
                &&(source!=Source.TAG&&source!=Source.DUAL||validPrefix(prefix));
    }
    public static boolean validPrefix(String prefix){return prefix.matches("[a-zA-Z0-9._+-]{1,54}");}
    public static Set<String> snapshot(String prefix,Stage stage){
        return switch(stage){
            case AVAILABLE -> Set.of();
            case ACTIVE -> Set.of(prefix+"_start");
            case READY -> Set.of(prefix+"_start",prefix+"_ready");
            case DONE -> Set.of(prefix+"_done");
        };
    }
    public boolean usesCnpc(){return source==Source.CNPC||source==Source.DUAL;}
    public Stage fromTags(Set<String> tags){
        if(tags.contains(prefix+"_done"))return Stage.DONE;
        if(tags.contains(prefix+"_ready"))return Stage.READY;
        if(tags.contains(prefix+"_start"))return Stage.ACTIVE;
        return Stage.AVAILABLE;
    }
    public Stage resolve(Set<String> tags,boolean installed,java.util.function.IntFunction<Stage> lookup){
        return switch(source){
            case TAG -> fromTags(tags);
            case CNPC -> installed?lookup.apply(id):null;
            case DUAL -> installed?lookup.apply(id):fromTags(tags);
            case LEGACY -> null;
        };
    }
    public Style style(Stage stage){return styles.get(stage.ordinal());}
    public AtlasPlace render(AtlasPlace p,Stage stage){
        if(stage==null||!style(stage).visible())return null;
        var icon=style(stage).icon();
        return new AtlasPlace(p.name(),p.type(),p.dimension(),p.layer(),p.region(),p.x(),p.z(),icon.isEmpty()?p.icon():icon,
                p.rgb(),p.description(),p.alwaysLabel(),p.interactive(),p.markerId(),p.tags(),p.blockY());
    }
    public JsonObject json(){
        var o=new JsonObject();o.addProperty("source",source.name());o.addProperty("id",id);o.addProperty("prefix",prefix);
        var array=new JsonArray();
        for(var s:styles){
            var item=new JsonObject();item.addProperty("visible",s.visible);item.addProperty("icon",s.icon);
            if(s.color!=null)item.addProperty("color",s.color&0xffffff);
            array.add(item);
        }
        o.add("styles",array);
        o.addProperty("gate",gate.name());
        var ids=new JsonArray();prerequisites.forEach(ids::add);o.add("prerequisites",ids);
        return o;
    }
    public static QuestDisplay read(JsonObject b){
        if(!b.has("quest"))return NONE;
        var o=b.getAsJsonObject("quest");var styles=new ArrayList<Style>();
        for(var el:o.getAsJsonArray("styles")){
            var e=el.getAsJsonObject();
            styles.add(new Style(e.get("visible").getAsBoolean(),e.get("icon").getAsString(),e.has("color")?e.get("color").getAsInt()&0xffffff:null));
        }
        Gate gate=o.has("gate")?Gate.valueOf(o.get("gate").getAsString()):Gate.AUTO;
        var ids=new ArrayList<Integer>();
        if(o.has("prerequisites"))for(var el:o.getAsJsonArray("prerequisites")){
            if(ids.size()>=MAX_REQUIREMENTS)throw new IllegalArgumentException("前置任务过多");
            ids.add(Integer.parseInt(el.getAsString()));
        }
        return new QuestDisplay(Source.valueOf(o.get("source").getAsString()),o.get("id").getAsInt(),o.get("prefix").getAsString(),styles,gate,ids);
    }
}
