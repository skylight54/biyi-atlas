package com.biyi.atlas.server;

import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import java.lang.reflect.*;
import java.util.*;

/** Optional, read-only GBPort adapter. One evaluation per player per audience update. */
final class CnpcDialogs {
    record Actor(String name,List<Integer> roots) {}
    private static final class Access {
        final Field roots,display,optionType,dialogId,registry,dialogs,quest,options,availability;
        final Method name,available;
        Access() throws ReflectiveOperationException {
            var npc=Class.forName("noppes.npcs.entity.EntityNPCInterface");
            roots=npc.getField("dialogs");
            display=npc.getField("display");
            name=display.getType().getMethod("getName");
            var option=Class.forName("noppes.npcs.controllers.data.DialogOption");
            optionType=option.getField("optionType");
            dialogId=option.getField("dialogId");
            var controller=Class.forName("noppes.npcs.controllers.DialogController");
            registry=controller.getField("instance");
            dialogs=controller.getField("dialogs");
            var dialog=Class.forName("noppes.npcs.controllers.data.Dialog");
            quest=dialog.getField("quest");
            options=dialog.getField("options");
            availability=dialog.getField("availability");
            available=availability.getType().getMethod("isAvailable",Player.class);
        }
        List<Integer> children(Object raw) throws IllegalAccessException {
            var ids=new ArrayList<Integer>();
            for(Object o:((Map<?,?>)raw).values()){
                if(o==null||optionType.getInt(o)!=1)continue;
                int id=dialogId.getInt(o);
                if(id>0)ids.add(id);
            }
            return List.copyOf(ids);
        }
    }
    private static boolean warned;
    private static void warn(Throwable error){
        if(!warned){
            warned=true;
            LogUtils.getLogger().warn("[BiyiAtlas] 无法读取 CNPC 对话，跳过相关自动关联",error);
        }
    }
    private static Access init(){
        if(CnpcQuests.installed())try{return new Access();}
        catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);}
        return null;
    }
    private static final Access API=init();
    static Actor actor(Object entity,CompoundTag snapshot){
        if(API==null)return null;
        if(entity==null){
            if(snapshot==null||!snapshot.contains("dialogRoots"))return null;
            return new Actor(snapshot.getString("actor"),Arrays.stream(snapshot.getIntArray("dialogRoots")).boxed().toList());
        }
        if(!API.roots.getDeclaringClass().isInstance(entity))return null;
        try{
            return new Actor(Objects.toString(API.name.invoke(API.display.get(entity)),"").strip(),
                    API.children(API.roots.get(entity)));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);return null;}
    }
    static void capture(Object entity,CompoundTag snapshot){
        var actor=actor(entity,null);
        if(actor==null)return;
        snapshot.putString("actor",actor.name);
        snapshot.putIntArray("dialogRoots",actor.roots);
    }
    private final Map<Integer,DialogRoutes.Node> nodes=new HashMap<>();
    private final Map<Integer,Boolean> allowed=new HashMap<>();
    private final Map<List<Integer>,DialogRoutes> paths=new HashMap<>();
    private Object dialog(int id) throws IllegalAccessException {
        return ((Map<?,?>)API.dialogs.get(API.registry.get(null))).get(id);
    }
    private DialogRoutes.Node read(int id){
        try{
            Object d=dialog(id);
            return d==null?null:new DialogRoutes.Node(API.quest.getInt(d),API.children(API.options.get(d)));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);return null;}
    }
    private boolean available(int id,ServerPlayer player){
        try{return (boolean)API.available.invoke(API.availability.get(dialog(id)),player);}
        catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);return false;}
    }
    DialogRoutes routes(Actor actor,ServerPlayer player){
        if(actor==null||API==null)return DialogRoutes.EMPTY;
        return paths.computeIfAbsent(actor.roots,roots->DialogRoutes.resolve(roots,
                id->nodes.computeIfAbsent(id,this::read),
                id->player!=null&&allowed.computeIfAbsent(id,key->available(key,player))));
    }
}
