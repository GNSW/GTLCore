package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.integration.kjs.events.C2ClientEvents;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Fire after vanilla sends the attack or use, excluding the continuous held-key paths. */
@Mixin(Minecraft.class)
public abstract class C2FirstClickMixin {

    @Inject(method = "startAttack",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/client/player/LocalPlayer;swing(Lnet/minecraft/world/InteractionHand;)V",
                     shift = At.Shift.AFTER))
    private void gtlcore$firstAttack(CallbackInfoReturnable<Boolean> cir) {
        C2ClientEvents.firstAttack();
    }

    @Inject(method = "handleKeybinds",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/client/Minecraft;startUseItem()V",
                     ordinal = 0,
                     shift = At.Shift.AFTER))
    private void gtlcore$firstUse(CallbackInfo ci) {
        C2ClientEvents.firstUse();
    }
}
