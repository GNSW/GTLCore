// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;
import java.util.function.Predicate;

/** One resumable backward walk over source ordinals. At most one producer
 * is scored per visit. A private ranking never removes a canonical source. */
final class GraphSourceAssignment<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount;
    private final Map<K, Long> stock, seeds;
    private final Iterator<K> seedKeys;
    private final Predicate<K> leaf;
    private final Set<String> excluded;
    private final Map<K, Set<String>> tried;
    private final Map<K, GraphRecipe<K>> hints;
    private final boolean force, byCost, batches;
    private final PlanningBudget budget;
    private final Map<K, Long> demand = new HashMap<>();
    private final Deque<K> pending = new ArrayDeque<>();
    private final Map<K, Integer> choices = new LinkedHashMap<>();
    private K key;
    private long memory, needed;
    private GraphRecipe<K> chosen, hint;
    private GraphSourceRanking.Score best;
    private Set<String> skipped;
    private Iterator<GraphRecipe<K>> producers;
    private int index, ordinal;
    private boolean multipleSources, done, failed;

    GraphSourceAssignment(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                          Set<K> seedKeys, Map<K, Long> seeds, Predicate<K> leaf, Set<String> excluded,
                          Map<K, Set<String>> tried, Map<K, GraphRecipe<K>> hints,
                          boolean force, boolean byCost, boolean batches, PlanningBudget budget) {
        this.compiler = compiler;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.seedKeys = seedKeys.iterator();
        this.seeds = seeds;
        this.leaf = leaf;
        this.excluded = excluded;
        this.tried = tried;
        this.hints = hints;
        this.force = force;
        this.byCost = byCost;
        this.batches = batches;
        this.budget = budget;
    }

    boolean step(GraphSourceRanking<K> ranking) {
        if (done) return true;
        budget.check();
        if (memory == 0 && !require(target, amount)) return done = true;
        if (seedKeys.hasNext()) {
            K next = seedKeys.next();
            if (!require(next, seeds.getOrDefault(next, 1L))) return done = true;
            return false;
        }
        if (producers == null) {
            if (pending.isEmpty()) return done = true;
            key = pending.removeFirst();
            if (leaf.test(key)) return false;
            var sources = compiler.producers(key);
            multipleSources |= sources.size() > 1;
            needed = Math.max(1, demand.get(key) - (force && target.equals(key) ? 0 : stock.getOrDefault(key, 0L)));
            producers = sources.iterator();
            index = ordinal = 0;
            chosen = null;
            best = null;
            hint = hints.get(key);
            skipped = tried.getOrDefault(key, Set.of());
        }
        if (producers.hasNext()) {
            var option = producers.next();
            if (excluded.contains(option.id())) return false;
            int current = index++;
            if (skipped.contains(option.id())) return false;
            if (option == hint) {
                chosen = option;
                ordinal = current;
            } else if (ranking != null) {
                var score = ranking.score(key, option, byCost, needed, batches);
                if (best == null || score.compareTo(best) < 0) {
                    best = score;
                    chosen = option;
                    ordinal = current;
                }
                return false;
            } else {
                if (chosen == null) {
                    chosen = option;
                    ordinal = current;
                }
                if (hint != null) return false;
            }
        }
        producers = null;
        if (chosen == null) return false;
        if (ordinal != 0) choices.put(key, ordinal);
        long output = Math.max(1, chosen.executionOutputs().getOrDefault(key, 0L) - chosen.inputs().getOrDefault(key, 0L));
        long runs = needed / output + (needed % output == 0 ? 0 : 1);
        for (var input : chosen.inputs().entrySet()) {
            budget.check();
            // Saturation only ranks sources. The model and physical replay use exact amounts.
            long estimate = runs > Long.MAX_VALUE / input.getValue() ? Long.MAX_VALUE : runs * input.getValue();
            if (!require(input.getKey(), estimate)) return done = true;
        }
        return false;
    }

    private boolean require(K next, long count) {
        if (!demand.containsKey(next)) {
            if (!budget.tryReserve(320)) { failed = true; return false; }
            memory += 320;
            pending.addLast(next);
        }
        demand.merge(next, count, Math::max);
        return true;
    }

    boolean multipleSources() { return multipleSources; }

    Map<K, Integer> result() { return done && !failed ? choices : null; }

    long bytes() { return memory; }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
        done = true;
    }
}
