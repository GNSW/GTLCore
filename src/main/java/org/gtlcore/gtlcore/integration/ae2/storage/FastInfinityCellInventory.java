package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.FastInfinityCell;
import org.gtlcore.gtlcore.utils.datastructure.Int128;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.cells.CellState;
import appeng.api.storage.cells.ISaveProvider;
import appeng.api.storage.cells.StorageCell;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

import java.math.BigInteger;
import java.util.Collections;
import java.util.Iterator;
import java.util.Objects;
import java.util.UUID;

public class FastInfinityCellInventory implements StorageCell, PreciseStorageAmount {

    private static final String DISK_ID = "diskuuid";
    private final ISaveProvider container;
    private final ItemStack stack;
    private volatile FastCellStore store;
    private volatile FastCellStore.Disk disk;
    private volatile UUID identity;
    private volatile boolean blankStack;
    private final boolean initialCount;

    private int mounts;
    private boolean dirty;

    public FastInfinityCellInventory(ItemStack stack, ISaveProvider saveProvider) {
        this.stack = stack;
        this.container = saveProvider;
        this.store = FastCellStore.session();
        readIdentity();
        initialCount = identity != null && getNbtItemCount() != 0;
        if (container != null && store != null && store.isOwner() && identity != null) disk = store.prefetch(identity);
    }

    // Never inspect mutable stack NBT on a worker after handing out the wrapper.
    private void readIdentity() {
        identity = getDiskUUID();
        blankStack = stack.getTag() == null || !stack.getTag().contains(DISK_ID);
    }

    private boolean available() {
        // A wrapper can be built before the overworld is ready. Once bound it must
        // never follow the global pointer to another save in an integrated server.
        if (store == null) {
            synchronized (this) {
                if (store == null) store = FastCellStore.session();
                if (store == null) return false;
            }
        }
        return store.isCurrent();
    }

    private void bind(FastCellStore.Disk next) {
        if (disk == next) return;
        if (mounts > 0) {
            if (disk != null) disk.release(this);
            if (next != null) next.claim(this);
        }
        disk = next;
    }

    private FastCellStore.Disk resolve(boolean observeMount) {
        if (!available()) return null;
        if (!store.isOwner()) {
            var loaded = disk;
            UUID id = identity;
            if (loaded == null) return id == null ? null : store.open(id);
            return loaded.awaitReady();
        }
        // Status, precision lookups and I/O port callbacks can run inside an unrelated
        // network operation. Only native listing, insertion and extraction discover mounts.
        if (observeMount) store.mounts.observed(this);
        var next = refreshBinding();
        return next == null ? null : next.awaitReady();
    }

    private FastCellStore.Disk refreshBinding() {
        if (disk == null || stack.getTag() == null || !disk.idTag.equals(stack.getTag().get(DISK_ID))) {
            readIdentity();
            bind(identity == null ? null : store.prefetch(identity));
        }
        return disk;
    }

    private FastCellStore.Disk disk(boolean observeMount) {
        var loaded = resolve(observeMount);
        return loaded != null && loaded.access(this) ? loaded : null;
    }

    void mount() {
        if (mounts == 0 && available() && store.isOwner()) {
            var loaded = refreshBinding();
            if (loaded != null) loaded.claim(this);
        }
        mounts++;
    }

    void unmount() {
        if (--mounts == 0 && disk != null) disk.release(this);
    }

    public static void onMountChanged(MEStorage storage, boolean mounted) {
        FastCellMounts.changed(storage, storage, mounted);
    }

    @Override
    public CellState getStatus() {
        if (!available()) return store == null && initialCount ? CellState.NOT_EMPTY : CellState.EMPTY;
        UUID id = identity;
        var loaded = store.isOwner() ? refreshBinding() : disk;
        if (loaded == null && !store.isOwner() && id != null) loaded = store.prefetch(id);
        if (loaded != null && loaded.loading()) return CellState.NOT_EMPTY;
        return loaded == null || !loaded.access(this) || loaded.contents.size() == 0 ? CellState.EMPTY : CellState.NOT_EMPTY;
    }

    @Override
    public double getIdleDrain() {
        return Integer.MAX_VALUE;
    }

    @Override
    public void persist() {
        if (!dirty || !canMutate()) return;
        dirty = false;
        if (disk != null && stack.getTag() != null && disk.idTag.equals(stack.getTag().get(DISK_ID))) {
            // This is just a compact tooltip hint. It must never drive inventory arithmetic.
            stack.getOrCreateTag().putDouble("count", disk.contents.total());
        }
    }

    @Override
    public Component getDescription() {
        return stack.getHoverName();
    }

    public static FastInfinityCellInventory createInventory(ItemStack stack, ISaveProvider saveProvider) {
        Objects.requireNonNull(stack, "Cannot create cell inventory for null itemstack");
        if (!(stack.getItem() instanceof FastInfinityCell)) return null;
        return new FastInfinityCellInventory(stack, saveProvider);
    }

    public boolean hasDiskUUID() {
        return hasDiskUUID(stack);
    }

    public static boolean hasDiskUUID(ItemStack disk) {
        return disk.getItem() instanceof FastInfinityCell && disk.getTag() != null && disk.getTag().hasUUID(DISK_ID);
    }

    public UUID getDiskUUID() {
        return hasDiskUUID() ? stack.getTag().getUUID(DISK_ID) : null;
    }

    public static ItemStack creativeCopy(ItemStack stack) {
        var store = FastCellStore.current();
        if (store == null || store.transfersPaused() || !hasDiskUUID(stack)) return ItemStack.EMPTY;
        var source = store.open(stack.getTag().getUUID(DISK_ID));
        if (source == null || source.failed) return ItemStack.EMPTY;
        var copy = stack.copy();
        if (source.contents.size() == 0) {
            copy.getOrCreateTag().remove(DISK_ID);
            copy.getOrCreateTag().remove("count");
        } else {
            var target = store.create();
            if (target == null) return ItemStack.EMPTY;
            target.contents.copyFrom(source.contents);
            target.dirty();
            copy.getOrCreateTag().putUUID(DISK_ID, target.id);
            copy.getOrCreateTag().putDouble("count", target.contents.total());
        }
        return copy;
    }

    /** Bounded compatibility view for callers of the original 128-bit API. */
    public Int128 getDisplayAmount(AEKey key) {
        BigInteger amount = getExactStoredAmount(key);
        return amount.bitLength() > 127 ? Int128.MAX_VALUE.copy() : Int128.fromBigInteger(amount);
    }

    @Override
    public BigInteger getExactStoredAmount(AEKey key) {
        var loaded = disk(false);
        return loaded == null ? BigInteger.ZERO : loaded.contents.exact(key);
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        var loaded = disk(true);
        if (loaded == null || !FastCellMounts.firstVisit(out, loaded)) return;
        if (store.isOwner()) loaded.contents.append(out);
        else loaded.contents.copyAvailable(out);
    }

    private boolean canMutate() {
        if (!available()) return false;
        if (store.isOwner()) return true;
        store.warnWorker();
        return false;
    }

    private void saveChanges() {
        disk.dirty();
        // Retire immediately, even if the drive defers persist(). Other copies must never
        // obtain access to items inserted after this stack was drained.
        if (disk.contents.size() == 0) {
            disk.retire();
            if (disk.id.equals(getDiskUUID())) {
                stack.getTag().remove(DISK_ID);
                stack.getTag().remove("count");
            }
            readIdentity();
            bind(null);
        }
        // A drive may defer persist() until its next save. One notification suffices until then.
        if (dirty) return;
        dirty = true;
        if (container == null) persist();
        else container.saveChanges();
    }

    private boolean canNest(AEItemKey item) {
        var tag = item.getTag();
        if (tag == null || !tag.contains(DISK_ID)) return true;
        if (!tag.hasUUID(DISK_ID)) return false;
        UUID id = tag.getUUID(DISK_ID);
        var nested = store.open(id);
        // A cleared UUID is permanently retired. Neither tooltip counts nor lack of
        // access to another owner's live inventory can prove that a cell is empty.
        return nested != null && nested.blank();
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
        if (amount <= 0 || what == null || mode == null || !available() || store.transfersPaused()) return 0;
        if (mode == Actionable.MODULATE && !canMutate()) return 0;
        if (what instanceof AEItemKey item && item.getItem() instanceof FastInfinityCell && !canNest(item)) return 0;

        var loaded = resolve(true);
        if (loaded == null || loaded.blank()) {
            if (loaded == null && !blankStack) return 0;
            if (mode == Actionable.SIMULATE) return amount;
            if (loaded != null && !loaded.id.equals(getDiskUUID())) return 0;
            var created = store.create();
            if (created == null) return 0;
            stack.getOrCreateTag().putUUID(DISK_ID, created.id);
            readIdentity();
            bind(created);
        } else if (loaded.failed || !loaded.access(this) || store.isOwner() && loaded.transferring) {
            return 0;
        }
        if (mode == Actionable.MODULATE) {
            disk.contents.insert(what, amount);
            saveChanges();
        }
        return amount;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
        if (amount <= 0 || what == null || mode == null || mode == Actionable.MODULATE && !canMutate()) return 0;
        var loaded = disk(true);
        if (loaded == null || store.transfersPaused() || loaded.failed || store.isOwner() && loaded.transferring) return 0;
        if (mode == Actionable.SIMULATE && NetworkExtractionSimulation.isActive()) {
            return NetworkExtractionSimulation.mounted(loaded, what, amount, requested -> loaded.contents.extract(what, requested, false));
        }
        long taken = loaded.contents.extract(what, amount, mode == Actionable.MODULATE);
        if (taken > 0 && mode == Actionable.MODULATE) saveChanges();
        return taken;
    }

    /** For one synchronous I/O port pass. No full KeyCounter copy is needed. */
    public Iterator<Object2LongMap.Entry<AEKey>> transferEntries() {
        if (!canMutate() || store.transfersPaused()) return Collections.emptyIterator();
        var loaded = disk(false);
        if (loaded == null || loaded.failed || loaded.transferring) return Collections.emptyIterator();
        return loaded.contents.transferEntries();
    }

    /**
     * Keep this UUID reserved through the callback. A partial acceptance must never
     * retire the source disk and assign a fresh UUID just to return the remainder.
     */
    public long transferTo(MEStorage destination, AEKey what, long amount, IActionSource source) {
        if (amount <= 0 || !canMutate() || store.transfersPaused()) return 0;
        var loaded = disk(false);
        if (loaded == null || loaded.failed || loaded.transferring) return 0;
        long offered = loaded.contents.extract(what, amount, false);
        if (offered == 0) return 0;
        long inserted;
        loaded.transferring = true;
        try {
            inserted = Math.min(offered, destination.insert(what, offered, Actionable.MODULATE, source));
        } finally {
            loaded.transferring = false;
        }
        if (inserted <= 0) return 0;
        loaded.contents.extract(what, inserted, true);
        saveChanges();
        return inserted;
    }

    public double getNbtItemCount() {
        return stack.getTag() == null ? 0 : stack.getTag().getDouble("count");
    }
}
