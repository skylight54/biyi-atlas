package com.biyi.atlas.client;

/**
 * 服务端/客户端之间的安全跳板：主逻辑（物品等）不直接引用客户端类，
 * 由客户端初始化时把「打开地图界面」的实现注入进来。
 */
public final class ClientBridge {

    private static Runnable atlasOpener = () -> {
    };
    private static Runnable authorOpener = () -> {
    };
    private static java.util.function.Consumer<net.minecraft.world.entity.Entity> waypointPlacer = entity -> {
    };
    private ClientBridge(){}
    public static void setWaypointPlacer(java.util.function.Consumer<net.minecraft.world.entity.Entity> placer){
        waypointPlacer=placer;
    }

    /** 右键实体时在地图上标注路标。 */
    public static void placeWaypoint(net.minecraft.world.entity.Entity entity) {
        waypointPlacer.accept(entity);
    }

    public static void setAtlasOpener(Runnable opener) {
        atlasOpener = opener;
    }

    public static void setAuthorOpener(Runnable opener) {
        authorOpener = opener;
    }

    /** 普通地图（玩家）。 */
    public static void openAtlas() {
        atlasOpener.run();
    }

    /** 作者模式地图（创造模式作者）。 */
    public static void openAuthorAtlas() {
        authorOpener.run();
    }
}
