package org.gtlcore.gtlcore.mixin.kjs;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes;
import org.gtlcore.gtlcore.mixin.mc.RecipeGsonAccessor;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;

import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.latvian.mods.kubejs.recipe.RecipesEventJS;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Set;

@Pseudo
@Mixin(value = RecipesEventJS.class, remap = false)
public abstract class C2OriginalRecipesMixin {

    // Real recipe patches must see C2 recipes as originals, including generated GT dependencies.
    @Inject(method = "post", at = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;", ordinal = 0))
    private void gtlcore$beforeScripts(RecipeManager manager, Map<ResourceLocation, JsonElement> recipes, CallbackInfo ci,
                                       @Share("additions") LocalRef<Set<ResourceLocation>> additions) {
        if (C2Pack.ENABLED) additions.set(C2Recipes.apply(recipes, ((RecipeGsonAccessor) manager).gtlcore$conditions()));
    }

    @Inject(method = "post", at = @At(value = "FIELD",
                                      target = "Ldev/latvian/mods/kubejs/bindings/event/ServerEvents;RECIPES:Ldev/latvian/mods/kubejs/event/EventHandler;"))
    private void gtlcore$beforeEdits(CallbackInfo ci, @Share("additions") LocalRef<Set<ResourceLocation>> additions) {
        var added = additions.get();
        if (added == null) return;
        ((RecipesEventJS) (Object) this).originalRecipes.forEach((id, recipe) -> {
            if (C2Recipes.excluded(recipe.getType()) && !added.contains(id)) recipe.remove();
            else if ("laserio".equals(id.getNamespace())) C2Recipes.adjustLaserRecipe(recipe.getOriginalRecipe());
        });
    }
}
