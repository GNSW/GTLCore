// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.IntFunction;

import static java.math.BigInteger.*;

/**
 * Eliminate the transfer stages of a simple gain cycle. One activation of
 * the gain stage consumes an integral number of lots at each earlier stage.
 * The initial stock may be split across several conversions. The prefix
 * and delivery check on the original recipes still owns acceptance.
 */
final class RegionGainCycle<K> {
    private final List<GraphRecipe<K>> recipes;
    private final Map<K, Integer> producer;
    private final BigInteger[] opening, output, minimum;
    private final BiFunction<Integer, BigInteger, BigInteger> deficit;
    private final PlanningBudget budget;
    private final int n;
    private final int[] previous, next;
    private final BigInteger[] batch, count, cost, before, need;
    private Iterator<Map.Entry<K, Long>> inputs;
    private int head = -1, tail = -1;
    private BigInteger offset = ZERO, floor = ZERO, gain, copies;
    private final List<PlanStep> cycle = new ArrayList<>(), rest = new ArrayList<>();
    private PlanStep body;
    private final IntFunction<BigInteger> workingStock;
    private BigInteger width, remainder;
    private int i, visited;
    private enum Phase { INPUT, ELIMINATE, COUNTS, CUT, FIRST, CYCLE, TAIL, DONE }
    private Phase phase = Phase.INPUT;

    RegionGainCycle(List<GraphRecipe<K>> recipes, Map<K, Integer> producer, BigInteger[] opening,
                    BigInteger[] output, BigInteger[] minimum,
                    BiFunction<Integer, BigInteger, BigInteger> deficit, PlanningBudget budget,
                    int parallelism, IntFunction<BigInteger> workingStock) {
        this.width = valueOf(parallelism);
        this.workingStock = workingStock;
        this.recipes = recipes;
        this.producer = producer;
        this.opening = opening;
        this.output = output;
        this.deficit = deficit;
        this.minimum = minimum;
        this.budget = budget;
        n = recipes.size();
        previous = new int[n];
        next = new int[n];
        batch = new BigInteger[n];
        before = new BigInteger[n];
        need = new BigInteger[n];
        count = new BigInteger[n];
        cost = new BigInteger[n];
    }

    PlanStep result() { return body; }

    boolean step() {
        boolean keep = switch (phase) {
            case INPUT -> index();
            case ELIMINATE -> eliminate();
            case COUNTS -> counts();
            case CUT -> cut();
            case FIRST, CYCLE -> emit(true);
            case TAIL -> emit(false);
            case DONE -> false;
        };
        if (!keep) phase = Phase.DONE;
        return !keep;
    }

    private boolean index() {
        if (inputs == null) inputs = recipes.get(i).inputs().entrySet().iterator();
        if (inputs.hasNext()) {
            var port = inputs.next();
            Integer j = producer.get(port.getKey());
            if (j == null) return true;
            if (cost[i] != null || next[j] != 0) return false;
            previous[i] = j;
            next[j] = i + 1;
            cost[i] = valueOf(port.getValue());
            if (port.getValue() % output[j].longValueExact() != 0) {
                if (head != -1) return false;
                head = j;
            }
            return true;
        }
        inputs = null;
        if (cost[i] == null) return false;
        if (++i == n) {
            if (head < 0) return false;
            phase = Phase.ELIMINATE;
            before[head] = batch[head] = ONE;
            i = head;
        }
        return true;
    }

    private BigInteger minimum(int j) {
        return minimum != null && minimum[j] != null ? minimum[j] : ZERO;
    }

    // Working backwards from x head firings, each producer requires
    // max(floor, batch[j] * x + offset). The slope stays integral, so only
    // the intercept needs signed rounding. Closing the cycle gives two
    // linear inequalities on x, including the strictly positive net gain.
    private boolean eliminate() {
        int j = previous[i];
        BigInteger used = cost[i].multiply(batch[i]);
        // Before the first gain operation, pay from every available
        // conversion stock and produce only the remainder. After it fire
        // the complements of these counts, restoring the same marking.
        var prefix = cost[i].multiply(before[i]);
        if (j == head) {
            if (prefix.compareTo(opening[j]) > 0) return false;
        } else {
            before[j] = CheckedAmounts.ceilDiv(prefix.subtract(opening[j]), output[j]);
            prefix = prefix.subtract(before[j].multiply(output[j])).max(ZERO);
        }
        // A lap restores every transfer lane and increases the head.
        // A width-w wave therefore needs w times each first-lap debit,
        // and the same bound suffices for every subsequent wave.
        if (width.compareTo(ONE) > 0 && prefix.signum() > 0) {
            budget.operation(PlanningBudget.Operation.INTEGER, prefix.bitLength());
            width = width.min(workingStock.apply(j).divide(prefix).max(ONE));
        }
        BigInteger gap = deficit.apply(j, prefix);
        need[j] = gap;
        if (j != head) {
            BigInteger ratio = cost[i].divide(output[j]);
            batch[j] = batch[i].multiply(ratio);
            if (batch[j].compareTo(output[head]) >= 0) return false;
            BigInteger extra = gap.signum() >= 0 ? CheckedAmounts.ceilDiv(gap, output[j]) : gap.divide(output[j]);
            offset = offset.multiply(ratio).add(extra);
            floor = floor.multiply(ratio).add(extra).max(minimum(j));
            i = j;
            visited++;
        } else {
            gain = output[head].subtract(used);
            if (gain.signum() <= 0 || visited != n - 1) return false;
            count[head] = minimum(head)
                    .max(CheckedAmounts.ceilDiv(gap.add(cost[i].multiply(floor)), output[head]))
                    .max(CheckedAmounts.ceilDiv(gap.add(cost[i].multiply(offset)), gain));
            copies = count[head];
            i = head;
            phase = Phase.COUNTS;
        }
        return true;
    }

    private boolean counts() {
        int j = previous[i];
        if (j == head) {
            if (copies.signum() <= 0 || copies.bitLength() > 256) return false;
            width = width.min(copies);
            remainder = copies.remainder(width);
            i = 0;
            phase = Phase.CUT;
        } else {
            BigInteger owed = need[j].add(cost[i].multiply(count[i]));
            count[j] = minimum(j).max(CheckedAmounts.ceilDiv(owed, output[j]));
            copies = copies.min(count[j].divide(batch[j]));
            i = j;
        }
        return true;
    }

    // All balanced stages see the same stock after each lap. One funded
    // cut lets the residual run as a single pass with no loop expansion.
    private boolean cut() {
        count[i] = count[i].subtract(copies.multiply(batch[i]));
        if (count[i].bitLength() > 256) return false;
        int j = previous[i];
        var held = j == head ? opening[j].add(copies.multiply(gain)) : opening[j];
        if (held.compareTo(cost[i].multiply(count[i])) >= 0) tail = i;
        if (++i == n) {
            if (tail == -1) return false;
            i = next[head] - 1;
            phase = Phase.FIRST;
        }
        return true;
    }

    private boolean emit(boolean full) {
        BigInteger runs = !full ? count[i] : phase == Phase.FIRST ? before[i] : batch[i].subtract(before[i]);
        if (runs.signum() > 0) {
            String id = recipes.get(i).id();
            if (full) {
                cycle.add(PlanStep.batch(id, runs.multiply(width)));
                // Retain exactly the original firing counts, including the
                // last incomplete wave before the residual transfer pass.
                if (remainder.signum() > 0) {
                    budget.check();
                    rest.add(PlanStep.batch(id, runs.multiply(remainder)));
                }
            } else rest.add(PlanStep.batch(id, runs));
        }
        i = next[i] - 1;
        if (phase == Phase.FIRST && i == next[head] - 1) {
            phase = Phase.CYCLE;
        } else if (full && phase == Phase.CYCLE && i == head) {
            budget.operations(PlanningBudget.Operation.SCAN, 0, cycle.size());
            body = PlanStep.repeat(new PlanStep.Sequence(cycle), copies.divide(width));
            i = tail;
            phase = Phase.TAIL;
        } else if (!full && i == tail) {
            if (!rest.isEmpty()) {
                budget.operations(PlanningBudget.Operation.SCAN, 0, rest.size());
                body = new PlanStep.Sequence(List.of(body, new PlanStep.Sequence(rest)));
            }
            return false;
        }
        return true;
    }
}
