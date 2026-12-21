package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import static com.biyi.atlas.client.AtlasMapChrome.*;

final class RegionPassScreen extends Screen {
    private final AtlasScreen parent;
    private final AtlasRegion area;
    private final Consumer<AtlasRegion> save;
    private EditBox name,unlockHint;
    private String pixels,notice="";
    private boolean show;
    private int x,y;
    RegionPassScreen(AtlasScreen parent,AtlasRegion area,Consumer<AtlasRegion> save){
        super(Component.literal("许可证"));
        this.parent=parent;this.area=area;this.save=save;
        pixels=area.pass().pixels();show=area.pass().showLockedName();
    }
    private void action(int dx,int dy,int w,String label,Runnable fn){
        addRenderableWidget(new Control(x+dx,y+dy,w,18,label,fn));
    }
    @Override protected void init(){
        x=(width-300)/2;y=(height-224)/2;
        String text=name==null?area.pass().name():name.getValue();
        name=addRenderableWidget(new EditBox(font,x+87,y+46,198,17,Component.literal("物品名称")));
        name.setMaxLength(48);name.setValue(text);
        name.setHint(Component.literal(RegionPass.DEFAULT.title(area.name().equals(area.id())?"":area.name())));
        action(86,70,96,"上传 PNG",this::choose);
        action(187,70,100,"恢复默认贴图",()->{pixels="";notice="";});
        if(area.isChild())action(12,99,275,"未解锁时显示区域名  ·  "+(show?"开":"关"),()->{show=!show;rebuildWidgets();});
        String hintText=unlockHint==null?area.pass().unlockHint():unlockHint.getValue();
        unlockHint=addRenderableWidget(new EditBox(font,x+79,y+139,206,17,Component.literal("解锁提示")));
        unlockHint.setMaxLength(64);unlockHint.setValue(hintText);
        unlockHint.setHint(Component.literal("留空使用默认提示"));
        action(12,193,77,"返回",this::onClose);
        action(94,193,90,"保存设置",()->commit(false));
        var issue=new Control(x+189,y+193,98,18,"保存并生成",()->commit(true));
        issue.active=AtlasRegion.UNLOCK_LICENSE.equals(area.unlockType())&&!area.defaultUnlocked();
        addRenderableWidget(issue);
    }
    private void commit(boolean issue){
        var live=AtlasContent.get().regionById(area.id());
        if(!AtlasAuthoring.confirmed()||minecraft.player==null||!minecraft.player.isCreative()||live==null||!live.pass().equals(area.pass())){
            notice="区域已变化或没有作者权限，请重新打开";return;
        }
        var next=new RegionPass(name.getValue(),pixels,show,unlockHint.getValue());
        if(!next.equals(live.pass()))save.accept(live.withPass(next));
        if(issue&&!com.biyi.atlas.net.PublishClient.issueWhenSaved(area.id())){
            minecraft.player.displayClientMessage(Component.literal("工程尚未同步，暂未发放许可证"),false);
        }
        onClose();
    }
    private void choose(){
        try(var stack=org.lwjgl.system.MemoryStack.stackPush()){
            var pattern=stack.pointers(stack.UTF8("*.png"));
            String file=org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_openFileDialog("PNG", "",pattern,"PNG",false);
            if(file!=null)load(Path.of(file));
        }catch(RuntimeException|LinkageError ex){notice="请将 PNG 直接拖入窗口";}
    }
    @Override public void onFilesDrop(List<Path> paths){if(paths.size()==1)load(paths.get(0));}
    private void load(Path path){
        try{
            if(!Files.isRegularFile(path)||Files.size(path)>2097152)throw new java.io.IOException();
            try(var input=javax.imageio.ImageIO.createImageInputStream(path.toFile())){
                var reader=javax.imageio.ImageIO.getImageReadersByFormatName("png").next();
                try{
                    reader.setInput(input);
                    int w=reader.getWidth(0),h=reader.getHeight(0);
                    if(w!=h||w>1024||w<1)throw new java.io.IOException();
                    var image=reader.read(0);
                    int n=RegionPass.SIZE;
                    var bytes=java.nio.ByteBuffer.allocate(RegionPass.BYTES);
                    boolean visible=false;
                    for(int j=0;j<n;j++)for(int i=0;i<n;i++){
                        int argb=image.getRGB((2*i+1)*w/(2*n),(2*j+1)*w/(2*n));
                        visible|=(argb>>>24)>25;
                        bytes.putInt(Integer.rotateLeft(argb,8));
                    }
                    if(!visible){notice="贴图全透明，请重新选择";return;}
                    pixels=Base64.getEncoder().encodeToString(bytes.array());
                    notice="已载入 · 保存后随工程和物品分发";
                }finally{reader.dispose();}
            }
        }catch(Exception ex){notice="请选择方形 PNG，最大 1024 像素、2 MB";}
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        backdrop(g,width,height);panel(g,x,y,300,224);
        g.drawString(font,font.plainSubstrByWidth("许可证  /  "+area.name(),272),x+12,y+10,BRASS,false);
        rule(g,x+12,x+287,y+25);
        g.drawString(font,"物品名称 · 留空使用默认名称",x+86,y+32,MUTED,false);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        g.blit(RegionPassRenderer.texture(pixels),x+13,y+30,60,60,0,0,1,1,1,1);
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
        if(area.isChild())g.drawString(font,font.plainSubstrByWidth(show?AtlasScreen.shortRegionLabel(area)+" · 未解锁":"未解锁",274),x+13,y+122,JADE,false);
        g.drawString(font,"解锁提示",x+13,y+143,TEXT,false);
        g.drawString(font,"可拖入方形 PNG · 推荐 32×32 · 最大 2 MB",x+13,y+163,MUTED,false);
        String hint=area.defaultUnlocked()||!AtlasRegion.UNLOCK_LICENSE.equals(area.unlockType())?"当前区域无需许可证，仍可保存外观":"已发出的物品保留生成时的外观";
        g.drawString(font,notice.isEmpty()?hint:notice,x+13,y+177,BRASS,false);
        super.render(g,mx,my,dt);
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){minecraft.setScreen(parent);}
}
