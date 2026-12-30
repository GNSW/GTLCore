// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** A seed for a physical support check. A miss never excludes any other assignment. */
final class CapturedBindingChoice {
    private CapturedBindingChoice() {}

    static <K> BigInteger select(CapturedRecipe<K> recipe, CapturedRecipeDomain<K> domain, Map<K, Long> stock,
                                 Set<K> external, GraphMode mode, PlanningBudget budget) {
        return select(recipe, domain.encoder(), stock, external, mode, budget, key -> false);
    }

    static <K> BigInteger select(CapturedRecipe<K> recipe, CapturedRecipeDomain<K>.Encoder domain, Map<K, Long> stock,
                                 Set<K> external, GraphMode mode, PlanningBudget budget, Predicate<K> produced) {
        long bytes = 256L + 192L * recipe.inputs().size() + 96L * recipe.outputs().size();
        budget.reserve(bytes);
        try {
            var excluded = new HashSet<K>();
            if (mode == GraphMode.ACYCLIC) for (var output : recipe.outputs()) {
                budget.compilationCheck();
                excluded.add(output.what());
            }
            var paid = domain.payable(key -> excluded.contains(key) ? BigInteger.ZERO :
                    external.contains(key) ? null : PlanningInventory.exactAmount(stock, key));
            if (paid != null) return paid;

            // One candidate per physical slot, in capture order on a tie.
            // A selected producer may still have to manufacture the input.
            var allocation = new ArrayList<Map<Integer, Long>>(recipe.inputs().size());
            for (var row : recipe.inputs()) {
                int index = -1, priority = -1;
                BigInteger best = null;
                for (int i = 0; i < row.candidates().size(); i++) {
                    budget.compilationCheck();
                    var stack = row.candidates().get(i).stack();
                    K key = stack.what();
                    if (excluded.contains(key) || stack.amount() <= 0) continue;
                    var cost = BigInteger.valueOf(stack.amount()).multiply(BigInteger.valueOf(row.multiplier()));
                    if (cost.bitLength() > 63) continue;
                    var gap = cost.subtract(PlanningInventory.exactAmount(stock, key)).max(BigInteger.ZERO);
                    int score = external.contains(key) ? 3 : gap.signum() == 0 ? 2 : produced.test(key) ? 1 : 0;
                    if (score > priority || score == priority && gap.compareTo(best) < 0 &&
                            budget.sameUnit(key, row.candidates().get(index).stack().what())) {
                        priority = score;
                        best = gap;
                        index = i;
                    }
                }
                if (index < 0) return null;
                allocation.add(Map.of(index, row.multiplier()));
            }
            return domain.ordinal(allocation);
        } finally {
            budget.release(bytes);
        }
    }
}
