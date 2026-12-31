package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.common.item.GtlTerminalHotbar;

import net.minecraft.client.player.LocalPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LocalPlayer.class)
public abstract class TerminalLocalPlayerMixin {

    @Inject(method = "drop", at = @At("HEAD"), cancellable = true)
    private void gtlcore$keepTerminalInHand(boolean entireStack, CallbackInfoReturnable<Boolean> cir) {
        if (GtlTerminalHotbar.of(((LocalPlayer) (Object) this).getInventory()).gtlcore$isTerminalSelected()) {
            cir.setReturnValue(false);
        }
    }
}
