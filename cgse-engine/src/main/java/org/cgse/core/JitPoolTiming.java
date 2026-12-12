// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashMap;
import java.util.Map;

/** Job-local output-pool busy intervals. Neither FIFO tickets nor admission sizes
 * identify a machine. Scores only break ties in the speculative ready queue. */
final class JitPoolTiming<K> {
    private static final int MAX_POOLS = 256;
    private final Map<K, Pool> pools = new HashMap<>();
    private boolean enabled, ticking;
    private long previousTick, now;

    private static final class Pool {
        long start = -1, mean;
        int samples;
    }

    void tick(long tick, boolean enabled) {
        if (!enabled && this.enabled) pools.clear();
        this.enabled = enabled;
        if (!enabled) return;
        if (!ticking || tick != previousTick) {
            ticking = true;
            previousTick = tick;
            if (now != Long.MAX_VALUE) now++;
        }
    }

    /** Start only on confirmed dispatch. Immediate synchronous receipts have duration zero. */
    void confirmed(Map<K, Long> outputs, Map<K, Long> outstanding) {
        if (!enabled || outputs.size() != 1) return;
        K key = outputs.keySet().iterator().next();
        if (pools.size() == MAX_POOLS && !pools.containsKey(key)) return;
        var pool = pools.computeIfAbsent(key, ignored -> new Pool());
        if (pool.start == -1) pool.start = now;
        if (!outstanding.containsKey(key)) drained(key);
    }

    void drained(K key) {
        if (!enabled) return;
        var pool = pools.get(key);
        if (pool == null || pool.start < 0) return;
        long duration = now - pool.start;
        pool.start = -1;
        pool.samples = Math.min(4, pool.samples + 1);
        pool.mean += (duration - pool.mean) / pool.samples;
    }

    long score(GraphRecipe<K> recipe) {
        if (!enabled || recipe.outputs().size() != 1) return 0;
        var pool = pools.get(recipe.outputs().keySet().iterator().next());
        return pool == null || pool.samples < 2 || pool.start >= 0 ? 0 : pool.mean;
    }
}
