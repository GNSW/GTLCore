package org.gtlcore.gtlcore.mixin.gtm.computation;

import org.gtlcore.gtlcore.api.machine.computation.ComputationProgress;

import com.gregtechceu.gtceu.api.recipe.GTRecipe;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Research stations override setupRecipe instead of invoking the base implementation. */
@Mixin(targets = "com.gregtechceu.gtceu.common.machine.multiblock.electric.research.ResearchStationMachine$ResearchStationRecipeLogic")
public abstract class ResearchStationProgressMixin {

    // GTCEu 1.4.4 passes the lookup entry directly here. Only the working copy may be
    // overclocked. The original must remain untouched for lastOriginRecipe and other stations.
    @ModifyArg(method = "checkMatchedRecipeAvailable",
               at = @At(value = "INVOKE",
                        target = "Lcom/gregtechceu/gtceu/api/machine/feature/IRecipeLogicMachine;fullModifyRecipe(Lcom/gregtechceu/gtceu/api/recipe/GTRecipe;Lcom/gregtechceu/gtceu/api/recipe/logic/OCParams;Lcom/gregtechceu/gtceu/api/recipe/logic/OCResult;)Lcom/gregtechceu/gtceu/api/recipe/GTRecipe;"),
               index = 0,
               remap = false,
               require = 1)
    private GTRecipe gtlcore$copyResearchCandidate(GTRecipe original) {
        GTRecipe working = original.copy();
        working.data = original.data.copy();
        return working;
    }

    @Inject(method = "setupRecipe", at = @At("RETURN"), remap = false)
    private void gtlcore$newResearch(GTRecipe recipe, CallbackInfo ci) {
        ((ComputationProgress) this).gtlcore$resetComputation(recipe);
    }
}
