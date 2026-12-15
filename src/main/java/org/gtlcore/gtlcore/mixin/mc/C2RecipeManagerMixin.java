package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2OriginalRecipes;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Map;
import java.util.Set;

@Mixin(RecipeManager.class)
public abstract class C2RecipeManagerMixin {

    // KubeJS cancels apply at HEAD when there are recipe scripts. In that case only
    // the script bridge runs. A normal load never creates a synthetic recipe listener.
    @WrapOperation(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
                   at = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;", ordinal = 0))
    private Set<Map.Entry<ResourceLocation, JsonElement>> gtlcore$prepare(Map<ResourceLocation, JsonElement> source,
                                                                          Operation<Set<Map.Entry<ResourceLocation, JsonElement>>> entries,
                                                                          @Share("batch") LocalRef<C2OriginalRecipes> batch) {
        if (!C2Pack.ENABLED) return entries.call(source);
        var originals = new C2OriginalRecipes(source, ((RecipeGsonAccessor) this).gtlcore$conditions());
        batch.set(originals);
        return originals.ordinaryEntries();
    }

    @ModifyExpressionValue(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
                           at = @At(value = "INVOKE",
                                    remap = false,
                                    target = "Lnet/minecraft/world/item/crafting/RecipeManager;fromJson(Lnet/minecraft/resources/ResourceLocation;Lcom/google/gson/JsonObject;Lnet/minecraftforge/common/crafting/conditions/ICondition$IContext;)Lnet/minecraft/world/item/crafting/Recipe;"))
    private Recipe<?> gtlcore$applyPackEdits(Recipe<?> recipe, @Share("batch") LocalRef<C2OriginalRecipes> batch) {
        if (batch.get() == null || recipe == null) return recipe;
        if (batch.get().replacesOriginal(recipe)) return null;
        C2Recipes.adjustLaserRecipe(recipe);
        return recipe;
    }

    // Complete both immutable indexes before GT's normal lookup and proxy registration.
    @WrapOperation(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
                   at = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;", ordinal = 1))
    private Set<?> gtlcore$publish(Map<RecipeType<?>, ImmutableMap.Builder<ResourceLocation, Recipe<?>>> byType,
                                   Operation<Set<?>> entries, @Local ImmutableMap.Builder<ResourceLocation, Recipe<?>> byId,
                                   @Share("batch") LocalRef<C2OriginalRecipes> batch) {
        if (batch.get() != null) batch.get().publish(byType, byId);
        return entries.call(byType);
    }
}
