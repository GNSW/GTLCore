// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Retained LP proposal followed by exact restricted integer repair. Never proves infeasibility. */
final class CountRelaxationNeighborhood implements CountContinuation {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget.Charges relaxationCharges = new PlanningBudget.Charges();
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final CountLpHint.Session relaxation = new CountLpHint.Session();
    private BigInteger[] seed, counts;
    private double[] point;
    private int[] free;
    private CountQuickSolve repair;
    private int[] projection;
    private BigInteger[] repairLower, repairUpper;
    private List<ExactLinearProgram.Constraint> projected;
    private long memory, repairMemory, work, lpWork, visits;
    private final BitSet adjustable = new BitSet();
    private int attempt;
    private int[] order;
    private boolean complete;

    static CountRelaxationNeighborhood create(CountModelViews.View view, CountModelViews.Domains domains,
                                              PlanningBudget budget) {
        int n = domains.size();
        if (n < 2 || view.rows().isEmpty()) return null;
        boolean wide = false;
        for (int i = 0; i < n; i++) {
            budget.check();
            var low = domains.lower(i); var high = domains.upper(i);
            if (low == null || high == null || low.signum() < 0 || high.bitLength() > 31 || low.compareTo(high) > 0) return null;
            wide |= high.subtract(low).compareTo(BigInteger.ONE) > 0;
        }
        // For two-value columns the floor/ceiling box adds no restriction.
        // The Boolean repair already handles their fixings.
        if (!wide) return null;
        long bytes = 4096L + 256L * n + 16L * view.rows().size();
        if (!budget.tryReserveSpare(bytes)) return null;
        return new CountRelaxationNeighborhood(view.rows(), domains.lower(), domains.upper(), budget, bytes);
    }

    private CountRelaxationNeighborhood(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                        BigInteger[] upper, PlanningBudget budget, long bytes) {
        this.rows = List.copyOf(rows); this.lower = lower; this.upper = upper;
        this.budget = budget; memory = bytes;
    }

    @Override public boolean step() {
        if (complete) return true;
        budget.checkpoint();
        long before = budget.threadTicks();
        try {
            if (point == null) {
                try (var result = relaxation.pending() ? relaxation.resume() :
                        relaxation.start(rows, lower, upper, budget)) {
                    if (result == null) {
                        if (!relaxation.pending()) return finish("no_relaxation_point");
                        return false;
                    }
                    point = result.point.clone();
                    seed = new BigInteger[lower.length];
                    for (int i = 0; i < seed.length; i++) {
                        budget.check();
                        if (!Double.isFinite(point[i]) || point[i] < lower[i].doubleValue() - 1e-5 ||
                                point[i] > upper[i].doubleValue() + 1e-5) return finish("invalid_point");
                        seed[i] = BigInteger.valueOf(Math.round(point[i])).max(lower[i]).min(upper[i]);
                    }
                    visits++;
                    if (valid(seed)) { counts = seed; return finish("rounded_witness"); }
                    return false;
                } finally { lpWork += relaxationCharges.add(budget, before); }
            }
            if (repair == null) {
                if (projected == null && !beginRepair()) return finish("cores_unresolved");
                if (!projectRows()) return false;
            }
            boolean done = repair.step();
            if (done) {
                var local = repair.counts();
                if (local != null) {
                    var restored = seed.clone();
                    for (int i = 0; i < free.length; i++) { budget.check(); restored[free[i]] = local[i]; }
                    if (valid(restored)) { counts = restored; return finish("verified_candidate"); }
                }
            }
            if (done) {
                clearRepair();
                attempt++;
            }
            return false;
        } finally { work += charges.add(budget, before); }
    }

    private boolean beginRepair() {
        if (attempt == 0) {
            for (int i = 0; i < point.length; i++) {
                budget.check();
                if (!lower[i].equals(upper[i]) && Math.abs(point[i] - Math.rint(point[i])) > 1e-6)
                    adjustable.set(i);
            }
            if (adjustable.isEmpty()) return false;
        } else {
            if (order == null) order = rankNeighbors();
            int previous = adjustable.cardinality();
            if (attempt > 1 && previous == order.length) return false;
            // Release one more neighborhood of the current size. Each
            // projection after the first widening has a strictly larger
            // support, until no speculative fixing remains.
            int expanded = (int) Math.min(order.length, 2L * previous);
            for (int j = previous; j < expanded; j++) { budget.check(); adjustable.set(order[j]); }
        }
        free = adjustable.stream().toArray();
        long bytes = 4096L + 256L * lower.length + 256L * rows.size();
        for (var row : rows) {
            budget.check();
            long terms = row.terms().size();
            if (terms > (Long.MAX_VALUE - bytes) / 384) return false;
            bytes += 384L * terms;
        }
        if (!budget.tryReserveSpare(bytes)) return false;
        repairMemory = bytes;
        int[] map = new int[lower.length]; Arrays.fill(map, -1);
        var lo = new BigInteger[free.length]; var hi = new BigInteger[free.length];
        for (int i = 0; i < free.length; i++) {
            budget.check(); int id = free[i]; map[id] = i;
            lo[i] = attempt == 0 ? BigInteger.valueOf((long) Math.floor(point[id])).max(lower[id]) : lower[id];
            hi[i] = attempt == 0 ? BigInteger.valueOf((long) Math.ceil(point[id])).min(upper[id]) : upper[id];
        }
        // When all potentially moving variables have been released, keep
        // the LP-preferred half of the widest domain. This is still a
        // restricted repair, including after removing fixed columns.
        if (attempt > 0 && free.length == order.length) {
            int split = 0;
            for (int i = 1; i < free.length; i++) {
                budget.check();
                if (hi[i].subtract(lo[i]).compareTo(hi[split].subtract(lo[split])) > 0) split = i;
            }
            var middle = lo[split].add(hi[split]).shiftRight(1);
            if (seed[free[split]].compareTo(middle) <= 0) hi[split] = middle;
            else lo[split] = middle.add(BigInteger.ONE);
        }
        projected = new ArrayList<>();
        projection = map;
        repairLower = lo;
        repairUpper = hi;
        return true;
    }

    private boolean projectRows() {
        while (projected.size() < rows.size()) {
            var row = rows.get(projected.size());
            budget.check();
            var terms = new ExactLinearProgram.RowBuilder();
            var rhs = row.upper();
            for (var term : row.terms().entrySet()) {
                budget.check(); int id = term.getKey(); var a = term.getValue();
                if (projection[id] >= 0) terms.add(projection[id], a);
                else {
                    budget.operation(PlanningBudget.Operation.INTEGER, Math.max(rhs.bitLength(), a.bitLength() + seed[id].bitLength()));
                    rhs = rhs.subtract(a.multiply(seed[id]));
                }
            }
            projected.add(terms.build(rhs));
            if (budget.yieldRequested()) return false;
        }
        repair = new CountQuickSolve(projected, repairLower, repairUpper, budget, false, true);
        visits++;
        return true;
    }

    // Prefer releasing variables coupled to the fractional support. The
    // row width and numerical distance only order proposals, never prune.
    private int[] rankNeighbors() {
        int[] width = new int[lower.length];
        Arrays.fill(width, Integer.MAX_VALUE);
        for (var row : rows) {
            boolean touched = false;
            for (int id : row.terms().keySet()) {
                budget.check();
                if (adjustable.get(id)) { touched = true; break; }
            }
            if (touched) for (int id : row.terms().keySet()) {
                budget.check();
                width[id] = Math.min(width[id], row.terms().size());
            }
        }
        var ranked = new ArrayList<Integer>();
        for (int i = 0; i < point.length; i++) {
            budget.check();
            if (!adjustable.get(i) && !lower[i].equals(upper[i])) ranked.add(i);
        }
        ranked.sort(Comparator.<Integer>comparingInt(i -> width[i]).thenComparingDouble(i ->
                -Math.min(Math.abs(point[i] - lower[i].doubleValue()), Math.abs(upper[i].doubleValue() - point[i]))));
        int[] result = Arrays.copyOf(free, free.length + ranked.size());
        for (int j = 0; j < ranked.size(); j++) result[free.length + j] = ranked.get(j);
        return result;
    }

    private boolean valid(BigInteger[] values) {
        for (int i = 0; i < values.length; i++) {
            budget.check();
            if (values[i].compareTo(lower[i]) < 0 || values[i].compareTo(upper[i]) > 0) return false;
        }
        for (var row : rows) {
            var total = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(total.bitLength(), term.getValue().bitLength() + values[term.getKey()].bitLength()));
                total = total.add(term.getValue().multiply(values[term.getKey()]));
            }
            if (total.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }

    private boolean finish(String reason) {
        complete = true;
        budget.note("count_relaxation_neighborhood", reason + "; variables=" + lower.length + "; attempts=" +
                (attempt + 1) + "; lp_work=" + lpWork + "; work=" + work);
        return true;
    }
    private void clearRepair() {
        if (repair != null) { repair.close(); repair = null; }
        projected = null;
        projection = null;
        repairLower = repairUpper = null;
        budget.release(repairMemory); repairMemory = 0;
    }
    @Override public BigInteger[] counts() { return counts; }
    @Override public long work() { return work; }
    @Override public long progress() { return visits; }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> other, BigInteger[] low, BigInteger[] high) {
        return rows.equals(other) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public void close() {
        clearRepair(); relaxation.close(); budget.release(memory); memory = 0;
    }
}
