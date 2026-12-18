package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.InkStyle;
import com.biyi.atlas.map.MapViewport;
import com.biyi.atlas.map.TerrainSurvey;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

/** North-up projection with a shared overview and up to two bounded close-ups. */
final class InkReliefMap {
    private static final int HUD_PIXELS=1_048_576;
    // At most 48 MB of RGBA colour + light on the GPU, plus 24 MB of picking indices.
    private static final long DETAIL_PIXELS=6_000_000L;

    private record Source(AtlasRegion area,TerrainSurvey terrain,List<AtlasRegion> locked,List<AtlasRegion> regions) {}
    private record Prepared(InkReliefRaster.Surface surface,NativeImage image,NativeImage lighting,InkFrontiers zones) {
        void close(){
            image.close();
            if(lighting!=null)lighting.close();
        }
    }
    private static final class Bake {
        final InkReliefRaster.Window window;
        volatile boolean cancelled;
        Bake(InkReliefRaster.Window window){this.window=window;}
    }
    private static final class Job {
        final Source source;
        final List<AtlasRegion> regions = AtlasContent.get().regions();
        final java.util.Set<String> visible = java.util.Set.copyOf(AtlasServerView.ids());
        final boolean authoritative = AtlasServerView.authoritative();
        final int minY,maxY,maxTexture;
        final boolean dynamicLight=InkReliefShader.available();
        final Bake overviewBake=new Bake(null);
        InkReliefRaster.Window desired,attempted;

        Layer preview,overview,detail,previous;
        boolean unavailable,chartRequested;
        ResourceLocation chart;
        final List<AtlasRegion> indexed;
        Bake detailBake,hudBake;
        Layer hud;
        InkReliefRaster.Window hudAttempt;
        long nextHud;
        Map<BlockState,InkBlockPalette.Material> palette=Map.of();

        Job(Source source,int minY,int maxY,int maxTexture){
            this.source=source;
            indexed=source.regions.stream().sorted(java.util.Comparator.comparingDouble(AtlasRegion::area)).limit(254)
                    .sorted(java.util.Comparator.comparingDouble(AtlasRegion::area).reversed()).toList();
            this.minY=minY;
            this.maxY=maxY;
            this.maxTexture=maxTexture;
        }
    }
    private static final java.util.concurrent.Executor WORKER=Executors.newSingleThreadExecutor(task->{
        var thread=new Thread(task,"biyi-ink-relief");
        thread.setDaemon(true);
        return thread;
    });
    private static Job active;

    static void reset(){
        if(active==null)return;
        active.overviewBake.cancelled=true;
        if(active.detailBake!=null)active.detailBake.cancelled=true;
        if(active.chart!=null)Minecraft.getInstance().getTextureManager().release(active.chart);
        if(active.hudBake!=null)active.hudBake.cancelled=true;
        release(active.hud);
        release(active.preview);
        release(active.overview);
        release(active.detail);
        release(active.previous);
        active=null;
    }

    private static void release(Layer layer){
        if(layer==null)return;
        var textures=Minecraft.getInstance().getTextureManager();
        textures.release(layer.texture);
        if(layer.lighting!=null)textures.release(layer.lighting);
    }

    private static Source source(AtlasRegion area,TerrainSurvey terrain){
        // Skip the recursive region walk only if both geometry and server visibility still match.
        if(active!=null && active.source.area==area && active.source.terrain==terrain &&
                active.authoritative && AtlasServerView.authoritative() &&
                active.visible.equals(AtlasServerView.ids()) && AtlasContent.get().matchesRegions(active.regions))
            return active.source;
        var locked=AtlasContent.get().regionsAt(area.dimension(),0).stream()
                .filter(r->!AtlasVisibility.regionVisible(r.id())&&(!r.isChild()||r.childLocksContent())).toList();
        var regions=AtlasContent.get().descendantsOf(area.id()).stream()
                .filter(r->r.layer()==0&&r.dimension().equals(area.dimension())&&AtlasVisibility.regionVisible(r.id()))
                .toList();
        return new Source(area,terrain,locked,regions);
    }

    // The world view is orthographic. Build its small ink chart only for the active,
    // already surveyed area, using exactly the same masked cells as the relief.
    static boolean drawChart(GuiGraphics g,MapViewport camera,AtlasRegion area){
        var job=active;
        if(job==null||job.overview==null||job.source.area!=area||!AtlasVisibility.regionVisible(area.id())
                ||!job.source.equals(source(area,AtlasMapSession.terrain())))return false;
        var surface=job.overview.surface;
        if(!job.chartRequested){
            job.chartRequested=true;
            var client=Minecraft.getInstance();
            CompletableFuture.supplyAsync(()->InkFrontiers.chart(surface),WORKER).whenComplete((image,error)->
                    client.execute(()->{
                        if(error!=null)com.mojang.logging.LogUtils.getLogger().warn("Could not prepare world chart",error);
                        else if(active!=job)image.close();
                        else job.chart=register("biyi_world_chart",image);
                    }));
        }
        if(job.chart==null)return false;
        var pose=g.pose();pose.pushPose();
        try{
            pose.translate(camera.screenX(surface.originX()),camera.screenY(surface.originZ()),0);
            int resolution=InkFrontiers.chartScale(surface);
            int w=surface.columns()*resolution,h=surface.rows()*resolution;
            float scale=(float)(camera.pixelsPerBlock()*surface.step()/resolution);
            pose.scale(scale,scale,1);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            g.blit(job.chart,0,0,0f,0f,w,h,w,h);
        }finally{pose.popPose();}
        return true;
    }

    static Projection frame(AtlasRegion area,MapViewport camera,int seaLevel){
        if(!ready(area))return null;
        return new Projection(active.overview,detailFor(active,camera,seaLevel),camera,seaLevel);
    }

    // HUD uploads have a separate, bounded slot. A walking player never evicts the M map.
    static Projection hud(AtlasRegion area,MapViewport camera,double playerY){
        if(!ready(area))return preview(area,camera,playerY);
        var job=active;
        int base=Minecraft.getInstance().level.getSeaLevel();
        var view=hudView(camera,playerY,base);
        double zoom=camera.pixelsPerBlock()*Minecraft.getInstance().getWindow().getGuiScale();
        int density=hudDensity(view,zoom,job.maxTexture);
        var current=job.hud;
        boolean covered=current!=null&&current.covers(view);
        if(density>job.overview.surface.density()&&job.hudBake==null
                &&(!covered||!current.covers(view.expand(12,24))||current.surface.density()<density)){
            long now=System.nanoTime();
            var window=new InkReliefRaster.Window(view.buffered(),base,density);
            if(now>=job.nextHud&&!window.equals(job.hudAttempt)){
                job.nextHud=now+350_000_000L;
                job.hudAttempt=window;
                job.hudBake=new Bake(window);
                start(job,job.hudBake);
            }
        }
        // Draw as a single layer because the HUD pose can be rotated and translated.
        return new Projection(covered?current:job.overview,null,camera,playerY);
    }

    static InkReliefRaster.ViewBox hudView(MapViewport camera,double y,int reference){
        var view=InkReliefRaster.ViewBox.visible(camera);
        double dz=(reference-y)*InkReliefRaster.ELEVATION/InkReliefRaster.DEPTH;
        return new InkReliefRaster.ViewBox(view.west(),view.north()+dz,view.east(),view.south()+dz);
    }

    static int hudDensity(InkReliefRaster.ViewBox view,double zoom,int maxTexture){
        int target=zoom>4?8:zoom>1?4:2;
        return new InkReliefRaster.Window(view.buffered(),0,target).supportedDensity(maxTexture,HUD_PIXELS);
    }

    // Only the waiting background and the HUD use this projection. No picking or unlock
    // animation is allowed until the final depth, light and region data are available.
    static Projection preview(AtlasRegion area,MapViewport camera,double baseY){
        if(active==null || active.source.area!=area || active.preview==null)return null;
        return new Projection(active.preview,null,camera,baseY);
    }

    private static boolean ready(AtlasRegion area){
        var terrain=AtlasMapSession.terrain();
        if(terrain.size()==0){reset();return false;}
        var source=source(area,terrain);
        if(active==null||!active.source.equals(source)||active.dynamicLight!=InkReliefShader.available()){
            reset();
            var client=Minecraft.getInstance();
            active=new Job(source,client.level.getMinBuildHeight(),client.level.getMaxBuildHeight(),
                    Math.min(4096,RenderSystem.maxSupportedTextureSize()));
            prepareOverview(active,client);
        }
        return active.overview!=null;
    }

    static boolean unavailable(){return active!=null&&active.unavailable;}

    private static void prepareOverview(Job job,Minecraft client){
        CompletableFuture.supplyAsync(job.source.terrain::reliefMaterials,WORKER).whenComplete((states,error)->
                client.execute(()->{
                    if(active!=job||job.overviewBake.cancelled)return;
                    try{
                        if(error==null)job.palette=InkBlockPalette.capture(states);
                    }catch(RuntimeException badModel){
                        com.mojang.logging.LogUtils.getLogger().warn("Could not sample map materials from the active resource pack",badModel);
                    }
                    start(job,job.overviewBake);
                }));
    }

    private static Layer detailFor(Job job,MapViewport camera,int seaLevel){
        double zoom=camera.pixelsPerBlock()*Minecraft.getInstance().getWindow().getGuiScale();
        double baseDensity=job.overview.surface.density();
        var visible=InkReliefRaster.ViewBox.visible(camera);
        if(zoom<1||zoom<=baseDensity*.85){
            stopDetail(job);
            return null;
        }
        var detail=job.detail;
        boolean covered=detail!=null&&detail.covers(visible);
        var previous=job.previous;
        if(previous!=null && previous.covers(visible)
                && (!covered || previous.surface.density()>detail.surface.density())){
            job.previous=detail;
            job.detail=previous;
            detail=previous;
            covered=true;
        }
        int targetDensity=zoom>=5?8:zoom>=2.5||baseDensity>=2?4:2;
        var window=new InkReliefRaster.Window(visible.buffered(),seaLevel,targetDensity);
        int density=window.supportedDensity(job.maxTexture);
        boolean usable=detail!=null&&detail.window.box().intersects(visible);
        if(density<=baseDensity) {
            stopDetail(job);
            return covered?detail:null;
        }
        // Start before reaching the edge. Keep an in-flight bake while it still
        // intersects the view instead of restarting it on every 32-block crossing.
        if(covered&&detail.surface.density()>=density&&detail.covers(visible.expand(20,24))){
            stopDetail(job);
            return detail;
        }
        job.desired=window;
        if(job.detailBake!=null&&!job.detailBake.window.box().intersects(visible))stopDetail(job);
        if(job.detailBake==null&&!window.equals(job.attempted)){
            job.attempted=window;
            job.detailBake=new Bake(window);
            start(job,job.detailBake);
        }
        return usable?detail:null;
    }

    private static void stopDetail(Job job){
        job.desired=null;
        if(job.detailBake==null)return;
        job.detailBake.cancelled=true;
        job.detailBake=null;
        job.attempted=null;
    }

    static boolean keepPrevious(int width,int height,int oldWidth,int oldHeight){
        return (long)width*height+(long)oldWidth*oldHeight<=DETAIL_PIXELS;
    }

    private static void start(Job job,Bake bake){
        var client=Minecraft.getInstance();
        CompletableFuture.supplyAsync(()->prepare(job,bake,client),WORKER).whenComplete((prepared,error)->
                client.execute(()->upload(job,bake,prepared,error)));
    }

    private static void publishPreview(Job job,InkReliefRaster.Surface surface,InkReliefRaster.Preview preview,Minecraft client){
        if(job.overviewBake.cancelled)return;
        int width=preview.width(),height=preview.height();
        var image=new NativeImage(width,height,false);
        for(int y=0;y<height;y++)for(int x=0;x<width;x++)image.setPixelRGBA(x,y,preview.pixels()[y*width+x]);
        client.execute(()->{
            if(active!=job||job.overviewBake.cancelled||job.overview!=null||job.unavailable){
                image.close();return;
            }
            try{
                job.preview=new Layer(surface,register("biyi_ink_preview",image),null,false,null,new InkFrontiers(job.indexed));
            }catch(RuntimeException failure){
                com.mojang.logging.LogUtils.getLogger().warn("Skipping temporary ink overview",failure);
            }
        });
    }

    private static Prepared prepare(Job job,Bake bake,Minecraft client){
        if(bake.cancelled)return null;
        var source=job.source;
        var bitmap=InkReliefRaster.bake(source.area,source.terrain,source.locked,job.minY,job.maxY,
                job.maxTexture,bake.window,job.palette,()->bake.cancelled,
                bake.window==null?(s,p)->publishPreview(job,s,p,client):null);
        if(bitmap==null||bake.cancelled)return null;
        var surface=bitmap.surface();
        var image=new NativeImage(surface.width(),surface.height(),false);
        var lighting=bitmap.lights()==null?null:new NativeImage(surface.width(),surface.height(),false);
        var zones=new InkFrontiers(job.indexed);
        var grid=job.dynamicLight?new InkFrontiers.Grid(surface,job.indexed):null;
        var result=new Prepared(surface,image,lighting,zones);
        for(int y=0;y<surface.height();y++){
            if(bake.cancelled){result.close();return null;}
            for(int x=0;x<surface.width();x++){
                int i=y*surface.width()+x,pixel=bitmap.pixels()[i];
                if(lighting!=null){
                    int light=bitmap.lights()[i];
                    if(job.dynamicLight){
                        int channels=((light>>4&15)*17)|((light&15)*17<<8)|((light&0xffff00)<<8);
                        lighting.setPixelRGBA(x,y,channels);
                    }else{
                        lighting.setPixelRGBA(x,y,InkReliefRaster.nightPixel(pixel,light&255));
                        pixel=InkReliefRaster.dayPixel(pixel,light&255);
                    }
                }
                if(grid!=null&&pixel!=0){
                    int id=grid.at(surface,x,surface.owners()[i]);
                    zones.include(id,x,y);
                    pixel=(pixel&0xffffff)|(id<<24);
                }
                image.setPixelRGBA(x,y,pixel);
            }
        }
        return result;
    }

    private static void upload(Job job,Bake bake,Prepared prepared,Throwable error){
        if(error!=null&&!bake.cancelled)com.mojang.logging.LogUtils.getLogger().warn("Could not build the ink relief map",error);
        boolean hud=bake==job.hudBake;
        boolean closeUp=bake.window!=null&&!hud;
        if(active!=job||bake.cancelled){
            if(prepared!=null)prepared.close();
            return;
        }
        if(hud)job.hudBake=null;
        if(!closeUp&&!hud){
            release(job.preview);
            job.preview=null;
        }
        if(closeUp){
            job.detailBake=null;
            if(job.desired==null||!bake.window.box().intersects(job.desired.box())){
                job.attempted=null;
                if(prepared!=null)prepared.close();
                return;
            }
        }
        if(prepared==null){
            if(hud&&error!=null){
                job.hudAttempt=null;
                job.nextHud=System.nanoTime()+2_000_000_000L;
            }
            if(!closeUp&&!hud)job.unavailable=true;
            return;
        }
        if(closeUp&&prepared.surface.density()<=job.overview.surface.density()){
            prepared.close();
            return;
        }
        if(closeUp){
            // Evict before allocating a new texture pair. Never keep a redundant lower-resolution window.
            release(job.previous);
            job.previous=null;
            var old=job.detail;
            if(old!=null && (!keepPrevious(prepared.surface.width(),prepared.surface.height(),old.surface.width(),old.surface.height())
                    || bake.window.box().contains(old.window.box()) && prepared.surface.density()>=old.surface.density())){
                release(old);
                job.detail=null;
            }
        }
        var name=hud?"biyi_ink_hud":closeUp?"biyi_ink_detail":"biyi_ink_relief";
        ResourceLocation id=null, lighting=null;
        try{
            id=register(name,prepared.image);
            if(prepared.lighting!=null)lighting=register(name+"_light",prepared.lighting);
        }catch(RuntimeException | Error failure){
            if(id!=null)Minecraft.getInstance().getTextureManager().release(id);
            prepared.close();
            throw failure;
        }
        var layer=new Layer(prepared.surface,id,lighting,job.dynamicLight,bake.window,prepared.zones);
        if(hud){
            release(job.hud);
            job.hud=layer;
        }else if(closeUp){
            job.previous=job.detail;
            job.detail=layer;
        }else job.overview=layer;
    }

    private static long nextTexture;

    /** Immutable pixels. Resource reload invalidates the entire projection via AtlasContentReloadListener. */
    private static final class ReliefTexture extends AbstractTexture {
        @Override public void load(net.minecraft.server.packs.resources.ResourceManager resources) {}
        @Override public void close(){releaseId();}
    }

    private static ResourceLocation register(String name,NativeImage image){
        RenderSystem.assertOnRenderThread();
        var texture=new ReliefTexture();
        var id=ResourceLocation.fromNamespaceAndPath("biyi_atlas","dynamic/"+name+"_"+(++nextTexture));
        try(image){
            TextureUtil.prepareImage(texture.getId(),image.getWidth(),image.getHeight());
            texture.bind();
            image.upload(0,0,0,false);
            texture.setFilter(true,false);
            Minecraft.getInstance().getTextureManager().register(id,texture);
            return id;
        }catch(RuntimeException | Error error){
            texture.close();
            throw error;
        }
    }

    record Layer(InkReliefRaster.Surface surface,ResourceLocation texture,ResourceLocation lighting,boolean dynamicLight,InkReliefRaster.Window window,InkFrontiers zones) {
        boolean covers(InkReliefRaster.ViewBox box){return window!=null&&window.box().contains(box);}
        double scale(MapViewport camera){return camera.pixelsPerBlock()/surface.density();}
        double left(MapViewport camera){return camera.width()*.5-surface.textureX(camera.centerX())*scale(camera);}
        double top(MapViewport camera,double baseY){return camera.height()*.5-surface.textureY(camera.centerZ(),baseY)*scale(camera);}

        void draw(GuiGraphics g,MapViewport camera,double baseY,float darkness,AtlasRegion selected,AtlasRegion growing,float progress,InkFrontiers.Box bounds,InkStyle style){
            float scale=(float)scale(camera);
            var pose=g.pose();
            pose.pushPose();
            pose.translate(left(camera),top(camera,baseY),0);
            pose.scale(scale,scale,1);
            try{
                if(dynamicLight){
                    int target=zones.code(growing);
                    if(growing!=null&&target<0)target=InkFrontiers.ALL;
                    InkReliefShader.draw(g,texture,lighting,surface.width(),surface.height(),darkness,
                            zones.code(selected),target,progress,bounds==null?zones.bounds(target,surface):bounds,style);
                }else{
                    if(darkness<1)blit(g,texture);
                    if(darkness>0){
                        g.setColor(1,1,1,darkness);
                        try{blit(g,lighting);}finally{g.setColor(1,1,1,1);}
                    }
                }
            }finally{pose.popPose();}
        }
        private void blit(GuiGraphics g,ResourceLocation image){
            g.blit(image,0,0,surface.width(),surface.height(),0,0,
                    surface.width(),surface.height(),surface.width(),surface.height());
        }
    }

    record Projection(Layer overview,Layer detail,MapViewport camera,double baseY) {
        InkReliefRaster.Surface surface(){return overview.surface;}
        private Layer visibleLayer(){return detail!=null?detail:overview;}
        int x(double worldX){return (int)Math.round(camera.screenX(worldX));}
        /** Explicit heights stay on the authored floor, even beneath a roof or canopy. */
        int markerY(com.biyi.atlas.map.AtlasPlace place){
            if(place.blockY()==null)return y(place.x(),place.z());
            return worldY(place.z(),place.blockY());
        }
        int worldY(double z,double altitude){
            var layer=visibleLayer();
            return (int)Math.round(layer.top(camera,baseY)+layer.surface.textureY(z,altitude)*layer.scale(camera));
        }
        int pinY(double x,double z,Double mapY){
            return mapY==null?y(x,z):worldY(z,mapY);
        }
        double pinAltitude(double z,double screenY){
            var layer=visibleLayer();
            return layer.surface.projectedAltitude(z,(screenY-layer.top(camera,baseY))/layer.scale(camera));
        }
        int y(double worldX,double worldZ){
            var layer=visibleLayer();
            double altitude=layer.surface.altitude(worldX,worldZ,detail==null?baseY:Double.NaN);
            if(Double.isNaN(altitude))altitude=surface().altitude(worldX,worldZ,baseY);
            return (int)Math.round(layer.top(camera,baseY)+layer.surface.textureY(worldZ,altitude)*layer.scale(camera));
        }
        double[] surfacePoint(double x,double y){
            var layer=visibleLayer();
            if(detail!=null&&!detail.covers(InkReliefRaster.ViewBox.visible(camera))&&!clip().contains(x,y))layer=overview;
            return layer.surface.worldAt((x-layer.left(camera))/layer.scale(camera),(y-layer.top(camera,baseY))/layer.scale(camera));
        }
        double[] pick(double x,double y){
            var cell=surfacePoint(x,y);
            return cell!=null?cell:new double[]{camera.worldX(x),
                    camera.worldZ(camera.height()*.5+(y-camera.height()*.5)/InkReliefRaster.DEPTH)};
        }
        MapViewport fit(){
            var surface=surface();
            double zoom=Math.min((camera.width()-34.0)/surface.width(),(camera.height()-54.0)/surface.height())*surface.density();
            double worldZPerPixel=1/(surface.density()*InkReliefRaster.DEPTH);
            double centerZ=surface.originZ()+(surface.height()*.5-surface.textureY(surface.originZ(),baseY))*worldZPerPixel;
            double centerX=surface.originX()+surface.columns()*surface.step()*.5;
            return new MapViewport(camera.width(),camera.height(),centerX,centerZ,Math.max(.001,Math.min(4,zoom)));
        }
        Projection withCamera(MapViewport camera){
            var layer=detail!=null&&detail.covers(InkReliefRaster.ViewBox.visible(camera))?detail:null;
            return new Projection(overview,layer,camera,baseY);
        }
        float darkness(net.minecraft.client.multiplayer.ClientLevel level,float delta){
            if(visibleLayer().lighting==null||!level.dimensionType().hasSkyLight())return 0;
            return net.minecraft.util.Mth.clamp((1-level.getSkyDarken(delta))/.8f,0,1);
        }
        MapViewport focus(AtlasRegion region){
            if(!region.isChild())return fit();
            var s=surface();
            var box=overview.zones.bounds(overview.zones.code(region),s);
            double ppb=Math.min(4,Math.min(camera.width()*.68/box.width(),camera.height()*.62/box.height())*s.density());
            double x=s.imageWest()+(box.x()+box.width()*.5-InkReliefRaster.PAD)/s.density();
            double z=s.imageNorth()+(box.y()+box.height()*.5-s.textureY(s.imageNorth(),baseY))/(s.density()*InkReliefRaster.DEPTH);
            return new MapViewport(camera.width(),camera.height(),x,z,Math.max(.001,ppb));
        }
        void draw(GuiGraphics g,float darkness,AtlasRegion selected,AtlasRegion growing,float progress){
            draw(g,darkness,selected,growing,progress,AtlasMapSession.style());
        }
        void draw(GuiGraphics g,float darkness,AtlasRegion selected,AtlasRegion growing,float progress,InkStyle style){
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            // Keep the same fragment coordinates throughout the reveal, even when the
            // high-resolution window becomes available after the camera settles.
            var layer=visibleLayer();
            if(growing!=null&&progress<1&&!overview.dynamicLight){
                int half=(int)Math.ceil(camera.height()*.5*progress);
                if(half==0)return;
                g.enableScissor(0,camera.height()/2-half,camera.width(),camera.height()/2+half+1);
                try{layer.draw(g,camera,baseY,darkness,selected,growing,progress,null,style);}
                finally{g.disableScissor();}
                return;
            }
            InkFrontiers.Box bounds=null;
            if(growing!=null){
                var s=surface();
                var box=overview.zones.bounds(overview.zones.code(growing),s);
                double ratio=layer.surface.density()/s.density();
                double x=(overview.left(camera)-layer.left(camera))/layer.scale(camera);
                double y=(overview.top(camera,baseY)-layer.top(camera,baseY))/layer.scale(camera);
                bounds=new InkFrontiers.Box((int)Math.round(x+box.x()*ratio),(int)Math.round(y+box.y()*ratio),
                        Math.max(1,(int)Math.round(box.width()*ratio)),Math.max(1,(int)Math.round(box.height()*ratio)));
            }
            if(detail!=null&&growing==null&&!detail.covers(InkReliefRaster.ViewBox.visible(camera))){
                var r=clip();
                // The inset removes the cropped texture's artificial gold outline. Never
                // show coarse terrain through a transparent or locked part of the detail.
                drawPart(g,overview,0,0,camera.width(),r.top,darkness,selected,style);
                drawPart(g,overview,0,r.bottom,camera.width(),camera.height(),darkness,selected,style);
                drawPart(g,overview,0,r.top,r.left,r.bottom,darkness,selected,style);
                drawPart(g,overview,r.right,r.top,camera.width(),r.bottom,darkness,selected,style);
                drawPart(g,detail,r.left,r.top,r.right,r.bottom,darkness,selected,style);
            }else layer.draw(g,camera,baseY,darkness,selected,growing,progress,bounds,style);
        }
        private record Clip(int left,int top,int right,int bottom){
            boolean contains(double x,double y){return x>=left&&x<right&&y>=top&&y<bottom;}
        }
        private Clip clip(){
            double scale=detail.scale(camera),x=detail.left(camera),y=detail.top(camera,baseY);
            double pad=InkReliefRaster.PAD+2;
            return new Clip(clampPixel(x+pad*scale,camera.width()),clampPixel(y+pad*scale,camera.height()),
                    clampPixel(x+(detail.surface.width()-pad)*scale,camera.width()),
                    clampPixel(y+(detail.surface.height()-pad)*scale,camera.height()));
        }
        private static int clampPixel(double value,int limit){
            return (int)Math.max(0,Math.min(limit,Math.round(value)));
        }
        private void drawPart(GuiGraphics g,Layer layer,int left,int top,int right,int bottom,float darkness,
                              AtlasRegion selected,InkStyle style){
            if(right<=left||bottom<=top)return;
            g.enableScissor(left,top,right,bottom);
            try{layer.draw(g,camera,baseY,darkness,selected,null,1,null,style);}
            finally{g.disableScissor();}
        }
    }
}
