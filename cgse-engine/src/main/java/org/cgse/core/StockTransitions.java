// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashMap;
import java.util.Map;

import static org.cgse.core.StockLanes.atLeast;
import static org.cgse.core.StockLanes.expand;

/** Partial-order reduction for a closed, fixed stock frontier with one raw lot. */
final class StockTransitions {
    static final long BYTES = 1856;
    private final long[] producers = new long[Long.SIZE];
    private final long[] consumers = new long[Long.SIZE];
    private final long[] conflicts = new long[Long.SIZE];
    private final Map<Long, Long> best = new HashMap<>();
    private final PlanningBudget budget;
    private final long high;
    private long returned, raw, pending, considered;

    StockTransitions(long high, PlanningBudget budget) {
        this.high = high;
        this.budget = budget;
    }

    void index(int index, long cost, long credit, long outputs) {
        long flag = 1L << index;
        returned |= outputs;
        for (long m = high ^ atLeast(cost, credit, high); m != 0; m &= m - 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            producers[Long.numberOfTrailingZeros(m)] |= flag;
        }
        for (long m = high ^ atLeast(0, cost, high); m != 0; m &= m - 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            consumers[Long.numberOfTrailingZeros(m)] |= flag;
        }
    }

    void seed(long initial) {
        raw = expand(high ^ returned, high);
        remember(initial);
    }

    // Equal internal markings differ only by the quantity of one raw lot
    // already debited. All raw fields decrease together, without carries.
    // The larger packed word can fund every suffix of the smaller one.
    boolean dominated(long stock) {
        var previous = best.get(stock & ~raw);
        return previous != null && previous >= stock;
    }

    void remember(long stock) { best.put(stock & ~raw, stock); }
    int size() { return best.size(); }

    void reset(int target) {
        pending = producers[target];
        considered = 0;
    }

    int next() {
        if (pending == 0) return -1;
        int index = Long.numberOfTrailingZeros(pending);
        pending &= pending - 1;
        considered |= 1L << index;
        return index;
    }

    // Any completion contains a target producer. Its first selected
    // transition must be enabled now, otherwise a positive supplier of
    // its missing input would have to come first and is selected too.
    // It can commute to the front: all consumers it could deprive of an
    // internal resource are selected. Raw inputs are never returned, so
    // any permutation can afford the same total raw debit.
    boolean enabled(int index, long stock, long cost, long credit) {
        long absent = high ^ atLeast(stock, cost, high);
        if (absent != 0) {
            pending |= producers[Long.numberOfTrailingZeros(absent)] & ~considered;
            return false;
        }
        if (conflicts[index] == 0) {
            long others = 1L << index;
            for (long m = returned & ~atLeast(credit, cost, high); m != 0; m &= m - 1) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                others |= consumers[Long.numberOfTrailingZeros(m)];
            }
            conflicts[index] = others;
        }
        pending |= conflicts[index] & ~considered;
        return true;
    }
}
