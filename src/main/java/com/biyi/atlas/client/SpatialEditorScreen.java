package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasRegion;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.function.Consumer;

/** A detached, client-only view. All brush writes go through the authored region document. */
@Mod.EventBusSubscriber(modid = BiyiAtlas.MODID, value = Dist.CLIENT)
public final class SpatialEditorScreen extends Screen {
    private final Screen parent;
    private final String owner;
    private final Consumer<AtlasRegion> save;
    private ArmorStand eye;
    private Entity previousCamera;
    private CameraType previousPerspective;
    private boolean previousHideGui;
    private boolean brush;
    private String feedback = "";

    SpatialEditorScreen(Screen parent, String owner, Consumer<AtlasRegion> save) {
        super(Component.literal("实景标注"));
        this.parent = parent;
        this.owner = owner;
        this.save = save;
    }

    @Override protected void init() {
        if (eye != null || minecraft.player == null || minecraft.level == null) return;
        previousCamera = minecraft.getCameraEntity();
        previousPerspective = minecraft.options.getCameraType();
        previousHideGui = minecraft.options.hideGui;
        var player = minecraft.player;
        eye = new ArmorStand(minecraft.level, player.getX(), player.getY(), player.getZ());
        eye.moveTo(player.getX(), player.getEyeY() - eye.getEyeHeight(), player.getZ(), player.getYRot(), player.getXRot());
        eye.setOldPosAndRot();
        minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        minecraft.options.hideGui = true;
        minecraft.setCameraEntity(eye);
    }

    private AtlasRegion region() { return AtlasContent.get().regionById(owner); }

    private boolean valid() {
        var r = region();
        return eye != null && minecraft.level == eye.level() && minecraft.player != null && !minecraft.player.isDeadOrDying()
                && minecraft.getCameraEntity() == eye && minecraft.player.isCreative() && AtlasAuthoring.confirmed()
                && r != null && r.dimension().equals(minecraft.level.dimension().location());
    }

    private int pressed(int key) {
        return InputConstants.isKeyDown(minecraft.getWindow().getWindow(), key) ? 1 : 0;
    }

    @Override public void tick() {
        if (!valid()) { minecraft.setScreen(null); return; }
        eye.setOldPosAndRot();
        if (!minecraft.isWindowActive()) return;
        int rise = pressed(GLFW.GLFW_KEY_SPACE) - pressed(GLFW.GLFW_KEY_LEFT_SHIFT);
        float yaw = eye.getYRot() * Mth.DEG_TO_RAD;
        var forward = new Vec3(-Mth.sin(yaw), 0, Mth.cos(yaw));
        var right = new Vec3(-Mth.cos(yaw), 0, -Mth.sin(yaw));
        var delta = forward.scale(pressed(GLFW.GLFW_KEY_W) - pressed(GLFW.GLFW_KEY_S))
                .add(right.scale(pressed(GLFW.GLFW_KEY_D) - pressed(GLFW.GLFW_KEY_A)))
                .add(0, rise, 0).normalize().scale(pressed(GLFW.GLFW_KEY_LEFT_CONTROL) == 1 ? 2.4 : .8);
        var next = eye.position().add(delta);
        if (minecraft.level.hasChunkAt(BlockPos.containing(next))) eye.setPos(next);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button != 0 || !valid()) return false;
        eye.setYRot(eye.getYRot() + (float) dx * .45f);
        eye.setXRot(Mth.clamp(eye.getXRot() + (float) dy * .45f, -90, 90));
        eye.yRotO = eye.getYRot();
        eye.xRotO = eye.getXRot();
        return true;
    }

    private BlockPos target() {
        var camera = minecraft.gameRenderer.getMainCamera();
        var start = camera.getPosition();
        var end = start.add(new Vec3(camera.getLookVector()).scale(64));
        var hit = minecraft.level.clip(new ClipContext(start, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, eye));
        if (hit.getType() != HitResult.Type.BLOCK || !minecraft.level.hasChunkAt(hit.getBlockPos())) return null;
        return hit.getBlockPos();
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (!valid()) return false;
        if (button == 0 && y >= 6 && y < 24 && x >= 6 && x < 82) {
            brush = !brush;
            feedback = "";
            return true;
        }
        if (button != 1 || !brush) return true;
        BlockPos hit = target();
        var r = region();
        if (hit == null || !r.contains(hit.getX() + .5, hit.getZ() + .5)) {
            feedback = "请瞄准选区内 64 格以内的方块";
            return true;
        }
        var marks = new ArrayList<>(r.entranceMarks());
        if (hasControlDown()) {
            if (!marks.remove(hit)) { feedback = "这里没有入口标记"; return true; }
        } else {
            if (marks.contains(hit)) { feedback = "这里已有入口标记"; return true; }
            marks.add(hit);
        }
        save.accept(r.withEntranceMarks(marks));
        feedback = "入口标记 · " + hit.toShortString();
        return true;
    }

    @Override public void render(GuiGraphics g, int mx, int my, float dt) {
        if (!valid()) return;
        g.fill(6, 6, 82, 24, brush ? 0xee46685b : 0xee28342f);
        g.drawString(font, brush ? "入口笔刷 ●" : "启用入口笔刷", 11, 11, -1);
        var r = region();
        g.fill(84, 6, Math.min(width - 6, 99 + font.width(r.name() + " · 入口 " + r.entranceMarks().size())), 24, 0xbb202b28);
        g.drawString(font, r.name() + " · 入口 " + r.entranceMarks().size(), 89, 11, -1);
        int x = width / 2, y = height / 2;
        g.fill(x-3,y,x+4,y+1,-1);
        g.fill(x,y-3,x+1,y+4,-1);
        g.fill(0, height-30, width, height, 0xbb202b28);
        g.drawString(font, feedback, 8, height-39, 0xffffddae);
        g.drawString(font, "左键拖动转向 · WASD 移动 · 空格 / Shift 升降 · Esc 返回", 8, height-26, -1);
        g.drawString(font, brush ? "瞄准中心方块 · 右键标记 · Ctrl＋右键移除" : "点击左上角启用入口笔刷", 8, height-14, -1);
    }

    @SubscribeEvent public static void renderOutlines(RenderLevelStageEvent event) {
        var mc = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS ||
                !(mc.screen instanceof SpatialEditorScreen editor) || !editor.valid()) return;
        var camera = event.getCamera().getPosition();
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        var lines = buffers.getBuffer(RenderType.lines());
        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        for (BlockPos mark : editor.region().entranceMarks()) {
            var box = new AABB(mark).inflate(.015);
            if (event.getFrustum().isVisible(box)) LevelRenderer.renderLineBox(pose, lines, box, .3f, 1, .65f, 1);
        }
        var hit = editor.brush ? editor.target() : null;
        if (hit != null) LevelRenderer.renderLineBox(pose, lines, new AABB(hit).inflate(.025), 1, .8f, .35f, 1);
        pose.popPose();
        buffers.endBatch(RenderType.lines());
    }

    @Override public void removed() {
        if (eye != null) {
            if (minecraft.getCameraEntity() == eye) {
                minecraft.setCameraEntity(previousCamera != null && previousCamera.level() == minecraft.level ? previousCamera : minecraft.player);
            }
            minecraft.options.setCameraType(previousPerspective);
            minecraft.options.hideGui = previousHideGui;
            eye = null;
        }
        super.removed();
    }

    @Override public void onClose() { minecraft.setScreen(valid() ? parent : null); }
    @Override public boolean isPauseScreen() { return false; }
}
