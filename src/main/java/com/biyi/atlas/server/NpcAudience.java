package com.biyi.atlas.server;

import com.biyi.atlas.map.*;
import com.biyi.atlas.net.*;
import com.google.gson.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.network.PacketDistributor;
import java.util.*;

/** Compiled only during a normal content sync. Poll loaded entities and player tags without reading world files. */
final class NpcAudience {
    private static final Map<UUID,List<Entry>> active=new HashMap<>();
    private final List<Entry> dynamic=new ArrayList<>();
    private final List<MarkerTags.Rule> rules;
    private final Set<String> visible;
    private final Progress initial=new Progress();
    private Map<Integer,List<Integer>> incoming;
    private long questRevision;
    private record Task(int id,QuestDisplay.Stage stage,String title,String detail){
        void write(JsonObject row){
            row.addProperty("questStage",stage.name());
            row.addProperty("questGroup",group("cnpc/"+id));
            row.addProperty("questTitle",title);
            row.addProperty("questDetail",detail);
        }
    }
    private static String group(String identity){
        return UUID.nameUUIDFromBytes(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
    private static final class Progress {
        final CnpcDialogs dialogs=new CnpcDialogs();
        Map<String,List<Integer>> recipients;
        final Map<Integer,Task> tasks=new HashMap<>();
        QuestDisplay.Stage stage(ServerPlayer player,int id){
            return stages.computeIfAbsent(id,k->Optional.ofNullable(CnpcQuests.stage(player,k))).orElse(null);
        }
        Task task(ServerPlayer player,int id,QuestDisplay.Stage stage){
            return tasks.computeIfAbsent(id,k->new Task(id,stage,CnpcQuests.title(id),CnpcJournal.detail(player,id,stage)));
        }
        List<Task> tasksFor(ServerPlayer player,CnpcDialogs.Actor actor){
            if(actor==null)return List.of();
            if(recipients==null)recipients=CnpcJournal.recipients(player);
            var routes=dialogs.routes(actor,player);
            var result=new ArrayList<Task>();
            for(int id:recipients.getOrDefault(actor.name(),List.of())){
                if(stage(player,id)==QuestDisplay.Stage.READY)result.add(task(player,id,QuestDisplay.Stage.READY));
            }
            for(int id:routes.linked()){
                var state=stage(player,id);
                if(state==QuestDisplay.Stage.ACTIVE||state==QuestDisplay.Stage.AVAILABLE&&routes.offered().contains(id))
                    result.add(task(player,id,state));
            }
            result.sort(Comparator.<Task>comparingInt(t->-t.stage.ordinal()).thenComparingInt(Task::id));
            return result.size()<=16?result:List.copyOf(result.subList(0,16));
        }
        final Map<Integer,Optional<QuestDisplay.Stage>> stages=new HashMap<>();
        final Map<Integer,Boolean> finished=new HashMap<>();
    }
    NpcAudience(JsonObject root,Set<String> visible){
        this.rules=MarkerTags.read(root);this.visible=Set.copyOf(visible);
    }
    boolean permitsTravel(String tags){return MarkerTags.permitsTeleport(rules,tags);}
    AtlasPlace travelTarget(ServerPlayer player,AtlasPlace source,boolean author){
        var binding=source.binding();
        if(!author&&(!source.interactive()||!permitsTravel(source.tags())||
                !source.region().isBlank()&&!visible.contains(source.region())))return null;
        if(!source.isNpc())return source;
        if(!author&&(!binding.valid()||!MarkerTags.resolve(rules,source.tags()).visible()))return null;
        if(author&&binding.mode()!=NpcBinding.Mode.FOLLOW)return source;
        return new Entry(source,null,visible).resolve(player,initial,author);
    }
    void include(ServerPlayer player,AtlasPlace poi,List<JsonElement> out){
        if(poi==null||!poi.region().isBlank()&&!visible.contains(poi.region()))return;
        var style=MarkerTags.resolve(rules,poi.tags());
        if(!style.visible()||!poi.binding().valid())return;
        var entry=new Entry(poi,style.color(),visible);
        entry.last=entry.resolve(player,initial);
        if(entry.last!=null)out.add(entry.packet());
        if(poi.binding().mode()!=NpcBinding.Mode.FIXED||poi.binding().entity()!=null)dynamic.add(entry);
    }
    void install(ServerPlayer player){
        if(dynamic.isEmpty())forget(player);else active.put(player.getUUID(),dynamic);
    }
    static void forget(ServerPlayer player){active.remove(player.getUUID());}
    static void clear(){active.clear();}

    private final class Entry {
        final AtlasPlace source;
        final Integer color;
        final Set<String> visible;
        final java.util.function.Predicate<Set<String>> condition;
        AtlasPlace last;
        QuestDisplay.Stage stage;
        List<Task> tasks=List.of();
        int runtimeId;
        Entry(AtlasPlace source,Integer color,Set<String> visible){
            this.source=source;this.color=color;this.visible=visible;
            this.condition=source.binding().conditionTest();
        }
        AtlasPlace resolve(ServerPlayer player,Progress cache){
            return resolve(player,cache,false);
        }
        AtlasPlace resolve(ServerPlayer player,Progress cache,boolean author){
            var b=source.binding();
            var poi=source;
            LivingEntity target=null;
            CnpcDialogs.Actor actor=null;
            if(b.entity()!=null){
                var level=player.server.getLevel(ResourceKey.create(Registries.DIMENSION,source.dimension()));
                if(level==null)return null;
                var bound=level.getEntity(b.entity());
                if(bound!=null&&!(bound instanceof LivingEntity))return null;
                target=(LivingEntity)bound;
                if(!author&&!CnpcVisibility.visible(level,player,b.entity(),target))return null;
                if(!author)actor=CnpcVisibility.actor(level,b.entity(),target);
            }
            if(b.mode()==NpcBinding.Mode.STORY){
                if(!condition.test(player.getTags()))return null;
                if(b.quest().source()!=QuestDisplay.Source.LEGACY){
                    var next=b.quest().resolve(player.getTags(),CnpcQuests.installed(),
                            id->cache.stages.computeIfAbsent(id,k->Optional.ofNullable(CnpcQuests.stage(player,k))).orElse(null));
                    boolean offerAllowed=true;
                    var quest=b.quest();
                    if(next==QuestDisplay.Stage.AVAILABLE&&quest.usesCnpc()){
                        if(quest.gate()==QuestDisplay.Gate.AUTO&&actor!=null){
                            var routes=cache.dialogs.routes(actor,player);
                            if(routes.linked().contains(quest.id())&&!routes.offered().contains(quest.id()))offerAllowed=false;
                        }
                        if(incoming==null||questRevision!=CnpcQuests.revision()){
                            incoming=CnpcQuests.incoming();
                            questRevision=CnpcQuests.revision();
                        }
                        offerAllowed=offerAllowed&&quest.allowsOffer(incoming.getOrDefault(quest.id(),List.of()),
                                id->cache.finished.computeIfAbsent(id,k->CnpcQuests.installed()
                                        ?CnpcQuests.finished(player,k):player.getTags().contains("cnpc_"+k+"_done")));
                    }
                    var state=quest.markerState(next,offerAllowed);
                    if(state==QuestDisplay.MarkerState.HIDDEN)return null;
                    tasks=state.objective!=null&&quest.usesCnpc()&&CnpcQuests.installed()&&next!=QuestDisplay.Stage.AVAILABLE
                            ?List.of(cache.task(player,quest.id(),next)):List.of();
                    if(state.objective==stage&&last!=null)return last;
                    stage=state.objective;
                    poi=quest.renderMarker(source,state);
                }else if(last!=null)return last;
            }
            if(b.mode()!=NpcBinding.Mode.STORY){
                tasks=cache.tasksFor(player,actor);
                stage=tasks.isEmpty()?null:tasks.get(0).stage;
                var state=stage==null?QuestDisplay.MarkerState.IDLE:QuestDisplay.NONE.markerState(stage,true);
                poi=QuestDisplay.NONE.renderMarker(source,state);
            }
            if(b.mode()==NpcBinding.Mode.FOLLOW){
                if(target==null||target instanceof Player||!target.isAlive())return null;
                runtimeId=target.getId();
                double x=target.getBlockX()+.5,z=target.getBlockZ()+.5;
                poi=new AtlasPlace(source.name(),source.type(),source.dimension(),source.layer(),source.region(),x,z,
                        poi.icon(),source.rgb(),source.description(),source.alwaysLabel(),source.interactive(),
                        source.markerId(),source.tags(),target.getBlockY());
            }
            if(poi.equals(last))return last;
            String owner=AtlasElementService.innermostRegion(poi.x(),poi.z(),poi.dimension().toString(),poi.layer());
            if(!author&&owner!=null&&!owner.isBlank()&&!visible.contains(owner))return null;
            return poi;
        }
        JsonObject packet(){
            if(last==null){
                var remove=new JsonObject();remove.addProperty("kind","npcRemove");
                remove.addProperty("key",source.key());return remove;
            }
            var obj=last.toJson();obj.remove("npcBinding");
            // Only the temporary network ID of an already visible NPC. Keep UUIDs and conditions private.
            if(runtimeId>0)obj.addProperty("npcRuntimeId",runtimeId);
            obj.addProperty("kind","place");
            obj.addProperty("markerTravel",permitsTravel(source.tags()));
            Integer resolved=color;
            if(stage!=null){
                if(!tasks.isEmpty()){
                    tasks.get(0).write(obj);
                    if(tasks.size()>1){
                        var others=new JsonArray();
                        for(var task:tasks.subList(1,tasks.size())){
                            var row=new JsonObject();task.write(row);others.add(row);
                        }
                        obj.add("otherObjectives",others);
                    }
                }else{
                    obj.addProperty("questStage",stage.name());
                    var quest=source.binding().quest();
                    String identity=quest.usesCnpc()&&CnpcQuests.installed()?"cnpc/"+quest.id():"tag/"+quest.prefix();
                    obj.addProperty("questGroup",group(identity));
                }
                var custom=source.binding().quest().style(stage).color();
                if(custom!=null)resolved=custom;
            }
            if(resolved!=null)obj.addProperty("npcNameColor",resolved);
            return obj;
        }
    }
    static void tick(ServerPlayer player){
        var list=active.get(player.getUUID());
        if(list==null)return;
        var batch=new JsonArray();int size=0;
        var cache=new Progress();
        for(var e:list){
            var oldTasks=e.tasks;
            var oldStage=e.stage;
            int oldId=e.runtimeId;
            var next=e.resolve(player,cache);
            if(oldTasks.equals(e.tasks)&&oldStage==e.stage && (next==null || oldId==e.runtimeId) && Objects.equals(e.last,next))continue;
            e.last=next;
            var item=e.packet();
            batch.add(item);size+=item.toString().length();
            if(size>=16384){send(player,batch);batch=new JsonArray();size=0;}
        }
        if(batch.size()>0)send(player,batch);
    }
    private static void send(ServerPlayer player,JsonArray batch){
        AtlasNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),new ElementGeometryMessage(false,batch.toString()));
    }
}
