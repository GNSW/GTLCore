package org.gtlcore.gtlcore.integration.ae2;

import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageReadCheck;

/** Advances after every completed inventory sample, including samples with no quantity changes. */
public interface InventorySnapshotVersion {

    long gtlcore$inventorySnapshotVersion();

    default StorageReadCheck gtlcore$physicalCheck() {
        return StorageReadCheck.NONE;
    }

    /** Capture on the server thread after refreshing AE's inventory cache. */
    InventorySnapshot gtlcore$inventorySnapshot();
}
