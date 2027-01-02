package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.client.terminal.GtlTerminalHotbarClient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.phys.HitResult;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class TerminalHotbarInputMixin {

    @Shadow
    public LocalPlayer player;
    @Shadow
    public HitResult hitResult;

    @WrapOperation(method = "handleKeybinds",
                   at = @At(value = "FIELD",
                            target = "Lnet/minecraft/world/entity/player/Inventory;selected:I",
                            opcode = Opcodes.PUTFIELD))
    private void gtlcore$selectNormalSlot(Inventory inventory, int slot, Operation<Void> original) {
        GtlTerminalHotbarClient.select(player, false);
        original.call(inventory, slot);
    }

    @Inject(method = "pickBlock", at = @At("HEAD"))
    private void gtlcore$selectNormalSlotForPickBlock(CallbackInfo ci) {
        if (player != null && hitResult != null && hitResult.getType() != HitResult.Type.MISS) {
            GtlTerminalHotbarClient.select(player, false);
        }
    }
}
