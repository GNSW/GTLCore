// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.TreeSet;

/** One entry per runnable stage. Freeze each hint on insertion so a receipt cannot
 * mutate a tree key. Give the oldest runnable stage regular turns. */
final class JitFlowQueue {
    private record Entry(int node, long priority, long sequence) {}
    private static final Comparator<Entry> ORDER = Comparator.comparingLong(Entry::priority).reversed()
            .thenComparingLong(Entry::sequence).thenComparingInt(Entry::node);
    private LinkedHashMap<Integer, Entry> fifo;
    private TreeSet<Entry> ranked;
    private final boolean useRanks;
    // Most material events have a single subscriber. Allocate neither
    // index for that case, even on a chain with thousands of stages.
    private int single = -1;
    private long priority;
    private long sequence;
    private boolean preferFifo;
    private int bypasses;

    JitFlowQueue() { this(true); }

    JitFlowQueue(boolean useRanks) { this.useRanks = useRanks; }

    boolean isEmpty() { return single < 0 && (fifo == null || fifo.isEmpty()); }

    boolean fanOut() { return fifo != null && fifo.size() > 1; }

    void add(int node, long priority) {
        if (isEmpty()) {
            single = node;
            this.priority = priority;
            return;
        }
        if (single >= 0) {
            if (node == single) return;
            if (fifo == null) {
                fifo = new LinkedHashMap<>();
                if (useRanks) ranked = new TreeSet<>(ORDER);
            }
            insert(single, this.priority);
            single = -1;
        }
        insert(node, priority);
    }

    private void insert(int node, long priority) {
        var entry = new Entry(node, priority, sequence++);
        if (fifo.putIfAbsent(node, entry) == null && useRanks) ranked.add(entry);
    }

    // Same selection as poll, without consuming an age or fairness turn.
    int peek(boolean intelligent) {
        if (single >= 0) return single;
        if (fifo == null || fifo.isEmpty()) return -1;
        return select(intelligent, fifo.values().iterator().next()).node;
    }

    private Entry select(boolean intelligent, Entry oldest) {
        return useRanks && intelligent && !preferFifo ? ranked.first() : oldest;
    }

    int poll(boolean intelligent) {
        return poll(intelligent, false);
    }

    int pollProvider() {
        return poll(true, true);
    }

    private int poll(boolean intelligent, boolean sharedSlot) {
        if (single >= 0) {
            int node = single;
            single = -1;
            preferFifo = false;
            bypasses = 0;
            return node;
        }
        var oldest = fifo.values().iterator().next();
        var selected = select(intelligent, oldest);
        // Balance the number of ranked turns and the share reserved for
        // old waiters at a shared slot. Serve the oldest after ceil(sqrt(n))
        // bypasses. Ordinary arrival queues still alternate one for one.
        if (selected == oldest) {
            preferFifo = false;
            bypasses = 0;
        } else {
            bypasses++;
            preferFifo = !sharedSlot || (long) bypasses * bypasses >= fifo.size();
        }
        fifo.remove(selected.node);
        if (useRanks) ranked.remove(selected);
        return selected.node;
    }
}
