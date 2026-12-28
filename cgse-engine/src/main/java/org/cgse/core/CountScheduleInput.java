// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Physical inputs shared by count models and fixed-multiset scheduling.
 * A caller that already has all counts needs no rows, pivots or row index.
 */
sealed class CountScheduleInput<K> implements AutoCloseable permits RecipeCountModel {
    final List<GraphRecipe<K>> recipes;
    final List<K> keys;
    final Map<K, Long> stock;
    final Map<K, BigInteger> goals;
    final Set<K> external;
    final PlanningBudget budget;
    GraphMode graphMode = GraphMode.FULL;
    long memory;

    CountScheduleInput(List<GraphRecipe<K>> recipes, List<K> keys, Map<K, Long> stock,
                       Set<K> external, PlanningBudget budget, Map<K, BigInteger> goals) {
        this.recipes = recipes;
        this.keys = keys;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
        this.goals = new LinkedHashMap<>(goals);
    }

    /** Zero-run alternatives have no per-push debit in this fixed multiset. */
    boolean batchSensitive(BigInteger[] counts) {
        if (counts.length != recipes.size()) throw new IllegalArgumentException("Incomplete counts");
        for (int i = 0; i < counts.length; i++)
            if (counts[i].signum() != 0 && recipes.get(i).batchSensitiveInputs()) return true;
        return false;
    }

    static long fixedBytes(int recipes, int goals, long ports) {
        return 1024L + 16L * recipes + 192L * goals + 96L * ports;
    }

    static <K> CountScheduleInput<K> fixed(List<GraphRecipe<K>> recipes, Map<K, BigInteger> goals,
                                           Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        long ports = 0;
        for (var recipe : recipes) {
            budget.check();
            ports += recipe.inputs().size() + (long) recipe.outputs().size();
        }
        long bytes = fixedBytes(recipes.size(), goals.size(), ports);
        if (!budget.tryReserve(bytes)) return null;
        try {
            var keys = new LinkedHashSet<>(goals.keySet());
            for (var recipe : recipes) {
                budget.check();
                keys.addAll(recipe.inputs().keySet());
                keys.addAll(recipe.outputs().keySet());
            }
            var result = new CountScheduleInput<>(List.copyOf(recipes), List.copyOf(keys), stock, external, budget, goals);
            result.memory = bytes;
            bytes = 0;
            return result;
        } finally {
            budget.release(bytes);
        }
    }

    BigInteger goal(K key) {
        return goals.getOrDefault(key, BigInteger.ZERO);
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
