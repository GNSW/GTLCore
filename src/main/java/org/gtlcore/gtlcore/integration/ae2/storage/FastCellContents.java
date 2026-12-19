package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.utils.datastructure.Int128;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.AbstractObject2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Function;

/** Server-side contents shared by all AE2 wrappers for one mounted cell. */
final class FastCellContents {

    /** Keep the hot path allocation-free through 127 bits, promoting only on overflow. */
    private static final class Amount {

        private final Int128 value = Int128.ZERO();
        private BigInteger large;

        void set(BigInteger amount) {
            large = amount.bitLength() > 127 ? amount : null;
            if (large == null) value.set(amount.shiftRight(64).longValue(), amount.longValue());
        }

        void add(long delta) {
            if (large != null) {
                set(large.add(BigInteger.valueOf(delta)));
            } else if (value.add(delta).isNegative()) {
                // Extraction is bounded by the available amount, so only positive overflow can wrap.
                large = value.toBigInteger().add(BigInteger.ONE.shiftLeft(128));
            }
        }

        BigInteger exact() {
            if (large != null) return large;
            return value.getHigh() == 0 && value.getLow() >= 0 ? BigInteger.valueOf(value.getLow()) : value.toBigInteger();
        }

        long available() {
            return large == null ? value.longValue() : Long.MAX_VALUE;
        }

        double approximate() {
            return large == null ? value.doubleValue() : large.doubleValue();
        }
    }

    private static final class Slot {

        final long id;
        final AEKey key;
        final Amount amount = new Amount();
        int position;
        boolean fresh;
        boolean dirty;
        boolean displayDirty;

        Slot(long id, AEKey key, boolean fresh) {
            this.id = id;
            this.key = key;
            this.fresh = fresh;
        }
    }

    private final Object2ObjectOpenHashMap<AEKey, Slot> entries = new Object2ObjectOpenHashMap<>();
    private final List<Slot> live = new ArrayList<>();
    private final Amount total = new Amount();
    private final ArrayDeque<Slot> changes = new ArrayDeque<>();
    private final List<Slot> displayChanges = new ArrayList<>();
    private final Map<AEKey, BigInteger> overflow = new HashMap<>();
    private KeyCounter available;

    private record WorkerSnapshot(AEKey[] keys, long[] counts) {}

    private WorkerSnapshot workerSnapshot;
    private TerminalSourceIndex index;
    private long nextId = 1;
    private boolean snapshot;

    void load(Iterable<FastCellFile.Change> records, Function<CompoundTag, AEKey> decode) {
        for (var record : records) {
            restore(record.id(), decode.apply(record.key()), record.amount());
        }
    }

    void migrate(InfinityCellDataStorage legacy, Function<CompoundTag, AEKey> decode) throws IOException {
        if (!legacy.isFastCell || legacy.amounts.size() != legacy.stackKeys.size()) throw new IOException("Invalid legacy fast cell");
        for (int i = 0; i < legacy.amounts.size(); i++) {
            if (!(legacy.amounts.get(i) instanceof LongArrayTag tag) || tag.size() != 2) throw new IOException("Invalid legacy amount");
            long[] parts = tag.getAsLongArray();
            restore(nextId, decode.apply(legacy.stackKeys.getCompound(i)), new Int128(parts[0], parts[1]).toBigInteger());
        }
        // Older SIMULATE calls could assign a UUID to an empty stack. Migrate those to
        // a cleared marker too, so that no copy of that UUID can ever gain contents.
        if (live.isEmpty() && legacy.totalAmount != 0) throw new IOException("Legacy fast cell is missing its contents");
        snapshot = true;
    }

    void copyFrom(FastCellContents source) {
        for (Slot slot : source.live) {
            restore(nextId, slot.key, slot.amount.exact());
        }
        snapshot = true;
    }

    void restore(long id, AEKey key, BigInteger amount) {
        if (key == null || amount.signum() <= 0) throw new IllegalArgumentException("Unrecognized fast cell key or amount");
        nextId = Math.max(nextId, Math.incrementExact(id));
        Slot slot = entries.get(key);
        if (slot == null) {
            slot = new Slot(id, key, false);
            entries.put(key, slot);
            slot.amount.set(amount);
            activate(slot);
        } else {
            // Multiple older NBT representations may now normalize to the same AE key.
            slot.amount.set(slot.amount.exact().add(amount));
            snapshot = true;
        }
        if (amount.bitLength() < 64) total.add(amount.longValue());
        else total.set(total.exact().add(amount));
    }

    synchronized int size() {
        return live.size();
    }

    private void activate(Slot slot) {
        slot.position = live.size();
        live.add(slot);
    }

    private void deactivate(Slot slot) {
        Slot last = live.remove(live.size() - 1);
        if (last != slot) {
            last.position = slot.position;
            live.set(last.position, last);
        }
    }

    // Server thread only. Draining backwards keeps the unvisited prefix stable on
    // swap-removal, even if a destination skipped some variants. Never expose a mutable slot.
    Iterator<Object2LongMap.Entry<AEKey>> transferEntries() {
        return new Iterator<>() {

            int next = live.size();

            @Override
            public boolean hasNext() {
                return next > 0 && !live.isEmpty();
            }

            @Override
            public Object2LongMap.Entry<AEKey> next() {
                if (!hasNext()) throw new NoSuchElementException();
                next = Math.min(next, live.size()) - 1;
                Slot slot = live.get(next);
                return new AbstractObject2LongMap.BasicEntry<>(slot.key, slot.amount.available());
            }
        };
    }

    double total() {
        return total.approximate();
    }

    synchronized BigInteger exact(AEKey key) {
        Slot slot = entries.get(key);
        return slot == null ? BigInteger.ZERO : slot.amount.exact();
    }

    synchronized void insert(AEKey key, long amount) {
        Slot slot = entries.get(key);
        if (slot == null) {
            slot = new Slot(nextId++, key, true);
            entries.put(key, slot);
        }
        if (slot.amount.available() == 0) activate(slot);
        change(slot, amount);
    }

    synchronized long extract(AEKey key, long requested, boolean modulate) {
        Slot slot = entries.get(key);
        if (slot == null) return 0;
        long taken = Math.min(requested, slot.amount.available());
        if (modulate && taken > 0) {
            change(slot, -taken);
            if (slot.amount.available() == 0) deactivate(slot);
        }
        return taken;
    }

    private void change(Slot slot, long delta) {
        workerSnapshot = null;
        slot.amount.add(delta);
        total.add(delta);
        if (!slot.dirty) {
            slot.dirty = true;
            changes.add(slot);
        }
        if (available != null && !slot.displayDirty) {
            slot.displayDirty = true;
            displayChanges.add(slot);
        }
    }

    // Worker reads never update the server's lazy terminal caches or share a mutable counter.
    void copyAvailable(KeyCounter out) {
        WorkerSnapshot snapshot = workerSnapshot();
        for (int i = 0; i < snapshot.keys.length; i++) out.add(snapshot.keys[i], snapshot.counts[i]);
    }

    // Keep AE2 aggregation and any addon callbacks outside the inventory lock.
    private synchronized WorkerSnapshot workerSnapshot() {
        if (workerSnapshot != null) return workerSnapshot;
        var keys = new AEKey[live.size()];
        var counts = new long[live.size()];
        for (int i = 0; i < live.size(); i++) {
            Slot slot = live.get(i);
            keys[i] = slot.key;
            counts[i] = slot.amount.available();
        }
        return workerSnapshot = new WorkerSnapshot(keys, counts);
    }

    void append(KeyCounter out) {
        if (available == null) {
            available = TerminalDisplayRead.newSourceCounter();
            index = new TerminalSourceIndex();
            for (Slot slot : live) updateDisplay(slot);
        } else if (!displayChanges.isEmpty()) {
            for (Slot slot : displayChanges) updateDisplay(slot);
            displayChanges.clear();
        }
        if (TerminalDisplayRead.tracks(out)) TerminalDisplayRead.append(out, available, overflow, index);
        else out.addAll(available);
    }

    private void updateDisplay(Slot slot) {
        slot.displayDirty = false;
        long count = slot.amount.available();
        BigInteger exact = count == Long.MAX_VALUE ? slot.amount.exact() : null;
        if (exact != null && exact.bitLength() <= 63) exact = null;
        if (count == 0) available.remove(slot.key);
        else available.set(slot.key, count);
        if (exact != null) overflow.put(slot.key, exact);
        else overflow.remove(slot.key);
        index.set(slot.key, count, exact);
    }

    boolean needsSnapshot() {
        return snapshot;
    }

    boolean changed() {
        return snapshot || !changes.isEmpty();
    }

    void retrySnapshot() {
        snapshot = true;
    }

    /** Freeze only dirty IDs. The IO thread never sees live counters, AE keys, or item stacks. */
    synchronized List<FastCellFile.Change> drain(int limit) {
        int size = live.size();
        // The journal replaces a drained disk with one marker. Building per-key
        // deletion records here would stall the server only to discard the batch.
        if (size == 0) {
            entries.clear();
            changes.clear();
            displayChanges.clear();
            available = null;
            index = null;
            overflow.clear();
            snapshot = false;
            return List.of();
        }
        // Migration and recovery must replace the original atomically. Ordinary writes are bounded.
        int count = snapshot ? changes.size() : Math.min(limit, changes.size());
        var records = new ArrayList<FastCellFile.Change>(snapshot ? size : count);
        var iterator = snapshot ? live.iterator() : changes.iterator();
        for (int i = 0, n = snapshot ? size : count; i < n; i++) {
            Slot slot = iterator.next();
            boolean removed = slot.amount.available() == 0;
            if (removed && (snapshot || slot.fresh)) continue;
            CompoundTag key = snapshot || slot.fresh ? slot.key.toTagGeneric() : null;
            records.add(new FastCellFile.Change(slot.id, key, slot.amount.exact()));
        }
        for (int i = 0; i < count; i++) {
            Slot slot = changes.removeFirst();
            if (slot.amount.available() == 0) entries.remove(slot.key);
            slot.fresh = slot.dirty = false;
        }
        // A closed terminal must not keep an unbounded history of removed variants alive.
        if (displayChanges.size() > 4096 && displayChanges.size() > size) {
            available = null;
            index = null;
            overflow.clear();
            for (Slot slot : displayChanges) slot.displayDirty = false;
            displayChanges.clear();
        }
        snapshot = false;
        return records;
    }
}
