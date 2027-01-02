package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.item.GtlTerminalHotbar;
import org.gtlcore.gtlcore.network.GtlTerminalHotbarPackets;

import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class GtlTerminalHotbarClient {

    private static KeyMapping terminalKey;
    private static AltTap pending;

    private record AltTap(int key, long started, LocalPlayer player, ItemStack held) {

        boolean valid(Minecraft mc) {
            return Util.getMillis() - started < TerminalWheel.HOLD_MS && mc.player == player &&
                    inGame(mc) && player.getMainHandItem() == held;
        }
    }

    private GtlTerminalHotbarClient() {}

    public static void registerKeyMapping(RegisterKeyMappingsEvent event) {
        terminalKey = new KeyMapping("key.gtlcore.toggle_terminal", KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT, "key.categories.gtlcore");
        event.register(terminalKey);
    }

    public static boolean available(Minecraft minecraft) {
        return minecraft.player != null && minecraft.player.isAlive() && !minecraft.player.isSpectator() &&
                minecraft.getConnection() != null && GtlTerminalHotbarPackets.available(minecraft.getConnection().getConnection());
    }

    private static boolean inGame(Minecraft mc) {
        return mc.screen == null && mc.getOverlay() == null && mc.isWindowActive() && available(mc);
    }

    @SubscribeEvent
    public static void onKeyInput(InputEvent.Key event) {
        if (terminalKey == null) return;
        Minecraft mc = Minecraft.getInstance();
        int key = event.getKey();
        if (event.getAction() == GLFW.GLFW_RELEASE) {
            if (pending != null && pending.key == key) {
                AltTap tap = pending;
                pending = null;
                if (tap.valid(mc) && !Screen.hasAltDown()) toggle(mc.player);
            }
            return;
        }

        boolean clicked = terminalKey.consumeClick();
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        boolean chord = pending != null;
        pending = null;
        boolean rightAlt = terminalKey.isDefault() && key == GLFW.GLFW_KEY_RIGHT_ALT;
        if ((!rightAlt && (!clicked || !terminalKey.matches(key, event.getScanCode()))) || !inGame(mc)) return;
        if (key != GLFW.GLFW_KEY_LEFT_ALT && key != GLFW.GLFW_KEY_RIGHT_ALT) {
            toggle(mc.player);
            return;
        }
        // Alt also opens the shortcut wheel. Only an isolated tap may change the held item.
        int modifiers = GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SHIFT | GLFW.GLFW_MOD_SUPER;
        if (chord || (terminalKey.getKeyModifier() == KeyModifier.NONE && (event.getModifiers() & modifiers) != 0)) return;
        pending = new AltTap(key, Util.getMillis(), mc.player, mc.player.getMainHandItem());
    }

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Post event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        pending = null;
        Minecraft mc = Minecraft.getInstance();
        if (terminalKey != null && terminalKey.consumeClick() && terminalKey.matchesMouse(event.getButton()) && inGame(mc))
            toggle(mc.player);
    }

    @SubscribeEvent(receiveCanceled = true)
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        pending = null;
    }

    @SubscribeEvent
    public static void onOpen(ScreenEvent.Opening event) {
        pending = null;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (pending != null && event.phase == TickEvent.Phase.END &&
                (!pending.valid(Minecraft.getInstance()) || !Screen.hasAltDown()))
            pending = null;
    }

    private static void toggle(LocalPlayer player) {
        // The virtual terminal never replaces the selected vanilla slot.
        select(player, !GtlTerminalHotbar.of(player.getInventory()).gtlcore$isTerminalSelected());
    }

    public static boolean scroll(Minecraft minecraft, double delta) {
        if (!available(minecraft)) return false;
        LocalPlayer player = minecraft.player;
        var inventory = player.getInventory();
        var hotbar = GtlTerminalHotbar.of(inventory);
        int current = hotbar.gtlcore$isTerminalSelected() ? GtlTerminalHotbar.TERMINAL : inventory.selected + 1;
        int next = GtlTerminalHotbar.nextSlot(current, delta);
        select(player, next == GtlTerminalHotbar.TERMINAL);
        if (next != GtlTerminalHotbar.TERMINAL) inventory.selected = next - 1;
        return true;
    }

    public static void select(LocalPlayer player, boolean selected) {
        var hotbar = GtlTerminalHotbar.of(player.getInventory());
        if (hotbar.gtlcore$isTerminalSelected() == selected) return;
        if (player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND) player.stopUsingItem();
        hotbar.gtlcore$setTerminalSelected(selected);
        if (GtlTerminalHotbarPackets.available(player.connection.getConnection())) GtlTerminalHotbarPackets.select(selected);
    }
}
