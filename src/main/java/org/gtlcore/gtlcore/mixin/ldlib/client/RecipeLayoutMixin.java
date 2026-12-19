package org.gtlcore.gtlcore.mixin.ldlib.client;

import org.gtlcore.gtlcore.integration.jei.DeferredRecipeLayout;

import com.gregtechceu.gtceu.integration.jei.recipe.GTRecipeWrapper;

import com.lowdragmc.lowdraglib.jei.ModularUIRecipeCategory;
import com.lowdragmc.lowdraglib.jei.ModularWrapper;

import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.recipe.IFocusGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ModularUIRecipeCategory.class, remap = false)
public abstract class RecipeLayoutMixin {

    @Inject(method = "setRecipe(Lmezz/jei/api/gui/builder/IRecipeLayoutBuilder;Lcom/lowdragmc/lowdraglib/jei/ModularWrapper;Lmezz/jei/api/recipe/IFocusGroup;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void gtlcore$indexGTRecipe(IRecipeLayoutBuilder builder, ModularWrapper<?> wrapper,
                                       IFocusGroup focuses, CallbackInfo ci) {
        if (wrapper instanceof GTRecipeWrapper && wrapper.getWidget() instanceof DeferredRecipeLayout layout &&
                layout.gtlcore$indexOrBuild(builder))
            ci.cancel();
    }
}
