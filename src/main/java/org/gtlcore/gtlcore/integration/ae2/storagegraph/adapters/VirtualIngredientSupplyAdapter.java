package org.gtlcore.gtlcore.integration.ae2.storagegraph.adapters;

import org.gtlcore.gtlcore.common.machine.VirtualIngredientSupplyMachine;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.SourceKind;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphAdapter;

import appeng.api.storage.MEStorage;

import java.util.List;

/** Every parked virtual ingredient is republished as an unlimited source, same shape as an infinity cell. */
public final class VirtualIngredientSupplyAdapter implements StorageGraphAdapter {

    @Override
    public Recognition recognize(MEStorage storage) {
        return storage instanceof VirtualIngredientSupplyMachine ? Recognition.INFINITE : Recognition.OPAQUE;
    }

    @Override
    public List<ChildEdge> children(MEStorage storage) {
        return List.of();
    }

    @Override
    public SourceKind sourceKind(MEStorage storage) {
        return SourceKind.INFINITE_EXACT;
    }
}
