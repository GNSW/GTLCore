package org.gtlcore.gtlcore.client.fix;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.MultiBufferSource.BufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.RenderType.CompositeState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent.Stage;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;

import com.glodblock.github.glodium.client.render.ColorData;
import com.glodblock.github.glodium.client.render.highlight.HighlightHandler;
import com.glodblock.github.glodium.client.render.highlight.HighlightHandler.HighlightData;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.logging.LogUtils;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.OptionalDouble;
import java.util.concurrent.TimeUnit;

/**
 * 开启光影时结构检测的方块高亮显示。
 * <p>
 * Glodium 的高亮在光影包接管渲染管线后会被覆盖或丢失。这里在光影包启用时接管 AFTER_PARTICLES 阶段的高亮绘制，把同一个矩阵和投影留到
 * AFTER_LEVEL 阶段用独立的线条 {@link RenderType} 补画，保证高亮仍然可见。没有光影包时完全交回原来的渲染器。
 */
@EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class ShaderHighlightOverlay {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long CONTROLLER_LIFETIME = TimeUnit.SECONDS.toNanos(15L);
    private static final int GL_DEPTH_TEST = 2929;
    private static final double CONTROLLER_INFLATE = 0.01;

    private static Frame pending;
    private static ControllerMark controllerMark;
    private static boolean reportedDraw;
    private static boolean reportedControllerDraw;

    private ShaderHighlightOverlay() {}

    /**
     * 结构检测发包时记下控制器位置，随后的几帧里补画一圈控制器轮廓。
     */
    public static void markController(ClientLevel level, BlockPos pos) {
        controllerMark = new ControllerMark(new WeakReference<>(level), new AABB(pos).inflate(CONTROLLER_INFLATE), System.nanoTime());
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

    /**
     * 光影包启用时吞掉 Glodium 在原阶段的绘制，稍后由 {@link #afterLevel} 补画。
     *
     * @return 是否已经接管该阶段
     */
    public static boolean deferIfShaderActive(RenderLevelStageEvent event) {
        ShaderApi api = ShaderApiHolder.API;
        if (api == null) {
            return false;
        }
        try {
            if (!(Boolean) api.packInUse.invoke(api.instance)) {
                return false;
            }
            if ((Boolean) api.shadowPass.invoke(api.instance)) {
                return true;
            }
        } catch (LinkageError | ReflectiveOperationException e) {
            if (!ShaderApiHolder.reportedError) {
                LOGGER.warn("[GTL Highlight] 无法查询光影包状态，保留原渲染器", e);
                ShaderApiHolder.reportedError = true;
            }
            return false;
        }

        pending = null;
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null && event.getCamera().isInitialized() &&
                (activeControllerBox(level) != null || !HighlightHandler.getBlockData().isEmpty())) {
            PoseStack view = new PoseStack();
            view.last().pose().set(event.getPoseStack().last().pose());
            view.last().normal().set(event.getPoseStack().last().normal());
            pending = new Frame(level, event.getRenderTick(), event.getCamera().getPosition(), view,
                    new Matrix4f(event.getProjectionMatrix()), new Matrix4f(RenderSystem.getModelViewMatrix()));
        }
        return true;
    }

    @SubscribeEvent
    public static void afterLevel(RenderLevelStageEvent event) {
        if (event.getStage() != Stage.AFTER_LEVEL || pending == null) {
            return;
        }
        Frame frame = pending;
        pending = null;
        Minecraft mc = Minecraft.getInstance();
        if (frame.level != mc.level || frame.renderTick != event.getRenderTick()) {
            return;
        }

        long now = System.currentTimeMillis();
        HighlightData first;
        while ((first = HighlightHandler.getFirst()) != null && now > first.time()) {
            HighlightHandler.expire();
        }

        VertexConsumer lines = null;
        for (HighlightData highlight : HighlightHandler.getBlockData()) {
            if (!highlight.checkDim(frame.level.dimension()) || !highlight.allowRender()) {
                continue;
            }
            if (lines == null) {
                lines = OverlayLines.BUFFERS.getBuffer(OverlayLines.TYPE);
            }
            AABB box = highlight.box().move(-frame.camera.x, -frame.camera.y, -frame.camera.z);
            ColorData color = highlight.color();
            LevelRenderer.renderLineBox(frame.view, lines, box, color.getRf(), color.getGf(), color.getBf(), color.getAf());
        }

        AABB controllerBox = activeControllerBox(frame.level);
        if (controllerBox != null) {
            if (lines == null) {
                lines = OverlayLines.BUFFERS.getBuffer(OverlayLines.TYPE);
            }
            LevelRenderer.renderLineBox(frame.view, lines, controllerBox.move(-frame.camera.x, -frame.camera.y, -frame.camera.z),
                    0.2F, 0.65F, 1.0F, 1.0F);
        }

        if (lines == null) {
            return;
        }

        PoseStack modelView = RenderSystem.getModelViewStack();
        Matrix4f previousProjection = RenderSystem.getProjectionMatrix();
        VertexSorting previousSorting = RenderSystem.getVertexSorting();
        boolean depthEnabled = GL11.glIsEnabled(GL_DEPTH_TEST);
        modelView.pushPose();
        try {
            modelView.last().pose().set(frame.modelView);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(frame.projection, previousSorting);
            RenderSystem.disableDepthTest();
            OverlayLines.BUFFERS.endBatch(OverlayLines.TYPE);
            if (!reportedDraw) {
                LOGGER.info("[GTL Highlight] 已提交第一帧光影下的方块高亮");
                reportedDraw = true;
            }
            if (controllerBox != null && !reportedControllerDraw) {
                LOGGER.info("[GTL Highlight] 已提交第一帧光影下的结构控制器轮廓");
                reportedControllerDraw = true;
            }
        } finally {
            if (depthEnabled) {
                RenderSystem.enableDepthTest();
            }
            RenderSystem.setProjectionMatrix(previousProjection, previousSorting);
            modelView.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private record ControllerMark(WeakReference<ClientLevel> level, AABB box, long startedAt) {}

    private record Frame(ClientLevel level, int renderTick, Vec3 camera, PoseStack view, Matrix4f projection, Matrix4f modelView) {}

    private abstract static class OverlayLines extends RenderType {

        private static final BufferSource BUFFERS = MultiBufferSource.immediate(new BufferBuilder(2048));
        private static final RenderType TYPE = create(
                "gtlcore_shader_highlight",
                DefaultVertexFormat.POSITION_COLOR_NORMAL,
                Mode.LINES,
                2048,
                false,
                false,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_LINES_SHADER)
                        .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.of(3.0)))
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setDepthTestState(NO_DEPTH_TEST)
                        .setCullState(NO_CULL)
                        .setWriteMaskState(COLOR_WRITE)
                        .createCompositeState(false));

        private OverlayLines() {
            super("gtlcore_shader_highlight", DefaultVertexFormat.POSITION_COLOR_NORMAL, Mode.LINES, 2048, false, false, () -> {},
                    () -> {});
        }
    }

    private record ShaderApi(Object instance, Method packInUse, Method shadowPass) {}

    private static final class ShaderApiHolder {

        private static final ShaderApi API = find();
        private static boolean reportedError;

        private ShaderApiHolder() {}

        private static ShaderApi find() {
            for (String name : new String[] { "net.irisshaders.iris.api.v0.IrisApi", "net.coderbot.iris.api.v0.IrisApi" }) {
                try {
                    Class<?> api = Class.forName(name);
                    return new ShaderApi(api.getMethod("getInstance").invoke(null), api.getMethod("isShaderPackInUse"),
                            api.getMethod("isRenderingShadowPass"));
                } catch (LinkageError | ReflectiveOperationException ignored) {
                    // 没有光影 API，保持原渲染
                }
            }
            return null;
        }
    }
}
