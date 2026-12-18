package com.biyi.atlas.map;

import net.minecraft.nbt.CompoundTag;
import java.util.List;

/** Per-area display settings. Kept separate from terrain and presentation fingerprints. */
public record InkStyle(int brightness, int contrast, int saturation, int warmth, int strength) {
    public static final String KEY = "inkStyle";
    public static final InkStyle ORIGINAL = new InkStyle(0, 0, 0, 0, 100);
    public record Preset(String name, InkStyle style) {}
    public static final List<Preset> PRESETS = List.of(
            new Preset("原色", ORIGINAL),
            new Preset("淡墨", new InkStyle(10, -12, -60, 6, 100)),
            new Preset("青岚", new InkStyle(3, 14, -22, -36, 100)),
            new Preset("秋阳", new InkStyle(4, 13, 18, 43, 100)),
            new Preset("浓彩", new InkStyle(1, 24, 35, 0, 100)),
            new Preset("墨刻", new InkStyle(0, 30, -100, 0, 100)));

    public InkStyle {
        brightness = Math.max(-50, Math.min(50, brightness));
        contrast = Math.max(-60, Math.min(60, contrast));
        saturation = Math.max(-100, Math.min(100, saturation));
        warmth = Math.max(-100, Math.min(100, warmth));
        strength = Math.max(0, Math.min(100, strength));
    }

    public String name() {
        for (var preset : PRESETS) if (equals(preset.style)) return preset.name;
        return "自定义";
    }

    public void write(CompoundTag target) {
        target.putIntArray(KEY, new int[]{brightness, contrast, saturation, warmth, strength});
    }

    public static InkStyle read(CompoundTag source) {
        if (source == null) return ORIGINAL;
        int[] v = source.getIntArray(KEY);
        return v.length == 5 ? new InkStyle(v[0],v[1],v[2],v[3],v[4]) : ORIGINAL;
    }
}
