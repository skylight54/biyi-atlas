package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.ReleasedRegionModel;
import com.biyi.atlas.net.RegionModelDownload;
import com.biyi.atlas.net.AtlasNetwork;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenCustomHashMap;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import org.lwjgl.glfw.GLFW;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static com.biyi.atlas.client.ModelWorkbenchLayout.Item.*;

/** Local authoring sample. Coordinates in selections refer to the world, independently of the camera. */
public final class RegionModelScreen extends Screen {
    private final Screen parent;
    private final AtlasRegion area;
    private final boolean viewer;
    private final AtlasViewSwitcher views;
    private Map<BlockPos,BlockState> blocks=new LinkedHashMap<>();
    private List<BlockPos> visible=new ArrayList<>();
    private static final class Building {
        UUID id=UUID.randomUUID();
        String name="建筑", description="";
        BlockPos entrance;
        final Set<BlockPos> cells=new HashSet<>();
    }
    private List<Building> buildings=new ArrayList<>();
    private Building selected;
    private EditBox buildingName;
    private enum Tool { SELECT, BOX, ADD, ERASE, ENTRANCE }
    private Tool tool=Tool.SELECT;
    private AtlasMapChrome.Control boxTool,addTool,eraseTool,undoTool;
    private final Deque<SelectionEdit> undo=new ArrayDeque<>();
    private record SelectionEdit(Building building, Set<BlockPos> cells, Tool action, BlockPos previousEntrance){
        SelectionEdit(Building building,Set<BlockPos> cells,Tool action){this(building,cells,action,null);}
    }
    private Set<BlockPos> stroke;
    private Building strokeBuilding;
    private double strokeX,strokeY;
    private float panX,panY;
    private static final int[] BRUSH_RADII={0,4,8};
    private int brushSize;
    private AtlasMapChrome.Control captureButton,brushTool,sliceTool,saveModelButton,publishModelButton,previewToggle;
    private final ModelWorkspaceStatus workspace=new ModelWorkspaceStatus();
    private static final Set<Path> WRITING_DRAFTS=new HashSet<>();
    private enum WriteAction { SAVE, PUBLISH }
    private WriteAction writing;
    private boolean inspectedWorkspace;
    private EditBox sliceHeight;
    private RegionModelMesh sliceMesh=new RegionModelMesh();
    private record SavedFloor(RegionModelFloor.Volume volume,RegionModelMesh mesh){}
    private SavedFloor spareFloor;
    private void discardFloor(){
        if(spareFloor!=null){spareFloor.mesh.close();spareFloor=null;}
    }
    private List<BlockPos> sliceFaces=List.of();
    private Integer cutY;
    private final Vector3f sliceMax=new Vector3f();

    private AtlasMapChrome.Control objectsButton,locateButton,entranceButton,removeEntranceButton,trackEntranceButton,closeDetailsButton,returnMapButton,resetViewButton;
    private final AtlasDetailsCard detailsCard=new AtlasDetailsCard();
    private Building entranceFocusPending;
    private boolean entrancePin;
    private EditBox objectSearch;
    private boolean objectsOpen;
    private int objectOffset;
    private List<Building> objectResults=List.of();
    private BlockPos locateAnchor;
    private static final int OBJECT_WIDTH=151,OBJECT_ROW=17;
    private ModelWorkbenchLayout authorLayout;

    private int toolbarHeight(){return preview?25:authorLayout.height();}
    private int objectsTop(){return toolbarHeight()+2;}
    private int objectRows(){return Math.max(1,Math.min(10,(height-objectsTop()-61)/OBJECT_ROW));}
    private int shownObjectRows(){return Math.max(1,Math.min(objectRows(),objectResults.size()));}
    private boolean inObjectPanel(double x,double y){
        return objectsOpen && x>=4 && x<OBJECT_WIDTH+4 && y>=objectsTop()
                && y<objectsTop()+29+shownObjectRows()*OBJECT_ROW;
    }
    private void toggleObjects(){
        if(objectsOpen){closeObjects();return;}
        finishStroke();tool=Tool.SELECT;first=null;floorMenu.dismiss();objectsOpen=true;
        if(compactAuthorCanvas())select(null);
        objectSearch.setY(objectsTop()+5);objectSearch.setValue("");refreshObjects();
        objectSearch.visible=true;setFocused(objectSearch);objectSearch.setFocused(true);
    }
    private void closeObjects(){
        objectsOpen=false;objectResults=List.of();objectOffset=0;
        if(objectSearch!=null){
            objectSearch.visible=false;objectSearch.setFocused(false);
            if(getFocused()==objectSearch)setFocused(null);
        }
    }
    private boolean inModelView(BlockPos pos){
        if(floorVolume!=null)return floorReady&&floorVolume.contains(pos);
        return cutY==null || pos.getY()<=cutY;
    }
    private String objectName(Building building){return building.name.isBlank()?"未命名建筑":building.name;}
    private void refreshObjects(){
        if(!objectsOpen)return;
        String query=objectSearch.getValue().strip().toLowerCase(Locale.ROOT);
        objectResults=buildings.stream()
                .filter(b->objectName(b).toLowerCase(Locale.ROOT).contains(query))
                .filter(b->b.cells.stream().anyMatch(this::inModelView))
                .sorted(Comparator.comparing(this::objectName,String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(b->b.id)).toList();
        objectOffset=Math.min(objectOffset,Math.max(0,objectResults.size()-objectRows()));
    }
    private void drawObjects(GuiGraphics g,int mx,int my){
        int top=objectsTop(),rows=shownObjectRows();
        AtlasMapChrome.panel(g,4,top,OBJECT_WIDTH,29+rows*OBJECT_ROW);
        if(objectResults.isEmpty()){
            g.drawString(font,objectSearch.getValue().isBlank()?"当前视图没有建筑标注":"没有匹配的建筑",11,top+27,0xffc0d0c8);
            return;
        }
        for(int n=0;n<rows && n+objectOffset<objectResults.size();n++){
            var b=objectResults.get(n+objectOffset);
            int y=top+25+n*OBJECT_ROW;
            if(b==selected || mx>=5 && mx<OBJECT_WIDTH+3 && my>=y && my<y+OBJECT_ROW)
                g.fill(6,y,OBJECT_WIDTH+2,y+OBJECT_ROW,0xff3e5752);
            if(b==selected)g.fill(6,y+2,8,y+OBJECT_ROW-2,AtlasMapChrome.BRASS);
            g.drawString(font,font.plainSubstrByWidth(objectName(b),OBJECT_WIDTH-13),11,y+4,0xfff1e4c6,false);
        }
    }
    private void locateBuilding(Building building){
        if(building==null)return;
        var min=new Vector3f(Float.POSITIVE_INFINITY);
        var max=new Vector3f(Float.NEGATIVE_INFINITY);
        for(var pos:building.cells){
            if(!inModelView(pos))continue;
            float x=pos.getX()-origin.getX(),y=pos.getY()-origin.getY(),z=pos.getZ()-origin.getZ();
            min.set(Math.min(min.x,x),Math.min(min.y,y),Math.min(min.z,z));
            max.set(Math.max(max.x,x+1),Math.max(max.y,y+1),Math.max(max.z,z+1));
        }
        if(!Float.isFinite(min.x))return;
        var centerOfBuilding=new Vector3f(min).add(max).mul(.5f);
        double closest=Double.POSITIVE_INFINITY;BlockPos marker=null;
        for(var pos:building.cells){
            if(!inModelView(pos))continue;
            double distance=pos.distToCenterSqr(centerOfBuilding.x+origin.getX(),centerOfBuilding.y+origin.getY(),centerOfBuilding.z+origin.getZ());
            if(distance<closest){marker=pos;closest=distance;}
        }
        finishStroke();tool=Tool.SELECT;first=null;closeObjects();select(building);locateAnchor=marker;
        centerCamera(centerOfBuilding,modelExtent()/Math.max(8,min.distance(max))*.6f);
    }
    private void centerCamera(Vector3f point,float requestedZoom){
        zoom=net.minecraft.util.Mth.clamp(requestedZoom,1,4.5f);
        var delta=point.sub(modelCenter()).rotateY(yaw*net.minecraft.util.Mth.DEG_TO_RAD)
                .rotateX(pitch*net.minecraft.util.Mth.DEG_TO_RAD);
        float scale=modelScale();
        panX=-(Math.min(155,width-12)+4)/2f-delta.x*scale;
        panY=delta.y*scale;
        status="";
    }
    private Vector3f modelPoint(BlockPos pos){
        return new Vector3f(pos.getX()-origin.getX()+.5f,pos.getY()-origin.getY()+.5f,pos.getZ()-origin.getZ()+.5f);
    }
    private RegionModelFloor entranceFloor(BlockPos pos){
        if(!preview)return null;
        RegionModelFloor best=null;
        for(var option:floorOptions){
            var layer=option.layer();
            if(pos.getY()<layer.minY()||pos.getY()>layer.maxY()||
                    !option.region().contains(pos.getX()+.5,pos.getZ()+.5))continue;
            if(floorVolume!=null && option.equals(floorVolume.floor))return option;
            if(best==null || option.region().area()<best.region().area() ||
                    option.region().id().equals(best.region().id()) &&
                            (long)layer.maxY()-layer.minY()<(long)best.layer().maxY()-best.layer().minY())best=option;
        }
        return best;
    }
    private void locateEntrance(){
        if(selected==null||selected.entrance==null)return;
        var building=selected;
        var floor=entranceFloor(building.entrance);
        if(!Objects.equals(floor,floorVolume==null?null:floorVolume.floor))showFloor(floor);
        entranceFocusPending=building;
        if(floorVolume==null || floorReady)finishEntranceFocus();
    }
    private void finishEntranceFocus(){
        var building=entranceFocusPending;entranceFocusPending=null;
        if(building==null||building.entrance==null||!inModelView(building.entrance))return;
        select(building);locateAnchor=building.entrance;entrancePin=true;
        centerCamera(modelPoint(locateAnchor),Math.max(zoom,2.15f));
    }
    private void toggleEntranceTracking(){
        if(!viewer||!allowed()||selected==null||selected.entrance==null)return;
        if(AtlasTracker.trackingEntrance(area.id(),selected.id)){AtlasTracker.clear();return;}
        var floor=entranceFloor(selected.entrance);
        var target=AtlasTracker.buildingEntrance(objectName(selected),area.dimension(),
                new AtlasTracker.Entrance(selected.id,area.id(),selected.entrance,floor==null?"":floor.label()));
        AtlasTracker.set(target);
        if(AtlasTracker.target()==target){minecraft.setScreen(null);}
    }
    private void setEntrance(BlockPos pos){
        if(preview||selected==null||Objects.equals(selected.entrance,pos))return;
        remember(new SelectionEdit(selected,Set.of(),Tool.ENTRANCE,selected.entrance));
        selected.entrance=pos;tool=Tool.SELECT;
        workspace.edited();
        status=pos==null?"已移除建筑入口":"已设置建筑入口";
    }

    private AtlasMapChrome.Control floorButton,retryDownload;
    private final AtlasFloorMenu floorMenu=new AtlasFloorMenu();
    private boolean floorReady;
    private List<RegionModelFloor> floorOptions=List.of();
    private RegionModelFloor.Volume floorVolume;
    private CompletableFuture<Void> floorScan;
    private RegionModelFloor requestedFloor;
    private record MapCamera(float zoom,float x,float y){}
    private MapCamera wholeCamera;
    private static final int FLOOR_TOP=27;

    private void updateFloors(){
        if(!preview)return;
        floorOptions=modelFloors(area,viewer);
        if(floorVolume!=null && !floorOptions.contains(floorVolume.floor))showFloor(null);
        if(spareFloor!=null&&!floorOptions.contains(spareFloor.volume.floor))discardFloor();
        if(floorOptions.isEmpty())floorMenu.dismiss();
        if(floorMenu.open())positionFloorMenu();
        if(requestedFloor!=null && !blocks.isEmpty()){
            var target=requestedFloor;
            requestedFloor=null;
            floorOptions.stream().filter(option->option.region().id().equals(target.region().id()) &&
                    option.layer().number()==target.layer().number()).findFirst().ifPresentOrElse(this::showFloor,
                    ()->status="楼层已不可用");
        }
    }
    void focusFloorOnOpen(RegionModelFloor floor){requestedFloor=floor;}

    static List<RegionModelFloor> modelFloors(AtlasRegion area,boolean viewer){
        var options=new ArrayList<RegionModelFloor>();
        var owners=area.isChild()?List.of(area):childRegions(area);
        for(var owner:owners){
            if(viewer&&!AtlasVisibility.regionVisible(owner.id()))continue;
            var current=com.biyi.atlas.map.AtlasContent.get().regionById(owner.id());
            if(current==null)continue;
            for(var floor:viewer?AtlasServerContent.localFloors(current):current.localFloors())options.add(new RegionModelFloor(current,floor));
        }
        return List.copyOf(options);
    }
    private void showFloor(RegionModelFloor floor){
        floorMenu.dismiss();entranceFocusPending=null;closeObjects();setFocused(null);select(null);status="";
        if(floorVolume!=null&&floorVolume.floor.equals(floor))return;
        if(floorScan!=null){
            floorVolume.cancel();
            floorScan=null;
        }
        SavedFloor reuse=null;
        if(spareFloor!=null&&spareFloor.volume.floor.equals(floor)){
            reuse=spareFloor;
            spareFloor=null;
        }
        // Keep at most one completed floor. Author cuts and partially uploaded meshes are disposable.
        if(viewer&&floorVolume!=null&&floorReady&&!floorVolume.faces.isEmpty()
                &&sliceMesh.processed==floorVolume.faces.size()&&modelGeneration==resourceGeneration
                &&retainFloor(floorVolume.size(),sliceMesh.bufferBytes())){
            discardFloor();
            spareFloor=new SavedFloor(floorVolume,sliceMesh);
            sliceMesh=new RegionModelMesh();
        }else sliceMesh.close();
        if(floor==null){
            floorVolume=null;floorReady=false;
            if(wholeCamera!=null){zoom=wholeCamera.zoom;panX=wholeCamera.x;panY=wholeCamera.y;wholeCamera=null;}
        }else{
            if(wholeCamera==null)wholeCamera=new MapCamera(zoom,panX,panY);
            zoom=1;panX=panY=0;
            floorReady=reuse!=null;
            if(reuse==null){
                floorVolume=new RegionModelFloor.Volume(floor,blocks,origin);
                if(viewer)floorScan=floorVolume.prepare(blocks);
            }else{
                floorVolume=reuse.volume;
                sliceMesh=reuse.mesh;
                refreshObjects();
            }
        }
    }
    private static List<AtlasRegion> childRegions(AtlasRegion parent){
        return com.biyi.atlas.map.AtlasContent.get().regionsAt(parent.dimension(),0).stream()
                .filter(child->parent.id().equals(child.parent()))
                .sorted(Comparator.comparing(AtlasRegion::name).thenComparing(AtlasRegion::id)).toList();
    }
    static List<AtlasRegion> availableModels(AtlasRegion area){
        var sources=new ArrayList<AtlasRegion>();
        if(modelAvailable(area))sources.add(area);
        for(var child:childRegions(area))if(AtlasVisibility.regionVisible(child.id()) && modelAvailable(child))sources.add(child);
        return sources;
    }
    static boolean writingModel(AtlasRegion region){
        return WRITING_DRAFTS.contains(file(region,"model-workspace"));
    }
    static boolean hasModelData(AtlasRegion region){
        return writingModel(region)||Files.isRegularFile(file(region,"model-workspace"))||modelAvailable(region);
    }
    static boolean modelAvailable(AtlasRegion region){
        return AtlasServerContent.modelRevision(region.id())!=null||Files.isRegularFile(publishedFile(region));
    }
    private String layerTitle(){
        return floorVolume==null?area.name()+" · 0 层":floorVolume.floor.layer().name()+" · "+AtlasFloorMenu.number(floorVolume.floor.layer().number());
    }
    private void drawFloorMenu(GuiGraphics g,int mx,int my){
        floorMenu.draw(g,font,mx,my,index->{
            if(index==0)return new AtlasFloorMenu.Row("全区模型","0 层",floorVolume==null);
            var option=floorOptions.get(index-1);
            var layer=option.layer();
            return new AtlasFloorMenu.Row(option.label(),AtlasFloorMenu.number(layer.number())+" · Y "+layer.minY()+"–"+layer.maxY(),
                    floorVolume!=null&&option.equals(floorVolume.floor));
        });
    }
    private void positionFloorMenu(){
        floorMenu.position(4,FLOOR_TOP,Math.min(232,width-12),height-66,false,floorOptions.size()+1);
    }
    private void toggleSlice(){
        if(cutY!=null && sliceHeight.getValue().equals(cutY.toString())){
            clearSlice();
            return;
        }
        applySlice();
    }
    private void applySlice(){
        if(preview||pending!=null||blocks.isEmpty())return;
        final int y;
        try{y=Integer.parseInt(sliceHeight.getValue());}
        catch(NumberFormatException ex){status="剖切高度需要填写整数";return;}
        int minY=origin.getY()+(int)boxMin.y, maxY=origin.getY()+(int)boxMax.y-1;
        if(y<minY||y>maxY){status="剖切高度范围 "+minY+" ～ "+maxY;return;}
        sliceHeight.setValue(Integer.toString(y));
        if(y==maxY){clearSlice();return;}
        if(Objects.equals(cutY,y))return;
        finishStroke();
        cutY=y;first=null;hit=null;status="";refreshObjects();
        sliceMax.set(boxMax);sliceMax.y=y-origin.getY()+1;
        var faces=new ArrayList<BlockPos>();
        for(var pos:visible)if(pos.getY()<y)faces.add(pos);
        // Include the exposed plane, even for blocks that were entirely inside the full model.
        for(var pos:blocks.keySet())if(pos.getY()==y)faces.add(pos);
        sliceFaces=faces;
        sliceMesh.close();
    }
    private void clearSlice(){
        finishStroke();
        cutY=null;first=null;hit=null;sliceFaces=List.of();sliceMesh.close();refreshObjects();
    }
    private boolean sliceReady(){return cutY==null || sliceMesh.processed==sliceFaces.size();}


    private void activate(Tool next){
        finishStroke();
        tool=(tool==next)?Tool.SELECT:next;
        first=null;
        if(tool==Tool.BOX){select(null);status="在模型上点击建筑选区的两个对角";}
        else if(tool==Tool.ENTRANCE)status="点击这栋建筑的入口方块";
        else status="";
        setFocused(null);
    }
    private void remember(SelectionEdit edit){
        if(undo.size()==32)undo.removeLast();
        undo.push(edit);
    }
    private void finishStroke(){
        if(stroke==null)return;
        if(!stroke.isEmpty())remember(new SelectionEdit(strokeBuilding,stroke,tool));
        stroke=null;strokeBuilding=null;
    }
    private void undoSelection(){
        finishStroke();
        if(preview||undo.isEmpty())return;
        var edit=undo.pop();
        switch(edit.action){
            case BOX -> {buildings.remove(edit.building);select(null);}
            case ADD -> {edit.building.cells.removeAll(edit.cells);select(edit.building);}
            case ERASE -> {edit.building.cells.addAll(edit.cells);select(edit.building);}
            case ENTRANCE -> {edit.building.entrance=edit.previousEntrance;select(edit.building);}
            default -> throw new IllegalStateException("Unexpected selection edit");
        }
        workspace.edited();
        first=null;tool=Tool.SELECT;status="已撤销标注操作";refreshObjects();
    }
    private void paintAt(double x,double y){
        if(!overModel(x,y))return;
        int radius=BRUSH_RADII[brushSize];
        if(radius==0){paintCell(pick(x,y));return;}
        for(int v=-radius;v<=radius;v+=2)for(int u=-radius;u<=radius;u+=2)
            if(u*u+v*v<=radius*radius && overModel(x+u,y+v))paintCell(pick(x+u,y+v));
    }
    private void paintCell(BlockPos pos){
        if(pos==null)return;
        if(tool==Tool.ERASE && pos.equals(strokeBuilding.entrance)){status="请先移除或改设建筑入口";return;}
        boolean changed=tool==Tool.ADD
                ? buildingAt(pos)==null && strokeBuilding.cells.add(pos)
                : strokeBuilding.cells.size()>1 && strokeBuilding.cells.remove(pos);
        if(changed){stroke.add(pos);selectionBounds=null;workspace.edited();}
    }
    private boolean overModel(double x,double y){
        return y>=toolbarHeight() && y<height-23 && !inObjectPanel(x,y)
                && (selected==null || (preview?!detailsCard.contains(x,y):x<buildingName.getX()-5 || y>=authorDetailsBottom()));
    }
    private int authorDetailsBottom(){
        return objectsTop()+113+(selected.entrance==null?0:14);
    }
    private void select(Building building){
        if(building!=null && objectsOpen && compactAuthorCanvas())closeObjects();
        selected=null;selectionBounds=null;locateAnchor=null;entrancePin=false;
        detailsCard.reset();
        buildingName.setMaxLength(building==null?64:Math.max(64,building.name.length()));
        description.setMaxLength(building==null?180:Math.max(180,building.description.length()));
        buildingName.setValue(building==null?"":building.name);
        description.setValue(building==null?"":building.description);
        selected=building;
        if(building==null)setFocused(null);
    }
    private void closeDetails(){
        finishStroke();tool=Tool.SELECT;first=null;entranceFocusPending=null;status="";select(null);
    }
    private Building buildingAt(BlockPos pos){
        if(pos==null)return null;
        for(var building:buildings)if(building.cells.contains(pos))return building;
        return null;
    }
    private BlockPos origin=BlockPos.ZERO, first, hit;
    private static final float DEFAULT_YAW=40,DEFAULT_PITCH=32;
    private float yaw=DEFAULT_YAW,pitch=DEFAULT_PITCH,zoom=1;
    private EditBox cutoff,captureMaxY,description;
    private Integer sampledMaxY;
    private String status="建议将最低 Y 设在建筑地基下方。";
    private boolean preview;
    private RegionModelMesh mesh=new RegionModelMesh();
    private Long2ByteOpenHashMap lighting=new Long2ByteOpenHashMap();
    private Long2ByteOpenHashMap pendingLighting;
    private static final byte UNLIT_LEGACY=(byte)0xf0;
    private record ModelChunk(ChunkAccess chunk, ReferenceChunk.Light block, ReferenceChunk.Light sky) {}
    private record Source(ClientLevel level, Path file, FileTime modified, long size, Object fileKey,
                          AtlasRegion area, List<AtlasRegion> hidden, String remoteRevision) {}
    private record CachedView(Source source, RegionModelMesh mesh, Map<BlockPos,BlockState> blocks,
                              Long2ByteOpenHashMap lighting, List<BlockPos> visible, List<Building> buildings,
                              BlockPos origin, Vector3f min, Vector3f max, Framing framing,
                              float yaw, float pitch, float zoom, float panX, float panY,
                              SavedFloor spare,long storedAt) {}
    private static CachedView cachedView;
    static boolean retainFloor(int cells,long buffers){
        return cells<=240_000&&buffers<=48L*1024*1024;
    }
    static boolean retainView(int cells,long buffers){
        return cells<=1_100_000&&buffers<=256L*1024*1024;
    }
    static void expireViewerCache(long now){
        if(cachedView==null)return;
        long bytes=cachedView.mesh.bufferBytes()+(cachedView.spare==null?0:cachedView.spare.mesh.bufferBytes());
        long ttl=bytes>128L*1024*1024||cachedView.blocks.size()>500_000?15_000:60_000;
        if(now-cachedView.storedAt>=ttl)discardViewerCache();
    }
    static void discardViewerCache(){
        if(cachedView==null)return;
        cachedView.mesh.close();
        if(cachedView.spare!=null)cachedView.spare.mesh.close();
        cachedView=null;
    }
    private static int resourceGeneration;
    private int modelGeneration=resourceGeneration;
    private Source viewerSource;
    private int request;
    private long lastPacket;
    private boolean waiting,networkError;
    private byte[] download;
    private int downloaded;

    public static void acceptDownload(RegionModelDownload part){
        var mc=net.minecraft.client.Minecraft.getInstance();
        if(mc.screen instanceof RegionModelScreen screen)screen.receive(part);
    }
    private void receive(RegionModelDownload part){
        if(!viewer||!waiting||viewerSource==null||!allowed()||request!=part.request()||!area.id().equals(part.region()))return;
        if(part.size()<0){failDownload(part.revision());return;}
        if(!Objects.equals(viewerSource.remoteRevision,part.revision())||!viewerSource.hidden.equals(hiddenRegions()))return;
        if(part.size()<=0||part.size()>ReleasedRegionModel.LIMIT||part.offset()!=downloaded||
                part.bytes().length==0||part.bytes().length>part.size()-downloaded||
                (download!=null&&part.size()!=download.length)){
            failDownload("区域模型下载数据不完整");return;
        }
        if(download==null)download=new byte[part.size()];
        System.arraycopy(part.bytes(),0,download,downloaded,part.bytes().length);
        downloaded+=part.bytes().length;
        lastPacket=net.minecraft.Util.getMillis();
        if(downloaded!=download.length){status="正在下载模型 · "+(100L*downloaded/download.length)+"%";return;}
        byte[] data=download;download=null;
        readViewerModel(()->ReleasedRegionModel.decode(data));
    }

    private void readViewerModel(java.util.concurrent.Callable<CompoundTag> read){
        var receiving=viewerSource;
        var registry=minecraft.level.registryAccess().registryOrThrow(Registries.BLOCK);
        int token=request;
        waiting=true;lastPacket=net.minecraft.Util.getMillis();
        status="正在读取已发布模型";
        CompletableFuture.supplyAsync(()->{
            try{
                var model=decodeModel(read.call(),registry,receiving);
                return new PreparedModel(model,geometry(model.blocks,model.origin,true));
            }
            catch(Exception ex){throw new java.util.concurrent.CompletionException(ex);}
        }).whenComplete((prepared,error)->minecraft.execute(()->{
            if(minecraft.screen!=this||!waiting||request!=token||!Objects.equals(receiving,viewerSource)||!allowed())return;
            if(error!=null){failDownload("无法读取已发布模型");return;}
            waiting=false;installModel(prepared.model,prepared.geometry,false);
            if(blocks.isEmpty()&&status.isBlank())status="当前授权范围内没有模型";
        }));
    }
    private void failDownload(String message){
        waiting=false;download=null;status=message;networkError=true;
    }

    static void clearViewerCache(){
        resourceGeneration++;
        discardViewerCache();
    }
    private final Vector3f center=new Vector3f(8,8,8);
    private float extent=16;
    private final Vector3f boxMin=new Vector3f(),boxMax=new Vector3f();
    private Map<BlockPos,BlockState> pending;
    private int left,right,north,south,bottom,topLimit,cx,cz;
    private long captureDone,captureTotal;
    private java.util.concurrent.CompletableFuture<ModelChunk> reading;
    RegionModelScreen(Screen parent,AtlasRegion area){
        this(parent,area,false);
    }
    RegionModelScreen(Screen parent,AtlasRegion area,boolean viewer){this(parent,area,viewer,null);}
    RegionModelScreen(Screen parent,AtlasRegion area,AtlasViewSwitcher views){this(parent,area,true,views);}
    private RegionModelScreen(Screen parent,AtlasRegion area,boolean viewer,AtlasViewSwitcher views){
        super(Component.literal("区域模型工作台"));this.parent=parent;this.area=area;this.viewer=viewer;this.views=views;preview=viewer;
    }
    private static Path file(AtlasRegion area,String directory){
        String name=ReleasedRegionModel.fileName(area.dimension().toString(),area.id(),area.modelSlot());
        return AtlasStorage.dataDir().resolve(directory).resolve(name);
    }
    private Path draftFile(){return file(area,"model-workspace");}
    private static Path publishedFile(AtlasRegion region){
        var current=file(region,ReleasedRegionModel.PUBLISHED);
        // Models saved before explicit publication were already available to players.
        return Files.isRegularFile(current)?current:file(region,ReleasedRegionModel.LEGACY);
    }
    private boolean allowed(){return minecraft.player!=null && (viewer?AtlasVisibility.regionVisible(area.id()):minecraft.player.isCreative() && AtlasAuthoring.confirmed())
        && minecraft.level!=null && minecraft.level.dimension().location().equals(area.dimension());}
    private AtlasMapChrome.Control button(int x,int y,int w,String title,Runnable action){
        return addRenderableWidget(new AtlasMapChrome.Control(x,y,w,18,title,action));
    }
    private AtlasMapChrome.Control toolbarButton(ModelWorkbenchLayout.Item item,String title,Runnable action){
        var rect=authorLayout.at(item);
        return button(rect.x(),rect.y(),rect.width(),title,action);
    }
    private EditBox toolbarField(ModelWorkbenchLayout.Item item,String label,String value){
        var rect=authorLayout.at(item);
        var field=new EditBox(font,rect.x(),rect.y(),rect.width(),rect.height(),Component.literal(label));
        field.setMaxLength(7);field.setValue(value);
        field.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(label)));
        return addRenderableWidget(field);
    }
    private void positionViewControls(){
        var list=authorLayout.at(BUILDINGS);
        objectsButton.setX(preview?width-51:list.x());objectsButton.setY(preview?4:list.y());
        if(previewToggle!=null){
            var toggle=authorLayout.at(PREVIEW);
            previewToggle.setX(preview?width-121:toggle.x());previewToggle.setY(preview?4:toggle.y());
        }
        int rightControls=views!=null?132:viewer?165:125;
        floorButton.setWidth(Math.max(1,Math.min(146,width-rightControls-4)));
    }
    private void styleField(EditBox edit){
        edit.setTextColor(AtlasMapChrome.TEXT);
        edit.setTextColorUneditable(AtlasMapChrome.MUTED);
    }
    private boolean setup;
    private AtlasMapChrome.Control setupBack;

    private void layoutSetup() {
        setup = true;
        int x = width/2-136, y = height/2-74;
        for (var child : children()) if (child instanceof net.minecraft.client.gui.components.AbstractWidget w)
            w.visible = w == cutoff || w == captureMaxY || w == captureButton || w == setupBack;
        cutoff.setX(x+75); cutoff.setY(y+49);
        captureMaxY.setX(x+201); captureMaxY.setY(y+49);
        captureButton.setX(x+140); captureButton.setY(y+118); captureButton.setWidth(119);
        setFocused(null);
    }

    private void renderSetup(GuiGraphics g,int mx,int my,float dt) {
        int x=width/2-136,y=height/2-74;
        boolean running=pending!=null;
        AtlasMapChrome.panel(g,x,y,272,148);
        g.drawString(font,"局部 3D  /  采集模型",x+13,y+12,AtlasMapChrome.BRASS,false);
        String name=font.plainSubstrByWidth(AtlasScreen.shortRegionLabel(area),122);
        g.drawString(font,name,x+258-font.width(name),y+12,AtlasMapChrome.TEXT,false);
        g.drawString(font,"仅采集子区域内的方块，包含上下限两层。",x+13,y+30,AtlasMapChrome.MUTED,false);
        g.drawString(font,"最低 Y",x+14,y+54,AtlasMapChrome.TEXT,false);
        g.drawString(font,"最高 Y",x+140,y+54,AtlasMapChrome.TEXT,false);
        AtlasMapChrome.rule(g,x+13,x+258,y+79);
        String progress=running?"已扫描 "+captureDone+" / "+captureTotal+" 区块 · "+pending.size()+" 方块":status;
        g.drawString(font,font.plainSubstrByWidth(progress,246),x+13,y+88,AtlasMapChrome.TEXT,false);
        if (running) {
            g.fill(x+13,y+104,x+258,y+107,0xff39483d);
            g.fill(x+13,y+104,x+13+(int)(245*captureDone/Math.max(1,captureTotal)),y+107,AtlasMapChrome.JADE);
        } else g.drawString(font,"采集后可框选建筑、标注入口并单独发布。",x+13,y+102,AtlasMapChrome.MUTED,false);
        cutoff.setEditable(!running);captureMaxY.setEditable(!running);
        captureButton.active=inspectedWorkspace&&writing==null;
        captureButton.tone(running?AtlasMapChrome.Tone.DANGER:AtlasMapChrome.Tone.PRIMARY);
        captureButton.setMessage(Component.literal(running?"停止采集":"采集模型"));
        setupBack.active=!running;
        super.render(g,mx,my,dt);
    }

    @Override protected void init(){
        setup=false;
        authorLayout=ModelWorkbenchLayout.forWidth(width);
        String y=cutoff==null?Integer.toString(minecraft.player.getBlockY()-4):cutoff.getValue();
        cutoff=toolbarField(MIN_Y,"采集最低 Y",y);
        String maxY=captureMaxY==null?Integer.toString(minecraft.level.getMaxBuildHeight()-1):captureMaxY.getValue();
        captureMaxY=toolbarField(MAX_Y,"采集最高 Y",maxY);
        captureButton=toolbarButton(CAPTURE,"采集模型",()->{
            if(pending==null)capture();
            else abortCapture("已停止采集，保留原模型");
        });
        saveModelButton=toolbarButton(SAVE,"存草稿",this::saveDraft);
        boolean local=minecraft.getSingleplayerServer()!=null;
        publishModelButton=toolbarButton(PUBLISH,local?"发布模型":"存发布稿",this::publishModel).tone(AtlasMapChrome.Tone.PRIMARY);
        publishModelButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                local?"更新当前存档中的发布模型":"生成本地发布稿。服务器从地图工程包导入后更新玩家版本。")));
        saveModelButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("保存模型、建筑标注和入口草稿")));
        if(!viewer)previewToggle=toolbarButton(PREVIEW,"玩家预览",()->{
            clearSlice();showFloor(null);preview=!preview;tool=Tool.SELECT;first=null;positionViewControls();updateFloors();
        });
        boxTool=toolbarButton(BOX,"框选建筑",()->activate(Tool.BOX));
        addTool=toolbarButton(ADD,"加选",()->activate(Tool.ADD));
        eraseTool=toolbarButton(ERASE,"减选",()->activate(Tool.ERASE));
        undoTool=toolbarButton(UNDO,"撤销",this::undoSelection);
        brushTool=toolbarButton(BRUSH,"笔刷",()->{
            finishStroke();brushSize=(brushSize+1)%BRUSH_RADII.length;
        });
        sliceTool=toolbarButton(SLICE,"按 Y 剖切",this::toggleSlice);
        String heightText=sliceHeight==null?Integer.toString(minecraft.player.getBlockY()):sliceHeight.getValue();
        sliceHeight=toolbarField(SLICE_Y,"剖切最高 Y",heightText);
        int panel=Math.min(155,width-12);
        int authorPanelTop=authorLayout.height()+2;
        buildingName=new EditBox(font,width-panel,authorPanelTop+22,panel-10,16,Component.literal("建筑名称"));
        buildingName.setMaxLength(64);addRenderableWidget(buildingName);
        description=new EditBox(font,width-panel,authorPanelTop+54,panel-10,16,Component.literal("建筑说明"));
        description.setMaxLength(180);addRenderableWidget(description);
        buildingName.setResponder(v->{if(selected!=null&&!v.equals(selected.name)){
            selected.name=v;workspace.edited();refreshObjects();
        }});
        description.setResponder(v->{if(selected!=null&&!v.equals(selected.description)){
            selected.description=v;workspace.edited();
        }});
        select(selected);
        floorButton=button(4,4,146,"局部楼层 ▾",()->{
            closeObjects();floorMenu.toggle(floorVolume==null?0:floorOptions.indexOf(floorVolume.floor)+1);
            positionFloorMenu();setFocused(null);
        });
        objectsButton=toolbarButton(BUILDINGS,"建筑",this::toggleObjects);
        if(viewer&&views==null){
            resetViewButton=button(width-158,4,38,"归位",this::resetView);
            resetViewButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("恢复当前视图的默认取景 · Home")));
            returnMapButton=button(width-116,4,60,"返回地图",this::onClose);
        }
        positionViewControls();
        locateButton=button(width-panel,139,37,"定位",()->locateBuilding(selected));
        entranceButton=button(width-panel+40,139,49,"设入口",()->{
            if(preview)locateEntrance();
            else activate(Tool.ENTRANCE);
        });
        removeEntranceButton=button(width-panel+92,139,51,"移除入口",()->setEntrance(null)).tone(AtlasMapChrome.Tone.DANGER);
        trackEntranceButton=button(width-panel+92,139,51,"追踪",this::toggleEntranceTracking).tone(AtlasMapChrome.Tone.PRIMARY);
        closeDetailsButton=button(width-25,28,18,"×",this::closeDetails);
        closeDetailsButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("收起建筑详情")));
        closeDetailsButton.visible=false;
        objectSearch=new EditBox(font,10,objectsTop()+5,OBJECT_WIDTH-12,16,Component.literal("搜索建筑名称"));
        objectSearch.setHint(Component.literal("搜索建筑名称"));
        objectSearch.setMaxLength(64);
        objectSearch.setResponder(value->{objectOffset=0;refreshObjects();});
        objectSearch.visible=false;addRenderableWidget(objectSearch);
        for(var field:List.of(cutoff,captureMaxY,sliceHeight,buildingName,description,objectSearch))styleField(field);
        retryDownload=button((width-76)/2,height/2,76,"重试下载",this::openViewer);
        retryDownload.visible=false;
        closeObjects();
        if(viewer && viewerSource==null)openViewer();
        if(!viewer)loadWorkspace();
        updateFloors();
        if (!viewer && blocks.isEmpty()) {
            setupBack=button(width/2-123,height/2+44,119,"返回工作台",this::onClose);
            layoutSetup();
        }
    }

    private void loadWorkspace(){
        if(inspectedWorkspace)return;
        var draft=draftFile();
        if(WRITING_DRAFTS.contains(draft)){status="正在等待上次写入完成";return;}
        var release=publishedFile(area);
        workspace.inspect(draft,release);inspectedWorkspace=true;
        status="建议将最低 Y 设在建筑地基下方。";
        if(Files.isRegularFile(draft))load(draft);
        else if(Files.isRegularFile(release))load(release);
    }

    private List<AtlasRegion> hiddenRegions(){
        return com.biyi.atlas.map.AtlasContent.get().regionsAt(area.dimension(),0).stream()
                .filter(r->!AtlasVisibility.regionVisible(r.id()) && (!r.isChild() || r.childLocksContent())).toList();
    }

    private void openViewer(){
        if(!allowed())return;
        var remote=AtlasServerContent.modelRevision(area.id());
        networkError=false;waiting=false;download=null;downloaded=0;
        if(remote!=null){
            viewerSource=new Source(minecraft.level,null,null,0,null,area,hiddenRegions(),remote);
        }else try{
            var path=publishedFile(area);
            var attributes=Files.readAttributes(path,BasicFileAttributes.class);
            viewerSource=new Source(minecraft.level,path,attributes.lastModifiedTime(),attributes.size(),attributes.fileKey(),area,hiddenRegions(),null);
        }catch(java.io.IOException ex){viewerSource=null;status="区域模型文件不可用";return;}
        if(cachedView!=null&&!cachedView.source.equals(viewerSource))discardViewerCache();
        var cached=cachedView;
        if(cached!=null){
            cachedView=null;
            spareFloor=cached.spare;
            mesh.close();mesh=cached.mesh;
            blocks=cached.blocks;lighting=cached.lighting;visible=cached.visible;buildings=cached.buildings;
            origin=cached.origin;boxMin.set(cached.min);boxMax.set(cached.max);fit();
            viewerFraming=cached.framing;
            yaw=cached.yaw;pitch=cached.pitch;zoom=cached.zoom;panX=cached.panX;panY=cached.panY;status="";
        }else if(remote!=null){
            waiting=true;lastPacket=net.minecraft.Util.getMillis();
            request=java.util.concurrent.ThreadLocalRandom.current().nextInt();
            status="正在请求服务器模型";
            AtlasNetwork.CHANNEL.sendToServer(new RegionModelDownload.Request(area.id(),request));
        }else{
            var path=viewerSource.file;
            request=java.util.concurrent.ThreadLocalRandom.current().nextInt();
            readViewerModel(()->NbtIo.readCompressed(path.toFile()));
        }
    }
    private void capture(){
        if(!allowed()||preview||pending!=null||writing!=null||!inspectedWorkspace)return;
        finishStroke();
        try{
            int y=Integer.parseInt(cutoff.getValue()),maxY=Integer.parseInt(captureMaxY.getValue());
            var level=minecraft.level;
            if(y<level.getMinBuildHeight()||maxY>=level.getMaxBuildHeight()||y>maxY){status="采集高度无效，请检查最低 Y 与最高 Y";return;}
            var bounds=area.bounds();
            left=(int)Math.floor(bounds[0]);right=(int)Math.ceil(bounds[2]);
            north=(int)Math.floor(bounds[1]);south=(int)Math.ceil(bounds[3]);
            bottom=y;topLimit=maxY;cx=left>>4;cz=north>>4;pending=new HashMap<>();pendingLighting=new Long2ByteOpenHashMap();reading=null;
            captureDone=0;captureTotal=((long)((right-1)>>4)-cx+1)*((long)((south-1)>>4)-cz+1);
            status="正在采集区域";
        }catch(NumberFormatException ex){status="采集高度需要填写整数";}
    }
    private void collectChunk(){
        var level=minecraft.level;
        var live=level.getChunkSource().getChunkNow(cx,cz);
        ModelChunk data;
        if(live!=null){
            data=new ModelChunk(live,p->level.getBrightness(LightLayer.BLOCK,p),p->level.getBrightness(LightLayer.SKY,p));
        }else{
            if(reading==null){
                var server=minecraft.getSingleplayerServer();
                if(server==null){abortCapture("区域有未加载区块，请在单人作者存档采集");return;}
                var key=level.dimension();var pos=new net.minecraft.world.level.ChunkPos(cx,cz);
                reading=server.submit(()->{
                    var world=server.getLevel(key);
                    var registry=world.registryAccess().registryOrThrow(Registries.BIOME);
                    var height=net.minecraft.world.level.LevelHeightAccessor.create(world.getMinBuildHeight(),world.getHeight());
                    boolean skylight=world.dimensionType().hasSkyLight();
                    return world.getChunkSource().chunkMap.read(pos).thenApplyAsync(tag->tag.map(n->{
                        var chunk=com.biyi.atlas.server.StoredSurveyChunk.read(height,registry,pos,n);
                        return chunk==null?null:new ModelChunk(chunk,ReferenceChunk.storedLight(n),
                            ReferenceChunk.storedLight(n,"SkyLight",p->skylight &&
                                p.getY()>chunk.getHeight(Heightmap.Types.WORLD_SURFACE,p.getX()&15,p.getZ()&15)?15:0));
                    }).orElse(null));
                }).thenCompose(f->f);
            }
            if(!reading.isDone())return;
            try{data=reading.join();}catch(RuntimeException ex){abortCapture("区块读取失败，原模型已保留");return;}
        }
        reading=null;
        var chunk=data==null?null:data.chunk;
        var cursor=new BlockPos.MutableBlockPos();
        var neighbor=new BlockPos.MutableBlockPos();
        for(int z=Math.max(north,cz*16);z<Math.min(south,cz*16+16);z++)
            for(int x=Math.max(left,cx*16);x<Math.min(right,cx*16+16);x++){
                if(!area.contains(x+.5,z+.5))continue;
                if(chunk==null){abortCapture("范围内存在未生成的区块，原模型已保留");return;}
                int top=chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,x&15,z&15);
                for(int y=bottom;y<=Math.min(top,topLimit);y++){
                    var state=chunk.getBlockState(cursor.set(x,y,z));
                    if(state.isAir())continue;
                    pending.put(cursor.immutable(),state);
                    int block=state.getLightEmission(chunk,cursor), sky=0;
                    for(var face:Direction.values()){
                        neighbor.setWithOffset(cursor,face);
                        boolean adjacentChunk=(neighbor.getX()>>4)!=cx || (neighbor.getZ()>>4)!=cz;
                        if(adjacentChunk && (live==null || !level.hasChunkAt(neighbor)))continue;
                        var neighborState=adjacentChunk?level.getBlockState(neighbor):chunk.getBlockState(neighbor);
                        if(neighborState.canOcclude())continue;
                        block=Math.max(block,data.block.at(neighbor));
                        sky=Math.max(sky,data.sky.at(neighbor));
                    }
                    byte value=(byte)((sky<<4)|block);
                    // Interior blocks are often dark; zero is implicit in new captures.
                    if(value!=0)pendingLighting.put(cursor.asLong(),value);
                }
            }
        if(pending.size()>1500000){abortCapture("区域超过单模型容量，请提高最低 Y 或选择子区域");return;}
        captureDone++;
        if(++cx<=((right-1)>>4))return;
        cx=left>>4;if(++cz<=((south-1)>>4))return;
        if(!pending.isEmpty()){
            origin=new BlockPos(left,bottom,north);blocks=pending;lighting=pendingLighting;sampledMaxY=topLimit;
            for(var building:buildings){
                building.cells.retainAll(blocks.keySet());
                if(!building.cells.contains(building.entrance))building.entrance=null;
            }
            buildings.removeIf(b->b.cells.isEmpty());select(null);tool=Tool.SELECT;undo.clear();rebuild();
            workspace.edited();
            status="已采集 "+blocks.size()+" 个方块";
        }else status="范围内没有可采集方块";
        pending=null;pendingLighting=null;
    }
    private void abortCapture(String message){
        pending=null;pendingLighting=null;reading=null;status=message;
    }
    private void fit(){
        center.set(boxMin).add(boxMax).mul(.5f);
        extent=Math.max(1,boxMin.distance(boxMax));
    }
    private void rebuild(){
        installGeometry(geometry(blocks,origin,false));
    }
    private record Geometry(List<BlockPos> faces,Vector3f min,Vector3f max,Framing framing) {}
    private static Geometry geometry(Map<BlockPos,BlockState> blocks,BlockPos origin,boolean measureFraming){
        var min=new Vector3f(Float.POSITIVE_INFINITY);var max=new Vector3f(Float.NEGATIVE_INFINITY);
        var faces=new ArrayList<BlockPos>();
        var directions=Direction.values();
        var neighborPos=new BlockPos.MutableBlockPos();
        for(var pos:blocks.keySet()){
            int x=pos.getX()-origin.getX(),y=pos.getY()-origin.getY(),z=pos.getZ()-origin.getZ();
            min.set(Math.min(min.x,x),Math.min(min.y,y),Math.min(min.z,z));
            max.set(Math.max(max.x,x+1),Math.max(max.y,y+1),Math.max(max.z,z+1));
            for(var direction:directions){
                var neighbor=blocks.get(neighborPos.setWithOffset(pos,direction));
                if(neighbor==null||!neighbor.canOcclude()){faces.add(pos);break;}
            }
        }
        return new Geometry(faces,min,max,measureFraming&&!faces.isEmpty()?framing(faces,origin,min,max):null);
    }
    private void installGeometry(Geometry geometry){
        mesh.close();closeObjects();clearSlice();visible=geometry.faces;
        viewerFraming=geometry.framing;
        if(!blocks.isEmpty()){boxMin.set(geometry.min);boxMax.set(geometry.max);fit();}
    }
    private boolean canStoreModel(){return allowed()&&!preview&&inspectedWorkspace&&pending==null&&writing==null&&!blocks.isEmpty();}
    private void saveDraft(){storeModel(WriteAction.SAVE);}
    private void publishModel(){storeModel(WriteAction.PUBLISH);}

    private void storeModel(WriteAction action){
        if(!canStoreModel())return;
        finishStroke();
        var draft=draftFile();
        if(!WRITING_DRAFTS.add(draft))return;
        var objects=new ListTag();
        for(var building:buildings){
            var object=new CompoundTag();
            object.putUUID("id",building.id);object.putString("name",building.name);object.putString("description",building.description);
            object.putLongArray("marked",building.cells.stream().mapToLong(BlockPos::asLong).toArray());
            if(building.entrance!=null)object.putLong("entrance",building.entrance.asLong());
            objects.add(object);
        }
        var snapshot=new ModelWorkspaceWriter.Snapshot(origin.asLong(),sampledMaxY,objects,blocks,lighting);
        long version=workspace.revision();
        var existingRelease=publishedFile(area);
        var release=action==WriteAction.PUBLISH?file(area,ReleasedRegionModel.PUBLISHED):null;
        var server=minecraft.getSingleplayerServer();
        var level=minecraft.level;
        writing=action;
        CompletableFuture.supplyAsync(()->ModelWorkspaceWriter.write(snapshot,draft,release),net.minecraft.Util.ioPool())
                .whenComplete((result,error)->minecraft.execute(()->{
                    WRITING_DRAFTS.remove(draft);writing=null;
                    if(error!=null)status="模型写入失败";
                    else if(release!=null && result.failure()==null){
                        workspace.released(version);
                        status=server!=null?"模型已发布 · 可随地图工程分享":"发布稿已生成 · 可随工程包导入服务器";
                        if(server!=null && minecraft.getSingleplayerServer()==server)server.execute(()->{
                            for(var online:server.getPlayerList().getPlayers())AtlasNetwork.sendElementGeometry(online);
                        });
                    }else{
                        if(result.draftSaved())workspace.saved(version,draft,existingRelease);
                        status=result.failure()==null?"":result.failure();
                    }
                    if(minecraft.screen!=this && minecraft.level==level && minecraft.player!=null)
                        minecraft.player.displayClientMessage(Component.literal(status.isBlank()?"模型草稿已保存":status),true);
                }));
    }
    private void load(Path path){
        try{
            var registry=minecraft.level.registryAccess().registryOrThrow(Registries.BLOCK);
            var model=decodeModel(NbtIo.readCompressed(path.toFile()),registry,null);
            installModel(model,geometry(model.blocks,model.origin,false),path.equals(draftFile()));
        }catch(Exception ex){status="读取失败："+ex.getMessage();}
    }
    private record DecodedModel(Map<BlockPos,BlockState> blocks,Long2ByteOpenHashMap lighting,
                                List<Building> buildings,BlockPos origin,Integer sampledMaxY){}
    private record PreparedModel(DecodedModel model,Geometry geometry){}

    // Adjacent rows share many Vec3i hashes in dense volumes. Mix all three packed coordinates
    // and keep the original file order, including for translucent block batches.
    private static final Hash.Strategy<BlockPos> POSITION_HASH=new Hash.Strategy<>(){
        public int hashCode(BlockPos p){return p==null?0:HashCommon.long2int(HashCommon.mix(p.asLong()));}
        public boolean equals(BlockPos a,BlockPos b){return Objects.equals(a,b);}
    };
    static Map<BlockPos,BlockState> viewerBlocks(int count){
        return new Object2ObjectLinkedOpenCustomHashMap<>(count,POSITION_HASH);
    }
    private static DecodedModel decodeModel(CompoundTag tag,net.minecraft.core.Registry<net.minecraft.world.level.block.Block> registry,
                                             Source viewer)throws java.io.IOException{
        Map<BlockPos,BlockState> blocks;
        var lighting=new Long2ByteOpenHashMap();
        var columns=new Long2ByteOpenHashMap();
        lighting.defaultReturnValue(tag.contains("lights")?(byte)0:UNLIT_LEGACY);
        if(tag.contains("palette")){
            var palette=new ArrayList<BlockState>();
            var lookup=registry.asLookup();
            for(var entry:tag.getList("palette",Tag.TAG_COMPOUND))palette.add(NbtUtils.readBlockState(lookup,(CompoundTag)entry));
            long[] positions=tag.getLongArray("positions");int[] states=tag.getIntArray("states");
            byte[] lights=tag.getByteArray("lights");
            if(lights.length!=0&&lights.length!=positions.length)throw new java.io.IOException("模型光照数据长度不一致");
            if(positions.length!=states.length||positions.length>1500000)throw new java.io.IOException("模型数据长度不一致");
            blocks=viewer==null?new LinkedHashMap<>():viewerBlocks(positions.length);
            for(int i=0;i<positions.length;i++){
                var pos=BlockPos.of(positions[i]);
                if(!visibleColumn(viewer,columns,pos))continue;
                blocks.put(pos,palette.get(states[i]));
                if(lights.length!=0&&lights[i]!=0)lighting.put(positions[i],lights[i]);
            }
        }else{
            var lookup=registry.asLookup();
            blocks=new LinkedHashMap<>();
            for(var entry:tag.getList("blocks",Tag.TAG_COMPOUND)){
                var block=(CompoundTag)entry;
                var pos=BlockPos.of(block.getLong("pos"));
                if(visibleColumn(viewer,columns,pos))blocks.put(pos,NbtUtils.readBlockState(lookup,block));
            }
        }
        var buildings=new ArrayList<Building>();
        var objects=tag.getList("buildings",Tag.TAG_COMPOUND);
        if(objects.isEmpty()&&tag.contains("marked"))objects.add(tag.copy());
        for(var entry:objects){
            var data=(CompoundTag)entry;
            var building=new Building();
            if(data.hasUUID("id"))building.id=data.getUUID("id");
            if(data.contains("name"))building.name=data.getString("name");
            building.description=data.getString("description");
            for(long key:data.getLongArray("marked")){
                var cell=BlockPos.of(key);
                if(blocks.containsKey(cell))building.cells.add(cell);
            }
            if(data.contains("entrance",Tag.TAG_LONG)){
                var entrance=BlockPos.of(data.getLong("entrance"));
                if(building.cells.contains(entrance))building.entrance=entrance;
            }
            if(!building.cells.isEmpty())buildings.add(building);
        }
        return new DecodedModel(blocks,lighting,buildings,BlockPos.of(tag.getLong("origin")),
                tag.contains("captureMaxY",Tag.TAG_INT)?tag.getInt("captureMaxY"):null);
    }
    private static boolean visibleColumn(Source view,Long2ByteOpenHashMap columns,BlockPos pos){
        if(view==null)return true;
        long key=((long)pos.getX()<<32)|(pos.getZ()&0xffffffffL);
        byte known=columns.get(key);
        if(known!=0)return known==1;
        double x=pos.getX()+.5,z=pos.getZ()+.5;
        boolean visible=view.area.contains(x,z);
        if(visible)for(var hidden:view.hidden)if(hidden.contains(x,z)){visible=false;break;}
        columns.put(key,(byte)(visible?1:2));
        return visible;
    }
    private void installModel(DecodedModel data,Geometry geometry,boolean draft){
        blocks=data.blocks;lighting=data.lighting;buildings=data.buildings;origin=data.origin;sampledMaxY=data.sampledMaxY;
        cutoff.setValue(""+origin.getY());
        captureMaxY.setValue(""+(sampledMaxY==null?minecraft.level.getMaxBuildHeight()-1:sampledMaxY));
        select(null);installGeometry(geometry);
        status=viewer?"":draft?"已读取模型草稿":"已读取已发布模型";
    }
    private boolean modelFittedToFloor(){return floorVolume!=null && floorReady && !floorVolume.faces.isEmpty();}
    private Vector3f modelCenter(){
        if(modelFittedToFloor())return new Vector3f(floorVolume.min).add(floorVolume.max).mul(.5f);
        return viewerFraming==null?center:viewerFraming.center;
    }
    private float modelExtent(){
        return modelFittedToFloor()?Math.max(1,floorVolume.min.distance(floorVolume.max)):extent;
    }
    private boolean compactAuthorCanvas(){return !preview && authorLayout.height()>45;}
    private int canvasLeft(){return compactAuthorCanvas() && objectsOpen?OBJECT_WIDTH+5:0;}
    private int canvasRight(){return compactAuthorCanvas() && selected!=null?buildingName.getX()-5:width;}
    private int additionalToolbarHeight(){return Math.max(0,toolbarHeight()-45);}
    private float viewportCenterX(){return (canvasLeft()+canvasRight())*.5f;}
    private float viewportCenterY(){
        return viewer?(toolbarHeight()+height-23)*.5f:height*.49f+additionalToolbarHeight()*.5f;
    }
    private float modelScale(){
        if(!viewer)return Math.max(1,Math.min(canvasRight()-canvasLeft(),height-65-additionalToolbarHeight()))*zoom/modelExtent();
        int fitWidth=width-28,fitHeight=height-toolbarHeight()-43;
        if(viewerFraming!=null&&!modelFittedToFloor())
            return viewerFraming.scale(fitWidth,fitHeight)*zoom;
        var min=modelFittedToFloor()?floorVolume.min:boxMin;
        var max=modelFittedToFloor()?floorVolume.max:boxMax;
        return fitScale(max.x-min.x,max.y-min.y,max.z-min.z,fitWidth,fitHeight)*zoom;
    }
    static float fitScale(float spanX,float spanY,float spanZ,int viewWidth,int viewHeight){
        double yaw=Math.toRadians(DEFAULT_YAW),pitch=Math.toRadians(DEFAULT_PITCH);
        double cosYaw=Math.cos(yaw),sinYaw=Math.sin(yaw),sinPitch=Math.sin(pitch);
        double projectedWidth=cosYaw*spanX+sinYaw*spanZ;
        double projectedHeight=Math.cos(pitch)*spanY+sinPitch*(sinYaw*spanX+cosYaw*spanZ);
        return (float)Math.min(Math.max(1,viewWidth)/Math.max(1,projectedWidth),
                Math.max(1,viewHeight)/Math.max(1,projectedHeight));
    }
    private void resetView(){
        yaw=DEFAULT_YAW;pitch=DEFAULT_PITCH;zoom=1;panX=0;panY=0;
    }
    private record Framing(Vector3f center,float projectedWidth,float projectedHeight){
        float scale(int width,int height){
            return Math.min(Math.max(1,width)/Math.max(1,projectedWidth),Math.max(1,height)/Math.max(1,projectedHeight));
        }
    }
    private Framing viewerFraming;

    private static Framing framing(List<BlockPos> visible,BlockPos origin,Vector3f min,Vector3f max){
        float yaw=(float)Math.toRadians(DEFAULT_YAW),pitch=(float)Math.toRadians(DEFAULT_PITCH);
        float cosYaw=(float)Math.cos(yaw),sinYaw=(float)Math.sin(yaw),cosPitch=(float)Math.cos(pitch);
        float sinPitch=(float)Math.sin(pitch),vx=sinPitch*sinYaw,vz=sinPitch*cosYaw;
        float left=Float.POSITIVE_INFINITY,bottom=Float.POSITIVE_INFINITY;
        float right=Float.NEGATIVE_INFINITY,top=Float.NEGATIVE_INFINITY;
        for(var pos:visible){
            int x=pos.getX()-origin.getX(),y=pos.getY()-origin.getY(),z=pos.getZ()-origin.getZ();
            float u=cosYaw*x+sinYaw*z,v=vx*x+cosPitch*y-vz*z;
            left=Math.min(left,u);right=Math.max(right,u+cosYaw+sinYaw);
            bottom=Math.min(bottom,v-vz);top=Math.max(top,v+vx+cosPitch);
        }
        var reference=new Vector3f(min).add(max).mul(.5f).rotateY(yaw).rotateX(pitch);
        reference.x=(left+right)*.5f;
        reference.y=(bottom+top)*.5f;
        return new Framing(reference.rotateX(-pitch).rotateY(-yaw),right-left,top-bottom);
    }

    private int drawWorkspaceStatus(GuiGraphics g){
        var draft=workspace.draft();
        var release=workspace.release();
        String draftText=switch(draft){case NONE->"草稿未创建";case UNSAVED->"草稿未保存";case SAVED->"草稿已保存";};
        boolean local=minecraft.getSingleplayerServer()!=null;
        String prefix=local?"玩家版":"发布稿";
        String releaseText=prefix+switch(release){
            case NONE->local?"未发布":"未生成";
            case CURRENT->"为当前版";case OLDER->"仍为旧版";case CHECKING->"核对中";case UNKNOWN->"状态待核对";
        };
        int draftColor=draft==ModelWorkspaceStatus.Draft.UNSAVED?AtlasMapChrome.BRASS:AtlasMapChrome.MUTED;
        int releaseColor=release==ModelWorkspaceStatus.Release.CURRENT?AtlasMapChrome.JADE:AtlasMapChrome.MUTED;
        int releaseX=width-7-font.width(releaseText),draftX=releaseX-14-font.width(draftText);
        int y=height-20;
        g.drawString(font,draftText,draftX,y,draftColor,false);
        g.vLine(releaseX-7,y-1,y+8,0xff49605b);
        g.drawString(font,releaseText,releaseX,y,releaseColor,false);
        return draftX-6;
    }

    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        AtlasMapChrome.backdrop(g,width,height);
        if(!allowed() || viewer && viewerSource!=null && !viewerSource.hidden.equals(hiddenRegions()))return;
        if(setup) {
            if (blocks.isEmpty()) {renderSetup(g,mx,my,dt);return;}
            rebuildWidgets();
        }
        if(modelGeneration!=resourceGeneration){mesh.close();sliceMesh.close();discardFloor();modelGeneration=resourceGeneration;}
        if(floorVolume!=null && !floorReady && (floorScan==null?floorVolume.advance(blocks):floorScan.isDone())){
            if(floorScan!=null&&floorScan.isCompletedExceptionally()){
                showFloor(null);
                status="无法载入楼层，已返回全区模型";
            }else{
                floorScan=null;
                floorReady=true;refreshObjects();finishEntranceFocus();
            }
        }
        int detailLeft=buildingName.getX()-5,detailWidth=width-detailLeft-4;
        List<String> detailMetadata=List.of();
        if(preview && selected!=null){
            if(selected.entrance!=null){
                var floor=entranceFloor(selected.entrance);
                detailMetadata=List.of("入口 · "+(floor==null?"地表":floor.label()),"坐标 "+selected.entrance.toShortString());
            }
            detailsCard.layout(font,detailLeft,27,detailWidth,selected.description,detailMetadata.size(),true);
        }
        var fitCenter=modelCenter();
        var pose=g.pose();pose.pushPose();pose.translate(viewportCenterX()+panX,viewportCenterY()+panY,100);
        float scale=modelScale();
        pose.scale(scale,-scale,scale);pose.mulPose(Axis.XP.rotationDegrees(pitch));pose.mulPose(Axis.YP.rotationDegrees(yaw));pose.translate(-fitCenter.x,-fitCenter.y,-fitCenter.z);
        Matrix4f matrix=new Matrix4f(pose.last().pose());
        viewMatrix.set(matrix);
        // The player viewer resolves a voxel only on click. Hover highlights are an author tool.
        hit=!preview&&overModel(mx,my)?pick(mx,my):null;
        g.enableScissor(0,toolbarHeight(),width,height-23);
        g.flush();minecraft.gameRenderer.lightTexture().updateLightTexture(dt);
        if(floorVolume!=null){
            if(floorReady){
                sliceMesh.advance(floorVolume.faces,blocks,lighting,origin,floorVolume.floor.layer().maxY());
                sliceMesh.draw(matrix);
            }
        }else if(cutY==null){mesh.advance(visible,blocks,lighting,origin,null);mesh.draw(matrix);}
        else{sliceMesh.advance(sliceFaces,blocks,lighting,origin,cutY);sliceMesh.draw(matrix);}
        if(preview&&selected!=null){
            var lines=g.bufferSource().getBuffer(RenderType.lines());
            outlineBounds(pose,lines,selected.cells);
        }else if(!preview){
            var lines=g.bufferSource().getBuffer(RenderType.lines());
            if(selected!=null){
                // Dense objects get a bounding box. A brush still selects individual world cells.
                if(selected.cells.size()>384)outlineBounds(pose,lines,selected.cells);
                else for(var p:selected.cells)outlineCell(pose,lines,p,1,.68f,.25f);
            }
            if(stroke!=null)for(var p:stroke){
                if(tool==Tool.ADD)outlineCell(pose,lines,p,.35f,1,.67f);
                else outlineCell(pose,lines,p,1,.4f,.36f);
            }
            if(first!=null)outlineCell(pose,lines,first,1,.68f,.25f);
            if(hit!=null)outlineCell(pose,lines,hit,1,1,1);
        }
        g.flush();pose.popPose();
        // Depth from the 3D viewport must not occlude the property card or brush cursor.
        com.mojang.blaze3d.systems.RenderSystem.depthMask(true);
        com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT,net.minecraft.client.Minecraft.ON_OSX);
        var marker=locateAnchor!=null?locateAnchor:selected==null?null:selected.entrance;
        if(marker==null&&viewer){
            var tracked=AtlasTracker.target();
            if(tracked!=null && tracked.entrance()!=null && area.dimension().equals(tracked.dimension())
                    && blocks.containsKey(tracked.entrance().position()))marker=tracked.entrance().position();
        }
        if(marker!=null && inModelView(marker)){
            var pin=matrix.transformPosition(modelPoint(marker));
            boolean entry=locateAnchor==null||entrancePin;
            g.drawCenteredString(font,entry?"▣":"◆",Math.round(pin.x),Math.round(pin.y)-4,entry?0xff9aeccf:0xffffcb68);
        }
        g.disableScissor();
        AtlasMapChrome.ribbon(g,width,toolbarHeight());
        AtlasMapChrome.footer(g,width,height,23);
        if(!preview){
            var label=authorLayout.at(MIN_Y_LABEL);
            var maxLabel=authorLayout.at(MAX_Y_LABEL);
            var marking=authorLayout.at(BOX);
            AtlasMapChrome.rule(g,4,width-5,marking.y()-3);
            g.drawString(font,"最低 Y",label.x()+1,label.y()+5,AtlasMapChrome.MUTED,false);
            g.drawString(font,"最高 Y",maxLabel.x()+1,maxLabel.y()+5,AtlasMapChrome.MUTED,false);
        }
        cutoff.visible=captureMaxY.visible=sliceHeight.visible=!preview;
        if(!preview && (tool==Tool.ADD||tool==Tool.ERASE) && hit!=null && brushSize!=0){
            int radius=BRUSH_RADII[brushSize];
            for(int offset=-radius;offset<=radius;offset++){
                int edge=(int)Math.round(Math.sqrt(radius*radius-offset*offset));
                g.fill(mx+offset,my-edge,mx+offset+1,my-edge+1,0xfff0e5cb);
                g.fill(mx+offset,my+edge,mx+offset+1,my+edge+1,0xfff0e5cb);
            }
        }
        for(var widget:children())if(widget instanceof Button button && button!=floorButton && button!=objectsButton && button!=locateButton && button!=entranceButton && button!=removeEntranceButton && button!=trackEntranceButton && button!=retryDownload &&
                button!=previewToggle && button!=closeDetailsButton && button!=returnMapButton && button!=resetViewButton)button.visible=!preview;
        if(resetViewButton!=null)resetViewButton.active=!blocks.isEmpty();
        if(previewToggle!=null){
            previewToggle.active=pending==null;
            previewToggle.setMessage(Component.literal(preview?"返回标注":"玩家预览"));previewToggle.selected(preview);
        }
        captureButton.setMessage(Component.literal(pending==null?"采集模型":"停止采集"));
        captureButton.tone(pending==null?AtlasMapChrome.Tone.NORMAL:AtlasMapChrome.Tone.DANGER);
        captureButton.active=inspectedWorkspace&&writing==null;
        saveModelButton.active=publishModelButton.active=canStoreModel();
        objectsButton.setMessage(Component.literal(objectsOpen?"收起":"建筑"));
        objectsButton.active=pending==null&&!blocks.isEmpty();
        locateButton.visible=selected!=null;
        closeDetailsButton.visible=selected!=null;
        entranceButton.visible=selected!=null && (!preview || selected.entrance!=null);
        entranceButton.active=pending==null;
        removeEntranceButton.active=pending==null;
        removeEntranceButton.visible=selected!=null && !preview && selected.entrance!=null;
        trackEntranceButton.visible=viewer&&selected!=null&&selected.entrance!=null;
        objectsButton.selected(objectsOpen);
        floorButton.selected(floorMenu.open());
        sliceTool.selected(cutY!=null);
        boxTool.selected(tool==Tool.BOX);addTool.selected(tool==Tool.ADD);eraseTool.selected(tool==Tool.ERASE);
        entranceButton.selected(tool==Tool.ENTRANCE);
        if(trackEntranceButton.visible)trackEntranceButton.setMessage(Component.literal(
                AtlasTracker.trackingEntrance(area.id(),selected.id)?"停止追踪":"追踪"));
        if(locateButton.visible){
            int y=preview?detailsCard.actionY():authorDetailsBottom()-20;
            locateButton.setY(y);entranceButton.setY(y);removeEntranceButton.setY(y);trackEntranceButton.setY(y);
            entranceButton.setMessage(Component.literal(preview?"定位入口":"设入口"));
            closeDetailsButton.setX(preview?detailsCard.closeX():width-24);
            closeDetailsButton.setY(preview?detailsCard.closeY():objectsTop()+1);
        }
        objectSearch.visible=objectsOpen;
        floorButton.visible=preview&&!floorOptions.isEmpty()&&!blocks.isEmpty();
        if(preview && !floorButton.visible)
            g.drawString(font,font.plainSubstrByWidth(area.name(),Math.max(1,width-(resetViewButton==null?143:175))),8,9,0xffeddec2,false);
        retryDownload.visible=networkError;
        floorButton.setMessage(Component.literal(font.plainSubstrByWidth(layerTitle(),Math.max(1,floorButton.getWidth()-17))+" ▾"));
        boxTool.active=pending==null&&!blocks.isEmpty();
        addTool.active=eraseTool.active=pending==null&&selected!=null;
        undoTool.active=!undo.isEmpty();
        brushTool.active=selected!=null && (tool==Tool.ADD || tool==Tool.ERASE);
        brushTool.setMessage(Component.literal(switch(brushSize){case 0->"笔刷 单格";case 1->"笔刷 中";default->"笔刷 大";}));
        sliceTool.active=pending==null&&!blocks.isEmpty();
        sliceTool.setMessage(Component.literal(cutY!=null && sliceHeight.getValue().equals(cutY.toString())?"还原剖切":"按 Y 剖切"));
        description.visible=buildingName.visible=selected!=null&&!preview;
        if(selected!=null){
            if(preview)detailsCard.draw(g,font,objectName(selected),detailMetadata,true);
            else{
                int top=objectsTop();
                AtlasMapChrome.panel(g,detailLeft,top,detailWidth,authorDetailsBottom()-top);
                g.fill(detailLeft+1,top+5,detailLeft+3,top+15,AtlasMapChrome.BRASS);
                AtlasMapChrome.rule(g,detailLeft+6,width-10,authorDetailsBottom()-23);
                g.drawString(font,"建筑名称",detailLeft+6,top+8,AtlasMapChrome.MUTED);
                g.drawString(font,"建筑说明",detailLeft+6,top+42,AtlasMapChrome.MUTED);
                g.drawString(font,selected.cells.size()+" 个方块",detailLeft+5,top+76,0xffb5ceca);
                if(selected.entrance!=null)g.drawString(font,"入口坐标 "+selected.entrance.toShortString(),detailLeft+5,top+91,0xffb5ceca,false);
            }
        }
        String feedback=status;
        if(cutY!=null){
            if(!sliceReady())feedback="正在绘制剖面 · "+sliceMesh.processed*100/sliceFaces.size()+"%";
            else feedback="剖切 · Y ≤ "+cutY+(status.isBlank()?"":" · "+status);
        }
        if(floorVolume!=null){
            if(!floorReady || sliceMesh.processed<floorVolume.faces.size())feedback="正在显示 · "+floorVolume.floor.label();
            else if(floorVolume.faces.isEmpty())feedback="此楼层没有已采集的模型";
            else feedback="Y "+floorVolume.floor.layer().minY()+" ～ "+floorVolume.floor.layer().maxY();
        }else if(viewer && mesh.processed<visible.size())feedback="正在显示模型 · "+mesh.processed*100/visible.size()+"%";
        if(writing!=null)feedback=writing==WriteAction.PUBLISH?"正在后台发布模型…":"正在后台保存草稿…";
        int feedbackRight=viewer?width-5:drawWorkspaceStatus(g);
        int hintRight=width-6;
        if(!viewer && minecraft.getSingleplayerServer()==null){
            boolean announced=AtlasServerContent.modelRevision(area.id())!=null;
            String label=announced?"服务器已有发布":"服务器未报告发布";
            int x=width-7-font.width(label);
            g.drawString(font,label,x,height-10,announced?AtlasMapChrome.JADE:AtlasMapChrome.MUTED,false);
            hintRight=x-8;
        }
        if(pending!=null){
            String progress="已扫描 "+captureDone+" / "+captureTotal+" 区块 · "+pending.size()+" 方块";
            g.drawString(font,font.plainSubstrByWidth(progress,Math.max(1,feedbackRight-6)),6,height-20,AtlasMapChrome.TEXT,false);
            int right=Math.max(6,Math.min(hintRight,186));
            g.fill(6,height-8,right,height-5,0xff344b48);
            int done=(int)((right-6)*captureDone/Math.max(1,captureTotal));
            g.fill(6,height-8,6+done,height-5,AtlasMapChrome.JADE);
        }else if(waiting){
            int percent=download==null?-1:(int)(100L*downloaded/download.length);
            AtlasMapChrome.progress(g,font,width,height,feedback,percent);
        }else if(networkError){
            AtlasMapChrome.panel(g,width/2-95,height/2-24,190,48);
            g.drawCenteredString(font,font.plainSubstrByWidth(feedback,172),width/2,height/2-16,AtlasMapChrome.TEXT);
        }else g.drawString(font,font.plainSubstrByWidth(feedback,Math.max(1,feedbackRight-6)),6,height-20,AtlasMapChrome.TEXT,false);
        if(pending==null){
            String hint=preview?"右拖旋转 · 中键平移 · 点击建筑查看详情":tool==Tool.ADD||tool==Tool.ERASE?
                    "按住左键刷过方块 · Ctrl+Z 撤销一笔":"右拖旋转 · 中键平移 · 滚轮缩放";
            g.drawString(font,font.plainSubstrByWidth(hint,Math.max(1,hintRight-6)),6,height-10,AtlasMapChrome.MUTED,false);
        }
        if(objectsOpen)drawObjects(g,mx,my);
        super.render(g,mx,my,dt);
        if(floorMenu.open())drawFloorMenu(g,mx,my);
        if(views!=null)views.render(g,this,AtlasViewSwitcher.View.MODEL,width-126,4,mx,my);
    }
    private void outlineCell(com.mojang.blaze3d.vertex.PoseStack pose,com.mojang.blaze3d.vertex.VertexConsumer lines,
                             BlockPos p,float r,float g,float b){
        if(cutY!=null && p.getY()>cutY)return;
        int x=p.getX()-origin.getX(),y=p.getY()-origin.getY(),z=p.getZ()-origin.getZ();
        LevelRenderer.renderLineBox(pose,lines,x-.015,y-.015,z-.015,x+1.015,y+1.015,z+1.015,r,g,b,1);
    }
    private void outlineBounds(com.mojang.blaze3d.vertex.PoseStack pose,com.mojang.blaze3d.vertex.VertexConsumer lines,
                               Set<BlockPos> cells){
        if(selectionBounds==null){
            int x0=Integer.MAX_VALUE,y0=Integer.MAX_VALUE,z0=Integer.MAX_VALUE;
            int x1=Integer.MIN_VALUE,y1=Integer.MIN_VALUE,z1=Integer.MIN_VALUE;
            for(var p:cells){
                if(preview&&!inModelView(p))continue;
                int x=p.getX()-origin.getX(),y=p.getY()-origin.getY(),z=p.getZ()-origin.getZ();
                x0=Math.min(x0,x);y0=Math.min(y0,y);z0=Math.min(z0,z);
                x1=Math.max(x1,x+1);y1=Math.max(y1,y+1);z1=Math.max(z1,z+1);
            }
            if(x0==Integer.MAX_VALUE)return;
            selectionBounds=new net.minecraft.world.phys.AABB(x0,y0,z0,x1,y1,z1);
        }
        double yMax=cutY==null?selectionBounds.maxY:Math.min(selectionBounds.maxY,sliceMax.y);
        if(yMax>selectionBounds.minY)LevelRenderer.renderLineBox(pose,lines,selectionBounds.minX,selectionBounds.minY,
                selectionBounds.minZ,selectionBounds.maxX,yMax,selectionBounds.maxZ,1,.68f,.25f,1);
    }
    private net.minecraft.world.phys.AABB selectionBounds;
    private final Matrix4f viewMatrix=new Matrix4f();
    private BlockPos pick(double mx,double my){
        var inverse=viewMatrix.invert(new Matrix4f());
        Vector3f ray=inverse.transformPosition(new Vector3f((float)mx,(float)my,9000));
        Vector3f dir=inverse.transformDirection(new Vector3f(0,0,-1)).normalize();
        var interval=new org.joml.Vector2f();
        if(floorVolume!=null && (!floorReady || floorVolume.faces.isEmpty() || sliceMesh.processed<floorVolume.faces.size()))return null;
        if(viewer && floorVolume==null && mesh.processed<visible.size())return null;
        var min=floorVolume==null?boxMin:floorVolume.min;
        var max=floorVolume!=null?floorVolume.max:cutY==null?boxMax:sliceMax;
        if(!sliceReady()||blocks.isEmpty()||!org.joml.Intersectionf.intersectRayAab(ray,dir,min,max,interval))return null;
        double t=Math.max(0,interval.x)+.0001;
        int x=(int)Math.floor(ray.x+t*dir.x),y=(int)Math.floor(ray.y+t*dir.y),z=(int)Math.floor(ray.z+t*dir.z);
        int sx=(int)Math.signum(dir.x),sy=(int)Math.signum(dir.y),sz=(int)Math.signum(dir.z);
        double tx=nextBoundary(ray.x,dir.x,x),ty=nextBoundary(ray.y,dir.y,y),tz=nextBoundary(ray.z,dir.z,z);
        var pos=new BlockPos.MutableBlockPos();
        while(t<=interval.y+.0001){
            pos.set(origin.getX()+x,origin.getY()+y,origin.getZ()+z);
            if(floorVolume!=null?floorVolume.contains(pos):(cutY==null||pos.getY()<=cutY)&&blocks.containsKey(pos))return pos.immutable();
            if(tx<=ty && tx<=tz){t=tx;tx+=Math.abs(1.0/dir.x);x+=sx;}
            else if(ty<=tz){t=ty;ty+=Math.abs(1.0/dir.y);y+=sy;}
            else{t=tz;tz+=Math.abs(1.0/dir.z);z+=sz;}
        }
        return null;
    }
    private static double nextBoundary(float ray,float dir,int cell){
        return dir==0?Double.POSITIVE_INFINITY:(cell+(dir>0?1:0)-ray)/dir;
    }
    @Override public boolean mouseClicked(double x,double y,int b){
        if(setup)return super.mouseClicked(x,y,b);
        if(views!=null&&views.click(this,x,y,b)){closeObjects();floorMenu.dismiss();return true;}
        if(b==0 && inObjectPanel(x,y) && y>=objectsTop()+25){
            int row=(int)(y-objectsTop()-25)/OBJECT_ROW,index=row+objectOffset;
            if(row<objectRows()&&index<objectResults.size())locateBuilding(objectResults.get(index));
            return true;
        }
        if(b==0 && floorMenu.open() && y>=FLOOR_TOP){
            int index=floorMenu.indexAt(x,y);
            if(index>=0 && index<=floorOptions.size()){
                var floor=index==0?null:floorOptions.get(index-1);
                if(Objects.equals(floor,floorVolume==null?null:floorVolume.floor))floorMenu.dismiss();
                else showFloor(floor);
            }else floorMenu.dismiss();
            return true;
        }
        if(super.mouseClicked(x,y,b))return true;
        if(b!=0||!overModel(x,y)||!allowed()||pending!=null)return false;
        if(!preview && selected!=null && (tool==Tool.ADD || tool==Tool.ERASE)){
            finishStroke();stroke=new HashSet<>();strokeBuilding=selected;strokeX=x;strokeY=y;paintAt(x,y);return true;
        }
        hit=pick(x,y);
        if(tool==Tool.ENTRANCE){
            if(hit!=null && selected!=null && selected.cells.contains(hit))setEntrance(hit);
            else status="请选择此建筑已标注的方块";
            return true;
        }
        if(tool!=Tool.BOX){
            var building=buildingAt(hit);
            select(building);
            if(preview&&building!=null&&building.entrance==null)locateAnchor=hit;
            status="";return true;
        }
        if(hit==null)return false;
        if(first==null){first=hit;status="已选第一角，再点另一角";return true;}
        var building=new Building();
        for(var pos:BlockPos.betweenClosed(first,hit))if(blocks.containsKey(pos)&&buildingAt(pos)==null)building.cells.add(pos.immutable());
        first=null;tool=Tool.SELECT;
        if(!building.cells.isEmpty()){
            buildings.add(building);workspace.edited();select(building);status="";
            remember(new SelectionEdit(building,Set.of(),Tool.BOX));
        }else status="选区内没有未标记方块";
        return true;
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){
        if(setup)return super.mouseDragged(x,y,b,dx,dy);
        if(views!=null&&views.open())return true;
        if(b==0 && stroke!=null){
            int steps=Math.max(1,(int)Math.ceil(Math.hypot(x-strokeX,y-strokeY)));
            for(int i=1;i<=steps;i++)paintAt(strokeX+(x-strokeX)*i/steps,strokeY+(y-strokeY)*i/steps);
            strokeX=x;strokeY=y;return true;
        }
        if(b==2){panX+=dx;panY+=dy;return true;}
        if(b!=1)return super.mouseDragged(x,y,b,dx,dy);
        yaw+=dx*.6f;pitch=net.minecraft.util.Mth.clamp(pitch+(float)dy*.5f,-80,80);return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==0 && stroke!=null){finishStroke();return true;}
        return super.mouseReleased(x,y,button);
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(setup)return super.keyPressed(key,scan,mods);
        if(views!=null){
            if(key==GLFW.GLFW_KEY_ESCAPE && views.dismiss())return true;
            if(AtlasKeys.OPEN.matches(key,scan)){views.closeMap();return true;}
        }
        if(objectsOpen && key==GLFW.GLFW_KEY_ESCAPE){closeObjects();return true;}
        if(objectsOpen && getFocused()==objectSearch && !objectResults.isEmpty()
                && (key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER)){
            locateBuilding(objectResults.get(objectOffset));return true;
        }
        if(key==GLFW.GLFW_KEY_ESCAPE && floorMenu.dismiss())return true;
        if(viewer && key==GLFW.GLFW_KEY_HOME && !(getFocused() instanceof EditBox)){resetView();return true;}
        if(!preview && getFocused()==sliceHeight && (key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER)){
            applySlice();setFocused(null);return true;
        }
        if(!preview && key==GLFW.GLFW_KEY_Z && hasControlDown() && !(getFocused() instanceof EditBox)){
            undoSelection();return true;
        }
        if(key==GLFW.GLFW_KEY_ESCAPE && tool!=Tool.SELECT){
            finishStroke();tool=Tool.SELECT;first=null;status="";return true;
        }
        if(key==GLFW.GLFW_KEY_ESCAPE && selected!=null){closeDetails();return true;}
        if(key==GLFW.GLFW_KEY_ESCAPE && floorVolume!=null){showFloor(null);return true;}
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean mouseScrolled(double x,double y,double delta){
        if(setup)return super.mouseScrolled(x,y,delta);
        if(views!=null&&views.open())return true;
        if(floorMenu.open()){floorMenu.scroll(delta);return true;}
        if(preview && selected!=null && detailsCard.scroll(x,y,delta))return true;
        if(inObjectPanel(x,y)){
            objectOffset=net.minecraft.util.Mth.clamp(objectOffset+(delta>0?-1:1),0,Math.max(0,objectResults.size()-objectRows()));
            return true;
        }
        if(!overModel(x,y))return false;
        float next=net.minecraft.util.Mth.clamp((float)(zoom*Math.pow(1.15,delta)),.3f,5);
        double ratio=next/zoom;
        panX+=(viewportCenterX()+panX-x)*(ratio-1);
        panY+=(viewportCenterY()+panY-y)*(ratio-1);
        zoom=next;return true;
    }
    @Override public void tick(){
        if(!allowed()){onClose();return;}
        if(!viewer && !inspectedWorkspace)loadWorkspace();
        updateFloors();
        if(viewer && viewerSource!=null){
            var revision=AtlasServerContent.modelRevision(area.id());
            if(!Objects.equals(viewerSource.remoteRevision,revision)||!viewerSource.hidden.equals(hiddenRegions())){
                mesh.close();showFloor(null);discardFloor();
                blocks=new LinkedHashMap<>();lighting.clear();buildings.clear();visible.clear();
                viewerFraming=null;select(null);openViewer();
            }else if(waiting && net.minecraft.Util.getMillis()-lastPacket>20_000)failDownload("区域模型下载超时");
        }else if(pending!=null)collectChunk();
    }
    @Override public void removed(){
        if(floorVolume!=null)showFloor(null);
        if(spareFloor!=null&&!retainView(blocks.size(),mesh.bufferBytes()+spareFloor.mesh.bufferBytes()))discardFloor();
        if(viewer && viewerSource!=null && !blocks.isEmpty() && allowed() && modelGeneration==resourceGeneration
                && retainView(blocks.size(),mesh.bufferBytes())&&viewerSource.hidden.equals(hiddenRegions())
                && Objects.equals(viewerSource.remoteRevision,AtlasServerContent.modelRevision(area.id()))){
            discardViewerCache();
            cachedView=new CachedView(viewerSource,mesh,blocks,lighting,visible,buildings,origin,
                    new Vector3f(boxMin),new Vector3f(boxMax),viewerFraming,yaw,pitch,zoom,panX,panY,
                    spareFloor,net.minecraft.Util.getMillis());
            spareFloor=null;
            mesh=new RegionModelMesh();
            blocks=new LinkedHashMap<>();lighting=new Long2ByteOpenHashMap();visible=new ArrayList<>();buildings=new ArrayList<>();
            selected=null;viewerSource=null;
        }else{mesh.close();discardFloor();}
        clearSlice();waiting=false;download=null;pending=null;pendingLighting=null;reading=null;super.removed();
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){if(views!=null)views.returnToInk();else minecraft.setScreen(parent);}
}
