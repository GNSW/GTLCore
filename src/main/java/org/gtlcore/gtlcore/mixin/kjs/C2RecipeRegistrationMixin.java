package org.gtlcore.gtlcore.mixin.kjs;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes;

import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.integration.kjs.GregTechKubeJSPlugin;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.latvian.mods.kubejs.recipe.RecipesEventJS;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

@Pseudo
@Mixin(value = GregTechKubeJSPlugin.class, remap = false)
public abstract class C2RecipeRegistrationMixin {

    // Publish the native recipes before GTCEu rebuilds its lookup and proxy indexes.
    @Inject(method = "injectRuntimeRecipes", at = @At("HEAD"))
    private void gtlcore$publishRecipes(RecipesEventJS event, RecipeManager manager,
                                         Map<ResourceLocation, Recipe<?>> recipes, CallbackInfo ci) {
        if (C2Pack.ENABLED) C2Recipes.addTo(recipes);
    }

    // This loop runs after GT has merged the added recipes. Keep its identity comparison,
    // values() encounter order, conversion of proxy recipes and sequential lookup updates.
    @WrapOperation(method = "injectRuntimeRecipes", at = @At(value = "INVOKE", target = "Ljava/util/Map;values()Ljava/util/Collection;"))
    private Collection<Recipe<?>> gtlcore$byType(Map<?, Recipe<?>> recipes, Operation<Collection<Recipe<?>>> values,
                                                 @Local GTRecipeType type,
                                                 @Share("byType") LocalRef<Map<RecipeType<?>, List<Recipe<?>>>> local) {
        if (!C2Pack.ENABLED) return values.call(recipes);
        var groups = local.get();
        if (groups == null) {
            groups = new IdentityHashMap<>();
            for (Recipe<?> recipe : values.call(recipes)) {
                if (recipe.getType() instanceof GTRecipeType gt) {
                    groups.computeIfAbsent(gt, ignored -> new ArrayList<>()).add(recipe);
                }
            }
            local.set(groups);
        }
        return groups.getOrDefault(type, List.of());
    }
}
