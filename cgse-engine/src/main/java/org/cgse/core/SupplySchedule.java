// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Try to attain propagated supply bounds. Reverse activation order means all
 * consumers already placed their claims before a finite supplier is visited.
 * Independent upper bounds may double-spend shared stock, so subtract existing
 * claims before assigning another batch. A miss has no proof value.
 */
final class SupplySchedule<K> implements AutoCloseable {
    private final Map<K, BigInteger> upper, produced;
    private final Set<String> excluded;
    private final List<GraphRecipe<K>> exits;
    private final Map<K, Long> stock;
    private final List<Source<K>> activated;
    private final PlanningBudget budget;
    private final Map<K, BigInteger> demand = new LinkedHashMap<>();
    private final Deque<PlanStep> ordered = new ArrayDeque<>();
    private final Map<String, GraphRecipe<K>> chosen = new LinkedHashMap<>();

    // start is the first position of a topological wave, not a depth cutoff.
    record Source<K>(GraphRecipe<K> recipe, BigInteger runs, int start) {}
    private record Offer<K>(GraphRecipe<K> recipe, double share) {}
    private final PriorityQueue<Offer<K>> pending = new PriorityQueue<>(this::compare);
    private int cursor, open, first;
    private long bytes;

    private int compare(Offer<K> a, Offer<K> b) {
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        int order = Double.compare(b.share(), a.share());
        if (order != 0) return order;
        order = Integer.compare(b.recipe().inputs().size(), a.recipe().inputs().size());
        if (order != 0) return order;
        return a.recipe().id().compareTo(b.recipe().id());
    }

    SupplySchedule(List<Source<K>> activated, Map<K, BigInteger> upper, Map<K, BigInteger> produced,
                   List<GraphRecipe<K>> exits, Set<String> excluded, Map<K, Long> stock,
                   K target, BigInteger required, PlanningBudget budget, long bytes) {
        this.activated = activated;
        this.upper = upper;
        this.exits = exits;
        this.excluded = excluded;
        this.produced = produced;
        this.stock = stock;
        this.budget = budget;
        this.bytes = bytes;
        this.cursor = activated.size() + exits.size();
        adjust(target, required);
    }

    private void adjust(K key, BigInteger delta) {
        BigInteger held = PlanningInventory.exactAmount(stock, key);
        BigInteger before = demand.getOrDefault(key, BigInteger.ZERO);
        BigInteger after = before.add(delta);
        if (before.compareTo(held) > 0) open--;
        if (after.compareTo(held) > 0) open++;
        demand.put(key, after);
    }

    private void offer(Source<K> source) {
        // Order suppliers by their share of the attainable output for
        // each requested product. Approximation changes ordering only.
        double score = 0;
        boolean needed = false;
        for (var entry : source.recipe().outputs().entrySet()) {
            budget.check();
            K key = entry.getKey();
            BigInteger due = demand.get(key);
            if (due == null) continue;
            BigInteger gap = due.subtract(PlanningInventory.exactAmount(stock, key));
            if (gap.signum() <= 0) continue;
            needed = true;
            BigInteger total = produced.get(key);
            BigInteger part = source.runs().multiply(BigInteger.valueOf(entry.getValue()));
            int shift = Math.max(0, total.bitLength() - 64);
            score += part.shiftRight(shift).doubleValue() / total.shiftRight(shift).doubleValue();
        }
        if (needed) pending.add(new Offer<>(source.recipe(), score));
    }

    boolean step() {
        if (open == 0 || cursor == 0 && pending.isEmpty()) return true;
        budget.check();
        GraphRecipe<K> recipe;
        if (cursor > activated.size()) {
            recipe = exits.get(--cursor - activated.size());
            if (excluded.contains(recipe.id()) || !recipe.configurationInputs().isEmpty()) return false;
        } else if (cursor == first && !pending.isEmpty()) {
            recipe = pending.remove().recipe();
        } else {
            Source<K> source = activated.get(--cursor);
            first = source.start();
            if (first < cursor || !pending.isEmpty()) {
                offer(source);
                return false;
            }
            recipe = source.recipe();
        }
        BigInteger runs = BigInteger.ZERO;
        for (var entry : recipe.outputs().entrySet()) {
            budget.check();
            K key = entry.getKey();
            BigInteger due = demand.get(key);
            if (due == null) continue;
            BigInteger gap = due.subtract(PlanningInventory.exactAmount(stock, key));
            if (gap.signum() > 0) runs = runs.max(CheckedAmounts.ceilDiv(gap, BigInteger.valueOf(entry.getValue())));
        }
        if (runs.signum() == 0) return false;
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            K key = input.getKey();
            BigInteger limit = upper.get(key);
            if (limit == null) {
                limit = produced.getOrDefault(key, BigInteger.ZERO).add(PlanningInventory.exactAmount(stock, key));
            }
            BigInteger room = limit.subtract(demand.getOrDefault(key, BigInteger.ZERO));
            runs = runs.min(room.divide(BigInteger.valueOf(input.getValue())));
            if (runs.signum() <= 0) return false;
        }
        for (var entry : recipe.inputs().entrySet()) {
            budget.check();
            adjust(entry.getKey(), runs.multiply(BigInteger.valueOf(entry.getValue())));
        }
        for (var entry : recipe.outputs().entrySet()) {
            budget.check();
            adjust(entry.getKey(), runs.multiply(BigInteger.valueOf(-entry.getValue())));
        }
        chosen.put(recipe.id(), recipe);
        ordered.addFirst(PlanStep.batch(recipe.id(), runs));
        return open == 0;
    }

    boolean funded() { return open == 0 && !ordered.isEmpty(); }
    PlanStep steps() { return new PlanStep.Sequence(List.copyOf(ordered)); }
    Map<String, GraphRecipe<K>> bindings() { return chosen; }

    @Override public void close() {
        budget.release(bytes);
        bytes = 0;
    }
}
