package com.biyi.atlas.client;

import java.util.ArrayList;
import java.util.List;

/** Shared geometry for workbench painting and input, in scaled GUI pixels. */
final class EditorWorkbench {
    enum Surface { REFERENCE, BASE, ART }
    enum Action {
        SETTINGS("设置"), PREVIEW("玩家预览"), PROJECT("工程"), CLOSE("关闭"),
        TREE("对象"), TOOLS("工具"), PROPERTIES("属性"),
        REFERENCE("实景"), BASE("底图"), ART("美化"),
        UNDO("撤销"), CANCEL("取消"), FINISH("完成");
        final String label;
        Action(String label) { this.label = label; }
    }
    record Control(Action action, int x, int y, int width) {}
    Surface surface = Surface.REFERENCE;

    String sourceStatus(boolean nativeCenter, int journeyTiles, boolean baseCenter, boolean artReady) {
        return switch (surface) {
            case REFERENCE -> (nativeCenter ? "实景 · 中心已采样" : "实景 · 中心无方块样本")
                    + (journeyTiles > 0 ? " · 旅行图 " + journeyTiles + " 片" : "");
            case BASE -> baseCenter ? "生成底图 · 中心已有地形瓦片" : "生成底图 · 中心暂无地形瓦片";
            case ART -> artReady ? "美化 · 区域已选展示图" : "美化 · 本层暂无可用展示图";
        };
    }


    static AtlasUiLayout.Frame frame(int width, int height) {
        int rail = Math.min(180, width / 4);
        var sidebar = new AtlasUiLayout.Rect(5, 52, rail, Math.max(24, height - 87));
        return new AtlasUiLayout.Frame(new AtlasUiLayout.Rect(5, 4, width - 10, 46),
                sidebar, sidebar.y() + 43, sidebar.y() + sidebar.height() - 7);
    }

    static List<Control> controls(int width, int height, boolean drawing) {
        List<Control> list = new ArrayList<>();
        row(list, 8, 7, 32, Action.SETTINGS);
        list.add(new Control(Action.PREVIEW, width - 132, 7, 52));
        row(list, width - 77, 7, 32, Action.PROJECT, Action.CLOSE);
        row(list, 8, 29, 36, Action.TREE, Action.TOOLS, Action.PROPERTIES);
        row(list, width - 125, 29, 36, Action.REFERENCE, Action.BASE, Action.ART);
        if (drawing) row(list, width - 125, height - 26, 36, Action.UNDO, Action.CANCEL, Action.FINISH);
        else row(list, width - 47, height - 26, 36, Action.UNDO);
        return list;
    }

    private static void row(List<Control> list, int x, int y, int w, Action... actions) {
        for (var action : actions) {
            list.add(new Control(action, x, y, w));
            x += w + 3;
        }
    }
}
