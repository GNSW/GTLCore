package org.gtlcore.gtlcore.mixin.gtm.api.recipe.ingredient;

import com.gregtechceu.gtceu.api.recipe.ingredient.IntCircuitIngredient;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Ported from GTLAdditions' IntCircuitIngredientMixin (https://github.com/AaAdoniSsS/GTLAdditions).
 */
@Mixin(IntCircuitIngredient.class)
public abstract class IntCircuitIngredientMixin {

    /**
     * @author fatfish
     * @reason Reuse the circuit ingredient instead of allocating an equivalent copy.
     */
    @Overwrite(remap = false)
    public IntCircuitIngredient copy() {
        return (IntCircuitIngredient) (Object) this;
    }
}
