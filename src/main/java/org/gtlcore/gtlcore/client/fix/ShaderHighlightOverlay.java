package org.gtlcore.gtlcore.client.fix;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.client.renderer.BlockHighlightHandler;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;

import java.lang.ref.WeakReference;
import java.util.concurrent.TimeUnit;

/**
 * 结构检测的方块高亮渲染。
 * <p>
 * 数据来自 {@link BlockHighlightHandler} 自己的表，渲染在 AFTER_PARTICLES 阶段直接画线，不经过 Glodium 的渲染器。
 * <p>
 * 整套高亮（本类与 {@link BlockHighlightHandler}）搬自 GTLAdditions 的 {@code ClientCloudHighlighter}。
 */
@EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class ShaderHighlightOverlay {

    private static final long CONTROLLER_LIFETIME = TimeUnit.SECONDS.toNanos(15L);
    private static final double CONTROLLER_INFLATE = 0.01;
    private static final float LINE_WIDTH = 3.0F;

    private static final RenderType HIGHLIGHT_LINES = RenderType.create(
            "gtlcore_highlight",
            DefaultVertexFormat.POSITION_COLOR_NORMAL,
            VertexFormat.Mode.LINES,
            65536,
            false, false,
            RenderType.CompositeState.builder()
                    .setTransparencyState(new RenderStateShard.TransparencyStateShard("gtlcore_highlight_transparency",
                            () -> {
                                RenderSystem.enableBlend();
                                RenderSystem.defaultBlendFunc();
                                RenderSystem.lineWidth(LINE_WIDTH);
                            },
                            () -> {
                                RenderSystem.disableBlend();
                                RenderSystem.lineWidth(1.0F);
                            }))
                    .setTextureState(new RenderStateShard.EmptyTextureStateShard(() -> {}, () -> {}))
                    .setDepthTestState(new RenderStateShard.DepthTestStateShard("gtlcore_highlight_no_depth_test", 519))
                    .setCullState(new RenderStateShard.CullStateShard(false))
                    .setLightmapState(new RenderStateShard.LightmapStateShard(false))
                    .setWriteMaskState(new RenderStateShard.WriteMaskStateShard(true, true))
                    .setShaderState(new RenderStateShard.ShaderStateShard(GameRenderer::getRendertypeLinesShader))
                    .createCompositeState(false));

    private static ControllerMark controllerMark;

    private ShaderHighlightOverlay() {}

    /**
     * 结构检测发包时记下控制器位置，随后的几帧里补画一圈控制器轮廓。
     */
    public static void markController(ClientLevel level, BlockPos pos) {
        controllerMark = new ControllerMark(new WeakReference<>(level), new AABB(pos).inflate(CONTROLLER_INFLATE), System.nanoTime());
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        var entries = BlockHighlightHandler.entries();
        if (entries.isEmpty() && controllerMark == null) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }

        if (!entries.isEmpty()) BlockHighlightHandler.removeExpired(System.currentTimeMillis());
        AABB controllerBox = activeControllerBox(level);
        // Acquiring the shared buffer can flush another render type even if we draw no lines.
        int first = !entries.isEmpty() && BlockHighlightHandler.blink() ? 0 : entries.size();
        while (first < entries.size() && !entries.get(first).dim().equals(level.dimension())) first++;
        if (first == entries.size() && controllerBox == null) return;

        PoseStack poseStack = event.getPoseStack();
        var camera = event.getCamera().getPosition();
        var bufferSource = mc.renderBuffers().bufferSource();
        var consumer = bufferSource.getBuffer(HIGHLIGHT_LINES);

        poseStack.pushPose();
        for (int i = first; i < entries.size(); i++) {
            var entry = entries.get(i);
            if (!entry.dim().equals(level.dimension())) continue;
            AABB box = entry.box();
            LevelRenderer.renderLineBox(poseStack, consumer,
                    box.minX - camera.x, box.minY - camera.y, box.minZ - camera.z,
                    box.maxX - camera.x, box.maxY - camera.y, box.maxZ - camera.z,
                    1.0F, 0.0F, 0.0F, 1.0F);
        }
        if (controllerBox != null) {
            LevelRenderer.renderLineBox(poseStack, consumer, controllerBox.move(-camera.x, -camera.y, -camera.z),
                    0.2F, 0.65F, 1.0F, 1.0F);
        }
        poseStack.popPose();
        RenderSystem.lineWidth(LINE_WIDTH);
        bufferSource.endBatch(HIGHLIGHT_LINES);
        RenderSystem.lineWidth(1.0F);
    }

    private static AABB activeControllerBox(ClientLevel level) {
        if (controllerMark == null) {
            return null;
        }
        if (controllerMark.level.get() == level && System.nanoTime() - controllerMark.startedAt < CONTROLLER_LIFETIME) {
            return controllerMark.box;
        }
        controllerMark = null;
        return null;
    }

    private record ControllerMark(WeakReference<ClientLevel> level, AABB box, long startedAt) {}
}
