package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.common.item.TerminalShortcuts;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.achievement.StatsScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class GtlTerminalScreen extends TerminalPanelScreen {

    private static final DateTimeFormatter LOCAL_CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final Component LOCAL_TIME = tr("local_time");
    private static final Component OVERWORLD = tr("overworld");
    private static final String[] WEATHER = { "clear", "rain", "thunder" };
    private static final int SLOT_Y = 183;
    private static final int HOLD_MS = 300;
    private TerminalAppLayout layout;
    private AbstractButton pressed;
    private int source;
    private long pressedAt;
    private int page;
    private int ticks;
    private String clock;

    public GtlTerminalScreen() {
        super("title", "panel");
    }

    @Override
    protected void init() {
        super.init();
        pressed = null;
        clock = LocalTime.now().format(LOCAL_CLOCK);
        profileButton(116, true, () -> GtlTerminalClient.openTeam(this));
        profileButton(144, false, () -> GtlTerminalClient.openSettings(this));
        shortcut(28, false, this::openStats);
        shortcut(125, true, () -> GtlTerminalClient.openQuests(this));
        for (int i = 0; i < TerminalShortcuts.SLOTS; ++i) {
            int slot = i;
            control(slotX(i), SLOT_Y, 30, 25, tr("quick.slot", i + 1),
                    () -> minecraft.setScreen(new TerminalShortcutScreen(this, slot)),
                    (g, x, y, hover) -> drawSlot(g, x, y, hover, slot), () -> tr("quick.assign"));
        }
        addApps();
    }

    private void addApps() {
        var anchor = TerminalPreferences.anchor();
        layout = new TerminalAppLayout(TerminalApps.all().stream().map(TerminalApps.App::id).toList(),
                TerminalPreferences.layout(), Math.round(44 * TerminalPreferences.appScale()), anchor.right(), anchor.bottom());
        page = Math.min(page, layout.pages() - 1);
        if (layout.pages() > 1) {
            button(403, 26, 24, 18, Component.literal("<"), () -> changePage(-1)).active = page > 0;
            button(431, 26, 24, 18, Component.literal(">"), () -> changePage(1)).active = page < layout.pages() - 1;
        }
        for (int i = 0; i < layout.capacity; ++i) {
            int index = page * layout.capacity + i;
            var app = TerminalApps.get(layout.id(index));
            if (app == null) continue;
            int w = layout.width, h = layout.height, size = layout.size;
            control(layout.left(i), layout.top(i), w, h, app.label(), () -> app.open().accept(this), (g, left, top, hover) -> {
                if (moving() && source == index) return;
                if (hover && !moving()) frame(g, left, top, w, h, true);
                app.draw(g, left + (w - size) / 2f, top + (hover ? 0 : 2), size, hover);
                center(g, app.label(), left + w / 2, top + size + 2, w - 4, hover ? HIGHLIGHT : TEXT);
            }, () -> app.hint().copy().append("\n").append(tr("app.drag")));
        }
    }

    private int target(double mouseX, double mouseY) {
        for (int i = 0; i < layout.capacity; ++i) {
            if (inside(mouseX, mouseY, layout.left(i), layout.top(i), layout.width, layout.height))
                return page * layout.capacity + i;
        }
        return -1;
    }

    private boolean moving() {
        return pressed != null && Util.getMillis() - pressedAt >= HOLD_MS;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (pressed != null) return true;
        int index = target(mouseX, mouseY);
        if (button == 0 && index >= 0 && !layout.id(index).isEmpty() &&
                getChildAt(mouseX, mouseY).orElse(null) instanceof AbstractButton icon) {
            // Defer activation until release. Keyboard activation still uses the normal button.
            pressed = icon;
            pressedAt = Util.getMillis();
            source = index;
            setFocused(icon);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (pressed == null || button != 0) return super.mouseReleased(mouseX, mouseY, button);
        int dest = target(mouseX, mouseY);
        boolean drag = moving();
        var icon = pressed;
        pressed = null;
        if (!drag && dest == source) {
            icon.playDownSound(minecraft.getSoundManager());
            icon.onPress();
        } else if (drag && dest >= 0 && dest != source) {
            TerminalPreferences.saveLayout(layout.swap(source, dest));
            icon.playDownSound(minecraft.getSoundManager());
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (moving() && layout.pages() > 1) {
            page = Math.floorMod(page - (int) Math.signum(delta), layout.pages());
            // Keep the original ID and press time while the destination page is rebuilt.
            var icon = pressed;
            rebuildWidgets();
            pressed = icon;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    protected boolean drawOverlay(GuiGraphics g, int mouseX, int mouseY) {
        if (pressed == null) return false;
        if (moving()) {
            int dest = target(mouseX, mouseY);
            beginPanel(g);
            for (int i = 0; i < layout.capacity; ++i) {
                int index = page * layout.capacity + i;
                int x = layout.left(i), y = layout.top(i);
                g.renderOutline(x, y, layout.width, layout.height, index == dest ? BRASS : LINE);
                if (index == dest) g.fill(x, y, x + layout.width, y + layout.height, 0x4485D6EE);
            }
            g.pose().popPose();
            int size = Math.max(12, screenSize(layout.size));
            g.pose().pushPose();
            g.pose().translate(0, 0, 300);
            TerminalApps.get(layout.id(source)).draw(g, mouseX - size / 2f, mouseY - size / 2f, size, true);
            g.pose().popPose();
        }
        return true;
    }

    private void changePage(int delta) {
        page += delta;
        rebuildWidgets();
    }

    private GtlTerminalConfig config() {
        return GtlTerminalConfig.get(minecraft.player);
    }

    private static int slotX(int index) {
        return 29 + 37 * index;
    }

    @Override
    public void tick() {
        super.tick();
        if (!minecraft.isWindowActive()) pressed = null;
        if (++ticks % 20 == 0) {
            clock = LocalTime.now().format(LOCAL_CLOCK);
            GtlTerminalClient.refreshStatus();
        }
    }

    @Override
    protected void drawPanel(GuiGraphics g) {
        drawText(g, title, 207, 31, ACCENT);
        drawText(g, LOCAL_TIME, 32, 23, MUTED);
        drawClock(g);
        drawWorldStatus(g);
        drawProfile(g);
        drawText(g, tr("quick"), 89, 173, ACCENT);
        drawText(g, Component.literal("Alt"), 151, 173, BRASS);

        var state = config();
        var app = TerminalApps.get(state.shortcut(state.selected()));
        Component current = state.selected() == TerminalShortcuts.NONE ? tr("quick.none") :
                app == null ? tr("empty") : app.label();
        if (app != null && app.id().equals(TerminalShortcuts.BUILD) && !state.buildActive()) {
            current = current.copy().append(" · ").append(tr("build.disabled"));
        }
        center(g, tr("quick.active", current), 331, 230, 246, app == null ? MUTED : BRASS);
        g.fill(208, 245, 454, 246, LINE);
        boolean danger = state.buildActive() && state.dismantle();
        Component hint = tr(danger ? "build.warning" : app != null && app.openInAir() ? "quick.open" : "quick.hint");
        center(g, moving() ? tr("app.drop") : hint, 331, 256, 246, danger ? 0xFFFFB6A1 : MUTED);
    }

    private void drawSlot(GuiGraphics g, int x, int y, boolean hover, int slot) {
        var state = config();
        boolean selected = state.selected() == slot;
        g.fill(x, y, x + 30, y + 25, hover ? 0x457CC2E2 : 0x4B0B202F);
        g.renderOutline(x, y, 30, 25, hover ? HIGHLIGHT : selected ? BRASS : LINE);
        var app = TerminalApps.get(state.shortcut(slot));
        if (app != null) {
            app.draw(g, x + 3, y, 24, hover);
        } else {
            g.fill(x + 12, y + 12, x + 19, y + 13, hover ? TEXT : LINE);
            g.fill(x + 15, y + 9, x + 16, y + 16, hover ? TEXT : LINE);
        }
    }

    private void drawWorldStatus(GuiGraphics graphics) {
        int weather = GtlTerminalClient.weather();
        long day = GtlTerminalClient.day();
        drawText(graphics, OVERWORLD, 32, 74, MUTED);
        drawWeatherSymbol(graphics, weather, 32, 91);
        String key = weather >= 0 && weather < WEATHER.length ? WEATHER[weather] : "unknown";
        drawText(graphics, Component.translatable("gtlcore.terminal.weather." + key), 48, 92, TEXT);
        Component date = Component.translatable("gtlcore.terminal.day", day < 0 ? "--" : Long.toString(day));
        int dateWidth = font.width(date);
        float dateScale = Math.min(1.0f, 48.0f / Math.max(1, dateWidth));
        graphics.pose().pushPose();
        graphics.pose().translate(164 - dateWidth * dateScale, 92 + (1.0f - dateScale) * 4.0f, 0.0f);
        graphics.pose().scale(dateScale, dateScale, 1.0f);
        drawText(graphics, date, 0, 0, ACCENT);
        graphics.pose().popPose();
    }

    private void drawProfile(GuiGraphics graphics) {
        LocalPlayer player = minecraft == null ? null : minecraft.player;
        if (player == null) return;
        PlayerFaceRenderer.draw(graphics, player.getSkinTextureLocation(), 34, 118, 36);
        center(graphics, Component.literal(player.getGameProfile().getName()), 52, 161, 64, TEXT);
    }

    private void drawClock(GuiGraphics graphics) {
        graphics.pose().pushPose();
        graphics.pose().translate(32, 40, 0.0f);
        graphics.pose().scale(3.0f, 3.0f, 1.0f);
        drawText(graphics, Component.literal(clock), 0, 0, ACCENT);
        graphics.pose().popPose();
    }

    private static void drawWeatherSymbol(GuiGraphics g, int weather, int x, int y) {
        if (weather == 0) {
            g.renderOutline(x + 4, y + 3, 5, 5, BRASS);
            g.fill(x + 6, y, x + 7, y + 2, BRASS);
            g.fill(x + 6, y + 9, x + 7, y + 11, BRASS);
            g.fill(x + 1, y + 5, x + 3, y + 6, BRASS);
            g.fill(x + 10, y + 5, x + 12, y + 6, BRASS);
        } else if (weather == 1 || weather == 2) {
            g.fill(x + 1, y + 3, x + 12, y + 6, MUTED);
            g.fill(x + 4, y + 1, x + 9, y + 3, MUTED);
            if (weather == 1) {
                g.fill(x + 4, y + 7, x + 5, y + 10, ACCENT);
                g.fill(x + 8, y + 8, x + 9, y + 11, ACCENT);
            } else {
                g.fill(x + 7, y + 6, x + 8, y + 9, BRASS);
                g.fill(x + 5, y + 8, x + 8, y + 9, BRASS);
                g.fill(x + 5, y + 8, x + 6, y + 11, BRASS);
            }
        } else {
            g.fill(x + 3, y + 5, x + 10, y + 6, MUTED);
        }
    }

    private void openStats() {
        if (minecraft != null && minecraft.player != null) {
            minecraft.setScreen(new StatsScreen(this, minecraft.player.getStats()));
        }
    }

    private void shortcut(int x, boolean quests, Runnable action) {
        Component label = tr(quests ? "quests" : "stats");
        control(x, 225, 46, 40, label, action, (g, left, y, hover) -> {
            frame(g, left, y, 46, 40, hover);
            int cx = left + 23;
            int ink = hover ? HIGHLIGHT : ACCENT;
            if (quests) {
                g.renderOutline(cx - 4, y + 8, 9, 10, ink);
                g.fill(cx - 2, y + 11, cx + 2, y + 12, ink);
                g.fill(cx - 2, y + 14, cx + 1, y + 15, ink);
            } else {
                g.fill(cx - 5, y + 14, cx - 3, y + 18, ink);
                g.fill(cx - 1, y + 12, cx + 1, y + 18, ink);
                g.fill(cx + 3, y + 9, cx + 5, y + 18, ink);
            }
            center(g, label, cx, y + 24, 42, hover ? HIGHLIGHT : TEXT);
        }, null);
    }

    private void profileButton(int top, boolean team, Runnable action) {
        Component label = tr(team ? "team" : "settings");
        control(88, top, 82, 23, label, action, (g, left, y, hover) -> {
            frame(g, left, y, 82, 23, hover);
            int ink = hover ? HIGHLIGHT : ACCENT;
            int x = left + 8;
            y += 7;
            if (team) {
                g.fill(x + 7, y + 1, x + 10, y + 4, ink);
                g.fill(x + 8, y + 5, x + 11, y + 6, ink);
                g.fill(x + 9, y + 6, x + 12, y + 8, ink);
                g.fill(x + 2, y + 1, x + 5, y + 5, ink);
                g.fill(x + 1, y + 6, x + 6, y + 7, ink);
                g.fill(x, y + 7, x + 7, y + 10, ink);
            } else {
                g.hLine(x, x + 10, y + 2, ink);
                g.hLine(x, x + 10, y + 7, ink);
                g.vLine(x + 3, y, y + 4, ink);
                g.vLine(x + 7, y + 5, y + 9, ink);
            }
            center(g, label, left + 50, y, 55, hover ? HIGHLIGHT : TEXT);
        }, null);
    }
}
