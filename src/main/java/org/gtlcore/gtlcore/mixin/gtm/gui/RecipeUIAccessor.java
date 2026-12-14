package org.gtlcore.gtlcore.mixin.gtm.gui;

import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.ui.GTRecipeTypeUI;

import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.function.BiConsumer;

@Mixin(value = GTRecipeTypeUI.class, remap = false)
public interface RecipeUIAccessor {

    @Accessor("uiBuilder")
    BiConsumer<GTRecipe, WidgetGroup> gtlcore$getUiBuilder();
}
