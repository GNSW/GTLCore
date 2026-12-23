package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import appeng.api.storage.MEStorage;

import java.util.List;

public record StorageGraphSnapshot(
                                   long topologyEpoch,
                                   long policyEpoch,
                                   int rawMountCount,
                                   int uniqueSourceCount,
                                   int aliasGroupCount,
                                   int opaqueSourceCount,
                                   int unverifiedAliasCount,
                                   List<Edge> edges,
                                   List<Source> sources,
                                   List<MEStorage> nodes,
                                   GraphStatus status,
                                   StorageTopology topology) {

    public StorageGraphSnapshot {
        edges = List.copyOf(edges);
        sources = List.copyOf(sources);
        nodes = List.copyOf(nodes);
    }

    /** A guarded child would disappear from this sample while its native mounts are in use. */
    public boolean hasBusyChild() {
        for (StorageReadGuard guard : topology.networks()) {
            if (guard != topology.root() && guard.gtlcore$mountsBusy()) return true;
        }
        return false;
    }

    public boolean requiresPhysicalCheck() {
        return !complete() || opaqueSourceCount != 0 || !topology.slotted().isEmpty();
    }

    public boolean complete() {
        return status == GraphStatus.COMPLETE;
    }
}
