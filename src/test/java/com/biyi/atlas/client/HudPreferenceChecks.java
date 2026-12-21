package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.MapViewport;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

public final class HudPreferenceChecks {
    public static void main(String[] args) throws Exception {
        checkProjection();
        checkAreaSelection();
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
            require(!AtlasSettings.weatherSync());
            require(AtlasSettings.clearDaylight(0f)==1f && AtlasSettings.clearDaylight(.5f)==.2f);
            require(Math.abs(AtlasSettings.clearDaylight(.25f)-.36f)<.001f);
            Files.writeString(file, "{\"heldZoom\":0.125}");
            AtlasSettings.load(file);
            require(AtlasSettings.zoom() == .5);
            Files.writeString(file, "{\"hudZoom\":1.5,\"hudAvoid\":false,\"hudNorthUp\":false,\"hudCorner\":\"左下\",\"mapWeatherSync\":true}");
            AtlasSettings.load(file);
            require(AtlasSettings.weatherSync());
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
                require(!AtlasSettings.weatherSync());
                AtlasSettings.load(file);
                require(AtlasSettings.weatherSync());
                require(!AtlasSettings.avoid() && !AtlasSettings.northUp());
                require(AtlasSettings.zoom() == 1.5 && AtlasSettings.corner() == AtlasSettings.Corner.左下);
            } finally { Files.deleteIfExists(defaults); }
        } finally { Files.deleteIfExists(file); }
        System.out.println("HudPreferenceChecks PASS");
    }

    private static AtlasRegion area(String id, String parent, int extent) {
        return new AtlasRegion(id,id,net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("minecraft","overworld"),0,
                List.of(new double[]{0,0},new double[]{extent,0},new double[]{extent,extent},new double[]{0,extent}),
                0,0,0,id,1,1,true,"always","",true,"",List.of(),parent,true,true);
    }

    private static void checkAreaSelection() {
        var chapter = area("chapter","",100);
        var island = area("island","",50);
        var village = area("village","island",20);
        var areas = List.of(chapter,village,island);
        require(AtlasMapSession.containing(areas,10,10)==island);
        require(AtlasMapSession.containing(List.of(island,chapter),10,10)==island);
        require(AtlasMapSession.containing(areas,50,10)==chapter);
        require(AtlasMapSession.containing(areas,100,10)==null);
        require(AtlasMapSession.containing(areas,-1,10)==null);
        require(!AtlasMapSession.requestStalled(7999,false) && AtlasMapSession.requestStalled(8000,false));
        require(!AtlasMapSession.requestStalled(15999,true) && AtlasMapSession.requestStalled(16000,true));
    }

    private static void checkProjection() {
        var center = NavigationProjection.project(0, 0, 8, 640, 360, null);
        require(!center.edge() && center.x() == 320 && center.y() == 180);
        var above = NavigationProjection.project(-1, 1, 2, 640, 360, null);
        require(!above.edge() && above.x() == 160 && above.y() == 90);
        var right = NavigationProjection.project(4, 0, 1, 640, 360, null);
        require(right.edge() && right.x() == 626 && right.rotation() == 90);
        var rear = NavigationProjection.project(0, 0, -2, 640, 360, null);
        require(rear.edge() && rear.y() == 295 && Math.abs(rear.rotation()) == 180);
        require(NavigationProjection.project(-1, 0, -2, 640, 360, null).x() < 320);
        require(NavigationProjection.project(0, 1, 0, 640, 360, null).y() == 14);
        require(NavigationProjection.project(Double.NaN, 0, 1, 640, 360, null) == null);
        var low = NavigationProjection.project(.45, -.8, 1, 640, 360, null);
        require(!low.edge() && low.x()==464 && low.y()==324);
        require(NavigationProjection.opacity(1,false)==0 && NavigationProjection.opacity(2.25,false)==.5f);
        require(NavigationProjection.opacity(2.25,true)==0 && NavigationProjection.opacity(3.75,true)==.5f);
        require(NavigationProjection.opacity(5,true)==1 && NavigationProjection.opacity(5,false)==1);
        var map = new NavigationProjection.Bounds(510, -8, 650, 134);
        var nearMap = NavigationProjection.project(2, 2, 1, 640, 360, map);
        require(nearMap.edge() && nearMap.x() == 510 && nearMap.y() == 73);
        var normal = NavigationProjection.project(.2, .2, 1, 640, 360, map);
        require(!normal.edge() && normal.x() == 384 && normal.y() == 144);
        require(NavigationProjection.label(normal, 640, 360, 98, map).bottom() < normal.y());
        var lowCenter = NavigationProjection.project(0, -.884, 1, 680, 380, null);
        require(lowCenter.edge() && lowCenter.x() == 340 && lowCenter.y() == 315);
        var east = NavigationProjection.minimap(120, 0, 0, 112, true);
        require(east.edge() && east.x() == 49 && east.y() == 0 && east.rotation() == 90);
        var rotated = NavigationProjection.minimap(120, 0, 90, 112, true);
        require(rotated.edge() && rotated.x() == 0 && rotated.y() == -49 && Math.abs(rotated.rotation()) < .01);
        var corner = NavigationProjection.minimap(-100, -100, 0, 112, true);
        require(corner.edge() && corner.x() == -38 && corner.y() == -38);
        require(NavigationProjection.minimap(0, 120, 0, 112, true).y() == 38);
        require(NavigationProjection.minimap(0, 120, 0, 112, false).y() == 49);
        var close = NavigationProjection.minimap(13, 3, 0, 112, true);
        require(!close.edge() && close.x() == 13 && close.y() == 3);
        for (int width : new int[]{320, 454, 680}) {
            int height = width * 9 / 16;
            for (var side : AtlasSettings.Corner.values()) {
                var p = AtlasHud.placement(width, height, side, false);
                var obstacle = new NavigationProjection.Bounds(p.left()-14, p.top()-14,
                        p.left()+p.size()+14, p.top()+p.size()+14);
                for (int x=-5; x<=5; x++) for (int y=-5; y<=5; y++) {
                    var pt = NavigationProjection.project(x, y, 4, width, height, obstacle);
                    var box = NavigationProjection.label(pt, width, height, 104, obstacle);
                    if (box == null) {
                        require(x != 0 || y != 0);
                        continue;
                    }
                    require(box.left() >= 4 && box.right() <= width-4 && box.top() >= 4 && box.bottom() <= height-4);
                    require(box.right() <= obstacle.left() || box.left() >= obstacle.right() ||
                            box.bottom() <= obstacle.top() || box.top() >= obstacle.bottom());
                    require(!box.contains(pt.x(), pt.y()) && !box.contains(width/2, height/2));
                    require(box.right() <= width/2-100 || box.left() >= width/2+100 || box.bottom() <= height-55);
                }
            }
        }
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
