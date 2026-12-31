// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optional minimum-input cover for ordinary sources of one material. */
final class RefillBatchMixture<K> extends RefillCover<K> {
    private enum Phase { SCAN, SEARCH, BUILD, SUMMARY }
    private final RefillProducerOrder<K>.Node node;
    private final List<RefillProducerOrder<K>.Source> sources;
    private final Map<String, GraphRecipe<K>> bound;
    private final PlanningBudget budget;
    private final int size;
    private final InputLotCover<K> cover;
    private final CountSplitTrail splits;
    private BigInteger uncovered;
    private final boolean mixed;
    private final Set<String> ids = new HashSet<>();
    private final List<GraphRecipe<K>> used = new ArrayList<>();
    private final List<PlanStep> steps = new ArrayList<>();
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private BigInteger firstCount;
    private int at;
    private boolean done;
    private Phase phase = Phase.SCAN;
    private long memory;
    private PlanStep word;
    private SummaryComputation<K> computation;

    static <K> RefillBatchMixture<K> create(RefillProducerOrder<K>.Node node, Map<String, GraphRecipe<K>> bound,
                                            BigInteger need, PlanningBudget budget) {
        if (node.sources.isEmpty() || need.signum() <= 0) return null;
        return new RefillBatchMixture<>(node, bound, need, null, key -> BigInteger.ZERO, budget);
    }

    RefillBatchMixture(RefillProducerOrder<K>.Node node, Map<String, GraphRecipe<K>> bound,
                       BigInteger need, K purchase, java.util.function.Function<K, BigInteger> available,
                       PlanningBudget budget) {
        this(node, bound, need, purchase, available, null, budget);
    }

    RefillBatchMixture(RefillProducerOrder<K>.Node node, Map<String, GraphRecipe<K>> bound,
                       BigInteger need, CountSplitTrail splits, PlanningBudget budget) {
        this(node, bound, need, null, null, splits, budget);
    }

    private RefillBatchMixture(RefillProducerOrder<K>.Node node, Map<String, GraphRecipe<K>> bound,
                       BigInteger need, K purchase, java.util.function.Function<K, BigInteger> available,
                       CountSplitTrail splits, PlanningBudget budget) {
        this.node = node; this.bound = bound; this.budget = budget;
        this.sources = node.sources; size = sources.size();
        mixed = purchase != null;
        this.splits = splits;
        uncovered = need;
        cover = splits == null ? new InputLotCover<>(need, purchase, available, budget) : null;
    }

    private boolean scan(int i) {
        var recipe = sources.get(i).recipe;
        var existing = bound.get(recipe.id());
        if (!ids.add(recipe.id()) || existing != null && !existing.equals(recipe)) return false;
        // A count split needs a positive lot and distinct bindings. Unlike
        // one-input price propagation it keeps every input and coproduct in
        // the physical summary, including reusable stock.
        if (splits != null) return !recipe.batchSensitiveInputs()
                && recipe.outputs().getOrDefault(node.key, 0L) > recipe.inputs().getOrDefault(node.key, 0L);
        if (!RefillBatchCounts.ordinary(recipe, node.key)) return false;
        var port = recipe.inputs().entrySet().iterator().next();
        return cover.add(port.getKey(), BigInteger.valueOf(recipe.outputs().get(node.key)),
                BigInteger.valueOf(port.getValue())) && (mixed || !cover.multiple());
    }

    boolean step() {
        budget.checkpoint();
        if (done) return true;
        if (phase == Phase.SUMMARY) return done = computation.step();
        if (memory == 0 && !reserve(4096L + 1024L * size)) return done = true;
        do {
            if (phase != Phase.SEARCH) budget.check();
            switch (phase) {
                case SCAN -> {
                    if (!scan(at++)) return done = true;
                    if (at == size) {
                        at = 0;
                        phase = splits == null ? Phase.SEARCH : Phase.BUILD;
                    }
                }
                case SEARCH -> {
                    if (!cover.step()) return false;
                    if (!cover.complete() || !mixed && !cover.improved()) return done = true;
                    phase = Phase.BUILD;
                    at = 0;
                }
                case BUILD -> {
                    var runs = splits == null ? cover.count(at) : nextCount();
                    if (runs.signum() > 0) {
                        var recipe = sources.get(at).recipe;
                        if (used.isEmpty()) firstCount = runs;
                        used.add(recipe); recipes.put(recipe.id(), recipe);
                        steps.add(PlanStep.batch(recipe.id(), runs));
                    }
                    if (++at == size) {
                        word = FrozenPlanSteps.owned(steps);
                        computation = SummaryComputation.borrowed(word, recipes, budget);
                        phase = Phase.SUMMARY; return false;
                    }
                }
                default -> throw new IllegalStateException("Unexpected cover phase " + phase);
            }
        } while (budget.continueTurn());
        return false;
    }

    private BigInteger nextCount() {
        if (uncovered.signum() <= 0) return BigInteger.ZERO;
        var r = sources.get(at).recipe;
        var output = BigInteger.valueOf(r.outputs().get(node.key) - r.inputs().getOrDefault(node.key, 0L));
        var capacity = CheckedAmounts.ceilDiv(uncovered, output);
        var count = at + 1 == size ? capacity : splits.choose(capacity);
        uncovered = uncovered.subtract(output.multiply(count));
        return count;
    }

    private boolean reserve(long bytes) {
        if (splits != null) budget.reserve(bytes);
        else if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }
    boolean exactSameInput() { return cover != null && !cover.multiple(); }
    boolean completeBatchCover() { return true; }
    List<GraphRecipe<K>> bindings() { return used; }
    BigInteger firstCount() { return firstCount; }
    PlanStep word() { return word; }
    SequenceSummary<K> summary() { return computation == null || !done ? null : computation.result(); }
    @Override public void close() {
        if (cover != null) cover.close();
        if (computation != null) { computation.close(); computation = null; }
        budget.release(memory); memory = 0;
    }
}
