package com.biyi.atlas.client;

import java.util.List;

/** Standalone Java 17 checks, run with assertions enabled. */
public final class EditorChecks {
    public static void main(String[] args) {
        checkWorkbench();
        var boundary = List.of(p(0, 0), p(8, 0), p(8, 8), p(6, 8), p(6, 2),
                p(2, 2), p(2, 8), p(0, 8));
        assert !EditorBoundary.encloses(boundary, List.of(p(1, 7), p(7, 7), p(1, 1)));
        assert EditorBoundary.encloses(boundary, List.of(p(0, 0), p(8, 0), p(2, 2)));
        var recovery = new EditorDraft();
        var level = new Object();
        var connection = new Object();
        var point = p(-15, 34);
        var draft = new EditorDraft.Geometry("minecraft:overworld", -1, "ROAD", "POLY", "POLY",
                8, -13, 1.5, List.of(point), List.of());
        recovery.save(level, connection, draft);
        point[0] = 0;
        var restored = recovery.take(level, connection);
        assert restored.road().get(0)[0] == -15 && restored.layer() == -1;
        assert restored.scale() == 1.5 && restored.tool().equals("ROAD");
        assert recovery.take(level, connection) == null;
        recovery.save(level, connection, draft);
        assert recovery.take(level, new Object()) == null;
        recovery.save(level, connection, draft);
        assert recovery.take(new Object(), connection) == null;
        System.out.println("EditorChecks PASS");
    }

    private static void checkWorkbench() {
        for (int width : new int[]{320, 427, 640, 960}) {
            int height = width * 9 / 16;
            var frame = EditorWorkbench.frame(width, height);
            assert frame.drawer().width() <= width / 4;
            assert frame.contentBottom() - frame.contentTop() >= 20;
            for (boolean drawing : new boolean[]{false, true}) {
                var controls = EditorWorkbench.controls(width, height, drawing);
                assert controls.stream().anyMatch(c -> c.action() == EditorWorkbench.Action.FINISH) == drawing;
                for (int i = 0; i < controls.size(); i++) {
                    var c = controls.get(i);
                    assert c.x() >= 0 && c.x() + c.width() <= width && c.y() + 18 <= height;
                    for (var other : controls.subList(i + 1, controls.size())) {
                        assert c.y() + 18 <= other.y() || other.y() + 18 <= c.y()
                                || c.x() + c.width() <= other.x() || other.x() + other.width() <= c.x();
                    }
                }
            }
        }
        var bench = new EditorWorkbench();
        assert bench.sourceStatus(false, 2, true, true).contains("旅行图 2 片");
        bench.surface = EditorWorkbench.Surface.BASE;
        assert bench.sourceStatus(true, 0, false, true).contains("暂无地形瓦片");
        bench.surface = EditorWorkbench.Surface.ART;
        assert bench.sourceStatus(true, 0, true, false).contains("暂无可用展示图");
    }

    private static double[] p(double x, double z) { return new double[]{x, z}; }
}
