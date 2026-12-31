package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.item.TerminalShortcuts;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import com.mojang.blaze3d.systems.RenderSystem;

import java.util.function.Supplier;

abstract class TerminalPanelScreen extends Screen {

    private static final int PANEL_WIDTH = 488;
    private static final int PANEL_HEIGHT = 304;
    // Both panel textures have a transparent margin around the visible frame.
    private static final int FRAME_X = 10;
    private static final int FRAME_Y = 13;
    protected static final int TEXT = 0xFFD9EAF2;
    protected static final int MUTED = 0xFFAEC5D2;
    protected static final int ACCENT = 0xFFB6DCE9;
    protected static final int HIGHLIGHT = 0xFFC5F3FF;
    protected static final int BRASS = 0xFFEACB98;
    protected static final int LINE = 0x557BB0C7;

    private final ResourceLocation panel;
    private float scale;
    private int left;
    private int top;
    private Component tooltip;

    protected TerminalPanelScreen(String key, String texture) {
        super(tr(key));
        panel = GTLCore.id("textures/gui/terminal/" + texture + ".png");
    }

    protected static Component tr(String key, Object... args) {
        return Component.translatable("gtlcore.terminal." + key, args);
    }

    @Override
    protected void init() {
        float fit = Math.min((width - 8f) / PANEL_WIDTH, (height - 8f) / PANEL_HEIGHT);
        // Use more of small windows, leaving proportional margins on larger displays.
        float margin = Math.min(0.13f, Math.max(0, (fit - 1) * 0.16f));
        scale = Math.max(0.01f, fit * (1 - margin));
        left = (width - Math.round(PANEL_WIDTH * scale)) / 2;
        top = (height - Math.round(PANEL_HEIGHT * scale)) / 2;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!inside(mouseX, mouseY, FRAME_X, FRAME_Y, PANEL_WIDTH - 2 * FRAME_X, PANEL_HEIGHT - 2 * FRAME_Y)) {
            minecraft.setScreen(null);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public final void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        tooltip = null;
        g.fill(0, 0, width, height, 0x73081522);
        beginPanel(g);
        RenderSystem.enableBlend();
        g.blit(panel, 0, 0, PANEL_WIDTH, PANEL_HEIGHT, 0.0f, 0.0f,
                PANEL_WIDTH * 2, PANEL_HEIGHT * 2, PANEL_WIDTH * 2, PANEL_HEIGHT * 2);
        RenderSystem.disableBlend();
        drawPanel(g);
        g.pose().popPose();
        super.render(g, mouseX, mouseY, partialTick);
        if (drawOverlay(g, mouseX, mouseY)) return;
        if (tooltip != null) g.renderTooltip(font, font.split(tooltip, Math.min(200, width / 2)), mouseX, mouseY);
    }

    protected abstract void drawPanel(GuiGraphics g);

    /** Return true when the overlay takes the place of the hovered widget's tooltip. */
    protected boolean drawOverlay(GuiGraphics g, int mouseX, int mouseY) {
        return false;
    }

    protected final void beginPanel(GuiGraphics g) {
        g.pose().pushPose();
        g.pose().translate(left, top, 0);
        g.pose().scale(scale, scale, 1);
    }

    protected boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= screenX(x) && mouseX < screenX(x + w) && mouseY >= screenY(y) && mouseY < screenY(y + h);
    }

    protected final int screenX(int x) {
        return left + screenSize(x);
    }

    protected final int screenY(int y) {
        return top + screenSize(y);
    }

    protected final int screenSize(int length) {
        return Math.round(length * scale);
    }

    protected void drawText(GuiGraphics g, Component text, int x, int y, int color) {
        g.drawString(font, text, x, y, color, false);
    }

    protected void center(GuiGraphics g, Component text, int cx, int y, int maxWidth, int color) {
        int w = font.width(text);
        float factor = Math.min(1, maxWidth / (float) Math.max(w, 1));
        g.pose().pushPose();
        g.pose().translate(cx - w * factor / 2, y + (1 - factor) * 4, 0);
        g.pose().scale(factor, factor, 1);
        drawText(g, text, 0, 0, color);
        g.pose().popPose();
    }

    protected static void buildIcon(GuiGraphics g, int x, int y, int size) {
        TerminalApps.get(TerminalShortcuts.BUILD).draw(g, x, y, size, false);
    }

    protected static void frame(GuiGraphics g, int x, int y, int w, int h, boolean hover) {
        int border = hover ? 0xDEC2ECF7 : 0x9B83BDD2;
        g.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1,
                hover ? 0x5D75B4CD : 0x345E9AB5, hover ? 0x3765AFC9 : 0x2749819D);
        for (int side : new int[] { 0, 1 }) {
            int edgeX = x + (w - 1) * side;
            int edgeY = y + (h - 1) * side;
            g.fill(x + 2, edgeY, x + w - 2, edgeY + 1, border);
            g.fill(edgeX, y + 2, edgeX + 1, y + h - 2, border);
            int dot = edgeX + 1 - side * 2;
            g.fill(dot, y + 1, dot + 1, y + 2, border);
            g.fill(dot, y + h - 2, dot + 1, y + h - 1, border);
        }
    }

    protected interface Painter {

        void draw(GuiGraphics graphics, int x, int y, boolean highlighted);
    }

    protected AbstractButton button(int x, int y, int w, int h, Component label, Runnable action) {
        return control(x, y, w, h, label, action, (g, left, top, hover) -> {
            frame(g, left, top, w, h, hover);
            center(g, label, left + w / 2, top + (h - 8) / 2, w - 6, hover ? HIGHLIGHT : TEXT);
        }, null);
    }

    protected AbstractButton control(int x, int y, int w, int h, Component label, Runnable action,
                                     Painter painter, Supplier<Component> hint) {
        return addRenderableWidget(new AbstractButton(screenX(x), screenY(y), screenSize(x + w) - screenSize(x),
                screenSize(y + h) - screenSize(y), label) {

            @Override
            public void onPress() {
                action.run();
            }

            @Override
            protected void updateWidgetNarration(NarrationElementOutput output) {
                defaultButtonNarrationText(output);
            }

            @Override
            protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
                beginPanel(graphics);
                painter.draw(graphics, x, y, isHoveredOrFocused());
                graphics.pose().popPose();
                if (isHovered() && hint != null) tooltip = hint.get();
            }
        });
    }
}
