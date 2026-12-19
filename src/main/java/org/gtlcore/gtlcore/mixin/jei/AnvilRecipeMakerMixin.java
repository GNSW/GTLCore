package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.jei.IndexAnvilMenu;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.AnvilMenu;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import mezz.jei.library.plugins.vanilla.anvil.AnvilRecipeMaker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = AnvilRecipeMaker.class, remap = false)
public abstract class AnvilRecipeMakerMixin {

    @WrapOperation(method = "getAnvilRecipes",
                   at = @At(value = "INVOKE",
                            target = "Lmezz/jei/library/plugins/vanilla/anvil/AnvilHelper;getFakeAnvilMenu()Lnet/minecraft/world/inventory/AnvilMenu;"))
    private static AnvilMenu gtlcore$indexMenu(Operation<AnvilMenu> original) {
        var player = Minecraft.getInstance().player;
        return C2Pack.ENABLED && player != null ? new IndexAnvilMenu(player) : original.call();
    }
}
