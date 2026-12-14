package org.gtlcore.gtlcore.mixin.kjs;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2OriginalRecipes;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;

import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.latvian.mods.kubejs.recipe.RecipesEventJS;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ForkJoinPool;

@Pseudo
@Mixin(value = RecipesEventJS.class, remap = false)
public abstract class C2OriginalRecipesMixin {

    @Shadow
    @Final
    private static ForkJoinPool PARALLEL_THREAD_POOL;

    // KubeJS has already installed the world's TagContext at this point.
    @WrapOperation(method = "post", at = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;", ordinal = 0))
    private Set<Map.Entry<ResourceLocation, JsonElement>> gtlcore$splitRecipes(Map<ResourceLocation, JsonElement> source,
                                                                               Operation<Set<Map.Entry<ResourceLocation, JsonElement>>> entries,
                                                                               @Share("batch") LocalRef<C2OriginalRecipes> batch) {
        if (!C2Pack.ENABLED || !C2OriginalRecipes.nativeEditsOnly()) return entries.call(source);
        var originals = new C2OriginalRecipes(source, PARALLEL_THREAD_POOL);
        batch.set(originals);
        return originals.editableEntries();
    }

    // Merge alongside the originals, before added recipes, plugin callbacks and index creation.
    @WrapOperation(method = "post", at = @At(value = "INVOKE", target = "Ljava/util/HashMap;putAll(Ljava/util/Map;)V", ordinal = 0))
    private void gtlcore$mergeRecipes(HashMap<ResourceLocation, Recipe<?>> target, Map<?, ?> originals, Operation<Void> put,
                                      @Share("batch") LocalRef<C2OriginalRecipes> batch) {
        if (batch.get() != null) batch.get().publish(target);
        put.call(target, originals);
    }
}
