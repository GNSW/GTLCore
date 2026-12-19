package org.gtlcore.gtlcore.mixin.gtm.computation;

import org.gtlcore.gtlcore.api.machine.computation.ComputationNetwork;
import org.gtlcore.gtlcore.api.machine.computation.WirelessComputationBinding;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.common.data.GTItems;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import com.hepdd.gtmthings.common.block.machine.multiblock.part.computation.WirelessOpticalComputationHatchMachine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(WirelessOpticalComputationHatchMachine.class)
public abstract class WirelessComputationBindingMixin {

    @Inject(method = { "setTransmitterPos", "setReceiverPos" }, at = @At("RETURN"), remap = false)
    private void gtlcore$bindingChanged(CallbackInfo ci) {
        ComputationNetwork.invalidate();
    }

    @Inject(method = "onUse", at = @At("RETURN"), remap = false)
    private void gtlcore$bindingUsed(CallbackInfoReturnable<InteractionResult> cir) {
        if (cir.getReturnValue() == InteractionResult.SUCCESS) ComputationNetwork.invalidate();
    }

    @Inject(method = "isbinded", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$isBound(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(WirelessComputationBinding.boundPartnerPos((WirelessOpticalComputationHatchMachine) (Object) this) != null);
    }

    @Inject(method = "getBindPos", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$boundPos(CallbackInfoReturnable<String> cir) {
        BlockPos partnerPos = WirelessComputationBinding.boundPartnerPos((WirelessOpticalComputationHatchMachine) (Object) this);
        cir.setReturnValue(partnerPos == null ? "" : partnerPos.toShortString());
    }

    @Inject(method = "onUse", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$bindOnUse(BlockState state, Level world, BlockPos pos, Player player, InteractionHand hand,
                                   BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        var self = (WirelessOpticalComputationHatchMachine) (Object) this;
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty() || !stack.is(GTItems.TOOL_DATA_STICK.asItem())) return;
        CompoundTag tag = stack.getTag();
        if (self.isTransmitter()) {
            if (tag != null) {
                tag.put("transmitterPos", gtlcore$createPos(pos));
                var bindPos = (CompoundTag) tag.get("receiverPos");
                if (bindPos != null) {
                    BlockPos receiverPos = gtlcore$getPos(bindPos);
                    if (MetaMachine.getMachine(world, receiverPos) instanceof WirelessOpticalComputationHatchMachine receiver && !receiver.isTransmitter()) {
                        gtlcore$bind(self, receiver);
                        tag.remove("transmitterPos");
                        tag.remove("receiverPos");
                        if (world.isClientSide()) {
                            player.sendSystemMessage(Component.translatable("gtmthings.machine.wireless_computation_hatch.binded"));
                        }
                    }
                } else if (world.isClientSide()) {
                    player.sendSystemMessage(Component.translatable("gtmthings.machine.wireless_computation_transmitter_hatch.tobind"));
                }
                stack.setTag(tag);
            } else {
                tag = new CompoundTag();
                tag.put("transmitterPos", gtlcore$createPos(pos));
                stack.setTag(tag);
                if (world.isClientSide()) {
                    player.sendSystemMessage(Component.translatable("gtmthings.machine.wireless_computation_transmitter_hatch.tobind"));
                }
            }
            cir.setReturnValue(InteractionResult.SUCCESS);
            return;
        }
        if (tag != null) {
            tag.put("receiverPos", gtlcore$createPos(pos));
            var bindPos = (CompoundTag) tag.get("transmitterPos");
            if (bindPos != null) {
                BlockPos transmitterPos = gtlcore$getPos(bindPos);
                if (MetaMachine.getMachine(world, transmitterPos) instanceof WirelessOpticalComputationHatchMachine transmitter && transmitter.isTransmitter()) {
                    gtlcore$bind(transmitter, self);
                    tag.remove("transmitterPos");
                    tag.remove("receiverPos");
                    if (world.isClientSide()) {
                        player.sendSystemMessage(Component.translatable("gtmthings.machine.wireless_computation_hatch.binded"));
                    }
                }
            } else if (world.isClientSide()) {
                player.sendSystemMessage(Component.translatable("gtmthings.machine.wireless_computation_receiver_hatch.tobind"));
            }
            stack.setTag(tag);
        } else {
            tag = new CompoundTag();
            tag.put("receiverPos", gtlcore$createPos(pos));
            stack.setTag(tag);
            if (world.isClientSide()) {
                player.sendSystemMessage(Component.translatable("gtmthings.machine.wireless_computation_receiver_hatch.tobind"));
            }
        }
        cir.setReturnValue(InteractionResult.SUCCESS);
    }

    private static void gtlcore$bind(WirelessOpticalComputationHatchMachine transmitter, WirelessOpticalComputationHatchMachine receiver) {
        gtlcore$unbind(transmitter);
        gtlcore$unbind(receiver);
        transmitter.setReceiverPos(receiver.getPos());
        receiver.setTransmitterPos(transmitter.getPos());
    }

    private static void gtlcore$unbind(WirelessOpticalComputationHatchMachine hatch) {
        Level level = hatch.getLevel();
        BlockPos selfPos = hatch.getPos();
        if (level != null) {
            if (hatch.isTransmitter()) {
                BlockPos oldReceiverPos = hatch.getReceiverPos();
                if (oldReceiverPos != null && !oldReceiverPos.equals(selfPos) &&
                        MetaMachine.getMachine(level, oldReceiverPos) instanceof WirelessOpticalComputationHatchMachine oldReceiver &&
                        !oldReceiver.isTransmitter() && selfPos.equals(oldReceiver.getTransmitterPos())) {
                    oldReceiver.setTransmitterPos(null);
                    oldReceiver.setReceiverPos(null);
                }
            } else {
                BlockPos oldTransmitterPos = hatch.getTransmitterPos();
                if (oldTransmitterPos != null && !oldTransmitterPos.equals(selfPos) &&
                        MetaMachine.getMachine(level, oldTransmitterPos) instanceof WirelessOpticalComputationHatchMachine oldTransmitter &&
                        oldTransmitter.isTransmitter() && selfPos.equals(oldTransmitter.getReceiverPos())) {
                    oldTransmitter.setTransmitterPos(null);
                    oldTransmitter.setReceiverPos(null);
                }
            }
        }
        hatch.setTransmitterPos(null);
        hatch.setReceiverPos(null);
    }

    private static CompoundTag gtlcore$createPos(BlockPos pos) {
        CompoundTag posTag = new CompoundTag();
        posTag.putInt("x", pos.getX());
        posTag.putInt("y", pos.getY());
        posTag.putInt("z", pos.getZ());
        return posTag;
    }

    private static BlockPos gtlcore$getPos(CompoundTag tag) {
        return new BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z"));
    }
}
