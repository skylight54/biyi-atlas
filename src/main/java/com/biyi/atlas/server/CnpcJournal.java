package com.biyi.atlas.server;

import com.biyi.atlas.map.QuestDisplay.Stage;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import java.lang.reflect.*;
import java.util.*;

/** Journal reads are optional. Never invoke objective setters, turn-in or reward handlers. */
final class CnpcJournal {
    private CnpcJournal(){}
    private static boolean warned;
    private static void warn(Throwable e){
        if(!warned){
            warned=true;
            LogUtils.getLogger().warn("[BiyiAtlas] CNPC 任务详情不可用，保留已确认的任务阶段",e);
        }
    }
    private static final class Access {
        final Field id,completion,recipient,handler;
        final Method active,log,objectives,text,current,maximum;
        Access() throws ReflectiveOperationException {
            var q=Class.forName("noppes.npcs.controllers.data.Quest");
            id=q.getField("id");
            completion=q.getField("completion");
            recipient=q.getField("completerNpc");
            handler=q.getField("questInterface");
            log=q.getMethod("getLogText");
            active=Class.forName("noppes.npcs.controllers.PlayerQuestController").getMethod("getActiveQuests",Player.class);
            objectives=handler.getType().getMethod("getObjectives",Player.class);
            var o=Class.forName("noppes.npcs.api.handler.data.IQuestObjective");
            text=o.getMethod("getText");
            current=o.getMethod("getProgress");
            maximum=o.getMethod("getMaxProgress");
        }
    }
    private static Access init(){
        if(CnpcQuests.installed())try{return new Access();}
        catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);}
        return null;
    }
    private static final Access API=init();

    static Map<String,List<Integer>> recipients(ServerPlayer player){
        var result=new HashMap<String,List<Integer>>();
        if(API!=null)try{
            for(Object q:(Collection<?>)API.active.invoke(null,player)){
                if(q==null||!(API.completion.get(q) instanceof Enum<?> mode)||!"Npc".equals(mode.name()))continue;
                String name=Objects.toString(API.recipient.get(q),"").strip();
                if(!name.isEmpty())result.computeIfAbsent(name,k->new ArrayList<>()).add(API.id.getInt(q));
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);}
        return result;
    }

    private static String clean(Object raw,int limit){
        String s=Objects.toString(raw,"").replaceAll("§.|\\s+"," ").strip();
        return s.length()<=limit?s:s.substring(0,limit-1)+"…";
    }
    static String detail(ServerPlayer player,int id,Stage stage){
        if(API==null||stage!=Stage.ACTIVE&&stage!=Stage.READY)return "";
        var lines=new ArrayList<String>();
        String log="";
        try{
            Object q=CnpcQuests.quest(id);
            if(q==null)return "";
            log=clean(API.log.invoke(q),512);
            Object handler=API.handler.get(q);
            if(handler==null)return log;
            var items=(Object[])API.objectives.invoke(handler,player);
            if(items!=null)for(Object o:items){
                if(o==null)continue;
                if(lines.size()==12){lines.add("其余目标请查看原任务日志");break;}
                try{
                    int count=(int)API.current.invoke(o),max=(int)API.maximum.invoke(o);
                    String text=clean(API.text.invoke(o),100);
                    String ratio=count+"/"+max;
                    if(max>0&&!text.replace(" ","").contains(ratio))text=ratio+"  "+text;
                    if(!text.isBlank())lines.add(text);
                }catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);}
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);}
        if(!log.isBlank())lines.add(log);
        return String.join("\n",lines);
    }
}
