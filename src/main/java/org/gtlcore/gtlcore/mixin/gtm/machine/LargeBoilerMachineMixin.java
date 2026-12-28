package org.gtlcore.gtlcore.mixin.gtm.machine;

import org.gtlcore.gtlcore.api.machine.ILargeBoilerThrottle;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.content.ContentModifier;
import com.gregtechceu.gtceu.api.recipe.logic.OCParams;
import com.gregtechceu.gtceu.api.recipe.logic.OCResult;
import com.gregtechceu.gtceu.common.machine.multiblock.steam.LargeBoilerMachine;

import com.lowdragmc.lowdraglib.syncdata.annotation.Persisted;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LargeBoilerMachine.class)
public abstract class LargeBoilerMachineMixin implements ILargeBoilerThrottle {

    // Effective throttle stays fixed for the current recipe; changing the throttle only affects the next recipe.
    @Unique
    @Persisted
    private int gtlcore$activeThrottle;

    @Override
    public void gtlcore$latchActiveThrottle() {
        gtlcore$activeThrottle = ((LargeBoilerMachine) (Object) this).getThrottle();
    }

    @ModifyExpressionValue(method = "updateCurrentTemperature",
                           at = @At(value = "FIELD",
                                    target = "Lcom/gregtechceu/gtceu/common/machine/multiblock/steam/LargeBoilerMachine;throttle:I"),
                           remap = false)
    private int gtlcore$useLatchedThrottle(int throttle) {
        LargeBoilerMachine self = (LargeBoilerMachine) (Object) this;
        if (!self.getRecipeLogic().isActive()) {
            return throttle;
        }
        // A save written before this field existed reads 0; latch now so an in-progress recipe cannot change output.
        if (gtlcore$activeThrottle <= 0) {
            gtlcore$activeThrottle = throttle;
        }
        return gtlcore$activeThrottle;
    }

    @Inject(method = "recipeModifier", at = @At("HEAD"), remap = false, cancellable = true)
    private static void recipeModifier(MetaMachine machine, GTRecipe recipe, OCParams params, OCResult result, CallbackInfoReturnable<GTRecipe> cir) {
        if (machine instanceof LargeBoilerMachine largeBoilerMachine) {
            ((ILargeBoilerThrottle) largeBoilerMachine).gtlcore$latchActiveThrottle();
            GTRecipe recipe1 = recipe.copy();
            double duration = recipe.duration * 6400D / largeBoilerMachine.maxTemperature;
            if (duration < 1) {
                recipe1 = recipe.copy(ContentModifier.multiplier(1 / duration), false);
                recipe1.duration = 1;
            } else {
                recipe1.duration = (int) duration;
            }
            if (largeBoilerMachine.getThrottle() < 100) {
                recipe1.duration = recipe1.duration * 100 / largeBoilerMachine.getThrottle();
                cir.setReturnValue(recipe1);
            }
            cir.setReturnValue(recipe1);
        }
    }
}
