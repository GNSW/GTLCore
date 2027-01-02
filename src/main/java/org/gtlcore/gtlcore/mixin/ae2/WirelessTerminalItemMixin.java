package org.gtlcore.gtlcore.mixin.ae2;

import org.gtlcore.gtlcore.integration.ae2.TerminalAeLinks;

import net.minecraft.core.GlobalPos;
import net.minecraft.world.item.ItemStack;

import appeng.items.tools.powered.WirelessTerminalItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = WirelessTerminalItem.class, remap = false)
public abstract class WirelessTerminalItemMixin {

    // Keep AE2's normal grid lookup, range checks, power use and menu host.
    @Inject(method = "getLinkedPosition", at = @At("HEAD"), cancellable = true)
    private void gtlcore$sharedAccessPoint(ItemStack stack, CallbackInfoReturnable<GlobalPos> cir) {
        GlobalPos point = TerminalAeLinks.override(stack);
        if (point != null) cir.setReturnValue(point);
    }
}
