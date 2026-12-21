package com.biyi.atlas.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Shared map preferences with a return path to the caller. */
public final class AtlasDisplaySettingsScreen extends Screen {
    private final AtlasScreen parent;
    private final Screen returnTo;

    public AtlasDisplaySettingsScreen(AtlasScreen parent) {
        this(parent, parent);
    }

    AtlasDisplaySettingsScreen(AtlasScreen parent, Screen returnTo) {
        super(Component.literal("地图显示设置"));
        this.returnTo = returnTo;
        this.parent = parent;
    }

    @Override
    protected void init() {
        int y = height / 2 - 72;
        button(controlsX()+185, y, 106, "同步天气 " + on(AtlasSettings.weatherSync()), AtlasSettings::toggleWeatherSync);
        control(y, "小地图 " + on(AtlasSettings.enabled()), AtlasSettings::toggleEnabled);
        control(y + 22, "位置 " + AtlasSettings.corner(), AtlasSettings::cycleCorner);
        control(y + 44, AtlasSettings.northUp() ? "北向朝上" : "随玩家转向", AtlasSettings::toggleNorth);
        control(y + 66, "已知标记 " + on(AtlasSettings.markers()), AtlasSettings::toggleMarkers);
        button(controlsX(), y + 88, 40, "−", () -> AtlasSettings.adjustZoom(-.25));
        button(controlsX() + 136, y + 88, 40, "+", () -> AtlasSettings.adjustZoom(.25));
        control(y + 110, "右上避让其他小地图 " + on(AtlasSettings.avoid()), AtlasSettings::toggleAvoid);
        button(controlsX(), y + 132, 86, "恢复默认", AtlasSettings::restoreHud);
        button(controlsX()+185,y+110,106,"检查 GitHub 更新",AtlasUpdates::request);
        button(controlsX()+185,y+132,106,"查看发行页",AtlasUpdates::releases);
        button(controlsX() + 90, y + 132, 86, "完成", this::onClose);
    }
    private int controlsX() { return width / 2 - 148; }
    private String on(boolean value) { return value ? "开" : "关"; }
    private void control(int y, String label, Runnable action) {
        button(controlsX(), y, 176, label, action);
    }
    private void button(int x, int y, int w, String label, Runnable action) {
        addRenderableWidget(new AtlasMapChrome.Control(x,y,w,20,label,()->{
            action.run();
            if (minecraft.screen == this) rebuildWidgets();
        }));
    }
    @Override public void render(GuiGraphics graphics, int x, int y, float tick) {
        AtlasMapChrome.backdrop(graphics,width,height);
        AtlasMapChrome.panel(graphics,width/2-156,height/2-89,312,178);
        graphics.drawCenteredString(font, title, width / 2, height / 2 - 85, 0xffeee7d4);
        graphics.drawCenteredString(font, String.format(java.util.Locale.ROOT, "%.2f×", AtlasSettings.zoom()),
                controlsX() + 88, height / 2 + 22, 0xffeee7d4);
        int left = controlsX() + 185, top = height / 2 - 35;
        float scale = Math.min(106f / width, 57f / height);
        var box = AtlasHud.placement(width, height);
        var pose = graphics.pose();
        graphics.drawString(font, "位置预览", left, top - 13, 0xffeee7d4, false);
        pose.pushPose();
        pose.translate(left, top, 0);
        pose.scale(scale, scale, 1);
        graphics.fill(0, 0, width, height, 0xff151e1b);
        if (box.reserved() > 0) graphics.fill(width - box.reserved(), 6, width - 6, box.size() + 6, 0xff56686c);
        if (AtlasSettings.enabled()) {
            graphics.fill(box.left(), box.top(), box.left()+box.size(), box.top()+box.size(), 0xffd6ba80);
        }
        pose.popPose();
        String status=AtlasUpdates.status();
        graphics.drawString(font,font.plainSubstrByWidth(status,109),left,height/2+26,AtlasMapChrome.JADE,false);
        super.render(graphics, x, y, tick);
        if (x >= left && x < left+106 && y >= height/2-72 && y < height/2-52)
            graphics.renderTooltip(font, Component.literal("控制大地图和小地图的雨雪与阴天光照。关闭后仍有昼夜变化。"), x, y);
        if(x>=left&&x<=left+110&&y>=height/2+24&&y<height/2+59)
            graphics.renderTooltip(font,Component.literal("当前 v"+AtlasUpdates.installed()+" · "+status),x,y);
    }

    @Override public void removed() { AtlasSettings.save(); }
    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        if (parent.isAuthorMode() && !AtlasAuthoring.confirmed()) AtlasScreen.open();
        else minecraft.setScreen(returnTo);
    }
}
