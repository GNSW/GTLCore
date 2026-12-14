package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.client.ae2.JeiTerminalSearchTarget;
import org.gtlcore.gtlcore.integration.jei.TerminalSearchDragHandler;

import net.minecraft.client.gui.screens.Screen;

import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.library.gui.helpers.ScreenHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(value = ScreenHelper.class, remap = false)
public abstract class ChamberGhostTargetsMixin {

    // JEI caches handlers by class. Attach the current screen's search fields only after that lookup.
    @Inject(method = "getGhostIngredientHandlers", at = @At("RETURN"), cancellable = true)
    private void gtlcore$terminalTargets(Screen screen,
                                         CallbackInfoReturnable<List<IGhostIngredientHandler<Screen>>> cir) {
        if (screen instanceof JeiTerminalSearchTarget terminal) {
            cir.setReturnValue(TerminalSearchDragHandler.handlers(terminal, cir.getReturnValue()));
        }
    }
}
