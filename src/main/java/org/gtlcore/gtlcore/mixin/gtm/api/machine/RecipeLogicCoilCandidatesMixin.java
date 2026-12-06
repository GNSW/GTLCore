package org.gtlcore.gtlcore.mixin.gtm.api.machine;

import org.gtlcore.gtlcore.api.machine.trait.IRecipeStatus;
import org.gtlcore.gtlcore.api.recipe.CoilRecipeCandidates;

import com.gregtechceu.gtceu.api.capability.recipe.IRecipeCapabilityHolder;
import com.gregtechceu.gtceu.api.machine.multiblock.CoilWorkableElectricMultiblockMachine;
import com.gregtechceu.gtceu.api.machine.trait.RecipeLogic;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Iterator;
import java.util.function.Predicate;

/**
 * 普通炉（线圈多方块机器）拿到首选配方后不立即收手：炉温条件不满足时会继续查找同一输入组的其他候选配方。
 * <p>
 * 优先级低于 {@link RecipeLogicMixin}，保证注入时 {@code gtlcore$searchRecipe} 已经合并进目标类。
 */
@Mixin(value = RecipeLogic.class, priority = 900, remap = false)
public abstract class RecipeLogicCoilCandidatesMixin {

    @Inject(
            method = "gtlcore$searchRecipe",
            cancellable = true,
            at = @At("RETURN"),
            slice = @Slice(
                           from = @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/api/recipe/lookup/RecipeIterator;reset()V"),
                           to = @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/api/recipe/GTRecipeType;getCustomRecipeLogicRunners()Ljava/util/List;")))
    private void gtlcore$retryCoilRecipe(IRecipeCapabilityHolder holder, Predicate<GTRecipe> canHandle,
                                         CallbackInfoReturnable<Iterator<GTRecipe>> cir) {
        if (holder instanceof CoilWorkableElectricMultiblockMachine furnace && this instanceof IRecipeStatus status) {
            cir.setReturnValue(new CoilRecipeCandidates(furnace, status, canHandle, cir.getReturnValue().next()));
        }
    }
}
