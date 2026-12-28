// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Function;

/**
 * A private trial with one purchasable input. Group ordinary producers by
 * ingredient so two recipes cannot each spend the same stock. Maximize the
 * contribution of each independent stocked group, then cover the remainder
 * with the purchased group. Only a fully checked, improved bill is retained.
 */
final class RefillStockCover<K> extends RefillCover<K> {
    private enum Phase { SCAN, GROUP, SINGLE, PROBE, BIND, SUMMARY }
    private record Option<K>(List<GraphRecipe<K>> recipes, BigInteger first, PlanStep word) {}
    private final RefillProducerOrder<K>.Node node;
    private final Map<String, GraphRecipe<K>> bound;
    private final K purchased;
    private final Function<K, BigInteger> available;
    private final PlanningBudget budget;
    private final Set<String> ids = new HashSet<>();
    private final Map<K, List<RefillProducerOrder<K>.Source>> groups = new LinkedHashMap<>();
    private final List<GraphRecipe<K>> used = new ArrayList<>();
    private final List<PlanStep> steps = new ArrayList<>();
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private List<RefillProducerOrder<K>.Source> primary, group;
    private Iterator<K> keys;
    private K key;
    private BigInteger need, stock, price, low, high, probe, firstCount;
    private Option<K> selected;
    private RefillCover<K> child;
    private Phase phase = Phase.SCAN;
    private int at;
    private long memory;
    private boolean done;
    private PlanStep word;
    private SummaryComputation<K> computation;

    RefillStockCover(RefillProducerOrder<K>.Node node, Map<String, GraphRecipe<K>> bound, BigInteger need,
                     K purchased, Function<K, BigInteger> available, PlanningBudget budget) {
        this.node = node; this.bound = bound; this.need = need; this.purchased = purchased;
        this.available = available; this.budget = budget;
    }

    boolean step() {
        budget.checkpoint();
        if (done) return true;
        if (memory == 0) {
            long bytes = 4096L + 1536L * node.sources.size();
            if (bytes > budget.availableBytes() / 4 || !budget.tryReserve(bytes)) return done = true;
            memory = bytes;
        }
        if (phase == Phase.SUMMARY) return done = computation.step();
        if (child != null) {
            if (!child.step()) return false;
            var summary = child.summary();
            if (summary != null && (stock == null ? summary.required(key).compareTo(price) < 0 :
                    summary.required(key).compareTo(stock) <= 0)) {
                selected = new Option<>(child.bindings(), child.firstCount(), child.word());
                if (stock != null) low = summary.delta(node.key).min(need);
            } else if (stock != null) high = probe.subtract(BigInteger.ONE);
            child.close(); child = null;
            if (stock == null) phase = Phase.BIND;
            return false;
        }
        for (int i = 0; i < 32; i++) {
            budget.check();
            switch (phase) {
                case SCAN -> {
                    var source = node.sources.get(at++);
                    var recipe = source.recipe;
                    var existing = bound.get(recipe.id());
                    if (!RefillBatchCounts.ordinary(recipe, node.key) || !ids.add(recipe.id()) ||
                            existing != null && !existing.equals(recipe)) return done = true;
                    K raw = recipe.inputs().keySet().iterator().next();
                    groups.computeIfAbsent(raw, ignored -> new ArrayList<>()).add(source);
                    if (at == node.sources.size()) {
                        primary = groups.remove(purchased);
                        if (primary == null || groups.isEmpty()) return done = true;
                        keys = groups.keySet().iterator(); phase = Phase.GROUP;
                    }
                }
                case GROUP -> {
                    if (need.signum() == 0) {
                        word = FrozenPlanSteps.owned(steps);
                        computation = SummaryComputation.borrowed(word, recipes, budget);
                        phase = Phase.SUMMARY; return false;
                    }
                    key = keys.hasNext() ? keys.next() : purchased;
                    group = key.equals(purchased) ? primary : groups.get(key);
                    stock = key.equals(purchased) ? null : available.apply(key);
                    if (stock != null && stock.signum() == 0) break;
                    low = high = BigInteger.ZERO; selected = null; at = 0; phase = Phase.SINGLE;
                }
                case SINGLE -> {
                    var recipe = group.get(at++).recipe;
                    var cost = BigInteger.valueOf(recipe.inputs().get(key));
                    var amount = BigInteger.valueOf(recipe.outputs().get(node.key));
                    var runs = CheckedAmounts.ceilDiv(need, amount);
                    if (stock == null) {
                        var total = cost.multiply(runs);
                        if (selected == null || total.compareTo(price) < 0) {
                            price = total; select(recipe, runs);
                        }
                    } else {
                        // The fractional best rate bounds what any mix can
                        // deliver. A single-source run gives a real lower bound.
                        high = high.max(stock.multiply(amount).divide(cost).min(need));
                        runs = runs.min(stock.divide(cost));
                        var delivered = amount.multiply(runs).min(need);
                        if (delivered.compareTo(low) > 0) { low = delivered; select(recipe, runs); }
                    }
                    if (at == group.size()) { phase = Phase.PROBE; at = 0; }
                }
                case PROBE -> {
                    if (group.size() == 1 || stock != null && low.equals(high)) { phase = Phase.BIND; break; }
                    // Minimum input for a given demand is monotone. Search
                    // only between the integer witness and the fractional
                    // bound. A declined probe supplies no negative proof.
                    probe = stock == null ? need : low.add(high).add(BigInteger.ONE).shiftRight(1);
                    child = group.size() == 2 ? RefillPairCounts.sameInput(new RefillPairCounts.Choice<>(node.key,
                            group.get(0).recipe, group.get(1).recipe), probe, budget) :
                            RefillBatchMixture.create(node, group, bound, probe, budget);
                    if (child == null) phase = Phase.BIND;
                    else return false;
                }
                case BIND -> {
                    if (selected == null) { phase = Phase.GROUP; break; }
                    var recipe = selected.recipes.get(at++);
                    used.add(recipe); recipes.put(recipe.id(), recipe);
                    if (at == selected.recipes.size()) {
                        if (steps.isEmpty()) firstCount = selected.first;
                        steps.add(selected.word);
                        need = stock == null ? BigInteger.ZERO : need.subtract(low);
                        phase = Phase.GROUP;
                    }
                }
                default -> throw new IllegalStateException("Unexpected stock cover phase " + phase);
            }
        }
        return false;
    }

    private void select(GraphRecipe<K> recipe, BigInteger runs) {
        selected = new Option<>(List.of(recipe), runs, PlanStep.batch(recipe.id(), runs));
    }
    boolean exactSameInput() { return false; }
    boolean completeBatchCover() { return true; }
    List<GraphRecipe<K>> bindings() { return used; }
    BigInteger firstCount() { return firstCount; }
    PlanStep word() { return word; }
    SequenceSummary<K> summary() { return computation == null || !done ? null : computation.result(); }
    @Override public void close() {
        if (child != null) { child.close(); child = null; }
        if (computation != null) { computation.close(); computation = null; }
        budget.release(memory); memory = 0;
    }
}
