package com.biyi.atlas.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.function.IntFunction;

/** Bounded list shared by the ink map and the model viewport. */
final class AtlasFloorMenu {
    private static final int ROW = 20;
    record Row(String title, String detail, boolean selected) {}

    private boolean open;
    private int x, y, width, rows, count, offset;

    boolean open() { return open; }

    void toggle(int selected) {
        open = !open;
        offset = Math.max(0, selected - 1);
    }

    boolean dismiss() {
        if (!open) return false;
        open = false;
        return true;
    }

    void position(int x, int anchorY, int width, int availableHeight, boolean above, int count) {
        this.x = x;
        this.width = width;
        this.count = count;
        rows = Math.min(count, Math.max(1, availableHeight / ROW));
        y = above ? anchorY - rows * ROW : anchorY;
        offset = Math.min(offset, count - rows);
    }

    void draw(GuiGraphics g, Font font, int mx, int my, IntFunction<Row> item) {
        AtlasMapChrome.panel(g, x, y, width, rows * ROW);
        int hovered = indexAt(mx, my);
        for (int row = 0; row < rows; row++) {
            int index = offset + row, top = y + row * ROW;
            var entry = item.apply(index);
            if (entry.selected || index == hovered) g.fill(x + 2, top + 1, x + width - 3, top + ROW, 0xff395651);
            if (entry.selected) g.fill(x + 2, top + 3, x + 4, top + ROW - 2, AtlasMapChrome.BRASS);
            int detailRight = x + width - (count > rows ? 11 : 7);
            String detail = font.plainSubstrByWidth(entry.detail, width / 2);
            int detailLeft = detailRight - font.width(detail);
            g.drawString(font, font.plainSubstrByWidth(entry.title, Math.max(0, detailLeft - x - 16)),
                    x + 9, top + 6, AtlasMapChrome.TEXT, false);
            g.drawString(font, detail, detailLeft, top + 6, entry.selected ? AtlasMapChrome.BRASS : AtlasMapChrome.MUTED, false);
        }
        if (count > rows) {
            int track = rows * ROW - 4;
            int thumb = Math.min(track, Math.max(5, track * rows / count));
            int top = y + 2 + (track - thumb) * offset / (count - rows);
            g.fill(x + width - 5, y + 2, x + width - 3, y + 2 + track, 0xff2c4242);
            g.fill(x + width - 5, top, x + width - 3, top + thumb, AtlasMapChrome.MUTED);
        }
    }

    int indexAt(double mx, double my) {
        return open && mx >= x && mx < x + width && my >= y && my < y + rows * ROW
                ? offset + (int) (my - y) / ROW : -1;
    }

    void scroll(double delta) {
        if (delta != 0) offset = Math.max(0, Math.min(count - rows, offset + (delta > 0 ? -1 : 1)));
    }

    static String number(int floor) {
        return (floor > 0 ? "+" : "") + floor + " 层";
    }
}
