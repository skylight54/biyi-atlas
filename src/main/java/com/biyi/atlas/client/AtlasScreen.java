package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasMapData;
import com.biyi.atlas.map.AtlasMarker;
import com.biyi.atlas.map.AtlasPalette;
import com.biyi.atlas.map.AtlasPlace;
import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.AtlasWaypoint;
import com.biyi.atlas.map.MapAudience;
import com.biyi.atlas.map.MapViewport;
import com.biyi.atlas.map.TerrainCategory;
import com.biyi.atlas.map.WaypointType;
import com.biyi.atlas.net.AtlasNetwork;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 地图画布与作者工作台。 */
public class AtlasScreen extends Screen {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final ResourceLocation PAPER =
            new ResourceLocation(BiyiAtlas.MODID, "textures/atlas/paper_ink.png");
    private static final ResourceLocation ARROW =
            new ResourceLocation(BiyiAtlas.MODID, "textures/atlas/arrow.png");
    private static final ResourceLocation PIXEL =
            new ResourceLocation(BiyiAtlas.MODID, "textures/atlas/pixel.png");
    private static final int SOLID = 16;
    private static final String MARKER_TEXTURE_PREFIX = "textures/atlas/marker/";

    private static final int PAPER_SIZE = 256;
    private static final int MARGIN = 16;
    private static final int MAX_QUADS = 40000;

    private ResourceLocation dimension;
    private final List<ResourceLocation> dimensionOrder = new ArrayList<>();
    private int dimensionIndex;
    private AtlasWaypoint hoveredWaypoint;
    private final boolean authorMode;

    /** 是否作者模式（服务端权限变化时要据此把界面降回玩家模式）。 */
    public boolean isAuthorMode() {
        return authorMode;
    }
    private Tool tool = Tool.SELECT;
    private Tool drawTarget = Tool.SELECT;
    private PublishStep publishStep;

    private enum PublishStep { NO_AREA, BUSY, COLLECT, PAUSE, PUBLISH, STYLE }
    private PublishStep publishStep(AtlasRegion area) {
        if (area == null) return PublishStep.NO_AREA;
        String id = area.id();
        if (com.biyi.atlas.net.AreaTerrainMessage.publishing(id)) return PublishStep.BUSY;
        if (AtlasMapSession.collecting(id)) return PublishStep.PAUSE;
        if (AtlasMapSession.canPublish(id)) return PublishStep.PUBLISH;
        if (AtlasMapSession.canPublishStyle(id)) return PublishStep.STYLE;
        return PublishStep.COLLECT;
    }
    private final List<double[]> pendingRegion = new ArrayList<>();
    private AtlasPlace hoveredPlace;
    /** 当前查看的深度层与魔杖编辑层：0 地表，-1 地下，+1 上层… */
    private int viewLayer;
    private int editLayer;

    // ---- 界面控件（右侧面板 + 作者调色板），不用快捷键也能操作 ----
    private static final int PANEL_WIDTH = 92;
    private static final int BUTTON_HEIGHT = 18;
    private static final ResourceLocation UI_FRAME =
            new ResourceLocation(BiyiAtlas.MODID, "textures/ui/frame.png");
    private static final ResourceLocation UI_BUTTON =
            new ResourceLocation(BiyiAtlas.MODID, "textures/ui/button.png");
    private static final ResourceLocation UI_BUTTON_HOVER =
            new ResourceLocation(BiyiAtlas.MODID, "textures/ui/button_hover.png");
    /** 战争迷雾（未解锁区域对玩家整块盖住）。 */
    private static final ResourceLocation FOG_TEXTURE =
            new ResourceLocation(BiyiAtlas.MODID, "textures/atlas/fog.png");

    private final List<AtlasButton> buttons = new ArrayList<>();
    private enum UiSection {TOOLS,REGIONS,WAYPOINT,INSPECTOR,VIEW,PERSONAL,SETTINGS,AI,CHROME}
    private UiSection buildingSection=UiSection.TOOLS,drawerSection=UiSection.TOOLS;
    private final EditorWorkbench bench = new EditorWorkbench();
    private EditorWorkbench.Action benchMenu;
    private AtlasUiLayout.Rect benchPopup;
    private int benchScroll,benchMaxScroll;
    private final java.util.Set<String> collapsedBenchRegions=new java.util.HashSet<>();
    private boolean drawerOpen;
    private boolean mapDragAllowed;
    private int drawerScroll,drawerMaxScroll;
    private String lastUiSelection="";

    private String selectionKey(){
        if(selectedPlace!=null)return "p:"+selectedPlace.key();
        if(selectedRegion!=null)return "r:"+selectedRegion.id();
        if(selectedWaypoint!=null)return "w:"+selectedWaypoint.name();
        return "";
    }
    private void openDrawer(UiSection section){
        drawerOpen=section!=drawerSection||!drawerOpen;drawerSection=section;drawerScroll=0;rebuildButtons();
    }
    private AtlasUiLayout.Frame layoutFrame;
    private int layoutWidth, layoutHeight;
    private AtlasUiLayout.Frame uiFrame() {
        if (layoutFrame == null || layoutWidth != width || layoutHeight != height) {
            layoutFrame = authorMode ? EditorWorkbench.frame(width, height) : AtlasUiLayout.frame(width, height, false);
            layoutWidth = width;
            layoutHeight = height;
        }
        return layoutFrame;
    }
    private boolean inDrawer(double x,double y){return drawerOpen&&uiFrame().drawer().contains(x,y);}
    private void arrangeUi(){
        buttons.removeIf(b->b.section==UiSection.CHROME);
        String selected=selectionKey();
        if(drawerSection==UiSection.INSPECTOR&&selected.isEmpty())drawerOpen=false;
        if(!selected.isEmpty()&&!selected.equals(lastUiSelection)){drawerOpen=true;drawerSection=UiSection.INSPECTOR;drawerScroll=0;}
        lastUiSelection=selected;
        var frame=uiFrame();var dock=frame.drawer();
        int contentTop=frame.contentTop();
        java.util.List<AtlasButton> shown=new ArrayList<>();
        for(var b:buttons){
            b.visible=false;
            if(!drawerOpen||b.section!=drawerSection)continue;
            shown.add(b);
        }
        java.util.List<AtlasUiLayout.Size> sizes=new ArrayList<>();
        for(var b:shown){
            int width=b.icon!=null?24:dock.width()-20;
            if(b.section==UiSection.INSPECTOR&&authorMode&&dock.width()>=146
                    &&font.width(b.label)<=((dock.width()-24)/2)-8&&!b.label.equals("删除")&&!b.label.equals("3D 编辑与采样"))
                width=(dock.width()-24)/2;
            sizes.add(new AtlasUiLayout.Size(width,Math.max(20,b.sourceH)));
        }
        var positions=AtlasUiLayout.flow(dock.width()-20,sizes);
        int total=AtlasUiLayout.contentHeight(positions);
        drawerMaxScroll=Math.max(0,total-(frame.contentBottom()-contentTop));
        drawerScroll=Math.max(0,Math.min(drawerScroll,drawerMaxScroll));
        for(int i=0;i<shown.size();i++){
            var b=shown.get(i);var r=positions.get(i);
            b.x=dock.x()+10+r.x();b.y=contentTop+r.y()-drawerScroll;b.w=r.width();b.h=r.height();
            b.visible=b.y>=contentTop&&b.y+b.h<=frame.contentBottom();
        }
        buildingSection=UiSection.CHROME;
        if (this instanceof EditorAtlasScreen editor) {
            boolean drawing = tool == Tool.REGION;
            for (var c : EditorWorkbench.controls(width, height, drawing)) {
                var action = c.action();
                var button = new AtlasButton(c.x(), c.y(), c.width(), 18, action.label, null, () -> {
                    switch (action) {
                        case SETTINGS -> minecraft.setScreen(new EditorServiceScreen(editor));
                        case MARKERS -> {
                            closeBenchMenu();arrangeUi();
                            minecraft.setScreen(new MarkerDirectoryScreen(editor,dimension,viewLayer));
                        }
                        case STYLE -> {
                            var target=publishArea();
                            if(target==null && selectedRegion==null)target=AtlasMapSession.active();
                            if(target==null||target.layer()!=0||!target.dimension().equals(minecraft.level.dimension().location())){
                                message("请选择当前维度的地表地图范围");return;
                            }
                            closeBenchMenu();arrangeUi();
                            if(AtlasMapSession.active()==null||!target.id().equals(AtlasMapSession.active().id()))
                                AtlasMapSession.select(target);
                            minecraft.setScreen(new InkStyleScreen(editor,target));
                        }
                        case TREE, TOOLS, DRAW, PUBLISH -> {
                            benchMenu=benchMenu==action?null:action;
                            if (benchMenu == EditorWorkbench.Action.DRAW) drawTarget = tool == Tool.TELEPORT ? Tool.PLACE : tool;
                            if(benchMenu==EditorWorkbench.Action.PUBLISH){
                                var target=publishArea();
                                if(target!=null&&!AtlasMapSession.matches(target.id()))AtlasMapSession.select(target);
                            }
                            benchScroll=0;arrangeUi();
                        }
                        case MCP -> { benchMenu=EditorWorkbench.Action.MCP;arrangeUi(); }
                        case CLOSE -> onClose();
                        case PREVIEW -> {
                            var target=publishArea();
                            if(target!=null&&!AtlasMapSession.matches(target.id())&&AtlasUnlocks.isVisible(target.id()))
                                AtlasMapSession.select(target);
                            editor.openPreview(this, dimension);
                        }
                        case UNDO -> {
                            var points = pendingRegion;
                            if (drawing && !points.isEmpty()) points.remove(points.size()-1);
                            else moveEditHistory(false);
                        }
                        case CANCEL -> cancelDrawing();
                        case FINISH -> { if (tool == Tool.REGION) finishRegion(); }
                    }
                });
                button.selected = action==benchMenu;
                button.primary=action==EditorWorkbench.Action.DRAW||action==EditorWorkbench.Action.FINISH;
                buttons.add(button);
            }
            if(drawerOpen)buttons.add(new AtlasButton(dock.x()+dock.width()-34,dock.y()+5,28,16,"收起",null,()->{
                drawerOpen=false;arrangeUi();
            }));
            addBenchPopup();
            return;
        }
        var nav=new ArrayList<UiSection>();
        nav.add(UiSection.PERSONAL);
        if(authorMode)nav.add(UiSection.TOOLS);
        nav.add(UiSection.REGIONS);nav.add(UiSection.WAYPOINT);nav.add(UiSection.INSPECTOR);nav.add(UiSection.VIEW);
        if(authorMode){nav.add(UiSection.SETTINGS);nav.add(UiSection.AI);}
        var navRects = AtlasUiLayout.navigation(width, authorMode);
        for(int i=0;i<nav.size();i++){
            var section=nav.get(i);var r=navRects.get(i);
            Runnable action = section == UiSection.PERSONAL ? this::openDisplaySettings : () -> openDrawer(section);
            var button=new AtlasButton(16+r.x(),34+r.y(),r.width(),r.height(),sectionName(section),null,action);
            button.selected=drawerOpen&&drawerSection==section;buttons.add(button);
        }
        var locate=navRects.get(nav.size());
        buttons.add(new AtlasButton(16+locate.x(),34+locate.y(),42,18,"定位",null,this::centerOnPlayer));
        var close=navRects.get(nav.size()+1);
        buttons.add(new AtlasButton(16+close.x(),34+close.y(),42,18,"关闭",null,this::onClose));
        if(drawerOpen)buttons.add(new AtlasButton(dock.x()+dock.width()-38,dock.y()+7,30,18,"收起",null,()->{drawerOpen=false;rebuildButtons();}));
    }
    private record BenchRegion(AtlasRegion region,int depth,boolean branch){}
    private void appendBenchRegions(List<BenchRegion> out,Map<String,List<AtlasRegion>> tree,String parent,int depth,
                                    java.util.Set<String> seen){
        for(var region:tree.getOrDefault(parent,List.of())){
            if(!seen.add(region.id()))continue;
            boolean branch=tree.containsKey(region.id());
            out.add(new BenchRegion(region,depth,branch));
            if(branch&&!collapsedBenchRegions.contains(region.id()))
                appendBenchRegions(out,tree,region.id(),depth+1,seen);
        }
    }
    private List<BenchRegion> benchRegions(){
        var regions=AtlasContent.get().regionsAt(dimension,viewLayer);
        var ids=regions.stream().map(AtlasRegion::id).collect(java.util.stream.Collectors.toSet());
        Map<String,List<AtlasRegion>> tree=new java.util.LinkedHashMap<>();
        for(var region:regions)tree.computeIfAbsent(ids.contains(region.parent())?region.parent():"",k->new ArrayList<>()).add(region);
        var rows=new ArrayList<BenchRegion>();
        appendBenchRegions(rows,tree,"",0,new java.util.HashSet<>());
        return rows;
    }
    private void benchControl(int x,int y,int w,String text,boolean active,Runnable action){
        var button=new AtlasButton(x,y,w,18,text,null,action);
        button.popupControl=true;button.selected=active;buttons.add(button);
    }
    private void publishControl(int x,int y,int w,String label,java.util.function.BooleanSupplier enabled,Runnable run){
        var button=new AtlasButton(x,y,w,18,label,null,run);
        button.primary=!label.equals("暂停采集");button.popupControl=true;button.enabled=enabled;
        buttons.add(button);
    }
    private void closeBenchMenu(){benchMenu=null;benchPopup=null;}
    private void referenceMode(ReferencePalette.Mode mode){
        bench.mode=mode;bench.surface=EditorWorkbench.Surface.REFERENCE;
        closeBenchMenu();rebuildButtons();
    }
    private AtlasRegion publishArea(){
        var region=selectedRegion==null?viewArea:selectedRegion;
        if(region==null&&AtlasMapSession.active()!=null&&AtlasMapSession.active().dimension().equals(dimension))
            region=AtlasMapSession.active();
        var content=AtlasContent.get();
        for(int depth=0;region!=null&&region.isChild()&&depth<8;depth++)region=content.regionById(region.parent());
        return region!=null&&region.mapArea()&&!region.isChild()?region:null;
    }
    private void addBenchPopup(){
        benchPopup=null;
        if(benchMenu==null)return;
        int x=switch(benchMenu){case TREE->8;case TOOLS->53;case DRAW->188;default->233;};
        int w=Math.min(174,width-16),y=51;
        if(benchMenu==EditorWorkbench.Action.PUBLISH){
            w=Math.min(292,width-16);x=(width-w)/2;y=Math.max(4,(height-140)/2);
        }else if(benchMenu==EditorWorkbench.Action.MCP){
            w=Math.min(260,width-16);x=(width-w)/2;y=Math.max(4,(height-138)/2);
        }
        else {
            x=Math.min(x,width-w-8);
            if(benchMenu!=EditorWorkbench.Action.TREE)y=Math.min(y,Math.max(4,height-151));
        }
        int left=x+6,top=y+21,inner=w-12,half=(inner-4)/2;
        switch(benchMenu){
            case TREE -> {
                var rows=benchRegions();
                int maxRows=Math.max(1,(height-y-55)/20);
                benchMaxScroll=Math.max(0,rows.size()-maxRows);
                benchScroll=Math.max(0,Math.min(benchScroll,benchMaxScroll));
                int count=Math.min(maxRows,rows.size()-benchScroll);
                benchPopup=new AtlasUiLayout.Rect(x,y,w,Math.max(42,27+count*20));
                for(int i=0;i<count;i++){
                    var row=rows.get(benchScroll+i);var region=row.region();
                    int ind=Math.min(3,row.depth())*10,py=top+i*20;
                    if(row.branch())benchControl(left+ind,py,18,collapsedBenchRegions.contains(region.id())?"▸":"▾",false,()->{
                        if(!collapsedBenchRegions.add(region.id()))collapsedBenchRegions.remove(region.id());
                        arrangeUi();
                    });
                    int padding=ind+(row.branch()?20:0);
                    benchControl(left+padding,py,inner-padding,shortRegionLabel(region),region.equals(selectedRegion),()->{
                        closeBenchMenu();clearSelectionExcept(region);selectedRegion=region;setLastSelectedRegion(region);
                        drawerOpen=true;drawerSection=UiSection.INSPECTOR;drawerScroll=0;rebuildButtons();
                    });
                }
            }
            case TOOLS -> {
                benchPopup=new AtlasUiLayout.Rect(x,y,w,145);
                int i=0;
                for(var mode:ReferencePalette.Mode.values()){
                    benchControl(left,top+i++*20,inner,mode.label+"  ·  "+switch(mode){case DAY->"Day";case NIGHT->"Night";case TOPO->"Topo";},bench.surface==EditorWorkbench.Surface.REFERENCE&&bench.mode==mode,()->referenceMode(mode));
                }
                benchControl(left,top+60,inner,"返回工作画布",bench.surface==EditorWorkbench.Surface.BASE,
                        ()->setBenchSurface(EditorWorkbench.Surface.BASE));
                benchControl(left,top+80,inner,"视图与楼层",false,()->{closeBenchMenu();openDrawer(UiSection.VIEW);});
                benchControl(left,top+100,inner,"MCP 连接详情",false,()->{benchMenu=EditorWorkbench.Action.MCP;arrangeUi();});
            }
            case DRAW -> {
                List<Tool> targets=List.of(Tool.REGION,Tool.AUTHOR_WAYPOINT,Tool.PLACE);
                List<Brush> brushes=drawTarget==Tool.REGION?List.of(Brush.POLY,Brush.FREEHAND,Brush.CIRCLE,Brush.RECT):List.of();
                benchPopup=new AtlasUiLayout.Rect(x,y,w,drawTarget==Tool.SELECT?90:106+Math.max(1,(brushes.size()+1)/2)*20);
                for(int i=0;i<targets.size();i++){
                    var target=targets.get(i);
                    String label=switch(target){case REGION->"区域边界";case AUTHOR_WAYPOINT->"路标";default->"地标";};
                    benchControl(left+(i==2?half+4:0),top+(i==0?0:20),i==0?inner:half,label,target==drawTarget,()->{
                        if(!pendingRegion.isEmpty() && target!=tool){
                            message("请先完成或取消当前绘制");return;
                        }
                        drawTarget=target;arrangeUi();
                    });
                }
                for(int i=0;i<brushes.size();i++){
                    var brush=brushes.get(i);
                    benchControl(left+i%2*(half+4),top+57+i/2*20,half,brush.label,drawTarget==tool&&brush==brushForCurrentTool(),()->{
                        if (!pendingRegion.isEmpty() && brush != brushForCurrentTool()) {
                            message("请先完成或取消当前绘制");return;
                        }
                        tool=drawTarget;editLayer=viewLayer;
                        regionBrush=brush;
                        closeBenchMenu();rebuildButtons();
                    });
                }
                if(drawTarget==Tool.AUTHOR_WAYPOINT){
                    benchControl(left,top+57,half,"普通路标",!npcBrush,()->selectMarkerBrush(false));
                    benchControl(left+half+4,top+57,half,"NPC",npcBrush,()->selectMarkerBrush(true));
                }else if(drawTarget==Tool.PLACE){
                    benchControl(left,top+57,half,"选择图标",false,()->{
                        closeBenchMenu();drawerOpen=true;drawerSection=UiSection.TOOLS;drawerScroll=0;rebuildButtons();
                    });
                    benchControl(left+half+4,top+57,half,"传送点",false,()->{editLayer=viewLayer;tool=Tool.TELEPORT;closeBenchMenu();rebuildButtons();});
                }
                benchControl(left,y+benchPopup.height()-22,inner,"返回选择",drawTarget==Tool.SELECT,()->{
                    if(!pendingRegion.isEmpty()){message("请先完成或取消当前绘制");return;}
                    tool=Tool.SELECT;closeBenchMenu();rebuildButtons();
                });
            }
            case PUBLISH -> {
                benchPopup=new AtlasUiLayout.Rect(x,y,w,140);
                var target=publishArea();
                String id=target==null?"":target.id();
                publishStep=publishStep(target);
                switch(publishStep){
                    case PAUSE -> publishControl(left,y+94,inner,"暂停采集",()->AtlasMapSession.collecting(id),
                            com.biyi.atlas.net.AreaTerrainMessage::cancelPrepare);
                    case COLLECT -> publishControl(left,y+94,inner,"采集 2.5D 地形",()->publishStep(target)==PublishStep.COLLECT,
                            ()->message(AtlasMapSession.prepare(id)));
                    case PUBLISH -> publishControl(left,y+94,inner,"发布 2.5D 地图",()->AtlasMapSession.canPublish(id),
                            ()->message(AtlasMapSession.publish(id)));
                    case STYLE -> publishControl(left,y+94,inner,"仅更新风格",()->AtlasMapSession.canPublishStyle(id),
                            ()->message(AtlasMapSession.publishStyle(id)));
                    default -> {}
                }
                benchControl(left,y+116,inner,"返回编辑",false,()->{closeBenchMenu();arrangeUi();});
            }
            case MCP -> {
                benchPopup=new AtlasUiLayout.Rect(x,y,w,138);
                benchControl(left,y+113,inner,"返回编辑",false,()->{closeBenchMenu();arrangeUi();});
            }
            default -> {}
        }
    }
    private void setBenchSurface(EditorWorkbench.Surface surface){
        bench.surface=surface;closeBenchMenu();rebuildButtons();
    }
    private String sectionName(UiSection section){return switch(section){
        case TOOLS->"地标图标";case REGIONS->"区域";case WAYPOINT->"路标";
        case INSPECTOR->authorMode?"属性":"详情";case VIEW->"视图";case PERSONAL->"设置";case SETTINGS->"显示规则";case AI->"MCP";default->"操作";
    };}
    public static void showForAi(boolean author,String panel){
        if (author && (!AtlasAuthoring.confirmed() || Minecraft.getInstance().player == null
                || !Minecraft.getInstance().player.isCreative())) return;
        var screen=createScreen(author);
        Minecraft.getInstance().setScreen(screen);
        screen.drawerSection=switch(panel){case "details"->UiSection.INSPECTOR;case "mcp"->UiSection.AI;case "regions"->UiSection.REGIONS;default->UiSection.VIEW;};
        if(screen.drawerSection==UiSection.INSPECTOR){screen.selectedRegion=AtlasMapSession.active();screen.lastUiSelection=screen.selectionKey();}
        screen.drawerOpen=!panel.equals("none");
        if(author&&(panel.equals("regions")||panel.equals("mcp"))){
            screen.drawerOpen=false;
            screen.benchMenu=panel.equals("regions")?EditorWorkbench.Action.TREE:EditorWorkbench.Action.MCP;
        }
        screen.rebuildButtons();
    }
    /** 作者模式：调色板里选中的"画笔"图标（点击地图就放这个）。 */
    private boolean npcBrush;
    private void selectMarkerBrush(boolean npc){
        editLayer=viewLayer;
        tool=Tool.AUTHOR_WAYPOINT;
        npcBrush=npc;
        closeBenchMenu();rebuildButtons();
        message("右键地图放置"+(npc?" NPC":"路标")+" · 左键选择");
    }
    private String brushIcon = "town";
    /** 面板开关 */
    private boolean paletteOpen = true;

    // 选中态
    private AtlasPlace selectedPlace;
    private AtlasRegion selectedRegion;
    private AtlasWaypoint selectedWaypoint;
    private double lastMouseX;
    private double lastMouseY;
    private double centerX;
    private double centerZ;
    private double pixelsPerBlock;
    private AtlasRegion revealRegion;
    private long revealOpened,revealDissolve=-1;
    private double revealFromX,revealFromZ,revealFromZoom;
    public boolean revealing(){return revealRegion!=null;}
    public String revealStatus(){return revealRegion==null?"无演出":revealRegion.id()+" · "+(revealDissolve<0?"聚焦/等待底图":String.format("散雾 %.0f%%",revealProgress()*100));}
    public static void openReveal(AtlasRegion region){
        if(region==null||!AtlasVisibility.regionVisible(region.id()))return;
        var mc=Minecraft.getInstance();var screen=createScreen(false);mc.setScreen(screen);
        screen.dimension=region.dimension();screen.viewLayer=region.layer();screen.drawerOpen=false;
        AtlasRegion area=screen.outermostMapArea(region);
        if(screen instanceof PlayerAtlasScreen player && area!=null && area.mapArea() && region.layer()==0
                && mc.level!=null && region.dimension().equals(mc.level.dimension().location()) && AtlasVisibility.regionVisible(area.id())){
            player.beginGrowth(area,region);
            mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,.75f,.45f));
            return;
        }
        if(area!=null&&area.mapArea())AtlasMapSession.select(area);
        screen.viewArea=area;screen.revealRegion=region;screen.revealOpened=net.minecraft.Util.getMillis();
        double[] b=region.bounds();double fit=screen.revealZoom(region);
        screen.revealFromX=(b[0]+b[2])/2+(b[2]-b[0])*.07;screen.revealFromZ=(b[1]+b[3])/2;
        screen.revealFromZoom=fit*.78;screen.centerX=screen.revealFromX;screen.centerZ=screen.revealFromZ;screen.pixelsPerBlock=screen.revealFromZoom;
        AtlasFogRenderer.ready(region);screen.rebuildButtons();
        mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,.75f,.45f));
    }
    private double revealZoom(AtlasRegion region){
        double[] b=region.bounds();return Math.max(.003,Math.min(4,Math.min(Math.max(80,width-100)/Math.max(1,b[2]-b[0]),Math.max(70,height-150)/Math.max(1,b[3]-b[1]))));
    }
    private double revealProgress(){return revealDissolve<0?0:Math.min(1,(net.minecraft.Util.getMillis()-revealDissolve)/2400.0);}
    private void updateReveal(){
        if(revealRegion==null)return;
        if(AtlasContent.get().regionById(revealRegion.id())==null||!AtlasVisibility.regionVisible(revealRegion.id())){revealRegion=null;return;}
        long now=net.minecraft.Util.getMillis();double[] b=revealRegion.bounds();double fit=revealZoom(revealRegion);
        double ease=com.biyi.atlas.map.FogRaster.smooth((now-revealOpened)/1000.0);
        centerX=revealFromX+((b[0]+b[2])/2-revealFromX)*ease;
        centerZ=revealFromZ+((b[1]+b[3])/2-12/fit-revealFromZ)*ease;
        pixelsPerBlock=revealFromZoom+(fit-revealFromZoom)*ease;
        boolean ready=AtlasFogRenderer.ready(revealRegion)&&!AtlasMapSession.status().startsWith("正在请求");
        if(revealDissolve<0&&now-revealOpened>950&&(ready||now-revealOpened>8000))revealDissolve=now;
        if(revealDissolve>=0&&now-revealDissolve>4000)revealRegion=null;
    }
    private void skipReveal(){revealRegion=null;rebuildButtons();}
    private void renderRevealOverlay(GuiGraphics g){
        if(revealRegion==null)return;
        double p=revealProgress();double age=revealDissolve<0?0:(net.minecraft.Util.getMillis()-revealDissolve)/1000.0;
        double title=com.biyi.atlas.map.FogRaster.smooth((age-.6)/.7)*(1-com.biyi.atlas.map.FogRaster.smooth((age-3.1)/.8));
        if(p>0&&p<.9){
            double[] b=revealRegion.bounds(),origin=com.biyi.atlas.map.FogRaster.origin(revealRegion.outline(),b);double radius=0;
            for(var v:revealRegion.outline())radius=Math.max(radius,Math.hypot(v[0]-origin[0],v[1]-origin[1]));
            double r=radius*p*1.3;
            for(int i=0;i<72;i++){
                double a=i*Math.PI/36,c=(i+1)*Math.PI/36,x=origin[0]+Math.cos(a)*r,z=origin[1]+Math.sin(a)*r,xx=origin[0]+Math.cos(c)*r,zz=origin[1]+Math.sin(c)*r;
                if(revealRegion.contains(x,z)&&revealRegion.contains(xx,zz))drawPolyline(g,List.of(new double[]{x,z},new double[]{xx,zz}),1,0x68DAC59A,false);
            }
        }
        int y=Math.max(40,height-92);
        if(title>.01){
            int alpha=(int)(255*title),ink=(alpha<<24)|0x344B49,gold=(alpha<<24)|0xAB8A53;
            g.drawCenteredString(font,"山 河 已 明",width/2,y,ink);
            blitRect(g,width/2-60,y+16,width/2+60,y+17,gold);
            String name=font.plainSubstrByWidth(revealRegion.name(),Math.max(60,width-90));
            g.drawCenteredString(font,name,width/2,y+25,ink);
        }
        String hint=revealDissolve<0?"正在展开区域 · 按空格跳过":"区域已解锁 · 按空格跳过";
        g.drawCenteredString(font,hint,width/2,height-25,0xFF74817B);
    }
    private int drawnChunks;
    private int exploredChunks;
    private boolean loggedFirstTile;

    public AtlasScreen() {
        this(false);
    }

    public AtlasScreen(boolean authorMode) {
        super(Component.literal(AtlasStyle.INSTANCE.title()));
        this.authorMode = authorMode;
        this.drawerOpen=false;
        if (authorMode) drawerSection = UiSection.REGIONS;
        Minecraft minecraft = Minecraft.getInstance();
        this.dimension = minecraft.level != null
                ? minecraft.level.dimension().location()
                : Level.OVERWORLD.location();
        this.pixelsPerBlock = AtlasStyle.INSTANCE.zoomDefault();
        centerOnPlayer();
        rebuildDimensionOrder();
    }

    /** 可在界面上切换的维度：玩家当前维度 + 已有探索数据的维度。 */
    private void rebuildDimensionOrder() {
        dimensionOrder.clear();
        dimensionOrder.add(dimension);
        for (ResourceLocation other : AtlasStorage.loadedDimensions()) {
            if (!dimensionOrder.contains(other)) {
                dimensionOrder.add(other);
            }
        }
        dimensionIndex = dimensionOrder.indexOf(dimension);
        if (dimensionIndex < 0) {
            dimensionIndex = 0;
        }
    }

    private void cycleDimension(int step) {
        if (dimensionOrder.size() <= 1) {
            return;
        }
        dimensionIndex = Math.floorMod(dimensionIndex + step, dimensionOrder.size());
        dimension = dimensionOrder.get(dimensionIndex);
        hoveredWaypoint = null;
        hoveredPlace = null;
        // 换维度后必须清掉选中项并重建按钮：否则回调里还拿着旧维度的对象
        clearSelection();
        rebuildButtons();
    }

    public static void open() {
        openScreen(false);
    }

    public static void openForMapKey() {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        var audience = MapAudience.forMapKey(player.isCreative(), AtlasAuthoring.known(), AtlasAuthoring.allowed());
        openScreen(audience == MapAudience.EDITOR);
    }

    private static AtlasScreen createScreen(boolean author) {
        return author ? new EditorAtlasScreen() : new PlayerAtlasScreen();
    }

    public final void openDisplaySettings() {
        Minecraft.getInstance().setScreen(new AtlasDisplaySettingsScreen(this));
    }

    public static void openAuthor() {
        openScreen(true);
    }

    private static void openScreen(boolean author) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }
        if (author && (!AtlasAuthoring.confirmed() || !minecraft.player.isCreative())) {
            minecraft.player.displayClientMessage(
                    Component.literal("[避役图志] 作者地图需要服务端确认编辑权限"), false);
            return;
        }
        minecraft.setScreen(createScreen(author));
    }

    protected final void centerOnPlayer() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            refreshViewArea();
            setCenter(minecraft.player.getX(), minecraft.player.getZ());
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics) {
        // 自己铺纸，不用原版泥土背景
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        updateReveal();
        if (benchMenu == EditorWorkbench.Action.PUBLISH && publishStep != publishStep(publishArea())) arrangeUi();
        blitBudget = authorMode ? BLIT_BUDGET_PER_FRAME * 4 : BLIT_BUDGET_PER_FRAME;   // 每帧重置渲染预算（作者模式放宽）
        if(!authorMode)renderPaper(graphics);

        int left = MARGIN;
        int top = MARGIN;
        int right = this.width - MARGIN;
        int bottom = this.height - MARGIN;

        // 绘制顺序很关键：GUI 不写深度，同一 z 上后画的会盖住先画的。
        // 之前的 bug 就是"整屏纸色统一层"画在地图内容之后，把地块/路标全盖没了
        // （玩家箭头因为 translate(...,200) 抬高了 z 才幸存）。
        // 所以：底纸 → 整屏纸色/边框 → 地图内容 → 文字。
        if (authorMode) AtlasMapChrome.backdrop(graphics,width,height);
        else {
            renderSepia(graphics, left, top, right, bottom);
            renderFrame(graphics, left, top, right, bottom);
        }

        // 地图内容再抬高 1 个 z，确保不会被任何覆盖层压住。
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(0.0F, 0.0F, 1.0F);
        if (DEBUG_SWATCHES) {
            // 与地块完全同一层、同一路径的红色方块：它若出现而地块不出现，问题就在数据/坐标
            blitRect(graphics, 60, 60, 92, 92, 0xFFA8322D);
            renderDebugSwatches(graphics, 180);
        }
        // 同一"层"内的绘制顺序（从下往上）：
        //   实景参考与地形 → 区域 → 地标与路标 → 玩家
        renderMapContent(graphics);
        pose.popPose();

        if (DEBUG_SWATCHES) {
            renderDebugSwatches(graphics, 330);
        }

        // The player marker is elevated above the map, so panels need a higher overlay plane.
        PoseStack overlayPose = graphics.pose();
        overlayPose.pushPose();
        overlayPose.translate(0.0F, 0.0F, 12.0F);
        renderVertexHandles(graphics);
        if(revealing())renderRevealOverlay(graphics);
        else {renderTexts(graphics,left,top,right,bottom);renderPanels(graphics);}
        overlayPose.popPose();

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private final List<int[]> mapLabels = new ArrayList<>();

    private boolean reserveMapLabel(int x, int y, int w, int h) {
        if (x < MARGIN || y < MARGIN || x + w > this.width - MARGIN || y + h > this.height - MARGIN) return false;
        for (int[] rect : mapLabels) {
            if (x < rect[2] && x + w > rect[0] && y < rect[3] && y + h > rect[1]) return false;
        }
        mapLabels.add(new int[]{x - 2, y - 2, x + w + 2, y + h + 2});
        return true;
    }

    /** 无界面装饰的共用内容层；共用区域与路标可见性规则。 */
    protected final void renderMapContent(GuiGraphics graphics) {
        if (!AtlasAuthoring.known() || (authorMode && !AtlasAuthoring.confirmed())) {
            graphics.fill(0, 0, width, height, 0xff263a3b);
            graphics.drawCenteredString(font, "等待地图权限…", width / 2, height / 2, 0xffdedfd2);
            return;
        }
        mapLabels.clear();
        if(!authorMode)viewArea=AtlasMapSession.active();
        if(revealRegion!=null&&viewArea==null)viewArea=revealRegion;
        AtlasMapSession.rendering(authorMode,viewArea);
        if ((!authorMode || bench.surface == EditorWorkbench.Surface.BASE) && viewLayer == 0 && dimension.equals(Level.OVERWORLD.location())) {
            AtlasTerrainTiles.render(graphics, authorMode?AtlasStorage.get(dimension).terrain():AtlasMapSession.terrain(),
                    this.width, this.height, centerX, centerZ, pixelsPerBlock,
                    (x, z) -> (authorMode||AtlasMapSession.inside(x,z))&&elementVisible(AtlasVisibility.Kind.MARKER, null, x, z));
        }
        if (authorMode && bench.surface == EditorWorkbench.Surface.REFERENCE && viewLayer == 0) renderSurfaceReference(graphics);
        preparePlayerPlaces(mapLabels);
        renderRegions(graphics);
        renderBrushPreview(graphics);
        renderMarkers(graphics);
        renderPlaces(graphics,mapLabels);
        renderWaypoints(graphics);
        renderPlayerArrow(graphics);
        // Fog is composited after all map elements so the reveal also unveils labels.
        if(!authorMode){
            if(AtlasSettings.fogEnabled())for(var region:AtlasContent.get().regionsAt(dimension,viewLayer)){
                if(!AtlasVisibility.regionVisible(region.id()))drawFogStamps(graphics,region);
            }
            if(revealRegion!=null)drawFogStamps(graphics,revealRegion);
        }
        if(!authorMode)renderAreaMask(graphics);
    }

    private void renderAreaMask(GuiGraphics g){
        if(viewArea!=null&&AtlasFogRenderer.outside(g,viewArea,centerX,centerZ,pixelsPerBlock,width,height))return;
        for(int y=MARGIN;y<this.height-MARGIN;y+=2){
            double wz=worldZOf(y+1);
            List<Double> cuts=new ArrayList<>();
            if(viewArea!=null){var p=viewArea.outline();
                for(int i=0,j=p.size()-1;i<p.size();j=i++){
                    double[] a=p.get(j),b=p.get(i);
                    if((a[1]>wz)!=(b[1]>wz))cuts.add(screenX(a[0]+(b[0]-a[0])*(wz-a[1])/(b[1]-a[1])));
                }
            }
            java.util.Collections.sort(cuts);
            int from=MARGIN;
            for(int i=0;i+1<cuts.size();i+=2){
                int a=Math.max(MARGIN,Math.min(this.width-MARGIN,(int)Math.ceil(cuts.get(i))));
                int b=Math.max(MARGIN,Math.min(this.width-MARGIN,(int)Math.floor(cuts.get(i+1))));
                AtlasFogRenderer.cloudRect(g,centerX,centerZ,pixelsPerBlock,width,height,from,y,a,Math.min(y+2,height-MARGIN));from=Math.max(from,b);
            }
            AtlasFogRenderer.cloudRect(g,centerX,centerZ,pixelsPerBlock,width,height,from,y,width-MARGIN,Math.min(y+2,height-MARGIN));
        }
        if(viewArea==null)g.drawCenteredString(font,"暂无已开放的地图区域",this.width/2,this.height/2,0xFFE0E4DF);
    }

    /** Snapshot after the screen has received its GUI dimensions. */
    public final MapViewport viewport() {
        return new MapViewport(width, height, centerX, centerZ, pixelsPerBlock);
    }

    /** Use a dedicated player screen instance for an offscreen target, already bound by the caller. */
    public final void drawPlayerCanvas(GuiGraphics graphics, ResourceLocation targetDimension, int layer,
                                       MapViewport camera) {
        if (authorMode) throw new IllegalStateException("Player canvas requires a player view");
        var client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return;
        minecraft = client;
        font = client.font;
        width = camera.width();
        height = camera.height();
        dimension = targetDimension;
        viewLayer = layer;
        centerX = camera.centerX();
        centerZ = camera.centerZ();
        pixelsPerBlock = camera.pixelsPerBlock();
        blitBudget = BLIT_BUDGET_PER_FRAME;
        renderMapContent(graphics);
    }

    protected final void renderPaper(GuiGraphics graphics) {
        int columns = (this.width + PAPER_SIZE - 1) / PAPER_SIZE;
        int rows = (this.height + PAPER_SIZE - 1) / PAPER_SIZE;
        for (int column = 0; column < columns; column++) {
            for (int row = 0; row < rows; row++) {
                graphics.blit(PAPER, column * PAPER_SIZE, row * PAPER_SIZE, PAPER_SIZE, PAPER_SIZE,
                        0.0F, 0.0F, PAPER_SIZE, PAPER_SIZE, PAPER_SIZE, PAPER_SIZE);
            }
        }
    }

    /** 新纸面保留原生冷灰色，不叠加旧黄褐滤镜。 */
    private void renderSepia(GuiGraphics graphics, int left, int top, int right, int bottom) {
        AtlasUiTheme.rect(graphics, 0, 0, this.width, this.height, 0xB0DEE1DA);
    }

    private void renderFrame(GuiGraphics graphics, int left, int top, int right, int bottom) {
        AtlasUiTheme.rect(graphics, left, top, right - left, 1, 0x50636F6C);
        AtlasUiTheme.rect(graphics, left, bottom - 1, right - left, 1, 0x50636F6C);
    }
    private void renderChunks(GuiGraphics graphics) {
        AtlasMapData data = AtlasStorage.get(dimension);
        exploredChunks = data.size();
        drawnChunks = 0;
        if (data.isEmpty() && AtlasStyle.INSTANCE.revealed().isEmpty()) {
            return;
        }
        double halfWidthBlocks = this.width / 2.0D / pixelsPerBlock;
        double halfHeightBlocks = this.height / 2.0D / pixelsPerBlock;
        int minChunkX = Mth.floor(centerX - halfWidthBlocks) >> 4;
        int maxChunkX = Mth.floor(centerX + halfWidthBlocks) >> 4;
        int minChunkZ = Mth.floor(centerZ - halfHeightBlocks) >> 4;
        int maxChunkZ = Mth.floor(centerZ + halfHeightBlocks) >> 4;

        int size = Math.max(1, (int) Math.ceil(16.0D * pixelsPerBlock));
        for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
            for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
                int category;
                int packed = 0;
                if (data.has(chunkX, chunkZ)) {
                    packed = data.get(chunkX, chunkZ);
                    category = categoryFor(data, AtlasMapData.colorId(packed), AtlasMapData.height(packed));
                } else {
                    // 玩家没探索过，但作者把这算作"已知区域"
                    if (AtlasStyle.INSTANCE.revealedColorAt(dimension, (chunkX << 4) + 8, (chunkZ << 4) + 8) == -1) {
                        continue;
                    }
                    category = TerrainCategory.OTHER;
                }
                // 按整块取整，避免非整数缩放下相邻瓦片出现 1px 缝隙
                int x1 = (int) Math.round(screenX(chunkX << 4));
                int y1 = (int) Math.round(screenY(chunkZ << 4));
                int x2 = (int) Math.round(screenX((chunkX + 1) << 4));
                int y2 = (int) Math.round(screenY((chunkZ + 1) << 4));
                int x = x1;
                int y = y1;
                int[] rect = clipToMap(x1, y1, Math.max(x1 + 1, x2), Math.max(y1 + 1, y2));
                if (rect == null) {
                    continue;
                }
                // 手绘地形瓦片：按地形类别选图集的一行，按区块坐标选变体，再按高度做明暗
                int height = packed == 0 ? 64 : AtlasMapData.height(packed);
                float shade = heightShade(height);
                int variant = TerrainTiles.variantAt(chunkX, chunkZ);
                graphics.setColor(shade, shade, shade, 1.0F);
                graphics.blit(TerrainTiles.ATLAS, rect[0], rect[1], rect[2] - rect[0], rect[3] - rect[1],
                        (float) (variant * TerrainTiles.TILE_PX), (float) (category * TerrainTiles.TILE_PX),
                        TerrainTiles.TILE_PX, TerrainTiles.TILE_PX,
                        TerrainTiles.ATLAS_W, TerrainTiles.ATLAS_H);
                if (!loggedFirstTile) {
                    loggedFirstTile = true;
                    LOGGER.info("[BiyiAtlas] first terrain tile chunk=({},{}) screen=({},{}) size={} category={} height={}",
                            chunkX, chunkZ, x, y, size, category, height);
                }
                // 相邻地形不同 → 在交界侧叠一层墨线（手绘地图的边界感）
                if (drawnChunks < MAX_QUADS - 5) {
                    drawTerrainEdges(graphics, data, chunkX, chunkZ, category, rect);
                }
                if (++drawnChunks >= MAX_QUADS) {
                    graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
                    return;
                }
            }
        }
        graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private void renderMarkers(GuiGraphics graphics) {
        for (AtlasMarker marker : AtlasStyle.INSTANCE.markers()) {
            if (!marker.dimension().equals(dimension)) {
                continue;
            }
            // 坐标级可见性：标记点没有 region 字段（X-22 的结构缺口），至少按坐标过滤
            if (!elementVisible(AtlasVisibility.Kind.MARKER, null, marker.x(), marker.z())) {
                continue;
            }
            int x = (int) Math.round(screenX(marker.x()));
            int y = (int) Math.round(screenY(marker.z()));
            if (!iconVisible(x, y)) {
                continue;
            }
            ResourceLocation texture = iconTexture(marker.icon());
            graphics.blit(texture, x - 8, y - 16, 16, 16, 0.0F, 0.0F, 32, 32, 32, 32);
        }
    }

    /** 图标名 → 贴图路径；找不到的图标退回内置 pin，避免每帧刷屏报错。 */
    private static final Map<String, ResourceLocation> ICON_CACHE = new HashMap<>();
    private static final ResourceLocation FALLBACK_ICON =
            new ResourceLocation(BiyiAtlas.MODID, MARKER_TEXTURE_PREFIX + "pin.png");

    static ResourceLocation iconTexture(String icon) {
        // 自定义标记图标（作者导入的 PNG）直接走动态贴图路径
        if (CustomIcons.isCustom(icon)) {
            return CustomIcons.texture(icon);
        }
        return ICON_CACHE.computeIfAbsent(icon, key -> {
            ResourceLocation candidate =
                    new ResourceLocation(BiyiAtlas.MODID, MARKER_TEXTURE_PREFIX + key + ".png");
            try {
                if (Minecraft.getInstance().getResourceManager().getResource(candidate).isPresent()) {
                    return candidate;
                }
            } catch (Exception ignored) {
                // 资源管理器尚未就绪时按缺失处理
            }
            return FALLBACK_ICON;
        });
    }

    /** 临时诊断开关：四种画法各画一块，用来确认裁剪区内哪种画法真的出画面。
     *  2026-10-09 实测（工作端 100+ 模组 + Embeddium/Oculus）：enableScissor 区间内的绘制
     *  （含 blit）全部丢失，区间外全部正常 → 已改为手动裁剪，不再使用 enableScissor。 */
    private static final boolean DEBUG_SWATCHES = false;
    /** 极简界面：隐藏旧的左侧快捷键提示条（功能都在右侧/底部面板里）。 */
    private static final boolean MINIMAL_UI = true;
    private boolean loggedFirstWaypoint;

    /** 把矩形夹到地图区域内；完全在外返回 null。 */
    private static int[] clipToMap(int x1, int y1, int x2, int y2, int width, int height) {
        int left = Math.max(x1, MARGIN);
        int top = Math.max(y1, MARGIN);
        int right = Math.min(x2, width - MARGIN);
        int bottom = Math.min(y2, height - MARGIN);
        if (right <= left || bottom <= top) {
            return null;
        }
        return new int[]{left, top, right, bottom};
    }

    private int[] clipToMap(int x1, int y1, int x2, int y2) {
        return clipToMap(x1, y1, x2, y2, this.width, this.height);
    }

    /** 四种画法各画一块，位置固定，方便一眼对比。 */
    private void renderDebugSwatches(GuiGraphics graphics, int y) {
        // A: 纯白贴图，不染色（应为白色）
        graphics.blit(PIXEL, 40, y, 32, 32, 0.0F, 0.0F, SOLID, SOLID, SOLID, SOLID);
        // B: 纯白贴图 + 红色染色
        graphics.setColor(1.0F, 0.0F, 0.0F, 1.0F);
        graphics.blit(PIXEL, 84, y, 32, 32, 0.0F, 0.0F, SOLID, SOLID, SOLID, SOLID);
        graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        // C: fill 绿色
        graphics.fill(128, y, 160, y + 32, 0xFF00FF00);
        // D: arrow 贴图原样
        graphics.blit(ARROW, 172, y, 32, 32, 0.0F, 0.0F, 32, 32, 32, 32);
        // E: pin 贴图原样（路标用的就是它）
        graphics.blit(iconTexture("pin"), 216, y, 32, 32, 0.0F, 0.0F, 32, 32, 32, 32);
    }

    /** 裁剪区里 fill/fillGradient 不显色，所有色块都用 1x1 白贴图染色来画。 */
    private void blitRect(GuiGraphics graphics, int x1, int y1, int x2, int y2, int argb) {
        int[] rect = clipToMap(x1, y1, x2, y2);
        if (rect == null) {
            return;
        }
        graphics.setColor(((argb >> 16) & 0xFF) / 255.0F, ((argb >> 8) & 0xFF) / 255.0F,
                (argb & 0xFF) / 255.0F, ((argb >>> 24) & 0xFF) / 255.0F);
        graphics.blit(PIXEL, rect[0], rect[1], rect[2] - rect[0], rect[3] - rect[1],
                0.0F, 0.0F, SOLID, SOLID, SOLID, SOLID);
        graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
    }

    /** 用墨色描边表示"悬停/选中"，不用大白块（用户反馈白色色块很突兀）。 */
    private void drawInkRing(GuiGraphics graphics, int x, int y, int w, int h, int argb) {
        blitRect(graphics, x, y, x + w, y + 1, argb);
        blitRect(graphics, x, y + h - 1, x + w, y + h, argb);
        blitRect(graphics, x, y, x + 1, y + h, argb);
        blitRect(graphics, x + w - 1, y, x + w, y + h, argb);
    }

    /** 图标是否离地图区域足够近，值得画。 */
    private boolean iconVisible(int x, int y) {
        return x >= MARGIN - 16 && x <= this.width - MARGIN + 16
                && y >= MARGIN - 24 && y <= this.height - MARGIN + 16;
    }

    /**
     * 该坐标是否落在"未解锁区域"里——落在里面的一切（地点、路标）都对玩家隐藏，
     * 这样解锁前看不到区域内的地图信息，而不是只靠元素自己填的 region 字段。
     */
    private boolean hiddenByLockedRegion(double worldX, double worldZ) {
        // 作者始终能看到全部内容（否则没法编辑）；玩家侧走单一真源
        if (authorMode) {
            return false;
        }
        return AtlasVisibility.hiddenByLockedRegion(worldX, worldZ, dimension, viewLayer);
    }

    /** 元素级可见性（区域级 + 该类型的封锁设置 + 作者旁路）：所有渲染与命中都必须走它。 */
    private boolean elementVisible(AtlasVisibility.Kind kind, String regionId, double worldX, double worldZ) {
        return AtlasReadView.elementVisible(authorMode ? MapAudience.EDITOR : MapAudience.PLAYER,
                kind, regionId, dimension, viewLayer, worldX, worldZ);
    }

    /** 绘制方式（笔刷）。 */
    private enum Brush {
        POLY("逐点"),
        FREEHAND("手绘"),
        CIRCLE("圆形"),
        RECT("矩形");

        final String label;

        Brush(String label) {
            this.label = label;
        }
    }

    private Brush brushForCurrentTool() {
        return tool == Tool.REGION ? regionBrush : Brush.POLY;
    }

    /** 该笔刷是不是"按住拖拽成形"（而非逐点点击）。 */
    private boolean brushIsDrag() {
        Brush brush = brushForCurrentTool();
        if (tool == Tool.REGION) {
            return brush == Brush.CIRCLE || brush == Brush.RECT || brush == Brush.FREEHAND;
        }
        return false;
    }

    private void beginBrush(double worldX, double worldZ) {
        brushDragging = true;
        brushStartX = worldX;
        brushStartZ = worldZ;
        brushCurrentX = worldX;
        brushCurrentZ = worldZ;
        brushTrail.clear();
        brushTrail.add(new double[]{worldX, worldZ});
    }

    private void updateBrush(double worldX, double worldZ) {
        brushCurrentX = worldX;
        brushCurrentZ = worldZ;
        if (brushForCurrentTool() == Brush.FREEHAND && !brushTrail.isEmpty()) {
            double[] last = brushTrail.get(brushTrail.size() - 1);
            if (Math.hypot(worldX - last[0], worldZ - last[1]) >= 0.5D) {
                brushTrail.add(new double[]{worldX, worldZ});
            }
        }
    }

    /** 松手成形：复用 finishRegion 的校验（父区域判定、同层重叠拒绝）。 */
    private void finishBrush() {
        if (!brushDragging) {
            return;
        }
        brushDragging = false;
        Brush brush = brushForCurrentTool();
        if (tool == Tool.REGION) {
            List<double[]> outline = regionBrushOutline(brush);
            if (outline.size() < 3) {
                message("形状太小，已取消");
                return;
            }
            pendingRegion.clear();
            pendingRegion.addAll(outline);
            finishRegion();
        }
    }

    private List<double[]> regionBrushOutline(Brush brush) {
        List<double[]> outline = new ArrayList<>();
        switch (brush) {
            case RECT -> {
                outline.add(new double[]{brushStartX, brushStartZ});
                outline.add(new double[]{brushCurrentX, brushStartZ});
                outline.add(new double[]{brushCurrentX, brushCurrentZ});
                outline.add(new double[]{brushStartX, brushCurrentZ});
            }
            case CIRCLE -> {
                double radius = Math.hypot(brushCurrentX - brushStartX, brushCurrentZ - brushStartZ);
                if (radius < 1.0D) {
                    return outline;
                }
                int segments = Math.max(16, Math.min(64, (int) Math.round(radius * 1.5D)));
                for (int i = 0; i < segments; i++) {
                    double angle = Math.PI * 2.0D * i / segments;
                    outline.add(new double[]{brushStartX + Math.cos(angle) * radius,
                            brushStartZ + Math.sin(angle) * radius});
                }
            }
            case FREEHAND -> {
                if (brushTrail.size() >= 3) {
                    outline.addAll(brushTrail);
                }
            }
            default -> {
            }
        }
        return outline;
    }

    /** 拖拽中的形状预览。 */
    private void renderBrushPreview(GuiGraphics graphics) {
        if (!brushDragging) {
            return;
        }
        List<double[]> preview = regionBrushOutline(brushForCurrentTool());
        if (preview.size() < 2) {
            return;
        }
        if (tool == Tool.REGION) {
            List<double[]> closed = new ArrayList<>(preview);
            closed.add(preview.get(0));
            drawPolyline(graphics, closed, 3, 0xFF7C8C5A, false);
        }
    }

    // ============================================================ 区域顶点拖拽编辑

    /** 顶点命中测试：{0=顶点 / 1=边中点, 下标}。 */
    private int[] vertexHit(AtlasRegion region, double mouseX, double mouseY) {
        List<double[]> outline = region.outline();
        for (int i = 0; i < outline.size(); i++) {
            double[] point = outline.get(i);
            if (Math.hypot(screenX(point[0]) - mouseX, screenY(point[1]) - mouseY) <= 6.0D) {
                return new int[]{0, i};
            }
        }
        for (int i = 0; i < outline.size(); i++) {
            double[] a = outline.get(i);
            double[] b = outline.get((i + 1) % outline.size());
            double midX = (a[0] + b[0]) / 2.0D;
            double midZ = (a[1] + b[1]) / 2.0D;
            if (Math.hypot(screenX(midX) - mouseX, screenY(midZ) - mouseY) <= 6.0D) {
                return new int[]{1, i};
            }
        }
        return null;
    }

    private void beginVertexDrag(int index) {
        if (vertexEditRegion == null) {
            return;
        }
        vertexDragOutline = new ArrayList<>(vertexEditRegion.outline());
        vertexDragIndex = index;
    }

    private void updateVertexDrag(double worldX, double worldZ) {
        if (vertexDragOutline == null || vertexDragIndex < 0 || vertexDragIndex >= vertexDragOutline.size()) {
            return;
        }
        vertexDragOutline.set(vertexDragIndex, new double[]{worldX, worldZ});
    }

    /** 提交拖动：与同层区域重叠则还原（绝不悄悄破坏"同层不重叠"不变量）。 */
    private void commitVertexDrag() {
        if (vertexDragOutline == null || vertexEditRegion == null) {
            vertexDragIndex = -1;
            vertexDragOutline = null;
            return;
        }
        AtlasRegion updated = vertexEditRegion.withOutline(vertexDragOutline,
                vertexEditRegion.labelX(), vertexEditRegion.labelZ());
        AtlasRegion conflict = AtlasContent.get().overlapsSibling(updated);
        if (conflict != null) {
            message("移动后会与「" + conflict.name() + "」重叠，已还原");
        } else {
            applyRegion(updated);
            vertexEditRegion = updated;
            message("顶点已更新（共 " + vertexDragOutline.size() + " 个顶点）");
        }
        vertexDragOutline = null;
        vertexDragIndex = -1;
    }

    /** 顶点编辑手柄：顶点=实心方块，边中点=侧色方块。 */
    private void renderVertexHandles(GuiGraphics graphics) {
        if (!authorMode || vertexEditRegion == null) {
            return;
        }
        List<double[]> outline = vertexDragOutline != null ? vertexDragOutline : vertexEditRegion.outline();
        for (int i = 0; i < outline.size(); i++) {
            double[] point = outline.get(i);
            int x = (int) Math.round(screenX(point[0]));
            int y = (int) Math.round(screenY(point[1]));
            if (!iconVisible(x, y)) {
                continue;
            }
            blitRect(graphics, x - 3, y - 3, x + 4, y + 4, 0xFF343F3E);
            blitRect(graphics, x - 1, y - 1, x + 2, y + 2, 0xFFF4E4B8);
        }
        for (int i = 0; i < outline.size(); i++) {
            double[] a = outline.get(i);
            double[] b = outline.get((i + 1) % outline.size());
            int x = (int) Math.round(screenX((a[0] + b[0]) / 2.0D));
            int y = (int) Math.round(screenY((a[1] + b[1]) / 2.0D));
            if (!iconVisible(x, y)) {
                continue;
            }
            blitRect(graphics, x - 2, y - 2, x + 3, y + 3, 0xCC7C8C5A);
        }
    }

    private record BiomeInfo(int base, float temperature) {
    }

    private final Map<String, BiomeInfo> biomeInfoCache = new HashMap<>();

    /** biome 调色板条目 → 手绘地形类别（带缓存，避免每块瓦片都查注册表）。 */
    private BiomeInfo biomeInfo(String biomeId) {
        BiomeInfo cached = biomeInfoCache.get(biomeId);
        if (cached != null) {
            return cached;
        }
        BiomeInfo info = new BiomeInfo(TerrainCategory.OTHER, 0.8F);
        if (minecraft != null && minecraft.level != null) {
            ResourceLocation id = ResourceLocation.tryParse(biomeId);
            if (id != null) {
                var registry = minecraft.level.registryAccess().registryOrThrow(Registries.BIOME);
                Biome biome = registry.get(id);
                if (biome != null) {
                    Holder<Biome> holder = registry.getHolderOrThrow(ResourceKey.create(Registries.BIOME, id));
                    info = new BiomeInfo(TerrainCategory.classifyBiome(holder, biome),
                            biome.getBaseTemperature());
                }
            }
        }
        biomeInfoCache.put(biomeId, info);
        return info;
    }

    /** 区块存的值 → 手绘地形类别；有调色板＝新数据（biome 下标），没有＝旧存档（旧编码）。 */
    private int categoryFor(AtlasMapData data, int stored, int height) {
        if (data.biomePalette().isEmpty()) {
            return TerrainCategory.decode(stored);
        }
        String biomeId = data.biomeAt(stored);
        if (biomeId.isEmpty()) {
            return TerrainCategory.OTHER;
        }
        if (height >= 110) {
            return TerrainCategory.MOUNTAIN;
        }
        BiomeInfo info = biomeInfo(biomeId);
        if (info.temperature() <= 0.15F && info.base() != TerrainCategory.WATER) {
            return TerrainCategory.SNOW;
        }
        return info.base();
    }

    /** 屏幕 x → 世界 x（像素中心）。 */
    private double worldXOf(double screenX) {
        return MapViewport.unproject(screenX + 0.5D, centerX, width, pixelsPerBlock);
    }

    /** 屏幕 y → 世界 z（像素中心）。 */
    private double worldZOf(double screenY) {
        return MapViewport.unproject(screenY + 0.5D, centerZ, height, pixelsPerBlock);
    }

    private int textureWidth(ResourceLocation texture) {
        return textureSize(texture, true);
    }

    private int textureHeight(ResourceLocation texture) {
        return textureSize(texture, false);
    }

    private int textureSize(ResourceLocation texture, boolean width) {
        Integer cached = IMAGE_SIZES.get(texture);
        if (cached != null) {
            return width ? (cached >> 16) & 0xFFFF : cached & 0xFFFF;
        }
        int[] dynamic = LocationCapture.sizeOf(texture);
        if (dynamic != null) {
            int dw = Math.max(1, dynamic[0]);
            int dh = Math.max(1, dynamic[1]);
            IMAGE_SIZES.put(texture, ((dw & 0xFFFF) << 16) | (dh & 0xFFFF));
            return width ? dw : dh;
        }
        int w = 256;
        int h = 256;
        try {
            var resource = minecraft.getResourceManager().getResource(texture);
            if (resource.isPresent()) {
                try (var image = com.mojang.blaze3d.platform.NativeImage.read(resource.get().open())) {
                    w = Math.max(1, image.getWidth());
                    h = Math.max(1, image.getHeight());
                }
            }
        } catch (Exception ignored) {
            // 用默认尺寸
        }
        IMAGE_SIZES.put(texture, ((w & 0xFFFF) << 16) | (h & 0xFFFF));
        return width ? w : h;
    }

    private static final Map<ResourceLocation, Integer> IMAGE_SIZES = new HashMap<>();

    /** 原生实景参考：给作者画区域时当参考，不写入任何数据。 */
    private void renderSurfaceReference(GuiGraphics graphics) {
        if (!authorMode || !AtlasAuthoring.confirmed()) {
            return;
        }
        if (minecraft.level == null || !dimension.equals(minecraft.level.dimension().location())) return;
        {
            var surfaceReference=EditorSurfaceReference.INSTANCE;
            graphics.enableScissor(MARGIN,MARGIN,width-MARGIN,height-MARGIN);
            try { surfaceReference.draw(graphics, viewport(), bench.mode); }
            finally { graphics.disableScissor(); }
        }
    }

    /** 简化版 autotile：只处理"这一侧邻块地形不同"，画一条手绘墨线。 */
    private void drawTerrainEdges(GuiGraphics graphics, AtlasMapData data, int chunkX, int chunkZ,
                                  int category, int[] rect) {
        if (neighborCategory(data, chunkX, chunkZ - 1) != category) {
            drawEdgeSprite(graphics, rect, 0);
        }
        if (neighborCategory(data, chunkX + 1, chunkZ) != category) {
            drawEdgeSprite(graphics, rect, 1);
        }
        if (neighborCategory(data, chunkX, chunkZ + 1) != category) {
            drawEdgeSprite(graphics, rect, 2);
        }
        if (neighborCategory(data, chunkX - 1, chunkZ) != category) {
            drawEdgeSprite(graphics, rect, 3);
        }
    }

    private void drawEdgeSprite(GuiGraphics graphics, int[] rect, int index) {
        graphics.setColor(1.0F, 1.0F, 1.0F, 0.7F);
        graphics.blit(TerrainTiles.EDGES, rect[0], rect[1], rect[2] - rect[0], rect[3] - rect[1],
                (float) (index * TerrainTiles.TILE_PX), 0.0F, TerrainTiles.TILE_PX, TerrainTiles.TILE_PX,
                TerrainTiles.EDGES_W, TerrainTiles.EDGES_H);
    }

    private int neighborCategory(AtlasMapData data, int chunkX, int chunkZ) {
        if (!data.has(chunkX, chunkZ)) {
            return -2;
        }
        int packed = data.get(chunkX, chunkZ);
        return categoryFor(data, AtlasMapData.colorId(packed), AtlasMapData.height(packed));
    }

    /** 地表高度 → 明暗系数（手绘地图的起伏感）。 */
    private static float heightShade(int height) {
        double factor = 1.0D + (height - 64) * 0.0045D;
        return (float) Math.max(0.84D, Math.min(1.14D, factor));
    }

    /** 章节区域：淡填充 + 墨线边界；未解锁时按作者设置画虚线暗边并标注"未解锁"。 */
    private void renderRegions(GuiGraphics graphics) {
        for (AtlasRegion region : AtlasContent.get().regionsAt(dimension, viewLayer)) {
            boolean unlocked = AtlasUnlocks.isVisible(region.id());
            if (authorMode && selectedRegion != null && selectedRegion.id().equals(region.id())) {
                for (var mark : region.entranceMarks()) {
                    int mx = (int)Math.round(screenX(mark.getX() + .5));
                    int my = (int)Math.round(screenY(mark.getZ() + .5));
                    if (iconVisible(mx, my)) {
                        graphics.fill(mx-2,my-2,mx+3,my+3,0xff244f45);
                        graphics.fill(mx-1,my-1,mx+2,my+2,0xffabefbc);
                    }
                }
            }
            // 未解锁时"是否画边界"由作者设置决定，但**迷雾与隐藏不受它影响**（D-15 解耦）
            if (!unlocked && !region.showOutlineWhenLocked() && authorMode) {
                continue;
            }
            // 战争迷雾：玩家侧未解锁区域用"云朵印章"铺满；印章是**屏幕像素定尺**，因此缩放不拉伸
            if (!unlocked && !region.showOutlineWhenLocked() && !authorMode) {
                continue;   // 作者要求未解锁时不示边界：迷雾已画，边界与标签跳过
            }
            // 区域只画边界线，不做纯色填充（填充会压住界面与其它元素）
            int alpha = unlocked ? 0xFF : 0x99;
            int lineWidth = region.mapArea() ? 2 : 1;
            if(region.mapArea() || (authorMode && selectedRegion!=null && selectedRegion.id().equals(region.id())))
            drawClosedPolyline(graphics, region.outline(), unlocked ? lineWidth : 1,
                    (alpha << 24) | region.lineRgb(), !unlocked);

            int labelX = (int) Math.round(screenX(region.labelX()));
            int labelY = (int) Math.round(screenY(region.labelZ()));
            if (iconVisible(labelX, labelY) && (region.mapArea()||pixelsPerBlock>=.18||(selectedRegion!=null&&selectedRegion.id().equals(region.id())))) {
                String label = shortRegionLabel(region) + (unlocked ? "" : " · 锁定");
                int width = this.font.width(label);
                if (!reserveMapLabel(labelX - width / 2 - 3, labelY - 4, width + 6, 10)) continue;
                drawMapLabel(graphics,label,labelX-width/2,labelY-3,unlocked?0xFF48514A:0xFF8A7A66);
            }
        }
        if (!pendingRegion.isEmpty()) {
            drawClosedPolyline(graphics, pendingRegion, 1, 0xCC3F7FBF, true);
            for (double[] point : pendingRegion) {
                int px = (int) Math.round(screenX(point[0]));
                int py = (int) Math.round(screenY(point[1]));
                blitRect(graphics, px - 2, py - 2, px + 3, py + 3, 0xFF3F7FBF);
            }
        }
    }

    /** 迷雾贴图里的 8 个云朵单元（UV 网格位置），羽化时按索引轮换取用。 */
    private static final int[][] FOG_TILES = {
            {-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {1, 0}, {-1, 1}, {0, 1}, {1, 1}};

    /**
     * 战争迷雾：在区域包围盒内按**屏幕像素网格**盖云朵印章。
     *
     * <p>这样做的三个好处：①印章尺寸不随缩放变化（以前"整张贴图按世界包围盒拉伸"会导致放大变糊、
     * 缩小变稀）；②网格铺满整个区域内部，不会只剩边缘一圈；③印章中心在区域外但离边界不到半个印章时
     * 也画，于是边界是参差的云朵形状，而不是硬切。</p>
     */
    private void drawFogStamps(GuiGraphics graphics, AtlasRegion region) {
        double[] b=region.bounds();
        if(screenX(b[2])<MARGIN||screenX(b[0])>width-MARGIN||screenY(b[3])<MARGIN||screenY(b[1])>height-MARGIN)return;
        double progress=revealRegion!=null&&revealRegion.id().equals(region.id())?revealProgress():-1;
        if(progress>=1)return;
        if(!AtlasFogRenderer.draw(graphics,region,centerX,centerZ,pixelsPerBlock,width,height,progress))fillPolygon(graphics,region.outline(),0xFFE4E8DF);
    }

    /** Kept only as legacy atlas compatibility; new rendering uses cached polygon masks. */
    private void drawLegacyFogStamps(GuiGraphics graphics, AtlasRegion region) {
        int texW = textureWidth(FOG_TEXTURE);
        int texH = textureHeight(FOG_TEXTURE);
        if (texW <= 0 || texH <= 0 || region.outline().size() < 3) {
            return;
        }
        int uv = Math.max(64, Math.min(texW, texH) / 3);
        int stamp = 96;
        int step = (int) (stamp * 0.62D);
        double[] bounds = region.bounds();
        int left = (int) Math.floor(screenX(bounds[0])) - stamp;
        int right = (int) Math.ceil(screenX(bounds[2])) + stamp;
        int top = (int) Math.floor(screenY(bounds[1])) - stamp;
        int bottom = (int) Math.ceil(screenY(bounds[3])) + stamp;
        int row = 0;
        for (int y = top; y <= bottom; y += step) {
            int col = 0;
            for (int x = left; x <= right; x += step) {
                int cx = x + stamp / 2;
                int cy = y + stamp / 2;
                int cellIndex = (row * 3 + col) % FOG_TILES.length;
                col++;
                if (!iconVisible(cx, cy)) {
                    continue;
                }
                double worldX = worldXOf(cx);
                double worldZ = worldZOf(cy);
                boolean inside = region.contains(worldX, worldZ);
                if (!inside && distanceToOutline(worldX, worldZ, region.outline()) * pixelsPerBlock > stamp * 0.5D) {
                    continue;   // 离边界太远的外部印章不画
                }
                int[] cell = FOG_TILES[cellIndex];
                int u0 = Math.max(0, Math.min(texW - uv, texW / 2 + cell[0] * (texW / 3) - uv / 2));
                int v0 = Math.max(0, Math.min(texH - uv, texH / 2 + cell[1] * (texH / 3) - uv / 2));
                int[] rect = clipToMap(x, y, x + stamp, y + stamp);
                if (rect == null) {
                    continue;
                }
                graphics.blit(FOG_TEXTURE, rect[0], rect[1], rect[2] - rect[0], rect[3] - rect[1],
                        u0, v0, uv, uv, texW, texH);
            }
            row++;
        }
    }

    /** 点到折线（多边形边界）的最短距离（世界坐标）。 */
    private static double distanceToOutline(double x, double z, List<double[]> outline) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i < outline.size(); i++) {
            double[] a = outline.get(i);
            double[] b = outline.get((i + 1) % outline.size());
            double dx = b[0] - a[0];
            double dz = b[1] - a[1];
            double lengthSq = dx * dx + dz * dz;
            double t = lengthSq < 1.0E-9D ? 0.0D
                    : Math.max(0.0D, Math.min(1.0D, ((x - a[0]) * dx + (z - a[1]) * dz) / lengthSq));
            best = Math.min(best, Math.hypot(x - (a[0] + t * dx), z - (a[1] + t * dz)));
        }
        return best;
    }

    private void drawClosedPolyline(GuiGraphics graphics, List<double[]> outline, int width, int argb,
                                    boolean dashed) {        if (outline.size() < 2) {
            return;
        }
        List<double[]> closed = new ArrayList<>(outline);
        closed.add(outline.get(0));
        drawPolyline(graphics, closed, width, argb, dashed);
    }

    /** 多边形扫描线填充（逐行一条条 blit 出来，不依赖 fill）。 */
    private void fillPolygon(GuiGraphics graphics, List<double[]> outline, int argb) {
        int count = outline.size();
        if (count < 3) {
            return;
        }
        double[] sx = new double[count];
        double[] sy = new double[count];
        double minY = Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            sx[i] = screenX(outline.get(i)[0]);
            sy[i] = screenY(outline.get(i)[1]);
            minY = Math.min(minY, sy[i]);
            maxY = Math.max(maxY, sy[i]);
        }
        int y0 = Math.max(MARGIN, (int) Math.floor(minY));
        int y1 = Math.min(this.height - MARGIN, (int) Math.ceil(maxY));
        if (y1 <= y0 || y1 - y0 > 1200) {
            return;
        }
        List<Double> crossings = new ArrayList<>();
        for (int y = y0; y <= y1; y++) {
            crossings.clear();
            for (int i = 0, j = count - 1; i < count; j = i++) {
                if ((sy[i] > y) != (sy[j] > y)) {
                    double t = (y - sy[i]) / (sy[j] - sy[i]);
                    crossings.add(sx[i] + t * (sx[j] - sx[i]));
                }
            }
            if (crossings.size() < 2) {
                continue;
            }
            crossings.sort(Double::compareTo);
            for (int k = 0; k + 1 < crossings.size(); k += 2) {
                blitRect(graphics, (int) Math.floor(crossings.get(k)), y,
                        (int) Math.ceil(crossings.get(k + 1)), y + 1, argb);
            }
        }
    }

    private void drawPolyline(GuiGraphics graphics, List<double[]> points, int width, int argb, boolean dashed) {
        drawPolyline(graphics, points, width, argb, dashed, false);
    }

    private void drawPolyline(GuiGraphics graphics, List<double[]> points, int width, int argb,
                              boolean dashed, boolean halo) {
        if (points.size() < 2 || blitBudget <= 0) return;
        if (halo && blitBudget > 32) {
            int available = blitBudget;
            blitBudget = available / 2;
            drawPolyline(graphics, points, width + 2, 0xFFECEDE4, dashed, false);
            blitBudget = available - (available / 2 - blitBudget);
        }
        double travelled = 0;
        double dashOn = Math.max(4, 6 / pixelsPerBlock);
        double dashPeriod = Math.max(7, 10 / pixelsPerBlock);
        try {
            for (int i = 0; i + 1 < points.size() && blitBudget > 0; i++) {
                double[] a = points.get(i), b = points.get(i + 1);
                double length = Math.hypot(b[0] - a[0], b[1] - a[1]);
                if (length < 1e-8) continue;
                double x1 = screenX(a[0]), y1 = screenY(a[1]);
                double x2 = screenX(b[0]), y2 = screenY(b[1]);
                double[] clipped = com.biyi.atlas.map.MapStroke.clip(x1, y1, x2, y2,
                        MARGIN - width, MARGIN - width, this.width - MARGIN + width, this.height - MARGIN + width);
                if (clipped != null) {
                    double start = clipped[0] * length, end = clipped[1] * length;
                    while (start < end && blitBudget > 0) {
                        double finish = end;
                        if (dashed) {
                            double phase = (travelled + start) % dashPeriod;
                            if (phase >= dashOn) { start += dashPeriod - phase + 1e-7; continue; }
                            finish = Math.min(end, start + dashOn - phase);
                        }
                        double t1 = start / length, t2 = finish / length;
                        var spans = com.biyi.atlas.map.MapStroke.spans(
                                x1 + (x2 - x1) * t1, y1 + (y2 - y1) * t1,
                                x1 + (x2 - x1) * t2, y1 + (y2 - y1) * t2, width,
                                MARGIN, MARGIN, this.width - MARGIN, this.height - MARGIN);
                        for (var span : spans) {
                            if (blitBudget-- <= 0) break;
                            blitRect(graphics, span.left(), span.top(), span.right(), span.top() + 1, argb);
                        }
                        start = finish + 1e-7;
                    }
                }
                travelled += length;
            }
        } finally {
            graphics.setColor(1, 1, 1, 1);
        }
    }
    /** 地点 / 传送点：图标 + 名称，追踪中的加一圈高亮。 */
    protected List<AtlasPlace> mapPlaces(ResourceLocation dim,int layer){
        return authorMode?AtlasContent.get().placesAt(dim,layer):PlayerMarkers.at(dim,layer);
    }
    protected int markerNameColor(AtlasPlace p,int fallback){return PlayerMarkers.color(p,fallback);}
    protected void preparePlayerPlaces(List<int[]> occupied) {}
    protected void renderPlaces(GuiGraphics graphics,List<int[]> occupied) {
        AtlasTracker.Target target = AtlasTracker.target();
        for (AtlasPlace place : mapPlaces(dimension,viewLayer)) {
            if (!elementVisible(AtlasVisibility.Kind.PLACE, place.region(), place.x(), place.z())) {
                continue;
            }
            int x = (int) Math.round(screenX(place.x()));
            int y = (int) Math.round(screenY(place.z()));
            if (!iconVisible(x, y)) {
                continue;
            }
            boolean hovered = place.equals(hoveredPlace);
            boolean tracked = target != null && target.name().equals(place.name()) && target.x()==place.x() && target.z()==place.z()
                    && target.dimension().equals(place.dimension());
            if (tracked) {
                blitRect(graphics, x - 12, y - 22, x + 12, y + 6, 0x66FFD24A);
            }
            if (hovered || place.equals(selectedPlace)) {
                boolean selected = place.equals(selectedPlace);
                drawInkRing(graphics, x - 10, y - 18, 20, 20, selected ? 0xFFD4A64A : 0xFF586561);
            }
            ResourceLocation texture = iconTexture(place.icon());
            if(!AtlasMapSymbols.marker(graphics,place.icon(),x-8,y-16,16))graphics.blit(texture, x - 8, y - 16, 16, 16, 0.0F, 0.0F, 32, 32, 32, 32);
            if (place.alwaysLabel() || hovered) {
                int labelWidth = this.font.width(place.name());
                if (hovered || reserveMapLabel(x - labelWidth / 2, y + 3, labelWidth, 9)) {
                    drawMapLabel(graphics, place.name(), x - labelWidth / 2, y + 3, markerNameColor(place,0xFF343F3E));
                }
            }
        }
    }

    /** 玩家标的路标点：图标 + 名称（悬停时高亮）。 */
    private void renderWaypoints(GuiGraphics graphics) {
        AtlasMapData data = AtlasStorage.get(dimension);
        for (AtlasWaypoint waypoint : data.waypoints()) {
            if (waypoint.layer() != viewLayer) {
                continue;
            }
            if (!elementVisible(AtlasVisibility.Kind.WAYPOINT, null, waypoint.x(), waypoint.z())) {
                continue;
            }
            int x = (int) Math.round(screenX(waypoint.x()));
            int y = (int) Math.round(screenY(waypoint.z()));
            if (!iconVisible(x, y)) {
                continue;
            }
            boolean hovered = waypoint.equals(hoveredWaypoint);
            boolean selected = waypoint.equals(selectedWaypoint);
            if (hovered || selected) {
                drawInkRing(graphics, x - 9, y - 17, 18, 18, selected ? 0xFFD4A64A : 0xFF586561);
            }
            ResourceLocation texture = iconTexture(waypoint.displayIcon());
            if(!AtlasMapSymbols.marker(graphics,waypoint.displayIcon(),x-8,y-16,16))graphics.blit(texture, x - 8, y - 16, 16, 16, 0.0F, 0.0F, 32, 32, 32, 32);
            if (!loggedFirstWaypoint) {
                loggedFirstWaypoint = true;
                LOGGER.info("[BiyiAtlas] first waypoint '{}' world=({},{}) -> screen=({},{})",
                        waypoint.name(), waypoint.x(), waypoint.z(), x, y);
            }
            String label = waypoint.name();
            if (!label.isEmpty()) {
                int labelWidth = this.font.width(label);
                if((hovered||selected||pixelsPerBlock>=.8)&&reserveMapLabel(x-labelWidth/2,y+3,labelWidth,9))
                    drawMapLabel(graphics,label,x-labelWidth/2,y+3,0xFF48514A);
            }
        }
    }

    private void drawMapLabel(GuiGraphics g,String text,int x,int y,int color){
        boolean reference = authorMode && bench.surface == EditorWorkbench.Surface.REFERENCE && viewLayer == 0;
        if (reference && (color == 0xFF48514A || color == 0xFF343F3E)) color = AtlasMapChrome.TEXT;
        if (reference && color == 0xFF8A7A66) color = AtlasMapChrome.BRASS;
        int luminance = (color >> 16 & 255)*3 + (color >> 8 & 255)*6 + (color & 255);
        int edge = luminance > 1250 ? 0xdd101a15 : 0xcceeeede;
        g.drawString(font,text,x-1,y,edge,false);g.drawString(font,text,x+1,y,edge,false);
        g.drawString(font,text,x,y-1,edge,false);g.drawString(font,text,x,y+1,edge,false);
        g.drawString(font,text,x,y,color,false);
    }
    private void renderPlayerArrow(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return;
        }
        float x = (float) screenX(minecraft.player.getX());
        float y = (float) screenY(minecraft.player.getZ());
        if (!iconVisible((int) x, (int) y)) {
            return;
        }
        AtlasMapSymbols.player(graphics,(int)x,(int)y,minecraft.player.getYRot(),minecraft.player.getSkinTextureLocation());
    }

    private void renderTexts(GuiGraphics g,int left,int top,int right,int bottom) {
        var header=uiFrame().header();
        AtlasUiTheme.panel(g,header.x(),header.y(),header.width(),header.height());
        String area=viewArea==null?"选择地图区域":viewArea.name();
        if (authorMode) {
            g.fill(9,7,28,26,0xffbf775a);
            g.fill(10,8,27,25,0xff8f402f);
            g.drawString(font,"圖",14,12,0xfffff1ce,false);
            g.pose().pushPose();
            g.pose().translate(34,11,0);
            g.pose().scale(1.25f,1.25f,1f);
            g.drawString(font,"作者工作台",0,0,AtlasMapChrome.TEXT,false);
            g.pose().popPose();
            if(width>420){
                String activeTitle=publishArea()==null?"未选择大区域":publishArea().name();
                g.drawString(font,trimToWidth(activeTitle,width-258),111,13,AtlasMapChrome.MUTED,false);
            }
            boolean currentWorld=minecraft.level!=null&&dimension.equals(minecraft.level.dimension().location());
            String source=bench.sourceStatus(viewLayer,currentWorld);
            boolean drawing = tool == Tool.REGION;
            var points = pendingRegion;
            if(currentWorld&&viewLayer==0)
                source+="   /   X "+(int)Math.floor(centerX)+"   Z "+(int)Math.floor(centerZ);
            String editing = drawing ? tool.label+" · "+brushForCurrentTool().label+
                    (brushIsDrag()?" · 右键拖动":" · "+points.size()+" 个顶点 · 右键加点") :
                    vertexEditRegion!=null?"拖动顶点 · 点边插入 · Shift 点顶点删除":
                    tool==Tool.SELECT?"左键选择 · 拖动画布 · 滚轮缩放":"右键放置 · "+(tool==Tool.AUTHOR_WAYPOINT&&npcBrush?"NPC":tool.label);
            AtlasUiTheme.panel(g,5,height-30,width-10,27);
            g.drawString(font,trimToWidth(source,width-(drawing?140:62)),10,height-26,AtlasMapChrome.BRASS,false);
            g.drawString(font,trimToWidth(editing,width-(drawing?140:62)),10,height-15,AtlasMapChrome.MUTED,false);
            return;
        }
        String title=(authorMode?"作者工作台 · ":"图志 · ")+area;
        g.drawString(font,trimToWidth(title,Math.max(40,this.width-160)),16,16,0xFF343F3E,false);
        String scale=(authorMode?AtlasAiBridge.connectionBadge()+" · ":"")+String.format("×%.2f",pixelsPerBlock);
        g.drawString(font,scale,this.width-font.width(scale)-18,16,0xFF65716C,false);
        String footer=authorMode ? switch(tool) {
            case REGION -> brushIsDrag() ? tool.label + " · 右键拖动成形" :
                    tool.label + " · 右键加点 · 回车完成 · Esc 取消";
            case SELECT -> vertexEditRegion == null ? "点选对象 · E 编辑属性 · Ctrl+Z 撤销" : "拖动顶点 · 点边插点 · Shift 点顶点删除";
            default -> tool.label + " · 右键操作";
        }:"拖动地图 · 滚轮缩放 · M 关闭";

        if(!authorMode)footer=AtlasMapSession.status();
        g.drawString(font,trimToWidth(footer,this.width-32),16,this.height-14,0xFF65716C,false);
    }

    private double screenX(double worldX) {
        return MapViewport.project(worldX, centerX, width, pixelsPerBlock);
    }

    private double screenY(double worldZ) {
        return MapViewport.project(worldZ, centerZ, height, pixelsPerBlock);
    }

    private void setZoom(double value) {
        pixelsPerBlock = Math.max(AtlasStyle.INSTANCE.zoomMin(),
                Math.min(AtlasStyle.INSTANCE.zoomMax(), value));
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if(!mapDragAllowed)return true;
        double dragWorldX = MapViewport.unproject(mouseX, centerX, width, pixelsPerBlock);
        double dragWorldZ = MapViewport.unproject(mouseY, centerZ, height, pixelsPerBlock);
        if (button == 0 && vertexDragIndex >= 0) {
            updateVertexDrag(dragWorldX, dragWorldZ);   // 拖顶点：不移动地图
            return true;
        }
        if (button == 1 && brushDragging) {
            updateBrush(dragWorldX, dragWorldZ);        // 拖笔刷：实时更新形状
            return true;
        }
        if (button == 0) {
            centerX -= dragX / pixelsPerBlock;
            centerZ -= dragY / pixelsPerBlock;
            clampCenter();   // 玩家侧：平移不越出当前大区域
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        mapDragAllowed=false;
        double releaseWorldX = MapViewport.unproject(mouseX, centerX, width, pixelsPerBlock);
        double releaseWorldZ = MapViewport.unproject(mouseY, centerZ, height, pixelsPerBlock);
        if (button == 0 && vertexDragIndex >= 0) {
            commitVertexDrag();
            rebuildButtons();
            return true;
        }
        if (button == 1 && brushDragging) {
            updateBrush(releaseWorldX, releaseWorldZ);
            finishBrush();
            rebuildButtons();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if(revealing()){skipReveal();return true;}
        if(benchPopup!=null&&benchPopup.contains(mouseX,mouseY)){
            if(benchMenu==EditorWorkbench.Action.TREE){benchScroll-=(int)Math.signum(delta);arrangeUi();}
            return true;
        }
        if(benchMenu==EditorWorkbench.Action.PUBLISH||benchMenu==EditorWorkbench.Action.MCP)return true;
        if(inDrawer(mouseX,mouseY)){drawerScroll-=(int)(delta*24);arrangeUi();return true;}
        if(uiFrame().header().contains(mouseX,mouseY))return true;
        double previous = pixelsPerBlock;
        double next = Math.max(AtlasStyle.INSTANCE.zoomMin(),
                Math.min(AtlasStyle.INSTANCE.zoomMax(), previous * Math.pow(1.18D, delta)));
        if (next == previous) {
            return true;
        }
        // 朝光标缩放：光标下的世界坐标保持不动
        double worldX = MapViewport.unproject(mouseX, centerX, width, previous);
        double worldZ = MapViewport.unproject(mouseY, centerZ, height, previous);
        pixelsPerBlock = next;
        clampZoom();   // 玩家侧：缩不出去，至少能看到当前大区域完整边界
        setCenter(worldX - (mouseX - this.width / 2.0D) / pixelsPerBlock,
                worldZ - (mouseY - this.height / 2.0D) / pixelsPerBlock);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if(revealing()){skipReveal();return true;}
        mapDragAllowed=false;
        if(benchPopup!=null&&benchPopup.contains(mouseX,mouseY)){
            for(int i=buttons.size()-1;i>=0;i--){
                var control=buttons.get(i);
                if(control.popupControl&&control.hit(mouseX,mouseY)){control.action.run();break;}
            }
            return true;
        }
        if(benchMenu==EditorWorkbench.Action.PUBLISH||benchMenu==EditorWorkbench.Action.MCP){
            closeBenchMenu();arrangeUi();return true;
        }
        for (AtlasButton atlasButton : buttons) {
            if (atlasButton.hit(mouseX, mouseY)) {
                atlasButton.action.run();
                return true;
            }
        }
        if(benchPopup!=null){closeBenchMenu();arrangeUi();return true;}
        if (insidePanels(mouseX, mouseY)) {
            return true;
        }
        mapDragAllowed=true;
        double hoverWorldX = MapViewport.unproject(mouseX, centerX, width, pixelsPerBlock);
        double hoverWorldZ = MapViewport.unproject(mouseY, centerZ, height, pixelsPerBlock);
        // 顶点编辑：拖顶点 / 点边中点插入 / Shift+点顶点删除
        if (authorMode && button == 0 && vertexEditRegion != null) {
            int[] hit = vertexHit(vertexEditRegion, mouseX, mouseY);
            if (hit != null) {
                List<double[]> outline = new ArrayList<>(vertexEditRegion.outline());
                if (hit[0] == 0) {
                    if (hasShiftDown()) {
                        if (outline.size() <= 3) {
                            message("三个顶点是最少，不能再删");
                            return true;
                        }
                        outline.remove(hit[1]);
                        AtlasRegion trimmed = vertexEditRegion.withOutline(outline,
                                vertexEditRegion.labelX(), vertexEditRegion.labelZ());
                        AtlasRegion conflict = AtlasContent.get().overlapsSibling(trimmed);
                        if (conflict != null) {
                            message("删除后会与「" + conflict.name() + "」重叠，已取消");
                            return true;
                        }
                        applyRegion(trimmed);
                        vertexEditRegion = trimmed;
                        message("已删除顶点（剩 " + outline.size() + " 个）");
                    } else {
                        beginVertexDrag(hit[1]);
                    }
                    return true;
                }
                double[] a = outline.get(hit[1]);
                double[] b = outline.get((hit[1] + 1) % outline.size());
                outline.add(hit[1] + 1, new double[]{(a[0] + b[0]) / 2.0D, (a[1] + b[1]) / 2.0D});
                AtlasRegion inserted = vertexEditRegion.withOutline(outline,
                        vertexEditRegion.labelX(), vertexEditRegion.labelZ());
                applyRegion(inserted);
                vertexEditRegion = inserted;
                beginVertexDrag(hit[1] + 1);
                message("已插入顶点，继续拖动即可定位");
                return true;
            }
        }
        // 笔刷：右键按下开始拖拽成形，松手生成（区域圆形/矩形/手绘）
        if (authorMode && button == 1 && brushIsDrag()) {
            beginBrush(hoverWorldX, hoverWorldZ);
            return true;
        }
        if (button == 0) {
            pickAt(mouseX, mouseY);
            return true;
        }
        if (button == 1) {
            double worldX = MapViewport.unproject(mouseX, centerX, width, pixelsPerBlock);
            double worldZ = MapViewport.unproject(mouseY, centerZ, height, pixelsPerBlock);
            if (authorMode && hasShiftDown() && hasSelection()) {
                deleteSelection();
                return true;
            }
            // 玩家模式：右键不再"标路标"，右键只用于查看/编辑（符合"路标由作者用魔杖设置"）
            switch (authorMode ? tool : Tool.SELECT) {
                case PLACE -> addPlace(worldX, worldZ, AtlasPlace.TYPE_POI);
                case TELEPORT -> addPlace(worldX, worldZ, AtlasPlace.TYPE_TELEPORT);
                case REGION -> addRegionPoint(worldX, worldZ);
                case WAYPOINT -> addWaypoint(worldX, worldZ);
                case AUTHOR_WAYPOINT -> addPlace(worldX, worldZ, npcBrush?AtlasPlace.TYPE_NPC:AtlasPlace.TYPE_MARKER);
                case UNLOCK -> toggleRegionAt(worldX, worldZ);
                case SELECT -> pickAt(mouseX, mouseY);
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private boolean insidePanels(double mouseX,double mouseY) {
        var frame=uiFrame();
        return frame.header().contains(mouseX,mouseY)||inDrawer(mouseX,mouseY)
                ||benchPopup!=null&&benchPopup.contains(mouseX,mouseY)||(authorMode && mouseY >= height-30);
    }

    /** 最近选中的区域。 */
    private static AtlasRegion lastSelectedRegion;

    /** 原生实景参考（作者画区域时的参考底图，只显示不写入）。 */

    public static AtlasRegion lastSelectedRegion() {
        return lastSelectedRegion;
    }

    public static void setLastSelectedRegion(AtlasRegion region) {
        lastSelectedRegion = region;
    }

    private boolean hasSelection() {
        return selectedPlace != null || selectedRegion != null
                || selectedWaypoint != null;
    }

    /** 点选：最近的元素成为选中项（不显示白色块，用墨色描边表示选中）。 */
    private MarkerHits markerHits(double x,double y){
        var hits=new MarkerHits(x,y);
        for(var p:authorMode?AtlasContent.get().placesAt(dimension,viewLayer):PlayerMarkers.at(dimension,viewLayer))
            if((authorMode||p.interactive())&&elementVisible(AtlasVisibility.Kind.PLACE,p.region(),p.x(),p.z()))
                hits.add(p,null,false,Math.round(screenX(p.x())),Math.round(screenY(p.z())),16);
        for(var p:AtlasStorage.get(dimension).waypoints())
            if(p.layer()==viewLayer&&elementVisible(AtlasVisibility.Kind.WAYPOINT,null,p.x(),p.z()))
                hits.add(null,p,false,Math.round(screenX(p.x())),Math.round(screenY(p.z())),16);
        return hits;
    }
    private void pickAt(double mouseX, double mouseY) {
        var hits=markerHits(mouseX,mouseY);
        var pick=hits.choose(selectedPlace,selectedWaypoint,false);
        clearSelection();
        if(pick!=null){
            selectedPlace=pick.place();selectedWaypoint=pick.pin();
            if(hits.size()>1)message("重叠 "+hits.size()+" 个路标 · 再点切换");
        }
        if (selectedPlace == null && selectedWaypoint == null) {
            double worldX = MapViewport.unproject(mouseX, centerX, width, pixelsPerBlock);
            double worldZ = MapViewport.unproject(mouseY, centerZ, height, pixelsPerBlock);
            AtlasRegion region = AtlasContent.get().regionInnermostAt(dimension, viewLayer, worldX, worldZ);
            if (region != null) {
                selectedRegion = region;
                setLastSelectedRegion(region);
            }
        }
        // 选中态变了就必须重建按钮列表，否则信息窗里的"追踪/定位/传送"按钮不会出现
        rebuildButtons();
    }

    private void deleteSelection() {
        if (selectedPlace != null) {
            AtlasContent.get().removePlace(selectedPlace);
            message("已删除地点：" + selectedPlace.name());
            selectedPlace = null;
        } else if (selectedRegion != null) {
            AtlasRegion target = selectedRegion;
            // 级联删除**全部后代**（不只一层），并清理所有引用 + 写墓碑
            List<AtlasRegion> descendants = AtlasContent.get().descendantsOf(target.id());
            int cleared = 0;
            for (AtlasRegion descendant : descendants) {
                cleared += AtlasContent.get().deleteRegionCascade(descendant.id());
            }
            cleared += AtlasContent.get().deleteRegionCascade(target.id());
            message("已删除区域：" + target.name()
                    + (descendants.isEmpty() ? "" : "（含 " + descendants.size() + " 个子区域）")
                    + (cleared == 0 ? "" : "，已解除 " + cleared + " 处要素归属"));
            selectedRegion = null;
            setLastSelectedRegion(null);
            if (viewArea != null && viewArea.id().equals(target.id())) {
                viewArea = null;                 // 删掉正在查看的大区域：不再用它钳制视图
            }
            collapsedBenchRegions.remove(target.id());
            refreshViewArea();
        } else if (selectedWaypoint != null) {
            AtlasStorage.get(dimension).removeWaypoint(selectedWaypoint);
            AtlasStorage.markDirty();
            message("已删除路标：" + selectedWaypoint.name());
            selectedWaypoint = null;
        }
        AtlasContent.get().saveAuthored();
        AtlasStorage.flush();
        rebuildButtons();
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        if(insidePanels(mouseX,mouseY)){hoveredPlace=null;hoveredWaypoint=null;}else updateHover(mouseX, mouseY);
        super.mouseMoved(mouseX, mouseY);
    }

    // ---------------------------------------------------------------- 面板与按钮

    @Override
    public void init() {
        if (this instanceof EditorAtlasScreen editor && editor.canResume()) {
            var draft = suspended.take(minecraft.level, minecraft.getConnection());
            if (draft != null && pendingRegion.isEmpty()) {
                dimension = new ResourceLocation(draft.dimension());
                rebuildDimensionOrder();
                viewLayer = editLayer = draft.layer();
                centerX = draft.x();
                centerZ = draft.z();
                pixelsPerBlock = draft.scale();
                tool = Tool.valueOf(draft.tool());
                regionBrush = Brush.valueOf(draft.regionBrush());
                pendingRegion.addAll(draft.region());
            }
        }
        refreshViewArea();
        rebuildButtons();
    }

    /** 可放置的素材（对应 textures/atlas/marker/<icon>.png）。 */
    static final List<String> PLACEABLE_ICONS = List.of("npc",
            "town", "village", "camp", "tower", "ruin", "shop", "quest", "danger",
            "portal", "pin", "flag", "tree", "forest", "mountain", "bridge", "gate");

    /** 面板上一个可点按钮。 */
    private final class AtlasButton {
        int x;
        int y;
        int w;
        int h;
        final String label;
        final ResourceLocation icon;
        final Runnable action;
        boolean selected;
        boolean visible=true, popupControl, primary;
        java.util.function.BooleanSupplier enabled=()->true;
        final UiSection section=buildingSection;
        final int sourceX,sourceY,sourceW,sourceH;

        AtlasButton(int x, int y, int w, int h, String label, ResourceLocation icon, Runnable action) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.label = section==UiSection.VIEW?switch(label){
                case "▲"->"上一层";case "▼"->"下一层";case "◀"->"前一维度";case "▶"->"后一维度";
                case "－"->"缩小";case "＋"->"放大";default->label;
            }:label;
            this.icon = icon;
            this.action = action;
            sourceX=x;sourceY=y;sourceW=w;sourceH=h;
        }

        boolean hit(double mouseX, double mouseY) {
            return visible && enabled.getAsBoolean() && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        }
    }

    private AtlasRegion viewArea;

    /** 删除区域二次确认（有子区域时）。 */
    private String confirmRegionDelete;
    private AtlasRegion vertexEditRegion;
    private int vertexDragIndex = -1;
    private List<double[]> vertexDragOutline;
    /** 笔刷（区域绘制方式）与拖拽绘制状态。 */
    private Brush regionBrush = Brush.POLY;
    private boolean brushDragging;
    private double brushStartX;
    private double brushStartZ;
    private double brushCurrentX;
    private double brushCurrentZ;
    private final List<double[]> brushTrail = new ArrayList<>();

    private int blitBudget;
    private static final int BLIT_BUDGET_PER_FRAME = 6000;
    private void setCenter(double x, double z) {
        centerX = x;
        centerZ = z;
        clampCenter();
    }

    /** 把视图钳制在当前大区域内（视野单位）：平移不越界；区域比视野小时居中。 */
    private void clampCenter() {
        AtlasRegion area = viewArea;
        Minecraft client = Minecraft.getInstance();
        if (area == null || client.level == null) {
            return;
        }
        if (!area.dimension().equals(client.level.dimension().location())) {
            return;
        }
        if (!authorMode && viewLayer != area.layer()) {
            viewLayer = area.layer();
        }
        clampZoom();
        if (!viewAreaLocked()) {
            return;   // 作者自由漫游；玩家受"视野单位"限制
        }
        double[] bounds = area.bounds();
        double halfW = this.width / 2.0D / Math.max(0.01D, pixelsPerBlock);
        double halfH = this.height / 2.0D / Math.max(0.01D, pixelsPerBlock);
        double minX = bounds[0] + halfW;
        double maxX = bounds[2] - halfW;
        double minZ = bounds[1] + halfH;
        double maxZ = bounds[3] - halfH;
        centerX = minX > maxX ? (bounds[0] + bounds[2]) / 2.0D : Math.max(minX, Math.min(maxX, centerX));
        centerZ = minZ > maxZ ? (bounds[1] + bounds[3]) / 2.0D : Math.max(minZ, Math.min(maxZ, centerZ));
    }

    /** 让当前大区域刚好完整可见所需的最小缩放（再缩小就会超出"视野单位"）。 */
    private double fitZoom(AtlasRegion area) {
        double[] bounds = area.bounds();
        double worldW = Math.max(1.0D, bounds[2] - bounds[0]);
        double worldH = Math.max(1.0D, bounds[3] - bounds[1]);
        return Math.min(this.width / worldW, this.height / worldH) * 0.85D;
    }

    /** 缩放下限＝刚好装下当前大区域（仅玩家侧）；上限＝样式上限。 */
    private void clampZoom() {
        if (viewArea == null) {
            return;
        }
        double min = viewAreaLocked() ? Math.min(fitZoom(viewArea), AtlasStyle.INSTANCE.zoomMax())
                : AtlasStyle.INSTANCE.zoomMin();
        pixelsPerBlock = Math.max(min, Math.min(AtlasStyle.INSTANCE.zoomMax(), pixelsPerBlock));
    }

    /** 玩家侧是否启用"视野单位"钳制（作者要自由漫游来画东西，不钳制）。 */
    private boolean viewAreaLocked() {
        return !authorMode && viewArea != null;
    }

    /**
     * 当前"视野单位"：玩家所在**大区域**（沿父链上溯到最外层的 mapArea 区域）；
     * 不在任何区域里时取最近的**已解锁**大区域；都没有则 null（自由平移）。
     */
    private void refreshViewArea() {
        AtlasContent content = AtlasContent.get();
        Minecraft client = Minecraft.getInstance();
        if (client.level != null && client.player != null) {
            ResourceLocation dim = client.level.dimension().location();
            AtlasRegion innermost = content.regionInnermostAt(dim, viewLayer,
                    client.player.getX(), client.player.getZ());
            if (innermost != null) {
                viewArea = outermostMapArea(innermost);
                return;
            }
        }
        AtlasRegion best = null;
        double bestDistance = Double.MAX_VALUE;
        for (AtlasRegion area : content.mapAreas(dimension)) {
            if (!authorMode && !AtlasUnlocks.isVisible(area.id())) {
                continue;
            }
            double[] bounds = area.bounds();
            double cx = (bounds[0] + bounds[2]) / 2.0D;
            double cz = (bounds[1] + bounds[3]) / 2.0D;
            double distance = Math.hypot(cx - centerX, cz - centerZ);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = area;
            }
        }
        viewArea = best;
    }

    /** 沿父链上溯到最外层的"可移动范围"大区域（视野单位永远是顶层大区域）。 */
    private AtlasRegion outermostMapArea(AtlasRegion region) {
        AtlasRegion current = region;
        java.util.Set<String> visited = new java.util.HashSet<>();
        while (current != null && current.parent() != null && !current.parent().isEmpty()
                && visited.add(current.id())) {
            if (current.mapArea()) {
                break;
            }
            AtlasRegion parent = AtlasContent.get().regionById(current.parent());
            if (parent == null) {
                break;
            }
            current = parent;
        }
        // 上溯到最外层：再往上只要有父且自己是顶层候选，就继续到不能再上
        while (current != null && current.parent() != null && !current.parent().isEmpty()
                && visited.add(current.id())) {
            AtlasRegion parent = AtlasContent.get().regionById(current.parent());
            if (parent == null) {
                break;
            }
            current = parent;
        }
        return current;
    }

    /** 切换当前大区域：居中 + 层级跟随。 */
    protected final void switchViewArea(AtlasRegion area) {
        if (!authorMode && !AtlasVisibility.regionVisible(area.id())) return;
        if(!authorMode)AtlasMapSession.select(area);
        viewArea = area;
        viewLayer = area.layer();
        double[] bounds = area.bounds();
        centerX = (bounds[0] + bounds[2]) / 2.0D;
        centerZ = (bounds[1] + bounds[3]) / 2.0D;
        clampCenter();
        rebuildButtons();
        if (AtlasUnlocks.isVisible(area.id())) {
            message("已切换到区域：" + area.name());
        } else {
            message("「" + area.name() + "」还未解锁（作者预览）");
        }
    }

    private String trimToWidth(String text, int maxWidth) {
        if(maxWidth<=0)return "";
        if (this.font.width(text) <= maxWidth) {
            return text;
        }
        String result = text;
        while (result.length() > 1 && this.font.width(result + "…") > maxWidth) {
            result = result.substring(0, result.length() - 1);
        }
        return result + "…";
    }

    /** 设置面板里的一个开关按钮（选中态表示"开"）。 */
    private void rebuildButtons() {
        buttons.clear();
        if(this instanceof EditorAtlasScreen editor){
            editor.rememberView(dimension);
            if(drawerOpen){
                buildingSection=drawerSection;
                switch(drawerSection){
                    case TOOLS -> addIconPalette();
                    case VIEW -> addViewControls();
                    case SETTINGS -> addRuleControls();
                    default -> {}
                }
            }
        }
        addSelectionButtons();
        arrangeUi();
    }

    private void drawerAction(String label,Runnable action){
        buttons.add(new AtlasButton(0,buttons.size(),uiFrame().drawer().width()-20,18,label,null,action));
    }

    private void addIconPalette(){
        drawerAction("导入地标图标",()->minecraft.setScreen(new AtlasImagePickerScreen(this)));
        var icons=new java.util.LinkedHashSet<>(PLACEABLE_ICONS);
        icons.addAll(CustomIcons.names());
        for(String icon:icons){
            var button=new AtlasButton(0,buttons.size(),22,20,icon,iconTexture(icon),()->{
                brushIcon=icon;
                tool=Tool.PLACE;
                editLayer=viewLayer;
                drawerOpen=false;
                rebuildButtons();
            });
            button.selected=tool==Tool.PLACE&&icon.equals(brushIcon);
            buttons.add(button);
        }
    }

    private void addViewControls(){
        drawerAction("定位到我",this::centerOnPlayer);
        drawerAction("上一维度",()->{cycleDimension(-1);rebuildButtons();});
        drawerAction("下一维度",()->{cycleDimension(1);rebuildButtons();});
        drawerAction("上一层",()->changeViewLayer(1));
        drawerAction("下一层",()->changeViewLayer(-1));
    }

    private void addRuleControls(){
        rule("未解锁隐藏路标",AtlasSettings.lockWaypoints(),AtlasSettings::toggleLockWaypoints);
        rule("未解锁隐藏地点",AtlasSettings.lockPlaces(),AtlasSettings::toggleLockPlaces);
    }
    private void rule(String label,boolean value,Runnable update){
        drawerAction(label+" · "+(value?"开":"关"),()->{update.run();AtlasSettings.save();rebuildButtons();});
    }
    void showProjectRules(){
        closeBenchMenu();drawerOpen=true;drawerSection=UiSection.SETTINGS;drawerScroll=0;rebuildButtons();
    }

    protected final void moveEditHistory(boolean redo){
        if(!authorMode||!AtlasAuthoring.confirmed())return;
        if(!pendingRegion.isEmpty()){
            message("请先完成或取消正在绘制的线条/区域，再撤销编辑");return;
        }
        try{
            if(!AtlasContent.get().moveEditHistory(redo)){message(redo?"没有可重做的编辑":"没有可撤销的编辑");return;}
            clearSelection();setLastSelectedRegion(null);viewArea=null;
            AtlasMapSession.reset();refreshViewArea();rebuildButtons();
            message(redo?"已重做编辑":"已撤销编辑（区域归属及子区域一并恢复）");
        }catch(Exception e){message("撤销/重做失败："+e.getMessage());}
    }

    private void clearSelection() {
        selectedPlace = null;
        selectedRegion = null;
        selectedWaypoint = null;
    }

    private void clearSelectionExcept(Object keep) {
        if (keep != selectedPlace) {
            selectedPlace = null;
        }
        if (keep != selectedRegion) {
            selectedRegion = null;
        }
        if (keep != selectedWaypoint) {
            selectedWaypoint = null;
        }
    }

    /** 打开"编辑信息"界面：改名字、改描述。 */
    private void openEditForSelection() {
        // 只有作者地图魔杖打开的地图才能编辑（玩家侧完全隐藏）
        if (!authorMode) {
            return;
        }
        if (selectedWaypoint != null) {
            AtlasWaypoint target = selectedWaypoint;
            minecraft.setScreen(new AtlasEditScreen(this, "编辑路标",
                    List.of("X " + (int) target.x() + "  Z " + (int) target.z()),
                    List.of(new AtlasEditScreen.TextInput("名称", target.name()),
                            new AtlasEditScreen.TextInput("描述", target.description())),
                    List.of(
                            new AtlasEditScreen.Cycle("类型",
                                    () -> currentWaypoint(target).waypointType().label(),
                                    () -> cycleWaypointType(target)),
                            new AtlasEditScreen.Cycle("层级",
                                    () -> String.valueOf(currentWaypoint(target).layer()),
                                    () -> cycleWaypointLayer(target))),
                    values -> updateWaypoint(target, values.get("名称"), values.get("描述"))));
            return;
        }
        if (selectedPlace != null && this instanceof EditorAtlasScreen editor) {
            minecraft.setScreen(new MarkerEditScreen(editor,selectedPlace));
            return;
        }
        if (selectedRegion != null) {
            if(selectedRegion.mapArea()&&(AtlasMapSession.active()==null||!AtlasMapSession.active().id().equals(selectedRegion.id())))AtlasMapSession.select(selectedRegion);
            AtlasRegion target = selectedRegion;
            minecraft.setScreen(new AtlasEditScreen(this, "编辑区域",
                    List.of("边界 " + target.outline().size() + " 顶点"),
                    List.of(new AtlasEditScreen.TextInput("名称", target.name()),
                            new AtlasEditScreen.TextInput("标注文字", target.labelText()),
                            new AtlasEditScreen.TextInput("许可证 id", target.unlockId())),
                    List.of(
                            new AtlasEditScreen.Cycle("父区域",
                                    () -> {
                                        String parent = currentRegion(target.id()).parent();
                                        if (parent == null || parent.isEmpty()) {
                                            return "（无 · 顶层）";
                                        }
                                        AtlasRegion p = AtlasContent.get().regionById(parent);
                                        return p == null ? parent : p.name();
                                    },
                                    () -> cycleRegionParent(target.id())),
                            target.isChild()?new AtlasEditScreen.Cycle("未解锁隐藏内容",
                                    () -> currentRegion(target.id()).childLocksContent() ? "是" : "否",
                                    () -> toggleRegionChildLocks(target.id())):
                                    new AtlasEditScreen.Cycle("作为玩家地图范围",
                                    () -> currentRegion(target.id()).mapArea() ? "是" : "否",
                                    () -> toggleRegionMapArea(target.id())),
                            new AtlasEditScreen.Cycle("未解锁显示边界",
                                    () -> currentRegion(target.id()).showOutlineWhenLocked() ? "是" : "否",
                                    () -> toggleRegionOutline(target.id())),
                            new AtlasEditScreen.Cycle("默认解锁",
                                    () -> currentRegion(target.id()).defaultUnlocked() ? "是" : "否",
                                    () -> toggleRegionDefault(target.id()))),
                    values -> {
                        AtlasRegion current = currentRegion(target.id());
                        applyRegion(withRegion(current, values.get("名称"), values.get("标注文字"),
                                values.get("许可证 id"), current.image()));
                    }));
            return;
        }
        message("先在地图上点选一个元素");
    }

    // ---------------------------------------------------------------- 元素读写助手

    private AtlasRegion currentRegion(String id) {
        AtlasRegion region = AtlasContent.get().regionById(id);
        return region == null ? selectedRegion : region;
    }

    private AtlasWaypoint currentWaypoint(AtlasWaypoint waypoint) {
        AtlasWaypoint current = AtlasStorage.get(dimension).findWaypoint(waypoint);
        return current == null ? waypoint : current;
    }

    private AtlasRegion withRegion(AtlasRegion region, String name, String labelText, String unlockId,
                                   String image) {
        return region.withBasic(name, labelText, unlockId, image);
    }

    private void applyRegion(AtlasRegion region) {
        AtlasContent.get().replaceRegion(region);
        AtlasContent.get().saveAuthored();
        if (selectedRegion != null && selectedRegion.id().equals(region.id())) {
            selectedRegion = region;
        }
        setLastSelectedRegion(region);
        rebuildButtons();
    }

    void replacePlace(AtlasPlace oldPlace, AtlasPlace newPlace) {
        AtlasContent.get().removePlace(oldPlace);
        AtlasContent.get().addPlace(newPlace);
        focusMarker(newPlace,null);
        AtlasContent.get().saveAuthored();
        rebuildButtons();
    }

    protected final void updateWaypoint(AtlasWaypoint oldWaypoint, String name, String description) {
        AtlasWaypoint updated = new AtlasWaypoint(name, oldWaypoint.type(), oldWaypoint.layer(),
                oldWaypoint.x(), oldWaypoint.z(), oldWaypoint.icon(), description);
        AtlasStorage.get(dimension).replaceWaypoint(oldWaypoint, updated);
        selectedWaypoint = updated;
        AtlasStorage.markDirty();
        AtlasStorage.flush();
        rebuildButtons();
        message("已保存路标信息");
    }

    private void toggleRegionOutline(String id) {
        AtlasRegion region = currentRegion(id);
        applyRegion(region.withFlags(!region.showOutlineWhenLocked(), region.defaultUnlocked()));
    }

    /** 父区域循环：（无/顶层）→ 同维度同层、且不会成环、且不重叠的顶层大区域。 */
    private void cycleRegionParent(String id) {
        AtlasRegion region = currentRegion(id);
        List<String> options = new ArrayList<>();
        options.add("");
        for (AtlasRegion candidate : AtlasContent.get().regionsAt(dimension, region.layer())) {
            if (candidate.id().equals(id) || candidate.isChild()) {
                continue;
            }
            if (AtlasContent.get().wouldCreateCycle(id, candidate.id())
                    || !EditorBoundary.encloses(candidate.outline(), region.outline())) {
                continue;
            }
            options.add(candidate.id());
        }
        String current = region.parent() == null ? "" : region.parent();
        int index = options.indexOf(current);
        String next = options.get((index + 1) % options.size());
        if (current.equals(next)) { message("没有其他可包含本区的父区域"); return; }
        var content = AtlasContent.get();
        List<String> affected = new ArrayList<>();
        for (var child : content.childrenOf(id)) affected.add(child.name());
        for (var place : content.placesAt(dimension)) if (id.equals(place.region())) affected.add(place.name());
        var form = minecraft.screen;
        if (next.isEmpty() && !region.localFloors().isEmpty()) { message("移为顶层之前，请先在属性里移除局部楼层"); return; }
        String destination = next.isEmpty() ? "顶层" : content.regionById(next).name();
        minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(yes -> {
            if (yes && this instanceof EditorAtlasScreen editor && editor.canResume()
                    && content.regionById(id) == region
                    && (next.isEmpty() || (content.regionById(next) != null
                    && !content.wouldCreateCycle(id, next)
                    && EditorBoundary.encloses(content.regionById(next).outline(), region.outline())))) {
                applyRegion(region.withOwner(next, region.mapArea(), !next.isEmpty() && region.childLocksContent()));
            }
            minecraft.setScreen(form);
        }, Component.literal("将「" + region.name() + "」移到「" + destination + "」？"),
                Component.literal("受影响的对象 · " + (affected.isEmpty() ? "无" : String.join("、", affected)))));
    }

    private void toggleRegionMapArea(String id) {
        AtlasRegion region = currentRegion(id);
        if (region.isChild() && !region.mapArea()) {
            message("子区域一般不做地图范围单位；如确需请先解除父区域");
        }
        applyRegion(region.withOwner(region.parent(), !region.mapArea(), region.childLocksContent()));
    }

    private void toggleRegionChildLocks(String id) {
        AtlasRegion region = currentRegion(id);
        applyRegion(region.withOwner(region.parent(), region.mapArea(), !region.childLocksContent()));
    }

    private void toggleRegionDefault(String id) {
        AtlasRegion region = currentRegion(id);
        applyRegion(region.withFlags(region.showOutlineWhenLocked(), !region.defaultUnlocked()));
    }

    void focusMarker(AtlasPlace place,AtlasWaypoint legacy){
        clearSelection();selectedPlace=place;selectedWaypoint=legacy;
        viewLayer=editLayer=place!=null?place.layer():legacy.layer();
        centerX=place!=null?place.x():legacy.x();centerZ=place!=null?place.z():legacy.z();
        drawerOpen=true;drawerSection=UiSection.INSPECTOR;drawerScroll=0;
        tool=Tool.SELECT;rebuildButtons();
    }
    void refreshSelectedMarker(){
        if(selectedPlace!=null){
            selectedPlace=AtlasContent.get().placeByKey(selectedPlace.key());
            rebuildButtons();
        }
    }

    private void cycleWaypointType(AtlasWaypoint waypoint) {
        AtlasWaypoint current = currentWaypoint(waypoint);
        WaypointType next = current.waypointType().next();
        AtlasWaypoint updated = new AtlasWaypoint(current.name(), next.name(), current.layer(), current.x(),
                current.z(), next.icon(), current.description());
        AtlasStorage.get(dimension).replaceWaypoint(current, updated);
        selectedWaypoint = updated;
        AtlasStorage.markDirty();
        AtlasStorage.flush();
    }

    private void cycleWaypointLayer(AtlasWaypoint waypoint) {
        AtlasWaypoint current = currentWaypoint(waypoint);
        AtlasWaypoint updated = new AtlasWaypoint(current.name(), current.type(), current.layer() + 1,
                current.x(), current.z(), current.icon(), current.description());
        AtlasStorage.get(dimension).replaceWaypoint(current, updated);
        selectedWaypoint = updated;
        AtlasStorage.markDirty();
        AtlasStorage.flush();
    }

    /** 生成一张绑定该区域的许可证（由服务端发放）。 */
    private void requestLicense(String regionId) {
        AtlasNetwork.sendGiveLicense(regionId);
        message("已请求生成许可证：" + regionId);
    }

    /** 传送到路标（服务端校验并落点）。 */
    protected void teleportMarker(AtlasPlace place,boolean editor){
        if(place==null||place.key().isEmpty()||place.key().length()>1024)return;
        AtlasNetwork.CHANNEL.sendToServer(new com.biyi.atlas.net.TeleportRequestMessage(place.key(),editor,null,0,0));
        onClose();
    }

    private void teleportTo(AtlasWaypoint waypoint) {
        AtlasNetwork.sendTeleportRequest(dimension, waypoint.x(), waypoint.z());
        message("正在传送到：" + waypoint.name());
    }

    private void moveSelectionLayer(int delta) {
        if (selectedPlace != null) {
            AtlasPlace target = selectedPlace;
            int nextLayer=target.layer()+delta;
            var area=AtlasContent.get().regionInnermostAt(target.dimension(),nextLayer,target.x(),target.z());
            AtlasPlace moved = new AtlasPlace(target.name(), target.type(), target.dimension(),
                    nextLayer, area==null?"":area.id(), target.x(), target.z(), target.icon(),
                    target.rgb(), target.description(), target.alwaysLabel(), target.interactive(),target.markerId(),target.tags(),target.blockY(),target.binding());
            if(moved.markerId().isBlank())moved=moved.identified(java.util.UUID.randomUUID().toString(),moved.tags(),moved.blockY());
            replacePlace(target,moved);
            message("路标已移动到层 "+nextLayer);
            return;
        } else if (selectedWaypoint != null) {
            AtlasWaypoint target = selectedWaypoint;
            AtlasWaypoint moved = new AtlasWaypoint(target.name(), target.type(), target.layer() + delta,
                    target.x(), target.z(), target.icon(), target.description());
            AtlasStorage.get(dimension).replaceWaypoint(target, moved);
            selectedWaypoint = moved;
            AtlasStorage.markDirty();
            AtlasStorage.flush();
            rebuildButtons();
            message("路标已移动到层 " + moved.layer());
            return;
        } else {
            message("只有地标和路标能换层");
            return;
        }
    }

    private void changeViewLayer(int delta) {
        viewLayer += delta;
        message("查看层：" + viewLayer);
        rebuildButtons();
    }

    private void renderButton(GuiGraphics graphics, AtlasButton button) {
        if(!button.visible)return;
        var tone=button.primary?AtlasMapChrome.Tone.PRIMARY:
                button.label.startsWith("删除")?AtlasMapChrome.Tone.DANGER:AtlasMapChrome.Tone.NORMAL;
        boolean hover=button.hit(lastMouseX,lastMouseY)&&(benchPopup==null||button.popupControl);
        var caption=button.icon==null?trimToWidth(button.label,button.w-8):"";
        AtlasMapChrome.chip(graphics,font,Component.literal(caption),button.x,button.y,button.w,button.h,
                button.enabled.getAsBoolean(),hover,button.selected,tone);
        if(button.icon!=null){
            int size=Math.min(button.w-4,button.h-4),x=button.x+(button.w-size)/2,y=button.y+(button.h-size)/2;
            if(!AtlasMapSymbols.marker(graphics,button.label,x,y,size))
                graphics.blit(button.icon,x,y,size,size,0f,0f,32,32,32,32);
        }
    }

    /** 在工作台的原有布局中使用统一面板。 */
    private void drawNineSlice(GuiGraphics graphics, ResourceLocation texture, int x, int y, int w, int h,
                               int border) {
        AtlasUiTheme.panel(graphics, x, y, w, h);
    }
    /** 选中元素的信息面板（玩家看信息，作者能改名/改层/删除）。 */
    private void updateHover(double mouseX, double mouseY) {
        var hit=markerHits(mouseX,mouseY).choose(null,null,false);
        hoveredPlace=hit==null?null:hit.place();
        hoveredWaypoint=hit==null?null:hit.pin();
    }

    private void trackHovered() {
        if (hoveredPlace != null) {
            AtlasTracker.trackPlace(hoveredPlace);
            message("正在追踪：" + hoveredPlace.name());
        } else if (hoveredWaypoint != null) {
            AtlasTracker.set(new AtlasTracker.Target(hoveredWaypoint.name(), dimension,
                    hoveredWaypoint.x(), hoveredWaypoint.z(), 0x8C4A44, false));
            message("正在追踪：" + hoveredWaypoint.name());
        }
    }

    private void addPlace(double worldX, double worldZ, String type) {
        if(tool==Tool.AUTHOR_WAYPOINT)editLayer=viewLayer;
        boolean teleport = AtlasPlace.TYPE_TELEPORT.equals(type);
        String region = currentRegionId(worldX, worldZ);
        boolean npc=AtlasPlace.TYPE_NPC.equals(type);
        boolean waypoint = AtlasPlace.TYPE_MARKER.equals(type)||npc;
        String name = uniquePlaceName(teleport ? "传送点 " : npc?"NPC ":waypoint ? "作者路标 " : "地点 ", editLayer);
        // 用调色板里选中的那个图标（历史 bug：这里硬编码了 "flag"，所以放出来全是旗帜）
        String icon = brushIcon == null || brushIcon.isEmpty() ? "pin" : brushIcon;
        AtlasPlace place = teleport
                ? AtlasPlace.teleport(name, dimension, editLayer, region, worldX, worldZ, "作者放置的传送点")
                : waypoint ? new AtlasPlace(name, type, dimension, editLayer, region, worldX, worldZ, npc?"npc":"flag", iconColor("flag"), "", true, true)
                : AtlasPlace.poi(name, dimension, editLayer, region, worldX, worldZ, icon,
                        iconColor(icon), "");
        place=place.identified(java.util.UUID.randomUUID().toString(),"",null);
        AtlasContent.get().addPlace(place);
        AtlasContent.get().saveAuthored();
        clearSelection();selectedPlace=place;drawerOpen=true;drawerSection=UiSection.INSPECTOR;
        rebuildButtons();
        message("已添加 " + name + "（图标 " + place.icon() + "）"
                + (region.isEmpty() ? "" : " · 区域 " + region));
    }

    /** 生成该层未被占用的地点名（地点 key = 维度|层|名字，重名会互相覆盖：曾导致"放路标把旧路标顶掉"）。 */
    private String uniquePlaceName(String prefix, int layer) {
        java.util.List<AtlasPlace> existing = AtlasContent.get().placesAt(dimension, layer);
        int index = existing.size() + 1;
        while (index < 9999) {
            String candidate = prefix + index;
            boolean taken = false;
            for (AtlasPlace place : existing) {
                if (place.name().equals(candidate)) {
                    taken = true;
                    break;
                }
            }
            if (!taken) {
                return candidate;
            }
            index++;
        }
        return prefix + Long.toString(System.nanoTime(), 36);
    }

    /** 每个预设素材给一个默认颜色（自定义图标用中性色）。 */
    private static int iconColor(String icon) {
        return switch (icon) {
            case "town" -> 0x8C4A44;
            case "village" -> 0x9A6B3F;
            case "camp" -> 0x6B7A3F;
            case "tower" -> 0x5A5A6E;
            case "ruin" -> 0x7A6A55;
            case "shop" -> 0xA8874F;
            case "quest" -> 0xD4A64A;
            case "danger" -> 0xA8322D;
            case "portal" -> 0x3E6E9E;
            case "flag" -> 0x8C4A44;
            case "tree" -> 0x5F7A4C;
            case "forest" -> 0x4F6B3A;
            case "mountain" -> 0x8B8B84;
            case "bridge" -> 0x8C6F52;
            case "gate" -> 0x6B4A2A;
            default -> 0x5A4632;
        };
    }

    /** 该坐标落在哪个区域的 id（用于把新元素自动归属到区域，实现"解锁后才可见"）。 */
    private String currentRegionId(double worldX, double worldZ) {
        AtlasRegion region = AtlasContent.get().regionInnermostAt(dimension, editLayer, worldX, worldZ);
        return region == null ? "" : region.id();
    }

    private void addRegionPoint(double worldX, double worldZ) {
        pendingRegion.add(new double[]{worldX, worldZ});
        message("区域顶点 " + pendingRegion.size() + "（回车闭合成区域）");
    }

    /** 新多边形是否"主要落在"该区域内部（中心点在内，或过半顶点在内）——用于父子归属判定。 */
    private boolean mostlyInside(AtlasRegion region, List<double[]> points) {
        if (points.isEmpty()) {
            return false;
        }
        double centerX = 0.0D;
        double centerZ = 0.0D;
        for (double[] point : points) {
            centerX += point[0];
            centerZ += point[1];
        }
        if (region.contains(centerX / points.size(), centerZ / points.size())) {
            return true;
        }
        int inside = 0;
        for (double[] point : points) {
            if (region.contains(point[0], point[1])) {
                inside++;
            }
        }
        return inside * 2 >= points.size();
    }

    /** 区域嵌套深度（顶层=0，带环保护）。 */
    private int regionDepth(AtlasRegion region) {
        int depth = 0;
        String parent = region.parent();
        java.util.Set<String> visited = new java.util.HashSet<>();
        while (parent != null && !parent.isEmpty() && depth < 8 && visited.add(parent)) {
            depth++;
            AtlasRegion ancestor = AtlasContent.get().regionById(parent);
            parent = ancestor == null ? "" : ancestor.parent();
        }
        return depth;
    }
    private void cancelDrawing() {
        pendingRegion.clear();
        brushDragging = false;
        brushTrail.clear();
        tool = Tool.SELECT;
        rebuildButtons();
    }

    private void finishRegion() {
        if (pendingRegion.size() < 3) {
            message("区域至少需要三个顶点");
            return;
        }
        // id 用"命名空间"：子区域 = 父id/子名；顶层用碰撞探测的 region_N（P0-1，绝不复用已存在 id）
        double centerX = 0.0D;
        double centerZ = 0.0D;
        for (double[] point : pendingRegion) {
            centerX += point[0];
            centerZ += point[1];
        }
        centerX /= pendingRegion.size();
        centerZ /= pendingRegion.size();
        AtlasContent content = AtlasContent.get();
        // 落在已有区域里 → 自动成为它的子区域（取**最内层**的那个；不再要求 mapArea，
        // 否则 mapArea=false 的旧大区域会让"在它里面再画一个"被判成同层重叠而画不出来）
        AtlasRegion parent = null;
        int parentDepth = -1;
        for (AtlasRegion candidate : content.regionsAt(dimension, editLayer)) {
            if (!EditorBoundary.encloses(candidate.outline(), pendingRegion)) {
                continue;
            }
            int depth = regionDepth(candidate);
            boolean better = depth > parentDepth
                    || (depth == parentDepth && parent != null && candidate.mapArea() && !parent.mapArea());
            if (better) {
                parent = candidate;
                parentDepth = depth;
            }
        }
        String id;
        String name;
        if (parent != null) {
            int n = content.childrenOf(parent.id()).size() + 1;
            name = parent.name() + " · 分区 " + n;
            id = parent.id() + "/" + n;
            while (content.regionById(id) != null) {
                n++;
                id = parent.id() + "/" + n;
                name = parent.name() + " · 分区 " + n;
            }
        } else {
            if (editLayer != 0) { message("请回到地表 0 层创建大区域"); return; }
            id = content.nextRegionId(dimension, editLayer);
            name = "区域 " + id.substring("region_".length());
        }
        AtlasRegion region = new AtlasRegion(id, name, dimension, editLayer, new ArrayList<>(pendingRegion),
                0x5A4632, 0x7C8C5A, 40, name, centerX, centerZ, true,
                AtlasRegion.UNLOCK_LICENSE, id, false, "", new ArrayList<>(),
                parent == null ? "" : parent.id(), parent == null, true);   // 分层锁：子区域默认锁定即隐藏内容
        AtlasRegion conflict = content.overlapsSibling(region);
        if (conflict != null && parent == null && EditorBoundary.encloses(conflict.outline(), pendingRegion)) {
            // 兜底：确实画在某个区域里面（例如凹形/中心点落在外面）→ 认它当父，而不是拒绝
            parent = conflict;
            int n2 = content.childrenOf(parent.id()).size() + 1;
            name = parent.name() + " · 分区 " + n2;
            id = parent.id() + "/" + n2;
            while (content.regionById(id) != null) {
                n2++;
                id = parent.id() + "/" + n2;
                name = parent.name() + " · 分区 " + n2;
            }
            region = new AtlasRegion(id, name, dimension, editLayer, new ArrayList<>(pendingRegion),
                    0x5A4632, 0x7C8C5A, 40, name, centerX, centerZ, true,
                    AtlasRegion.UNLOCK_LICENSE, id, false, "", new ArrayList<>(),
                    parent.id(), false, true);
            conflict = content.overlapsSibling(region);
        }
        if (conflict != null) {
            message("与已有区域「" + conflict.name() + "」重叠，已取消（同层区域不允许重叠；"
                    + "要嵌套请把新区域整个画在它里面）");
            pendingRegion.clear();
            return;
        }
        content.addRegion(region);
        content.saveAuthored();
        if (parent != null) {
            message("已创建子区域「" + name + "」（父：" + parent.name() + "）");
        } else {
            message("已创建大区域「" + name + "」（许可证 id 同名；它是「地图可移动范围」的单位）");
        }
        cancelDrawing();
    }

    /** 作者预览：右键区域切换"已解锁/未解锁"。 */
    private void toggleRegionAt(double worldX, double worldZ) {
        AtlasRegion region = AtlasContent.get().regionInnermostAt(dimension, viewLayer, worldX, worldZ);
        if (region == null) {
            message("这里没有区域");
            return;
        }
        AtlasUnlocks.toggle(region.id());
        message(region.id() + (AtlasUnlocks.isUnlocked(region.id()) ? " → 已解锁" : " → 已锁定"));
    }

    private void addWaypoint(double worldX, double worldZ) {
        AtlasMapData data = AtlasStorage.get(dimension);
        String name = "路标 " + data.nextWaypointIndex();
        data.addWaypoint(name, worldX, worldZ);
        AtlasStorage.markDirty();
        message("已添加路标：" + name);
    }

    private void deleteHovered() {
        if (hoveredPlace != null) {
            AtlasContent.get().removePlace(hoveredPlace);
            AtlasContent.get().saveAuthored();
            message("已删除：" + hoveredPlace.name());
            hoveredPlace = null;
        } else if (hoveredWaypoint != null) {
            AtlasStorage.get(dimension).removeWaypoint(hoveredWaypoint);
            AtlasStorage.markDirty();
            message("已删除路标：" + hoveredWaypoint.name());
            hoveredWaypoint = null;
        }
    }

    /** 界面内反馈（不用退出去看聊天栏）。 */
    private String toast = "";
    private long toastUntil;

    private void message(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        toast = text;
        toastUntil = System.currentTimeMillis() + 5000L;
        LOGGER.info("[BiyiAtlas] {}", text);
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.literal("[避役图志] " + text), false);
        }
    }

    /** 画布底部的操作提示。 */
    private void renderToast(GuiGraphics graphics) {
        if (toast.isEmpty() || System.currentTimeMillis() > toastUntil) {
            return;
        }
        int maxWidth = drawerOpen ? uiFrame().drawer().x()-MARGIN-8 : this.width-MARGIN*2;
        if(maxWidth<60)return;
        int boxWidth = Math.min(maxWidth, this.font.width(toast) + 22);
        int x = MARGIN;
        int y = this.height - 46;
        drawNineSlice(graphics, UI_FRAME, x, y, boxWidth, 22, 8);
        graphics.drawString(this.font, trimToWidth(toast, boxWidth - 14), x + 7, y + 7, AtlasMapChrome.TEXT, false);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if(revealing()){
            if(keyCode==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE||keyCode==org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE||keyCode==org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER){skipReveal();return true;}
            if(AtlasKeys.OPEN.matches(keyCode,scanCode)){onClose();return true;}
            return true;
        }
        if(benchMenu!=null&&keyCode==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE){
            closeBenchMenu();arrangeUi();return true;
        }
        if(benchMenu==EditorWorkbench.Action.PUBLISH||benchMenu==EditorWorkbench.Action.MCP)return true;
        if(authorMode&&hasControlDown()&&(keyCode==org.lwjgl.glfw.GLFW.GLFW_KEY_Z||keyCode==org.lwjgl.glfw.GLFW.GLFW_KEY_Y)){
            moveEditHistory(keyCode==org.lwjgl.glfw.GLFW.GLFW_KEY_Y||hasShiftDown());return true;
        }
        if (!authorMode && AtlasKeys.OPEN.matches(keyCode, scanCode)) {
            onClose();
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_C) {
            centerOnPlayer();
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_DELETE && authorMode && hasSelection()) {
            deleteSelection();
            return true;
        }
        // E = 编辑当前选中元素（作者）
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_E && authorMode && hasSelection()) {
            openEditForSelection();
            return true;
        }
        // 区域解锁快捷键：U = 解锁/锁定；G = 生成许可证（作用于选中区域，否则作用于当前大区域）
        if (authorMode && (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_U
                || keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_G)) {
            AtlasRegion target = selectedRegion != null ? selectedRegion : viewArea;
            if (target == null) {
                message("先用 U/G 前：在区域树里点一个区域，或把视图切到某个已解锁大区域");
                return true;
            }
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_U) {
                AtlasUnlocks.toggle(target.id());
                message(target.name() + (AtlasUnlocks.isUnlocked(target.id()) ? " → 已解锁" : " → 已锁定"));
            } else {
                requestLicense(target.id());
            }
            rebuildButtons();
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_T && authorMode && selectedWaypoint != null) {
            WaypointType next = selectedWaypoint.waypointType().next();
            AtlasWaypoint updated = new AtlasWaypoint(selectedWaypoint.name(), next.name(),
                    selectedWaypoint.layer(), selectedWaypoint.x(), selectedWaypoint.z(), next.icon(),
                    selectedWaypoint.description());
            AtlasStorage.get(dimension).replaceWaypoint(selectedWaypoint, updated);
            selectedWaypoint = updated;
            AtlasStorage.markDirty();
            AtlasStorage.flush();
            message("路标类型改为：" + next.label());
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_L && authorMode && hasSelection()) {
            int delta = hasShiftDown() ? -1 : 1;
            moveSelectionLayer(delta);
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_BRACKET) {
            cycleDimension(-1);
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_BRACKET) {
            cycleDimension(1);
            return true;
        }
        // 层切换：PageUp/PageDown 切换查看层；作者模式下 Shift+PageUp/PageDown 切换编辑层
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP) {
            if (hasShiftDown() && authorMode) {
                editLayer++;
                viewLayer = editLayer;
                message("编辑层：" + editLayer);
            } else {
                viewLayer++;
                message("查看层：" + viewLayer);
            }
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN) {
            if (hasShiftDown() && authorMode) {
                editLayer--;
                viewLayer = editLayer;
                message("编辑层：" + editLayer);
            } else {
                viewLayer--;
                message("查看层：" + viewLayer);
            }
            return true;
        }
        if (authorMode) {
            if (keyCode >= org.lwjgl.glfw.GLFW.GLFW_KEY_1 && keyCode <= org.lwjgl.glfw.GLFW.GLFW_KEY_6 && keyCode != org.lwjgl.glfw.GLFW.GLFW_KEY_4) {
                if (!pendingRegion.isEmpty() || brushDragging) {
                    message("请先完成或取消当前绘制");
                    return true;
                }
                tool = switch (keyCode) {
                    case org.lwjgl.glfw.GLFW.GLFW_KEY_2 -> Tool.PLACE;
                    case org.lwjgl.glfw.GLFW.GLFW_KEY_3 -> Tool.TELEPORT;
                    case org.lwjgl.glfw.GLFW.GLFW_KEY_5 -> Tool.WAYPOINT;
                    case org.lwjgl.glfw.GLFW.GLFW_KEY_6 -> Tool.REGION;
                    default -> Tool.SELECT;
                };
                rebuildButtons();
                message("当前工具：" + tool.label);
                return true;
            }
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER
                    || keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER) {
                if (tool == Tool.REGION) {
                    finishRegion();
                }
                return true;
            }
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_E) {
                com.biyi.atlas.net.PublishClient.exportProject("shared",false);
                return true;
            }
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
                    && (tool != Tool.SELECT || !pendingRegion.isEmpty())) {
                cancelDrawing();
                message("已取消当前绘制");
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static final EditorDraft suspended = new EditorDraft();

    @Override
    public void removed() {
        if (this instanceof EditorAtlasScreen && !pendingRegion.isEmpty()) {
            suspended.save(minecraft.level, minecraft.getConnection(), new EditorDraft.Geometry(
                    dimension.toString(), editLayer, tool.name(), regionBrush.name(),
                    centerX, centerZ, pixelsPerBlock, pendingRegion));
        }
        super.removed();
    }

    @Override
    public void onClose() {
        revealRegion=null;AtlasUnlockReveal.clear();
        // Exploration has its own dirty timer and logout flush. Never compress the
        // whole exploration database on the render thread just for closing M.
        if (authorMode) AtlasContent.get().saveAuthored();
        super.onClose();
    }

    /** 作者模式下的编辑工具。 */
    private enum Tool {
        SELECT("选择"),
        PLACE("地点"),
        TELEPORT("传送点"),
        WAYPOINT("路标"),
        REGION("区域"),
        UNLOCK("解锁开关"),
        AUTHOR_WAYPOINT("作者路标");

        final String label;

        Tool(String label) {
            this.label = label;
        }
    }

    // ============================================================ 面板渲染（重建）

    private void renderPanels(GuiGraphics g) {
        if(drawerOpen){
            var frame=uiFrame();var dock=frame.drawer();
            AtlasUiTheme.panel(g,dock.x(),dock.y(),dock.width(),dock.height());
            g.drawString(font,sectionName(drawerSection),dock.x()+10,dock.y()+10,AtlasMapChrome.BRASS,false);
            String detail=switch(drawerSection){
                case INSPECTOR->selectedRegion!=null?shortRegionLabel(selectedRegion):hasSelection()?selectedTitle():"在地图上选择一个对象";
                case REGIONS->authorMode?(selectedRegion==null?"点选对象查看属性":"当前："+selectedRegion.name()):"选择已开放的地图范围";
                case TOOLS->"选图标后右键放置";
                case WAYPOINT->"点击定位，星号可置顶";
                case VIEW->"层 "+viewLayer+" · "+dimension.getPath();
                case SETTINGS->"当前实例的显示偏好";
                case AI->AtlasAiBridge.connectionStatus();
                default->"";
            };
            g.drawString(font,trimToWidth(detail,dock.width()-20),dock.x()+10,dock.y()+25,AtlasMapChrome.TEXT,false);
            if(drawerSection==UiSection.INSPECTOR&&hasSelection()){
                g.drawString(font,trimToWidth(selectionDescription(),dock.width()-20),dock.x()+10,dock.y()+37,AtlasMapChrome.MUTED,false);
            }
            AtlasMapChrome.rule(g,dock.x()+9,dock.x()+dock.width()-9,frame.contentTop()-5);
            if(drawerMaxScroll>0){
                int track=frame.contentBottom()-frame.contentTop();
                int thumb=Math.max(12,track*track/(track+drawerMaxScroll));
                int y=frame.contentTop()+(track-thumb)*drawerScroll/Math.max(1,drawerMaxScroll);
                AtlasUiTheme.rect(g,dock.x()+dock.width()-5,y,2,thumb,0xFF8C9A94);
            }
        }
        if(drawerOpen&&drawerSection==UiSection.AI){
            var dock=uiFrame().drawer();int y=uiFrame().contentTop();
            for(String line:AtlasAiBridge.infoLines()){
                g.drawString(font,trimToWidth(line,dock.width()-20),dock.x()+10,y,AtlasMapChrome.MUTED,false);y+=14;
            }
        }
        renderToast(g);
        for(var button:buttons)if(button.visible&&!button.popupControl)renderButton(g,button);
        renderBenchPopup(g);
        for(var button:buttons)if(button.visible&&button.popupControl)renderButton(g,button);
        for(var button:buttons)if(button.visible&&(benchPopup==null||button.popupControl)&&button.hit(lastMouseX,lastMouseY)
                &&(button.icon!=null||font.width(button.label)>button.w-8)){
            g.renderTooltip(font,Component.literal(button.label),(int)lastMouseX,(int)lastMouseY);break;
        }
    }

    private void renderBenchPopup(GuiGraphics g){
        if(benchPopup==null)return;
        var popup=benchPopup;
        int x=popup.x(),y=popup.y(),w=popup.width();
        if(benchMenu==EditorWorkbench.Action.PUBLISH||benchMenu==EditorWorkbench.Action.MCP)
            g.fill(0,0,width,height,0x560f1c19);
        AtlasUiTheme.panel(g,x,y,w,popup.height());
        String title=switch(benchMenu){
            case TREE->"区域树";case TOOLS->"参考地图预览";case DRAW->"绘制对象";
            case PUBLISH->"玩家地图  /  2.5D";case MCP->"MCP 连接详情";default->"";
        };
        if(benchMenu!=EditorWorkbench.Action.PUBLISH)g.drawString(font,title,x+7,y+7,AtlasMapChrome.BRASS,false);
        if(benchMenu==EditorWorkbench.Action.DRAW&&drawTarget!=Tool.SELECT){
            g.hLine(x+7,x+w-8,y+66,0xff46574b);
            g.drawString(font,"笔刷",x+7,y+68,AtlasMapChrome.MUTED,false);
        }else if(benchMenu==EditorWorkbench.Action.PUBLISH){
            var target=publishArea();
            String id=target==null?"":target.id();
            String name=target==null?"请先选择一个大区域":target.name();
            String sync=com.biyi.atlas.net.PublishClient.terrainStatus(id);
            boolean style=AtlasMapSession.matches(id)&&AtlasMapSession.stylePending();
            String online=target==null?"—":AtlasMapSession.playerVersion(id);
            String draft=target==null?"—":AtlasMapSession.draftStatus(id);
            String hint=style?"待更新风格 · "+AtlasMapSession.draftStyle().name():"发布整个大区域 · 不含参考图和局部 3D 模型";
            if(!sync.isBlank()&&!AtlasMapSession.collecting(id))hint=sync;
            AtlasUiTheme.rect(g,x+1,y+1,w-2,20,0xff354638);
            g.drawString(font,title,x+8,y+7,0xfff6eedf,false);
            name=trimToWidth(name,w-font.width(title)-26);
            g.drawString(font,name,x+w-9-font.width(name),y+7,0xffb6e4ce,false);
            g.drawString(font,"玩家版本",x+9,y+30,AtlasMapChrome.MUTED,false);
            g.drawString(font,trimToWidth(online,w-66),x+56,y+30,online.startsWith("仅有高度数据")?0xffffba96:AtlasMapChrome.JADE,false);
            g.drawString(font,"采集草稿",x+9,y+46,AtlasMapChrome.MUTED,false);
            g.drawString(font,trimToWidth(draft,w-66),x+56,y+46,AtlasMapChrome.JADE,false);
            g.hLine(x+9,x+w-10,y+61,0xff46574b);
            g.drawString(font,trimToWidth(hint,w-18),x+9,y+69,AtlasMapChrome.TEXT,false);
            g.drawString(font,trimToWidth(switch(publishStep){
                case NO_AREA -> "从区域树选择要发布的大区域";
                case BUSY -> "正在提交，请等待服务端确认";
                case PUBLISH -> "发布后将替换玩家地图";
                case PAUSE -> "采集在后台继续，可以返回编辑";
                case STYLE -> "沿用已发布地形，不重新采集";
                case COLLECT -> "采集完成后可发布 · 只改风格无需重新采集";
            },w-18),x+9,y+81,AtlasMapChrome.MUTED,false);
        }else if(benchMenu==EditorWorkbench.Action.MCP){
            int lineY=y+22;
            g.drawString(font,AtlasAiBridge.connectionStatus(),x+7,lineY,AtlasMapChrome.MUTED,false);
            lineY+=13;
            if(selectedRegion!=null){
                g.drawString(font,font.plainSubstrByWidth("选区 · "+selectedRegion.name(),w-14),x+7,lineY,AtlasMapChrome.MUTED,false);
                lineY+=13;
            }
            for(var line:AtlasAiBridge.infoLines()){
                if(lineY>y+101)break;
                g.drawString(font,font.plainSubstrByWidth(line,w-14),x+7,lineY,AtlasMapChrome.MUTED,false);lineY+=13;
            }
        }
    }
    private String selectedTitle(){
        if(selectedPlace!=null)return selectedPlace.name();
        if(selectedRegion!=null)return selectedRegion.name();
        if(selectedWaypoint!=null)return selectedWaypoint.name();
        return "未选对象";
    }
    protected static String shortRegionLabel(AtlasRegion region){
        String label=region.labelText()==null||region.labelText().isBlank()?region.name():region.labelText();
        var parent=AtlasContent.get().regionById(region.parent());
        if(parent!=null&&label.startsWith(parent.name()+" · "))label=label.substring(parent.name().length()+3);
        return label;
    }
    private String selectionDescription(){
        if(selectedPlace!=null)return selectedPlace.category()+" · "+selectedPlace.coordinates();
        if(selectedWaypoint!=null)return selectedWaypoint.description().isEmpty()?"路标":selectedWaypoint.description();
        if(selectedRegion!=null)return (selectedRegion.isChild()?"子区域":"大区域")+" · "+(AtlasUnlocks.isVisible(selectedRegion.id())?"已开放":"未开放");
        return "选择下方操作";
    }

    /** 点选元素后弹出的信息窗：名称、类型、坐标、描述 + 操作按钮。 */
    private void addSelectionButtons() {
        buildingSection=UiSection.INSPECTOR;
        if (!hasSelection()) {
            return;
        }
        int x = MARGIN + 8;
        int y = 0;
        int y2 = y + 20;
        if (selectedWaypoint != null) {
            final AtlasWaypoint target = selectedWaypoint;
            buttons.add(new AtlasButton(x, y, 62, 16, "定位", null,
                    () -> setCenter(target.x(), target.z())));
            if(!authorMode)buttons.add(new AtlasButton(x + 66, y, 62, 16, "追踪", null, () -> {
                AtlasTracker.set(new AtlasTracker.Target(target.name(), dimension, target.x(), target.z(),
                        target.waypointType().rgb(), target.waypointType() == WaypointType.TELEPORT));
                message("开始追踪：" + target.name());
            }));
            if (authorMode) {
                buttons.add(new AtlasButton(x + 132, y, 62, 16, "传送", null, () -> teleportTo(target)));
                buttons.add(new AtlasButton(x, y2, 96, 16, "编辑信息", null, this::openEditForSelection));
                buttons.add(new AtlasButton(x + 100, y2, 60, 16, "删除", null, this::deleteSelection));

            }
        } else if (selectedPlace != null) {
            final AtlasPlace target = selectedPlace;
            if(!authorMode)buttons.add(new AtlasButton(x, y, 62, 16, "追踪", null, () -> {
                AtlasTracker.trackPlace(target);
                message("开始追踪：" + target.name());
            }));
            if (authorMode) {
                buttons.add(new AtlasButton(x + 64, y, 70, 16, "传送到此", null, ()->teleportMarker(target,true)));
                buttons.add(new AtlasButton(x + 136, y, 70, 16, "编辑信息", null, this::openEditForSelection));
                buttons.add(new AtlasButton(x + 166, y, 60, 16, "层 +1", null, () -> moveSelectionLayer(1)));
                buttons.add(new AtlasButton(x + 230, y, 60, 16, "层 -1", null, () -> moveSelectionLayer(-1)));
                buttons.add(new AtlasButton(x + 294, y, 60, 16, "删除", null, this::deleteSelection));

            }
        } else if (selectedRegion != null) {
            final AtlasRegion target = selectedRegion;
            // 玩家侧：查看区域信息；所有编辑按钮都在 authorMode 里
            if(!authorMode){
            buttons.add(new AtlasButton(x, y, 92, 16, "进入该区域", null,
                    () -> switchViewArea(currentRegion(target.id()))));
            }
            if (authorMode) {
                buttons.add(new AtlasButton(x + 132, y2, 50, 16, "编辑信息", null,
                        this::openEditForSelection));
                // 顶点拖拽编辑：按住顶点拖动改形状；点到边中点=插顶点；Shift+点顶点=删顶点
                buttons.add(new AtlasButton(x + 188, y2, 50, 16,
                        vertexEditRegion != null && vertexEditRegion.id().equals(target.id()) ? "顶点✔" : "编辑顶点",
                        null, () -> {
                    AtlasRegion current = currentRegion(target.id());
                    vertexEditRegion = vertexEditRegion != null && vertexEditRegion.id().equals(current.id())
                            ? null : current;
                    vertexDragIndex = -1;
                    message(vertexEditRegion == null ? "已退出顶点编辑"
                            : "顶点编辑：拖顶点改形状 · 点边中点插入 · Shift+点顶点删除");
                    rebuildButtons();
                }));

                if(target.isChild())buttons.add(new AtlasButton(x + 162, y2+20, 98, 16, "3D 编辑与采样", null, () -> { if(minecraft.player!=null && minecraft.player.isCreative() && AtlasAuthoring.confirmed() && minecraft.level!=null && target.dimension().equals(minecraft.level.dimension().location())) minecraft.setScreen(new RegionModelScreen(this,target)); else message("请在区域所在维度以作者身份打开"); }));
                if(target.isChild())drawerAction("局部楼层",()->minecraft.setScreen(new RegionFloorsScreen(this,target.id(),this::applyRegion)));
                if(target.isChild())buttons.add(new AtlasButton(x + 84, y2+20, 76, 16, "实景标注", null, () -> {
                    if (minecraft.level == null || !target.dimension().equals(minecraft.level.dimension().location())) {
                        message("请先进入这个区域所在的维度");
                        return;
                    }
                    if (minecraft.player != null && minecraft.player.isCreative() && AtlasAuthoring.confirmed())
                        minecraft.setScreen(new SpatialEditorScreen(this, target.id(), this::applyRegion));
                    else message("实景标注需要创造模式和作者权限");
                }));
                if(!target.isChild()&&!target.mapArea())
                    drawerAction("设为地图范围",()->toggleRegionMapArea(target.id()));
                if (!target.defaultUnlocked() && AtlasRegion.UNLOCK_LICENSE.equals(target.unlockType())) {
                    buttons.add(new AtlasButton(x, y2, 60, 16,
                            AtlasUnlocks.isUnlocked(target.id()) ? "锁定区域" : "解锁区域", null, () -> {
                        AtlasUnlocks.toggle(target.id());
                        rebuildButtons();
                    }));
                    buttons.add(new AtlasButton(x + 66, y2, 60, 16, "生成许可证", null,
                            () -> requestLicense(target.id())));
                }
                buttons.add(new AtlasButton(x + 300, y, 44, 16, "删除", null, () -> {
                    AtlasRegion current = currentRegion(target.id());
                    int childCount = AtlasContent.get().descendantsOf(target.id()).size();
                    if (childCount > 0 && !target.id().equals(confirmRegionDelete)) {
                        confirmRegionDelete = target.id();
                        message("「" + current.name() + "」有 " + childCount + " 个子区域会一起删除，再点一次确认");
                        return;
                    }
                    confirmRegionDelete = null;
                    deleteSelection();
                    rebuildButtons();
                }));
            }
        }
    }
}
