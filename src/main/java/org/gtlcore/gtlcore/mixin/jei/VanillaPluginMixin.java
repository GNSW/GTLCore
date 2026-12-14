package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.jei.CraftingTagIndex;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.library.plugins.vanilla.VanillaPlugin;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = VanillaPlugin.class, remap = false)
public abstract class VanillaPluginMixin {

    @WrapMethod(method = "registerRecipes")
    private void gtlcore$indexCraftingTags(IRecipeRegistration registry, Operation<Void> original) {
        if (!C2Pack.ENABLED) {
            original.call(registry);
            return;
        }
        try (var ignored = new CraftingTagIndex()) {
            original.call(registry);
        }
    }
}
