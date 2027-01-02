package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.item.GtlTerminalHotbar;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Inventory.class)
public abstract class TerminalInventoryMixin implements GtlTerminalHotbar {

    @Unique
    private boolean gtlcore$terminalSelected;
    @Unique
    private ItemStack gtlcore$terminalStack = ItemStack.EMPTY;

    @Override
    public final boolean gtlcore$isTerminalSelected() {
        return gtlcore$terminalSelected;
    }

    @Override
    public final void gtlcore$setTerminalSelected(boolean selected) {
        gtlcore$terminalSelected = selected;
    }

    @Override
    public final ItemStack gtlcore$getTerminalStack() {
        if (gtlcore$terminalStack.isEmpty()) {
            gtlcore$terminalStack = new ItemStack(GTLItems.GTL_TERMINAL.get());
        }
        return gtlcore$terminalStack;
    }

    @Inject(method = "getSelected", at = @At("HEAD"), cancellable = true)
    private void gtlcore$getBoundTerminal(CallbackInfoReturnable<ItemStack> cir) {
        if (gtlcore$terminalSelected) cir.setReturnValue(gtlcore$getTerminalStack());
    }

    @Inject(method = "removeFromSelected", at = @At("HEAD"), cancellable = true)
    private void gtlcore$keepBoundTerminal(boolean entireStack, CallbackInfoReturnable<ItemStack> cir) {
        if (gtlcore$terminalSelected) cir.setReturnValue(ItemStack.EMPTY);
    }
}
