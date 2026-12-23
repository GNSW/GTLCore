package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.InventorySnapshot;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.SourceKind;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphManager;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphSnapshot;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StoragePoll;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageReadCheck;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters.DriveWatcherAdapter;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.me.storage.DriveWatcher;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One cursor per physical index and service, even across shared or cyclic subnetworks.
 * Unfiltered indexed cells report dirty keys. Other physical sources contribute a fresh,
 * deduplicated sample on every refresh, including changes made outside of the grid.
 */
public final class InventoryJournal {

    private final WeakReference<StorageGraphSnapshot> graph;
    private final BitSet filters;
    private final List<Cursor> drives = new ArrayList<>();
    private StoragePoll poll;

    private InventoryJournal(StorageGraphSnapshot graph) {
        this.graph = new WeakReference<>(graph);
        filters = graph.topology().displayFilters();
        var open = filters.isEmpty() ? null : graph.topology().unfilteredViews();
        int sources = 0;
        for (int position = 0; position < graph.sources().size(); position++) {
            var source = graph.sources().get(position);
            if (source.kind() == SourceKind.VIRTUAL) continue;
            sources++;
            if (source.kind() == SourceKind.OPAQUE || open != null && source.views().stream().noneMatch(open::contains)) continue;
            var storage = source.physical();
            var cell = storage.getClass() == DriveWatcher.class ? ((DriveWatcher) storage).getCell() : storage;
            if (!(cell instanceof IndexedStorageCell indexed)) continue;
            if (!DriveWatcherAdapter.finiteCell(cell.getClass()) && cell.getClass() != CircuitInfinityCellInventory.class) continue;
            TerminalSourceIndex index = indexed.gtlcore$sourceIndex();
            if (index != null) drives.add(new Cursor(position, indexed, index));
        }
        if (!drives.isEmpty() && drives.size() != sources) {
            var indexed = new BitSet(graph.sources().size());
            for (Cursor drive : drives) indexed.set(drive.position);
            poll = new StoragePoll(this.graph, indexed);
        }
    }

    public static InventoryJournal capture(StorageGraphSnapshot graph) {
        if (graph == null || !graph.complete()) return null;
        var journal = new InventoryJournal(graph);
        return journal.drives.isEmpty() ? null : journal;
    }

    public StoragePoll initialPoll() {
        return poll;
    }

    /** Null requests a fresh native scan. Nothing mutates either table until the sample is complete. */
    public StorageReadCheck refresh(StorageGraphSnapshot current, KeyCounter stacks, Object2LongMap<AEKey> amounts,
                                    InventorySnapshot.Changes changes) {
        if (current == null || graph.get() != current || !current.topology().filtersMatch(filters) ||
                ((TerminalDenseAccess) (Object) stacks).gtlcore$takeCounterMutation())
            return null;
        StoragePoll next = null;
        if (poll != null) {
            if (!poll.observed()) return null;
            long epoch = StorageGraphManager.topologyEpoch();
            next = poll.next(current);
            // A callback may remount a cell or enable a filter. Never splice observations
            // across topologies, and inspect cell revisions only AFTER the callbacks.
            if (!next.observed() || epoch != StorageGraphManager.topologyEpoch() ||
                    !current.topology().filtersMatch(filters) ||
                    ((TerminalDenseAccess) (Object) stacks).gtlcore$takeCounterMutation())
                return null;
        }
        Set<AEKey> dirty = null;
        long entries = 0;
        for (Cursor cursor : drives) {
            TerminalSourceIndex index = cursor.index;
            var cell = cursor.cell.get();
            if (cell == null || cell.gtlcore$sourceIndex() != index || cursor.epoch != index.epoch()) return null;
            entries += index.size();
            if (index.revision() == cursor.revision) continue;
            if (dirty == null) dirty = new HashSet<>();
            Set<AEKey> keys = dirty;
            if (!index.collectSince(cursor.revision, id -> keys.add(index.key(id)))) {
                if (next == null) return null;
                // No compaction since capture. Every previously visible key, including
                // a deletion, still has an ID. Refresh just this disk after a burst.
                for (int i = 0; i < index.size(); i++) keys.add(index.key(i));
            }
        }
        if (next != null) {
            if (dirty == null) dirty = new HashSet<>();
            next.collectChanges(poll, dirty);
        }
        if (dirty == null) return StorageReadCheck.NONE;
        KeyCounter indexed = null;
        if ((long) dirty.size() * drives.size() > entries) {
            if (next == null) return null;
            // Polling many distinct external keys should not multiply work by every
            // disk in the grid. Walk the smaller side of each intersection instead.
            indexed = new KeyCounter();
            KeyCounter sums = indexed;
            for (Cursor cursor : drives) cursor.index.forEachRequested(dirty, (key, value) -> addSaturated(sums, key, value));
        }

        // A saturated total cannot be updated by subtraction. Recompute touched keys
        // from each physical contribution, then apply the opaque lower bound once.
        for (AEKey key : dirty) {
            long sum = indexed == null ? indexedTotal(key) : indexed.get(key);
            if (next != null) {
                long known = next.known(key);
                sum = saturatedAdd(sum, known);
                sum = Math.max(sum, next.opaque(key));
            }
            if (amounts.getLong(key) != sum) changes.add(key, sum);
        }
        changes.forEach((key, amount) -> {
            if (amount == 0) stacks.remove(key);
            else stacks.set(key, amount);
        });
        changes.forEach((key, amount) -> {
            if (amount == 0) amounts.removeLong(key);
            else amounts.put(key, amount);
        });
        for (Cursor cursor : drives) cursor.revision = cursor.index.revision();
        poll = next;
        return next == null ? StorageReadCheck.NONE : next.check();
    }

    private long indexedTotal(AEKey key) {
        long sum = 0;
        for (Cursor cursor : drives) {
            long value = cursor.index.amountOf(key);
            sum = saturatedAdd(sum, value);
            if (sum == Long.MAX_VALUE) return sum;
        }
        return sum;
    }

    private static void addSaturated(KeyCounter out, AEKey key, long value) {
        long previous = out.get(key);
        if (previous > Long.MAX_VALUE - value) out.set(key, Long.MAX_VALUE);
        else out.add(key, value);
    }

    private static long saturatedAdd(long left, long right) {
        return left >= Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static final class Cursor {

        private final int position;
        private final WeakReference<IndexedStorageCell> cell;
        private final TerminalSourceIndex index;
        private final long epoch;
        private long revision;

        Cursor(int position, IndexedStorageCell cell, TerminalSourceIndex index) {
            this.position = position;
            this.cell = new WeakReference<>(cell);
            this.index = index;
            this.epoch = index.epoch();
            this.revision = index.revision();
        }
    }
}
