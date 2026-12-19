package org.gtlcore.gtlcore.mixin.gtm.api.transfer;

import com.gregtechceu.gtceu.api.machine.trait.NotifiableFluidTank;
import com.gregtechceu.gtceu.api.transfer.fluid.FluidTransferDelegate;
import com.gregtechceu.gtceu.api.transfer.fluid.InfiniteFluidTransferProxy;
import com.gregtechceu.gtceu.common.machine.storage.CreativeTankMachine;

import com.lowdragmc.lowdraglib.side.fluid.FluidStack;
import com.lowdragmc.lowdraglib.side.fluid.IFluidTransfer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 创造储罐只允许抽出已经设定到槽位里的流体。
 * <p>
 * GTCEu 的无限抽取分支直接把请求的流体整份复制返回，既不看设定槽也不看槽位下标，于是任意流体都能被抽出。这里在无限分支之前插入设定校验，
 * 并为 LDLib 的按量抽取补一份实现，避免默认实现削减设定槽内的流体。
 */
@Mixin(value = InfiniteFluidTransferProxy.class, remap = false)
public abstract class InfiniteFluidTransferProxyMixin {

    /**
     * 创造储罐只有一个设定槽。
     */
    @Unique
    private static final int CREATIVE_TANK_SLOT = 0;

    @Unique
    private IFluidTransfer gtlcore$delegate() {
        return ((FluidTransferDelegate) (Object) this).delegate;
    }

    @Unique
    private boolean gtlcore$isCreativeTank(IFluidTransfer delegate) {
        return delegate instanceof NotifiableFluidTank tank && tank.getMachine() instanceof CreativeTankMachine;
    }

    @Unique
    private FluidStack gtlcore$configuredFluid(IFluidTransfer delegate, int tank, FluidStack request) {
        if (tank != CREATIVE_TANK_SLOT || request.isEmpty()) {
            return FluidStack.empty();
        }
        FluidStack configured = delegate.getFluidInTank(CREATIVE_TANK_SLOT);
        if (configured.isEmpty() || !configured.isFluidEqual(request)) {
            return FluidStack.empty();
        }
        return request.copy();
    }

    @Inject(
            method = "drain(ILcom/lowdragmc/lowdraglib/side/fluid/FluidStack;ZZ)Lcom/lowdragmc/lowdraglib/side/fluid/FluidStack;",
            at = @At("HEAD"),
            cancellable = true,
            remap = false)
    private void gtlcore$guardCreativeTankDrain(int tank, FluidStack resource, boolean simulate, boolean notifyChanges,
                                                CallbackInfoReturnable<FluidStack> cir) {
        IFluidTransfer delegate = gtlcore$delegate();
        if (!gtlcore$isCreativeTank(delegate)) {
            return;
        }
        cir.setReturnValue(gtlcore$configuredFluid(delegate, tank, resource));
    }

    /**
     * LDLib 的默认按量抽取会削减槽内流体，对无限源等于把设定值抽少。这里返回设定流体的副本，不改变设定槽。
     */
    public FluidStack drain(long maxDrain, boolean simulate, boolean notifyChanges) {
        IFluidTransfer delegate = gtlcore$delegate();
        if (!gtlcore$isCreativeTank(delegate)) {
            return delegate.drain(maxDrain, simulate, notifyChanges);
        }
        if (maxDrain <= 0) {
            return FluidStack.empty();
        }
        FluidStack configured = delegate.getFluidInTank(CREATIVE_TANK_SLOT);
        if (configured.isEmpty()) {
            return FluidStack.empty();
        }
        return configured.copy(maxDrain);
    }
}
