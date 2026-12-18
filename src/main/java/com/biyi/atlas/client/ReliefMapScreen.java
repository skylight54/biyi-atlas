package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import java.util.ArrayList;
import java.util.List;

/** Optional orthographic surface map. The parent owns the original ink-map viewport. */
final class ReliefMapScreen extends Screen {
    private final Screen parent;
    private final String owner;
    private final AtlasViewSwitcher views;
    private ReliefSurface surface;
    private int stamp;
    private int angle=1;
    private static final java.util.LinkedHashMap<Integer,ReliefSurface> cache=new java.util.LinkedHashMap<>(4,.75f,true);
    private static int cachedRevision;
    static void clearCache(){cache.values().forEach(ReliefSurface::close);cache.clear();}

    private long lastDoorTick=Long.MIN_VALUE;
    private double panX,panY,zoom=1;
    private final List<Door> doors=new ArrayList<>();
    private final AtlasDetailsCard detailsCard=new AtlasDetailsCard();
    private AtlasMapChrome.Control closeDetailsButton;
    private Door selected;
    private boolean dragged;
    private double downX,downY;
    private record Door(String region,BlockPos pos,String floor,String name,String description){}

    ReliefMapScreen(Screen parent,AtlasRegion area){this(parent,area,null);}
    ReliefMapScreen(Screen parent,AtlasRegion area,AtlasViewSwitcher views){
        super(Component.literal("立体地图"));
        this.parent=parent;this.views=views;
        owner=area.id();
    }
    @Override protected void init(){
        addRenderableWidget(new AtlasMapChrome.Control(width-167,4,42,18,"刷新",ReliefMapScreen::clearCache));
        addRenderableWidget(new AtlasMapChrome.Control(width-121,4,42,18,"转向",()->angle=angle==1?0:angle==0?-1:1));
        if(views==null)addRenderableWidget(new AtlasMapChrome.Control(width-60,4,54,18,"水墨图",this::onClose));
        closeDetailsButton=addRenderableWidget(new AtlasMapChrome.Control(width-26,30,18,18,"×",()->select(null)));
        closeDetailsButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("收起入口详情")));
        closeDetailsButton.visible=false;
    }
    private double scale(){return zoom*Math.min((width-16.0)/surface.width,(height-43.0)/surface.height);}
    private double left(){return (width-surface.width*scale())/2+panX;}
    private double top(){return (height+8-surface.height*scale())/2+panY;}
    private int sx(double x,double z){return (int)Math.round(left()+surface.px(x,z)*scale());}
    private int sy(double x,double y,double z){return (int)Math.round(top()+surface.py(x,y,z)*scale());}
    private int dx(Door d){return sx(d.pos.getX()+.5,d.pos.getZ()+.5);}
    private int dy(Door d){return sy(d.pos.getX()+.5,d.pos.getY()+1,d.pos.getZ()+.5);}

    private void updateDoors(AtlasRegion area){
        doors.clear();
        var places=PlayerMarkers.at(area.dimension(),0);
        for(var r:AtlasReadView.regions(MapAudience.PLAYER,area.dimension(),0)){
            if(!r.id().equals(owner)&&!r.parent().equals(owner))continue;
            for(var pos:AtlasServerContent.entrances(r)){
                double x=pos.getX()+.5,z=pos.getZ()+.5;
                if(!surface.visible(x,z))continue;
                var floor=AtlasServerContent.localFloors(r).stream().filter(f->pos.getY()>=f.minY()&&pos.getY()<=f.maxY())
                        .map(AtlasRegion.LocalFloor::name).findFirst().orElse("");
                // A named POI at this entrance can supply authored details without guessing a nearby building.
                var poi=places.stream().filter(p->p.region().equals(r.id()) && p.interactive() &&
                        Math.floor(p.x())==pos.getX()&&Math.floor(p.z())==pos.getZ()).findFirst();
                doors.add(new Door(r.name(),pos,floor,poi.map(AtlasPlace::name).orElse("建筑入口"),
                        poi.map(AtlasPlace::description).orElse("")));
            }
            for(var place:places){
                if(!place.interactive() || !r.id().equals(place.region()) || !surface.visible(place.x(),place.z()))continue;
                int y=surface.topAt(place.x(),place.z());
                if(y==Integer.MIN_VALUE)continue;
                var pos=BlockPos.containing(place.x(),y,place.z());
                if(doors.stream().noneMatch(d->d.pos.getX()==pos.getX() && d.pos.getZ()==pos.getZ()))
                    doors.add(new Door(r.name(),pos,"",place.name(),place.description()));
            }
        }
        if(!doors.contains(selected))select(null);
    }
    private void select(Door door){
        if(!java.util.Objects.equals(selected,door))detailsCard.reset();
        selected=door;
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        AtlasMapChrome.backdrop(g,width,height);
        var area=AtlasMapSession.active();
        boolean available=minecraft.level!=null && area!=null && area.id().equals(owner) &&
                area.dimension().equals(minecraft.level.dimension().location()) && AtlasAuthoring.known() && AtlasVisibility.regionVisible(owner);
        if(available){
            var terrain=AtlasMapSession.terrain();
            int revision=AtlasContent.get().contentRevision();
            for(var region:AtlasContent.get().regionsAt(area.dimension(),0))
                revision=31*revision+(AtlasVisibility.regionVisible(region.id())?1:0);
            if(surface==null || surface.area!=area || surface.survey!=terrain || stamp!=revision || surface.angle!=angle || !cache.containsValue(surface)){
                if(cachedRevision!=revision || cache.values().stream().anyMatch(s->s.area!=area || s.survey!=terrain))clearCache();
                cachedRevision=revision;
                surface=cache.computeIfAbsent(angle,key->new ReliefSurface(area,terrain,key));
                if(cache.size()>2){var it=cache.values().iterator();it.next().close();it.remove();}
                stamp=revision;
                doors.clear();select(null);lastDoorTick=Long.MIN_VALUE;
            }
            surface.advance();
            if(surface.texture!=null){
                g.enableScissor(0,24,width,height-15);
                int w=(int)Math.round(surface.width*scale()),h=(int)Math.round(surface.height*scale());
                com.mojang.blaze3d.systems.RenderSystem.enableBlend();
                com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
                float daylight=minecraft.level.dimensionType().hasSkyLight()?minecraft.level.getSkyDarken(dt):1f;
                g.setColor(.40f+.60f*daylight,.48f+.52f*daylight,.62f+.38f*daylight,1);
                g.blit(surface.texture,(int)Math.round(left()),(int)Math.round(top()),w,h,0,0,surface.width,surface.height,surface.width,surface.height);
                g.setColor(1,1,1,1);
                long tick=minecraft.level.getGameTime();
                if(tick!=lastDoorTick){updateDoors(area);lastDoorTick=tick;}
                for(var door:doors){
                    int x=dx(door), y=dy(door);
                    g.fill(x-4,y-8,x+5,y+1,0xff203835);
                    g.fill(x-2,y-6,x+3,y,door.equals(selected)?0xffffd482:0xfff4e6c0);
                    g.fill(x-1,y-3,x+2,y,0xff455d50);
                }
                var tracked=AtlasTracker.target();
                if(tracked!=null && tracked.entrance()!=null && area.dimension().equals(tracked.dimension()) &&
                        surface.visible(tracked.x(),tracked.z())){
                    var entrance=tracked.entrance().position();
                    g.drawCenteredString(font,"▣",sx(tracked.x(),tracked.z()),
                            sy(tracked.x(),entrance.getY()+1,tracked.z())-5,0xff9aeccf);
                }
                var player=minecraft.player;
                if(player!=null && surface.visible(player.getX(),player.getZ())){
                    int x=sx(player.getX(),player.getZ()),y=sy(player.getX(),player.getY(),player.getZ());
                    g.drawCenteredString(font,"◆",x,y-4,0xff88e4e6);
                }
                g.disableScissor();
            }else AtlasMapChrome.progress(g,font,width,height,surface.empty()?"区域尚无可用地形":
                    "正在绘制立体地形 · "+surface.progress()+"%",surface.empty()?-1:surface.progress());
        }else{
            doors.clear();select(null);
            g.drawCenteredString(font,"当前区域不可用",width/2,height/2,0xffe5e7d8);
        }
        AtlasMapChrome.ribbon(g,width,24);
        g.drawString(font,font.plainSubstrByWidth(available?area.name()+" / 立体地形":"立体地形",Math.max(1,width-182)),8,9,0xffeddec2,false);
        AtlasMapChrome.footer(g,width,height,15);
        g.drawString(font,"拖动平移 · 滚轮缩放 · 点建筑或入口查看",7,height-12,0xffd9dfd1,false);
        closeDetailsButton.visible=selected!=null;
        if(selected!=null){
            int w=Math.min(158,width-12);
            String context=selected.floor.isBlank()?selected.region:selected.region+" · "+selected.floor;
            var metadata=List.of(context,"坐标 "+selected.pos.toShortString());
            detailsCard.layout(font,width-w-5,27,w,selected.description,metadata.size(),false);
            detailsCard.draw(g,font,selected.name,metadata,false);
            closeDetailsButton.setX(detailsCard.closeX());closeDetailsButton.setY(detailsCard.closeY());
        }
        super.render(g,mx,my,dt);
        if(views!=null)views.render(g,this,AtlasViewSwitcher.View.RELIEF,width-76,4,mx,my);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(views!=null && views.click(this,x,y,button)){downY=0;dragged=false;return true;}
        if(super.mouseClicked(x,y,button) || selected!=null && detailsCard.contains(x,y)){
            downY=0;dragged=false;return true;
        }
        downX=x;downY=y;dragged=false;
        return button==0;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button!=0 || downY<24)return false;
        if(!dragged && Math.hypot(x-downX,y-downY)<2)return true;
        dragged=true;panX+=dx;panY+=dy;return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==0 && !dragged && downY>=24 && y>=24 && y<height-15 && surface!=null && surface.texture!=null){
            Door nearest=null;double best=81;
            for(var door:doors){
                double dist=Math.pow(x-dx(door),2)+Math.pow(y-(dy(door)-3),2);
                if(dist<best){nearest=door;best=dist;}
            }
            if(nearest==null){
                var footprint=surface.pickedBuilding((int)Math.floor((x-left())/scale()),(int)Math.floor((y-top())/scale()));
                best=Double.POSITIVE_INFINITY;
                for(var door:doors)if(surface.touches(footprint,door.pos)){
                    double dist=Math.hypot(x-dx(door),y-dy(door));
                    if(dist<best){nearest=door;best=dist;}
                }
            }
            select(nearest);return true;
        }
        return super.mouseReleased(x,y,button);
    }
    @Override public boolean mouseScrolled(double x,double y,double delta){
        if(views!=null&&views.open())return true;
        if(selected!=null&&detailsCard.scroll(x,y,delta))return true;
        double next=Mth.clamp(zoom*Math.pow(1.25,delta),.35,12);
        double ratio=next/zoom;
        panX=(x-width/2.0)*(1-ratio)+panX*ratio;
        panY=(y-(height+8)/2.0)*(1-ratio)+panY*ratio;
        zoom=next;return true;
    }
    @Override public void removed(){surface=null;super.removed();}
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(views!=null){
            if(key==256 && views.dismiss())return true;
            if(AtlasKeys.OPEN.matches(key,scan)){views.closeMap();return true;}
        }
        if(key==256 && selected!=null){select(null);setFocused(null);return true;}
        return super.keyPressed(key,scan,mods);
    }
    @Override public void onClose(){if(views!=null)views.returnToInk();else minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
