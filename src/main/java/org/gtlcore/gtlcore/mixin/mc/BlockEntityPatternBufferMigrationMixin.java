package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferPartMachine;

import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockEntity.class)
public class BlockEntityPatternBufferMigrationMixin {

    @Inject(method = "load(Lnet/minecraft/nbt/CompoundTag;)V", at = @At("HEAD"))
    private void gtlcore$migratePatternBufferCapacity(CompoundTag tag, CallbackInfo ci) {
        if ((Object) this instanceof IMachineBlockEntity machineBlockEntity &&
                machineBlockEntity.getMetaMachine() instanceof MEPatternBufferPartMachine patternBuffer) {
            patternBuffer.gtlcore$migratePatternBufferStorageCapacity(tag);
        }
    }
}
