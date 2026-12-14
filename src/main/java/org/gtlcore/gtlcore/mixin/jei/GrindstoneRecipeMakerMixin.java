package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.jei.IndexGrindstoneMenu;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import mezz.jei.library.plugins.vanilla.grindstone.GrindstoneRecipeMaker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(value = GrindstoneRecipeMaker.class, remap = false)
public abstract class GrindstoneRecipeMakerMixin {

    @WrapOperation(method = "getGrindstoneRecipes",
                   at = @At(value = "INVOKE",
                            target = "Lmezz/jei/library/plugins/vanilla/grindstone/GrindstoneHelper;getFakeGrindstoneMenu()Lnet/minecraft/world/inventory/GrindstoneMenu;"))
    private static GrindstoneMenu gtlcore$indexMenu(Operation<GrindstoneMenu> original) {
        var player = Minecraft.getInstance().player;
        return C2Pack.ENABLED && player != null ? new IndexGrindstoneMenu(player) : original.call();
    }

    // JEI visits every item for every enchantment. The first test concerns only
    // a fresh default stack. Keep JEI's enchantment-specific checks and copies.
    @ModifyExpressionValue(method = "getDisenchantRecipes",
                           at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;toList()Ljava/util/List;", ordinal = 1))
    private static List<Item> gtlcore$enchantableItems(List<Item> items) {
        if (!C2Pack.ENABLED) return items;
        return items.stream().filter(item -> new ItemStack(item).isEnchantable()).toList();
    }
}
