package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasRegion;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Chooses a standalone model when a chapter includes several published models. */
final class RegionModelPickerScreen extends Screen {
    private final Screen parent;
    private final List<AtlasRegion> models;
    private final java.util.function.Consumer<AtlasRegion> open;
    private int page;
    RegionModelPickerScreen(Screen parent,List<AtlasRegion> models,java.util.function.Consumer<AtlasRegion> open){
        super(Component.literal("选择建筑模型"));this.parent=parent;this.models=models;this.open=open;
    }
    private void button(int x,int y,int width,String text,Runnable action){
        addRenderableWidget(new AtlasMapChrome.Control(x,y,width,18,text,action));
    }
    @Override protected void init(){
        int slots=Math.max(1,(height-76)/23),w=Math.min(width-24,222),x=(width-w)/2;
        int start=Math.min(page*slots,Math.max(0,models.size()-1));
        for(int i=start;i<Math.min(start+slots,models.size());i++){
            var model=models.get(i);
            button(x,33+23*(i-start),w,font.plainSubstrByWidth(model.name(),w-8),()->{
                if(AtlasVisibility.regionVisible(model.id()))open.accept(model);
            });
        }
        if(page>0)button(x,height-31,54,"上一页",()->{page--;rebuildWidgets();});
        if(start+slots<models.size())button(x+w-54,height-31,54,"下一页",()->{page++;rebuildWidgets();});
        button(x+(w-54)/2,height-31,54,"返回",this::onClose);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        AtlasMapChrome.backdrop(g,width,height);
        AtlasMapChrome.ribbon(g,width,28);
        g.drawCenteredString(font,title,width/2,13,AtlasMapChrome.TEXT);
        super.render(g,mx,my,dt);
    }
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
