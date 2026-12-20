package com.biyi.atlas.server;

import com.biyi.atlas.map.QuestDisplay.Stage;
import com.biyi.atlas.net.*;
import com.google.gson.*;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.network.PacketDistributor;
import java.lang.reflect.*;
import java.util.*;

/** Optional CustomNPCs adapter. No quest acceptance, completion or reward calls. */
public final class CnpcQuests {
    private CnpcQuests(){}
    private static final boolean PRESENT=ModList.get().isLoaded("customnpcs");
    private static boolean warned;
    private static final Access API=init();
    private static void warn(Throwable error){
        if(!warned){warned=true;LogUtils.getLogger().warn("[BiyiAtlas] CNPC 任务读取失败，暂时隐藏关联任务",error);}
    }
    public static boolean installed(){return PRESENT;}
    private static Access init(){
        if(!PRESENT)return null;
        try{return new Access();}
        catch(ReflectiveOperationException|LinkageError|RuntimeException error){warn(error);return null;}
    }
    private static final class Access{
        final Field instance,quests;
        final Method get,title,active,ready,finished,available;
        Access() throws ReflectiveOperationException{
            Class<?> controller=Class.forName("noppes.npcs.controllers.QuestController");
            instance=controller.getField("instance");quests=controller.getField("quests");
            get=controller.getMethod("get",int.class);
            title=Class.forName("noppes.npcs.api.handler.data.IQuest").getMethod("getName");
            Class<?> progress=Class.forName("noppes.npcs.controllers.PlayerQuestController");
            active=progress.getMethod("isQuestActive",Player.class,int.class);
            ready=progress.getMethod("isQuestCompleted",Player.class,int.class);
            finished=progress.getMethod("isQuestFinished",Player.class,int.class);
            available=progress.getMethod("canQuestBeAccepted",Player.class,int.class);
        }
    }
    public static Stage stage(ServerPlayer player,int id){
        if(API==null)return null;
        try{
            Object registry=API.instance.get(null);
            if(registry==null||API.get.invoke(registry,id)==null)return null;
            if((boolean)API.active.invoke(null,player,id))
                return (boolean)API.ready.invoke(null,player,id)?Stage.READY:Stage.ACTIVE;
            if((boolean)API.available.invoke(null,player,id))return Stage.AVAILABLE;
            return (boolean)API.finished.invoke(null,player,id)?Stage.DONE:null;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError error){warn(error);return null;}
    }
    // A repeatable quest may already be available again. Use completion history
    // directly, never infer it from the currently displayed icon.
    static boolean finished(ServerPlayer player,int id){
        if(API==null)return false;
        try{
            return API.get.invoke(API.instance.get(null),id)!=null&&(boolean)API.finished.invoke(null,player,id);
        }catch(ReflectiveOperationException|RuntimeException|LinkageError error){warn(error);return false;}
    }
    static Map<Integer,List<Integer>> incoming(){
        var result=new HashMap<Integer,List<Integer>>();
        if(API==null)return result;
        try{
            var all=(Map<?,?>)API.quests.get(API.instance.get(null));
            var next=Class.forName("noppes.npcs.controllers.data.Quest").getField("nextQuestid");
            for(var e:all.entrySet())if(e.getKey() instanceof Integer id&&e.getValue()!=null){
                int to=next.getInt(e.getValue());
                if(to>=0&&to!=id&&all.containsKey(to))result.computeIfAbsent(to,k->new ArrayList<>()).add(id);
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError error){warn(error);}
        return result;
    }
    static Object quest(int id) throws ReflectiveOperationException {
        return API==null?null:API.get.invoke(API.instance.get(null),id);
    }
    static String title(int id){
        if(API==null)return "";
        try{
            Object quest=API.get.invoke(API.instance.get(null),id);
            if(quest==null)return "";
            String name=Objects.toString(API.title.invoke(quest),"").strip();
            return name.substring(0,Math.min(100,name.length()));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError error){warn(error);return "";}
    }
    public static SortedMap<Integer,String> catalog(){
        var names=new TreeMap<Integer,String>();
        if(API!=null)try{
            var all=(Map<?,?>)API.quests.get(API.instance.get(null));
            for(var q:all.entrySet())if(q.getKey() instanceof Integer id&&q.getValue()!=null){
                var name=Objects.toString(API.title.invoke(q.getValue()),"").strip();
                names.put(id,name.substring(0,Math.min(100,name.length())));
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError error){warn(error);}
        return names;
    }
    private static long revision;
    static long revision(){return revision;}
    public static void refresh(ServerPlayer player){
        if(!player.isCreative()&&!player.hasPermissions(2))return;
        revision++;
        sendCatalog(player);
    }
    public static void sendCatalog(ServerPlayer player){
        if(!player.isCreative()&&!player.hasPermissions(2))return;
        var list=catalog();
        var links=incoming();
        var byName=new HashMap<String,List<Integer>>();
        JsonArray batch=new JsonArray();
        var header=new JsonObject();header.addProperty("kind","questSource");
        header.addProperty("status",!PRESENT?"未安装":API==null?"接口不兼容":"已连接");
        batch.add(header);
        for(var entry:list.entrySet()){
            var row=new JsonObject();row.addProperty("kind","questEntry");
            row.addProperty("id",entry.getKey());row.addProperty("title",entry.getValue());
            var parents=links.get(entry.getKey());
            if(parents!=null){
                var ids=new JsonArray();parents.forEach(ids::add);row.add("incoming",ids);
            }
            completion(entry.getKey(),row);batch.add(row);
            if(row.has("recipient")&&!row.get("recipient").getAsString().isBlank())
                byName.computeIfAbsent(row.get("recipient").getAsString(),k->new ArrayList<>()).add(entry.getKey());
            if(batch.size()>=64){send(player,batch);batch=new JsonArray();}
        }
        if(!batch.isEmpty())send(player,batch);
        if(API!=null)try{sendLinks(player,byName);}catch(RuntimeException error){warn(error);}
    }
    // Author-only, including conditional branches that this player cannot open.
    private static void sendLinks(ServerPlayer player,Map<String,List<Integer>> byName){
        String raw=AtlasRegionRegistry.rawContentText(player.server);
        if(raw==null||raw.isBlank())return;
        var places=AtlasElementService.section(JsonParser.parseString(raw).getAsJsonObject(),"Places","places");
        if(places==null||!places.isJsonArray())return;
        var graph=new CnpcDialogs();
        var batch=new JsonArray();
        for(var item:places.getAsJsonArray())try{
            var p=com.biyi.atlas.map.AtlasPlace.fromJson(item.getAsJsonObject());
            if(p==null||!p.isNpc()||p.binding().entity()==null||
                    p.binding().mode()==com.biyi.atlas.map.NpcBinding.Mode.STORY)continue;
            var level=player.server.getLevel(net.minecraft.resources.ResourceKey.create(
                    net.minecraft.core.registries.Registries.DIMENSION,p.dimension()));
            if(level==null)continue;
            var uuid=p.binding().entity();
            var actor=CnpcVisibility.actor(level,uuid,level.getEntity(uuid));
            if(actor==null)continue;
            var roles=new TreeMap<Integer,String>();
            for(int id:graph.routes(actor,null).linked())roles.put(id,"自动接");
            for(int id:byName.getOrDefault(actor.name(),List.of()))roles.merge(id,"自动交",(a,b)->"自动接交");
            for(var e:roles.entrySet()){
                var row=new JsonObject();row.addProperty("kind","questLink");row.addProperty("key",p.key());
                row.addProperty("id",e.getKey());row.addProperty("role",e.getValue());batch.add(row);
                if(batch.size()>=64){send(player,batch);batch=new JsonArray();}
            }
        }catch(RuntimeException error){warn(error);}
        if(!batch.isEmpty())send(player,batch);
    }
    // Optional metadata. Older forks may expose progress without the recipient fields.
    private static void completion(int id,JsonObject row){
        try{
            Object quest=API.get.invoke(API.instance.get(null),id);
            if(quest==null)return;
            var type=quest.getClass();
            var mode=type.getField("completion").get(quest);
            if(mode instanceof Enum<?> value){
                if("Instant".equals(value.name()))row.addProperty("instant",true);
                else if("Npc".equals(value.name())){
                    String name=Objects.toString(type.getField("completerNpc").get(quest),"").strip();
                    row.addProperty("recipient",name.substring(0,Math.min(100,name.length())));
                }
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
    }
    private static void send(ServerPlayer player,JsonArray data){
        AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),new ElementGeometryMessage(false,data.toString()));
    }
}
