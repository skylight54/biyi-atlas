package com.biyi.atlas.client;

import java.util.ArrayList;
import java.util.List;

/** Shared geometry for workbench painting and input, in scaled GUI pixels. */
final class EditorWorkbench {
    enum Surface { REFERENCE, BASE }
    enum Action {
        SETTINGS("设置"), PREVIEW("玩家预览"), CLOSE("关闭"),
        TREE("区域 ▾"), TOOLS("工具 ▾"), MARKERS("路标"), STYLE("风格"), DRAW("绘制 ▾"), PUBLISH("发布"), MCP("MCP 详情"),
        UNDO("撤销"), CANCEL("取消"), FINISH("完成");
        final String label;
        Action(String label) { this.label = label; }
    }
    record Control(Action action, int x, int y, int width) {}
    ReferencePalette.Mode mode = ReferencePalette.Mode.DAY;
    Surface surface = Surface.REFERENCE;

    String sourceStatus(int layer,boolean currentWorld) {
        if(layer!=0)return "楼层 "+layer+" · 标注画布";
        if(!currentWorld&&surface==Surface.REFERENCE)return "切换至所在维度查看实景";
        return surface==Surface.REFERENCE?"实景参考 · "+mode.label:"工作画布 · 俯视";
    }

    static AtlasUiLayout.Frame frame(int width, int height) {
        int rail = Math.min(180, Math.max(104,width / 4));
        var sidebar = new AtlasUiLayout.Rect(width-rail-5, 52, rail, Math.max(24, height - 87));
        return new AtlasUiLayout.Frame(new AtlasUiLayout.Rect(5, 4, width - 10, 46),
                sidebar, sidebar.y() + 53, sidebar.y() + sidebar.height() - 7);
    }

    static List<Control> controls(int width, int height, boolean drawing) {
        List<Control> list = new ArrayList<>();
        row(list, width - 138, 7, 35, Action.SETTINGS);
        list.add(new Control(Action.PREVIEW, width - 100, 7, 52));
        row(list, width - 44, 7, 36, Action.CLOSE);
        row(list, 8, 29, 42, Action.TREE, Action.TOOLS, Action.MARKERS, Action.STYLE, Action.DRAW, Action.PUBLISH);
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
