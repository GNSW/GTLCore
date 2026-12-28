// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/**
 * Delivery position in one writer/reader's append-only fact stream.
 * Only a checked, rejected or explicitly unsupported entry can be retired.
 * Workspace pressure parks this transfer, not the underlying search.
 */
class CountFactCursor {
    int next;
    private Object source, peer;
    private CountModelViews.View target;
    private boolean writing;
    private long waiting;
    private CountProof.Journal certified;

    CountFactCursor() {}
    CountFactCursor(int next) { this.next = next; }

    // A journal can serve several models. Its identity cannot authenticate
    // a pending row, or the offset, on a different model or destination.
    void bind(Object stream, CountModelViews.View view, Object endpoint, boolean publishing) {
        if (source == null) {
            source = stream;
            target = view;
            peer = endpoint;
            writing = publishing;
        } else if (source != stream || target != view || peer != endpoint || writing != publishing) {
            throw new IllegalArgumentException("Foreign fact stream");
        }
    }

    boolean ready(int end, PlanningBudget budget) {
        if (next >= end || waiting > budget.availableBytes()) return false;
        waiting = 0;
        return true;
    }

    void advance() {
        certified = null;
        next++;
    }

    boolean recorded(CountProof.Journal journal) {
        return journal != null && certified == journal;
    }

    void recordedAt(CountProof.Journal journal) { certified = journal; }

    boolean waiting() { return waiting != 0; }

    void includeScratch(long bytes) {
        if (waiting()) waiting += bytes;
    }

    boolean reserve(PlanningBudget budget, long bytes, int share) {
        if (bytes <= budget.availableBytes() / share && budget.tryReserve(bytes)) return true;
        waiting = bytes * share;
        return false;
    }
}
