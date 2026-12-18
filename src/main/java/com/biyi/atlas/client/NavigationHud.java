package com.biyi.atlas.client;

import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** One visible tracked target, projected with the same camera and FOV as the world. */
final class NavigationHud {
    private static final Matrix4f viewProjection = new Matrix4f();
    private static final Vector4f clip = new Vector4f();
    private static Vec3 eye;
    private static final int INK = 0xe41a302f, GOLD = 0xffffdf97, JADE = 0xffa2edce;

    static void reset() { eye = null; }

    static void capture(RenderLevelStageEvent event) {
        reset();
        if (!AtlasTracker.active() || Minecraft.getInstance().screen != null) return;
        eye = event.getCamera().getPosition();
        viewProjection.set(event.getProjectionMatrix()).mul(event.getPoseStack().last().pose());
    }

    static void draw(GuiGraphics g, Minecraft mc, float dt, int width, int height,
                     AtlasTracker.Target target, AtlasTracker.Anchor anchor, AtlasHud.Placement map) {
        if (eye == null) return;
        var obstacle = map == null ? null : new NavigationProjection.Bounds(
                map.left() - 14, map.top() - 14, map.left() + map.size() + 14 + map.reserved(),
                map.top() + map.size() + 14);
        String title = target.name();
        if (!AtlasTracker.stage().isEmpty()) title = AtlasTracker.stage() + " · " + title;
        var entrance = target.entrance();
        if (entrance != null && !entrance.floor().isBlank()) title += " · " + entrance.floor();
        boolean same = mc.level.dimension().location().equals(target.dimension());
        var pos = mc.player.getPosition(dt);
        double distance = Math.hypot(anchor.x() - pos.x, anchor.z() - pos.z);
        double dy = anchor.foot()==null ? 0 : anchor.foot()-pos.y;
        double range = Math.hypot(distance,dy);
        float markerOpacity = NavigationProjection.opacity(range,false);
        float labelOpacity = same ? NavigationProjection.opacity(range,true) : 1;
        if(same && markerOpacity < .02f)return;
        String hint;
        if (!same) hint = "目标位于其他维度";
        else if (entrance != null) hint = AtlasTracker.entranceHint(target, pos.x, pos.y, pos.z).text();
        else hint = "水平 " + Math.round(distance) + " 格" + (anchor.foot()==null ? " · 高度未知" :
                Math.abs(dy)<=2 ? "" : (dy>0?" · 上方 ":" · 下方 ")+(AtlasTracker.estimatedHeight()?"约":"")+Math.round(Math.abs(dy))+" 格");

        NavigationProjection.Point point = null;
        if (same) {
            // X/Z-only pins sit on the player's horizontal plane, never guessed from a roof or canopy.
            double y = anchor.foot()==null ? pos.y+mc.player.getEyeHeight() : anchor.foot()+anchor.lift();
            viewProjection.transform(clip.set((float)(anchor.x() - eye.x), (float)(y - eye.y),
                    (float)(anchor.z() - eye.z), 1));
            point = NavigationProjection.project(clip.x, clip.y, clip.w, width, height, obstacle);
        }
        int accent = same && entrance != null ? JADE : GOLD;
        if (point != null) glyph(g, point, fade(accent,markerOpacity),fade(INK,markerOpacity));
        // Minecraft's font renderer treats tiny alpha values as opaque legacy RGB.
        if(labelOpacity < .02f)return;
        accent=fade(accent,labelOpacity);
        int max = Math.min(160, width / 2 - 12);
        title = mc.font.plainSubstrByWidth(title, max);
        hint = mc.font.plainSubstrByWidth(hint, max);
        int w = Math.max(mc.font.width(title), mc.font.width(hint)) + 10;
        var label=NavigationProjection.label(point,width,height,w,obstacle);
        if(label==null)return;
        int left=label.left(),top=label.top();
        g.fill(left, top, left + w, top + 24, fade(INK,labelOpacity));
        g.fill(left, top, left + 1, top + 24, accent);
        g.drawCenteredString(mc.font, title, left + w / 2, top + 3, fade(0xfffff2da,labelOpacity));
        g.drawCenteredString(mc.font, hint, left + w / 2, top + 13, accent);
    }

    private static int fade(int color,float opacity){
        return (color & 0xffffff) | (Math.round((color >>> 24)*opacity) << 24);
    }

    private static void glyph(GuiGraphics g, NavigationProjection.Point point, int color,int outline) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate(point.x(), point.y(), 0);
        if (point.edge()) {
            pose.mulPose(Axis.ZP.rotationDegrees(point.rotation()));
            for (int i = -6; i <= 6; i++) {
                int y = Math.abs(i) - 5;
                g.fill(i, y - 2, i + 1, y + 5, outline);
                if (Math.abs(i) < 6) g.fill(i, y, i + 1, y + 3, color);
            }
        } else {
            g.fill(-1,-1,2,2,color);
            pose.mulPose(Axis.ZP.rotationDegrees(45));
            g.renderOutline(-6, -6, 12, 12, outline);
            g.renderOutline(-5, -5, 10, 10, color);
            g.renderOutline(-4, -4, 8, 8, outline);
        }
        pose.popPose();
    }
}
