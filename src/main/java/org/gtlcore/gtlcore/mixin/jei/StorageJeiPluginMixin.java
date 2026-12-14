package org.gtlcore.gtlcore.mixin.jei;

import net.minecraft.world.item.crafting.CraftingRecipe;
import net.p3pp3rf1y.sophisticatedstorage.crafting.ShulkerBoxFromVanillaShapelessRecipe;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;

@Pseudo
@Mixin(targets = "net.p3pp3rf1y.sophisticatedstorage.compat.recipeviewers.jei.StorageJeiPlugin", remap = false)
public abstract class StorageJeiPluginMixin {

    // The special wrapper transfers box contents during crafting. JEI's vanilla
    // extension only accepts its ordinary shapeless delegate. Keep the shared
    // viewer catalog and the recipe manager untouched.
    @ModifyExpressionValue(method = "registerRecipes",
                           at = @At(value = "INVOKE",
                                    target = "Lnet/p3pp3rf1y/sophisticatedcore/compat/recipeviewers/common/IRecipeViewerDisplayCatalog;getCraftingRecipes()Ljava/util/List;"),
                           require = 0)
    private List<CraftingRecipe> gtlcore$displayShulkerConversions(List<CraftingRecipe> recipes) {
        List<CraftingRecipe> display = null;
        for (int i = 0; i < recipes.size(); i++) {
            if (recipes.get(i) instanceof ShulkerBoxFromVanillaShapelessRecipe box) {
                if (display == null) display = new ArrayList<>(recipes);
                display.set(i, box.getCompose());
            }
        }
        return display == null ? recipes : display;
    }
}
