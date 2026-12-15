package org.gtlcore.gtlcore.mixin.gtm.api.capability;

import com.gregtechceu.gtceu.api.capability.recipe.CWURecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.EURecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.RecipeCapability;
import com.gregtechceu.gtceu.api.recipe.chance.logic.ChanceLogic;
import com.gregtechceu.gtceu.api.recipe.content.Content;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.serialization.Codec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Mixin(value = RecipeCapability.class, remap = false)
public abstract class RecipeCapabilityMixin {

    @Unique
    private static final Map<RecipeCapability<?>, Map.Entry<Integer, Codec<List<Content>>>> gtlcore$codecs = new ConcurrentHashMap<>();

    // GT rebuilds the entire six-field record codec for every capability of every recipe.
    // Only cache GT's fixed serializers. Their optional chance fields capture the configured default.
    @WrapMethod(method = "contentCodec")
    private static Codec<List<Content>> gtlcore$reuseCodec(RecipeCapability<?> capability,
                                                           Operation<Codec<List<Content>>> original) {
        var type = capability.getClass();
        if (type != ItemRecipeCapability.class && type != FluidRecipeCapability.class &&
                type != EURecipeCapability.class && type != CWURecipeCapability.class) {
            return original.call(capability);
        }
        int chance = ChanceLogic.getMaxChancedValue();
        var cached = gtlcore$codecs.get(capability);
        if (cached != null && cached.getKey() == chance) return cached.getValue();
        var codec = original.call(capability);
        gtlcore$codecs.put(capability, Map.entry(chance, codec));
        return codec;
    }
}
