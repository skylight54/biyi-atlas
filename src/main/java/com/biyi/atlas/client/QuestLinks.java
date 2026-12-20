package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import com.biyi.atlas.map.QuestDisplay.*;
import java.util.*;

/** Author-only snapshot. Group by stable source identity, never by localised NPC or quest name. */
final class QuestLinks {
    record Point(AtlasPlace place,String area,String stages,String issue){
        String searchable(){return place.name()+" "+area+" "+place.coordinates()+" "+place.tags()+" "+place.binding().condition()+" "+place.binding().quest().prefix()+" "+issue;}
    }
    record Group(String key,String title,String delivery,List<Point> points,String issue,String search,QuestDisplay template){}
    private QuestLinks(){}
    static String requirements(QuestDisplay q){
        if(!q.usesCnpc())return "";
        var ids=q.gate()==Gate.AUTO?PlayerMarkers.incoming.getOrDefault(q.id(),List.of()):q.prerequisites();
        return " · "+q.gate().label+(ids.isEmpty()?"":" "+ids);
    }
    private static String stages(QuestDisplay q){
        if(q.source()==Source.LEGACY)return "条件";
        var names=new ArrayList<String>();
        for(Stage s:Stage.values())if(q.style(s).visible())names.add(switch(s){
            case AVAILABLE->"接";case ACTIVE->"行";case READY->"交";case DONE->"闲";
        });
        return names.size()==4?"全阶段":names.isEmpty()?"隐藏":String.join("·",names);
    }
    static Point describe(AtlasContent content,AtlasPlace p){
        var r=content.regionById(p.region());
        String area=r==null?"未归属":r.name();
        String issue="";
        if(!p.binding().valid())issue="条件或来源无效";
        else if(p.region()!=null&&!p.region().isBlank()&&r==null)issue="区域已失效";
        else if(r!=null&&(!r.dimension().equals(p.dimension())||r.layer()!=p.layer()||!r.contains(p.x(),p.z())))issue="坐标与区域不符";
        else if(!MarkerTags.resolve(content.markerTags(),p.tags()).visible())issue="分类标签隐藏";
        else if(p.binding().quest().source()!=Source.LEGACY&&p.binding().quest().styles().stream().noneMatch(Style::visible))issue="全部阶段隐藏";
        return new Point(p,area,stages(p.binding().quest()),issue);
    }
    static List<Group> build(AtlasContent content){
        var groups=new LinkedHashMap<String,List<Point>>();
        var prefixes=new HashMap<String,Set<Integer>>();
        for(int id:PlayerMarkers.quests.keySet())groups.put("#"+id,new ArrayList<>());
        for(var p:content.places()){
            if(!p.isNpc())continue;
            if(p.binding().mode()!=NpcBinding.Mode.STORY){
                var links=PlayerMarkers.autoLinks.get(p.key());
                if(links!=null){
                    var point=describe(content,p);
                    links.forEach((id,role)->groups.computeIfAbsent("#"+id,k->new ArrayList<>())
                            .add(new Point(p,point.area(),role,point.issue())));
                }
                continue;
            }
            var q=p.binding().quest();
            if(q.source()==Source.DUAL)prefixes.computeIfAbsent(q.prefix(),k->new HashSet<>()).add(q.id());
            String key=q.usesCnpc()?"#"+q.id():q.source()==Source.TAG?"Tag "+q.prefix():"条件 "+p.binding().condition();
            groups.computeIfAbsent(key,k->new ArrayList<>()).add(describe(content,p));
        }
        var result=new ArrayList<Group>();
        groups.forEach((key,points)->{
            boolean cnpc=key.startsWith("#");
            int id=cnpc?Integer.parseInt(key.substring(1)):-1;
            var issues=new LinkedHashSet<String>();
            var name=cnpc?key+"  "+PlayerMarkers.quests.getOrDefault(id,"目录外任务"):key;
            String recipient=PlayerMarkers.recipients.get(id);
            String delivery=!cnpc?"按地图阶段显示":PlayerMarkers.instant.contains(id)?"CNPC · 自动完成":
                    recipient==null?"交付人未知":recipient.isBlank()?"CNPC · 未指定交付人":"交付人 · "+recipient;
            if(cnpc&&PlayerMarkers.nextQuest.containsKey(id))delivery+=" · 后续 #"+PlayerMarkers.nextQuest.get(id);
            boolean ready=false,match=false;
            StringBuilder search=new StringBuilder(name+" "+delivery);
            var defaults=new TreeSet<String>();
            for(var point:points){
                var q=point.place.binding().quest();
                if(!point.issue.isEmpty())issues.add(point.issue);
                if(q.source()==Source.DUAL){
                    defaults.add(q.prefix());
                    if(prefixes.get(q.prefix()).size()>1)issues.add("前缀冲突 "+q.prefix());
                }
                if(q.source()==Source.CNPC&&PlayerMarkers.questStatus.equals("未安装"))issues.add("缺少 CNPC");
                if(point.stages.startsWith("自动")){
                    if(point.stages.endsWith("交")&&point.issue.isEmpty()){match=true;ready=true;}
                }else if(q.style(Stage.READY).visible()&&point.issue.isEmpty()){
                    ready=true;
                    if(point.place.name().equals(recipient))match=true;
                }
                if(q.prerequisites().stream().anyMatch(n->PlayerMarkers.questStatus.equals("已连接")&&!PlayerMarkers.quests.containsKey(n)))
                    issues.add("前置 ID 缺失");
                search.append(' ').append(point.searchable()).append(requirements(q));
            }
            if(cnpc&&!points.isEmpty()){
                if(PlayerMarkers.questStatus.equals("已连接")&&!PlayerMarkers.quests.containsKey(id))issues.add("目录中无此 ID");
                if(PlayerMarkers.questStatus.equals("接口不兼容"))issues.add("CNPC 接口不兼容");
                if(recipient!=null&&!recipient.isBlank()&&!match)issues.add(ready?"交付点名称待核对":"未标交付点");
            }
            String issue=String.join(" · ",issues);
            String prefix=defaults.size()==1?defaults.first():"cnpc_"+id;
            QuestDisplay template=cnpc?new QuestDisplay(Source.DUAL,id,prefix,QuestDisplay.DEFAULTS):
                    key.startsWith("Tag ")?new QuestDisplay(Source.TAG,-1,key.substring(4),QuestDisplay.DEFAULTS):null;
            result.add(new Group(key,name,delivery,List.copyOf(points),issue,search.append(' ').append(issue).toString().toLowerCase(Locale.ROOT),template));
        });
        result.sort(Comparator.comparing(g->g.points.isEmpty()));
        return result;
    }
}
