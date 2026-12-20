package com.biyi.atlas.server;

import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.saveddata.SavedData;
import java.lang.reflect.*;
import java.util.*;

/** Per-dimension display rules, never a cached decision shared between players.
 * No entity or chunk is loaded to display a remote quest marker. */
final class CnpcVisibility extends SavedData {
    private static final String FILE="biyi_atlas_npc_visibility";
    private static boolean warned;
    private static final Access API=init();
    private static final class Access {
        final Class<?> npc;
        final Field display,availability;
        final Method visible,mode,save,load,available;
        final Constructor<?> create;
        Access() throws ReflectiveOperationException {
            npc=Class.forName("noppes.npcs.entity.EntityNPCInterface");
            display=npc.getField("display");
            var type=display.getType();
            visible=type.getMethod("isVisibleTo",Player.class);
            mode=type.getMethod("getVisible");
            availability=type.getField("availability");
            var rule=availability.getType();
            save=rule.getMethod("save",CompoundTag.class);
            load=rule.getMethod("load",CompoundTag.class);
            available=rule.getMethod("isAvailable",Player.class);
            create=rule.getConstructor();
        }
    }
    private static Access init(){
        if(CnpcQuests.installed())try{return new Access();}
        catch(ReflectiveOperationException|RuntimeException|LinkageError error){warn(error);}
        return null;
    }
    private static void warn(Throwable error){
        if(!warned){
            warned=true;
            LogUtils.getLogger().warn("[BiyiAtlas] 无法判断 NPC 可见性，隐藏相关路标",error);
        }
    }
    private final Map<UUID,CompoundTag> rules=new HashMap<>();
    private final Map<UUID,Object> decoded=new HashMap<>();
    private final Set<UUID> observed=new HashSet<>();
    private static CnpcVisibility read(CompoundTag tag){
        var data=new CnpcVisibility();
        for(String key:tag.getAllKeys())if(tag.contains(key,Tag.TAG_COMPOUND)){
            try{data.rules.put(UUID.fromString(key),tag.getCompound(key));}
            catch(IllegalArgumentException ignored){}
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag tag){
        rules.forEach((id,rule)->tag.put(id.toString(),rule.copy()));
        return tag;
    }
    private static CnpcVisibility of(ServerLevel level){
        return level.getDataStorage().computeIfAbsent(CnpcVisibility::read,CnpcVisibility::new,FILE);
    }
    private void capture(LivingEntity entity,Object display) throws ReflectiveOperationException {
        var rule=new CompoundTag();
        rule.putBoolean("inverted",(int)API.mode.invoke(display)==1);
        rule.putBoolean("hidden",entity.isInvisible()||!entity.isAlive());
        rule.put("conditions",(CompoundTag)API.save.invoke(API.availability.get(display),new CompoundTag()));
        CnpcDialogs.capture(entity,rule);
        var id=entity.getUUID();
        if(!rule.equals(rules.put(id,rule))){decoded.remove(id);setDirty();}
    }
    static void leaving(ServerLevel level,LivingEntity entity){
        if(API==null||!API.npc.isInstance(entity))return;
        var data=of(level);
        var id=entity.getUUID();
        if(!data.observed.remove(id)&&!data.rules.containsKey(id))return;
        try{
            if(entity.getRemovalReason()!=null&&entity.getRemovalReason().shouldDestroy()){
                data.rules.remove(id);data.decoded.remove(id);data.setDirty();
            }else data.capture(entity,API.display.get(entity));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError error){
            data.rules.remove(id);data.decoded.remove(id);data.setDirty();warn(error);
        }
    }
    static CnpcDialogs.Actor actor(ServerLevel level,UUID id,Object entity){
        if(API==null)return null;
        return CnpcDialogs.actor(entity,entity==null?of(level).rules.get(id):null);
    }
    static boolean visible(ServerLevel level,ServerPlayer player,UUID id,LivingEntity target){
        if(target!=null&&(!target.isAlive()||target.isInvisible()||target instanceof Player))return false;
        if(!CnpcQuests.installed())return true;
        if(API==null)return false;
        if(target!=null&&!API.npc.isInstance(target))return true;
        var data=of(level);
        try{
            if(target!=null){
                var display=API.display.get(target);
                if(!data.observed.contains(id)){
                    data.capture(target,display);
                    data.observed.add(id);
                }
                return (boolean)API.visible.invoke(display,player);
            }
            // The fork stores Visible=1 as inverted availability. Check the
            // player's current progress even after the NPC leaves render distance.
            var snapshot=data.rules.get(id);
            if(snapshot==null||snapshot.getBoolean("hidden"))return false;
            Object rule=data.decoded.get(id);
            if(rule==null){
                rule=API.create.newInstance();
                API.load.invoke(rule,snapshot.getCompound("conditions").copy());
                data.decoded.put(id,rule);
            }
            return (boolean)API.available.invoke(rule,player)!=snapshot.getBoolean("inverted");
        }catch(ReflectiveOperationException|RuntimeException|LinkageError error){warn(error);return false;}
    }
}
