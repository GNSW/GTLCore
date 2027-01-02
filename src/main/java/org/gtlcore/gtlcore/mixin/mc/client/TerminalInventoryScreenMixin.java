package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.client.terminal.TerminalInventoryOverlay;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractContainerScreen.class)
public abstract class TerminalInventoryScreenMixin {

    // Treat the extension as empty space inside the menu, including when ending a drag.
    @WrapOperation(method = { "mouseClicked", "mouseReleased" },
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;hasClickedOutside(DDIII)Z"))
    private boolean gtlcore$includeTerminal(AbstractContainerScreen<?> screen, double x, double y, int left, int top,
                                            int button, Operation<Boolean> original) {
        if (x < left && TerminalInventoryOverlay.contains(screen, x, y)) x = left;
        return original.call(screen, x, y, left, top, button);
    }
}
