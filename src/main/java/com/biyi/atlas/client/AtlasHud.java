package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** HUD 指路：小地图与世界空间追踪共用玩家当前选定的目标。 */
@Mod.EventBusSubscriber(modid = BiyiAtlas.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class AtlasHud {

    static float heading(float yaw) {
        double angle = Math.toRadians(yaw + 180);
        return (float)Math.toDegrees(Math.atan2(Math.sin(angle), InkReliefRaster.DEPTH * Math.cos(angle)));
    }

    record Placement(int left, int top, int size, int reserved) {}

    private static final class Environment {
        static final boolean HAS_SECOND_MAP = net.minecraftforge.fml.ModList.get().isLoaded("journeymap")
            || net.minecraftforge.fml.ModList.get().isLoaded("xaerominimap");
    }

    static Placement placement(int width, int height) {
        return placement(width, height, AtlasSettings.corner(), AtlasSettings.avoid() && Environment.HAS_SECOND_MAP);
    }

    static Placement placement(int width, int height, AtlasSettings.Corner corner, boolean avoid) {
        int size = Math.min(112, Math.min(width / 4, height / 3));
        boolean right = corner == AtlasSettings.Corner.右上 || corner == AtlasSettings.Corner.右下;
        boolean bottom = corner == AtlasSettings.Corner.左下 || corner == AtlasSettings.Corner.右下;
        int reserved = avoid && right && !bottom ? Math.max(size + 10, width / 5) : 0;
        int left = right ? width - size - 6 - reserved : 6;
        return new Placement(left, bottom ? height - size - 6 : 6, size, reserved);
    }

    private static void renderMap(GuiGraphics g, Minecraft mc, float tick, Placement placement,
                                  AtlasTracker.Target target, AtlasTracker.Anchor anchor) {
        int left = placement.left(), top = placement.top(), size = placement.size();
        var player = mc.player;
        var position = player.getPosition(tick);
        float heading = heading(player.getViewYRot(tick));
        boolean near = false;
        NavigationProjection.Point targetMark=null;
        // Bound the visible square after rotation, including a margin for marker icons.
        int extent = 2 * (int)Math.ceil(size * Math.sqrt(.5) + 8);
        var camera = AtlasSettings.hudCamera(extent, position.x, position.z);
        var dimension = mc.level.dimension().location();
        var area = AtlasMapSession.active();
        boolean visible = AtlasAuthoring.known() && AtlasServerView.authoritative() && area != null
                && area.layer() == 0 && dimension.equals(area.dimension()) && AtlasServerView.visible(area.id());
        var relief = visible ? InkReliefMap.hud(area,camera,position.y) : null;
        boolean caption=visible&&known(dimension,position.x,position.z);
        g.fill(left-2, top-2, left+size+2, top+size+2, 0xe4192f31);
        g.renderOutline(left-1,top-1,size+2,size+2,0xffac996e);
        g.enableScissor(left, top, left+size, top+size);
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(left + size / 2f, top + size / 2f, 0);
            if (!AtlasSettings.northUp()) pose.mulPose(Axis.ZP.rotationDegrees(-heading));
            pose.translate(-extent / 2, -extent / 2, 0);
            InkReliefShader.background(g,camera);
            if (relief!=null) {
                relief.draw(g,relief.darkness(mc.level,tick),null,null,1);
                if (AtlasSettings.markers()) {
                    for (var marker : AtlasStyle.INSTANCE.markers()) {
                        if (dimension.equals(marker.dimension())) dot(g, relief, dimension, marker.x(), marker.z(),null);
                    }
                    if (privatePinLevel != mc.level) {
                        privatePinLevel = mc.level;
                        privatePins = null;
                        try { privatePins = PlayerPinStore.forSession(mc, dimension); }
                        catch (java.io.IOException error) { com.mojang.logging.LogUtils.getLogger().warn("HUD private pins unavailable", error); }
                    }
                    if (privatePins != null) for (var point : privatePins.data.waypoints()) {
                        if (point.layer() == 0&&!AtlasTracker.trackingPin(dimension,point,true))
                            dot(g, relief, dimension, point.x(), point.z(),point.mapY());
                    }
                    for(var p:PlayerMarkers.at(dimension,0)){
                        if(AtlasTracker.tracking(p))continue;
                        double mx=relief.x(p.x()),my=relief.markerY(p);
                        if(!p.interactive()||mx<0||my<0||mx>=camera.width()||my>=camera.height()
                                ||!AtlasReadView.elementVisible(com.biyi.atlas.map.MapAudience.PLAYER,
                                    AtlasVisibility.Kind.PLACE,p.region(),dimension,0,p.x(),p.z()))continue;
                        if(p.isNpc()){
                            if(!AtlasMapSymbols.marker(g,p.icon(),(int)mx-5,(int)my-5,10))
                                AtlasMapSymbols.marker(g,"npc",(int)mx-5,(int)my-5,10);
                        }
                        else pin(g,(int)mx,(int)my);
                    }
                    for (var point : AtlasStorage.get(dimension).waypoints()) {
                        if (point.layer() == 0&&!AtlasTracker.trackingPin(dimension,point,false))
                            dot(g, relief, dimension, point.x(), point.z(),point.mapY());
                    }
                }
            }
        } finally {
            pose.popPose();
            g.disableScissor();
        }
        // Keep the face upright in both rotation modes, with a gold rim for overlapping targets.
        int cx=left+size/2,cy=top+size/2;
        if(target!=null && dimension.equals(target.dimension()) && AtlasServerView.authoritative()
                && AtlasVisibility.visible(AtlasVisibility.Kind.MARKER,null,anchor.x(),anchor.z(),false,dimension,0)){
            double dx=(anchor.x()-position.x)*camera.pixelsPerBlock();
            double dy=(anchor.z()-position.z)*InkReliefRaster.DEPTH*camera.pixelsPerBlock();
            // The avatar and the target share a world origin even while a new surface is loading.
            if(relief!=null && area.contains(anchor.x(),anchor.z()))
                dy=relief.pinY(anchor.x(),anchor.z(),anchor.foot())-extent/2;
            else if(anchor.foot()!=null)
                dy+=(position.y-anchor.foot())*InkReliefRaster.ELEVATION*camera.pixelsPerBlock();
            near=Math.hypot(dx,dy)<11;
            if(!near)targetMark=NavigationProjection.minimap(dx,dy,AtlasSettings.northUp()?0:heading,size,caption);
        }
        if(targetMark!=null){
            pose.pushPose();
            pose.translate(cx+targetMark.x(),cy+targetMark.y(),0);
            if(targetMark.edge()){
                pose.mulPose(Axis.ZP.rotationDegrees(targetMark.rotation()));
                for(int i=-4;i<=4;i++){
                    int y=Math.abs(i)-3;
                    g.fill(i,y-1,i+1,y+4,0xff172b2b);
                    if(Math.abs(i)<4)g.fill(i,y,i+1,y+2,0xffffd478);
                }
            }else{
                pose.mulPose(Axis.ZP.rotationDegrees(45));
                g.fill(-3,-3,3,3,0xff203436);
                g.fill(-2,-2,2,2,0xffffd478);
            }
            pose.popPose();
        }
        int rim=near ? 0xffffd478 : 0xffe8e0c5;
        g.fill(cx-6,cy-6,cx+6,cy+6,0xff162e31);
        g.renderOutline(cx-5,cy-5,10,10,rim);
        var skin=player.getSkinTextureLocation();
        g.blit(skin,cx-4,cy-4,8,8,8,8,8,8,64,64);
        g.blit(skin,cx-4,cy-4,8,8,40,8,8,8,64,64);
        pose.pushPose();
        pose.translate(cx,cy,0);
        if(AtlasSettings.northUp())pose.mulPose(Axis.ZP.rotationDegrees(heading));
        g.fill(-3,-9,3,-7,0xff162e31);
        g.fill(-2,-10,2,-8,rim);
        g.fill(-1,-11,1,-10,rim);
        pose.popPose();
        String direction = AtlasSettings.northUp() ? "N" : player.getDirection().getName().substring(0, 1).toUpperCase(java.util.Locale.ROOT);
        g.fill(left, top, left + 12, top + 11, 0xda203436);
        g.drawString(mc.font, direction, left + 3, top + 2, 0xffedd6a7, false);
        if (caption) {
            String label = mc.font.plainSubstrByWidth(area.name(), size - 6);
            g.fill(left, top + size - 11, left + size, top + size, 0xda203436);
            g.drawString(mc.font, label, left + 3, top + size - 9, 0xffeee9d6, false);
        }
    }

    private static boolean known(ResourceLocation dim, double x, double z) {
        return AtlasReadView.elementVisible(com.biyi.atlas.map.MapAudience.PLAYER,
                AtlasVisibility.Kind.MARKER, null, dim, 0, x, z);
    }

    private static void dot(GuiGraphics g, InkReliefMap.Projection relief, ResourceLocation dim,
                            double x, double z,Double mapY) {
        var camera=relief.camera();
        int px=relief.x(x),py=relief.pinY(x,z,mapY);
        if (px < 0 || px >= camera.width() || py < 0 || py >= camera.height() || !known(dim, x, z)) return;
        pin(g,px,py);
    }
    private static void pin(GuiGraphics g,int i,int j){
        g.fill(i-2, j-2, i+3, j+3, 0xff293d3e);
        g.fill(i-1, j-1, i+2, j+2, 0xffe8cd87);
    }

    private static Object privatePinLevel;
    private static PlayerPinStore privatePins;
    static void clearSession() { privatePinLevel = null; privatePins = null; NavigationHud.reset(); }

    private AtlasHud() {
    }

    @SubscribeEvent
    public static void onRegisterOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("biyi_atlas_navigate", AtlasHud::render);
    }

    private static void render(ForgeGui gui, GuiGraphics graphics, float partialTick, int width, int height) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null || minecraft.options.hideGui) {
            return;
        }
        var target = AtlasTracker.target();
        var anchor = target==null ? null : AtlasTracker.anchor(target,partialTick);

        var placement = placement(width, height);
        boolean mapVisible = AtlasSettings.enabled();
        if (mapVisible) renderMap(graphics, minecraft, partialTick, placement, target,anchor);
        int recordingY = mapVisible && AtlasSettings.corner() == AtlasSettings.Corner.右上 ? placement.size() + 12 : 8;
        if (AtlasRoadRecorder.isRecording()) {
            var font = minecraft.font;
            String recording = "● 记录道路轨迹 " + AtlasRoadRecorder.pointCount() + " 点（R 结束）";
            graphics.drawString(font, recording, width - font.width(recording) - 8 - (mapVisible ? placement.reserved() : 0), recordingY, 0xFFD06A5A, true);
        }

        if (target != null) NavigationHud.draw(graphics, minecraft, partialTick, width, height,
                target, anchor, mapVisible ? placement : null);
    }
}
