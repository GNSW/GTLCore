// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Consumer;

/**
 * Last physical deposit into a material pool. The proposed schedule
 * nominates sets of rows, but each cut uses the original columns, including
 * inactive sources. A missing schedule alone never supplies evidence.
 */
final class CountLastOutput {
    private CountLastOutput() {}

    static <K> boolean separate(RecipeCountModel<K> model, CountScheduleTopology<K> topology,
            BigInteger[] raw, BigInteger[] trimmed, PlanningBudget budget, Consumer<CountGuard> accept) {
        int rows = model.rowKeys.size();
        long bytes = 1024L + 320L * rows + 448L * model.recipes.size();
        if (!budget.tryReserveSpare(bytes)) return false;
        try {
            var groups = new LinkedHashMap<Integer, List<Integer>>();
            for (int row = 0; row < rows; row++) {
                budget.check();
                int group = topology.component(model.rowKeys.get(row));
                if (group > 0) groups.computeIfAbsent(group, ignored -> new ArrayList<>()).add(row);
            }
            for (var pool : groups.values()) {
                budget.check();
                if (pool.size() < 2) continue;
                var guard = condition(model, pool, raw, trimmed, budget);
                if (guard != null) {
                    accept.accept(guard);
                    return true;
                }
            }
            return false;
        } finally {
            budget.release(bytes);
        }
    }

    private static <K> CountGuard condition(RecipeCountModel<K> model, List<Integer> rows,
            BigInteger[] raw, BigInteger[] trimmed, PlanningBudget budget) {
        var terms = new LinkedHashMap<Integer, BigInteger>();
        var keys = new HashSet<K>();
        BigInteger stock = BigInteger.ZERO;
        for (int r : rows) {
            budget.check();
            K key = model.rowKeys.get(r);
            keys.add(key);
            // The terminal reservation is not an opening debit.
            stock = stock.add(PlanningInventory.exactAmount(model.stock, key));
            for (var term : model.constraints.get(r).terms().entrySet()) {
                budget.check();
                terms.merge(term.getKey(), term.getValue(), BigInteger::add);
            }
        }
        // Count all gains, but only debits returning at least t physical
        // units to this pool. After the last such debit at least t remain.
        // Omitting other debits and any per-push charges only grants stock.
        // Read arcs do not count as physical returns.
        var returns = new HashMap<Integer, BigInteger>();
        BigInteger threshold = null;
        int anchor = -1;
        BigInteger a = BigInteger.ZERO, b = BigInteger.ZERO;
        for (var it = terms.entrySet().iterator(); it.hasNext();) {
            budget.check();
            var item = it.next();
            int i = item.getKey();
            BigInteger d = item.getValue();
            if (d.signum() == 0) {
                it.remove();
                continue;
            }
            if (d.signum() > 0) {
                BigInteger credit = BigInteger.ZERO;
                for (var entry : model.recipes.get(i).executionOutputs().entrySet()) {
                    budget.check();
                    if (keys.contains(entry.getKey())) credit = credit.add(BigInteger.valueOf(entry.getValue()));
                }
                if (credit.signum() == 0) {
                    it.remove();
                    continue;
                }
                if (raw[i].signum() == 0 && trimmed[i].signum() == 0) {
                    returns.put(i, credit);
                    continue;
                }
                threshold = threshold == null ? credit : threshold.min(credit);
                if (anchor < 0 && raw[i].signum() > 0 && trimmed[i].signum() > 0) anchor = i;
            }
            a = a.add(d.multiply(raw[i]));
            b = b.add(d.multiply(trimmed[i]));
        }
        if (anchor < 0) return null;
        BigInteger upper = stock.subtract(threshold);
        if (a.min(b).compareTo(upper) <= 0) return null;
        // Keep inactive columns only when covered by the same argument.
        for (var entry : returns.entrySet()) {
            budget.check();
            if (entry.getValue().compareTo(threshold) < 0) terms.remove(entry.getKey());
        }
        return new CountGuard(anchor, new ExactLinearProgram.Constraint(terms, upper));
    }
}
