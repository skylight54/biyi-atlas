package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import com.biyi.atlas.client.QuestLinks.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import java.util.*;
import static com.biyi.atlas.client.AtlasMapChrome.*;

final class QuestLinksScreen extends Screen {
    private final MarkerDirectoryScreen parent;
    private final EditorAtlasScreen editor;
    private final ResourceLocation dimension;
    private final List<Control> filters=new ArrayList<>();
    private List<Group> all,shown;
    private List<Point> points=List.of();
    private Group selected;
    private EditBox search;
    private Control bind;
    private int x,y,w,h,split,leftCap,rightCap,filter,left,right,revision;
    private boolean picking;
    private String feedback="";
    QuestLinksScreen(MarkerDirectoryScreen parent,EditorAtlasScreen editor,ResourceLocation dimension){
        super(Component.literal("任务关联"));
        this.parent=parent;this.editor=editor;this.dimension=dimension;
    }
    private Control button(int left,int top,int width,String name,Runnable click){
        return addRenderableWidget(new Control(x+left,y+top,width,17,name,click));
    }
    @Override protected void init(){
        w=Math.min(536,width-10);h=Math.min(330,height-10);x=(width-w)/2;y=(height-h)/2;
        split=(int)(w*.42);leftCap=(h-86)/21;rightCap=(h-130)/33;
        String text=search==null?"":search.getValue();
        search=addRenderableWidget(new EditBox(font,x+10,y+29,w-20,15,Component.literal("搜索关联")));
        search.setHint(Component.literal("任务 ID、名称、NPC、区域或 Tag"));search.setMaxLength(100);search.setValue(text);
        search.setResponder(v->{left=right=0;refresh();});
        filters.clear();int size=(split-10)/3;
        String[] labels={"全部","已关联","待核对"};
        for(int i=0;i<3;i++){
            int idx=i;
            filters.add(button(6+size*i,51,size-2,labels[i],()->{filter=idx;left=right=0;refresh();}));
        }
        bind=button(w-128,5,70,"关联 NPC",()->{picking=!picking;right=0;refresh();});
        button(w-54,5,47,"返回",this::onClose);
        reload();
    }
    private void reload(){
        revision=PlayerMarkers.catalogRevision;all=QuestLinks.build(AtlasContent.get());
        if(selected!=null)selected=all.stream().filter(g->g.key().equals(selected.key())).findFirst().orElse(null);
        if(selected==null)picking=false;
        refresh();
    }
    private void refresh(){
        feedback="";
        String query=search.getValue().strip().toLowerCase(Locale.ROOT);
        shown=all.stream().filter(g->g.search().contains(query))
                .filter(g->filter==0||(filter==1?!g.points().isEmpty():!g.issue().isEmpty())).toList();
        if(!shown.contains(selected)){selected=shown.isEmpty()?null:shown.get(0);picking=false;right=0;}
        left=Math.min(left,Math.max(0,shown.size()-leftCap));
        if(picking){
            var data=AtlasContent.get();
            points=data.places().stream().filter(p->p.isNpc()&&p.binding().mode()==NpcBinding.Mode.FIXED
                    &&p.dimension().equals(dimension)&&p.binding().quest().equals(QuestDisplay.NONE))
                    .map(p->QuestLinks.describe(data,p)).sorted(Comparator.comparing(p->!p.place().name().equals(
                            PlayerMarkers.recipients.get(selected.template().id())))).toList();
        }else points=selected==null?List.of():selected.points();
        right=Math.min(right,Math.max(0,points.size()-rightCap));
        bind.active=selected!=null&&selected.template()!=null;
        bind.setMessage(Component.literal(picking?"取消关联":"关联 NPC"));
    }
    private void line(GuiGraphics g,String s,int px,int py,int size,int color){
        g.drawString(font,font.plainSubstrByWidth(s,Math.max(0,size)),x+px,y+py,color,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        backdrop(g,width,height);panel(g,x,y,w,h);
        line(g,"任务关联  ·  "+shown.size()+" / "+all.size()+"    CNPC "+PlayerMarkers.questStatus,9,10,w-140,BRASS);
        for(int i=0;i<filters.size();i++)filters.get(i).selected(filter==i);
        g.vLine(x+split,y+50,y+h-22,0xff49605b);
        for(int i=left;i<shown.size()&&i<left+leftCap;i++){
            var group=shown.get(i);int py=72+(i-left)*21;
            boolean hover=mx>=x+5&&mx<x+split&&my>=y+py&&my<y+py+21;
            if(group==selected||hover)g.fill(x+6,y+py,x+split-4,y+py+20,group==selected?0xff415d53:0xff354d4b);
            if(group==selected)g.fill(x+6,y+py,x+8,y+py+20,BRASS);
            line(g,group.title(),11,py+6,split-39,group.points().isEmpty()?MUTED:TEXT);
            boolean issue=!group.issue().isEmpty();
            line(g,issue?"! "+group.points().size():String.valueOf(group.points().size()),split-24,py+6,21,issue?0xffffa580:JADE);
        }
        String hint="选任务查看地图点位 · 滚轮翻页";
        String tooltip="";
        int px=split+8,rw=w-px-7;
        if(selected!=null){
            line(g,selected.title(),px,53,rw,TEXT);
            line(g,selected.delivery(),px,68,rw,JADE);
            boolean warn=!selected.issue().isEmpty();
            String status=picking?"选择本维度空闲的固定 NPC":warn?selected.issue():"地图点位  ·  "+points.size()+" 处";
            line(g,status,px,82,rw,warn&&!picking?0xffffa580:BRASS);
            if(mx>=x+split&&my>=y+49&&my<y+96)tooltip=my<y+65?selected.title():my<y+80?selected.delivery():status;
            if(points.isEmpty())line(g,picking?"没有可用的固定 NPC":"尚未关联地图 NPC",px,113,rw,MUTED);
            for(int i=right;i<points.size()&&i<right+rightCap;i++){
                var point=points.get(i);var p=point.place();int py=97+(i-right)*33;
                boolean hover=mx>x+split&&mx<x+w-5&&my>=y+py&&my<y+py+33;
                if(hover){
                    g.fill(x+split+4,y+py,x+w-6,y+py+32,0xff36534c);
                    tooltip=p.dimension()+" · "+p.coordinates()+" · "+p.binding().quest().prefix()+" "+point.issue()
                            +QuestLinks.requirements(p.binding().quest());
                }
                rule(g,x+px,x+w-9,y+py);
                String role=picking?"选择":point.stages();
                line(g,p.name(),px,py+5,rw-46,TEXT);
                line(g,role,w-51,py+5,45,point.issue().isEmpty()?BRASS:0xffffa580);
                line(g,point.area()+" · "+p.layer()+" 层  "+(int)Math.floor(p.x())+" / "+(int)Math.floor(p.z()),px,py+18,rw,MUTED);
            }
            hint=picking?"点选后编排，保存路标才生效":"左键定位 · 右键编辑 · 接 / 行 / 交 / 完 为显示阶段";
            if(points.size()>rightCap)line(g,(right+1)+"–"+Math.min(right+rightCap,points.size())+"/"+points.size(),w-72,h-15,66,BRASS);
        }else line(g,"没有匹配的任务",px,62,rw,MUTED);
        rule(g,x+8,x+w-8,y+h-22);
        line(g,feedback.isEmpty()?hint:feedback,9,h-15,w-(points.size()>rightCap?86:18),feedback.isEmpty()?JADE:0xffffa580);
        super.render(g,mx,my,dt);
        if(!tooltip.isBlank())g.renderTooltip(font,Component.literal(tooltip.strip()),mx,my);
    }
    @Override public boolean mouseClicked(double mx,double my,int button){
        if(!editor.canResume()||super.mouseClicked(mx,my,button))return true;
        if(mx>=x+5&&mx<x+split&&my>=y+72&&button==0){
            int index=left+(int)((my-y-72)/21);
            if(index<shown.size()&&index<left+leftCap){
                selected=shown.get(index);right=0;picking=false;refresh();
            }
        }else if(mx>x+split&&mx<x+w-5&&my>=y+97&&(button==0||button==1)){
            int index=right+(int)((my-y-97)/33);
            if(index>=points.size()||index>=right+rightCap)return true;
            var p=points.get(index).place();
            if(!p.equals(AtlasContent.get().placeByKey(p.key()))){reload();feedback="点位已更新，请重新选择";return true;}
            if(!p.dimension().equals(dimension)){feedback="请切换维度至 "+p.dimension();return true;}
            editor.focusMarker(p,null);
            if(picking||button==1){
                var edit=new MarkerEditScreen(editor,p);
                minecraft.setScreen(edit);
                if(picking)edit.openQuest(selected.template());
            }else minecraft.setScreen(editor);
        }
        return true;
    }
    @Override public boolean mouseScrolled(double mx,double my,double delta){
        int d=(int)Math.signum(delta);
        if(mx<x+split)left=Math.max(0,Math.min(shown.size()-leftCap,left-2*d));
        else right=Math.max(0,Math.min(points.size()-rightCap,right-d));
        return true;
    }
    @Override public void tick(){
        if(!editor.canResume()){AtlasScreen.open();return;}
        search.tick();if(revision!=PlayerMarkers.catalogRevision)reload();
    }
    @Override public void onClose(){
        if(!editor.canResume()){AtlasScreen.open();return;}
        if(picking){picking=false;right=0;refresh();}else minecraft.setScreen(parent);
    }
    @Override public boolean isPauseScreen(){return false;}
}
