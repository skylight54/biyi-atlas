package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** 工作台与子窗口共用地图面板，纸张只用于画布。 */
final class AtlasUiTheme {
    private static final ResourceLocation PIXEL = new ResourceLocation(BiyiAtlas.MODID, "textures/atlas/pixel.png");
    private AtlasUiTheme() {}
    static void rect(GuiGraphics g, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        g.setColor(((color >> 16) & 255) / 255F, ((color >> 8) & 255) / 255F,
                (color & 255) / 255F, ((color >>> 24) & 255) / 255F);
        g.blit(PIXEL, x, y, w, h, 0, 0, 16, 16, 16, 16);
        g.setColor(1, 1, 1, 1);
    }
    static void panel(GuiGraphics g, int x, int y, int w, int h) {
        AtlasMapChrome.panel(g,x,y,w,h);
    }
}
