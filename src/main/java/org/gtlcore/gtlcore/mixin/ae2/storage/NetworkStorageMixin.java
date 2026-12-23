package org.gtlcore.gtlcore.mixin.ae2.storage;

import org.gtlcore.gtlcore.config.StorageGraphMode;
import org.gtlcore.gtlcore.integration.ae2.crafting.ManualCraftingInventoryLock;
import org.gtlcore.gtlcore.integration.ae2.storage.NetworkExtractionSimulation;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.SourceRegistry;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphManager;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphSnapshot;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageOperationContext;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageReadGuard;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputMonitorStorageTracker;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputStorageView;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.me.storage.DriveWatcher;
import appeng.me.storage.NetworkStorage;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.NavigableMap;

@Mixin(NetworkStorage.class)
public abstract class NetworkStorageMixin implements ThroughputStorageView, StorageReadGuard {

    @Shadow(remap = false)
    private boolean mountsInUse;

    @Shadow(remap = false)
    private void flushQueuedOperations() {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    @Final
    private NavigableMap<Integer, List<MEStorage>> priorityInventory;

    @Unique
    private long gtlcore$throughputTopologyVersion;

    @Unique
    private boolean gtlcore$detached;

    // AE2 serializes the native priority walk with mountsInUse. Before this root
    // first visits a forwarding mount there can be no prior subnet proof to invalidate.
    @Unique
    private boolean gtlcore$drivePrefix;

    @Override
    public boolean gtlcore$isDetached() {
        return gtlcore$detached;
    }

    @Override
    public void gtlcore$setDetached(boolean detached) {
        gtlcore$detached = detached;
    }

    @Override
    public boolean gtlcore$mountsBusy() {
        return mountsInUse;
    }

    @Override
    public boolean gtlcore$beginRead() {
        if (mountsInUse) return false;
        mountsInUse = true;
        return true;
    }

    @Override
    public void gtlcore$endRead() {
        mountsInUse = false;
        flushQueuedOperations();
    }

    @Inject(method = "mount", at = @At("RETURN"), remap = false)
    private void gtlcore$bumpThroughputTopologyOnMount(int priority, MEStorage storage, CallbackInfo ci) {
        gtlcore$throughputTopologyVersion++;
        ThroughputMonitorStorageTracker.onTopologyChanged((MEStorage) (Object) this);
        StorageGraphManager.onTopologyChanged((MEStorage) (Object) this);
    }

    @Inject(method = "unmount", at = @At("RETURN"), remap = false)
    private void gtlcore$bumpThroughputTopologyOnUnmount(MEStorage storage, CallbackInfo ci) {
        gtlcore$throughputTopologyVersion++;
        ThroughputMonitorStorageTracker.onTopologyChanged((MEStorage) (Object) this);
        StorageGraphManager.onTopologyChanged((MEStorage) (Object) this);
        SourceRegistry.onRemoved(storage);
    }

    @WrapMethod(method = "getAvailableStacks", remap = false)
    private void gtlcore$wrapAvailableStacks(KeyCounter out, Operation<Void> original) {
        StorageGraphMode mode = StorageGraphManager.mode();
        if (mode == StorageGraphMode.ON) {
            if (((Object) this).getClass() != NetworkStorage.class) {
                original.call(out);
                return;
            }
            StorageGraphManager.uniqueAvailableStacks((MEStorage) (Object) this, out);
            return;
        }
        StorageGraphSnapshot sample = mode == StorageGraphMode.SHADOW ?
                StorageGraphManager.shadowSnapshot((MEStorage) (Object) this) : null;
        if (sample == null) {
            original.call(out);
            return;
        }
        long legacyBefore = StorageGraphManager.keyCounterTotal(out);
        KeyCounter unique = new KeyCounter();
        unique.addAll(out);
        StorageGraphManager.logMounts(priorityInventory);
        StorageGraphManager.enterNested();
        try {
            original.call(out);
            StorageGraphManager.shadowAvailableStacks(sample, out, unique, legacyBefore);
        } finally {
            StorageGraphManager.exitNested();
        }
    }

    @WrapMethod(method = "insert", remap = false)
    private long gtlcore$trackInsert(AEKey what, long amount, Actionable mode, IActionSource source,
                                     Operation<Long> original) {
        if (mode == Actionable.SIMULATE) {
            StorageGraphMode graphMode = StorageGraphManager.mode();
            StorageOperationContext context = StorageOperationContext.current();
            boolean ownContext = false;
            if (context == null && graphMode == StorageGraphMode.ON) {
                context = StorageOperationContext.begin(mode, source, StorageGraphManager.topologyEpoch());
                ownContext = true;
            }
            try {
                boolean shadow = graphMode == StorageGraphMode.SHADOW;
                if (shadow) StorageGraphManager.enterNested();
                long legacy;
                try {
                    legacy = context == null ? original.call(what, amount, mode, source) :
                            NetworkExtractionSimulation.network(() -> original.call(what, amount, mode, source));
                } finally {
                    if (shadow) StorageGraphManager.exitNested();
                }
                if (shadow) StorageGraphManager.shadowInsert((MEStorage) (Object) this, what, amount, mode, source, legacy);
                return legacy;
            } finally {
                if (ownContext) {
                    StorageOperationContext.end(context);
                }
            }
        }
        if (mode == Actionable.MODULATE && StorageGraphManager.mode() == StorageGraphMode.ON && StorageOperationContext.current() == null) {
            StorageOperationContext context = StorageOperationContext.begin(mode, source, StorageGraphManager.topologyEpoch());
            try {
                long inserted = original.call(what, amount, mode, source);
                if (inserted > 0L && ThroughputMonitorStorageTracker.isTrackingActive()) {
                    ThroughputMonitorStorageTracker.beginInsert((MEStorage) (Object) this, source);
                    ThroughputMonitorStorageTracker.endInsert((MEStorage) (Object) this, what, inserted, source);
                }
                return inserted;
            } finally {
                StorageOperationContext.end(context);
            }
        }
        if (mode != Actionable.MODULATE || !ThroughputMonitorStorageTracker.isTrackingActive()) {
            return original.call(what, amount, mode, source);
        }
        StorageGraphManager.InsertProbe insertProbe = StorageGraphManager.probeInsertUnique(
                (MEStorage) (Object) this, what, amount, source);
        ThroughputMonitorStorageTracker.beginInsert((MEStorage) (Object) this, source);
        long inserted;
        try {
            inserted = original.call(what, amount, mode, source);
            ThroughputMonitorStorageTracker.endInsert((MEStorage) (Object) this, what, inserted, source);
        } catch (RuntimeException | Error failure) {
            ThroughputMonitorStorageTracker.abortOperation();
            throw failure;
        }
        StorageGraphManager.logInsert(inserted, insertProbe, what, amount);
        return inserted;
    }

    @WrapMethod(method = "extract", remap = false)
    private long gtlcore$trackExtraction(AEKey what, long amount, Actionable mode, IActionSource source,
                                         Operation<Long> original) {
        if (mode == Actionable.SIMULATE) {
            StorageGraphMode graphMode = StorageGraphManager.mode();
            StorageOperationContext context = StorageOperationContext.current();
            boolean ownContext = false;
            if (context == null && graphMode == StorageGraphMode.ON) {
                context = StorageOperationContext.begin(mode, source, StorageGraphManager.topologyEpoch());
                ownContext = true;
            }
            try {
                if (mountsInUse || context != null && context.actionSource() != source) {
                    NetworkExtractionSimulation.invalidateExhaustion();
                }
                boolean shadow = graphMode == StorageGraphMode.SHADOW;
                if (shadow) StorageGraphManager.enterNested();
                long legacy;
                try {
                    // A root probe discards its ledger on return. Only nested probes can affect a sibling route.
                    legacy = ownContext ? NetworkExtractionSimulation.network(() -> original.call(what, amount, mode, source)) :
                            NetworkExtractionSimulation.network(this, what, () -> original.call(what, amount, mode, source));
                } finally {
                    if (shadow) StorageGraphManager.exitNested();
                }
                if (shadow) StorageGraphManager.shadowSimulate((MEStorage) (Object) this, what, amount, source, legacy);
                return legacy;
            } finally {
                if (ownContext) {
                    StorageOperationContext.end(context);
                }
            }
        }
        if (mode == Actionable.MODULATE && StorageGraphManager.mode() == StorageGraphMode.ON && StorageOperationContext.current() == null) {
            StorageOperationContext context = StorageOperationContext.begin(mode, source, StorageGraphManager.topologyEpoch());
            try {
                if (what != null && source != null && ((Object) this).getClass() == NetworkStorage.class &&
                        !ThroughputMonitorStorageTracker.isTrackingActive()) {
                    context.beginRealExtraction((MEStorage) (Object) this);
                    gtlcore$drivePrefix = true;
                }
                long extracted = original.call(what, amount, mode, source);
                if (extracted > 0L && ThroughputMonitorStorageTracker.isTrackingActive()) {
                    ThroughputMonitorStorageTracker.beginExtraction((MEStorage) (Object) this, source);
                    ThroughputMonitorStorageTracker.endExtraction((MEStorage) (Object) this, what, extracted, source);
                }
                return extracted;
            } finally {
                gtlcore$drivePrefix = false;
                StorageOperationContext.end(context);
            }
        }
        if (mode != Actionable.MODULATE || !ThroughputMonitorStorageTracker.isTrackingActive()) {
            return original.call(what, amount, mode, source);
        }
        ThroughputMonitorStorageTracker.beginExtraction((MEStorage) (Object) this, source);
        long extracted;
        try {
            extracted = original.call(what, amount, mode, source);
            ThroughputMonitorStorageTracker.endExtraction((MEStorage) (Object) this, what, extracted, source);
        } catch (RuntimeException | Error failure) {
            ThroughputMonitorStorageTracker.abortOperation();
            throw failure;
        }
        return extracted;
    }

    @WrapOperation(method = "extract",
                   remap = false,
                   at = @At(value = "INVOKE", target = "Lappeng/api/storage/MEStorage;extract(Lappeng/api/stacks/AEKey;JLappeng/api/config/Actionable;Lappeng/api/networking/security/IActionSource;)J"))
    private long gtlcore$simulateMountedExtraction(MEStorage storage, AEKey what, long amount, Actionable mode,
                                                   IActionSource source, Operation<Long> original) {
        if (mode != Actionable.SIMULATE) {
            if (gtlcore$drivePrefix) {
                if (storage.getClass() == DriveWatcher.class) return original.call(storage, what, amount, mode, source);
                gtlcore$drivePrefix = false;
            }
            var context = StorageOperationContext.current();
            if (mode == Actionable.MODULATE && context != null) {
                var candidates = context.extractionCandidates((MEStorage) (Object) this, storage, what);
                if (candidates != null) {
                    return candidates.mounted(storage, what, amount, source, original);
                }
            }
            return original.call(storage, what, amount, mode, source);
        }
        return NetworkExtractionSimulation.mounted(storage, what, amount,
                requested -> original.call(storage, what, requested, mode, source));
    }

    // AE2 may simulate an extraction to choose its preferred destination. Each preference
    // question starts at the real stock, not at the previous candidate's virtual balance.
    @WrapOperation(method = "insert",
                   remap = false,
                   at = @At(value = "INVOKE", target = "Lappeng/api/storage/MEStorage;isPreferredStorageFor(Lappeng/api/stacks/AEKey;Lappeng/api/networking/security/IActionSource;)Z"))
    private boolean gtlcore$preferred(MEStorage storage, AEKey what, IActionSource source, Operation<Boolean> original) {
        if (StorageOperationContext.current() == null && !NetworkExtractionSimulation.isActive()) {
            return original.call(storage, what, source);
        }
        return StorageOperationContext.isolated(() -> NetworkExtractionSimulation.isolated(
                () -> original.call(storage, what, source) ? 1L : 0L)) != 0;
    }

    @WrapOperation(method = "insert",
                   remap = false,
                   at = @At(value = "INVOKE", target = "Lappeng/api/storage/MEStorage;insert(Lappeng/api/stacks/AEKey;JLappeng/api/config/Actionable;Lappeng/api/networking/security/IActionSource;)J"))
    private long gtlcore$simulateMountedInsertion(MEStorage storage, AEKey what, long amount, Actionable mode,
                                                  IActionSource source, Operation<Long> original) {
        if (mode != Actionable.SIMULATE || StorageOperationContext.current() == null) {
            return original.call(storage, what, amount, mode, source);
        }
        return NetworkExtractionSimulation.mountedInsert(storage, what, amount,
                requested -> original.call(storage, what, requested, mode, source));
    }

    @ModifyVariable(method = "extract", at = @At("HEAD"), argsOnly = true, ordinal = 0, remap = false)
    private long gtlcore$limitExtractionToUnlockedInventory(long amount, AEKey what, long requested,
                                                            Actionable mode, IActionSource source) {
        if (mountsInUse) return 0;
        return ManualCraftingInventoryLock.limitExtraction((MEStorage) (Object) this, what, amount, source);
    }

    @Override
    public Collection<MEStorage> gtlcore$getChildStorages() {
        List<MEStorage> storages = new ArrayList<>();
        for (List<MEStorage> priorityStorages : priorityInventory.values()) {
            storages.addAll(priorityStorages);
        }
        return storages;
    }

    @Override
    public NavigableMap<Integer, List<MEStorage>> gtlcore$getPriorityStorages() {
        return priorityInventory;
    }

    @Override
    public long gtlcore$getTopologyVersion() {
        return gtlcore$throughputTopologyVersion;
    }
}
