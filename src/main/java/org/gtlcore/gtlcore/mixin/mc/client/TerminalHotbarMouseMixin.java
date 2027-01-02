package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.client.terminal.GtlTerminalHotbarClient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.world.entity.player.Inventory;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MouseHandler.class)
public abstract class TerminalHotbarMouseMixin {

    @WrapOperation(method = "onScroll",
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/world/entity/player/Inventory;swapPaint(D)V"))
    private void gtlcore$scrollThroughTerminal(Inventory inventory, double direction, Operation<Void> original) {
        if (!GtlTerminalHotbarClient.scroll(Minecraft.getInstance(), direction)) original.call(inventory, direction);
    }
}
