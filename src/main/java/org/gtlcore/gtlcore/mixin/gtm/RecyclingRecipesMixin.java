package org.gtlcore.gtlcore.mixin.gtm;

import com.gregtechceu.gtceu.api.data.chemical.material.stack.MaterialStack;
import com.gregtechceu.gtceu.data.recipe.misc.RecyclingRecipes;

import net.minecraft.world.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.Comparator;
import java.util.Map.Entry;

@Mixin(value = RecyclingRecipes.class, remap = false)
public abstract class RecyclingRecipesMixin {

    // Both regular and ash outputs come from a HashMap. Break amount ties before the slot limit
    // so JVM identity hashes cannot change which materials contribute to the recipe duration.
    @ModifyArg(method = "finalizeOutputs",
               at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;sorted(Ljava/util/Comparator;)Ljava/util/stream/Stream;"),
               index = 0,
               require = 2)
    private static Comparator<Entry<MaterialStack, ItemStack>> gtlcore$stableOutputOrder(
                                                                                         Comparator<Entry<MaterialStack, ItemStack>> original) {
        return original.thenComparing(entry -> entry.getKey().material().getResourceLocation());
    }
}
