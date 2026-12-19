package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import net.minecraft.nbt.CompoundTag;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import mezz.jei.library.ingredients.itemStacks.TypedItemStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = TypedItemStack.class, remap = false)
public abstract class TypedItemStackMixin {

    // In JEI 15.49 both NormalizedTypedItemStack and FullTypedItemStack copy
    // their tag on construction. Pass the source straight to those constructors.
    // Leave their private snapshot and the copy on ItemStack creation intact.
    @WrapOperation(method = { "create", "normalize" },
                   at = @At(value = "INVOKE",
                            target = "Lmezz/jei/library/ingredients/itemStacks/TypedItemStack;copyTag(Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/nbt/CompoundTag;"),
                   require = 0)
    private static @Nullable CompoundTag gtlcore$copyAtConstruction(@Nullable CompoundTag source, Operation<CompoundTag> copy) {
        return C2Pack.ENABLED ? source : copy.call(source);
    }
}
