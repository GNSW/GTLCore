package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.InventorySnapshot;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.SourceKind;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphSnapshot;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.me.storage.DriveWatcher;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One cursor per physical index and service, even across shared or cyclic subnetworks.
 * Any display filter or untracked source requires a fresh enumeration.
 */
public final class InventoryJournal {

    private final StorageGraphSnapshot graph;
    private final List<Cursor> drives;

    private InventoryJournal(StorageGraphSnapshot graph, List<Cursor> drives) {
        this.graph = graph;
        this.drives = drives;
    }

    public static InventoryJournal capture(StorageGraphSnapshot graph) {
        if (graph == null || graph.requiresPhysicalCheck() || graph.topology().hasDisplayFilter()) return null;
        List<Cursor> drives = new ArrayList<>();
        for (var source : graph.sources()) {
            if (source.kind() == SourceKind.VIRTUAL) continue;
            // The snapshot already groups a cell and all of its watchers by identity.
            var storage = source.physical();
            var cell = storage.getClass() == DriveWatcher.class ? ((DriveWatcher) storage).getCell() : storage;
            TerminalSourceIndex index;
            if (cell.getClass() == InfinityCellInventory.class) index = ((InfinityCellInventory) cell).sourceIndex();
            else if (cell.getClass() == FastInfinityCellInventory.class) index = ((FastInfinityCellInventory) cell).sourceIndex();
            else return null;
            drives.add(new Cursor(index));
        }
        return drives.isEmpty() ? null : new InventoryJournal(graph, drives);
    }

    /** Collect before mutating either AE2 table. A lost journal or a remount requires a full refresh. */
    public boolean refresh(StorageGraphSnapshot current, KeyCounter stacks, Object2LongMap<AEKey> amounts,
                           InventorySnapshot.Changes changes) {
        if (graph != current || graph.topology().hasDisplayFilter() ||
                ((TerminalDenseAccess) (Object) stacks).gtlcore$takeCounterMutation()) return false;
        Set<AEKey> dirty = null;
        long entries = 0;
        for (Cursor cursor : drives) {
            TerminalSourceIndex index = cursor.index;
            if (cursor.epoch != index.epoch()) return false;
            entries += index.size();
            if (index.revision() == cursor.revision) continue;
            if (dirty == null) dirty = new HashSet<>();
            Set<AEKey> keys = dirty;
            if (!index.changesSince(cursor.revision, id -> keys.add(index.key(id)))) return false;
        }
        if (dirty == null) return true;
        if ((long) dirty.size() * drives.size() > entries) return false;

        // Recompute totals for touched keys. Subtracting from a saturated long loses hidden stock.
        for (AEKey key : dirty) {
            long sum = 0;
            for (Cursor cursor : drives) {
                long value = cursor.index.amountOf(key);
                if (value >= Long.MAX_VALUE - sum) {
                    sum = Long.MAX_VALUE;
                    break;
                }
                sum += value;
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
        return true;
    }

    private static final class Cursor {

        private final TerminalSourceIndex index;
        private final long epoch;
        private long revision;

        Cursor(TerminalSourceIndex index) {
            this.index = index;
            this.epoch = index.epoch();
            this.revision = index.revision();
        }
    }
}
