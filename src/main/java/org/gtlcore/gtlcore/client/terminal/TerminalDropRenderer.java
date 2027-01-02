package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.client.terminal.TerminalGame.Drop;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

import static org.gtlcore.gtlcore.client.terminal.TerminalGamesScreen.*;
import static org.gtlcore.gtlcore.client.terminal.TerminalPanelScreen.*;

/** Brief lock and clear effects play independently of the next ore. */
final class TerminalDropRenderer {

    private static final int STEP = SIDE / Drop.HEIGHT;
    private static final int X = LEFT + (SIDE - STEP * Drop.WIDTH) / 2;
    private static final int Y = TOP + (SIDE - STEP * Drop.HEIGHT) / 2;
    private static final int[] ORE_COLORS = { 0xFF46BCCA, 0xFFE5BD56, 0xFFA080D9, 0xFF5187D2, 0xFFE48B54,
            0xFF68C38C, 0xFFDE6870, 0xFF5994BC, 0xFFC28653, 0xFF7D79B7, 0xFFB06374, 0xFF59936E, 0xFF439F99 };
    private final Deque<Flash> flashes = new ArrayDeque<>();

    private record Flash(Drop.Impact impact, long start) {}

    void reset() {
        flashes.clear();
    }

    private static void sound(SoundEvent sound, float pitch, float volume) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
    }

    void rotate() {
        sound(SoundEvents.STONE_BUTTON_CLICK_ON, 1.8f, 0.23f);
    }

    void accept(Drop.Impact impact) {
        if (impact == null || !impact.instant() && impact.lines() == 0) return;
        if (impact.instant()) sound(SoundEvents.DEEPSLATE_BREAK, 1.65f, 0.37f);
        if (impact.lines() != 0) {
            int count = Integer.bitCount(impact.lines());
            sound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.94f + count * 0.18f, 0.48f);
        }
        flashes.add(new Flash(impact, Util.getMillis()));
    }

    void draw(TerminalGamesScreen screen, GuiGraphics g, Drop drop) {
        int holdX = LEFT + 27, nextX = LEFT + SIDE - 27;
        screen.center(g, tr("games.drop.hold"), holdX, TOP + 10, 48, drop.usedHold ? MUTED : BRASS);
        g.renderOutline(LEFT + 4, TOP + 25, 47, 37, LINE);
        if (drop.held >= 0) preview(g, drop.held, holdX, TOP + 43, drop.usedHold);
        screen.center(g, tr("games.drop.next"), nextX, TOP + 10, 48, ACCENT);
        int shown = 0;
        for (int piece : drop.next) {
            preview(g, piece, nextX, TOP + 42 + 36 * shown, false);
            if (++shown == Drop.PREVIEWS) break;
        }
        if (drop.mode == Drop.Mode.ENDLESS) {
            if (drop.lastAward > 0) screen.center(g, Component.literal("+" + drop.lastAward), holdX, TOP + 74, 49, BRASS);
            if (drop.lastSpin != Drop.Spin.NONE) {
                String key = drop.lastSpin == Drop.Spin.MINI ? "games.drop.mini" : "games.drop.spin";
                screen.center(g, tr(key), holdX, TOP + 90, 49, HIGHLIGHT);
            }
            if (drop.combo > 0) screen.center(g, tr("games.drop.combo", drop.combo), holdX, TOP + 106, 49, GREEN);
            if (drop.backToBack) screen.center(g, Component.literal("B2B"), holdX, TOP + 122, 49, drop.chainBonus ? BRASS : MUTED);
            if (drop.perfect) screen.center(g, tr("games.drop.perfect"), holdX, TOP + 138, 49, BRASS);
        }
        int seconds = drop.elapsed / 20;
        screen.center(g, tr("games.drop.time"), holdX, TOP + 173, 47, MUTED);
        screen.center(g, Component.literal(String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)),
                holdX, TOP + 189, 47, TEXT);
        g.renderOutline(X - 2, Y - 2, Drop.WIDTH * STEP + 3, Drop.HEIGHT * STEP + 3, LINE);
        for (int row = 0; row < Drop.HEIGHT; ++row) {
            for (int col = 0; col < Drop.WIDTH; ++col) {
                int x = X + col * STEP, y = Y + row * STEP;
                int type = drop.bed[row][col];
                if (type == 0) g.fill(x, y, x + STEP - 1, y + STEP - 1, DARK);
                else rock(g, x, y, STEP - 1, ORE_COLORS[type - 1]);
            }
        }
        if (drop.playing()) {
            int limit = drop.landing();
            for (int i = 0; i < drop.ore.length; i += 2) {
                int x = X + (drop.x + drop.ore[i]) * STEP;
                int y = Y + drop.ore[i + 1] * STEP;
                if (y + limit * STEP >= Y) g.renderOutline(x, y + limit * STEP, STEP - 1, STEP - 1, 0x958BD9DD);
                if (y + drop.y * STEP >= Y) rock(g, x, y + drop.y * STEP, STEP - 1, ORE_COLORS[drop.type]);
            }
        }
        long now = Util.getMillis();
        while (!flashes.isEmpty() && now - flashes.peek().start() >= 190) flashes.remove();
        for (var flash : flashes) drawFlash(g, flash.impact(), now - flash.start());
    }

    private void preview(GuiGraphics g, int type, int cx, int cy, boolean dim) {
        int[] shape = Drop.preview(type);
        int minX = 4, minY = 4, maxX = 0, maxY = 0;
        for (int i = 0; i < shape.length; i += 2) {
            minX = Math.min(minX, shape[i]);
            minY = Math.min(minY, shape[i + 1]);
            maxX = Math.max(maxX, shape[i]);
            maxY = Math.max(maxY, shape[i + 1]);
        }
        for (int i = 0; i < shape.length; i += 2) {
            int x = cx - (minX + maxX + 1) * 4 + shape[i] * 8;
            int y = cy - (minY + maxY + 1) * 4 + shape[i + 1] * 8;
            rock(g, x, y, 7, dim ? 0xFF48647A : ORE_COLORS[type]);
        }
    }

    private static int tint(int color, float alpha) {
        return (Math.round(255 * alpha) << 24) | (color & 0xFFFFFF);
    }

    private static void drawFlash(GuiGraphics g, Drop.Impact impact, long age) {
        if (impact.instant() && age < 135) {
            float progress = age / 135f;
            int trail = tint(ORE_COLORS[impact.type()], 0.62f * (1 - progress));
            int white = tint(0xE2FFFF, 0.93f * (1 - progress));
            int[] ore = impact.shape();
            for (int i = 0; i < ore.length; i += 2) {
                int x = X + (impact.x() + ore[i]) * STEP;
                int end = Y + (impact.to() + ore[i + 1]) * STEP;
                int start = Math.max(Y, end - Math.round((impact.to() - impact.from()) * STEP * (1 - progress)));
                if (start < end) g.fillGradient(x + 2, start, x + STEP - 3, end, trail & 0xFFFFFF, trail);
                g.renderOutline(x, end, STEP - 1, STEP - 1, white);
                int edge = Math.round(5 * progress);
                g.fill(x - edge, end + STEP - 3, x + STEP + edge, end + STEP - 1, white);
            }
        }
        if (impact.lines() == 0) return;
        float progress = age / 190f;
        int reach = Drop.WIDTH * STEP / 2;
        int center = X + reach;
        int half = Math.max(1, Math.round(5 * (1 - progress)));
        for (int mask = impact.lines(); mask != 0; mask &= mask - 1) {
            int cy = Y + Integer.numberOfTrailingZeros(mask) * STEP + STEP / 2;
            g.fill(center - reach, cy - half, center + reach, cy + half, tint(GREEN, 0.83f * (1 - progress)));
            int spread = Math.round((reach - 3) * progress * (2 - progress));
            int spark = tint(0xFFFFFF, 1 - progress * progress);
            g.fill(center - spread - 3, cy - 4, center - spread + 3, cy + 4, spark);
            g.fill(center + spread - 3, cy - 4, center + spread + 3, cy + 4, spark);
        }
    }
}
