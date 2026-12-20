// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Propose a point with room to round. For a material limit a.x <= b, a
 * perturbation of at most t on every count costs at most sum(abs(a))*t.
 * Maximize t. Pure balance equations stay exact in the relaxation, with
 * the margin applied to the box instead. A kernel already includes all the
 * original box rows in its transformed coordinates.
 *
 * The LP and the rounded point are hints only. No proof uses this result.
 */
final class CountInterior implements AutoCloseable {
    enum Margin { MATERIALS, BOX, KERNEL }

    private final List<ExactLinearProgram.Constraint> source;
    private final List<ExactLinearProgram.Constraint> scaled = new ArrayList<>();
    private final BigInteger[] low, high, cost;
    private final PlanningBudget budget;
    private final CountNumericRelaxation.Session simplex = new CountNumericRelaxation.Session(true);
    private final Margin margin;
    private final int dimension, exponent;
    private final BigInteger unit;
    private int cursor;
    private long memory;
    private BigInteger[] target;

    static CountInterior create(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                                PlanningBudget budget, Margin margin) {
        long bytes = 2048L + 1024L * low.length;
        for (var row : rows) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            bytes += 448L + 320L * row.terms().size();
        }
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new CountInterior(rows, low, high, budget, margin, bytes);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountInterior(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                          PlanningBudget budget, Margin margin, long bytes) {
        this.budget = budget;
        this.low = low;
        this.high = high;
        this.margin = margin;
        this.source = rows;
        memory = bytes;
        dimension = low.length;
        cost = new BigInteger[dimension + 1];
        Arrays.fill(cost, BigInteger.ZERO);
        cost[dimension] = BigInteger.ONE;
        // Substitute x = low + 2^exponent*y to avoid huge RHS values in
        // the scaled simplex. This does not round the original inequalities.
        int bits = 0;
        for (int i = 0; i < dimension; i++)
            if (high[i] != null) bits = Math.max(bits, high[i].subtract(low[i]).bitLength());
        exponent = Math.max(0, bits - 12);
        unit = BigInteger.ONE.shiftLeft(exponent);
    }

    BigInteger[] target() { return target; }

    boolean step() {
        budget.checkpoint();
        if (cursor < source.size()) {
            var row = source.get(cursor++);
            var terms = new LinkedHashMap<Integer, BigInteger>();
            BigInteger rhs = row.upper(), radius = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                int i = term.getKey();
                var a = term.getValue();
                budget.operations(PlanningBudget.Operation.INTEGER, a.bitLength(), 3);
                rhs = rhs.subtract(a.multiply(low[i]));
                radius = radius.add(a.abs());
                terms.put(i, a.shiftLeft(exponent));
            }
            if (margin != Margin.BOX) terms.put(dimension, radius.shiftLeft(exponent));
            scaled.add(new ExactLinearProgram.Constraint(terms, rhs));
            return false;
        }
        if (margin != Margin.KERNEL && cursor < source.size() + dimension) {
            int i = cursor++ - source.size();
            budget.check();
            if (high[i] != null) {
                var rhs = high[i].subtract(low[i]);
                if (margin == Margin.BOX) {
                    scaled.add(new ExactLinearProgram.Constraint(Map.of(i, unit, dimension, unit), rhs));
                    scaled.add(new ExactLinearProgram.Constraint(Map.of(i, unit.negate(), dimension, unit), BigInteger.ZERO));
                } else scaled.add(new ExactLinearProgram.Constraint(Map.of(i, unit), rhs));
            }
            return false;
        }
        // Include the cost of matching a suspended tableau. Each call may
        // yield at a pivot boundary; the owner enforces its local allowance.
        long quantum = Math.max(1024L, 4L * (scaled.size() + cost.length));
        var result = simplex.solve(cost.length, scaled, cost, budget, Math.min(quantum, budget.remainingWork()));
        if (result == null) return !simplex.pending();
        if (result.point() == null) return true;
        var point = new BigInteger[dimension];
        for (int j = 0; j < dimension; j++) {
            budget.check();
            double x = Math.scalb(result.point()[j], exponent);
            if (!Double.isFinite(x) || Math.abs(x) >= 0x1.0p63) return true;
            point[j] = low[j].add(BigInteger.valueOf(Math.round(x))).max(low[j]);
            if (high[j] != null) point[j] = point[j].min(high[j]);
        }
        target = point;
        return true;
    }

    @Override public void close() {
        simplex.close();
        budget.release(memory);
        memory = 0;
    }
}
