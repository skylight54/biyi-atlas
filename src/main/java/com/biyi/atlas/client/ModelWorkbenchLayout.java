package com.biyi.atlas.client;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

record ModelWorkbenchLayout(Map<Item, AtlasUiLayout.Rect> controls, int height) {
    enum Item {
        MIN_Y_LABEL(34), MIN_Y(35), MAX_Y_LABEL(34), MAX_Y(35), CAPTURE(43), SAVE(48), PUBLISH(48),
        BOX(56), ADD(35), ERASE(35), BRUSH(53), UNDO(35), SLICE(60), SLICE_Y(38),
        PREVIEW(66), BUILDINGS(47);

        final int width;
        Item(int width) { this.width = width; }
    }

    private static final int MARGIN = 4, GAP = 4, HEIGHT = 18;
    private static final List<Item> PROJECT = List.of(Item.MIN_Y_LABEL, Item.MIN_Y, Item.MAX_Y_LABEL, Item.MAX_Y, Item.CAPTURE, Item.SAVE, Item.PUBLISH);
    private static final List<Item> ANNOTATION = List.of(Item.BOX, Item.ADD, Item.ERASE, Item.BRUSH, Item.UNDO);
    private static final List<Item> SECTION = List.of(Item.SLICE, Item.SLICE_Y);
    private static final List<Item> VIEW = List.of(Item.PREVIEW, Item.BUILDINGS);

    static ModelWorkbenchLayout forWidth(int width) {
        var controls = new EnumMap<Item, AtlasUiLayout.Rect>(Item.class);
        int inner = Math.max(1, width - 2 * MARGIN);
        int bottom = place(controls, PROJECT, MARGIN, MARGIN, inner);
        int markingY = bottom + GAP;
        bottom = place(controls, ANNOTATION, MARGIN, markingY, inner);
        int annotationWidth = span(ANNOTATION), sectionWidth = span(SECTION), viewWidth = span(VIEW);
        boolean sectionFits = annotationWidth + sectionWidth + 2 * GAP <= inner;
        int sectionY = sectionFits ? markingY : bottom + GAP;
        int sectionX = sectionFits ? MARGIN + annotationWidth + 2 * GAP : MARGIN;
        bottom = Math.max(bottom, place(controls, SECTION, sectionX, sectionY, width - MARGIN - sectionX));

        int viewY = MARGIN;
        if (span(PROJECT) + viewWidth + 2 * GAP > inner) {
            viewY = !sectionFits && sectionWidth + viewWidth + 2 * GAP <= inner ? sectionY : bottom + GAP;
        }
        int viewX = Math.max(MARGIN, width - MARGIN - viewWidth);
        bottom = Math.max(bottom, place(controls, VIEW, viewX, viewY, width - MARGIN - viewX));
        return new ModelWorkbenchLayout(Map.copyOf(controls), bottom + 1);
    }

    AtlasUiLayout.Rect at(Item item) { return controls.get(item); }

    private static int span(List<Item> items) {
        return items.stream().mapToInt(item -> item.width + GAP).sum() - GAP;
    }

    private static int place(Map<Item, AtlasUiLayout.Rect> target, List<Item> items, int x, int y, int width) {
        var rows = AtlasUiLayout.flow(Math.max(1, width), items.stream().map(item -> new AtlasUiLayout.Size(item.width, HEIGHT)).toList());
        for (int i = 0; i < items.size(); i++) {
            var row = rows.get(i);
            target.put(items.get(i), new AtlasUiLayout.Rect(x + row.x(), y + row.y(), row.width(), row.height()));
        }
        return y + AtlasUiLayout.contentHeight(rows);
    }
}
