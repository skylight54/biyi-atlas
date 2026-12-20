package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import java.util.*;
import static com.biyi.atlas.client.AtlasMapChrome.*;

/** The two author trees share ownership rules, but never enumerate private pins. */
final class MarkerDirectoryScreen extends Screen {
    private final EditorAtlasScreen parent;
    private final ResourceLocation dimension;
    private int layer;
    private Control layerButton;
    private final Set<String> folded=new HashSet<>();
    private final List<Row> rows=new ArrayList<>();
    private final List<Control> tabs=new ArrayList<>();
    private EditBox search;
    private int tab,scroll,x,y,w,h,capacity;
    private double radius=128;
    private String feedback="";
    private record Row(String label,String detail,String icon,int depth,boolean folder,Runnable click){}

    MarkerDirectoryScreen(EditorAtlasScreen parent,ResourceLocation dimension,int layer){
        super(Component.literal("路标管理"));
        this.parent=parent;this.dimension=dimension;this.layer=layer;
    }
    @Override protected void init(){
        w=Math.min(438,width-16);h=Math.min(370,height-12);
        x=(width-w)/2;y=(height-h)/2;
        capacity=Math.max(1,(h-105)/19);
        String value=search==null?"":search.getValue();
        search=addRenderableWidget(new EditBox(font,x+12,y+51,w-24,15,Component.literal("搜索")));
        search.setHint(Component.literal("搜索名称、区域、标签"));
        search.setValue(value);search.setResponder(v->{scroll=0;folded.clear();refresh();});
        tabs.clear();
        String[] titles={"公共路标","NPC","扫描附近","任务关联"};
        int size=(w-16)/titles.length;
        for(int i=0;i<titles.length;i++){
            int choice=i;
            tabs.add(addRenderableWidget(new Control(x+8+i*size,y+26,size-3,17,titles[i],()->{
                if(choice==3){
                    minecraft.player.connection.sendCommand("biyi_atlas quest_refresh");
                    minecraft.setScreen(new QuestLinksScreen(this,parent,dimension));
                }
                else if(choice==2)scan(radius);
                else {tab=choice;scroll=0;feedback="";search.setValue("");refresh();}
            })));
        }
        layerButton=addRenderableWidget(new Control(x+w-124,y+5,72,16,"",this::nextLayer));
        addRenderableWidget(new Control(x+w-226,y+5,98,16,"标签与权限",
                ()->minecraft.setScreen(new TagLibraryScreen(this,parent,null,null))));
        addRenderableWidget(new Control(x+w-49,y+5,41,16,"返回",this::onClose));
        refresh();
    }
    private void nextLayer(){
        var layers=new TreeSet<Integer>();
        layers.add(0);
        var content=AtlasContent.get();
        for(var r:content.regions())if(dimension.equals(r.dimension()))layers.add(r.layer());
        for(var p:content.placesAt(dimension))layers.add(p.layer());
        Integer next=layers.higher(layer);
        layer=next==null?layers.first():next;
        folded.clear();scroll=0;refresh();
    }
    void scan(double distance){
        tab=2;radius=distance;scroll=0;feedback="";search.setValue("");refresh();
    }
    private boolean matches(String text){
        return text.toLowerCase(Locale.ROOT).contains(search.getValue().strip().toLowerCase(Locale.ROOT));
    }
    private void refresh(){
        rows.clear();
        var data=AtlasContent.get();
        if(tab==2){
            for(var e:NpcScanner.nearby(radius)){
                String name=e.getName().getString();
                if(!matches(name))continue;
                var old=data.placeByKey("marker:"+NpcScanner.id(e));
                rows.add(new Row(name,(old==null?"加入":"更新位置")+" · "+e.getBlockX()+" / "+e.getBlockY()+" / "+e.getBlockZ(),
                        "npc",0,false,()->{
                    var created=NpcScanner.record(e,null,layer);
                    if(created==null){feedback="目标不可用，请重新扫描";return;}
                    parent.focusMarker(created,null);onClose();
                }));
            }
        }else{
            var nodes=new LinkedHashMap<String,AtlasRegion>();
            for(var r:data.regionsAt(dimension,layer))nodes.put(r.id(),r);
            Map<String,List<AtlasRegion>> children=new LinkedHashMap<>();
            for(var r:nodes.values()) children.computeIfAbsent(nodes.containsKey(r.parent())?r.parent():"",k->new ArrayList<>()).add(r);
            Map<String,List<AtlasPlace>> groups=new LinkedHashMap<>();
            for(var p:data.placesAt(dimension,layer)){
                if(p.isNpc()!=(tab==1))continue;
                var owner=nodes.get(p.region());
                if(p.markerId().isBlank()&&(p.region()==null||p.region().isBlank())&&owner==null)
                    owner=data.regionInnermostAt(dimension,layer,p.x(),p.z());
                String id=owner==null?"":owner.id();
                groups.computeIfAbsent(id,k->new ArrayList<>()).add(p);
            }
            Set<String> seen=new HashSet<>();
            for(var root:children.getOrDefault("",List.of()))branch(root,children,groups,seen,0,false);
            for(var r:nodes.values())if(!seen.contains(r.id()))branch(r,children,groups,seen,0,false);
            if(groups.containsKey(""))branch(null,children,groups,seen,0,false);
        }
        scroll=Math.min(scroll,Math.max(0,rows.size()-capacity));
    }
    private void branch(AtlasRegion r,Map<String,List<AtlasRegion>> children,Map<String,List<AtlasPlace>> groups,
                        Set<String> seen,int depth,boolean include){
        String key=r==null?"":r.id(), name=r==null?"未归属":AtlasScreen.shortRegionLabel(r);
        if(!seen.add(key))return;
        boolean all=include||matches(name)||(r!=null&&matches(r.name()));
        int start=rows.size();
        rows.add(null);
        if(r!=null)for(var child:children.getOrDefault(key,List.of()))branch(child,children,groups,seen,depth+1,all);
        for(var p:groups.getOrDefault(key,List.of())){
            String detail=p.tags().isBlank()?p.coordinates():p.tags();
            if(p.isNpc()){
                var style=MarkerTags.resolve(AtlasContent.get().markerTags(),p.tags());
                detail=(style.visible()?p.binding().mode().label:"玩家隐藏")+" · "+detail;
            }
            if(!all&&!matches(p.name()+" "+detail+" "+p.description()+" "+p.binding().condition()))continue;
            rows.add(new Row(p.name(),detail,p.icon(),depth+1,false,()->{
                var current=AtlasContent.get().placeByKey(p.key());
                if(current==null){refresh();return;}
                parent.focusMarker(current,null);onClose();
            }));
        }
        boolean closed=folded.contains(key);
        if(rows.size()==start+1){rows.remove(start);return;}
        if(closed)rows.subList(start+1,rows.size()).clear();
        rows.set(start,new Row((closed?"▸ ":"▾ ")+name,"","",depth,true,()->{
            if(!folded.add(key))folded.remove(key);refresh();
        }));
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        backdrop(g,width,height);panel(g,x,y,w,h);
        layerButton.visible=tab!=2;
        layerButton.setMessage(Component.literal("层 "+layer+" ›"));
        g.drawString(font,tab==2?"附近 "+(int)radius+" 格":"路标管理",x+9,y+10,BRASS,false);
        for(int i=0;i<tabs.size();i++)tabs.get(i).selected(i==tab);
        int first=y+74;
        if(rows.isEmpty())g.drawCenteredString(font,tab==2?"未发现已加载的 NPC 或命名生物":"没有匹配的路标",width/2,first+9,MUTED);
        for(int i=0;i<capacity&&scroll+i<rows.size();i++){
            Row row=rows.get(scroll+i);
            int py=first+19*i,px=x+11+Math.min(5,row.depth)*12;
            if(mx>=x+7&&mx<x+w-7&&my>=py&&my<py+19)g.fill(x+7,py,x+w-7,py+18,0xff405951);
            if(!row.folder){
                if(!AtlasMapSymbols.marker(g,row.icon,px,py+2,14))g.blit(AtlasScreen.iconTexture(row.icon),px,py+2,14,14,0f,0f,32,32,32,32);
                px+=18;
            }
            String detail=font.plainSubstrByWidth(row.detail,w/2-12);
            int right=x+w-14-font.width(detail);
            g.drawString(font,font.plainSubstrByWidth(row.label,Math.max(8,right-px-4)),px,py+5,row.folder?BRASS:TEXT,false);
            g.drawString(font,detail,right,py+5,MUTED,false);
        }
        if(rows.size()>capacity){
            int unit=capacity*19;
            int start=first+unit*scroll/rows.size();
            g.fill(x+w-7,start,x+w-5,start+Math.max(3,unit*capacity/rows.size()),BRASS);
        }
        String hint=tab==2?"点击候选记录当前位置 · 不会持续跟随":"点击文件夹折叠 · 点击路标定位 · E 编辑";
        g.drawString(font,font.plainSubstrByWidth(feedback.isEmpty()?hint:feedback,w-16),x+9,y+h-18,JADE,false);
        super.render(g,mx,my,delta);
    }
    @Override public boolean mouseClicked(double mx,double my,int button){
        if(!parent.canResume())return true;
        if(super.mouseClicked(mx,my,button))return true;
        int index=(int)Math.floor((my-y-74)/19);
        if(button==0&&mx>=x+7&&mx<x+w-7&&index>=0&&index<capacity&&scroll+index<rows.size())
            rows.get(scroll+index).click.run();
        return true;
    }
    @Override public boolean mouseScrolled(double mx,double my,double d){
        scroll=Math.max(0,Math.min(rows.size()-capacity,scroll-(int)Math.signum(d)*2));return true;
    }
    @Override public void tick(){if(!parent.canResume())AtlasScreen.open();else search.tick();}
    @Override public void onClose(){if(parent.canResume())minecraft.setScreen(parent);else AtlasScreen.open();}
    @Override public boolean isPauseScreen(){return false;}
}
