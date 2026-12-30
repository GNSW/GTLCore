// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashMap;
import java.util.Map;
import java.util.function.ToLongFunction;

/** Job-local output-pool busy intervals. Neither FIFO tickets nor admission sizes
 * identify a machine. These estimates cannot change physical authorization. */
final class JitPoolTiming<K> {
    private final Map<K, Pool> pools = new HashMap<>();
    private boolean enabled, ticking;
    private JitShadowPlanner shadow;
    private Service[] services;

    // Several bindings can write the same key. Receipts then do not tell
    // us which binding is slow. Instead observe only the interval from
    // a busy preflight to a confirmed push while its inputs stay ready.
    private static final class Service {
        long blockedAt = -1, mean;
        int samples;

        void accepted(long now) {
            if (blockedAt >= 0 && now > blockedAt) {
                samples = Math.min(5, samples + 1);
                mean += (now - blockedAt - mean) / samples;
            }
            blockedAt = -1;
        }
    }
    private long previousTick, now;

    private static final class Pool {
        long start = -1, mean;
        int samples;
        boolean single;
        long waitUntil;
        int ordinal;
        long runs, remaining, previousLatency, previousBand, generation;
    }

    void shadow(JitShadowPlanner planner) { shadow = planner; }

    boolean enabled() { return enabled; }

    void advanceIdle(long last, long count) {
        if (!enabled) return;
        previousTick = last;
        now += Math.min(Long.MAX_VALUE - now, count);
    }

    void tick(long tick, boolean enabled) {
        if (!enabled && this.enabled) {
            pools.clear();
            services = null;
        }
        this.enabled = enabled;
        if (!enabled) return;
        if (!ticking || tick != previousTick) {
            ticking = true;
            previousTick = tick;
            if (now != Long.MAX_VALUE) now++;
        }
    }

    boolean tracking(int route) {
        return services != null && services[route] != null;
    }

    void served(int route, int count) {
        if (services == null) services = new Service[count];
        if (services[route] == null) services[route] = new Service();
        services[route].accepted(now);
    }

    void busy(int route) {
        if (tracking(route) && services[route].blockedAt < 0) services[route].blockedAt = now;
    }

    void unfunded(int route) {
        if (tracking(route)) services[route].blockedAt = -1;
    }

    long servicePressure(int route, long demand) {
        if (!tracking(route) || demand == 0) return demand;
        // A soft rank only. Add one sixteenth of a wave per observed
        // tick of contention, with a one-tick prior for an unmeasured route.
        long latency = Math.max(1, services[route].mean);
        return JitShadowPlanner.plus(demand, JitShadowPlanner.times(1 + (demand - 1) / 16, latency));
    }

    /** Start only on confirmed dispatch. Immediate synchronous receipts have duration zero. */
    void confirmed(Map<K, Long> outputs, Map<K, Long> outstanding) {
        confirmed(outputs, outstanding, -1, 0, 0);
    }

    void confirmed(Map<K, Long> outputs, Map<K, Long> outstanding, int ordinal, long runs, long remaining) {
        if (!enabled) return;
        for (K key : outputs.keySet()) {
            var pool = pools.computeIfAbsent(key, ignored -> new Pool());
            if (pool.start == -1) {
                pool.single = runs > 0;
                pool.waitUntil = 0;
                pool.start = now;
                pool.ordinal = ordinal;
                pool.runs = runs;
            } else {
                pool.single = false;
                if (pool.ordinal != ordinal) pool.ordinal = -1;
                pool.runs = JitShadowPlanner.plus(pool.runs, runs);
            }
            pool.remaining = remaining;
            if (!outstanding.containsKey(key)) drained(key);
        }
    }

    void drained(K key) {
        if (!enabled) return;
        var pool = pools.get(key);
        if (pool == null || pool.start < 0) return;
        long duration = now - pool.start;
        pool.start = -1;
        pool.samples = Math.min(4, pool.samples + 1);
        pool.mean += (duration - pool.mean) / pool.samples;
        if (shadow != null && duration > 0 && pool.ordinal >= 0 && pool.remaining > 0) {
            long waves = 1 + (pool.remaining - 1) / pool.runs;
            // A decrement on a million-run order need not copy an unchanged
            // observation. Refresh when the remaining wave count halves.
            long band = Long.highestOneBit(waves);
            long latency = Math.max(1, pool.mean);
            if (!shadow.needsSample(latency, pool.runs)) return;
            if (pool.generation != shadow.generation()) {
                pool.generation = shadow.generation();
                pool.previousLatency = pool.previousBand = 0;
            }
            if (shadow.observe(pool.ordinal, latency, waves, pool.previousLatency, pool.previousBand)) {
                pool.previousLatency = latency;
                pool.previousBand = band;
            }
        }
    }

    // Overlapping pushes give no evidence that a single grant covered the lot.
    boolean completedLot(K output, int ordinal, long runs) {
        var pool = pools.get(output);
        return pool != null && pool.single && pool.ordinal == ordinal && pool.start < 0 && pool.runs >= runs;
    }

    boolean gather(K output, K input, long batch, long left, long unit, ToLongFunction<K> forecast) {
        var own = pools.get(output);
        if (own == null || !own.single || own.samples < 2 || own.start >= 0 ||
                own.runs <= batch || left % own.runs != 0) return false;
        var source = pools.get(input);
        if (source == null || !source.single || source.start < 0 || source.samples < 2) return false;
        long eta = source.mean - (now - source.start);
        if (eta < 0 || eta >= GraphJobRuntime.PROVIDER_RETRY_TICKS || eta >= own.mean ||
                forecast.applyAsLong(input) / unit < own.runs) return false;
        // Partial receipts and new upstream flights cannot renew the window.
        if (own.waitUntil == 0) own.waitUntil = JitShadowPlanner.plus(now, eta + 1);
        return now < own.waitUntil;
    }

    long score(GraphRecipe<K> recipe) {
        if (!enabled) return 0;
        long slowest = 0;
        for (K key : recipe.executionOutputs().keySet()) {
            var pool = pools.get(key);
            if (pool != null && pool.samples >= 2 && pool.start < 0) slowest = Math.max(slowest, pool.mean);
        }
        return slowest;
    }
}
