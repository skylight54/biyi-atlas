package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Player-only projection. Live positions never replace the author's source coordinates. */
final class PlayerMarkers {
    private PlayerMarkers(){}
    private record Entry(AtlasPlace place,Integer nameColor,String stage,String title,String group,int runtimeId,List<Objective> rows){}
    record Objective(AtlasPlace place,String group,String stage,String title,String detail,QuestDisplay.Stage state){
        static Objective read(AtlasPlace p,com.google.gson.JsonObject o){
            var s=QuestDisplay.Stage.valueOf(o.get("questStage").getAsString());
            return new Objective(p,o.get("questGroup").getAsString(),s.label,
                    net.minecraft.util.GsonHelper.getAsString(o,"questTitle",""),
                    net.minecraft.util.GsonHelper.getAsString(o,"questDetail",""),s);
        }
    }
    static final Map<String,Map<Integer,String>> autoLinks=new HashMap<>();
    static final SortedMap<Integer,String> quests=new TreeMap<>();
    static String questStatus="等待服务端";
    static final Map<Integer,String> recipients=new HashMap<>();
    static final Map<Integer,List<Integer>> incoming=new HashMap<>();
    static final Map<Integer,Integer> nextQuest=new HashMap<>();
    static final Set<Integer> instant=new HashSet<>();
    static int catalogRevision;
    static void resetCatalog(){autoLinks.clear();quests.clear();incoming.clear();nextQuest.clear();recipients.clear();instant.clear();catalogRevision++;questStatus="等待服务端";}
    private static final Map<String,Entry> published=new LinkedHashMap<>();
    private static List<MarkerTags.Rule> rules;
    private static final Map<String,MarkerTags.Style> styles=new HashMap<>();
    private static final Set<String> travel=new HashSet<>();
    static void permission(AtlasPlace p,boolean enabled){
        if(enabled)travel.add(p.key());else travel.remove(p.key());
    }
    static boolean canTravel(AtlasPlace p){return p!=null&&p.interactive()&&travel.contains(p.key());}
    static void clear(){travel.clear();published.clear();styles.clear();rules=null;}
    static void put(AtlasPlace p,Integer color,String stage,String title,String group,int runtimeId,com.google.gson.JsonObject packet){
        var rows=new ArrayList<Objective>();
        if(!group.isEmpty()&&!stage.isEmpty()&&!stage.equals("DONE")){
            rows.add(Objective.read(p,packet));
            if(packet.has("otherObjectives"))for(var row:packet.getAsJsonArray("otherObjectives"))
                rows.add(Objective.read(p,row.getAsJsonObject()));
        }
        published.put(p.key(),new Entry(p,color,stage,title,group,runtimeId,List.copyOf(rows)));
        for(var row:rows)AtlasTracker.receivedObjective(p.dimension(),row.group());
    }
    /** Use vanilla interpolation for a loaded, published NPC. Never search by name or nearest entity. */
    static net.minecraft.world.entity.LivingEntity liveEntity(AtlasPlace place) {
        if(place==null || !place.isNpc())return null;
        var entry=published.get(place.key());
        if(entry==null || entry.runtimeId<=0 || !entry.place.equals(place))return null;
        var level=net.minecraft.client.Minecraft.getInstance().level;
        if(level==null || !place.dimension().equals(level.dimension().location()))return null;
        if(!(level.getEntity(entry.runtimeId) instanceof net.minecraft.world.entity.LivingEntity entity)
                || entity instanceof net.minecraft.world.entity.player.Player || !entity.isAlive())return null;
        if(AtlasVisibility.hiddenByLockedRegion(entity.getX(),entity.getZ(),place.dimension(),place.layer()))return null;
        return entity;
    }
    static String group(AtlasPlace p){
        var e=p==null?null:published.get(p.key());
        return e==null?"":e.group;
    }
    static Objective objective(AtlasPlace p,String group){
        var e=p==null?null:published.get(p.key());
        if(e!=null)for(var row:e.rows)if(group.isEmpty()||group.equals(row.group))return row;
        return null;
    }
    static List<Objective> objectives(ResourceLocation dim,String group){
        var list=new ArrayList<Objective>();
        for(var e:published.values()){
            var p=e.place;
            if(e.rows.isEmpty()||!p.dimension().equals(dim)||!p.interactive())continue;
            if(!AtlasVisibility.visible(AtlasVisibility.Kind.PLACE,p.region(),p.x(),p.z(),false,dim,p.layer()))continue;
            for(var row:e.rows)if(group.isEmpty()||row.group.equals(group))list.add(row);
        }
        var player=net.minecraft.client.Minecraft.getInstance().player;
        list.sort(Comparator.<Objective>comparingInt(o->switch(o.state){
            case READY->0;case ACTIVE->1;default->2;
        }).thenComparingDouble(o->player==null?0:Math.hypot(o.place.x()-player.getX(),o.place.z()-player.getZ())));
        return list;
    }
    static String questTitle(AtlasPlace p){
        var e=published.get(p.key());
        return e==null?"":e.title;
    }
    static String stage(AtlasPlace p){
        var e=published.get(p.key());
        if(e!=null&&!e.stage.isEmpty())for(var s:QuestDisplay.Stage.values())if(s.name().equals(e.stage))return s.label;
        return "";
    }
    static void remove(String key){published.remove(key);travel.remove(key);}
    static AtlasPlace received(String key){
        var e=published.get(key);return e==null?null:e.place;
    }
    private static MarkerTags.Style style(AtlasPlace p){
        var current=AtlasContent.get().markerTags();
        if(rules!=current){styles.clear();rules=current;}
        return styles.computeIfAbsent(p.tags(),text->MarkerTags.resolve(current,text));
    }
    static int color(AtlasPlace p,int fallback){
        if(p==null||!p.isNpc())return fallback;
        var e=published.get(p.key());
        Integer c=AtlasAuthoring.confirmed()&&(e==null||e.stage.isEmpty())?style(p).color():e==null?null:e.nameColor;
        return c==null?fallback:0xff000000|c;
    }
    private static AtlasPlace preview(AtlasPlace p){
        if(!style(p).visible())return null;
        if(p.binding().mode()==NpcBinding.Mode.FIXED&&p.binding().entity()==null)return p;
        return received(p.key());
    }
    static AtlasPlace current(AtlasPlace previous){
        if(previous==null)return null;
        if(previous.isNpc()&&!AtlasAuthoring.confirmed())return received(previous.key());
        var local=AtlasContent.get().placeByKey(previous.key());
        return local!=null&&local.isNpc()?preview(local):local;
    }
    static List<AtlasPlace> at(ResourceLocation dim,int layer){
        List<AtlasPlace> places=AtlasContent.get().placesAt(dim,layer);
        if(AtlasAuthoring.confirmed()){
            places.replaceAll(p->p.isNpc()?preview(p):p);
            places.removeIf(p->p==null||!p.dimension().equals(dim)||p.layer()!=layer);
        }else{
            places.removeIf(AtlasPlace::isNpc);
            for(var entry:published.values()){
                var p=entry.place;
                if(p.dimension().equals(dim)&&p.layer()==layer)places.add(p);
            }
        }
        return places;
    }
}
