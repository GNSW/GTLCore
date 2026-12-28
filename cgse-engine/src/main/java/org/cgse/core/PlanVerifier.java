// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Verifies a concrete serial witness, not just its steady-state material balance. */
public final class PlanVerifier {

    private PlanVerifier() {}

    public static <K> Map<K, Long> initial(PlanStep witness, Map<String, GraphRecipe<K>> recipes,
                                           K target, long amount, Map<K, Long> seeds) {
        Map<K, Long> result = new LinkedHashMap<>();
        initialExact(witness, recipes, target, amount, seeds).forEach((key, count) -> result.put(key, CheckedAmounts.amount(count)));
        return GraphRecipe.amounts(result);
    }

    public static <K> Map<K, BigInteger> initialExact(PlanStep witness, Map<String, GraphRecipe<K>> recipes,
                                                      K target, long amount, Map<K, Long> seeds) {
        Map<K, BigInteger> initial = new LinkedHashMap<>();
        SequenceSummary.funding(witness, recipes, target, amount, seeds, initial::put);
        return Collections.unmodifiableMap(initial);
    }

    public static <K> void verify(GraphPlan<K> plan) {
        plan.verifyFunding(false);
    }

    static <K> void checkFunding(GraphPlan<K> plan) {
        if (!plan.feasible() || !plan.missingExact().isEmpty()) throw new IllegalArgumentException("Unverified plan");
        if (fundedBatches(plan)) return;
        SequenceSummary.funding(plan.steps(), plan.recipes(), plan.target(), plan.amount(), plan.seeds(), (key, amount) -> {
            if (plan.initialExact().getOrDefault(key, BigInteger.ZERO).compareTo(amount) < 0) throw new IllegalArgumentException("Unfunded prefix: " + key);
        });
    }

    /**
     * AE's physical CPU inventory stores a long per key. Only the initial
     * reservation must fit simultaneously. Execution reserves output headroom
     * per batch and can deliver/refund surplus between batches, so a serial
     * whole-plan peak is not a submission limit. Never truncate ownership.
     */
    public static <K> void verifyRuntimeInventory(GraphPlan<K> plan) {
        checkInventory(plan, false);
    }

    static <K> void checkInventory(GraphPlan<K> plan, boolean allowReuse) {
        plan.verifyFunding(allowReuse);
        plan.initialExact().values().forEach(CheckedAmounts::amount);
    }

    /**
     * Positive certificate for a short, flat physical program. Check all
     * payments before crediting a batch, with no implicit self-financing or
     * wide storage. A false result says nothing about serial feasibility.
     * Unlike a composable summary, this needs only one live balance per key.
     */
    static <K> boolean fundedBatches(GraphPlan<K> plan) {
        if (!plan.feasible() || !plan.missingExact().isEmpty() ||
                !(plan.steps() instanceof PlanStep.Sequence sequence)) return false;
        // Avoid building (and then discarding) a payment ledger for
        // nested words. The exact prefix verifier handles them as a unit.
        for (var step : sequence.children()) if (!(step instanceof PlanStep.Batch)) return false;
        var stock = new java.util.HashMap<K, Long>();
        try {
            plan.initialExact().forEach((key, amount) -> stock.put(key, CheckedAmounts.amount(amount)));
            for (var step : sequence.children()) {
                var batch = (PlanStep.Batch) step;
                var recipe = plan.recipes().get(batch.recipe());
                if (recipe == null || !recipe.configurationInputs().isEmpty()) return false;
                for (var input : recipe.inputs().entrySet()) {
                    long n = CheckedAmounts.multiply(input.getValue(), batch.runs());
                    long available = stock.getOrDefault(input.getKey(), 0L);
                    if (available < n) return false;
                    stock.put(input.getKey(), available - n);
                }
                for (var output : recipe.executionOutputs().entrySet()) {
                    long n = CheckedAmounts.multiply(output.getValue(), batch.runs());
                    stock.merge(output.getKey(), n, CheckedAmounts::add);
                }
            }
            long available = stock.getOrDefault(plan.target(), 0L);
            if (available < plan.amount()) return false;
            stock.put(plan.target(), available - plan.amount());
            for (var seed : plan.seeds().entrySet())
                if (stock.getOrDefault(seed.getKey(), 0L) < seed.getValue()) return false;
            return true;
        } catch (ArithmeticException overflow) {
            return false;
        }
    }
}
