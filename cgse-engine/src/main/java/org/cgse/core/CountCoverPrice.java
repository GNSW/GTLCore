// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Minimum price of reaching one residual demand. Bits refer to this row,
 * in nondecreasing price per unit. The enclosing search owns the workspace.
 */
final class CountCoverPrice {
    record Solution(long cost, long selected) {}
    private record Key(long available, int needed) {}

    private static final long ENTRY_BYTES = 192;
    private final Map<Key, Solution> cache = new HashMap<>();
    private final PlanningBudget budget;
    private final int[] weights, costs, cheapest;
    private final long[] conflicts;
    private final long[] available, selected;
    private final int[] needed, spent, supply;
    private final long infinity;
    private int depth;
    private long best, witness;
    private Key key;
    private long reserved;

    CountCoverPrice(int[] weights, int[] costs, long[] conflicts, int capacity, PlanningBudget budget) {
        this.weights = weights;
        this.costs = costs;
        this.conflicts = conflicts;
        this.budget = budget;
        infinity = (long) capacity + 1;
        int n = weights.length + 1;
        cheapest = new int[n];
        cheapest[n - 1] = Integer.MAX_VALUE;
        for (int i = n - 2; i >= 0; i--) cheapest[i] = Math.min(costs[i], cheapest[i + 1]);
        available = new long[n];
        selected = new long[n];
        needed = new int[n];
        spent = new int[n];
        supply = new int[n];
    }

    private int weight(long bits) {
        if (bits == 0) return 0;
        budget.operations(PlanningBudget.Operation.SCAN, 1, Long.bitCount(bits));
        int total = 0;
        for (; bits != 0; bits &= bits - 1) total += weights[Long.numberOfTrailingZeros(bits)];
        return total;
    }

    // Only fully minimized subproblems are cached. A continuation keeps
    // its own stack even if the optional cache cannot retain another entry.
    Solution solve(long mask, int demand) {
        if (key == null) {
            key = new Key(mask, demand);
            var result = cache.get(key);
            if (result != null) {
                key = null;
                return result;
            }
            depth = 0;
            best = infinity;
            witness = 0;
            available[0] = mask;
            needed[0] = demand;
            supply[0] = weight(mask);
        }
        int steps = 0;
        while (depth >= 0 && steps < Long.SIZE) {
            steps++;
            long options = available[depth];
            // Even ignoring all conflicts the remaining weight must
            // suffice. Otherwise a near-full demand can enumerate every
            // subset after a single exclusion.
            if (options == 0 || supply[depth] < needed[depth]) {
                depth--;
                continue;
            }
            int i = Long.numberOfTrailingZeros(options);
            int price = costs[i], gain = weights[i];
            // The fractional cost at the cheapest remaining rate bounds
            // every continuation. All factors fit in 31 unsigned bits,
            // except the initial price sentinel which can reach 2^31.
            long left = best - spent[depth];
            if (left <= cheapest[i] || (long) price * needed[depth] >= left * gain) {
                depth--;
                continue;
            }
            available[depth] = options & (options - 1);
            supply[depth] -= gain;
            long total = (long) spent[depth] + price;
            if (total >= best) continue;
            long chosen = selected[depth] | (1L << i);
            if (gain >= needed[depth]) {
                best = total;
                witness = chosen;
                continue;
            }
            long tail = available[depth] & ~conflicts[i];
            if (tail == 0 || total + cheapest[Long.numberOfTrailingZeros(tail)] >= best) continue;
            int child = depth + 1;
            available[child] = tail;
            supply[child] = supply[depth] - weight(available[depth] & conflicts[i]);
            selected[child] = chosen;
            needed[child] = needed[depth] - gain;
            spent[child] = (int) total;
            depth = child;
        }
        budget.charge(steps);
        if (depth >= 0) return null;
        var result = new Solution(best, witness);
        if (budget.tryReserve(ENTRY_BYTES)) {
            reserved += ENTRY_BYTES;
            cache.put(key, result);
        }
        key = null;
        return result;
    }

    void release() {
        budget.release(reserved);
        reserved = 0;
        cache.clear();
    }
}
