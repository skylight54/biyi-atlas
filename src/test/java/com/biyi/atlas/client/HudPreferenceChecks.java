package com.biyi.atlas.client;

import com.biyi.atlas.map.MapViewport;
import java.nio.file.Files;
import java.nio.file.Path;

public final class HudPreferenceChecks {
    public static void main(String[] args) throws Exception {
        for (int width : new int[]{320, 427, 640, 1280}) {
            for (var corner : AtlasSettings.Corner.values()) {
                int height = width * 9 / 16;
                var normal = AtlasHud.placement(width, height, corner, false);
                var avoided = AtlasHud.placement(width, height, corner, true);
                require(avoided.left() >= 0 && avoided.top() >= 0);
                require(avoided.top() + avoided.size() <= height);
                if (corner == AtlasSettings.Corner.右上) {
                    require(avoided.left() + avoided.size() < width - avoided.reserved());
                    require(normal.left() + normal.size() == width - 6);
                } else require(normal.equals(avoided));
            }
        }
        Path file = Files.createTempFile("atlas-hud", ".json");
        try {
            Files.writeString(file, "{}");
            AtlasSettings.load(file);
            require(AtlasSettings.avoid() && AtlasSettings.zoom() == 1 && AtlasSettings.corner() == AtlasSettings.Corner.右上);
            Files.writeString(file, "{\"heldZoom\":0.125}");
            AtlasSettings.load(file);
            require(AtlasSettings.zoom() == .5);
            Files.writeString(file, "{\"hudZoom\":1.5,\"hudAvoid\":false,\"hudNorthUp\":false,\"hudCorner\":\"左下\"}");
            AtlasSettings.load(file);
            double scale = AtlasSettings.hudCamera(128, 0, 0).pixelsPerBlock();
            for (double position : new double[]{0, -500, 0}) {
                var camera = AtlasSettings.hudCamera(128, position, position);
                require(camera.screenX(position) == 64 && camera.screenY(position) == 64);
                require(camera.pixelsPerBlock() == scale);
            }
            var fullscreen = new MapViewport(640, 480, 12, -80, 8);
            require(fullscreen.pixelsPerBlock() != scale);
            AtlasSettings.save(file);
            Path defaults = Files.createTempFile("atlas-defaults", ".json");
            try {
                Files.writeString(defaults, "{\"hudZoom\":9}");
                AtlasSettings.load(defaults);
                require(AtlasSettings.zoom() == 3);
                AtlasSettings.load(file);
                require(!AtlasSettings.avoid() && !AtlasSettings.northUp());
                require(AtlasSettings.zoom() == 1.5 && AtlasSettings.corner() == AtlasSettings.Corner.左下);
            } finally { Files.deleteIfExists(defaults); }
        } finally { Files.deleteIfExists(file); }
        System.out.println("HudPreferenceChecks PASS");
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
