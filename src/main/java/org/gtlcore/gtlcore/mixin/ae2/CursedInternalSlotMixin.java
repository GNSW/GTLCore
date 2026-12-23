package org.gtlcore.gtlcore.mixin.ae2;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.ae2.storage.FastInfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.InfinityCellDataStorage;
import org.gtlcore.gtlcore.integration.ae2.storage.InfinityCellInventory;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

import java.util.UUID;

@Mixin(AbstractContainerMenu.class)
public abstract class CursedInternalSlotMixin {

    @ModifyExpressionValue(method = "doClick",
                           at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;copyWithCount(I)Lnet/minecraft/world/item/ItemStack;"),
                           slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;hasItem()Z", ordinal = 1)))
    private ItemStack gtlcore$cloneDisk(ItemStack copy, int slotIndex, int button, ClickType actionType, Player player) {
        if (actionType != ClickType.CLONE || player.level().isClientSide()) return copy;
        boolean fast = FastInfinityCellInventory.hasDiskUUID(copy);
        if (!fast && !InfinityCellInventory.hasDiskUUID(copy)) return copy;

        var tag = copy.getOrCreateTag();
        InfinityCellDataStorage storage = GTLCore.STORAGE_INSTANCE.getOrCreateDisk(tag.getUUID("diskuuid"), fast);
        UUID id = UUID.randomUUID();
        GTLCore.STORAGE_INSTANCE.updateDisk(id, storage.copy());
        tag.putUUID("diskuuid", id);
        tag.putDouble("count", storage.totalAmount);
        return copy;
    }
}
