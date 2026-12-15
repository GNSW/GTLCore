package org.gtlcore.gtlcore.mixin.gtm.gui;

import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;

import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import com.mojang.datafixers.util.Either;
import com.mojang.datafixers.util.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

@Mixin(value = ItemRecipeCapability.class, remap = false)
public interface RecipeItemMapper {

    @Invoker("mapItem")
    static Either<List<Pair<TagKey<Item>, Integer>>, List<ItemStack>> gtlcore$mapItem(Ingredient ingredient) {
        throw new AssertionError();
    }
}
