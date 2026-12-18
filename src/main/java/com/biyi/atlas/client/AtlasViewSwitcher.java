package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasRegion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;
import java.util.LinkedHashMap;

/** One region and return screen for all player views. The ink screen owns its map camera. */
final class AtlasViewSwitcher {
    enum View {
        INK("水墨 2D","水墨地图","区域、路线与路标","2D"),
        RELIEF("地形 2.5D","立体地形","从侧面看山势与地表","2.5D"),
        MODEL("模型 3D","建筑模型","旋转、楼层与建筑入口","3D");

        final String shortTitle,title,description,badge;
        View(String shortTitle,String title,String description,String badge){
            this.shortTitle=shortTitle;this.title=title;this.description=description;this.badge=badge;
        }
    }
    static final int TRIGGER_WIDTH=72;
    private static final int ROW=26, HEIGHT=18;
    private final Screen root;
    private final String region;
    private final Minecraft mc=Minecraft.getInstance();
    private ReliefMapScreen relief;
    private List<AtlasRegion> models=List.of();
    private List<FloorTarget> modelFloors=List.of();
    private String lastModel="";
    private long checkedUntil;
    private int left,top,menuLeft,menuWidth;
    private boolean expanded;
    private View current=View.INK;
    record FloorTarget(AtlasRegion model,RegionModelFloor floor) {}

    AtlasViewSwitcher(Screen root,AtlasRegion region){this.root=root;this.region=region.id();}
    boolean open(){return expanded;}
    boolean dismiss(){
        if(!expanded)return false;
        expanded=false;return true;
    }
    void returnToInk(){expanded=false;mc.setScreen(root);}
    void closeMap(){expanded=false;root.onClose();}

    private AtlasRegion region(){
        var area=AtlasContent.get().regionById(region);
        return area!=null && AtlasVisibility.regionVisible(region)?area:null;
    }
    private void updateModels(){
        long now=net.minecraft.Util.getMillis();
        if(now<checkedUntil)return;
        var area=region();
        models=area==null?List.of():RegionModelScreen.availableModels(area);
        var floors=new LinkedHashMap<RegionModelFloor,FloorTarget>();
        for(var model:models)for(var floor:RegionModelScreen.modelFloors(model,true))
            floors.putIfAbsent(floor,new FloorTarget(model,floor));
        modelFloors=List.copyOf(floors.values());
        checkedUntil=now+500;
    }
    List<FloorTarget> modelFloors(){updateModels();return modelFloors;}

    void openFloor(FloorTarget target){
        checkedUntil=0;updateModels();
        for(var option:modelFloors){
            if(option.floor.region().id().equals(target.floor.region().id()) &&
                    option.floor.layer().number()==target.floor.layer().number()){
                openModel(option.model,option.floor);
                return;
            }
        }
    }
    void render(GuiGraphics g,Screen screen,View view,int x,int y,int mx,int my){
        current=view;left=x;top=y;
        menuWidth=Math.min(164,Math.max(1,screen.width-8));
        menuLeft=Math.max(4,left+TRIGGER_WIDTH-menuWidth);
        if(expanded)updateModels();
        AtlasMapChrome.chip(g,mc.font,net.minecraft.network.chat.Component.literal(view.shortTitle+" ▾"),
                left,top,TRIGGER_WIDTH,HEIGHT,true,inside(mx,my,left,top,TRIGGER_WIDTH,HEIGHT),expanded,AtlasMapChrome.Tone.PRIMARY);
        if(!expanded)return;

        int start=top+HEIGHT+3;
        AtlasMapChrome.panel(g,menuLeft,start,menuWidth,ROW*3);
        for(var option:View.values()){
            int row=start+ROW*option.ordinal();
            boolean enabled=option!=View.MODEL||!models.isEmpty();
            if(option==view || enabled&&inside(mx,my,menuLeft,row,menuWidth,ROW))
                g.fill(menuLeft+2,row+2,menuLeft+menuWidth-2,row+ROW-1,0xff395651);
            if(option==view)g.fill(menuLeft+2,row+4,menuLeft+4,row+ROW-4,AtlasMapChrome.BRASS);
            if(option!=View.MODEL)AtlasMapChrome.rule(g,menuLeft+8,menuLeft+menuWidth-9,row+ROW-1);
            g.drawString(mc.font,option.title,menuLeft+9,row+4,enabled?AtlasMapChrome.TEXT:AtlasMapChrome.MUTED,false);
            int badgeRight=menuLeft+menuWidth-7,badgeLeft=badgeRight-31;
            g.fill(badgeLeft,row+3,badgeRight,row+14,0xff243a3b);
            g.drawCenteredString(mc.font,option.badge,(badgeLeft+badgeRight)/2,row+5,
                    option==view?AtlasMapChrome.BRASS:AtlasMapChrome.MUTED);
            String detail=enabled?option.description:"本区域暂无已发布模型";
            g.drawString(mc.font,mc.font.plainSubstrByWidth(detail,menuWidth-17),menuLeft+9,row+15,AtlasMapChrome.MUTED,false);
        }
    }
    boolean click(Screen source,double x,double y,int button){
        if(button!=0)return false;
        if(inside(x,y,left,top,TRIGGER_WIDTH,HEIGHT)){
            expanded=!expanded;
            if(expanded){checkedUntil=0;updateModels();}
            return true;
        }
        if(!expanded)return false;
        int start=top+HEIGHT+3;
        if(inside(x,y,menuLeft,start,menuWidth,ROW*3)){
            var view=View.values()[(int)(y-start)/ROW];
            if(view==View.MODEL && models.isEmpty())return true;
            expanded=false;
            open(source,view);
        }else expanded=false;
        return true;
    }
    private void open(Screen source,View view){
        if(view==View.INK){if(source!=root)returnToInk();return;}
        var area=region();
        if(area==null)return;
        if(view==View.RELIEF){
            if(source instanceof ReliefMapScreen)return;
            if(relief==null)relief=new ReliefMapScreen(root,area,this);
            mc.setScreen(relief);
            return;
        }
        checkedUntil=0;updateModels();
        if(models.size()==1){if(current!=View.MODEL)openModel(models.get(0));return;}
        if(models.isEmpty())return;
        if(current!=View.MODEL){
            var remembered=models.stream().filter(model->model.id().equals(lastModel)).findFirst();
            if(remembered.isPresent()){openModel(remembered.get());return;}
        }
        mc.setScreen(new RegionModelPickerScreen(source,models,this::openModel));
    }
    private void openModel(AtlasRegion model){
        openModel(model,null);
    }
    private void openModel(AtlasRegion model,RegionModelFloor floor){
        if(!AtlasVisibility.regionVisible(model.id()))return;
        lastModel=model.id();
        var screen=new RegionModelScreen(root,model,this);
        if(floor!=null)screen.focusFloorOnOpen(floor);
        mc.setScreen(screen);
    }
    private static boolean inside(double mx,double my,int x,int y,int w,int h){
        return mx>=x&&mx<x+w&&my>=y&&my<y+h;
    }
}
