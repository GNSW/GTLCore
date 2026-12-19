package org.gtlcore.gtlcore.mixin.gtm.gui;

import org.gtlcore.gtlcore.integration.jei.DeferredRecipeLayout;
import org.gtlcore.gtlcore.integration.jei.RecipeWidgetMetadata;

import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.integration.GTRecipeWidget;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.library.gui.recipes.supplier.builder.IngredientSupplierBuilder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = GTRecipeWidget.class, remap = false)
public abstract class DeferredGTRecipeMixin implements DeferredRecipeLayout {

    @Shadow
    @Final
    private GTRecipe recipe;

    @Shadow
    private void setRecipeWidget() {
        throw new AssertionError();
    }

    @Shadow
    private void setTierToMin() {
        throw new AssertionError();
    }

    @Shadow
    private void initializeRecipeTextWidget() {
        throw new AssertionError();
    }

    @Shadow
    private void addButtons() {
        throw new AssertionError();
    }

    @Unique
    private boolean gtlcore$pending;

    // Keep GT's original widget, dimensions and recipe. Only postpone its child controls.
    @WrapOperation(method = "<init>",
                   at = @At(value = "INVOKE",
                            target = "Lcom/gregtechceu/gtceu/integration/GTRecipeWidget;setRecipeWidget()V"))
    private void gtlcore$startLayout(GTRecipeWidget widget, Operation<Void> call) {
        gtlcore$pending = RecipeWidgetMetadata.canIndex(recipe);
        if (!gtlcore$pending) call.call(widget);
    }

    @WrapOperation(method = "<init>",
                   at = {
                           @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/integration/GTRecipeWidget;setTierToMin()V"),
                           @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/integration/GTRecipeWidget;initializeRecipeTextWidget()V"),
                           @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/integration/GTRecipeWidget;addButtons()V")
                   },
                   require = 3)
    private void gtlcore$finishLayout(GTRecipeWidget widget, Operation<Void> call) {
        if (!gtlcore$pending) call.call(widget);
    }

    @Override
    public boolean gtlcore$indexOrBuild(IRecipeLayoutBuilder builder) {
        if (!gtlcore$pending) return false;
        if (builder instanceof IngredientSupplierBuilder &&
                RecipeWidgetMetadata.index((GTRecipeWidget) (Object) this, recipe, builder))
            return true;
        gtlcore$pending = false;
        setRecipeWidget();
        setTierToMin();
        initializeRecipeTextWidget();
        addButtons();
        return false;
    }
}
