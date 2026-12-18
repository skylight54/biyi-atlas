package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.InkStyle;
import com.biyi.atlas.map.MapViewport;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.io.IOException;

import static com.biyi.atlas.client.AtlasMapChrome.*;

/** Author-only preview. All grades reuse the player's masked terrain textures. */
final class InkStyleScreen extends Screen {
    private final EditorAtlasScreen parent;
    private final AtlasRegion area;
    private final Control[] presets=new Control[InkStyle.PRESETS.size()];
    private final String[] modes={"随世界","日间","夜间"};
    private final String[] labels={"亮度","对比度","饱和度","冷暖","强度"};
    private final int[] limits={50,60,100,100,100};
    private int[] values;
    private InkStyle style;
    private String base, error="";
    private int mode, panel, left, top, sliderY, step;
    private int dragging=-1;
    private boolean panning,original,fit=true;
    private MapViewport camera;
    private Control save,compare,light;
    private InkReliefMap.Projection projection;

    InkStyleScreen(EditorAtlasScreen parent,AtlasRegion area){
        super(Component.literal("地图风格"));
        this.parent=parent;
        this.area=area;
        use(AtlasMapSession.draftStyle());
    }

    private void use(InkStyle next){
        style=next;
        values=new int[]{next.brightness(),next.contrast(),next.saturation(),next.warmth(),next.strength()};
        original=false;
    }

    private Control button(int x,int y,int w,String label,Runnable action){
        return addRenderableWidget(new Control(x,y,w,17,label,action));
    }

    @Override protected void init(){
        panel=Math.min(196, Math.max(138,width/4));
        left=width-panel;
        step=Math.max(19,Math.min(29,(height-122)/5));
        top=Math.max(5,(height-117-step*5)/2);
        sliderY=top+87;
        dragging=-1;panning=false;
        int cell=(panel-20)/3;
        for(int i=0;i<presets.length;i++){
            var preset=InkStyle.PRESETS.get(i);
            presets[i]=button(left+7+(i%3)*(cell+3),top+23+i/3*20,cell,preset.name(),()->use(preset.style()));
        }
        int y=sliderY+5*step+2;
        int half=(panel-18)/2;
        button(left+7,y,half,"取消",this::onClose);
        save=button(left+11+half,y,half,"存草稿",this::store).tone(Tone.PRIMARY);
        int x=(left-145)/2;
        light=button(x,height-24,48,modes[mode],()->{
            mode=(mode+1)%modes.length;
            light.setMessage(Component.literal(modes[mode]));
        });
        compare=button(x+52,height-24,53,"对照原图",()->original=!original);
        button(x+109,height-24,36,"归位",()->fit=true);
        camera=new MapViewport(left,height,area.labelX(),area.labelZ(),1);
        fit=true;
    }

    @Override public void tick(){
        if(!parent.canResume()){AtlasScreen.open();return;}
        var active=AtlasMapSession.active();
        if(active==null||!area.id().equals(active.id()))onClose();
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){
        if(parent.canResume())minecraft.setScreen(parent);
        else AtlasScreen.open();
    }

    private void store(){
        try{
            AtlasMapSession.editStyle(area.id(),base,style);
            minecraft.player.displayClientMessage(Component.literal("风格草稿已保存 · 发布风格后玩家可见"),true);
            onClose();
        }catch(IOException ex){error="未保存 · "+ex.getMessage();}
    }

    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        if(base==null && !AtlasMapSession.styleRevision().isEmpty()){
            base=AtlasMapSession.styleRevision();
            use(AtlasMapSession.draftStyle());
        }
        boolean stale=base!=null&&!base.equals(AtlasMapSession.styleRevision());
        InkReliefShader.background(g,camera);
        projection=InkReliefMap.frame(area,camera,minecraft.level.getSeaLevel());
        if(projection!=null){
            if(fit){
                camera=projection.fit();
                projection=projection.withCamera(camera);
                fit=false;
            }
            float darkness=mode==0?projection.darkness(minecraft.level,delta):mode==1?0:1;
            projection.draw(g,darkness,null,null,1,original?InkStyle.ORIGINAL:style);
        }else{
            String hint=AtlasMapSession.terrain().size()==0?"请先采集 2.5D 地形":InkReliefMap.unavailable()?"预览不可用":"正在绘制地形…";
            g.drawCenteredString(font,hint,left/2,height/2,MUTED);
        }
        boolean available=InkReliefShader.available();
        save.active=base!=null&&!stale&&available;
        String note=!error.isEmpty()?error:stale?"版本已变更，请重新打开":!available?"着色器不可用":
                base==null?"正在等待底图版本…":original?"原图对照 · 未套用风格":"发布风格后玩家可见";
        compare.selected(original);
        compare.setMessage(Component.literal(original?"返回效果":"对照原图"));
        for(int i=0;i<presets.length;i++)presets[i].selected(style.equals(InkStyle.PRESETS.get(i).style()));
        g.fillGradient(0,0,left,42,0xda101c23,0x00101c23);
        g.drawString(font,font.plainSubstrByWidth(area.name()+"  /  "+(original?"原图":style.name()),left-16),9,9,TEXT);
        g.drawCenteredString(font,font.plainSubstrByWidth(note,left-10),left/2,height-38,save.active?JADE:BRASS);
        g.fill(left,0,width,height,0xff15272a);
        panel(g,left,top-3,panel,116+5*step);
        int x=left+9;
        g.drawString(font,"预设风格",x,top+6,BRASS,false);
        rule(g,x,width-10,top+65);
        g.drawString(font,"自定义地图滤镜",x,top+72,BRASS,false);
        for(int i=0;i<values.length;i++){
            int y=sliderY+i*step, v=values[i];
            int px=knob(i,v);
            boolean hot=i==dragging || (mx>=left&&my>=y&&my<y+step);
            g.drawString(font,labels[i],x,y,hot?TEXT:MUTED,false);
            String label=(v>0&&i!=4?"+":"")+v+(i==4?"%":"");
            g.drawString(font,label,width-10-font.width(label),y,JADE,false);
            int a=knob(i,0);
            g.fill(x,y+12,width-10,y+14,0xff49605b);
            g.fill(Math.min(a,px),y+12,Math.max(a,px),y+14,JADE);
            g.fill(px-2,y+10,px+2,y+16,hot?TEXT:BRASS);
        }
        if(top>39) {
            g.drawString(font,"地图风格",x,top-31,TEXT,false);
            g.drawString(font,font.plainSubstrByWidth("大区域 · "+area.name(),panel-18),x,top-18,MUTED,false);
            g.drawString(font,"滚轮微调 · 右键重置单项",x,top+126+5*step,MUTED,false);
        }
        super.render(g,mx,my,delta);
    }

    private int minimum(int index){return index==4?0:-limits[index];}
    private int knob(int i,int v){
        return left+9+Math.round((panel-19)*(v-minimum(i))/(float)(limits[i]-minimum(i)));
    }
    private void change(int index,int v){
        values[index]=Math.max(minimum(index),Math.min(limits[index],v));
        style=new InkStyle(values[0],values[1],values[2],values[3],values[4]);
        original=false;
    }
    private void slide(double x){
        int min=minimum(dragging);
        change(dragging,min+(int)Math.round((x-left-9)*(limits[dragging]-min)/(panel-19)));
    }
    private int slider(double x,double y){
        return x>=left+5&&x<=width-5&&y>=sliderY&&y<sliderY+5*step?(int)(y-sliderY)/step:-1;
    }

    @Override public boolean mouseClicked(double x,double y,int button){
        if(super.mouseClicked(x,y,button))return true;
        int index=slider(x,y);
        if(index>=0){
            if(button==0){dragging=index;slide(x);}
            else if(button==1)change(index,index==4?100:0);
            return true;
        }
        panning=button==0&&x<left&&projection!=null;
        return panning;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(dragging>=0){slide(x);return true;}
        if(panning){
            double s=camera.pixelsPerBlock();
            camera=new MapViewport(left,height,camera.centerX()-dx/s,camera.centerZ()-dy/(s*InkReliefRaster.DEPTH),s);
            return true;
        }
        return super.mouseDragged(x,y,button,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        dragging=-1;panning=false;
        return super.mouseReleased(x,y,button);
    }
    @Override public boolean mouseScrolled(double x,double y,double delta){
        int index=slider(x,y);
        if(index>=0)change(index,values[index]+(int)Math.signum(delta));
        else if(x<left&&projection!=null){
            double scale=Math.max(.001,Math.min(8,camera.pixelsPerBlock()*Math.pow(1.18,delta)));
            double ratio=1/camera.pixelsPerBlock()-1/scale;
            camera=new MapViewport(left,height,camera.centerX()+(x-left*.5)*ratio,
                    camera.centerZ()+(y-height*.5)*ratio/InkReliefRaster.DEPTH,scale);
        }
        return true;
    }
}
