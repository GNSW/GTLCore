package org.gtlcore.gtlcore.mixin.gtm.api.recipe.ingredient;

import com.gregtechceu.gtceu.api.recipe.ingredient.IntCircuitIngredient;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Ported from GTLAdditions' IntCircuitIngredientAccessor (https://github.com/AaAdoniSsS/GTLAdditions).
 */
@Mixin(IntCircuitIngredient.class)
public interface IntCircuitIngredientAccessor {

    @Accessor(value = "configuration", remap = false)
    int gtlcore$getConfiguration();
}
