package com.biyi.atlas.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import java.util.IdentityHashMap;

/** Average the resource pack's upward-facing sprite, then apply biome tint, relief or block light. */
final class ReferencePalette {
    enum Mode {
        DAY("日景"), NIGHT("夜景"), TOPO("地形");
        final String label;
        Mode(String label) { this.label = label; }
        Mode next() { return values()[(ordinal() + 1) % values().length]; }
    }
    private record Swatch(int rgb, boolean tint) {}
    private final IdentityHashMap<BlockState, Swatch> swatches = new IdentityHashMap<>();
    private final RandomSource random = RandomSource.create(42);

    private Swatch lookup(BlockState state) {
        var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
        random.setSeed(42);
        var quads = model.getQuads(state, Direction.UP, random);
        var sprite = quads.isEmpty() ? model.getParticleIcon() : quads.get(0).getSprite();
        if (sprite.contents().name().getPath().equals("missingno")) return new Swatch(-1, false);
        int r = 0, g = 0, b = 0, n = 0;
        for (int y = 0; y < sprite.contents().height(); y += Math.max(1, sprite.contents().height() / 8)) {
            for (int x = 0; x < sprite.contents().width(); x += Math.max(1, sprite.contents().width() / 8)) {
                int pixel = sprite.getPixelRGBA(0, x, y);
                if ((pixel >>> 24) < 96) continue;
                r += pixel & 255; g += (pixel >>> 8) & 255; b += (pixel >>> 16) & 255; n++;
            }
        }
        return new Swatch(n == 0 ? -1 : ((r/n)<<16 | (g/n)<<8 | b/n), quads.isEmpty() || quads.get(0).isTinted());
    }

    // Keep the existing 2x2 swatches for distant views and sample an 8x8 grid for close-ups.
    private final IdentityHashMap<BlockState, FaceColors[]> reliefFaces = new IdentityHashMap<>();
    private record FaceColors(int[] colors, boolean tinted) {}

    int reliefColor(BlockState state, Direction face, int quadrant, int tint, int fallback) {
        return reliefColor(state,face,quadrant,tint,fallback,2);
    }

    int reliefColor(BlockState state, Direction face, int quadrant, int tint, int fallback,int grid) {
        FaceColors[] faces = reliefFaces.computeIfAbsent(state, key -> new FaceColors[18]);
        int slot=face.ordinal()+(grid==8?12:grid==4?6:0);
        FaceColors sample = faces[slot];
        if (sample == null) {
            var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
            random.setSeed(42);
            var quads = model.getQuads(state, face, random);
            var sprite = quads.isEmpty() ? model.getParticleIcon() : quads.get(0).getSprite();
            int[] colors=new int[grid*grid];
            java.util.Arrays.fill(colors,-1);
            int w = sprite.contents().width(), h = sprite.contents().height();
            if (!sprite.contents().name().getPath().equals("missingno")) {
                for (int q = 0; q < colors.length; q++) {
                    int r = 0, g = 0, b = 0, count = 0;
                    int samples=grid==8?2:4;
                    for (int v = 0; v < samples; v++) for (int u = 0; u < samples; u++) {
                        int x = ((q % grid) * samples*2 + 2*u + 1) * w / (grid*samples*2);
                        int y = ((q / grid) * samples*2 + 2*v + 1) * h / (grid*samples*2);
                        int pixel = sprite.getPixelRGBA(0, x, y);
                        if ((pixel >>> 24) < 96) continue;
                        r += pixel & 255;
                        g += pixel >> 8 & 255;
                        b += pixel >> 16 & 255;
                        count++;
                    }
                    if (count > 0) colors[q] = (r/count << 16) | (g/count << 8) | b/count;
                }
            }
            sample = new FaceColors(colors, quads.isEmpty() || quads.get(0).isTinted());
            faces[slot] = sample;
        }
        int rgb = sample.colors[quadrant];
        if (rgb < 0) return dayColor(state, tint, fallback);
        return sample.tinted ? multiply(rgb, tint) : rgb;
    }

    int dayColor(ReferenceChunk c, int i) {
        if (c.water[i]) return c.tint[i];
        return dayColor(c.surface[i],c.tint[i],c.fallback[i]);
    }
    int dayColor(BlockState state,int tint,int fallback) {
        var swatch = swatches.computeIfAbsent(state, this::lookup);
        if (swatch.rgb < 0) return fallback;
        return swatch.tint ? multiply(swatch.rgb, tint) : swatch.rgb;
    }

    static int pixel(Mode mode, int rgb, int elevation, int dx, int dz, boolean water, int light, boolean contour) {
        // Low-angle light from the northwest keeps even single-block terraces visible at author zoom.
        double slope = Math.max(-1, Math.min(1, (dx + dz * 1.4) * .40));
        double shade = .97 + slope * (slope < 0 ? .42 : .28);
        if (mode == Mode.DAY && !water && (dx != 0 || dz != 0)) shade *= .92;
        if (mode == Mode.TOPO) {
            rgb = water ? 0x6094a4 : blend(0x96b59b, 0xe4d6b2, clamp((elevation - 48) / 110.0));
            if (!water && elevation > 158) rgb = blend(rgb, 0xf4f2e8, clamp((elevation - 158) / 95.0));
            if (contour && !water) shade *= .76;
        } else if (mode == Mode.NIGHT) {
            double lit = clamp(light / 15.0);
            rgb = multiply(rgb, blend(0x587099, 0xffe3ac, lit));
            shade *= .56 + .68 * lit;
        }
        return 0xff000000 | channel(rgb, 0, shade)<<16 | channel(rgb, 8, shade)<<8 | channel(rgb, 16, shade);
    }
    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
    private static int channel(int rgb, int shift, double f) { return Math.min(255,(int)Math.round(((rgb>>shift)&255)*f)); }
    private static int multiply(int a, int b) {
        return (((a>>>16)&255)*((b>>>16)&255)/255)<<16 | (((a>>8)&255)*((b>>8)&255)/255)<<8 | (a&255)*(b&255)/255;
    }
    private static int blend(int a, int b, double t) {
        int color = 0;
        for (int shift = 0; shift <= 16; shift += 8)
            color |= (int)Math.round(((a>>shift)&255)*(1-t) + ((b>>shift)&255)*t)<<shift;
        return color;
    }
}
