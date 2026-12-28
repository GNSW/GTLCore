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
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final int size;
    private final K raw;
    private final long allowance, available;
    private final Set<String> ids = new HashSet<>();
    private final List<GraphRecipe<K>> used = new ArrayList<>();
    private final List<PlanStep> steps = new ArrayList<>();
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final BatchCoverSearch cover;
    private BigInteger firstCount;
    private int at;
    private boolean done;
    private Phase phase = Phase.SCAN;
    private long memory;
    private PlanStep word;
    private SummaryComputation<K> computation;

    static <K> RefillBatchMixture<K> create(RefillProducerOrder<K>.Node node, Map<String, GraphRecipe<K>> bound,
                                            BigInteger need, PlanningBudget budget) {
        return create(node, node.sources, bound, need, budget);
    }

    static <K> RefillBatchMixture<K> create(RefillProducerOrder<K>.Node node, List<RefillProducerOrder<K>.Source> sources,
                                            Map<String, GraphRecipe<K>> bound, BigInteger need, PlanningBudget budget) {
        // Leave room for ordinary proposals, even if the graph cannot finish.
        int size = sources.size();
        if (size < 3 || budget.remainingWork() < 512 || budget.remainingWork() / 8 < 3L * size ||
                need.compareTo(BigInteger.ONE) <= 0 ||
                !RefillBatchCounts.ordinary(sources.get(0).recipe, node.key)) return null;
        return new RefillBatchMixture<>(node, sources, bound, need, budget);
    }

    private RefillBatchMixture(RefillProducerOrder<K>.Node node, List<RefillProducerOrder<K>.Source> sources,
                               Map<String, GraphRecipe<K>> bound,
                               BigInteger need, PlanningBudget budget) {
        this.node = node; this.bound = bound; this.budget = budget;
        this.sources = sources; size = sources.size();
        raw = sources.get(0).recipe.inputs().keySet().iterator().next();
        allowance = budget.remainingWork() / 8; available = budget.availableBytes() / 4;
        cover = new BatchCoverSearch(need, budget, Math.max(0, available - (4096L + 1024L * size)));
    }

    private boolean scan(int i) {
        var recipe = sources.get(i).recipe;
        var existing = bound.get(recipe.id());
        if (!RefillBatchCounts.ordinary(recipe, node.key) || !recipe.inputs().containsKey(raw) ||
                !ids.add(recipe.id()) || existing != null && !existing.equals(recipe)) return false;
        var c = BigInteger.valueOf(recipe.inputs().get(raw));
        var a = BigInteger.valueOf(recipe.outputs().get(node.key));
        cover.add(a, c);
        return true;
    }

    boolean step() {
        try (var visit = service.enter(budget)) {
            return advance();
        }
    }

    private boolean advance() {
        budget.checkpoint();
        if (done) return true;
        if (phase == Phase.SUMMARY) return done = computation.step();
        if (memory == 0 && !reserve(4096L + 1024L * size)) return done = true;
        for (int i = 0; i < 32; i++) {
            if (service.work() >= allowance) return done = true;
            budget.check();
            switch (phase) {
                case SCAN -> {
                    if (!scan(at++)) return done = true;
                    if (at == size) phase = Phase.SEARCH;
                }
                case SEARCH -> {
                    if (!cover.step()) break;
                    if (!cover.improved()) return done = true;
                    phase = Phase.BUILD;
                    at = 0;
                }
                case BUILD -> {
                    var runs = cover.count(at);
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
        }
        return false;
    }

    private boolean reserve(long bytes) {
        if (bytes > available - memory || !budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }
    boolean exactSameInput() { return true; }
    List<GraphRecipe<K>> bindings() { return used; }
    BigInteger firstCount() { return firstCount; }
    PlanStep word() { return word; }
    SequenceSummary<K> summary() { return computation == null || !done ? null : computation.result(); }
    @Override public void close() {
        cover.close();
        if (computation != null) { computation.close(); computation = null; }
        budget.release(memory); memory = 0;
    }
}
