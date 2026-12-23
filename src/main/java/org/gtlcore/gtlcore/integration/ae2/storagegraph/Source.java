package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import appeng.api.storage.MEStorage;

import java.util.List;

/** A physical identity and its distinct leaf facades. Visibility belongs to the graph, not the identity. */
public record Source(SourceId id, SourceKind kind, MEStorage physical, List<MEStorage> views) {

    public Source {
        views = List.copyOf(views);
    }

    public long identityHash() {
        return System.identityHashCode(physical);
    }
}
