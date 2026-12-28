// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** A seed for a physical support check. A miss never excludes any other assignment. */
final class CapturedBindingChoice {
    private CapturedBindingChoice() {}

    static <K> BigInteger select(CapturedRecipe<K> recipe, CapturedRecipeDomain<K> domain, Map<K, Long> stock,
                                 Set<K> external, GraphMode mode, PlanningBudget budget) {
        return select(recipe, domain.encoder(), stock, external, mode, budget, key -> false, false);
    }

    static <K> BigInteger select(CapturedRecipe<K> recipe, CapturedRecipeDomain<K>.Encoder domain, Map<K, Long> stock,
                                 Set<K> external, GraphMode mode, PlanningBudget budget, Predicate<K> produced,
                                 boolean repair) {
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
            var extra = 128L + 192L * recipe.inputs().size();
            repair = repair && mode == GraphMode.FULL && recipe.inputs().size() > 1
                    && budget.tryReserveSpare(extra);
            if (repair) bytes += extra;
            var claims = repair ? new HashMap<K, BigInteger>() : null;
            boolean split = false, upstream = false, blocked = false;
            var allocation = new ArrayList<Map<Integer, Long>>(recipe.inputs().size());
            for (var row : recipe.inputs()) {
                int index = -1, priority = -1;
                BigInteger best = null, picked = null;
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
                        picked = cost;
                        index = i;
                    }
                }
                boolean mixed = repair && row.candidates().size() > 1 && row.multiplier() > 1 && recipe.mixed(row);
                split |= mixed;
                if (index < 0) {
                    if (!mixed) return null;
                    // A whole stack can overflow while its constituents fit.
                    blocked = true;
                    continue;
                }
                allocation.add(Map.of(index, row.multiplier()));
                if (!repair || priority == 3) continue;
                K key = row.candidates().get(index).stack().what();
                boolean make = priority == 1 || priority == 2 && produced.test(key);
                // A producer choice may actually be cheaper than consuming
                // those same raw inputs here. Its capacity is unknown.
                if (make && row.candidates().size() > 1) continue;
                var total = claims.merge(key, picked, BigInteger::add);
                if (total.compareTo(PlanningInventory.exactAmount(stock, key)) > 0) {
                    upstream |= make;
                    blocked |= !make;
                }
            }
            // Only fixed upstream inputs get a production allowance. An option
            // sharing such a key still competes for it with the mandatory slot.
            // Every debit remains in the binding and must pass physical replay.
            if (upstream && split && blocked) {
                var hint = domain.payable(key -> {
                    if (external.contains(key)) return BigInteger.valueOf(Long.MAX_VALUE);
                    var have = PlanningInventory.exactAmount(stock, key);
                    if (produced.test(key)) have = have.max(claims.getOrDefault(key, BigInteger.ZERO));
                    return have.min(BigInteger.valueOf(Long.MAX_VALUE));
                });
                if (hint != null) return hint;
            }
            if (repair) {
                budget.release(extra);
                bytes -= extra;
            }
            return allocation.size() == recipe.inputs().size() ? domain.ordinal(allocation) : null;
        } finally {
            budget.release(bytes);
        }
    }
}
