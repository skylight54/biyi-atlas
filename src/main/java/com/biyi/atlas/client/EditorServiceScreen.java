package com.biyi.atlas.client;

import com.biyi.atlas.net.PublishClient;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.biyi.atlas.client.AtlasMapChrome.*;

final class EditorServiceScreen extends Screen {
    private final EditorAtlasScreen editor;
    private int x,y,w;
    EditorServiceScreen(EditorAtlasScreen editor) {
        super(Component.literal("工作台设置"));
        this.editor=editor;
    }

    @Override protected void init(){
        w=Math.min(width-20,318);
        x=(width-w)/2;
        y=(height-164)/2;
        int half=(w-26)/2;
        addRenderableWidget(new Control(x+10,y+37,half,19,"地图显示设置",()->minecraft.setScreen(new AtlasDisplaySettingsScreen(editor,this))));
        addRenderableWidget(new Control(x+16+half,y+37,half,19,"探索显示规则",()->{
            if(editor.canResume()){minecraft.setScreen(editor);editor.showProjectRules();}
        }));
        addRenderableWidget(new Control(x+10,y+93,half,19,"导出可编辑工程",()->export(false)));
        addRenderableWidget(new Control(x+16+half,y+93,half,19,"导出玩家包",()->export(true)));
        addRenderableWidget(new Control(x+10,y+135,half,19,"检查 GitHub 更新",()->{AtlasUpdates.request();minecraft.setScreen(new AtlasDisplaySettingsScreen(editor,this));}));
        addRenderableWidget(new Control(x+16+half,y+135,half,19,"返回工作台",this::onClose));
    }

    private void export(boolean playable){
        if(editor.canResume())PublishClient.exportProject(playable?"playable":"shared",playable);
    }
    @Override public void tick(){if(!editor.canResume())AtlasScreen.open();}
    @Override public void onClose(){if(editor.canResume())minecraft.setScreen(editor);else AtlasScreen.open();}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        backdrop(g,width,height);
        panel(g,x,y,w,164);
        g.drawString(font,title,x+10,y+10,BRASS,false);
        g.drawString(font,"个人偏好",x+10,y+24,MUTED,false);
        rule(g,x+10,x+w-10,y+63);
        g.drawString(font,"工程交付",x+10,y+69,BRASS,false);
        g.drawString(font,"编辑工程保留制作资料，玩家包只含游玩所需内容。",x+10,y+81,MUTED,false);
        String status=PublishClient.status(null);
        g.drawString(font,font.plainSubstrByWidth(status.isBlank()?"导出前请先发布地图和所需模型":status,w-20),
                x+10,y+119,PublishClient.paused()?0xffffb091:MUTED,false);
        super.render(g,mx,my,dt);
    }
}
