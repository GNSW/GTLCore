package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.crafting.ManualCraftingInventoryLock;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphManager;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageOperationContext;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageReadGuard;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters.DriveWatcherAdapter;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters.OpaqueStorageAdapter;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters.StorageBusAdapter;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputMonitorStorageTracker;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputStorageView;
import org.gtlcore.gtlcore.mixin.ae2.storage.MEInventoryHandlerDisplayAccessor;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.me.storage.DelegatingMEInventory;
import appeng.me.storage.DriveWatcher;
import appeng.me.storage.NetworkStorage;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import java.util.IdentityHashMap;

/** Operation-local proofs of absence for real extraction. Never used for insertion or simulation. */
public final class NetworkExtractionCandidates {

    private final StorageOperationContext operation;
    private final AEKey key;
    private IdentityHashMap<MEStorage, Boolean> empty;
    private long generation;
    private boolean suspended;

    public NetworkExtractionCandidates(StorageOperationContext operation, AEKey key) {
        this.operation = operation;
        this.key = key;
    }

    public static boolean canForward(MEStorage mount) {
        Class<?> type = mount.getClass();
        return type != DriveWatcher.class && (type == NetworkStorage.class || type == DelegatingMEInventory.class ||
                StorageBusAdapter.nativeHandler(type));
    }

    /** Called at AE2's original mount position, after priority selection and pending removal checks. */
    public long mounted(MEStorage mount, AEKey what, long amount, IActionSource source, Operation<Long> original) {
        if (suspended) return call(mount, what, amount, source, original);
        if (what != key || source != operation.actionSource() || operation.graphEpoch() != StorageGraphManager.topologyEpoch() ||
                ThroughputMonitorStorageTracker.isTrackingActive())
            return nativeCall(mount, what, amount, source, original);

        MEStorage target = mount;
        Class<?> type = mount.getClass();
        if (type == DelegatingMEInventory.class || StorageBusAdapter.nativeHandler(type)) {
            if (filtered(mount)) return nativeCall(mount, what, amount, source, original);
            target = ((ThroughputStorageView) mount).gtlcore$getDelegateStorage();
            if (target == null) return nativeCall(mount, what, amount, source, original);
            type = target.getClass();
        }
        if (type == NetworkStorage.class) {
            if (((StorageReadGuard) target).gtlcore$mountsBusy() || ManualCraftingInventoryLock.reservedForOthers(target, key) > 0)
                return nativeCall(mount, what, amount, source, original);
            if (empty != null && empty.containsKey(target)) return 0;
            long before = generation;
            long extracted = call(mount, what, amount, source, original);
            // A complete zero result is reusable only if every descendant was itself proven empty.
            if (extracted == 0 && generation == before) {
                if (empty == null) empty = new IdentityHashMap<>();
                empty.put(target, Boolean.TRUE);
            }
            return extracted;
        }
        if (type == DriveWatcher.class) {
            if (filtered(target)) return nativeCall(mount, what, amount, source, original);
            target = ((DriveWatcher) target).getCell();
            type = target.getClass();
        }
        // An unloaded cell can run a repair/save callback even on a miss. Never load one to prune it.
        if (DriveWatcherAdapter.finiteCell(type) && target instanceof IndexedStorageCell cell &&
                cell.gtlcore$loadedAmountOf(what) == 0)
            return 0;
        if (OpaqueStorageAdapter.craftingSink(type)) return 0;
        return nativeCall(mount, what, amount, source, original);
    }

    // Preserve the native Mixin chain without allocating a capturing supplier on every edge.
    private static long call(MEStorage mount, AEKey key, long amount, IActionSource source, Operation<Long> original) {
        return original.call(mount, key, amount, Actionable.MODULATE, source);
    }

    private static boolean filtered(MEStorage storage) {
        return storage.getClass() != DelegatingMEInventory.class &&
                (!(storage instanceof MEInventoryHandlerDisplayAccessor handler) || handler.gtlcore$filtersDisplayExtraction());
    }

    // Any actual debit, dynamic filter or unknown mount may re-enter the grid or refill another disk.
    // Drop previous proofs before calling it and never create new ones from inside that callback.
    private long nativeCall(MEStorage mount, AEKey what, long amount, IActionSource source, Operation<Long> original) {
        if (empty != null && !empty.isEmpty()) empty.clear();
        generation++;
        suspended = true;
        try {
            return call(mount, what, amount, source, original);
        } finally {
            suspended = false;
        }
    }
}
