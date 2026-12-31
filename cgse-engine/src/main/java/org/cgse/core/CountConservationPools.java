// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Rows and independent checks for non-increasing resource sums. */
final class CountConservationPools {
    private CountConservationPools() {}

    /** Every original transition must satisfy y.delta <= 0. */
    static <K> ExactLinearProgram.Constraint row(GraphRecipe<K> recipe, Map<K, Integer> ids, PlanningBudget budget) {
        var terms = new TreeMap<Integer, BigInteger>();
        for (var e : recipe.inputs().entrySet()) {
            budget.check();
            Integer id = ids.get(e.getKey());
            if (id != null) terms.put(id, BigInteger.valueOf(e.getValue()).negate());
        }
        for (var e : recipe.outputs().entrySet()) {
            budget.check();
            Integer id = ids.get(e.getKey());
            if (id != null) terms.merge(id, BigInteger.valueOf(e.getValue()), BigInteger::add);
        }
        terms.values().removeIf(BigInteger.ZERO::equals);
        return new ExactLinearProgram.Constraint(terms, BigInteger.ZERO);
    }

    /** Select a pool with insufficient initial stock for this first firing. */
    static <K> ExactLinearProgram.Constraint goal(GraphRecipe<K> recipe, List<K> keys,
                                              Map<K, Long> stock, PlanningBudget budget) {
        var terms = new TreeMap<Integer, BigInteger>();
        boolean deficit = false;
        for (int i = 0; i < keys.size(); i++) {
            budget.check();
            K key = keys.get(i);
            var value = PlanningInventory.exactAmount(stock, key)
                    .subtract(BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L)));
            if (value.signum() != 0) terms.put(i, value);
            if (value.signum() < 0) deficit = true;
        }
        return deficit ? new ExactLinearProgram.Constraint(terms, BigInteger.ONE.negate()) : null;
    }

    static <K> boolean excludes(GraphRecipe<K> recipe, List<K> pool, Map<K, Long> stock, PlanningBudget budget) {
        BigInteger deficit = BigInteger.ZERO;
        for (K key : pool) {
            budget.check();
            deficit = deficit.add(BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L)))
                    .subtract(PlanningInventory.exactAmount(stock, key));
        }
        return deficit.signum() > 0;
    }

    static <K> boolean conserved(GraphRecipe<K> recipe, Set<K> pool, PlanningBudget budget) {
        return total(recipe.outputs(), pool, budget).compareTo(total(recipe.inputs(), pool, budget)) <= 0;
    }

    private static <K> BigInteger total(Map<K, Long> terms, Set<K> pool, PlanningBudget budget) {
        BigInteger value = BigInteger.ZERO;
        for (var term : terms.entrySet()) {
            budget.check();
            if (pool.contains(term.getKey())) value = value.add(BigInteger.valueOf(term.getValue()));
        }
        return value;
    }
}
