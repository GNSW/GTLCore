package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.jei.CraftingTagIndex;

import net.minecraft.world.item.crafting.Ingredient;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import mezz.jei.api.gui.builder.IIngredientAcceptor;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.library.gui.helpers.CraftingGridHelper;
import mezz.jei.library.gui.recipes.supplier.builder.IngredientSlotBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = CraftingGridHelper.class, remap = false)
public abstract class CraftingGridHelperMixin {

    @WrapOperation(method = "setIngredients",
                   at = @At(value = "INVOKE",
                            target = "Lmezz/jei/api/gui/builder/IRecipeSlotBuilder;addIngredients(Lnet/minecraft/world/item/crafting/Ingredient;)Lmezz/jei/api/gui/builder/IIngredientAcceptor;"))
    private IIngredientAcceptor<?> gtlcore$indexTag(IRecipeSlotBuilder slot, Ingredient ingredient, Operation<IIngredientAcceptor<?>> original) {
        var index = CraftingTagIndex.current();
        if (index != null && slot.getClass() == IngredientSlotBuilder.class && index.add((IngredientSlotBuilder) slot, ingredient)) return slot;
        return original.call(slot, ingredient);
    }
}
