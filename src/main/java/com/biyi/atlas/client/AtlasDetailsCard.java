package com.biyi.atlas.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/** Compact read-only details shared by the terrain and model views. */
final class AtlasDetailsCard {
    private static final int LINE = 10, MAX_VISIBLE = 3;
    private int x, y, width, height, descriptionTop, offset;
    private List<FormattedCharSequence> lines = List.of();

    void reset() { height = 0; offset = 0; }

    void layout(Font font, int left, int top, int w, String description, int metadataRows, boolean actions) {
        x = left;
        y = top;
        width = w;
        lines = description.isBlank() ? List.of() : font.split(Component.literal(description), w - 16);
        if (lines.size() > MAX_VISIBLE) lines = font.split(Component.literal(description), w - 20);
        offset = Math.min(offset, maxOffset());
        descriptionTop = y + 23 + metadataRows * LINE + (metadataRows > 0 && !lines.isEmpty() ? 4 : 0);
        height = descriptionTop - y + visibleRows() * LINE + (actions ? 24 : 4);
    }

    int actionY() { return y + height - 21; }
    int closeX() { return x + width - 21; }
    int closeY() { return y + 1; }

    boolean contains(double mx, double my) {
        return mx >= x && mx < x + width && my >= y && my < y + height;
    }

    boolean scroll(double mx, double my, double delta) {
        if (!contains(mx, my)) return false;
        if (delta != 0) offset = Math.max(0, Math.min(maxOffset(), offset + (delta > 0 ? -1 : 1)));
        return true;
    }

    void draw(GuiGraphics g, Font font, String title, List<String> metadata, boolean actions) {
        AtlasMapChrome.panel(g, x, y, width, height);
        AtlasMapChrome.rule(g, x + 6, x + width - 7, y + 19);
        g.drawString(font, font.plainSubstrByWidth(title, width - 31), x + 7, y + 6, AtlasMapChrome.BRASS, false);
        for (int row = 0; row < metadata.size(); row++) {
            g.drawString(font, font.plainSubstrByWidth(metadata.get(row), width - 14),
                    x + 7, y + 23 + row * LINE, AtlasMapChrome.MUTED, false);
        }
        for (int row = 0; row < visibleRows(); row++) {
            g.drawString(font, lines.get(row + offset), x + 7, descriptionTop + row * LINE, AtlasMapChrome.TEXT, false);
        }
        if (maxOffset() > 0) {
            int track = visibleRows() * LINE - 1;
            int size = Math.max(5, track * visibleRows() / lines.size());
            int thumb = descriptionTop + (track - size) * offset / maxOffset();
            g.fill(x + width - 7, descriptionTop, x + width - 5, descriptionTop + track, 0xff415c55);
            g.fill(x + width - 7, thumb, x + width - 5, thumb + size, AtlasMapChrome.MUTED);
        }
        if (actions) AtlasMapChrome.rule(g, x + 6, x + width - 7, actionY() - 2);
    }

    private int visibleRows() { return Math.min(MAX_VISIBLE, lines.size()); }
    private int maxOffset() { return lines.size() - visibleRows(); }
}
