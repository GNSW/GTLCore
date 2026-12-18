package org.gtlcore.gtlcore.mixin.gtm.ae.machine;

import org.gtlcore.gtlcore.api.gui.AdvancedMEConfigurator;
import org.gtlcore.gtlcore.api.machine.trait.MEPart.IMEAutoRequestPart;
import org.gtlcore.gtlcore.api.machine.trait.MEPart.IModifiableSyncOffset;
import org.gtlcore.gtlcore.api.machine.trait.MEPart.MEAutoRequestManager;
import org.gtlcore.gtlcore.api.machine.trait.MEStock.IMETransfer;
import org.gtlcore.gtlcore.api.machine.trait.MEStock.IOptimizedMEList;
import org.gtlcore.gtlcore.integration.ae2.wireless.MEInputPartDataStickCopy;

import com.gregtechceu.gtceu.api.capability.recipe.IO;
import com.gregtechceu.gtceu.api.gui.fancy.ConfiguratorPanel;
import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.integration.ae2.machine.MEBusPartMachine;
import com.gregtechceu.gtceu.integration.ae2.machine.MEInputBusPartMachine;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAEItemList;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAEItemSlot;

import com.lowdragmc.lowdraglib.syncdata.annotation.DescSynced;
import com.lowdragmc.lowdraglib.syncdata.annotation.Persisted;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.networking.IGridNodeListener;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MEInputBusPartMachine.class)
public abstract class MEInputBusPartMachineMixin extends MEBusPartMachine implements IModifiableSyncOffset, IMEAutoRequestPart {

    @Shadow(remap = false)
    protected ExportOnlyAEItemList aeItemHandler;

    @Unique
    @Persisted
    @DescSynced
    protected boolean gtlcore$autoRequest;

    @Unique
    private MEAutoRequestManager gtlcore$autoRequestManager;

    public MEInputBusPartMachineMixin(IMachineBlockEntity holder, IO io, Object... args) {
        super(holder, io, args);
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

    @Inject(method = "onDataStickLeftClick", at = @At("RETURN"), remap = false)
    private void gtlcore$captureAutoRequestAndWireless(Player player, ItemStack dataStick,
                                                       CallbackInfoReturnable<Boolean> cir) {
        if (this.isRemote()) return;
        CompoundTag root = dataStick.getTag();
        if (root != null && root.get("MEInputBus") instanceof CompoundTag config) {
            MEInputPartDataStickCopy.capture(this, this, config);
        }
    }

    @Inject(method = "onDataStickRightClick", at = @At("RETURN"), remap = false)
    private void gtlcore$applyAutoRequestAndWireless(Player player, ItemStack dataStick,
                                                     CallbackInfoReturnable<InteractionResult> cir) {
        if (this.isRemote()) return;
        CompoundTag root = dataStick.getTag();
        if (root != null && root.get("MEInputBus") instanceof CompoundTag config) {
            MEInputPartDataStickCopy.apply(this, this, config, player);
        }
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.@NotNull State reason) {
        super.onMainNodeStateChanged(reason);
        if (getMainNode().isOnline()) aeItemHandler.notifyListeners();
    }

    @Override
    public void attachConfigurators(@NotNull ConfiguratorPanel configuratorPanel) {
        super.attachConfigurators(configuratorPanel);
        configuratorPanel.attachConfigurators(new AdvancedMEConfigurator(this::setOffset, this::getOffset));
        IMEAutoRequestPart.attachAutoRequestConfigurator(configuratorPanel, this);
    }

    @Override
    public boolean gtlcore$isAutoRequestEnabled() {
        return this.gtlcore$autoRequest;
    }

    @Override
    public void gtlcore$setAutoRequestEnabled(boolean enabled) {
        this.gtlcore$autoRequest = enabled;
        if (!enabled && this.gtlcore$autoRequestManager != null) {
            this.gtlcore$autoRequestManager.cancelPending();
        }
    }

    @Override
    public MEAutoRequestManager gtlcore$getAutoRequestManager() {
        if (this.gtlcore$autoRequestManager == null) {
            this.gtlcore$autoRequestManager = new MEAutoRequestManager();
        }
        return this.gtlcore$autoRequestManager;
    }

    /**
     * @author Dragons
     * @reason sync long, skip empty network lookups and mark cached contents dirty only after actual changes
     */
    @SuppressWarnings("DataFlowIssue")
    @Overwrite(remap = false)
    protected void syncME() {
        var grid = this.getMainNode().getGrid();
        if (grid == null) return;
        var storageService = grid.getStorageService();
        MEStorage networkInv = storageService.getInventory();
        var cachedInventory = storageService.getCachedInventory();
        boolean changed = false;

        for (ExportOnlyAEItemSlot aeSlot : this.aeItemHandler.getInventory()) {
            GenericStack exceedItem = aeSlot.exceedStack();
            if (exceedItem != null) {
                long total = exceedItem.amount();
                long inserted = networkInv.insert(exceedItem.what(), exceedItem.amount(), Actionable.MODULATE,
                        this.actionSource);
                if (inserted > 0) {
                    ((IMETransfer) aeSlot).extractGenericStack(inserted, false, true);
                    continue;
                } else {
                    ((IMETransfer) aeSlot).extractGenericStack(total, false, true);
                }
                changed = true;
            }

            GenericStack reqItem = aeSlot.requestStack();
            if (reqItem != null && cachedInventory.get(reqItem.what()) > 0) {
                long extracted = networkInv.extract(reqItem.what(), reqItem.amount(), Actionable.MODULATE,
                        this.actionSource);
                if (extracted != 0) {
                    aeSlot.addStack(new GenericStack(reqItem.what(), extracted));
                    changed = true;
                }
            }
        }
        if (changed && this.aeItemHandler instanceof IOptimizedMEList optimized) {
            optimized.setChanged(true);
        }
        if (!this.gtlcore$syncsAutoRequestFromBus()) return;
        IMEAutoRequestPart.gtlcore$tickAutoRequest(this, this.getLevel(), grid, this.actionSource,
                this.aeItemHandler.getInventory());
    }
}
