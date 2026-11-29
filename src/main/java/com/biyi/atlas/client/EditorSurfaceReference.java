package com.biyi.atlas.client;

import com.biyi.atlas.map.MapViewport;
import com.biyi.atlas.map.NativeSurfaceTile;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/** Camera-centred rolling atlas. Slots are owned by absolute chunk coordinates. */
public final class EditorSurfaceReference implements AutoCloseable {
    private static final int SIDE = 16, SIZE = SIDE * 16;
    private final Slot[] slots = new Slot[SIDE * SIDE];
    private record Slot(int cx, int cz, boolean coarse, long refreshed) {}
    private ClientLevel level;
    private long nextUpdate;
    private DynamicTexture texture;
    private ResourceLocation id;

    public void close() {
        if (id != null) Minecraft.getInstance().getTextureManager().release(id);
        level = null;
        texture = null;
        id = null;
        nextUpdate = 0;
        java.util.Arrays.fill(slots, null);
    }

    public boolean visibleAt(double worldX, double worldZ) {
        return Double.isFinite(worldX) && Double.isFinite(worldZ)
                && visibleAt((int)Math.floor(worldX),(int)Math.floor(worldZ));
    }

    public boolean visibleAt(int worldX, int worldZ) {
        if (level == null || Minecraft.getInstance().level != level || !AtlasAuthoring.confirmed()) return false;
        int cx = Math.floorDiv(worldX,16), cz = Math.floorDiv(worldZ,16);
        var slot = slots[(cz&15)*SIDE+(cx&15)];
        return slot != null && slot.cx == cx && slot.cz == cz
                && texture.getPixels().getPixelRGBA(worldX&255,worldZ&255) != 0;
    }

    public void draw(GuiGraphics graphics, MapViewport camera) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !AtlasAuthoring.confirmed()) {
            close();
            return;
        }
        if (level != mc.level) {
            close();
            level = mc.level;
            texture = new DynamicTexture(new NativeImage(SIZE, SIZE, true));
            id = mc.getTextureManager().register("atlas_surface_reference", texture);
        }
        int cx = (int)Math.floor(camera.centerX()/16), cz = (int)Math.floor(camera.centerZ()/16);
        long now = System.nanoTime();
        if (now >= nextUpdate) {
            nextUpdate = now + 25_000_000L;
            if (update(camera, cx, cz, now)) texture.upload();
        }
        for (var slot : slots) {
            if (slot == null || !visible(camera,slot.cx,slot.cz)) continue;
            int x = (int)Math.round(camera.screenX(slot.cx*16)), z = (int)Math.round(camera.screenY(slot.cz*16));
            int w = (int)Math.round(camera.screenX(slot.cx*16+16))-x;
            int h = (int)Math.round(camera.screenY(slot.cz*16+16))-z;
            if (w>0 && h>0) graphics.blit(id,x,z,w,h,(slot.cx&15)*16,(slot.cz&15)*16,16,16,SIZE,SIZE);
        }
    }

    private static boolean visible(MapViewport camera, int cx, int cz) {
        return camera.screenX(cx*16) < camera.width() && camera.screenX(cx*16+16) > 0
                && camera.screenY(cz*16) < camera.height() && camera.screenY(cz*16+16) > 0;
    }

    private boolean update(MapViewport camera, int centerX, int centerZ, long now) {
        int changed = 0;
        // Sample a coarse overview before filling in every roof block. Resume around the camera.
        for (int pass=0;pass<2;pass++) for (int ring=0;ring<=8;ring++) {
            for (int dz=-ring;dz<=ring;dz++) for (int dx=-ring;dx<=ring;dx++) {
                if (Math.max(Math.abs(dx),Math.abs(dz))!=ring || dx==8 || dz==8) continue;
                int cx=centerX+dx, cz=centerZ+dz;
                if (!visible(camera,cx,cz)) continue;
                int slot=(cz&15)*SIDE+(cx&15);
                var old=slots[slot];
                boolean cached=old!=null && old.cx==cx && old.cz==cz;
                if ((pass==0 && cached) || (pass==1 && (!cached || !old.coarse && now-old.refreshed<5_000_000_000L))) continue;
                var chunk=level.getChunkSource().getChunkNow(cx,cz);
                if (chunk==null) {
                    if (cached) slots[slot]=null;
                    continue;
                }
                int step=pass==0?4:1;
                for (int z=0;z<16;z+=step) for (int x=0;x<16;x+=step) {
                    var c=NativeSurfaceTile.read(chunk,cx*16+x,cz*16+z,level.getMinBuildHeight(),level.getMaxBuildHeight()-1);
                    int color=c==null?0:c.rgba();
                    for (int v=0;v<step;v++) for (int u=0;u<step;u++)
                        texture.getPixels().setPixelRGBA((cx&15)*16+x+u,(cz&15)*16+z+v,color);
                }
                slots[slot]=new Slot(cx,cz,pass==0,now);
                if (++changed>=8 || System.nanoTime()-now>=2_000_000L) return true;
            }
        }
        return changed>0;
    }
}
