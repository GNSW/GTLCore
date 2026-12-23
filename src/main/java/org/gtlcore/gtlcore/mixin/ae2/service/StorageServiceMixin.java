package org.gtlcore.gtlcore.mixin.ae2.service;

import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.config.StorageGraphMode;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshot;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshotVersion;
import org.gtlcore.gtlcore.integration.ae2.storage.InventoryJournal;
import org.gtlcore.gtlcore.integration.ae2.storage.TerminalDenseAccess;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphManager;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageReadCheck;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageReadGuard;
import org.gtlcore.gtlcore.utils.NumberUtils;

import appeng.api.networking.storage.IStorageWatcherNode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.hooks.ticking.TickHandler;
import appeng.me.helpers.InterestManager;
import appeng.me.helpers.StackWatcher;
import appeng.me.service.StorageService;
import appeng.me.storage.NetworkStorage;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashSet;
import java.util.function.ObjLongConsumer;

/**
 * 代码参考自gto
 * &#064;line <a href="https://github.com/GregTech-Odyssey/GTOCore">...</a>
 */

@Mixin(StorageService.class)
public abstract class StorageServiceMixin implements InventorySnapshotVersion {

    @Shadow(remap = false)
    @Final
    private NetworkStorage storage;
    @Shadow(remap = false)
    @Final
    private KeyCounter cachedAvailableStacks;
    @Shadow(remap = false)
    @Final
    private Object2LongMap<AEKey> cachedAvailableAmounts;
    @Unique
    private InventoryJournal gtlcore$journal;
    @Unique
    private volatile StorageReadCheck gtlcore$check = StorageReadCheck.NONE;
    @Unique
    private long gtlcore$inventorySnapshotVersion;
    @Unique
    private final InventorySnapshot.Publisher gtlcore$snapshots = new InventorySnapshot.Publisher();
    @Unique
    private InventorySnapshot.Changes gtlcore$pendingChanges;

    @Override
    public long gtlcore$inventorySnapshotVersion() {
        return gtlcore$inventorySnapshotVersion;
    }

    @Override
    public InventorySnapshot gtlcore$inventorySnapshot() {
        return gtlcore$snapshots.current();
    }

    @Override
    public StorageReadCheck gtlcore$physicalCheck() {
        return gtlcore$check;
    }

    @WrapMethod(method = "updateCachedStacks", remap = false)
    private void gtlcore$publishInventory(Operation<Void> original) {
        // A nested read during IO would see an empty network. Never establish journal
        // cursors or publish a new inventory from that temporary recursion guard.
        if (gtlcore$pendingChanges != null) return;
        if (((StorageReadGuard) (Object) storage).gtlcore$mountsBusy()) {
            cachedStacksNeedUpdate = true;
            return;
        }
        var changes = new InventorySnapshot.Changes();
        gtlcore$pendingChanges = changes;
        try {
            boolean graphEnabled = StorageGraphManager.mode() == StorageGraphMode.ON;
            var graph = graphEnabled ? StorageGraphManager.snapshot(storage) : null;
            // Unlike a one-off enumeration, a published inventory must include every reachable
            // network. A child may be in the middle of an operation that called back into us.
            if (graphEnabled && (graph == null || graph.hasBusyChild())) {
                cachedStacksNeedUpdate = true;
                return;
            }
            StorageReadCheck check = gtlcore$journal == null ? null :
                    gtlcore$journal.refresh(graph, cachedAvailableStacks, cachedAvailableAmounts, changes);
            if (check != null) {
                cachedStacksNeedUpdate = false;
            } else {
                // Start cursors before enumeration. The same scan seeds the polled subtotal.
                gtlcore$journal = InventoryJournal.capture(graph);
                var poll = gtlcore$journal == null ? null : gtlcore$journal.initialPoll();
                if (poll != null || graph != null && graph.requiresPhysicalCheck()) {
                    check = StorageReadCheck.capture(cachedAvailableStacks, poll, () -> original.call());
                } else {
                    original.call();
                    check = StorageReadCheck.NONE;
                }
            }
            if (gtlcore$journal != null) ((TerminalDenseAccess) (Object) cachedAvailableStacks).gtlcore$takeCounterMutation();
            gtlcore$snapshots.publish(changes);
            gtlcore$check = check;
            gtlcore$inventorySnapshotVersion++;
        } catch (RuntimeException | Error failure) {
            // Failed enumeration must not publish partial stock or suppress retry.
            gtlcore$journal = null;
            cachedStacksNeedUpdate = true;
            if (!(failure instanceof VirtualMachineError)) {
                try {
                    gtlcore$restorePublished();
                } catch (RuntimeException restoreFailure) {
                    failure.addSuppressed(restoreFailure);
                }
            }
            throw failure;
        } finally {
            gtlcore$pendingChanges = null;
        }
        // A watcher can submit a new order reentrantly. Publish before calling
        // it, after native inventory and quantity bookkeeping are both complete.
        changes.forEach(this::postWatcherUpdate);
    }

    // Native enumeration clears the public counter before it calls mounted inventories.
    // A nested cache request must see the last committed amounts, even midway through a scan.
    @Inject(method = "getCachedInventory", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$readDuringRefresh(CallbackInfoReturnable<KeyCounter> cir) {
        if (gtlcore$pendingChanges == null) return;
        KeyCounter previous = new KeyCounter();
        cachedAvailableAmounts.forEach((key, amount) -> previous.set(key, amount));
        cir.setReturnValue(previous);
    }

    @Unique
    private void gtlcore$restorePublished() {
        // Only the exception path rebuilds both tables. The cursor visits newest deltas first,
        // so removals must mask older values too. Never wait for background index compaction.
        cachedAvailableStacks.clear();
        cachedAvailableAmounts.clear();
        var seen = new HashSet<AEKey>();
        var cursor = gtlcore$snapshots.current().cursor();
        ObjLongConsumer<AEKey> restore = (key, amount) -> {
            if (seen.add(key) && amount != 0) {
                cachedAvailableStacks.set(key, amount);
                cachedAvailableAmounts.put(key, amount);
            }
        };
        while (!cursor.step(restore)) {}
        cachedAvailableStacks.removeEmptySubmaps();
    }

    @Redirect(method = "updateCachedStacks",
              at = @At(value = "INVOKE", target = "Lappeng/me/service/StorageService;postWatcherUpdate(Lappeng/api/stacks/AEKey;J)V"),
              remap = false)
    private void gtlcore$recordInventoryChange(StorageService service, AEKey key, long amount) {
        gtlcore$pendingChanges.add(key, amount);
    }

    @Shadow(remap = false)
    private void postWatcherUpdate(AEKey key, long amount) {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    @Final
    @Mutable
    private final InterestManager<StackWatcher<IStorageWatcherNode>> interestManager;
    @Shadow(remap = false)
    private boolean cachedStacksNeedUpdate;

    @Shadow(remap = false)
    protected abstract void updateCachedStacks();

    @Unique
    private static final int STORAGE_MASK = NumberUtils.nearestPow2Lookup(ConfigHolder.INSTANCE.performance.ae2StorageServiceUpdateInterval) - 1;

    public StorageServiceMixin(InterestManager<StackWatcher<IStorageWatcherNode>> interestManager) {
        this.interestManager = interestManager;
    }

    /**
     * @author .
     * @reason 减少更新频率
     */
    @Overwrite(remap = false)
    public void onServerEndTick() {
        if (this.interestManager.isEmpty()) {
            this.cachedStacksNeedUpdate = true;
        } else {
            if ((TickHandler.instance().getCurrentTick() & STORAGE_MASK) == 0) this.updateCachedStacks();
        }
    }
}
