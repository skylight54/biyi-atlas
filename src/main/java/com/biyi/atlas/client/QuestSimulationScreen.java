package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import com.biyi.atlas.map.QuestDisplay.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import java.util.*;
import static com.biyi.atlas.client.AtlasMapChrome.*;

/** Uses the player renderer with a screen-local draft. No commands, pin edits, tracking or progress writes. */
final class QuestSimulationScreen extends PlayerAtlasScreen {
    private final QuestEditorScreen parent;
    private final EditorAtlasScreen editor;
    private final AtlasPlace source;
    private final QuestDisplay quest;
    private final AtlasRegion previous=AtlasMapSession.active();
    private final List<Control> buttons=new ArrayList<>();
    private Stage stage=Stage.AVAILABLE;
    private boolean gates=true;
    private Control gate;
    QuestSimulationScreen(QuestEditorScreen parent,EditorAtlasScreen editor,AtlasPlace source){
        super(source.dimension(),editor.viewport());
        this.parent=parent;this.editor=editor;this.source=source;quest=source.binding().quest();
    }
    private Control button(int x,int y,int w,String text,Runnable action){
        var b=new Control(x,y,w,18,text,action);buttons.add(b);return b;
    }
    @Override public void init(){
        super.init();simulateAt(source);buttons.clear();
        int size=Math.min(70,(width-16)/4);
        for(var s:Stage.values()){
            var b=button(width/2-size*2+size*s.ordinal(),height-27,size-2,s.label,()->stage=s);
            b.visible=quest.source()!=Source.LEGACY;
        }
        gate=button(width-149,6,89,"",()->gates=!gates);
        gate.visible=!source.binding().condition().isBlank()||quest.usesCnpc()&&quest.gate()!=Gate.NONE;
        button(width-57,6,49,"返回",this::onClose);
    }
    @Override protected boolean simulation(){return true;}
    private boolean blocked(){
        return !gates&&!source.binding().condition().isBlank();
    }
    private MarkerState state(){
        return quest.markerState(stage,gates);
    }
    private AtlasPlace resolved(){
        if(blocked()||!MarkerTags.resolve(AtlasContent.get().markerTags(),source.tags()).visible())return null;
        return quest.source()==Source.LEGACY?source:quest.renderMarker(source,state());
    }
    @Override protected List<AtlasPlace> mapPlaces(ResourceLocation dim,int layer){
        var list=super.mapPlaces(dim,layer);
        list.removeIf(p->p.key().equals(source.key()));
        var p=resolved();
        if(p!=null&&dim.equals(p.dimension())&&layer==p.layer())list.add(p);
        return list;
    }
    @Override protected int markerNameColor(AtlasPlace p,int fallback){
        if(!source.key().equals(p.key()))return super.markerNameColor(p,fallback);
        Integer custom=quest.source()==Source.LEGACY||state().objective==null?null:quest.style(stage).color();
        if(custom==null)custom=MarkerTags.resolve(AtlasContent.get().markerTags(),source.tags()).color();
        return custom==null?fallback:0xff000000|custom;
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        super.render(g,mx,my,dt);
        var p=resolved();
        g.pose().pushPose();g.pose().translate(0,0,30);
        panel(g,5,5,Math.min(210,width-158),21);
        g.drawString(font,font.plainSubstrByWidth("剧情模拟 · "+source.name(),Math.min(196,width-172)),11,11,BRASS,false);
        String status;
        if(blocked())status="附加条件未满足 · 隐藏路标";
        else if(!MarkerTags.resolve(AtlasContent.get().markerTags(),source.tags()).visible())status="标签规则隐藏";
        else if(p==null)status="本阶段隐藏";
        else if(!simulationVisible(p))status="区域未显示或等待底图";
        else{
            String label=state().label();
            if(quest.source()==Source.LEGACY)label="条件满足";
            else if(state()==MarkerState.IDLE)label=stage==Stage.DONE?"已交付 · 空闲":"前置未满足 · 空闲";
            status=p.name()+"  ·  "+label;
        }
        panel(g,width/2-128,height-53,256,22);
        g.drawCenteredString(font,font.plainSubstrByWidth(status,218),width/2,height-46,p==null?MUTED:markerNameColor(source,TEXT));
        if(p!=null&&simulationVisible(p))AtlasMapSymbols.marker(g,p.icon(),width/2-125,height-50,16);
        gate.setMessage(Component.literal((source.binding().condition().isBlank()?"前置":"条件")+" · "+(gates?"满足":"不满足")));
        for(int i=0;i<4;i++)buttons.get(i).selected(stage.ordinal()==i);
        for(var b:buttons)b.render(g,mx,my,dt);
        g.pose().popPose();
    }
    @Override public boolean mouseClicked(double x,double y,int b){
        for(var control:buttons)if(control.mouseClicked(x,y,b))return true;
        return b!=0||super.mouseClicked(x,y,b);
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(key==256||AtlasKeys.OPEN.matches(key,scan))onClose();
        return true;
    }
    @Override public void tick(){if(!editor.canResume())AtlasScreen.open();}
    @Override public void onClose(){
        if(!editor.canResume()){AtlasScreen.open();return;}
        if(previous!=null&&AtlasMapSession.active()!=previous)AtlasMapSession.select(previous);
        minecraft.setScreen(parent);
    }
}
