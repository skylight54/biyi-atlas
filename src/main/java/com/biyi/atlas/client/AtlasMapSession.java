package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import net.minecraft.client.Minecraft;

/** 一个玩家活动地图范围；磁盘探索库与活动区域/GPU缓存分离。 */
public final class AtlasMapSession {
    private static AtlasRegion active;
    private static TerrainSurvey terrain=new TerrainSurvey();
    private static InkStyle publishedStyle=InkStyle.ORIGINAL, draftStyle=InkStyle.ORIGINAL;
    private static String styleRevision="";
    private static boolean prepared, detailed, publishedDetail, reduced;
    private static String draftId="", progressArea="";
    static boolean matches(String id){return active!=null&&active.id().equals(id);}
    static boolean collecting(String id){return id.equals(progressArea)&&(preparation.startsWith("草稿 RUNNING")||preparation.equals("正在请求采集…"));}
    static boolean canPublish(String id){
        return matches(id)&&prepared&&complete()&&detailed&&!reduced&&!collecting(id)
                &&!com.biyi.atlas.net.AreaTerrainMessage.publishing(id);
    }
    static boolean canPublishStyle(String id){
        return matches(id)&&!prepared&&stylePending()&&!collecting(id)&&!styleRevision.isEmpty()
                &&!ProjectRevision.EMPTY.equals(styleRevision)&&!com.biyi.atlas.net.AreaTerrainMessage.publishing(id);
    }
    static String playerVersion(String id){
        if(!matches(id)||state==AreaMapStatus.State.REQUESTING)return "正在读取发布版本…";
        if(state==AreaMapStatus.State.FAILED)return status;
        if(ProjectRevision.EMPTY.equals(styleRevision))return "尚未发布";
        if(reduced&&!prepared)return "传输已降级 · 请拆分大区域";
        return publishedDetail?"2.5D 精细地形":"旧版高度图 · 缺少建筑细节";
    }
    static String draftStatus(String id){
        if(!matches(id)||state==AreaMapStatus.State.REQUESTING)return "正在读取…";
        if(collecting(id))return preparation.replace("草稿 RUNNING","采集中");
        if(reduced&&prepared)return "超出传输上限 · 请拆分大区域";
        if(prepared&&complete()&&detailed)return "已就绪 · "+terrain.size()+" 个采样点";
        if(id.equals(progressArea)&&!preparation.isBlank()&&!preparation.startsWith("草稿 COMPLETE"))
            return preparation.replace("草稿 PAUSED","已暂停").replace("草稿 PARTIAL","有缺口");
        if(prepared)return complete()?"旧版采样 · 请重新采集":"未完成 · "+terrain.size()+" 个采样点";
        return "暂无草稿";
    }
    static String previewSource(){
        if(reduced)return "精度已降低";
        if(state==AreaMapStatus.State.REQUESTING)return "正在读取";
        if(terrain.size()==0)return "无地形数据";
        if(!detailed)return "旧版高度图";
        return prepared?(complete()?"精细草稿":"采集中草稿"):"已发布";
    }
    private static void clearDelivery(){
        prepared=detailed=publishedDetail=reduced=false;
        draftId="";
    }
    static InkStyle style(){
        return Minecraft.getInstance().screen instanceof EditorPreviewScreen && AtlasAuthoring.confirmed()
                ? draftStyle : publishedStyle;
    }
    static InkStyle draftStyle(){return draftStyle;}
    static String styleRevision(){return styleRevision;}
    static boolean stylePending(){return !draftStyle.equals(publishedStyle);}
    private static void loadStyle(String revision,InkStyle style){
        styleRevision=revision;
        publishedStyle=style;
        draftStyle=active==null?style:InkStyleDraft.read(active.id(),revision,style);
    }
    static void editStyle(String id,String revision,InkStyle style) throws java.io.IOException {
        if(!AtlasAuthoring.confirmed()||active==null||!id.equals(active.id())
                ||revision.isEmpty()||!revision.equals(styleRevision))
            throw new java.io.IOException("底图已更新，请重新打开风格");
        InkStyleDraft.save(id,revision,style);
        draftStyle=style;
    }
    private static boolean renderingAuthor;
    private static String renderKey="";
    private static int timer;
    private static String status="未选择地图范围";
    private static long lastProgress;
    private static boolean retried;
    private static AreaMapStatus.State state = AreaMapStatus.State.NO_AREA;
    private static String preparation="尚未启动区域加载";
    public static String preparation(){return preparation;}
    public static boolean complete(){return state == AreaMapStatus.State.COMPLETE;}
    public static AreaMapStatus baseMapStatus() {
        return new AreaMapStatus(active == null ? "" : active.id(), state, terrain.size(), status);
    }
    public static void preparation(String area,String text){progressArea=area;preparation=text;}
    public static String status(){return status;}
    public static void unpublished(String id){
        if(active!=null&&active.id().equals(id)) {
            state = AreaMapStatus.State.UNPUBLISHED;clearDelivery();
            loadStyle(ProjectRevision.EMPTY,InkStyle.ORIGINAL);
            if(!AtlasAuthoring.confirmed()){
                terrain=new TerrainSurvey();
                InkReliefMap.reset();
                AtlasPresentation.clear();
                AtlasTerrainTiles.reset();
            }
            status=AtlasAuthoring.confirmed()?"2.5D 地图尚未发布（当前仅本地预览）":"该区域尚未发布 2.5D 地图";
        }
    }
    public static void receivedPart(String id){
        if(active!=null && active.id().equals(id) && state==AreaMapStatus.State.REQUESTING)
            lastProgress=net.minecraft.Util.getMillis();
    }
    public static void failed(String id,String reason){
        if(active==null || !active.id().equals(id))return;
        state=AreaMapStatus.State.FAILED;
        status=reason;
    }
    static boolean requestStalled(long idleMillis,boolean secondAttempt){
        return idleMillis >= (secondAttempt ? 16000 : 8000);
    }
    static AtlasRegion containing(Iterable<AtlasRegion> areas,double x,double z){
        AtlasRegion best=null;
        double size=Double.POSITIVE_INFINITY;
        for(var area:areas){
            if(!area.mapArea()||area.isChild()||area.layer()!=0||!area.contains(x,z))continue;
            double candidate=area.area();
            if(candidate<size){best=area;size=candidate;}
        }
        return best;
    }
    public static AtlasRegion active(){return active;}
    public static void reset(){ReliefMapScreen.clearCache();InkReliefMap.reset();active=null;clearDelivery();progressArea="";state=AreaMapStatus.State.NO_AREA;preparation="尚未启动区域加载";AtlasPresentation.resetLibrary();terrain=new TerrainSurvey();renderKey="";timer=0;status="未选择地图范围";com.biyi.atlas.net.AreaTerrainMessage.clearTerrain();}
    public static void tick(){
        var c=Minecraft.getInstance();
        if(c.player==null||c.level==null||++timer%5!=0)return;
        if(!AtlasAuthoring.known())return;
        // Editing must remain possible before the author has earned the player unlock.
        boolean editing=AtlasAuthoring.confirmed()&&(c.screen instanceof EditorAtlasScreen||c.screen instanceof InkStyleScreen);
        if(active!=null){
            var current=AtlasContent.get().regionById(active.id());
            if(current==null || !current.mapArea() || (!editing&&!AtlasVisibility.regionVisible(active.id()))
                    || (c.screen==null && !current.dimension().equals(c.level.dimension().location()))){
                reset();
                AtlasTerrainTiles.reset();
            }else if(current!=active)select(current);
        }
        if(c.screen==null || active==null){
            var areas=AtlasContent.get().mapAreas(c.level.dimension().location());
            areas.removeIf(r->r.layer()!=0 || !editing&&!AtlasVisibility.regionVisible(r.id()));
            double x=c.player.getX(),z=c.player.getZ();
            var candidate=containing(areas,x,z);
            // Only an author needs a nearest-area fallback for editing outside the map.
            if(candidate==null && active==null && AtlasAuthoring.confirmed()){
                candidate=areas.stream().min(java.util.Comparator.comparingDouble(r->{
                    double[] b=r.bounds();
                    return Math.hypot((b[0]+b[2])/2-x,(b[1]+b[3])/2-z);
                })).orElse(null);
            }
            if(candidate!=null && candidate!=active)select(candidate);
        }
        if(active==null || state!=AreaMapStatus.State.REQUESTING)return;
        long now=net.minecraft.Util.getMillis();
        if(!requestStalled(now-lastProgress,retried))return;
        if(retried || c.getConnection()==null){
            failed(active.id(),"底图接收超时");
            return;
        }
        retried=true;
        lastProgress=now;
        status="底图接收中断，正在重试…";
        com.biyi.atlas.net.AreaTerrainMessage.request(active.id());
    }
    public static void select(AtlasRegion area){
        var c=Minecraft.getInstance();
        com.biyi.atlas.net.AreaTerrainMessage.clearTerrain();
        InkReliefMap.reset();
        AtlasPresentation.clear();
        active=area;state=AreaMapStatus.State.REQUESTING;clearDelivery();
        loadStyle("",InkStyle.ORIGINAL);
        status="正在请求区域底图…";
        lastProgress=net.minecraft.Util.getMillis();
        retried=false;
        terrain=AtlasAuthoring.confirmed()?AtlasStorage.get(area.dimension()).terrain().filtered((x,z)->area.contains(x,z)):new TerrainSurvey();
        AtlasTerrainTiles.reset();
        if(c.getConnection()!=null)com.biyi.atlas.net.AreaTerrainMessage.request(area.id());
    }
    public static TerrainSurvey terrain(){return terrain;}
    public static void receive(String id,net.minecraft.nbt.CompoundTag tag){
        if(active==null||!active.id().equals(id))return;
        TerrainSurvey incoming=new TerrainSurvey();incoming.load(tag);
        terrain=incoming;AtlasTerrainTiles.reset();
        prepared=tag.getBoolean("draft");
        detailed=tag.contains("groundRelief")&&tag.contains("sceneRelief");
        reduced=tag.getBoolean("reduced");
        publishedDetail=prepared?tag.getBoolean("publishedDetail"):detailed;
        draftId=tag.getString("draftId");
        loadStyle(tag.contains("revision")?tag.getString("revision"):ProjectRevision.EMPTY,InkStyle.read(tag));
        state=tag.getBoolean("complete") ? AreaMapStatus.State.COMPLETE : AreaMapStatus.State.PARTIAL;
        if(AtlasAuthoring.allowed()){
            AtlasStorage.get(active.dimension()).terrain().mergeFrom(incoming);AtlasStorage.markDirty();
        }
        AtlasPresentation.receive(active,tag);
        status=previewSource()+" · "+incoming.size()+" 个采样点"+(prepared?" · 待发布":"");
    }
    public static void rendering(boolean author,AtlasRegion area){
        renderingAuthor=author;
        String key=(author?"author":area==null?"none":area.id());
        if(!key.equals(renderKey)){renderKey=key;AtlasTerrainTiles.reset();}
    }
    public static boolean tileInScope(int tx,int tz){
        if(renderingAuthor)return true;
        if(active==null)return false;
        double[] b=active.bounds();return tx*128<b[2]&&(tx+1)*128>b[0]&&tz*128<b[3]&&(tz+1)*128>b[1];
    }
    public static boolean inside(double x,double z){return active!=null&&active.contains(x,z);}
    public static int visibilityStamp(){
        return java.util.Objects.hash(renderKey,AtlasContent.get().contentRevision(),AtlasServerView.ids(),
                AtlasServerView.authoritative(),(int)(System.currentTimeMillis()/2000));
    }
    static String publishStyle(String id){
        if(!AtlasAuthoring.confirmed()||active==null||!id.equals(active.id())||!stylePending())
            return "请先为当前大区域保存风格草稿";
        if(prepared||styleRevision.isEmpty()||ProjectRevision.EMPTY.equals(styleRevision))
            return "请在完成采集后随 2.5D 地图一起发布";
        var change=new net.minecraft.nbt.CompoundTag();
        draftStyle.write(change);
        change.putString("styleBase",styleRevision);
        change.putBoolean("styleOnly",true);
        try{com.biyi.atlas.net.AreaTerrainMessage.publish(id,change);}
        catch(IllegalStateException ex){return ex.getMessage();}
        return "正在发布地图风格";
    }
    public static String publish(String id){
        AtlasRegion area=AtlasContent.get().regionById(id);
        if(!AtlasAuthoring.allowed()||area==null||!area.mapArea())return "请选择一个有效的地图范围单位（mapArea）";
        if(area.layer()!=0||!area.dimension().equals(net.minecraft.world.level.Level.OVERWORLD.location()))return "底图采集发布当前支持主世界地表；其他层保留作者图片与元素";
        if(!matches(id))return "请先读取此大区域的地图版本";
        if(!canPublish(id))return "需要完整的 2.5D 采集草稿 · "+draftStatus(id);
        if(com.biyi.atlas.net.PublishClient.paused())return com.biyi.atlas.net.PublishClient.status(null);
        // The authoritative draft already lives on the server. Never re-upload the editor's 2D cache.
        var data=new net.minecraft.nbt.CompoundTag();
        data.putBoolean("draftOnly",true);
        data.putString("draftId",draftId);
        if(stylePending()){
            draftStyle.write(data);
            data.putString("styleBase",styleRevision);
        }
        try{com.biyi.atlas.net.AreaTerrainMessage.publish(id,data);}
        catch(IllegalStateException e){return e.getMessage();}
        return "正在发布 2.5D 地图…";
    }
    public static String prepare(String id){
        var c=Minecraft.getInstance();var area=AtlasContent.get().regionById(id);
        if(!AtlasAuthoring.allowed()||c.player==null||area==null||!area.mapArea())return "请先选择作者地图范围";
        if(area.layer()!=0||!area.dimension().equals(net.minecraft.world.level.Level.OVERWORLD.location()))return "区域准备当前只支持主世界地表层";
        if(com.biyi.atlas.net.PublishClient.paused())return com.biyi.atlas.net.PublishClient.status(null);
        if(collecting(id))return "当前区域正在采集";
        ClientEvents.uploadContent();
        if(!matches(id))select(area);
        preparation(id,"正在请求采集…");
        com.biyi.atlas.net.AreaTerrainMessage.prepare(id);
        return "已请求采集 2.5D 地形，可在发布窗口查看进度";
    }
}
