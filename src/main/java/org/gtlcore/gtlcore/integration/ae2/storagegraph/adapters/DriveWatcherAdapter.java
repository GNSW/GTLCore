package org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters;

import org.gtlcore.gtlcore.integration.ae2.storage.CircuitInfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.FastInfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storage.InfinityCellInventory;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.SourceKind;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphAdapter;

import appeng.api.storage.MEStorage;
import appeng.me.cells.BasicCellInventory;
import appeng.me.storage.DriveWatcher;

import java.util.List;

public final class DriveWatcherAdapter implements StorageGraphAdapter {

    public static boolean finiteCell(Class<?> type) {
        return type == BasicCellInventory.class || type == InfinityCellInventory.class ||
                type == FastInfinityCellInventory.class;
    }

    @Override
    public Recognition recognize(MEStorage storage) {
        if (storage.getClass() == CircuitInfinityCellInventory.class) return Recognition.INFINITE;
        return storage.getClass() == DriveWatcher.class || finiteCell(storage.getClass()) ?
                Recognition.FINITE_LEAF : Recognition.OPAQUE;
    }

    @Override
    public List<ChildEdge> children(MEStorage storage) {
        return List.of();
    }

    @Override
    public SourceKind sourceKind(MEStorage storage) {
        var cell = storage.getClass() == DriveWatcher.class ? ((DriveWatcher) storage).getCell() : storage;
        return cell.getClass() == CircuitInfinityCellInventory.class ? SourceKind.INFINITE_EXACT : SourceKind.FINITE;
    }
}
