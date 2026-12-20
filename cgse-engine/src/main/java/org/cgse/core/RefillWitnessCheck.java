// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Rechecks one proposed physical program against the current immutable request. */
final class RefillWitnessCheck<K> {
    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock, mandatory;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force;
    private final PlanningBudget budget;
    private Iterator<Map.Entry<K, Long>> seeds;
    private Iterator<Map.Entry<K, BigInteger>> initial;
    private Iterator<Map.Entry<String, GraphRecipe<K>>> recipes;
    private Iterator<GraphRecipe<K>> sources;
    private GraphRecipe<K> recipe;
    private PlanVerification<K> replay;
    private ForceCraftProof<K> proof;
    private GraphPlan<K> assembled;
    private SequenceSummary<K> fold;
    private long foldBytes;
    private int deficits;
    private boolean accepted;

    RefillWitnessCheck(GraphCompiler<K> compiler, Map<K, Long> stock, Set<K> external,
                       Map<K, Long> mandatory, Set<String> excluded, boolean force, PlanningBudget budget) {
        this.compiler = compiler;
        this.stock = stock;
        this.external = external;
        this.mandatory = mandatory;
        this.excluded = excluded;
        this.force = force;
        this.budget = budget;
    }

    // This owner has already folded the immutable physical program. Reuse
    // just that arithmetic, not the inventory, source, seed or goal checks.
    void fromAssembly(AllocationSearch.Candidate<K> source) {
        if (source == null || source.plan == null || source.plan != source.proposed ||
                source.witness != source.plan.steps() || source.summary == null) return;
        var summary = source.summary;
        long bytes = 128L + 128L * (summary.required().size() + summary.delta().size() + summary.peak().size());
        if (fold == null && budget.tryReserve(bytes)) {
            assembled = source.plan;
            fold = summary;
            foldBytes = bytes;
        }
    }

    boolean step(GraphPlan<K> plan) {
        if (seeds == null) {
            seeds = mandatory.entrySet().iterator();
            initial = plan.initialExact().entrySet().iterator();
            recipes = plan.recipes().entrySet().iterator();
            if (plan.feasible() != plan.missingExact().isEmpty()) return true;
        }
        for (int i = 0; i < 32 && replay == null; i++) {
            budget.check();
            if (seeds.hasNext()) {
                var entry = seeds.next();
                if (plan.seeds().getOrDefault(entry.getKey(), 0L) < entry.getValue()) return true;
            } else if (initial.hasNext()) {
                var entry = initial.next();
                K key = entry.getKey();
                var gap = external.contains(key) ? BigInteger.ZERO :
                        entry.getValue().subtract(PlanningInventory.exactAmount(stock, key)).max(BigInteger.ZERO);
                if (!gap.equals(plan.missingExact().getOrDefault(key, BigInteger.ZERO))) return true;
                if (gap.signum() > 0) deficits++;
            } else if (deficits != plan.missingExact().size()) return true;
            else if (sources != null) {
                if (!sources.hasNext()) return true;
                // The concrete recipe owns the exact resolved slots and return
                // contract. Reusing an id from another projection is insufficient.
                if (sources.next() == recipe) sources = null;
            } else if (recipes.hasNext()) {
                var entry = recipes.next();
                recipe = entry.getValue();
                if (excluded.contains(entry.getKey()) || !recipe.id().equals(entry.getKey())) return true;
                sources = compiler.producers(recipe.executionOutputs().keySet().iterator().next()).iterator();
            } else {
                var funded = GraphPlan.ownedRefill(plan, plan.steps(), plan.recipes(), plan.initialExact(), Map.of(),
                        GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, plan.searchNodes());
                if (assembled != plan) replay = new PlanVerification<>(funded, budget);
                else if (!force || external.contains(plan.target()) ||
                        fold.delta(plan.target()).compareTo(BigInteger.valueOf(plan.amount())) >= 0)
                    replay = PlanVerification.refillFolded(funded, budget, plan.steps(), fold);
                else replay = PlanVerification.folded(funded, budget, plan.steps(), fold);
            }
        }
        if (replay == null) return false;
        try {
            if (proof == null) {
                if (!replay.step()) return false;
                if (!force || external.contains(plan.target()) ||
                        replay.summary().delta(plan.target()).compareTo(BigInteger.valueOf(plan.amount())) >= 0) {
                    accepted = true;
                    return true;
                }
                proof = new ForceCraftProof<>(plan, replay, mandatory, budget);
            }
            if (!proof.step()) return false;
            accepted = proof.proved();
            return true;
        } catch (IllegalArgumentException invalid) {
            return true;
        }
    }

    boolean accepted() { return accepted; }

    record Fold<K>(PlanStep word, Map<String, GraphRecipe<K>> bindings, SequenceSummary<K> summary, long bytes) {
        PlanVerification<K> verify(GraphPlan<K> funded, PlanningBudget budget) {
            if (word != funded.steps() || bindings != funded.recipes()) return new PlanVerification<>(funded, budget);
            if (summary.delta(funded.target()).compareTo(BigInteger.valueOf(funded.amount())) >= 0)
                return PlanVerification.refillFolded(funded, budget, word, summary);
            return PlanVerification.folded(funded, budget, word, summary);
        }
    }

    /** Transfer the arithmetic and its existing charge together. A different
     * binding of the same step ids never qualifies for reuse. */
    Fold<K> takeFold() {
        if (!accepted || fold == null || foldBytes == 0 || replay.checkedFold(assembled) != fold) return null;
        var retained = new Fold<>(assembled.steps(), assembled.recipes(), fold, foldBytes);
        foldBytes = 0;
        return retained;
    }

    RefillDirectCover<K> directCover(GraphPlan<K> retained) {
        if (!budget.nextEnabled() || retained.feasible() || retained.missingExact().size() != 1 ||
                external.contains(retained.target())) return null;
        int sources = compiler.producers(retained.target()).size();
        // Scan, rank and group the sources before building a new word.
        long preparation = 3L * sources + 2L * retained.seeds().size() + retained.recipes().size();
        if (sources < 3 || preparation > budget.remainingWork() / 8) return null;
        return new RefillDirectCover<>(compiler, retained, stock, external, excluded, force, budget);
    }

    void reset() {
        if (proof != null) proof.close();
        if (replay != null) replay.close();
        budget.release(foldBytes);
        foldBytes = 0;
        fold = null;
        assembled = null;
        proof = null;
        replay = null;
        seeds = null;
        initial = null;
        recipes = null;
        sources = null;
        recipe = null;
        deficits = 0;
        accepted = false;
    }
}
