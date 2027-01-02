package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.common.item.GtlTerminalHotbar;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
public abstract class TerminalPlayerMixin {

    @Shadow
    public abstract Inventory getInventory();

    @Inject(method = "setItemSlot", at = @At("HEAD"), cancellable = true)
    private void gtlcore$protectTerminalSlot(EquipmentSlot slot, ItemStack stack, CallbackInfo ci) {
        if (slot == EquipmentSlot.MAINHAND && GtlTerminalHotbar.of(getInventory()).gtlcore$isTerminalSelected()) {
            ci.cancel();
        }
    }
}
