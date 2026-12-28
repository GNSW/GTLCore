// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.ToLongFunction;

/** Job-local output-pool busy intervals. Neither FIFO tickets nor admission sizes
 * identify a machine. These estimates cannot change physical authorization. */
final class JitPoolTiming<K> {
    private final Map<K, Pool> pools = new HashMap<>();
    private Map<K, Leg<K>> deliveries = Map.of();
    private Map<K, Fork> joins = Map.of();

    private static final class Slot {
        int members;
        boolean busy;
    }

    // Compare only heads of the same closed fork that actually share a
    // busy provider. Token equality need not mean machine identity.
    static final class Fork {
        final Map<Object, Slot> slots = new IdentityHashMap<>(2);
        int width;
        boolean measured;
        private long lastReturn, ordinary, ranked;
        private boolean rankByTail, priorRankByTail;

        // A subscriber keeps its score across a refill. Skip the interval
        // straddling a change of order. On mixed machines, a long tail can
        // revisit a busy provider and delay the whole fork if sent first.
        void replenish(long now) {
            if (lastReturn != 0 && now > lastReturn && priorRankByTail == rankByTail) {
                long interval = now - lastReturn;
                if (priorRankByTail) ranked = smooth(ranked, interval);
                else ordinary = smooth(ordinary, interval);
            }
            lastReturn = now;
            priorRankByTail = rankByTail;
            rankByTail = ranked < ordinary;
        }

        private static long smooth(long mean, long value) {
            return mean == 0 ? value : mean + (value - mean) / 2;
        }

        void reset() {
            measured = rankByTail = priorRankByTail = false;
            lastReturn = ordinary = ranked = 0;
        }
    }

    static final class Leg<K> {
        final K first;
        final Fork fork;
        private Object provider;
        private Slot slot;
        long returned, cost, previous;

        Leg(K first, Fork fork) {
            this.first = first;
            this.fork = fork;
            fork.width++;
        }

        void bind(Object token, boolean busy) {
            // Keep at most one live membership per head. A job may outlive
            // arbitrarily many replacements of the provider network.
            if (slot == null || provider != token) {
                detach();
                if (token == null) return;
                provider = token;
                slot = fork.slots.computeIfAbsent(token, k -> new Slot());
                slot.members++;
            }
            slot.busy |= busy;
        }

        private void detach() {
            if (slot != null && --slot.members == 0) fork.slots.remove(provider);
            slot = null;
            provider = null;
        }

        // The original single-machine rule needs no comparison wave.
        boolean competing() {
            return fork.measured && slot != null && slot.busy && slot.members > 1 &&
                    (slot.members == fork.width || fork.rankByTail);
        }

        void reset() {
            detach();
            fork.reset();
            previous = returned = cost = 0;
        }

        void finish(long now) {
            long delay = now - returned;
            if (returned == 0 || delay <= 0) return;
            // Several batches can finish after a single head return.
            // Smooth once per head by measuring every final receipt
            // against the same prior.
            fork.measured = true;
            cost = delay >= previous ? delay : previous + (delay - previous) / 4;
        }
    }

    void deliveries(Map<K, Leg<K>> links, Map<K, Fork> feeds) {
        deliveries = links;
        joins = feeds;
    }

    boolean hasDeliveries() { return !deliveries.isEmpty(); }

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
        long waitUntil, largest;
        boolean regular = true;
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
            deliveries.values().forEach(Leg::reset);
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
        for (K key : outputs.keySet()) confirmedKey(key, outstanding, ordinal, runs, remaining);
    }

    void confirmedKey(K key, Map<K, Long> outstanding, int ordinal, long runs, long remaining) {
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

    void drained(K key) {
        if (!enabled) return;
        var pool = pools.get(key);
        if (pool == null || pool.start < 0) return;
        long duration = now - pool.start;
        if (pool.single) pool.largest = Math.max(pool.largest, pool.runs);
        if (!pool.single || pool.samples != 0 && duration != pool.mean) pool.regular = false;
        pool.start = -1;
        if (!deliveries.isEmpty()) {
            var fork = joins.get(key);
            if (fork != null) fork.replenish(now);
            var leg = deliveries.get(key);
            if (leg != null) {
                if (leg.first.equals(key)) {
                    leg.previous = leg.cost;
                    leg.returned = now;
                }
                else if (leg.returned != 0 && pools.get(leg.first).start < 0) leg.finish(now);
            }
        }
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

    boolean gather(K output, K input, long batch, long left, long unit,
                   ToLongFunction<K> forecast, boolean terminal) {
        var own = pools.get(output);
        if (own == null || !own.single || own.samples < 2 || own.start >= 0) return false;
        long goal;
        if (terminal) {
            // A partial grant now would turn one observed lot into two,
            // or leave more than one lot for the final grant. No projection
            // beyond that last lot and no assumption about unobserved capacity.
            goal = left <= own.largest ? left : left - own.largest;
            if (goal > own.largest || batch >= goal || !own.regular) return false;
        } else {
            goal = own.runs;
            if (goal <= batch || left % goal != 0) return false;
        }
        var source = pools.get(input);
        if (source == null || !source.single || source.start < 0 || source.samples < 2) return false;
        long eta = source.mean - (now - source.start);
        if (eta < 0 || eta >= own.mean || forecast.applyAsLong(input) / unit < (terminal ? left : goal)) return false;
        if (terminal ? !source.regular : eta >= GraphJobRuntime.PROVIDER_RETRY_TICKS) return false;
        // Partial receipts and new upstream flights cannot renew the window.
        if (own.waitUntil == 0) own.waitUntil = JitShadowPlanner.plus(now, eta + 1);
        return now < own.waitUntil;
    }

    private Leg<K> head(GraphRecipe.Dispatch<K> ports) {
        if (ports.outputs().size() != 1) return null;
        K key = ports.outputs().get(0).key();
        var leg = deliveries.get(key);
        return leg != null && leg.first.equals(key) ? leg : null;
    }

    void bound(GraphRecipe.Dispatch<K> ports, Object token, boolean busy) {
        var leg = head(ports);
        if (enabled && leg != null) leg.bind(token, busy);
    }

    long delivery(GraphRecipe<K> recipe) {
        var leg = head(recipe.dispatch());
        if (leg == null || !leg.competing()) return 0;
        // Zero selects the ordinary ranking. A direct leg gets the
        // smallest positive score when competing with a longer chain.
        return Math.max(1, leg.cost);
    }

    long score(GraphRecipe<K> recipe) {
        if (!enabled) return 0;
        long slowest = 0;
        var outputs = recipe.dispatch().outputs();
        for (int i = 0; i < outputs.size(); i++) {
            var pool = pools.get(outputs.get(i).key());
            if (pool != null && pool.samples >= 2 && pool.start < 0) slowest = Math.max(slowest, pool.mean);
        }
        return slowest;
    }
}
