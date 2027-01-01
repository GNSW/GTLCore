package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.config.ConfigHolder;

import net.minecraft.client.renderer.GameRenderer;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
public abstract class PauseOnLostFocusMixin {

    // Only override the automatic pause check. Leave the player's F3+P preference intact.
    @ModifyExpressionValue(method = "render", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;pauseOnLostFocus:Z"))
    private boolean gtlcore$shouldPauseOnLostFocus(boolean vanilla) {
        var config = ConfigHolder.INSTANCE;
        return vanilla && (config == null || !config.interaction.preventPauseOnLostFocus);
    }
}
