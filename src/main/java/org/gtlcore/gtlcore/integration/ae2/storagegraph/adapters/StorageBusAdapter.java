package org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters;

import org.gtlcore.gtlcore.integration.ae2.storagegraph.EdgeKind;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.SourceKind;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphAdapter;

import appeng.api.storage.MEStorage;
import appeng.me.storage.MEInventoryHandler;

import java.util.List;

public final class StorageBusAdapter implements StorageGraphAdapter {

    @Override
    public Recognition recognize(MEStorage storage) {
        return nativeHandler(storage.getClass()) ? Recognition.FILTER_WRAPPER : Recognition.OPAQUE;
    }

    public static boolean nativeHandler(Class<?> type) {
        return type == MEInventoryHandler.class ||
                type.getName().equals("appeng.parts.storagebus.StorageBusPart$StorageBusInventory") ||
                type.getName().equals("com.glodblock.github.extendedae.common.parts.base.PartSpecialStorageBus$StorageBusInventory");
    }

    @Override
    public List<ChildEdge> children(MEStorage storage) {
        return AdapterChildren.of(storage, EdgeKind.DELEGATE);
    }

    @Override
    public SourceKind sourceKind(MEStorage storage) {
        return SourceKind.OPAQUE;
    }
}
