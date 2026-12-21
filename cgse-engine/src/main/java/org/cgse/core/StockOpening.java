// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import static org.cgse.core.StockLanes.atLeast;
import static org.cgse.core.StockLanes.expand;

/**
 * Ranking for the packed fixed-recipe frontier. Estimate how many more
 * batches can still start after competing for a declining returned input.
 * These local estimates never remove states or prove infeasibility.
 */
final class StockOpening {
    static final long BYTES = 160;
    private final StockLanes<?> lanes;
    private final PlanningBudget budget;
    private final long high;
    private long grows, starters, declining, demand, delivery;
    private long pending, part, start, loss, maxOutput;
    private Limit limits;

    StockOpening(StockLanes<?> lanes, PlanningBudget budget) {
        this.lanes = lanes;
        this.budget = budget;
        high = lanes.high;
    }

    void observe(long cost, long credit) {
        long retained = lanes.minimum(cost, credit);
        long gain = high ^ atLeast(cost, credit, high);
        grows |= gain;
        starters |= gain & atLeast(lanes.initial, cost, high);
        declining |= high & ~atLeast(0, credit, high) & ~atLeast(credit, cost, high);
        long delivered = lanes.target(credit - retained);
        if (delivered > 0) {
            demand = delivery == 0 ? cost - retained : lanes.minimum(demand, cost - retained);
            delivery = Math.max(delivery, delivered);
            pending = high ^ atLeast(0, demand, high);
        }
    }

    // One pass over suppliers per mandatory target ingredient. A material
    // without a net grower can only lose stock, even on a feedback path.
    boolean pending() {
        if ((declining & ~grows) == 0) return false;
        if (part != 0) return true;
        pending &= grows;
        if (pending == 0) return false;
        part = expand(Long.lowestOneBit(pending), high);
        pending &= pending - 1;
        return true;
    }

    void supplier(long cost, long credit) {
        long output = read(credit, part) - read(cost, part);
        // A key cannot first increase if all of its net growers require
        // more of the same key than the initial stock can pay.
        if (output <= 0 || (high & ~starters & ~atLeast(lanes.initial, cost, high)) != 0) return;
        long spent = cost - lanes.minimum(cost, credit);
        start = maxOutput == 0 ? cost : lanes.minimum(start, cost);
        loss = maxOutput == 0 ? spent : lanes.minimum(loss, spent);
        maxOutput = Math.max(maxOutput, output);
    }

    long closeIngredient() {
        long active = declining & ~grows & ~atLeast(0, start, high);
        int count = Long.bitCount(active);
        long bytes = 80L * count;
        if (count > 0) budget.operations(PlanningBudget.Operation.SCAN, 0, count);
        if (bytes > 0 && !budget.tryReserve(bytes)) {
            active = 0;
            bytes = 0;
        }
        for (; active != 0; active &= active - 1) {
            long field = expand(Long.lowestOneBit(active), high);
            limits = new Limit(part, field, read(demand, part), maxOutput, read(start, field), read(loss, field), limits);
        }
        part = start = loss = maxOutput = 0;
        return bytes;
    }

    long rank(long score, long before, long cost, long credit, long after, long coverage) {
        if (limits == null) return score;
        long missing = lanes.target(lanes.goal) - lanes.target(after);
        if (missing <= 0) return score;
        long runs = 1 + (missing - 1) / delivery;
        for (Limit limit = limits; limit != null; limit = limit.next) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (limit.exceeded(after, runs)) return Long.MIN_VALUE + score;
        }
        // Break ties against spending a finite input without replenishing
        // any prerequisite below the largest single payment in the graph.
        boolean spends = (high & ~grows & ~atLeast(credit, cost, high)) != 0;
        boolean supplies = (grows & ~atLeast(cost, credit, high) & ~atLeast(before, coverage, high)) != 0;
        return spends && !supplies ? score - 1 : score;
    }

    private static long read(long stock, long field) {
        return (stock & field) >>> Long.numberOfTrailingZeros(field);
    }

    private record Limit(long part, long material, long demand, long output, long start, long loss, Limit next) {
        // The last of n starts still needs the full input after n-1
        // net payments. Extrema may come from different suppliers.
        // Products fit in long: fixed stock lanes are at most 31 bits.
        boolean exceeded(long stock, long runs) {
            long needed = runs * demand - read(stock, part);
            if (needed <= 0) return false;
            long available = read(stock, material);
            return available < start || loss > 0 && needed > output * (1 + (available - start) / loss);
        }
    }
}
