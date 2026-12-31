package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.config.ConfigHolder.TerminalOptions.Anchor;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.toma.configuration.client.screen.ConfigScreen;
import dev.toma.configuration.config.value.ConfigValue;
import dev.toma.configuration.config.value.ObjectValue;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class TerminalSettingsScreen extends TerminalPanelScreen {

    private static final ResourceLocation PANEL = GTLCore.id("textures/gui/terminal/panel.png");
    private static final Set<String> RESTART_OPTIONS = Set.of("ae2GraphSliceSteps", "ae2GraphSliceMicros",
            "ae2CraftingEngine", "ae2JitGraphWorkers", "ae2GraphPlannerThreads", "ae2GraphPlannerMaxRequests",
            "workers", "enableSkyBlokeMode");
    private final GtlTerminalScreen home;
    private final Map<ConfigValue<?>, Object> initialValues = new LinkedHashMap<>();
    private int percent;
    private Anchor anchor;
    private boolean edited;
    private long previewStart;
    private float startX, startY;
    private float previewX, previewY;

    TerminalSettingsScreen(GtlTerminalScreen home) {
        super("settings", "build_panel");
        this.home = home;
        captureRestartOptions(TerminalPreferences.config().values());
    }

    private void captureRestartOptions(Collection<ConfigValue<?>> values) {
        for (var value : values) {
            if (value instanceof ObjectValue group) captureRestartOptions(group.get().values());
            else if (RESTART_OPTIONS.contains(value.getId())) initialValues.put(value, value.get());
        }
    }

    private boolean requiresRestart() {
        for (var entry : initialValues.entrySet()) {
            if (!entry.getValue().equals(entry.getKey().get())) return true;
        }
        return false;
    }

    @Override
    protected void init() {
        super.init();
        if (!edited) {
            percent = Math.round(TerminalPreferences.appScale() * 100);
            anchor = TerminalPreferences.anchor();
        }
        button(30, 26, 49, 19, tr("back"), this::onClose);
        int y = 57;
        for (var value : TerminalPreferences.config().values()) {
            if (!(value instanceof ObjectValue group) || value.getId().equals("terminal")) continue;
            Component label = Component.translatable("config.gtlcore.option." + value.getId());
            control(28, y, 146, 20, label,
                    () -> minecraft.setScreen(new ConfigScreen(label, GTLCore.MOD_ID, group.get(), this)),
                    (g, x, top, hover) -> {
                        g.fill(x, top, x + 146, top + 20, hover ? 0x5074A9C3 : 0x20457E9F);
                        if (hover) g.fill(x, top, x + 2, top + 20, ACCENT);
                        center(g, label, x + 73, top + 6, 139, hover ? HIGHLIGHT : TEXT);
                    }, null);
            y += 22;
        }

        button(397, 26, 61, 19, tr("build.reset"), () -> {
            TerminalPreferences.saveLayout("");
            percent = 100;
            selectAnchor(Anchor.TOP_LEFT);
            edited = true;
            rebuildWidgets();
        });
        addRenderableWidget(new ScaleSlider());
        for (Anchor corner : Anchor.values()) {
            Component label = tr("settings." + corner.name().toLowerCase(Locale.ROOT));
            control(corner.right() ? 332 : 202, corner.bottom() ? 231 : 206, 125, 21, label,
                    () -> selectAnchor(corner), (g, x, top, hover) -> {
                        boolean selected = corner == anchor;
                        frame(g, x, top, 125, 21, hover || selected);
                        if (selected) g.fill(x + 2, top + 19, x + 123, top + 20, BRASS);
                        center(g, label, x + 62, top + 7, 116, selected ? BRASS : hover ? HIGHLIGHT : TEXT);
                    }, null);
        }
    }

    private void selectAnchor(Anchor next) {
        if (anchor == next) return;
        startX = previewX;
        startY = previewY;
        previewStart = Util.getMillis();
        anchor = next;
        edited = true;
    }

    @Override
    public void removed() {
        if (edited) {
            TerminalPreferences.save(percent, anchor);
            edited = false;
        }
        super.removed();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(home);
    }

    @Override
    protected void drawPanel(GuiGraphics g) {
        center(g, title, 130, 32, 87, ACCENT);
        drawText(g, Component.translatable("config.gtlcore.option.terminal"), 202, 32, ACCENT);
        g.fill(28, 49, 458, 50, LINE);
        g.fill(186, 26, 187, 275, LINE);
        drawText(g, Component.translatable("config.gtlcore.option.appScale"), 203, 76, TEXT);
        center(g, Component.literal(percent + "%"), 270, 95, 125, BRASS);
        drawText(g, Component.literal("10%"), 204, 134, MUTED);
        drawText(g, Component.literal("200%"), 313, 134, MUTED);

        center(g, tr("settings.preview"), 403, 58, 105, MUTED);
        g.fill(350, 72, 457, 177, 0x4D091C2B);
        g.renderOutline(350, 72, 107, 105, LINE);
        watermark(g, 403, 124, 82);
        int size = Math.round(44 * percent / 100f);
        float t = previewStart == 0 ? 1 : Math.min(1, (Util.getMillis() - previewStart) / 180f);
        float ease = t * (2 - t);
        previewX = Mth.lerp(ease, startX, anchor.right() ? 1f : 0f);
        previewY = Mth.lerp(ease, startY, anchor.bottom() ? 1f : 0f);
        buildIcon(g, 358 + Math.round((91 - size) * previewX), 80 + Math.round((89 - size) * previewY), size);

        g.fill(202, 184, 458, 185, LINE);
        drawText(g, Component.translatable("config.gtlcore.option.appAnchor"), 203, 192, TEXT);
        boolean restart = requiresRestart();
        center(g, tr(restart ? "settings.restart" : "settings.hint"), 330, 263, 256, restart ? BRASS : MUTED);
    }

    // Keep Toma's own field editors and validation in all child categories.
    public void drawCategoryBackground(GuiGraphics g, int width, int height) {
        g.fillGradient(0, 0, width, height, 0xF0163046, 0xF0102437);
        g.fill(0, 34, width, 35, LINE);
        g.fill(0, height - 30, width, height - 29, LINE);
        watermark(g, width / 2, height / 2, Math.min(180, height / 2));
        if (requiresRestart()) center(g, tr("settings.restart"), width / 2, 24, width - 20, BRASS);
    }

    private static void watermark(GuiGraphics g, int x, int y, int height) {
        int width = height * 104 / 116;
        RenderSystem.enableBlend();
        g.setColor(1, 1, 1, 0.32f);
        g.blit(PANEL, x - width / 2, y - height / 2, width, height, 146, 430, 104, 116, 976, 608);
        g.setColor(1, 1, 1, 1);
        RenderSystem.disableBlend();
    }

    private final class ScaleSlider extends AbstractSliderButton {

        private ScaleSlider() {
            super(screenX(201), screenY(108), screenSize(138), screenSize(21),
                    Component.translatable("config.gtlcore.option.appScale"), (percent - 10) / 190d);
            updateMessage();
        }

        @Override
        protected void applyValue() {
            percent = 10 + (int) Math.round(value * 190);
            edited = true;
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable("config.gtlcore.option.appScale").append(" " + percent + "%"));
        }

        @Override
        public boolean mouseScrolled(double x, double y, double delta) {
            int step = hasShiftDown() ? 10 : 1;
            value = Mth.clamp((percent - 10 + Math.signum(delta) * step) / 190d, 0, 1);
            applyValue();
            updateMessage();
            return true;
        }

        @Override
        public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int left = getX() + 4;
            int right = getX() + getWidth() - 4;
            int y = getY() + getHeight() / 2;
            int thumb = left + (int) Math.round(value * (right - left));
            int half = screenSize(6);
            g.fill(left, y - 1, right, y + 2, LINE);
            g.fill(left, y - 1, thumb, y + 2, ACCENT);
            g.fill(thumb - 3, y - half, thumb + 3, y + half, isHoveredOrFocused() ? HIGHLIGHT : BRASS);
        }
    }
}
