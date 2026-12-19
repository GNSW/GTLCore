package org.gtlcore.gtlcore.client.preview;

import com.lowdragmc.lowdraglib.gui.texture.ColorBorderTexture;
import com.lowdragmc.lowdraglib.gui.texture.ColorRectTexture;
import com.lowdragmc.lowdraglib.gui.widget.Widget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;

/**
 * LDLib adaptation of GTO's
 * <a href=
 * "https://github.com/GregTech-Odyssey/GregTech-Modern/blob/gto/src/main/java/com/gregtechceu/gtceu/uiwidgets/structure/StructureMinimap.java">StructureMinimap</a>.
 * The image represents the complete assembly, while the marker tracks the camera eye.
 */
final class PreviewMinimap extends Widget {

    // GTO UISizes: one inventory row, panel padding, then popup padding.
    static final int POPUP_PADDING = 5;
    private static final int PANEL_PADDING = 3;
    static final int SIZE = 9 * 18 + 2 * (PANEL_PADDING + POPUP_PADDING);
    private static final int BORDER = 2;
    private static final int AUTO_OPEN_SPAN = 64;
    private static final int MARKER = 0xFFFF3030;

    private final PreviewControls controls;
    private ResourceLocation texture;
    private int generation;
    private int minX, minZ, columns, rows;
    private boolean dragging;

    PreviewMinimap(PreviewControls controls) {
        super(0, 0, SIZE, SIZE);
        this.controls = controls;
        setClientSideWidget();
        // UIStyleManager's default panel_fill and panel_outline, using LDLib's inset border.
        setBackground(new ColorRectTexture(0xFFBDBDBD), new ColorBorderTexture(-1, 0xFF8B8B8B));
        setHoverTooltips(Component.translatable("gui.gtlcore.preview.map_tip"));
    }

    static boolean openByDefault(PreviewHeight.Dimensions size) {
        return Math.max(size.width(), size.depth()) > AUTO_OPEN_SPAN;
    }

    void invalidate() {
        dragging = false;
        if (texture != null) {
            Minecraft.getInstance().getTextureManager().release(texture);
            texture = null;
        }
    }

    private void upload() {
        var bounds = controls.structureBounds();
        minX = bounds.minX;
        minZ = bounds.minZ;
        columns = bounds.maxX - minX + 1;
        rows = bounds.maxZ - minZ + 1;
        int[] tops = new int[columns * rows];
        int[] bottoms = new int[tops.length];
        Arrays.fill(tops, Integer.MIN_VALUE);
        Arrays.fill(bottoms, Integer.MAX_VALUE);
        var widget = controls.widget();
        widget.forEachPreviewPosition(pos -> {
            int x = pos.getX() - minX;
            int z = pos.getZ() - minZ;
            int index = z * columns + x;
            tops[index] = Math.max(tops[index], pos.getY());
            bottoms[index] = Math.min(bottoms[index], pos.getY());
        });
        var colors = new PreviewMapColors(widget.previewLevel());
        var cursor = new BlockPos.MutableBlockPos();
        // Stop at the first opaque surface. Cutout frames and glass reveal the blocks underneath.
        for (int i = 0; i < tops.length; i++) {
            int argb = 0;
            for (int y = tops[i]; y >= bottoms[i] && FastColor.ARGB32.alpha(argb) < 255; y--) {
                cursor.set(minX + i % columns, y, minZ + i / columns);
                var state = widget.previewBlockState(cursor);
                if (!state.isAir()) argb = PreviewMapColors.over(argb, colors.sample(state, cursor.immutable()));
            }
            tops[i] = argb;
        }
        var image = new NativeImage(columns, rows, false);
        for (int i = 0; i < tops.length; i++) {
            int argb = tops[i];
            image.setPixelRGBA(i % columns, i / columns, FastColor.ABGR32.color(FastColor.ARGB32.alpha(argb),
                    FastColor.ARGB32.blue(argb), FastColor.ARGB32.green(argb), FastColor.ARGB32.red(argb)));
        }
        texture = Minecraft.getInstance().getTextureManager().register("gtlcore_preview", new DynamicTexture(image));
        generation = PreviewScenes.generation();
    }

    private float scale() {
        return Math.min((getSizeWidth() - 2 * BORDER) / (float) columns, (getSizeHeight() - 2 * BORDER) / (float) rows);
    }

    private int originX() {
        return getPositionX() + (getSizeWidth() - Math.round(columns * scale())) / 2;
    }

    private int originZ() {
        return getPositionY() + (getSizeHeight() - Math.round(rows * scale())) / 2;
    }

    @Override
    public void drawInBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        super.drawInBackground(graphics, mouseX, mouseY, partialTicks);
        if (PreviewLifecycle.reloading()) return;
        if (generation != PreviewScenes.generation()) invalidate();
        if (texture == null) upload();
        float scale = scale();
        int x = originX(), z = originZ();
        int w = Math.max(1, Math.round(columns * scale));
        int h = Math.max(1, Math.round(rows * scale));
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        graphics.blit(texture, x, z, w, h, 0, 0, columns, rows, columns, rows);
        RenderSystem.disableBlend();
        var eye = controls.scene().getRenderer().getEyePos();
        int mx = x + Mth.clamp(Math.round((eye.x - minX) * scale), 0, w - 1);
        int mz = z + Mth.clamp(Math.round((eye.z - minZ) * scale), 0, h - 1);
        graphics.fill(mx - 2, mz - 2, mx + 3, mz + 3, 0xFF000000);
        graphics.fill(mx - 1, mz - 1, mx + 2, mz + 2, MARKER);
    }

    private void moveEye(double x, double y) {
        float targetX = minX + (float) (x - originX()) / scale();
        float targetZ = minZ + (float) (y - originZ()) / scale();
        var scene = controls.scene();
        var eye = scene.getRenderer().getEyePos();
        // SceneWidget orbits its center. Translate it by the eye displacement, keeping altitude and orientation.
        scene.setCenter(new Vector3f(scene.getCenter()).add(targetX - eye.x, 0, targetZ - eye.z));
        controls.manualView();
    }

    boolean dragging() {
        return dragging;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (!isVisible() || !isMouseOverElement(x, y)) return false;
        if (texture != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            dragging = true;
            moveEye(x, y);
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (!dragging || button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        moveEye(x, y);
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (!dragging || button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        dragging = false;
        return true;
    }
}
