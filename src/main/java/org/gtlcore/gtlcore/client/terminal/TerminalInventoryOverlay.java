package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.item.GtlTerminalHotbar;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ContainerScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import org.jetbrains.annotations.Nullable;

/** The bound terminal is a read-only extension of the hotbar, never a menu slot. */
@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class TerminalInventoryOverlay {

    private TerminalInventoryOverlay() {}

    @Nullable
    private static Slot firstSlot(AbstractContainerScreen<?> screen) {
        if (!(screen instanceof InventoryScreen) && !(screen instanceof CreativeModeInventoryScreen)) return null;
        Minecraft mc = Minecraft.getInstance();
        if (!GtlTerminalHotbarClient.available(mc)) return null;
        for (Slot slot : screen.getMenu().slots) {
            if (slot.container == mc.player.getInventory() && slot.getSlotIndex() == 0 && slot.isActive()) return slot;
        }
        return null;
    }

    public static boolean contains(AbstractContainerScreen<?> screen, double mouseX, double mouseY) {
        Slot first = firstSlot(screen);
        return first != null && contains(first, mouseX - screen.getGuiLeft(), mouseY - screen.getGuiTop());
    }

    private static boolean contains(Slot first, double x, double y) {
        return x >= first.x - 21 && x < first.x - 1 && y >= first.y - 3 && y < first.y + 19;
    }

    @SubscribeEvent
    public static void render(ContainerScreenEvent.Render.Foreground event) {
        var screen = event.getContainerScreen();
        Slot first = firstSlot(screen);
        if (first == null) return;
        Minecraft mc = Minecraft.getInstance();
        var hotbar = GtlTerminalHotbar.of(mc.player.getInventory());
        var terminal = hotbar.gtlcore$getTerminalStack();
        var g = event.getGuiGraphics();
        int x = first.x - 18;
        int y = first.y;
        g.fill(x - 3, y - 3, x + 17, y + 19, 0xFFC6C6C6);
        g.fill(x - 1, y - 1, x + 17, y + 17, 0xFF373737);
        g.fill(x, y, x + 17, y + 17, 0xFFFFFFFF);
        g.fill(x, y, x + 16, y + 16, 0xFF8B8B8B);
        if (hotbar.gtlcore$isTerminalSelected()) g.renderOutline(x - 1, y - 1, 18, 18, 0xFF90E7FF);
        g.renderItem(terminal, x, y);

        int left = screen.getGuiLeft();
        int top = screen.getGuiTop();
        if (!contains(first, event.getMouseX() - left, event.getMouseY() - top) || !screen.getMenu().getCarried().isEmpty()) return;
        g.pose().pushPose();
        g.pose().translate(-left, -top, 0);
        g.renderTooltip(mc.font, terminal, event.getMouseX(), event.getMouseY());
        g.pose().popPose();
    }
}
