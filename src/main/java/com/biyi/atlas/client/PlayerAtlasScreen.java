package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import net.minecraft.client.gui.components.EditBox;
import java.io.IOException;
import java.util.*;

public final class PlayerAtlasScreen extends AtlasScreen {
    private final Map<String, MapViewport> cameras = new HashMap<>();
    private ResourceLocation dim;
    private AtlasRegion area, lastArea;
    private PlayerPinStore pins;
    private int selectedLayer;
    private MapViewport camera;
    private AtlasPlace place;
    private AtlasWaypoint pin;
    private boolean own, pressed, dragged, sawReveal, started;
    private AtlasRegion preview;
    private EditBox draftName;
    private double draftX, draftZ;
    private int iconIndex;
    private boolean more;
    private static final List<String> ICONS = List.of("pin","flag","camp","danger");
    private static final int BAR = 0xff203738, GOLD = 0xffdec48c;
    private double downX, downY;
    private static final int INK = 0xff343e39, PAPER = 0xffe3d7b7;
    private final List<Action> actions = new ArrayList<>();
    private record Action(int x,int y,int w,int h,Runnable run) {
        boolean hit(double mx,double my){return mx>=x && mx<x+w && my>=y && my<y+h;}
    }

    public PlayerAtlasScreen() { super(false); }

    @Override public void init() {
        dim = minecraft.level.dimension().location();
        if (camera == null) {
            camera = centered(.12);
            try { pins = PlayerPinStore.forSession(minecraft, dim); }
            catch (IOException ex) { notifyPlayer("私人路标读取失败：" + ex.getMessage()); }
        } else camera = resized(camera);
        pressed = false;
        actions.clear();
    }

    private void notifyPlayer(String text) { minecraft.player.displayClientMessage(Component.literal(text), true); }
    private MapViewport centered(double zoom) {
        return new MapViewport(width,height,minecraft.player.getX(),minecraft.player.getZ(),zoom);
    }
    private MapViewport resized(MapViewport v) {
        return new MapViewport(width,height,v.centerX(),v.centerZ(),v.pixelsPerBlock());
    }
    private List<AtlasRegion> areas() {
        return AtlasReadView.regions(MapAudience.PLAYER,dim,0).stream().filter(r -> r.mapArea() && !r.isChild()).toList();
    }
    private AtlasRegion containing(double x,double z) {
        return areas().stream().filter(r -> r.contains(x,z)).min(Comparator.comparingDouble(r -> {
            double[] b=r.bounds(); return (b[2]-b[0])*(b[3]-b[1]);
        })).orElse(null);
    }
    private void enter(AtlasRegion next) {
        cameras.put(area==null?"":area.id(),camera);
        area=next; preview=null; draftName=null; more=false;
        selectedLayer=next==null?0:next.layer();
        place=null; pin=null;
        if(next!=null) {
            lastArea=next;
            if(AtlasMapSession.active()!=next) AtlasMapSession.select(next);
        }
        MapViewport saved=cameras.get(next==null?"":next.id());
        if(saved!=null) camera=resized(saved);
        else if(next==null) camera=centered(.12);
        else {
            double[] b=next.bounds();
            double zoom=Math.min((width-36)/Math.max(1,b[2]-b[0]),(height-60)/Math.max(1,b[3]-b[1]));
            camera=new MapViewport(width,height,(b[0]+b[2])/2,(b[1]+b[3])/2,Math.max(.001,Math.min(4,zoom)));
        }
    }
    private MapViewport worldView() {
        double px=minecraft.player.getX(), pz=minecraft.player.getZ(), zoom=.12;
        for(var region:areas()){
            double[] b=region.bounds();
            double dx=Math.max(Math.abs(px-b[0]),Math.abs(px-b[2]));
            double dz=Math.max(Math.abs(pz-b[1]),Math.abs(pz-b[3]));
            zoom=Math.min(zoom,Math.min((width-32)/(2*Math.max(1,dx)),(height-54)/(2*Math.max(1,dz))));
        }
        return centered(Math.max(.000001,zoom));
    }
    private int layer(){return selectedLayer;}
    private boolean visible(AtlasVisibility.Kind kind,String region,double x,double z) {
        if(!AtlasAuthoring.known()) return false;
        return area==null ? AtlasVisibility.visible(kind,region,x,z,false,dim,0)
                : AtlasReadView.elementVisible(MapAudience.PLAYER,kind,region,dim,layer(),x,z);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        if(revealing()){ sawReveal=true; super.render(g,mx,my,delta); return; }
        if(sawReveal){
            sawReveal=false; started=true;
            var revealed=viewport();
            camera=worldView();
            enter(AtlasMapSession.active());
            if(area!=null)camera=resized(revealed);
        }
        if(!started && AtlasAuthoring.known()){
            started=true; camera=worldView(); enter(containing(minecraft.player.getX(),minecraft.player.getZ()));
        }
        if(area!=null){
            var live=AtlasContent.get().regionById(area.id());
            if(live==null || !AtlasVisibility.regionVisible(area.id())) enter(null);
            else if(live!=area || AtlasMapSession.active()!=area) enter(live);
        }
        actions.clear();
        g.fill(0,0,width,height,PAPER);
        if(area!=null) drawPlayerCanvas(g,dim,layer(),camera);
        else if(AtlasAuthoring.known()) {
            for(var r:areas()){
                var points=r.outline();
                for(int i=0;i<points.size();i++){
                    double[] a=points.get(i), b=points.get((i+1)%points.size());
                    double dx=(b[0]-a[0])*camera.pixelsPerBlock(),dy=(b[1]-a[1])*camera.pixelsPerBlock();
                    var pose=g.pose(); pose.pushPose();
                    pose.translate(camera.screenX(a[0]),camera.screenY(a[1]),0);
                    pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy,dx)));
                    g.fill(0,0,(int)Math.ceil(Math.hypot(dx,dy)),1,0xff6a775a);pose.popPose();
                }
                g.drawCenteredString(font,r.name(),sx(r.labelX()),sy(r.labelZ()),INK);
            }
            g.drawCenteredString(font,"◆",sx(minecraft.player.getX()),sy(minecraft.player.getZ()),0xff865136);
        }
        if(pins!=null) for(var p:pins.data.waypoints()){
            if(p.layer()==layer() && visible(AtlasVisibility.Kind.WAYPOINT,null,p.x(),p.z()))
                if(!AtlasMapSymbols.marker(g,p.displayIcon(),sx(p.x())-7,sy(p.z())-14,14))
                    AtlasMapSymbols.marker(g,"pin",sx(p.x())-7,sy(p.z())-14,14);
        }
        if(preview!=null && !areas().contains(preview)) preview=null;
        g.fill(0,0,width,22,BAR);
        g.fill(0,21,width,22,0xffab986e);
        button(g,2,1,32,"设置",this::openDisplaySettings);
        String title=area==null?"世界总览":area.name()+" / 区域地图";
        g.drawString(font,font.plainSubstrByWidth(title,Math.max(1,width-160)),41,7,0xfff8efdc,false);
        if(area!=null) button(g,width-112,1,58,"世界总览",()->enter(null));
        else if(lastArea!=null && areas().contains(lastArea))
            button(g,width-112,1,58,"返回区域",()->enter(lastArea));
        button(g,width-54,1,27,"···",()->more=!more);
        button(g,width-27,1,26,"×",this::onClose);
        g.drawCenteredString(font,"N",width-14,26,INK);
        g.drawCenteredString(font,"▲",width-14,36,INK);
        int blocks=PlayerMapLayout.scaleBlocks(camera.pixelsPerBlock());
        int right=width-7, bottom=height-21, left=right-(int)Math.round(blocks*camera.pixelsPerBlock());
        g.fill(left,bottom,right,bottom+1,INK);
        g.fill(left,bottom-3,left+1,bottom,INK);
        g.fill(right-1,bottom-3,right,bottom,INK);
        g.drawString(font,blocks+" 格",left,bottom-13,INK,false);
        var floors=area==null?List.of(new PlayerAtlasDetails.Floor(0,"地表")):PlayerAtlasDetails.Registry.get().floors(area);
        var floor=floors.stream().filter(f->f.layer()==layer()).findFirst().orElse(new PlayerAtlasDetails.Floor(layer(),"地表"));
        if(floors.size()>1){
            button(g,3,height-35,66,floor.name()+" ▸",()->{
                selectedLayer=floors.get((floors.indexOf(floor)+1)%floors.size()).layer();
                pin=null;place=null;
            });
        }
        AtlasRegion focus=area!=null?area:preview;
        String status=!AtlasAuthoring.known()?"等待地图权限…":area==null?
                (areas().isEmpty()?"暂无可浏览区域":"点击区域查看探索进度"):
                floor.name()+" · "+AtlasMapSession.baseMapStatus().detail();
        g.fill(0,height-14,width,height,BAR);
        g.drawString(font,font.plainSubstrByWidth(status,width-8),4,height-11,0xffeee4cb,false);
        if(focus!=null && draftName==null && place==null && pin==null){
            int w=Math.min(142,width/2);
            g.fill(5,27,5+w,area==null?87:64,BAR);
            String prefix=focus.contains(minecraft.player.getX(),minecraft.player.getZ())?"所在区域 · ":"区域探索 · ";
            g.drawString(font,font.plainSubstrByWidth(prefix+focus.name(),w-8),9,33,GOLD,false);
            var data=AtlasStorage.get(dim);
            String progress=PlayerMapLayout.progress(AtlasContent.get().placesAt(dim,layer()),focus,
                    p->AtlasVisibility.visible(AtlasVisibility.Kind.PLACE,p.region(),p.x(),p.z(),false,dim,layer()),data);
            g.drawString(font,progress,9,49,0xfff5ecda,false);
            if(area==null)button(g,8,65,w-6,"进入区域",()->enter(focus));
            actions.add(new Action(5,27,w,area==null?60:37,()->{}));
        }
        if(place!=null && (!visible(AtlasVisibility.Kind.PLACE,place.region(),place.x(),place.z())
                || !AtlasContent.get().placesAt(dim,layer()).contains(place))) place=null;
        if(pin!=null && !visible(AtlasVisibility.Kind.WAYPOINT,null,pin.x(),pin.z()))pin=null;
        if(place!=null || pin!=null) card(g);
        if(more){
            actions.clear();
            button(g,width-82,23,77,"定位玩家",()->{camera=centered(camera.pixelsPerBlock());more=false;});
            button(g,width-82,43,77,"恢复私人路标",()->{
                more=false;
                try{if(pins!=null && pins.data.restoreDeletedWaypoint())savePins();else notifyPlayer("没有可恢复的路标");}
                catch(IllegalStateException ex){notifyPlayer(ex.getMessage());}
            });
        }
        if(draftName!=null){
            actions.clear();
            if(visible(AtlasVisibility.Kind.WAYPOINT,null,draftX,draftZ)) drawDraft(g,mx,my,delta);
            else draftName=null;
        }
    }
    private int sx(double x){return (int)Math.round(camera.screenX(x));}
    private int sy(double z){return (int)Math.round(camera.screenY(z));}
    private void button(GuiGraphics g,int x,int y,int w,String label,Runnable action){
        g.fill(x+1,y+1,x+w-1,y+19,0xff575e4c);
        g.drawCenteredString(font,font.plainSubstrByWidth(label,Math.max(1,w-4)),x+w/2,y+6,0xfffaf1d8);
        actions.add(new Action(x,y,w,20,action));
    }
    private void card(GuiGraphics g){
        int w=Math.min(154,width-8), ax=sx(place!=null?place.x():pin.x()), ay=sy(place!=null?place.z():pin.z());
        var pos=PlayerMapLayout.card(width,height,w,78,ax,ay);
        int x=pos.x(),y=pos.y();
        g.fill(x,y,x+w,y+78,0xfff5eace);
        g.fill(x,y,x+w,y+20,BAR);
        String name=place!=null?place.name():pin.name(), desc=place!=null?place.description():pin.description();
        g.drawString(font,font.plainSubstrByWidth(name,w-22),x+4,y+5,GOLD,false);
        String context=pin==null?"区域地标":own?"私人路标":"公共路标";
        g.drawString(font,font.plainSubstrByWidth(context+" · "+(area==null?"世界总览":area.name()),w-8),x+4,y+25,INK,false);
        g.drawString(font,font.plainSubstrByWidth(desc,w-8),x+4,y+40,INK,false);
        button(g,x+w-21,y,21,"×",()->{place=null;pin=null;});
        if(own && pin!=null){
            button(g,x,y+57,w/2,"编辑",()->edit(pin,pin.x(),pin.z()));
            button(g,x+w/2,y+57,w-w/2,"删除",()->{pins.data.removeWaypoint(pin);pin=null;savePins();});
        } else if(pin!=null) button(g,x,y+57,w,"追踪路标",()->AtlasTracker.set(new AtlasTracker.Target(pin.name(),dim,pin.x(),pin.z(),INK,false)));
        else {
            var entrance=PlayerAtlasDetails.Registry.get().entrance(place);
            if(entrance.isPresent()) button(g,x,y+57,w,"追踪入口",()->AtlasTracker.set(entrance.get()));
            else g.drawString(font,"入口待标注",x+4,y+61,INK,false);
        }
        actions.add(new Action(x,y,w,78,()->{}));
    }
    private void savePins(){
        try{pins.save();}catch(IOException ex){notifyPlayer("路标保存失败："+ex.getMessage());}
    }
    private void edit(AtlasWaypoint old,double x,double z){
        if(pins==null)return;
        if(old==null){
            actions.clear();preview=null;more=false;draftX=x;draftZ=z;iconIndex=0;
            draftName=new EditBox(font,0,0,100,16,Component.literal("名称"));
            draftName.setMaxLength(96);draftName.setValue("我的路标");
            draftName.setHighlightPos(0);draftName.setFocused(true);
            return;
        }
        minecraft.setScreen(new AtlasEditScreen(this,"私人路标",List.of("X "+(int)Math.floor(x)+"   Z "+(int)Math.floor(z)),
                List.of(new AtlasEditScreen.TextInput("名称",old==null?"我的路标":old.name()),
                        new AtlasEditScreen.TextInput("备注",old==null?"":old.description())),List.of(),values->{
            String name=values.get("名称").trim();
            if(name.isEmpty()) name="我的路标";
            var added=old==null?pins.data.addWaypoint(name,x,z):old;
            pin=new AtlasWaypoint(name,added.type(),layer(),x,z,added.icon(),values.get("备注"));
            pins.data.replaceWaypoint(added,pin);own=true;place=null;savePins();
        }));
    }
    private void drawDraft(GuiGraphics g,int mx,int my,float delta){
        int w=Math.min(154,width-8),h=88;
        var pos=PlayerMapLayout.card(width,height,w,h,sx(draftX),sy(draftZ));
        int x=pos.x(),y=pos.y();
        AtlasMapSymbols.marker(g,ICONS.get(iconIndex),sx(draftX)-7,sy(draftZ)-14,14);
        g.fill(x,y,x+w,y+h,BAR);
        g.fill(x,y,x+w,y+1,GOLD);
        g.drawString(font,"添加私人路标",x+6,y+5,GOLD,false);
        draftName.setX(x+6);draftName.setY(y+21);draftName.setWidth(w-12);
        draftName.render(g,mx,my,delta);
        for(int i=0;i<ICONS.size();i++){
            final int index=i;
            int ix=x+6+i*23;
            if(i==iconIndex)g.fill(ix,y+41,ix+21,y+62,0xff9a885f);
            AtlasMapSymbols.marker(g,ICONS.get(i),ix+2,y+43,17);
            actions.add(new Action(ix,y+41,21,21,()->iconIndex=index));
        }
        button(g,x+3,y+66,w/2-3,"取消",()->draftName=null);
        button(g,x+w/2,y+66,w/2-3,"保存路标",this::commitDraft);
    }
    private void commitDraft(){
        if(!visible(AtlasVisibility.Kind.WAYPOINT,null,draftX,draftZ)){draftName=null;return;}
        String name=draftName.getValue().trim();
        var original=pins.data.addWaypoint(name.isEmpty()?"我的路标":name,draftX,draftZ);
        pin=new AtlasWaypoint(original.name(),original.type(),layer(),draftX,draftZ,ICONS.get(iconIndex),"");
        pins.data.replaceWaypoint(original,pin);own=true;draftName=null;savePins();
    }
    @Override public boolean charTyped(char ch,int mods){
        return draftName!=null && draftName.charTyped(ch,mods);
    }
    private boolean hit(double mx,double my,double x,double z){
        return Math.abs(mx-sx(x))<=9 && my>=sy(z)-16 && my<=sy(z)+3;
    }
    private void pick(double mx,double my){
        place=null;pin=null;
        if(!AtlasAuthoring.known())return;
        if(pins!=null)for(var p:pins.data.waypoints())if(p.layer()==layer() && hit(mx,my,p.x(),p.z()) && visible(AtlasVisibility.Kind.WAYPOINT,null,p.x(),p.z())){pin=p;own=true;return;}
        if(area!=null){
            for(var p:AtlasStorage.get(dim).waypoints())if(p.layer()==layer() && hit(mx,my,p.x(),p.z()) && visible(AtlasVisibility.Kind.WAYPOINT,null,p.x(),p.z())){pin=p;own=false;return;}
            for(var p:AtlasContent.get().placesAt(dim,layer()))if(p.interactive() && hit(mx,my,p.x(),p.z()) && visible(AtlasVisibility.Kind.PLACE,p.region(),p.x(),p.z())){place=p;own=false;return;}
        }
        double x=camera.worldX(mx),z=camera.worldZ(my);
        if(area==null){var r=containing(x,z);if(r!=null){preview=r;return;}}
        if(visible(AtlasVisibility.Kind.WAYPOINT,null,x,z))edit(null,x,z);
    }
    @Override public boolean mouseClicked(double x,double y,int b){
        if(revealing())return super.mouseClicked(x,y,b);
        if(b!=0)return false;
        if(draftName!=null && draftName.isMouseOver(x,y)){draftName.mouseClicked(x,y,b);return true;}
        for(var a:actions)if(a.hit(x,y)){a.run.run();actions.clear();return true;}
        if(more){more=false;return true;}
        if(draftName!=null)return true;
        pressed=y>=22 && y<height-13; dragged=false;downX=x;downY=y;return true;
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){
        if(pressed && b==0){
            if(!dragged){if(Math.hypot(x-downX,y-downY)<3)return true;dx=x-downX;dy=y-downY;dragged=true;}
            camera=new MapViewport(width,height,camera.centerX()-dx/camera.pixelsPerBlock(),camera.centerZ()-dy/camera.pixelsPerBlock(),camera.pixelsPerBlock());
        }
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int b){
        if(b==0 && pressed && !dragged && Math.hypot(x-downX,y-downY)<3 && y>=22 && y<height-13)pick(x,y);
        pressed=false;return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double delta){
        if(revealing())return super.mouseScrolled(x,y,delta);
        if(draftName!=null)return true;
        double scale=Math.max(.001,Math.min(8,camera.pixelsPerBlock()*Math.pow(1.18,delta)));
        camera=new MapViewport(width,height,camera.worldX(x)-(x-width*.5)/scale,camera.worldZ(y)-(y-height*.5)/scale,scale);
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(revealing())return super.keyPressed(key,scan,mods);
        if(draftName!=null){
            if(key==256)draftName=null;
            else if(key==257 || key==335)commitDraft();
            else draftName.keyPressed(key,scan,mods);
            return true;
        }
        if(key==256 && more){more=false;return true;}
        if(key==256 && (place!=null || pin!=null)){place=null;pin=null;return true;}
        if(key==256 || AtlasKeys.OPEN.matches(key,scan)){onClose();return true;}
        return false;
    }
}
