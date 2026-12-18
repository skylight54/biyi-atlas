package com.biyi.atlas.client;

import com.biyi.atlas.map.MapViewport;
import com.biyi.atlas.server.StoredSurveyChunk;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LightLayer;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Author-only reference pages. Each pixel represents one block. Reads existing chunks only. */
public final class EditorSurfaceReference implements AutoCloseable {
    static final EditorSurfaceReference INSTANCE = new EditorSurfaceReference();
    private static final int SIDE = 128, IN_FLIGHT = 16;
    private final LinkedHashMap<ChunkPos, Page> pages = new LinkedHashMap<>(32, .75f, true);
    private final Map<ChunkPos, CompletableFuture<ReferenceChunk>> pending = new HashMap<>();
    private final ArrayDeque<ChunkPos> work = new ArrayDeque<>();
    private final ArrayDeque<ChunkPos> pageQueue = new ArrayDeque<>();
    private int stride = 1;
    private Set<ChunkPos> visible = Set.of();
    private ClientLevel level;
    private ReferencePalette palette = new ReferencePalette();
    private int[] bounds;
    private long nextScan, lastError;

    private static class Page {
        int step;
        int[][] colors;
        final int[] detail = new int[64];

        void resize(int target) {
            if (step == target) return;
            int n = SIDE / target;
            int[][] next = new int[3][n*n];
            if (colors != null) {
                int old = SIDE / step;
                for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
                    int index = y*target/step*old + x*target/step;
                    for (int m = 0; m < 3; m++) next[m][y*n+x] = colors[m][index];
                }
                for (int i = 0; i < detail.length; i++) detail[i] = Math.max(detail[i], target);
                close();
            }
            step = target;
            colors = next;
            dirty = true;
        }
        final long[] checked = new long[64];
        final boolean[] sampled = new boolean[64];
        DynamicTexture texture;
        ResourceLocation id;
        ReferencePalette.Mode uploaded;
        int sampledCount;
        boolean dirty = true;

        void put(ChunkPos pos, ReferenceChunk c, ReferencePalette palette) {
            for (int z = 0; z < 16; z += step) for (int x = 0; x < 16; x += step) {
                int i = z*16+x;
                int index = (((pos.z & 7)*16+z)/step)*(SIDE/step) + ((pos.x & 7)*16+x)/step;
                if (c.surface[i] == null) {
                    for (var pixels : colors) pixels[index] = 0;
                    continue;
                }
                int rgb = palette.dayColor(c, i);
                for (var mode : MODES) {
                    int[] heights = mode == ReferencePalette.Mode.TOPO ? c.ground : c.height;
                    int west = (i & 15) == 0 ? i + 1 : i - 1;
                    int north = i < 16 ? i + 16 : i - 16;
                    int h = heights[i];
                    int dx = c.surface[west] == null ? 0 : (h - heights[west]) * (west > i ? -1 : 1);
                    int dz = c.surface[north] == null ? 0 : (h - heights[north]) * (north > i ? -1 : 1);
                    boolean contour = Math.floorDiv(h, 8) != Math.floorDiv(h - Math.max(0, Math.max(dx, dz)), 8)
                            || Math.floorDiv(h, 8) != Math.floorDiv(h + Math.min(0, Math.min(dx, dz)), 8);
                    colors[mode.ordinal()][index] = ReferencePalette.pixel(mode, rgb, h, dx, dz, c.water[i], c.light[i], contour);
                }
            }
            if (!sampled[slot(pos)]) sampledCount++;
            sampled[slot(pos)] = true;
            detail[slot(pos)] = step;
            dirty = true;
        }

        void upload(ReferencePalette.Mode mode) {
            int size = SIDE / step;
            if (texture == null) {
                texture = new DynamicTexture(new NativeImage(size, size, true));
                id = Minecraft.getInstance().getTextureManager().register("atlas_reference", texture);
            }
            var pixels = colors[mode.ordinal()];
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++)
                texture.getPixels().setPixelRGBA(x, y, pixels[y * size + x]);
            texture.upload();
            uploaded = mode;
            dirty = false;
        }
        void close() {
            if (id != null) Minecraft.getInstance().getTextureManager().release(id);
            texture = null; id = null; uploaded = null;
        }
    }
    private static final ReferencePalette.Mode[] MODES = ReferencePalette.Mode.values();
    private static ChunkPos pageOf(ChunkPos chunk) { return new ChunkPos(chunk.x >> 3, chunk.z >> 3); }
    private static int slot(ChunkPos chunk) { return (chunk.z & 7) * 8 + (chunk.x & 7); }

    public void close() {
        pages.values().forEach(Page::close);
        pages.clear();
        pending.values().forEach(f -> f.cancel(false));
        pending.clear();
        work.clear();
        pageQueue.clear();
        visible = Set.of();
        palette = new ReferencePalette();
        bounds = null;
        level = null;
    }

    boolean visibleAt(double x, double z) {
        if (Minecraft.getInstance().level != level || !AtlasAuthoring.confirmed()) return false;
        int wx = (int)Math.floor(x), wz = (int)Math.floor(z);
        var p = pages.get(new ChunkPos(wx >> 7, wz >> 7));
        return p != null && p.colors != null && p.colors[0][((wz & 127)/p.step) * (SIDE/p.step) + (wx & 127)/p.step] != 0;
    }

    private void schedule(MapViewport camera, long now) {
        int target = 1;
        while (target < 16 && target*2*camera.pixelsPerBlock() <= 1) target *= 2;
        int[] range = {(int)Math.floor(camera.worldX(0)/SIDE), (int)Math.ceil(camera.worldX(camera.width())/SIDE)-1,
                (int)Math.floor(camera.worldZ(0)/SIDE), (int)Math.ceil(camera.worldZ(camera.height())/SIDE)-1};
        if (stride == target && Arrays.equals(bounds,range) && (now < nextScan || !work.isEmpty() || !pageQueue.isEmpty())) return;
        stride = target;
        bounds = range;
        nextScan = now + 6000;
        var tiles = new ArrayList<ChunkPos>();
        for (int z = range[2]; z <= range[3]; z++) for (int x = range[0]; x <= range[1]; x++)
            tiles.add(new ChunkPos(x,z));
        tiles.sort(Comparator.comparingDouble(p -> Math.hypot((p.x+.5)*SIDE-camera.centerX(), (p.z+.5)*SIDE-camera.centerZ())));
        visible = new LinkedHashSet<>(tiles);
        pageQueue.clear();
        pageQueue.addAll(tiles);
        work.clear();
        // Reserve a separate offscreen budget so a full viewport never evicts itself on a round trip.
        long offscreenBytes = 0;
        for (var entry : pages.entrySet()) if (!visible.contains(entry.getKey())) offscreenBytes += bytes(entry.getValue());
        var iter = pages.entrySet().iterator();
        while (offscreenBytes > (64L<<20) && iter.hasNext()) {
            var old = iter.next();
            if (!visible.contains(old.getKey())) {
                offscreenBytes -= bytes(old.getValue());
                old.getValue().close();
                iter.remove();
            }
        }
    }

    private static long bytes(Page p) {
        return 1024L + (p.colors == null ? 0 : 20L*p.colors[0].length);
    }

    private void enqueuePage(ChunkPos key, long now) {
        var page = pages.get(key);
        for (int i = 0; i < 64; i++) {
            var pos = new ChunkPos(key.x*8+(i&7), key.z*8+(i>>3));
            if (page != null && page.checked[i] != 0) {
                boolean live = level.getChunkSource().getChunkNow(pos.x,pos.z) != null;
                boolean refine = page.sampled[i] && page.detail[i] > stride;
                if (!refine && (live ? now-page.checked[i] < 6000 : page.sampled[i] || now-page.checked[i] < 60000)) continue;
            }
            if (!pending.containsKey(pos)) work.add(pos);
        }
    }

    private Page page(ChunkPos key) {
        return pages.computeIfAbsent(key,unused -> new Page());
    }

    private CompletableFuture<ReferenceChunk> disk(ChunkPos pos) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        var dimension = level.dimension();
        return server.submit(() -> {
            var world = server.getLevel(dimension);
            if (world == null) return CompletableFuture.<ReferenceChunk>completedFuture(null);
            var height = LevelHeightAccessor.create(world.getMinBuildHeight(),world.getHeight());
            var biomes = world.registryAccess().registryOrThrow(Registries.BIOME);
            return world.getChunkSource().chunkMap.read(pos).thenApplyAsync(opt -> opt.map(tag -> {
                var chunk = StoredSurveyChunk.read(height,biomes,pos,tag);
                return chunk == null ? null : ReferenceChunk.sample(chunk,ReferenceChunk.storedLight(tag));
            }).orElse(null));
        }).thenCompose(f -> f);
    }

    private void update(long now) {
        long deadline = System.nanoTime() + 3_000_000;
        var completed = pending.entrySet().iterator();
        while (completed.hasNext() && System.nanoTime() < deadline) {
            var entry = completed.next();
            if (!entry.getValue().isDone()) continue;
            completed.remove();
            var pos = entry.getKey();
            if (!visible.contains(pageOf(pos))) continue;
            var p = page(pageOf(pos));
            p.checked[slot(pos)] = now;
            try {
                var columns = entry.getValue().join();
                if (columns != null) { p.resize(stride); p.put(pos,columns,palette); }
            } catch (java.util.concurrent.CompletionException ex) {
                if (now-lastError > 30000) {
                    lastError = now;
                    com.mojang.logging.LogUtils.getLogger().warn("Could not read atlas reference chunk {}",pos,ex);
                }
            }
        }
        boolean local = Minecraft.getInstance().getSingleplayerServer() != null;
        while ((!pageQueue.isEmpty() || !work.isEmpty()) && pending.size() < IN_FLIGHT && System.nanoTime() < deadline) {
            if (work.isEmpty()) { enqueuePage(pageQueue.remove(), now); continue; }
            var pos = work.remove();
            var chunk = level.getChunkSource().getChunkNow(pos.x,pos.z);
            if (chunk == null && local) { pending.put(pos,disk(pos)); continue; }
            if (chunk == null) continue;
            var p = page(pageOf(pos));
            var columns = ReferenceChunk.sample(chunk, at -> level.getBrightness(LightLayer.BLOCK, at));
            p.resize(stride);
            p.put(pos,columns,palette);
            p.checked[slot(pos)] = now;
        }
    }

    public void draw(GuiGraphics g, MapViewport camera, ReferencePalette.Mode mode) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !AtlasAuthoring.confirmed()) { close(); return; }
        if (level != mc.level) { close(); level = mc.level; }
        long now = net.minecraft.Util.getMillis();
        schedule(camera,now);
        update(now);
        int uploads = 0;
        for (var key : visible) {
            var p = pages.get(key);
            if (p == null || p.colors == null) continue;
            if (p.dirty || p.uploaded != mode) {
                if (uploads < 4) { p.resize(stride); p.upload(mode); uploads++; }
                else if (p.uploaded != mode) continue;
            }
            int x = (int)Math.round(camera.screenX(key.x * SIDE)), y = (int)Math.round(camera.screenY(key.z * SIDE));
            int w = (int)Math.round(camera.screenX((key.x+1)*SIDE)) - x;
            int h = (int)Math.round(camera.screenY((key.z+1)*SIDE)) - y;
            if (w > 0 && h > 0) g.blit(p.id,x,y,w,h,0,0,SIDE/p.step,SIDE/p.step,SIDE/p.step,SIDE/p.step);
        }
    }

    String coverage() {
        int known = 0;
        for (var key : visible) {
            var p = pages.get(key);
            if (p != null) known += p.sampledCount;
        }
        return " · 窗口缓存 " + known + " 区块" + (!pageQueue.isEmpty() || !work.isEmpty() || !pending.isEmpty() ? " · 读取中" : "");
    }
}
