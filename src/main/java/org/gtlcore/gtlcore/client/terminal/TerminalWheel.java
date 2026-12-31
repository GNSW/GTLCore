package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.common.item.GtlTerminalItem;
import org.gtlcore.gtlcore.common.item.TerminalShortcuts;
import org.gtlcore.gtlcore.network.GtlTerminalHotbarPackets;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class TerminalWheel {

    static final int HOLD_MS = 160;
    private static final int SLIDE_MS = 140;
    private static final int PITCH = 32;
    private static final int SLOTS = TerminalShortcuts.SLOTS;

    private static TerminalWheel active;

    private final ItemStack held;
    private final TerminalApps.App[] apps = new TerminalApps.App[SLOTS];
    private final long pressedAt = Util.getMillis();
    private int selected;
    private long movedAt;
    private float offset;

    private TerminalWheel(Minecraft mc) {
        held = mc.player.getMainHandItem();
        var config = GtlTerminalConfig.get(mc.player);
        selected = config.selected();
        for (int i = 0; i < SLOTS; ++i) apps[i] = TerminalApps.get(config.shortcut(i));
    }

    // Cycle through the four bindings and the separate home-only choice.
    private static int wrap(int index) {
        return Math.floorMod(index - TerminalShortcuts.NONE, SLOTS + 1) + TerminalShortcuts.NONE;
    }

    private static boolean inGame(Minecraft mc) {
        return mc.screen == null && mc.getOverlay() == null && mc.isWindowActive() &&
                GtlTerminalHotbarClient.available(mc) && mc.player.getMainHandItem().getItem() instanceof GtlTerminalItem;
    }

    private boolean valid(Minecraft mc) {
        return inGame(mc) && mc.player.getMainHandItem() == held;
    }

    private boolean visible() {
        return movedAt != 0 || Util.getMillis() - pressedAt >= HOLD_MS;
    }

    @SubscribeEvent
    public static void key(InputEvent.Key event) {
        if (event.getKey() != GLFW.GLFW_KEY_LEFT_ALT && event.getKey() != GLFW.GLFW_KEY_RIGHT_ALT) return;
        Minecraft mc = Minecraft.getInstance();
        if (event.getAction() == GLFW.GLFW_PRESS && active == null && inGame(mc)) {
            active = new TerminalWheel(mc);
        } else if (event.getAction() == GLFW.GLFW_RELEASE && active != null && !Screen.hasAltDown()) {
            TerminalWheel wheel = active;
            active = null;
            if (wheel.valid(mc) && wheel.movedAt != 0 && wheel.selected != GtlTerminalConfig.get(mc.player).selected()) {
                GtlTerminalHotbarPackets.selectShortcut(wheel.selected);
            }
        }
    }

    @SubscribeEvent
    public static void onOpen(ScreenEvent.Opening event) {
        active = null;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        // Do not commit a pending choice on a lost key-up event or an item change.
        if (active != null && event.phase == TickEvent.Phase.END &&
                (!active.valid(Minecraft.getInstance()) || !Screen.hasAltDown()))
            active = null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void scroll(InputEvent.MouseScrollingEvent event) {
        if (active == null || !active.valid(Minecraft.getInstance()) || !Screen.hasAltDown()) return;
        event.setCanceled(true);
        int step = -(int) Math.signum(event.getScrollDelta());
        if (step == 0) return;
        long now = Util.getMillis();
        // Retain the current animation offset, even when wrapping around the home-only option.
        active.offset = active.offsetAt(now) + step;
        active.movedAt = now;
        active.selected = wrap(active.selected + step);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void preventUse(InputEvent.InteractionKeyMappingTriggered event) {
        if (active == null || !active.visible() || !active.valid(Minecraft.getInstance())) return;
        event.setSwingHand(false);
        event.setCanceled(true);
    }

    private float offsetAt(long now) {
        float remaining = 1f - Mth.clamp((now - movedAt) / (float) SLIDE_MS, 0f, 1f);
        return offset * remaining * remaining * remaining;
    }

    @SubscribeEvent
    public static void hideCrosshair(RenderGuiOverlayEvent.Pre event) {
        if (active != null && event.getOverlay() == VanillaGuiOverlay.CROSSHAIR.type() &&
                active.visible() && active.valid(Minecraft.getInstance()))
            event.setCanceled(true);
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        if (active == null || !active.visible()) return;
        Minecraft mc = Minecraft.getInstance();
        if (active.valid(mc) && !mc.options.hideGui) active.draw(mc, event.getGuiGraphics());
    }

    private void draw(Minecraft mc, GuiGraphics g) {
        int cx = g.guiWidth() / 2;
        int cy = g.guiHeight() / 2;
        int radius = 2 * PITCH + 14;
        int edge = 29;
        g.fillGradient(cx - edge, cy - radius, cx + edge, cy - PITCH, 0x00222528, 0xCC222528);
        g.fill(cx - edge, cy - PITCH, cx + edge, cy + PITCH, 0xCC222528);
        g.fillGradient(cx - edge, cy + PITCH, cx + edge, cy + radius, 0xCC222528, 0x00222528);
        drawEdge(g, cx - edge, cy, radius);
        drawEdge(g, cx + edge - 1, cy, radius);
        g.fill(cx - edge + 1, cy - 15, cx + edge - 1, cy + 15, 0x7059636A);
        g.renderOutline(cx - edge, cy - 16, edge * 2, 32, 0xF5FFFFFF);

        float shift = offsetAt(Util.getMillis());
        int closest = Math.round(-shift);
        for (int i = closest - 2; i <= closest + 2; i++) {
            float distance = Math.abs(i + shift);
            int y = cy + Math.round((i + shift) * PITCH);
            int slot = wrap(selected + i);
            float alpha = Mth.clamp(1f - distance * 0.42f, 0f, 1f);
            if (alpha > 0.03f) drawIcon(mc, g, cx, y, slot, alpha);
        }
        Component name = selected == TerminalShortcuts.NONE ? TerminalPanelScreen.tr("quick.none") :
                apps[selected] == null ? TerminalPanelScreen.tr("empty") : apps[selected].label();
        Component label = Component.literal("[").append(name).append("]");
        // Keep the label clear of the armor and health bars at high GUI scales.
        int labelX = cx + edge + 6;
        g.fill(labelX - 3, cy - 7, labelX + mc.font.width(label) + 3, cy + 7, 0xCC222528);
        g.drawString(mc.font, label, labelX, cy - 4, 0xFFFFFFFF);
    }

    private static void drawEdge(GuiGraphics g, int x, int cy, int radius) {
        g.fillGradient(x, cy - radius, x + 1, cy - 16, 0x00FFFFFF, 0xA0FFFFFF);
        g.fillGradient(x, cy + 16, x + 1, cy + radius, 0xA0FFFFFF, 0x00FFFFFF);
    }

    private void drawIcon(Minecraft mc, GuiGraphics g, int x, int y, int slot, float alpha) {
        if (slot == TerminalShortcuts.NONE) {
            int ink = (Math.round(240 * alpha) << 24) | 0xB6DCE9;
            g.renderOutline(x - 9, y - 9, 18, 18, ink);
            g.fill(x - 5, y - 1, x + 5, y + 1, ink);
        } else if (apps[slot] != null) {
            g.setColor(1, 1, 1, alpha);
            apps[slot].draw(g, x - 13, y - 13, 26, false);
            g.setColor(1, 1, 1, 1);
        } else {
            int ink = (Math.round(200 * alpha) << 24) | 0xF4F7FB;
            g.renderOutline(x - 8, y - 8, 16, 16, (Math.round(110 * alpha) << 24) | 0xF4F7FB);
            String number = Integer.toString(slot + 1);
            g.drawString(mc.font, number, x - mc.font.width(number) / 2, y - 4, ink, false);
        }
    }
}
