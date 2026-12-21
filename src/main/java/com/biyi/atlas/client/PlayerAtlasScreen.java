package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Style;

import net.minecraft.client.gui.components.EditBox;
import java.io.IOException;
import java.util.*;

public class PlayerAtlasScreen extends AtlasScreen {
    private final boolean questNotifications=net.minecraftforge.fml.ModList.get().isLoaded("customnpcs");
    private final Map<String, MapViewport> cameras = new HashMap<>();
    private final ResourceLocation previewDimension;
    private final MapViewport previewCamera;
    private ResourceLocation dim;
    private AtlasRegion area, lastArea;
    private InkReliefMap.Projection relief;
    private PlayerPinStore pins;
    private int selectedLayer;
    private MapViewport camera;
    private AtlasPlace place;
    private AtlasWaypoint pin;
    private AtlasWaypoint pendingDelete;
    private int markerCount;
    private boolean waiting;
    private record MapIcon(AtlasPlace poi,int x,int y){}
    private final List<MapIcon> mapIcons=new ArrayList<>();
    private boolean own, pressed, dragged, sawReveal, started;
    private boolean fitReliefOnReady;
    private AtlasRegion preview;
    private PinDraft draft;
    private boolean more,objectivesOpen;
    private int objectiveScroll;
    private String watching="";
    private void focusObjective(PlayerMarkers.Objective row){
        var point=row.place();
        var live=PlayerMarkers.received(point.key());
        if(live==null||PlayerMarkers.objective(live,row.group())==null||containing(live.x(),live.z())==null){notifyPlayer("该目标不在可查看的大区域内");return;}
        simulateAt(live);
        preview=null;pin=null;place=live;markerCount=1;own=false;more=false;objectivesOpen=false;
        if(selectedLayer!=0)centerWhenReady=null;
        AtlasTracker.trackPlace(live,row.group());
        watching=live.key();
    }
    private void objectives(GuiGraphics g, int right, int y){
        var list=PlayerMarkers.objectives(dim,"");
        int w=Math.min(224,right-14),x=right-w-7;
        int capacity=Math.max(1,(height-y-61)/36);
        objectiveScroll=Math.max(0,Math.min(objectiveScroll,list.size()-capacity));
        int h=40+36*Math.max(1,Math.min(capacity,list.size()));
        AtlasMapChrome.panel(g,x,y,w,h);
        g.drawString(font,"任务目标  ·  "+list.size(),x+8,y+7,GOLD,false);
        button(g,x+w-23,y+1,21,"×",()->objectivesOpen=false);
        if(list.isEmpty())g.drawCenteredString(font,"暂无可见任务目标",x+w/2,y+33,AtlasMapChrome.MUTED);
        for(int i=objectiveScroll;i<list.size()&&i<objectiveScroll+capacity;i++){
            var row=list.get(i);var p=row.place();
            int top=y+21+(i-objectiveScroll)*36;
            var hit=new Action(x+4,top,w-8,35,()->focusObjective(row));
            actions.add(hit);
            if(hit.hit(cursorX,cursorY)||row.group().equals(AtlasTracker.trackedGroup(p)))g.fill(x+4,top,x+w-4,top+35,0xff39564d);
            AtlasMapChrome.rule(g,x+6,x+w-7,top);
            String icon=row.group().equals(PlayerMarkers.group(p))?p.icon():row.state().icon;
            if(!AtlasMapSymbols.marker(g,icon,x+7,top+8,16))drawMarker(g,icon,x+15,top+23);
            int distance=(int)Math.round(Math.hypot(p.x()-minecraft.player.getX(),p.z()-minecraft.player.getZ()));
            String heading=row.stage()+" · "+p.name();
            String length=distance+"m";
            g.drawString(font,font.plainSubstrByWidth(heading,w-40-font.width(length)),x+27,top+6,row.group().equals(PlayerMarkers.group(p))?PlayerMarkers.color(p,GOLD):0xff000000|row.state().color,false);
            g.drawString(font,length,x+w-8-font.width(length),top+6,AtlasMapChrome.MUTED,false);
            var region=AtlasContent.get().regionById(p.region());
            String extra=row.title();
            if(extra.isEmpty())extra=region==null?p.coordinates():shortRegionLabel(region);
            if(p.blockY()!=null){
                int dy=p.blockY()-minecraft.player.getBlockY();
                if(Math.abs(dy)>2)extra=(dy>0?"上方 ":"下方 ")+Math.abs(dy)+" 格 · "+extra;
            }
            g.drawString(font,font.plainSubstrByWidth(extra,w-37),x+27,top+20,AtlasMapChrome.MUTED,false);
        }
        if(!list.isEmpty())g.drawString(font,"点击定位并追踪"+(list.size()>capacity?" · 滚轮翻页":""),x+8,y+h-14,AtlasMapChrome.JADE,false);
    }
    private final AtlasFloorMenu directory=new AtlasFloorMenu();
    private List<AtlasRegion> directoryRows=List.of();
    private String checkedModel="";
    private boolean modelReady;
    private long modelCheckUntil;
    private static final List<String> ICONS = List.of("pin","flag","camp","danger");
    private static final int GOLD = AtlasMapChrome.BRASS;
    private double downX, downY;
    private int cursorX,cursorY;
    private static final int INK = 0xff343e39, PAPER = 0xffe3d7b7;
    private final List<Action> actions = new ArrayList<>();
    private record Action(int x,int y,int w,int h,Runnable run) {
        boolean hit(double mx,double my){return mx>=x && mx<x+w && my>=y && my<y+h;}
    }
    private static final class PinDraft {
        final AtlasWaypoint original;
        final double x,z;
        final Double mapY;
        final EditBox name,note;
        String icon;
        PinDraft(AtlasWaypoint original,double x,double z,Double mapY,EditBox name,EditBox note){
            this.original=original;this.x=x;this.z=z;this.mapY=mapY;this.name=name;this.note=note;
            this.icon=original==null?AtlasWaypoint.DEFAULT_ICON:original.displayIcon();
        }
        EditBox focused(){return note.isFocused()?note:name;}
        void focus(EditBox field){name.setFocused(field==name);note.setFocused(field==note);}
    }

    public PlayerAtlasScreen() { this(null,null); }
    PlayerAtlasScreen(ResourceLocation previewDimension,MapViewport previewCamera) {
        super(false);this.previewDimension=previewDimension;this.previewCamera=previewCamera;
    }

    @Override public void init() {
        dim = previewDimension==null?minecraft.level.dimension().location():previewDimension;
        relief=null;
        if (camera == null) {
            camera = centered(.12);
            try { pins = PlayerPinStore.forSession(minecraft, dim); }
            catch (IOException ex) { notifyPlayer("私人路标读取失败：" + ex.getMessage()); }
        } else camera = resized(camera);
        pressed = false;
        directory.dismiss();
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
        return AtlasMapSession.containing(areas(),x,z);
    }
    private void locatePlayer(){
        more=false;
        var player=minecraft.player;
        var local=containing(player.getX(),player.getZ());
        if(local!=area)enter(local);
        fitReliefOnReady=false;
        centerWhenReady=null;
        camera=centered(camera.pixelsPerBlock());
        if(local!=null && layer()==0){
            double offset=(minecraft.level.getSeaLevel()-player.getY())*InkReliefRaster.ELEVATION/InkReliefRaster.DEPTH;
            camera=new MapViewport(width,height,player.getX(),player.getZ()+offset,camera.pixelsPerBlock());
        }
    }
    private AtlasPlace centerWhenReady;
    protected final void simulateAt(AtlasPlace source){
        started=true;
        enter(containing(source.x(),source.z()));
        selectedLayer=source.layer();
        camera=new MapViewport(width,height,source.x(),source.z(),3);
        centerWhenReady=source;
        fitReliefOnReady=false;
    }
    protected boolean simulation(){return false;}
    protected final boolean simulationVisible(AtlasPlace p){
        return area!=null&&!waiting&&visible(AtlasVisibility.Kind.PLACE,p.region(),p.x(),p.z());
    }
    private void enter(AtlasRegion next) {
        objectivesOpen=false;centerWhenReady=null;
        if(next!=null && area!=null && next.id().equals(area.id())){
            area=next;
            if(AtlasMapSession.active()!=next)AtlasMapSession.select(next);
            return;
        }
        cameras.put(area==null?"":area.id(),camera);
        area=next; preview=null; draft=null; more=false;directory.dismiss();
        selectedLayer=next==null?0:next.layer();
        place=null; pin=null;
        relief=null;
        if(next!=null) {
            lastArea=next;
            if(AtlasMapSession.active()!=next) AtlasMapSession.select(next);
        }
        MapViewport saved=cameras.get(next==null?"":next.id());
        fitReliefOnReady=saved==null&&next!=null&&previewCamera==null;
        if(saved!=null) camera=resized(saved);
        else if(next==null) camera=worldView();
        else fitMap();
    }
    private List<AtlasRegion> worldAreas(){
        if(!AtlasAuthoring.known())return List.of();
        return AtlasContent.get().regionsAt(dim,0).stream()
                .filter(r->r.mapArea()&&!r.isChild()&&showRegion(r)).toList();
    }
    private List<AtlasRegion> worldRegions(){
        var regions=new ArrayList<>(worldAreas());
        for(var root:List.copyOf(regions)){
            if(!AtlasVisibility.regionVisible(root.id()))continue;
            for(var r:AtlasContent.get().descendantsOf(root.id()))
                if(r.layer()==0&&r.dimension().equals(dim)&&showRegion(r))regions.add(r);
        }
        return regions;
    }
    private AtlasRegion worldRoot(AtlasRegion region){
        for(int depth=0;region!=null&&region.isChild()&&depth<8;depth++)
            region=AtlasContent.get().regionById(region.parent());
        return region!=null&&!region.isChild()&&region.mapArea()&&AtlasVisibility.regionVisible(region.id())?region:null;
    }
    private MapViewport worldView() {
        var roots=worldAreas();
        if(roots.isEmpty())return centered(.12);
        double x0=Double.MAX_VALUE,z0=Double.MAX_VALUE,x1=-Double.MAX_VALUE,z1=-Double.MAX_VALUE;
        for(var region:roots){
            var b=region.bounds();
            x0=Math.min(x0,b[0]);z0=Math.min(z0,b[1]);x1=Math.max(x1,b[2]);z1=Math.max(z1,b[3]);
        }
        double scale=Math.min((width-70)/Math.max(1,x1-x0),(height-85)/Math.max(1,z1-z0));
        return new MapViewport(width,height,(x0+x1)/2,(z0+z1)/2,Math.max(.000001,Math.min(4,scale)));
    }

    private AtlasRegion growing;
    private long growthBegin=-1,growthWait;
    private float growth;
    private final List<Action> labels=new ArrayList<>();

    void beginGrowth(AtlasRegion root,AtlasRegion region){
        started=true;
        camera=worldView();
        enter(root);
        growing=region;
        growthWait=net.minecraft.Util.getMillis();
        fitReliefOnReady=false;
    }
    @Override public boolean revealing(){return growing!=null||super.revealing();}
    @Override public String revealStatus(){
        return growing==null?super.revealStatus():growing.id()+" · "+(growthBegin<0?"等待地形":"浮现 "+Math.round(growth*100)+"%");
    }
    private void finishGrowth(){
        growing=null;
        pressed=false;
        fitReliefOnReady=relief==null&&area!=null;
    }
    private boolean renderGrowth(GuiGraphics g,float delta){
        long now=net.minecraft.Util.getMillis();
        if(area==null||!AtlasVisibility.regionVisible(growing.id())||AtlasContent.get().regionById(growing.id())==null
                ||(growthBegin<0&&now-growthWait>12000)){
            finishGrowth();return false;
        }
        // The visibility packet can arrive before the server's newly unmasked terrain.
        boolean ready=relief!=null&&(!relief.overview().dynamicLight()||!relief.overview().zones().missing(growing));
        if(!ready)growthBegin=-1;
        if(ready&&growthBegin<0){
            camera=relief.focus(growing);
            relief=relief.withCamera(camera);
            growthBegin=now;
        }
        if(growthBegin>=0&&now-growthBegin>=3350){finishGrowth();return false;}
        InkReliefShader.background(g,camera);
        if(ready){
            growth=Math.min(1,(now-growthBegin)/3000f);
            relief.draw(g,relief.darkness(minecraft.level,delta),null,growing,growth);
        }
        String label=font.plainSubstrByWidth(shortRegionLabel(growing),width-48);
        String hint=!ready?"等待地形 · 空格跳过":growing.pass().hint("区域浮现")+" · 空格跳过";
        hint=font.plainSubstrByWidth(hint,width-32);
        int mid=width/2,y=height-39,span=Math.max(64,Math.max(font.width(label),font.width(hint))/2+12);
        g.fill(mid-span,y-4,mid+span,y+24,0xeb102329);
        g.fill(mid-span,y-5,mid-span+Math.round(2*span*growth),y-4,0xffffd990);
        g.drawCenteredString(font,label,mid,y,0xffffe5ae);
        g.drawCenteredString(font,hint,mid,y+12,0xffa4d7ce);
        return true;
    }
    private int layer(){return selectedLayer;}
    private boolean visible(AtlasVisibility.Kind kind,String region,double x,double z) {
        if(!AtlasAuthoring.known()) return false;
        return area==null ? AtlasVisibility.visible(kind,region,x,z,false,dim,0)
                : AtlasReadView.elementVisible(MapAudience.PLAYER,kind,region,dim,layer(),x,z);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        if(super.revealing()){ sawReveal=true; super.render(g,mx,my,delta); return; }
        if(sawReveal){
            sawReveal=false; started=true;
            var revealed=viewport();
            camera=worldView();
            enter(AtlasMapSession.active());
            if(area!=null){camera=resized(revealed);fitReliefOnReady=false;}
        }
        if(!started && AtlasAuthoring.known()){
            started=true;camera=worldView();
            var near=previewCamera==null?containing(minecraft.player.getX(),minecraft.player.getZ()):null;
            var last=AtlasMapSession.active();
            if(previewCamera!=null){
                near=last!=null&&areas().contains(last)?last:areas().stream().findFirst().orElse(null);
            }else if(near==null && last!=null && areas().contains(last))lastArea=last;
            enter(near);
            if(previewCamera!=null)camera=resized(previewCamera);
        }
        if(area!=null){
            var live=AtlasContent.get().regionById(area.id());
            if(live==null || !AtlasVisibility.regionVisible(area.id())) enter(null);
            else if(live!=area || AtlasMapSession.active()!=area) enter(live);
        }
        if(!watching.isEmpty()&&!simulation()){
            AtlasTracker.target();
            var live=AtlasTracker.trackedPlace();
            if(live==null||place==null||!place.key().equals(watching))watching="";
            else if(!live.key().equals(watching)){watching="";var next=PlayerMarkers.objective(live,AtlasTracker.trackedGroup(live));if(next!=null)focusObjective(next);}
        }
        actions.clear();labels.clear();mapIcons.clear();cursorX=mx;cursorY=my;
        g.fill(0,0,width,height,PAPER);
        relief=area!=null&&layer()==0&&dim.equals(minecraft.level.dimension().location())?
                InkReliefMap.frame(area,camera,minecraft.level.getSeaLevel()):null;
        if(preview!=null){
            var live=AtlasContent.get().regionById(preview.id());
            if(live==null || !live.dimension().equals(dim)||!showRegion(live))preview=null;
            else preview=live;
        }
        if(growing!=null&&renderGrowth(g,delta))return;
        if(relief!=null&&centerWhenReady!=null){
            double dy=relief.markerY(centerWhenReady)-height*.5;
            camera=new MapViewport(width,height,camera.centerX(),camera.centerZ()+dy/(InkReliefRaster.DEPTH*camera.pixelsPerBlock()),camera.pixelsPerBlock());
            relief=relief.withCamera(camera);centerWhenReady=null;
        }
        if(relief!=null&&fitReliefOnReady){
            camera=preview!=null&&preview.isChild()&&AtlasVisibility.regionVisible(preview.id())?relief.focus(preview):relief.fit();
            relief=relief.withCamera(camera);fitReliefOnReady=false;
        }
        float darkness=relief==null?0:relief.darkness(minecraft.level,delta);
        waiting=area!=null&&layer()==0&&relief==null&&dim.equals(minecraft.level.dimension().location());
        var base=AtlasMapSession.baseMapStatus();
        boolean retry=waiting && base.state()!=AreaMapStatus.State.REQUESTING &&
                (base.sampleCount()==0 || InkReliefMap.unavailable());
        boolean darkCanvas=area==null||waiting||relief!=null;
        int ink=darkCanvas?AtlasMapChrome.TEXT:INK;
        var initial=waiting?InkReliefMap.preview(area,camera,minecraft.level.getSeaLevel()):null;
        if(relief!=null)drawInkRelief(g,darkness);
        else if(waiting){
            if(initial!=null && fitReliefOnReady && (preview==null||!preview.isChild())){
                camera=initial.fit();
                initial=initial.withCamera(camera);
            }
            InkReliefShader.background(g,camera);
            if(initial!=null)initial.draw(g,0,null,null,1);
        }
        else if(area!=null)drawPlayerCanvas(g,dim,layer(),camera);
        else if(AtlasAuthoring.known()){
            InkReliefShader.background(g,camera);
            var roots=worldRegions();
            for(var r:roots){
                if(!r.isChild()&&!InkReliefMap.drawChart(g,camera,r))
                    InkFrontiers.island(g,camera,r,r.equals(preview));
                outline(g,r);
            }
            var occupied=new ArrayList<int[]>();
            // Leave a small locked island's outline legible when its name is wider than the island.
            for(var r:roots)if(!AtlasVisibility.regionVisible(r.id())){
                int x=sx(r.labelX()),y=sy(r.labelX(),r.labelZ());
                occupied.add(new int[]{x-9,y-9,x+9,y+9});
            }
            if(preview!=null)drawRegionName(g,preview,occupied);
            for(var r:roots)if(!r.equals(preview))drawRegionName(g,r,occupied);
            double x=minecraft.player.getX(),z=minecraft.player.getZ();
            if(visible(AtlasVisibility.Kind.MARKER,null,x,z))g.drawCenteredString(font,"◆",sx(x),sy(x,z),0xffefc083);
        }
        if(simulation())return;
        if(!waiting&&pins!=null){
            g.enableScissor(0,22,width,height-13);
            for(var p:pins.data.waypoints()){
                if(p.layer()!=layer()||!visible(AtlasVisibility.Kind.WAYPOINT,null,p.x(),p.z()))continue;
                int x=sx(p.x()),y=pinY(p);
                if(x< -7||x>width+7||y<22||y>=height+1)continue;
                if(!AtlasMapSymbols.marker(g,p.displayIcon(),x-7,y-14,14))
                    AtlasMapSymbols.marker(g,"pin",x-7,y-14,14);
                if(AtlasTracker.trackingPin(dim,p,true))g.fill(x-5,y,x+5,y+2,GOLD);
            }
            g.disableScissor();
        }
        var bar=toolbar();
        int edge=bar.right(),row=bar.lowerRow(),menuY=bar.menuTop();
        boolean compact=bar.compact();
        button(g,2,1,compact?29:32,"设置",this::openDisplaySettings);
        String title=(previewCamera==null?"":area==null?"预览 · ":"预览 · "+AtlasMapSession.previewSource()+" · ")+(area==null?"世界总览":area.name());
        if(bar.start()>50)g.drawString(font,font.plainSubstrByWidth(title,bar.start()-47),41,7,ink,darkCanvas);
        var tracked=AtlasTracker.target();
        if(area!=null && layer()==0 && tracked!=null && tracked.entrance()!=null && dim.equals(tracked.dimension())
                && area.contains(tracked.x(),tracked.z()) && visible(AtlasVisibility.Kind.MARKER,null,tracked.x(),tracked.z())){
            int x=sx(tracked.x()),y=sy(tracked.x(),tracked.z());
            if(x>=4 && x<width-4 && y>24 && y<height-17){
                g.drawCenteredString(font,"◆",x,y-4,0xff2c5c52);
            }
        }
        button(g,bar.start(),1,compact?29:37,"任务",()->{
            directory.dismiss();more=false;objectivesOpen=!objectivesOpen;objectiveScroll=0;preview=null;pin=null;place=null;
        });
        button(g,bar.regions(),1,bar.wrapped()?28:compact?29:38,compact?"区域":"区域 ▾",()->{objectivesOpen=false;more=false;directory.toggle(0);});
        int homeX=bar.overview(),homeWidth=compact?29:58;
        if(area!=null) button(g,homeX,row,homeWidth,compact?"总览":"世界总览",()->enter(null));
        else if(lastArea!=null && areas().contains(lastArea))
            button(g,homeX,row,homeWidth,compact?"返回":"返回区域",()->enter(lastArea));
        button(g,bar.more(),row,bar.wrapped()?29:compact?20:27,compact?"…":"···",()->{objectivesOpen=false;more=!more;});
        button(g,bar.close(),row,bar.wrapped()?28:compact?19:26,"×",this::onClose);
        if(objectivesOpen){
            g.pose().pushPose();
            g.pose().translate(0,0,25);
            try{objectives(g,edge,menuY);}finally{g.pose().popPose();}
            return;
        }
        boolean stacked=questNotifications && minecraft.getToasts().getToast(Toast.class,Toast.NO_TOKEN)!=null;
        int north=width-(stacked?186:24);
        int compassY=bar.wrapped()?16:38;
        g.drawCenteredString(font,"北",north,compassY-11,darkCanvas?ink:0xff263a33);
        g.drawCenteredString(font,"西",north-12,compassY,darkCanvas?ink:0xff263a33);
        g.drawCenteredString(font,"▲",north,compassY,0xff91604b);
        g.drawCenteredString(font,"东",north+12,compassY,darkCanvas?ink:0xff263a33);
        g.drawCenteredString(font,"南",north,compassY+11,darkCanvas?ink:0xff263a33);
        int blocks=PlayerMapLayout.scaleBlocks(camera.pixelsPerBlock());
        int right=width-7, bottom=height-21, left=right-(int)Math.round(blocks*camera.pixelsPerBlock());
        int scaleLeft=Math.min(left,right-font.width(blocks+" 格"))-4;
        g.fill(scaleLeft,bottom-15,right+3,bottom+3,0xd4233739);
        g.fill(left,bottom,right,bottom+1,AtlasMapChrome.TEXT);
        g.fill(left,bottom-3,left+1,bottom,AtlasMapChrome.TEXT);
        g.fill(right-1,bottom-3,right,bottom,AtlasMapChrome.TEXT);
        g.drawString(font,blocks+" 格",scaleLeft+4,bottom-12,AtlasMapChrome.TEXT,false);
        if(retry){
            String message=switch(base.state()){
                case UNPUBLISHED, FAILED -> base.detail();
                default -> base.sampleCount()==0?"当前没有可见地形":"区域地形绘制失败";
            };
            g.drawCenteredString(font,message,width/2,height/2-17,AtlasMapChrome.TEXT);
            button(g,width/2-36,height/2,72,"重新加载",()->{
                if(area!=null && AtlasVisibility.regionVisible(area.id()))AtlasMapSession.select(area);
            });
        }else if(area!=null){
            button(g,width-110,height-60,23,"−",()->zoomAround(width*.5,height*.5,1/1.22));
            button(g,width-85,height-60,23,"+",()->zoomAround(width*.5,height*.5,1.22));
            button(g,width-60,height-60,53,"归位",this::fitMap);
        }
        AtlasRegion focus=preview;
        boolean chooseArea=area==null&&focus!=null&&worldRoot(focus)!=null&&AtlasVisibility.regionVisible(focus.id());
        boolean unlocked=focus!=null&&AtlasVisibility.regionVisible(focus.id());
        boolean openModel=area!=null&&unlocked&&focus.isChild()&&canOpenModel(focus);
        String status=!AtlasAuthoring.known()?"等待地图权限…":area==null?
                (worldAreas().isEmpty()?"暂无可浏览区域":"点击区域查看探索进度"):
                retry?"可切换区域或返回世界总览":initial!=null?"正在绘制建筑与光影…":waiting?(base.sampleCount()==0?base.detail():"正在绘制地形…"):
                relief!=null?"点击区域 · 拖动平移 · 滚轮缩放 · 右键放路标":AtlasMapSession.baseMapStatus().detail();
        g.drawString(font,font.plainSubstrByWidth(status,width-8),4,height-11,ink,darkCanvas);
        if(focus!=null && draft==null && place==null && pin==null){
            int w=Math.min(156,width/2),h=chooseArea||openModel?61:40,y=Math.min(64,height-h-62);
            int x=sx(focus.labelX())>width/2?5:width-w-5;
            AtlasMapChrome.panel(g,x,y,w,h);
            g.fill(x+1,y+5,x+3,y+16,AtlasMapChrome.BRASS);
            g.drawString(font,font.plainSubstrByWidth(!unlocked&&AtlasServerContent.conceal(focus)?"未解锁":focus.name(),w-39),x+8,y+8,AtlasMapChrome.TEXT,false);
            var data=AtlasStorage.get(dim);
            String progress=unlocked?PlayerMapLayout.progress(PlayerMarkers.at(dim,layer()),focus,
                    p->AtlasVisibility.visible(AtlasVisibility.Kind.PLACE,p.region(),p.x(),p.z(),false,dim,layer()),data):(AtlasServerContent.conceal(focus)?"探索后显示区域名称":"尚未解锁");
            g.drawString(font,font.plainSubstrByWidth(progress,w-17),x+8,y+24,AtlasMapChrome.MUTED,false);
            if(preview!=null)button(g,x+w-22,y+3,20,"×",()->preview=null);
            if(chooseArea)button(g,x+4,y+37,w-8,focus.isChild()?"进入分区":"进入区域",AtlasMapChrome.Tone.PRIMARY,()->{
                var root=worldRoot(focus);
                if(root==null||!AtlasVisibility.regionVisible(focus.id()))return;
                enter(root);
                if(focus.isChild()){preview=focus;fitReliefOnReady=true;}
            });
            if(openModel)button(g,x+4,y+37,w-8,"进入局部 3D",AtlasMapChrome.Tone.PRIMARY,
                    ()->{if(AtlasVisibility.regionVisible(focus.id())&&RegionModelScreen.modelAvailable(focus))
                        minecraft.setScreen(new RegionModelScreen(this,focus,true));});
            actions.add(new Action(x,y,w,h,()->{}));
        }
        place=PlayerMarkers.current(place);
        if(place!=null && (!place.interactive()||!visible(AtlasVisibility.Kind.PLACE,place.region(),place.x(),place.z())
                || place.layer()!=layer()||!dim.equals(place.dimension()))) place=null;
        if(pin!=null && !visible(AtlasVisibility.Kind.WAYPOINT,null,pin.x(),pin.z()))pin=null;
        if(pin!=pendingDelete||!own)pendingDelete=null;
        if(draft==null && (place!=null || pin!=null)){
            int beneath=actions.size();
            g.pose().pushPose();
            g.pose().translate(0,0,20);
            try{card(g);}finally{g.pose().popPose();}
            // Buttons and the panel shield must get clicks before anything painted behind them.
            Collections.rotate(actions,actions.size()-beneath);
        }
        if(more){
            actions.clear();
            AtlasMapChrome.panel(g,edge-85,menuY-2,83,tracked==null?44:64);
            button(g,edge-82,menuY-1,77,"定位玩家",this::locatePlayer);
            if(tracked!=null)button(g,edge-82,menuY+39,77,"取消追踪",()->{AtlasTracker.clear();more=false;});
            button(g,edge-82,menuY+19,77,"恢复私人路标",()->{
                more=false;
                try{if(pins!=null && pins.data.restoreDeletedWaypoint())savePins();else notifyPlayer("没有可恢复的路标");}
                catch(IllegalStateException ex){notifyPlayer(ex.getMessage());}
            });
        }
        if(draft!=null){
            actions.clear();
            if(visible(AtlasVisibility.Kind.WAYPOINT,null,draft.x,draft.z)){
                g.pose().pushPose();
                g.pose().translate(0,0,20);
                try{drawDraft(g,mx,my,delta);}finally{g.pose().popPose();}
            }else draft=null;
        }
        if(directory.open()){
            directoryRows=area==null?worldAreas():mapRegions().stream().filter(this::showRegion).toList();
            if(directoryRows.isEmpty()){directory.dismiss();return;}
            int panelWidth=Math.min(168,edge-10);
            directory.position(edge-panelWidth-6,menuY,panelWidth,height-menuY-24,false,directoryRows.size());
            directory.draw(g,font,mx,my,i->{
                var region=directoryRows.get(i);
                return new AtlasFloorMenu.Row(!AtlasVisibility.regionVisible(region.id())&&AtlasServerContent.conceal(region)?"未知区域":region.name(),AtlasVisibility.regionVisible(region.id())?
                        region.isChild()?"子区域":"大区域":"未解锁",region.equals(preview));
            });
        }
    }
    private boolean canOpenModel(AtlasRegion region){
        if(!region.dimension().equals(minecraft.level.dimension().location()))return false;
        long now=net.minecraft.Util.getMillis();
        if(now>=modelCheckUntil||!checkedModel.equals(region.id())){
            checkedModel=region.id();
            modelReady=RegionModelScreen.modelAvailable(region);
            modelCheckUntil=now+750;
        }
        return modelReady;
    }
    private void drawInkRelief(GuiGraphics g,float darkness){
        InkReliefShader.background(g,camera);
        relief.draw(g,darkness,preview,null,1);
        g.enableScissor(0,22,width,height-13);
        var regions=mapRegions();
        for(var r:regions){
            if(!showRegion(r))continue;
            boolean unlocked=AtlasVisibility.regionVisible(r.id());
            if(!unlocked&&!r.childLocksContent()||unlocked&&(!relief.overview().dynamicLight()
                    ||relief.overview().zones().code(r)<0))outline(g,r);
        }
        var occupied=new ArrayList<int[]>();
        preparePlayerPlaces(occupied);
        if(preview!=null&&preview.isChild())drawRegionName(g,preview,occupied);
        for(var subregion:regions)if(!subregion.equals(preview)&&showRegion(subregion))drawRegionName(g,subregion,occupied);
        renderPlaces(g,occupied);
        for(var marker:AtlasStorage.get(dim).waypoints()){
            if(marker.layer()==layer()&&visible(AtlasVisibility.Kind.WAYPOINT,null,marker.x(),marker.z()))
                drawMarker(g,marker.displayIcon(),sx(marker.x()),pinY(marker));
        }
        double x=minecraft.player.getX(),z=minecraft.player.getZ();
        if(visible(AtlasVisibility.Kind.MARKER,null,x,z))
            AtlasMapSymbols.player(g,sx(x),playerScreenY(),AtlasHud.heading(minecraft.player.getYRot())-180,minecraft.player.getSkinTextureLocation());
        g.disableScissor();
    }

    private int playerScreenY(){
        var player=minecraft.player;
        return relief==null ? sy(player.getX(),player.getZ()) : relief.worldY(player.getZ(),player.getY());
    }
    @Override protected void preparePlayerPlaces(List<int[]> occupied){
        if(revealing()||camera==null)return;
        mapIcons.clear();
        int px=sx(minecraft.player.getX()),py=playerScreenY();
        occupied.add(new int[]{px-15,py-15,px+16,py+16});
        reservePins(AtlasStorage.get(dim).waypoints(),occupied);
        if(pins!=null)reservePins(pins.data.waypoints(),occupied);
        if(draft!=null){
            int x=sx(draft.x),y=draftY();
            occupied.add(new int[]{x-8,y-15,x+8,y+1});
        }
        for(var poi:mapPlaces(dim,layer())){
            int x=sx(poi.x());
            if(x< -7||x>width+7)continue;
            int y=markerY(poi);
            if(y<21||y>height+1||!visible(AtlasVisibility.Kind.PLACE,poi.region(),poi.x(),poi.z()))continue;
            // The bottom centre is the world anchor. Only text may move to avoid collisions.
            mapIcons.add(new MapIcon(poi,x,y));
            occupied.add(new int[]{x-8,y-15,x+8,y+1});
        }
    }
    private void reservePins(Iterable<AtlasWaypoint> points,List<int[]> occupied){
        for(var p:points){
            if(p.layer()!=layer()||!visible(AtlasVisibility.Kind.WAYPOINT,null,p.x(),p.z()))continue;
            int x=sx(p.x()),y=pinY(p);
            if(x< -7||x>width+7||y<21||y>height+1)continue;
            occupied.add(new int[]{x-8,y-15,x+8,y+1});
        }
    }
    @Override protected void renderPlaces(GuiGraphics g,List<int[]> occupied){
        if(revealing()||camera==null){super.renderPlaces(g,occupied);return;}
        for(var icon:mapIcons){
            drawMarker(g,icon.poi.icon(),icon.x,icon.y);
            if((relief!=null&&camera.pixelsPerBlock()<1.5)||!icon.poi.alwaysLabel()||icon.poi.equals(place))continue;
            String text=font.plainSubstrByWidth(icon.poi.name(),92);
            int half=font.width(text)/2+2,top=icon.y+2;
            if(icon.x-half<0||icon.x+half>width||top+10>height-14)continue;
            boolean free=true;
            for(var box:occupied)if(icon.x-half<box[2]&&icon.x+half>box[0]&&top<box[3]&&top+10>box[1]){free=false;break;}
            if(free){
                if(relief==null){
                    occupied.add(new int[]{icon.x-half,top,icon.x+half,top+10});
                    g.drawString(font,text,icon.x-font.width(text)/2,top,markerNameColor(icon.poi,INK),false);
                    continue;
                }
                occupied.add(new int[]{icon.x-half,top,icon.x+half,top+10});
                if(icon.poi.isNpc()){
                    int tx=icon.x-font.width(text)/2;
                    g.drawString(font,text,tx-1,top,0xee132528,false);
                    g.drawString(font,text,tx+1,top,0xee132528,false);
                    g.drawString(font,text,tx,top-1,0xee132528,false);
                    g.drawString(font,text,tx,top+1,0xee132528,false);
                    g.drawString(font,text,tx,top,markerNameColor(icon.poi,0xfff6e9cd),false);
                }else g.drawCenteredString(font,text,icon.x,top,markerNameColor(icon.poi,0xfff6e9cd));
            }
        }
    }
    private static void drawMarker(GuiGraphics g,String icon,int x,int y){
        if(!AtlasMapSymbols.marker(g,icon,x-7,y-14,14))
            g.blit(AtlasScreen.iconTexture(icon),x-7,y-14,14,14,0f,0f,32,32,32,32);
    }
    private void drawRegionName(GuiGraphics g,AtlasRegion region,List<int[]> occupied){
        boolean locked=!AtlasVisibility.regionVisible(region.id());
        String suffix=locked?" · 未解锁":"";
        String label=locked&&AtlasServerContent.conceal(region)?"未解锁":font.plainSubstrByWidth(shortRegionLabel(region),Math.min(116,width/3)-font.width(suffix))+suffix;
        int w=font.width(label)+8;
        if(relief!=null&&region.isChild()&&!region.equals(preview)){
            if(camera.pixelsPerBlock()<.12)return;
            var bounds=region.bounds();
            if(!PlayerMapLayout.fitsRegion(bounds[2]-bounds[0],bounds[3]-bounds[1],camera.pixelsPerBlock(),w))return;
        }
        int ax=sx(region.labelX()),ay=sy(region.labelX(),region.labelZ());
        var pos=PlayerMapLayout.regionLabel(width,height,ax,ay,w,occupied,
                relief==null||locked?null:(tx,ty)->{
                    var sample=relief.surfacePoint(tx,ty);
                    return sample!=null&&region.contains(sample[0],sample[1]);
                });
        if(pos==null)return;
        int x=pos.x(),y=pos.y();
        int left=x-w/2,right=x+w/2;
        int accent=locked?0xffb0bed9:region.equals(preview)||!region.isChild()?0xffffd78a:0xffa9e9d6;
        int dx=Math.max(left-1,Math.min(right+1,ax))-ax;
        int dy=Math.max(y-2,Math.min(y+10,ay))-ay;
        if(dx*dx+dy*dy>=100){
            var pose=g.pose();pose.pushPose();
            pose.translate(ax,ay,0);
            pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy,dx)));
            g.fill(0,0,(int)Math.ceil(Math.hypot(dx,dy)),1,accent&0x99ffffff);
            pose.popPose();
            g.fill(ax-1,ay-1,ax+1,ay+1,accent);
        }
        g.fill(left-1,y-2,right+1,y+10,region.equals(preview)?0xdc102329:0xb4102329);
        g.fill(left-1,y-2,left,y+10,accent);
        g.fill(right,y-2,right+1,y+10,accent);
        g.drawString(font,label,x-font.width(label)/2,y,accent,false);
        labels.add(new Action(left-1,y-2,right-left+2,12,()->preview=region));
    }
    private void outline(GuiGraphics g,AtlasRegion region){
        var points=region.outline();
        boolean locked=!AtlasVisibility.regionVisible(region.id()),selected=region.equals(preview);
        for(int i=0;i<points.size();i++){
            var a=points.get(i);var b=points.get((i+1)%points.size());
            if(!locked){
                line(g,a,b,selected?0xffffdb94:region.isChild()?0xff9fd8c5:0xffddbd82,selected?2:1);
                continue;
            }
            int x=sx(a[0]),y=sy(a[0],a[1]),dx=sx(b[0])-x,dy=sy(b[0],b[1])-y;
            var pose=g.pose();pose.pushPose();pose.translate(x,y,0);
            pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy,dx)));
            int len=(int)Math.ceil(Math.hypot(dx,dy));
            int stride=Math.max(7,len/120);
            for(int d=0;d<len;d+=stride)g.fill(d,0,Math.min(len,d+stride/2),1,selected?0xffffd78a:0xb2a0b7d7);
            pose.popPose();
        }
    }
    private void fitMap(){
        if(relief!=null){camera=relief.fit();return;}
        if(area==null){camera=worldView();return;}
        double[] b=area.bounds();
        double zoom=Math.min((width-36)/Math.max(1,b[2]-b[0]),(height-60)/Math.max(1,b[3]-b[1]));
        camera=new MapViewport(width,height,(b[0]+b[2])/2,(b[1]+b[3])/2,Math.max(.001,Math.min(4,zoom)));
        fitReliefOnReady=previewCamera==null;
    }
    private void line(GuiGraphics g,double[] a,double[] b,int color,int thick){
        int x=sx(a[0]),y=sy(a[0],a[1]),dx=sx(b[0])-x,dy=sy(b[0],b[1])-y;
        var pose=g.pose();
        pose.pushPose();pose.translate(x,y,0);
        pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy,dx)));
        g.fill(0,0,(int)Math.ceil(Math.hypot(dx,dy)),thick,color);
        pose.popPose();
    }
    private List<AtlasRegion> mapRegions(){
        return area==null?worldRegions():AtlasContent.get().descendantsOf(area.id()).stream()
                .filter(subregion->subregion.dimension().equals(dim)&&subregion.layer()==layer()).toList();
    }
    private boolean showRegion(AtlasRegion region){
        return AtlasVisibility.regionVisible(region.id())||region.showOutlineWhenLocked();
    }
    static AtlasRegion deepestRegion(List<AtlasRegion> regions,double x,double z){
        return regions.stream().filter(region->region.contains(x,z))
                .min(Comparator.comparing((AtlasRegion region)->!region.isChild()).thenComparingDouble(AtlasRegion::area)).orElse(null);
    }
    private int sx(double x){return (int)Math.round(camera.screenX(x));}
    private int pinY(AtlasWaypoint p){return relief==null?sy(p.x(),p.z()):relief.pinY(p.x(),p.z(),p.mapY());}
    private int draftY(){return relief==null?sy(draft.x,draft.z):relief.pinY(draft.x,draft.z,draft.mapY);}
    private int markerY(AtlasPlace p){return relief==null?sy(p.x(),p.z()):relief.markerY(p);}
    private int sy(double x,double z){return relief!=null?relief.y(x,z):(int)Math.round(camera.screenY(z));}
    private void button(GuiGraphics g,int x,int y,int w,String label,Runnable action){
        button(g,x,y,w,label,AtlasMapChrome.Tone.NORMAL,action);
    }
    private void button(GuiGraphics g,int x,int y,int w,String label,AtlasMapChrome.Tone tone,Runnable action){
        var hit=new Action(x,y,w,20,action);
        AtlasMapChrome.chip(g,font,Component.literal(label),x+1,y+1,w-2,18,true,
                hit.hit(cursorX,cursorY),false,tone);
        actions.add(hit);
    }
    private PlayerMapLayout.Toolbar toolbar(){
        return PlayerMapLayout.toolbar(width,questNotifications,!minecraft.hasSingleplayerServer());
    }
    private void card(GuiGraphics g){
        double wx=place!=null?place.x():pin.x(),wz=place!=null?place.z():pin.z();
        int w=Math.min(154,width/2-13), ax=sx(wx), ay=place==null?pinY(pin):markerY(place);
        if(place!=null)for(var icon:mapIcons)if(icon.poi.key().equals(place.key())){
            ax=icon.x;ay=icon.y;break;
        }
        String name=place!=null?place.name():pin.name(), desc=place!=null?place.description():pin.description();
        var row=PlayerMarkers.objective(place,AtlasTracker.trackedGroup(place));
        if(row!=null&&!row.detail().isBlank())desc=row.detail()+(desc.isBlank()?"":"\n"+desc);
        var lines=font.getSplitter().splitLines(desc,w-12,Style.EMPTY);
        int extra=markerCount>1?12:0;
        int shown=Math.min(4,lines.size()), h=73+shown*10+extra;
        var pos=PlayerMapLayout.card(width,height,w,h,ax,ay,sx(minecraft.player.getX()),playerScreenY(),
                toolbar().menuTop(),questNotifications?162:0);
        int x=pos.x(),y=pos.y();
        if(ax>=6&&ax<=width-6&&ay>=35&&ay<=height-14&&!waiting){
            drawMarker(g,place==null?pin.displayIcon():place.icon(),ax,ay);
            g.fill(ax-4,ay,ax+4,ay+1,GOLD);
        }
        AtlasMapChrome.panel(g,x,y,w,h);
        AtlasMapChrome.rule(g,x+5,x+w-5,y+20);
        g.drawString(font,font.plainSubstrByWidth(name,w-22),x+4,y+5,PlayerMarkers.color(place,GOLD),false);
        String context=pin==null?place.category():own?"私人路标":"本机路标";
        var owner=place==null?null:AtlasContent.get().regionById(place.region());
        String detail=place!=null&&!place.tags().isBlank()?place.tags():owner!=null?shortRegionLabel(owner):area==null?"世界总览":area.name();
        if(place!=null&&place.isNpc()&&!PlayerMarkers.stage(place).isBlank()){
            context=row==null?PlayerMarkers.stage(place):row.stage();
            String title=row==null?PlayerMarkers.questTitle(place):row.title();
            detail=!title.isBlank()?title:owner!=null?shortRegionLabel(owner):area==null?"世界总览":area.name();
        }
        String coord=place!=null?place.coordinates():"X "+(int)Math.floor(wx)+(pin.mapY()==null?"":"  Y≈"+Math.round(pin.mapY()))+"  Z "+(int)Math.floor(wz);
        if(markerCount>1)g.drawString(font,"同位置 "+markerCount+" 项 · 再点切换",x+5,y+48,GOLD,false);
        g.drawString(font,font.plainSubstrByWidth(context+" · "+detail,w-10),x+5,y+24,AtlasMapChrome.MUTED,false);
        g.drawString(font,font.plainSubstrByWidth(coord,w-10),x+5,y+36,AtlasMapChrome.JADE,false);
        for(int i=0;i<shown;i++){
            String line=lines.get(i).getString();
            if(i==shown-1 && shown<lines.size())line=font.plainSubstrByWidth(line,w-12-font.width("…"))+"…";
            g.drawString(font,line,x+6,y+48+extra+i*10,AtlasMapChrome.TEXT,false);
        }
        if(row!=null&&shown<lines.size()&&cursorX>=x&&cursorX<x+w&&cursorY>=y+22&&cursorY<y+h-22)
            g.renderTooltip(font,font.split(Component.literal(desc),Math.max(100,Math.min(260,width-40))),cursorX,cursorY);
        int actionY=y+h-22;
        button(g,x+w-21,y,21,"×",()->{place=null;pin=null;});
        if(pin!=null){
            boolean tracking=AtlasTracker.trackingPin(dim,pin,own);
            if(own&&pendingDelete==pin){
                button(g,x+3,actionY,w/2-3,"取消",()->pendingDelete=null);
                button(g,x+w/2,actionY,w-w/2-3,"确认删除",AtlasMapChrome.Tone.DANGER,()->{
                    if(pins.data.removeWaypoint(pin)){
                        if(AtlasTracker.trackingPin(dim,pin,true))AtlasTracker.clear();
                        savePins();
                    }
                    pendingDelete=null;pin=null;
                });
            }else{
                int trackWidth=own?w-90:w-6;
                button(g,x+3,actionY,trackWidth,tracking?"取消追踪":"追踪路标",AtlasMapChrome.Tone.PRIMARY,()->{
                    if(AtlasTracker.trackingPin(dim,pin,own))AtlasTracker.clear();
                    else AtlasTracker.trackPin(dim,pin,own);
                });
                if(own){
                    button(g,x+w-87,actionY,42,"编辑",()->edit(pin,pin.x(),pin.z(),pin.mapY()));
                    button(g,x+w-45,actionY,42,"删除",AtlasMapChrome.Tone.DANGER,()->pendingDelete=pin);
                }
            }
        }
        else {
            var entrance=PlayerAtlasDetails.Registry.get().entrance(place);
            boolean allowed=PlayerMarkers.canTravel(place);
            int tw=allowed?w-62:w-6;
            if(allowed){
                var destination=place;
                button(g,x+w-57,actionY,54,"传送",AtlasMapChrome.Tone.PRIMARY,()->teleportMarker(destination,false));
            }
            if(entrance.isPresent()) button(g,x+3,actionY,tw,"追踪入口",AtlasMapChrome.Tone.PRIMARY,()->AtlasTracker.set(entrance.get()));
            else button(g,x+3,actionY,tw,AtlasTracker.tracking(place)?"取消追踪":!PlayerMarkers.group(place).isBlank()&&!PlayerMarkers.stage(place).equals("已完成")?"追踪任务":place.isNpc()?"追踪 NPC 标记":"追踪地点",AtlasMapChrome.Tone.PRIMARY,()->{
                if(AtlasTracker.tracking(place)){AtlasTracker.clear();watching="";}
                else{AtlasTracker.trackPlace(place);watching=place.key();}
            });
        }
        actions.add(new Action(x,y,w,h,()->{}));
    }
    private void savePins(){
        try{pins.save();}catch(IOException ex){notifyPlayer("路标保存失败："+ex.getMessage());}
    }
    private void edit(AtlasWaypoint old,double x,double z,Double mapY){
        if(pins==null)return;
        actions.clear();preview=null;more=false;pendingDelete=null;
        draft=new PinDraft(old,x,z,mapY,
                pinField("名称",old==null?"我的路标":old.name(),Math.max(96,old==null?0:old.name().length())),
                pinField("备注",old==null?"":old.description(),Math.max(180,old==null?0:old.description().length())));
        draft.focus(draft.name);
        draft.name.setHighlightPos(0);
    }
    private EditBox pinField(String label,String value,int limit){
        var field=new EditBox(font,0,0,100,16,Component.literal(label));
        field.setMaxLength(limit);
        field.setValue(value);
        field.setBordered(false);
        field.setTextColor(AtlasMapChrome.TEXT);
        return field;
    }
    private void drawPinField(GuiGraphics g,EditBox field,int x,int y,int w,int mx,int my,float delta){
        field.setX(x);field.setY(y);field.setWidth(w);
        AtlasMapChrome.field(g,field);
        g.pose().pushPose();
        g.pose().translate(0,(field.getHeight()-8)/2,0);
        field.render(g,mx,my,delta);
        g.pose().popPose();
    }
    private void drawDraft(GuiGraphics g,int mx,int my,float delta){
        int w=Math.min(165,width/2-13),h=127;
        var pos=PlayerMapLayout.card(width,height,w,h,sx(draft.x),draftY(),sx(minecraft.player.getX()),playerScreenY());
        int x=pos.x(),y=pos.y();
        AtlasMapSymbols.marker(g,draft.icon,sx(draft.x)-7,draftY()-14,14);
        AtlasMapChrome.panel(g,x,y,w,h);
        g.drawString(font,draft.original==null?"添加私人路标":"编辑私人路标",x+7,y+6,GOLD,false);
        String coords=(int)Math.floor(draft.x)+", "+(int)Math.floor(draft.z);
        if(font.width(coords)<=w-80)g.drawString(font,coords,x+w-7-font.width(coords),y+6,AtlasMapChrome.MUTED,false);
        AtlasMapChrome.rule(g,x+6,x+w-6,y+18);
        g.drawString(font,"名称",x+7,y+24,AtlasMapChrome.MUTED,false);
        g.drawString(font,"备注",x+7,y+55,AtlasMapChrome.MUTED,false);
        drawPinField(g,draft.name,x+9,y+36,w-18,mx,my,delta);
        drawPinField(g,draft.note,x+9,y+67,w-18,mx,my,delta);
        for(int i=0;i<ICONS.size();i++){
            String icon=ICONS.get(i);
            int ix=x+6+i*23;
            var action=new Action(ix,y+87,21,17,()->draft.icon=icon);
            AtlasMapChrome.chip(g,font,Component.empty(),ix,y+87,21,17,true,action.hit(mx,my),icon.equals(draft.icon),AtlasMapChrome.Tone.NORMAL);
            AtlasMapSymbols.marker(g,icon,ix+4,y+88,13);
            actions.add(action);
        }
        button(g,x+3,y+105,w/2-3,"取消",()->draft=null);
        button(g,x+w/2,y+105,w/2-3,"保存路标",AtlasMapChrome.Tone.PRIMARY,this::commitDraft);
    }
    private void commitDraft(){
        if(!visible(AtlasVisibility.Kind.WAYPOINT,null,draft.x,draft.z)){draft=null;return;}
        String name=draft.name.getValue().trim();
        var original=draft.original;
        pin=new AtlasWaypoint(name.isEmpty()?"我的路标":name,original==null?WaypointType.CUSTOM.name():original.type(),
                layer(),draft.x,draft.z,draft.icon,draft.note.getValue().trim(),draft.mapY);
        if(original==null)pins.data.addWaypoint(pin);
        else{
            pins.data.replaceWaypoint(original,pin);
            if(AtlasTracker.trackingPin(dim,original,true))AtlasTracker.trackPin(dim,pin,true);
        }
        own=true;markerCount=1;place=null;draft=null;savePins();
    }
    @Override public boolean charTyped(char ch,int mods){
        return draft!=null && draft.focused().charTyped(ch,mods);
    }
    private void pick(double mx,double my){
        if(!AtlasAuthoring.known())return;
        var hits=new MarkerHits(mx,my);
        int size=relief==null?16:14;
        if(area!=null&&!waiting){
            for(var icon:mapIcons)if(icon.poi.interactive())
                hits.add(icon.poi,null,false,icon.x,icon.y,14);
            for(var p:AtlasStorage.get(dim).waypoints())
                if(p.layer()==layer()&&visible(AtlasVisibility.Kind.WAYPOINT,null,p.x(),p.z()))
                    hits.add(null,p,false,sx(p.x()),pinY(p),size);
        }
        if(pins!=null)for(var p:pins.data.waypoints())
            if(p.layer()==layer()&&visible(AtlasVisibility.Kind.WAYPOINT,null,p.x(),p.z()))
                hits.add(null,p,true,sx(p.x()),pinY(p),14);
        var hit=hits.choose(place,pin,own);
        markerCount=hits.size();place=null;pin=null;
        if(hit!=null){place=hit.place();pin=hit.pin();own=hit.own();preview=null;return;}
        for(var label:labels)if(label.hit(mx,my)){label.run.run();return;}
        var point=worldPoint(mx,my);
        if(point==null){preview=null;return;}
        preview=deepestRegion(mapRegions().stream().filter(this::showRegion).toList(),point[0],point[1]);
        if(preview==null&&area!=null&&area.contains(point[0],point[1]))preview=area;
    }
    private double[] worldPoint(double x,double y){
        return relief!=null?relief.surfacePoint(x,y):new double[]{camera.worldX(x),camera.worldZ(y)};
    }
    @Override public boolean mouseClicked(double x,double y,int b){
        if(growing!=null){finishGrowth();return true;}
        if(revealing())return super.mouseClicked(x,y,b);
        if(objectivesOpen){
            if(b==0)for(var hit:actions)if(hit.hit(x,y)){
                hit.run.run();
                return true;
            }
            objectivesOpen=false;return true;
        }
        if(directory.open()){
            int index=directory.indexAt(x,y);
            directory.dismiss();
            if(b==0&&index>=0&&index<directoryRows.size()){
                preview=directoryRows.get(index);
                place=null;pin=null;
            }
            return true;
        }
        if(b==1&&waiting)return true;
        if(b==1&&draft==null&&!more&&y>=22&&y<height-13&&actions.stream().noneMatch(a->a.hit(x,y))){
            var point=worldPoint(x,y);
            if(point!=null&&(area!=null||containing(point[0],point[1])!=null)
                    &&visible(AtlasVisibility.Kind.WAYPOINT,null,point[0],point[1]))edit(null,point[0],point[1],relief==null?null:relief.pinAltitude(point[1],y));
            return true;
        }
        if(b!=0)return false;
        if(draft!=null){
            for(var field:List.of(draft.name,draft.note))if(field.isMouseOver(x,y)){
                draft.focus(field);field.mouseClicked(x,y,b);return true;
            }
        }
        for(var a:actions)if(a.hit(x,y)){a.run.run();actions.clear();return true;}
        if(more){more=false;return true;}
        if(draft!=null)return true;
        pressed=y>=22 && y<height-13; dragged=false;downX=x;downY=y;return true;
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){
        if(pressed && b==0){
            if(!dragged){if(Math.hypot(x-downX,y-downY)<3)return true;dx=x-downX;dy=y-downY;dragged=true;}
            fitReliefOnReady=false;
            camera=new MapViewport(width,height,camera.centerX()-dx/camera.pixelsPerBlock(),
                    camera.centerZ()-dy/(relief==null&&!waiting?1:InkReliefRaster.DEPTH)/camera.pixelsPerBlock(),camera.pixelsPerBlock());
        }
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int b){
        if(!waiting&&!simulation()&&b==0 && pressed && !dragged && Math.hypot(x-downX,y-downY)<3 && y>=22 && y<height-13)pick(x,y);
        pressed=false;return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double delta){
        if(growing!=null){finishGrowth();return true;}
        if(revealing())return super.mouseScrolled(x,y,delta);
        if(objectivesOpen){objectiveScroll-=(int)Math.signum(delta);return true;}
        if(directory.open()){directory.scroll(delta);return true;}
        if(draft!=null || more)return true;
        zoomAround(x,y,Math.pow(1.18,delta));
        return true;
    }
    private void zoomAround(double x,double y,double factor){
        fitReliefOnReady=false;
        double scale=Math.max(.001,Math.min(8,camera.pixelsPerBlock()*factor));
        double ratio=1/camera.pixelsPerBlock()-1/scale;
        camera=new MapViewport(width,height,camera.centerX()+(x-width*.5)*ratio,
                camera.centerZ()+(y-height*.5)*ratio/(relief==null&&!waiting?1:InkReliefRaster.DEPTH),scale);
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(growing!=null){if(key==256||key==32||key==257||key==335)finishGrowth();return true;}
        if(revealing())return super.keyPressed(key,scan,mods);
        if(key==256&&objectivesOpen){objectivesOpen=false;return true;}
        if(key==256&&directory.dismiss())return true;
        if(draft!=null){
            if(key==256)draft=null;
            else if(key==258)draft.focus(draft.focused()==draft.name?draft.note:draft.name);
            else if(key==257 || key==335)commitDraft();
            else draft.focused().keyPressed(key,scan,mods);
            return true;
        }
        if(key==256 && more){more=false;return true;}
        if(key==256 && pendingDelete!=null){pendingDelete=null;return true;}
        if(key==256 && (place!=null || pin!=null)){place=null;pin=null;return true;}
        if(key==256 && preview!=null){preview=null;return true;}
        if(key==256 || AtlasKeys.OPEN.matches(key,scan)){onClose();return true;}
        return false;
    }
}
