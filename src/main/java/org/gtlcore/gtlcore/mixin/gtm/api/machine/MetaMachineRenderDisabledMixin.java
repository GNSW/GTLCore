package org.gtlcore.gtlcore.mixin.gtm.api.machine;

import org.gtlcore.gtlcore.api.machine.IGTLRenderDisabled;

import com.gregtechceu.gtceu.api.machine.MetaMachine;

import com.lowdragmc.lowdraglib.syncdata.annotation.DescSynced;

import net.minecraft.nbt.CompoundTag;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MetaMachine.class, remap = false)
public abstract class MetaMachineRenderDisabledMixin implements IGTLRenderDisabled {

    @Unique
    @DescSynced
    private boolean gtlcore$renderDisabled;

    @Override
    public boolean gtlcore$isRenderDisabled() {
        return gtlcore$renderDisabled;
    }

    @Override
    public void gtlcore$setRenderDisabled(boolean disabled) {
        MetaMachine self = (MetaMachine) (Object) this;
        if (self.isRemote() || gtlcore$renderDisabled == disabled) return;
        gtlcore$renderDisabled = disabled;
        self.markDirty();
    }

    @Inject(method = "saveCustomPersistedData", at = @At("TAIL"), remap = false)
    private void gtlcore$saveRenderDisabled(CompoundTag tag, boolean forDrop, CallbackInfo ci) {
        if (!forDrop && gtlcore$renderDisabled) {
            tag.putBoolean("gtlcore:renderDisabled", true);
        }
    }

    @Inject(method = "loadCustomPersistedData", at = @At("TAIL"), remap = false)
    private void gtlcore$loadRenderDisabled(CompoundTag tag, CallbackInfo ci) {
        gtlcore$renderDisabled = tag.getBoolean("gtlcore:renderDisabled");
    }
}
