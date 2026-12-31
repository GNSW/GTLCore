// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.ExactLinearProgram.Constraint;

/** The same shifted finite box feeds branch hints and exact cut reconstruction.
 * Only the numerical proposal uses shifted coordinates. Its parent indices
 * always refer to complete source rows, never to the appended box bounds. */
record CountLpProjection(int[] map, List<Constraint> reduced, List<Integer> source,
                         BigInteger[] cost, int objective, long entries) {
    // Both numerical representations first convert each operand to a double.
    static final int MAX_BITS = Double.MAX_EXPONENT + 1;

    static boolean bounded(BigInteger low, BigInteger high) {
        return low != null && high != null && low.compareTo(high) <= 0 && finite(low) && finite(high);
    }

    static boolean finite(BigInteger value) {
        return value.bitLength() < MAX_BITS || value.bitLength() == MAX_BITS && Double.isFinite(value.doubleValue());
    }

    /** Includes maps, shifted rows, upper endpoints and the lifted point. */
    static long bytes(List<Constraint> rows, int variables, CountLpStructure structure, PlanningBudget budget) {
        long terms = structure == null ? 0 : structure.termCount;
        if (structure == null) for (var row : rows) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            terms += row.terms().size();
        }
        long base = 4096L + 256L * variables + 384L * rows.size();
        return terms > (Long.MAX_VALUE - base) / 320L ? Long.MAX_VALUE : base + 320L * terms;
    }

    CountLpProjection withoutMatrix() {
        return new CountLpProjection(map, List.of(), source, cost, objective, 0);
    }

    static CountLpProjection create(List<Constraint> rows, BigInteger[] low, BigInteger[] high,
                                    boolean integers, CountLpStructure structure, PlanningBudget budget) {
        int variables = low.length, count = 0;
        int[] map = new int[variables];
        var width = new BigInteger[variables];
        for (int i = 0; i < variables; i++) {
            budget.check();
            if (!bounded(low[i], high[i]) || !integers && !IntegerBounds.binary(low[i], high[i])) return null;
            if (low[i].equals(high[i])) map[i] = -1;
            else {
                map[i] = count;
                width[count] = integers ? subtract(high[i], low[i], budget) : BigInteger.ONE;
                if (!finite(width[count])) return null;
                count++;
            }
        }
        if (count == 0) return null;
        long entries = count;
        List<Constraint> reduced = new ArrayList<>();
        List<Integer> source = new ArrayList<>();
        int objective = structure == null ? -1 : structure.objective;
        for (int r = 0; r < rows.size(); r++) {
            var row = rows.get(r);
            if (row.terms().isEmpty()) budget.check();
            BigInteger bound = row.upper(), maximum = BigInteger.ZERO;
            var terms = count == variables ? null : new ExactLinearProgram.RowBuilder();
            if (structure == null) {
                boolean positive = true;
                if (!finite(bound)) return null;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    int id = term.getKey();
                    var coefficient = term.getValue();
                    if (id < 0 || id >= variables || !finite(coefficient)) return null;
                    positive &= coefficient.signum() > 0;
                    if (low[id].signum() != 0) {
                        var shift = integers ? multiply(coefficient, low[id], budget) : coefficient;
                        bound = subtract(bound, shift, budget);
                    }
                    if (map[id] < 0) continue;
                    if (terms != null) terms.add(map[id], coefficient);
                    if (coefficient.signum() > 0) {
                        var contribution = integers ? multiply(coefficient, width[map[id]], budget) : coefficient;
                        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(maximum.bitLength(), contribution.bitLength()));
                        maximum = maximum.add(contribution);
                    }
                }
                if (positive && row.terms().size() >= variables / 2 &&
                        (objective < 0 || row.terms().size() > rows.get(objective).terms().size())) objective = r;
            } else {
                // A Boolean structure owns validated column indices and exact positive sums.
                maximum = structure.positiveSums[r];
                for (int p = structure.offsets[r]; p < structure.offsets[r + 1]; p++) {
                    budget.check();
                    int id = structure.columns[p];
                    var coefficient = structure.coefficients[p];
                    if (low[id].signum() != 0) bound = subtract(bound, coefficient, budget);
                    if (map[id] >= 0) {
                        if (terms != null) terms.add(map[id], coefficient);
                    } else if (coefficient.signum() > 0) maximum = subtract(maximum, coefficient, budget);
                }
            }
            if (bound.compareTo(maximum) >= 0) continue;
            if (!finite(bound) || reduced.size() >= Integer.MAX_VALUE - 8 - count) return null;
            var shifted = terms != null ? terms.build(bound) :
                    bound.equals(row.upper()) ? row : new Constraint(row.terms(), bound);
            reduced.add(shifted);
            source.add(r);
            entries += shifted.terms().size();
        }
        for (int i = 0; i < count; i++) {
            budget.check();
            reduced.add(new Constraint(Map.of(i, BigInteger.ONE), width[i]));
        }
        var cost = new BigInteger[count];
        Arrays.fill(cost, BigInteger.ZERO);
        if (objective >= 0) for (var term : rows.get(objective).terms().entrySet()) {
            budget.check();
            int id = map[term.getKey()];
            if (id >= 0) cost[id] = term.getValue().negate();
        }
        return new CountLpProjection(map, List.copyOf(reduced), List.copyOf(source), cost, objective, entries);
    }

    private static BigInteger multiply(BigInteger a, BigInteger b, PlanningBudget budget) {
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(a.bitLength(), b.bitLength()));
        return a.multiply(b);
    }

    private static BigInteger subtract(BigInteger a, BigInteger b, PlanningBudget budget) {
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(a.bitLength(), b.bitLength()));
        return a.subtract(b);
    }
}
