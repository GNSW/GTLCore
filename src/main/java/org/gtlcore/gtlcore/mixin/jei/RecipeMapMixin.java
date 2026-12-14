package org.gtlcore.gtlcore.mixin.jei;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.library.ingredients.itemStacks.TypedItemStack;
import mezz.jei.library.ingredients.subtypes.SubtypeInterpreters;
import mezz.jei.library.ingredients.subtypes.SubtypeManager;
import mezz.jei.library.plugins.vanilla.ingredients.ItemStackHelper;
import mezz.jei.library.recipes.collect.RecipeMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

@Mixin(value = RecipeMap.class, remap = false)
public abstract class RecipeMapMixin {

    @Shadow
    @Final
    private IIngredientManager ingredientManager;

    // Keep a live view tied to this recipe map. JEI's vanilla contains() uses
    // the base Item as key. The typed stack already has it without creating NBT.
    @Unique
    private Set<?> gtlcore$subtypes;

    @Inject(method = "getIngredientUid", at = @At("HEAD"), cancellable = true)
    private void gtlcore$plainItemKey(ITypedIngredient<?> typed, CallbackInfoReturnable<Object> cir) {
        if (!(typed instanceof TypedItemStack stack)) return;
        if (gtlcore$subtypes == null) {
            var helper = ingredientManager.getIngredientHelper(VanillaTypes.ITEM_STACK);
            if (helper.getClass() != ItemStackHelper.class) return;
            var manager = ((ItemStackHelperAccessor) helper).gtlcore$subtypeManager();
            if (manager.getClass() != SubtypeManager.class) return;
            var interpreters = ((SubtypeManagerAccessor) manager).gtlcore$interpreters();
            if (interpreters.getClass() != SubtypeInterpreters.class) return;
            gtlcore$subtypes = ((SubtypeInterpretersAccessor) interpreters).gtlcore$map().keySet();
        }
        var item = stack.getBaseIngredient(VanillaTypes.ITEM_STACK);
        if (!gtlcore$subtypes.contains(item)) cir.setReturnValue(item);
    }
}
