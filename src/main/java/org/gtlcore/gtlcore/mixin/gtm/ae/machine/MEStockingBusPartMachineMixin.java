package org.gtlcore.gtlcore.mixin.gtm.ae.machine;

import org.gtlcore.gtlcore.api.machine.trait.MEPart.IMEAutoRequestPart;
import org.gtlcore.gtlcore.api.machine.trait.MEPart.IModifiableSyncOffset;
import org.gtlcore.gtlcore.api.machine.trait.MEStock.IOptimizedMEList;
import org.gtlcore.gtlcore.utils.MachineUtil;

import com.gregtechceu.gtceu.api.capability.recipe.IO;
import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.integration.ae2.machine.MEInputBusPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEStockingBusPartMachine;

import net.minecraft.nbt.CompoundTag;

import appeng.api.networking.IGridNodeListener;
import appeng.api.stacks.GenericStack;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

@Mixin(MEStockingBusPartMachine.class)
public abstract class MEStockingBusPartMachineMixin extends MEInputBusPartMachine
                                                    implements IModifiableSyncOffset, IMEAutoRequestPart {

    @Shadow(remap = false)
    public abstract void setAutoPullTest(Predicate<GenericStack> autoPullTest);

    @Shadow(remap = false)
    private boolean autoPull;

    @Shadow(remap = false)
    private void refreshList() {
        throw new AssertionError();
    }

    @Unique
    private int gtlcore$autoPullSyncCounter;

    @Inject(method = "syncME", at = @At("RETURN"), remap = false)
    private void gtlcore$tickAutoRequest(CallbackInfo ci) {
        if (!IMEAutoRequestPart.gtlcore$isAutoRequestSupported(this)) {
            if (this.gtlcore$isAutoRequestEnabled()) this.gtlcore$setAutoRequestEnabled(false);
            return;
        }
        var grid = this.getMainNode().getGrid();
        if (grid == null) return;
        IMEAutoRequestPart.gtlcore$tickAutoRequest(this, this.getLevel(), grid, this.actionSource,
                this.aeItemHandler.getInventory());
    }

    public MEStockingBusPartMachineMixin(IMachineBlockEntity holder, IO io, Object... args) {
        super(holder, io, args);
    }

    @Override
    public void setWorkingEnabled(boolean workingEnabled) {
        super.setWorkingEnabled(workingEnabled);
        MachineUtil.notifyControllersRecipeLogic(this);
    }

    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void gtlcore$allowStandaloneAutoPull(IMachineBlockEntity holder, Object[] args, CallbackInfo ci) {
        setAutoPullTest(stack -> true);
    }

    @Inject(method = "removedFromController", at = @At("RETURN"), remap = false)
    private void gtlcore$restoreStandaloneAutoPull(IMultiController controller, CallbackInfo ci) {
        setAutoPullTest(stack -> true);
    }

    @Override
    public void loadCustomPersistedData(@NotNull CompoundTag tag) {
        super.loadCustomPersistedData(tag);
        gtlcore$rebuildConfigCache();
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.State reason) {
        super.onMainNodeStateChanged(reason);
        gtlcore$restoreStock();
    }

    private void gtlcore$restoreStock() {
        if (getMainNode().isOnline()) {
            gtlcore$rebuildConfigCache();
            syncME();
            updateInventorySubscription();
            aeItemHandler.notifyListeners();
        }
    }

    private void gtlcore$rebuildConfigCache() {
        if (aeItemHandler instanceof IOptimizedMEList optimized) {
            optimized.onConfigChanged();
        }
    }

    /**
     * @author gtlcore
     * @reason cadence is owned by {@code shouldSyncME()}; the legacy {@code % 100} gate
     *         would be evaluated against the same timer and could never align once the
     *         coordinate phase was added, so keep only the central sync gate.
     */
    @Overwrite(remap = false)
    public void autoIO() {
        super.autoIO();
        if (autoPull && isWorkingEnabled() && isOnline() && shouldSyncME()) {
            if (++gtlcore$autoPullSyncCounter >= getAutoPullSyncPeriods()) {
                gtlcore$autoPullSyncCounter = 0;
                refreshList();
                syncME();
            }
        }
    }

    @Inject(method = "writeConfigToTag",
            at = @At("RETURN"),
            remap = false)
    public void writesSyncOffset(CallbackInfoReturnable<CompoundTag> cir) {
        cir.getReturnValue().putInt("SyncOffset", getOffset());
    }

    @Inject(method = "readConfigFromTag",
            at = @At("RETURN"),
            remap = false)
    public void readSyncOffset(CompoundTag tag, CallbackInfo ci) {
        if (tag.contains("SyncOffset")) {
            this.setOffset(tag.getInt("SyncOffset"));
        }
    }
}
