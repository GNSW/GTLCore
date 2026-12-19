package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.jei.CraftingTagIndex;

import net.minecraft.world.item.crafting.Ingredient;

import mezz.jei.library.plugins.vanilla.crafting.CategoryRecipeValidator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(value = CategoryRecipeValidator.class, remap = false)
public abstract class CategoryRecipeValidatorMixin {

    // JEI counts even empty slots and rejects null arrays. Vanilla getItems always
    // returns an array. Leave validation of any custom ingredient entirely to JEI.
    @Inject(method = "getInputCount", at = @At("HEAD"), cancellable = true)
    private static void gtlcore$countPlainInputs(List<Ingredient> inputs, CallbackInfoReturnable<Integer> cir) {
        if (CraftingTagIndex.current() == null) return;
        for (Ingredient input : inputs) {
            if (input == null || input.getClass() != Ingredient.class) return;
        }
        cir.setReturnValue(inputs.size());
    }
}
