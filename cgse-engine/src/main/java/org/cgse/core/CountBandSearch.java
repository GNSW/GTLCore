// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * Candidate search for simultaneous lower and upper material limits. Scale
 * each interval about its midpoint so a feasible count has residual in
 * [-1,1]. Its total squared error is at most the number of nonzero widths.
 * Triangularize with orthogonal row rotations, then assign the last count
 * first. The assigned suffix already bounds the error of any completion.
 *
 * Every numerical decision, including a rank loss or an empty search, is
 * local to this proposal. Check candidates with exact integers before use.
 */
final class CountBandSearch implements AutoCloseable {
    record Band(Map<Integer, BigInteger> terms, BigInteger lower, BigInteger upper) {}

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> rows;
    private final List<Band> bands;
    private final BigInteger[] upper;
    private final int n;
    private final int[] column;
    private final double[][] matrix;
    private final double[] center, residual;
    private final long[] value, visited;
    private long memory;
    private int filled, row, pivot, scan, selected, level;
    private double smallest, error, radius;
    private int widths, pass;
    private BigInteger[] candidate, counts;

    static CountBandSearch create(List<ExactLinearProgram.Constraint> rows, List<Band> bands,
                                  BigInteger[] high, PlanningBudget budget) {
        if (bands.isEmpty()) return null;
        BitSet support = new BitSet(high.length);
        boolean interval = false;
        for (var band : bands) {
            budget.operations(SCAN, 0, band.terms.size());
            band.terms.keySet().forEach(support::set);
            interval |= !band.lower.equals(band.upper);
        }
        int n = support.cardinality();
        if (!interval || n == 0 || n > bands.size()) return null;
        long bytes = 1024L + 96L * high.length + (48L + 8L * n) * bands.size();
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new CountBandSearch(rows, bands, high, budget, support.stream().toArray(), bytes);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountBandSearch(List<ExactLinearProgram.Constraint> rows, List<Band> bands, BigInteger[] high,
                            PlanningBudget budget, int[] column, long memory) {
        this.rows = rows;
        this.bands = bands;
        this.budget = budget;
        this.memory = memory;
        this.column = column;
        upper = high;
        n = column.length;
        matrix = new double[bands.size()][];
        center = new double[n];
        residual = new double[n + 1];
        value = new long[n];
        visited = new long[n];
    }

    BigInteger[] counts() { return counts; }

    boolean step() {
        budget.checkpoint();
        if (pass == 0) {
            if (filled < bands.size()) {
                var band = bands.get(filled);
                var span = band.upper.subtract(band.lower);
                if (span.signum() < 0) return true;
                if (span.signum() != 0) widths++;
                double scale = 1.0 / span.max(BigInteger.ONE).doubleValue();
                budget.operations(SCAN, 0, n + band.terms.size());
                var data = new double[n + 1];
                for (var t : band.terms.entrySet())
                    data[Arrays.binarySearch(column, t.getKey())] = t.getValue().doubleValue() * (2 * scale);
                data[n] = band.upper.add(band.lower).doubleValue() * scale;
                matrix[filled++] = data;
            } else if (pivot < n) {
                if (!rotate()) return true;
            } else {
                budget.operations(SCAN, 0, matrix.length - n);
                for (int i = n; i < matrix.length; i++) error += matrix[i][n] * matrix[i][n];
                if (!Double.isFinite(error) || error > widths) return true;
                // Try the low-error interior first. Widen to the full residual
                // range if necessary. Visits in both passes use the same budget.
                radius = Math.max(error, widths * 0.5);
                pass = 1;
                level = n - 1;
                residual[n] = error;
            }
            return false;
        }
        if (candidate != null) {
            if (row < rows.size()) {
                if (!CountBounds.holds(rows.get(row), candidate, budget)) {
                    candidate = null;
                    return false;
                }
                if (++row < rows.size()) return false;
            }
            counts = candidate;
            return true;
        } else if (level < 0) {
            budget.operations(SCAN, 0, upper.length);
            candidate = new BigInteger[upper.length];
            Arrays.fill(candidate, BigInteger.ZERO);
            for (int j = 0; j < n; j++) candidate[column[j]] = BigInteger.valueOf(value[j]);
            row = 0;
            level++;
        } else if (level == n) {
            if (pass == 2) return true;
            radius = widths;
            pass++;
            level--;
        } else assign();
        return false;
    }

    /** Small-norm columns first. One column scan or one Givens rotation per visit. */
    private boolean rotate() {
        if (scan < n) {
            if (scan == pivot) smallest = Double.POSITIVE_INFINITY;
            double norm = 0;
            budget.operations(SCAN, 0, matrix.length - pivot);
            for (int i = pivot; i < matrix.length; i++) norm += matrix[i][scan] * matrix[i][scan];
            if (norm < smallest) {
                smallest = norm;
                selected = scan;
            }
            if (++scan < n) return true;
            if (!Double.isFinite(smallest) || smallest == 0) return false;
            if (selected != pivot) {
                int id = column[pivot];
                column[pivot] = column[selected];
                column[selected] = id;
                budget.operations(SCAN, 0, matrix.length);
                for (var a : matrix) {
                    double x = a[pivot];
                    a[pivot] = a[selected];
                    a[selected] = x;
                }
            }
            row = pivot + 1;
        } else if (row < matrix.length) {
            budget.check();
            double[] a = matrix[pivot], b = matrix[row++];
            if (b[pivot] == 0) return true;
            double norm = Math.hypot(a[pivot], b[pivot]);
            double u = a[pivot] / norm, v = b[pivot] / norm;
            a[pivot] = norm;
            b[pivot] = 0;
            budget.operations(SCAN, 0, n - pivot);
            for (int j = pivot + 1; j <= n; j++) {
                double x = a[j], y = b[j];
                a[j] = u * x + v * y;
                b[j] = u * y - v * x;
            }
        } else {
            scan = ++pivot;
            row = matrix.length;
        }
        return true;
    }

    private void assign() {
        double[] a = matrix[level];
        budget.check();
        if (visited[level] == 0) {
            budget.operations(SCAN, 0, n - level);
            double rhs = a[n];
            for (int j = level + 1; j < n; j++) rhs -= value[j] * a[j];
            center[level] = rhs / a[level];
        }
        // Alternate on either side in order of distance from the real minimizer.
        long trial = visited[level]++;
        double x = center[level];
        double nearest = Math.rint(x);
        int direction = x < nearest ? -1 : 1;
        double next = nearest + (trial + 1) / 2 * ((trial & 1) == 0 ? -direction : direction);
        double delta = (next - x) * a[level];
        residual[level] = residual[level + 1] + delta * delta;
        if (!Double.isFinite(next) || Math.abs(next) > 0x1.0p52 || !(residual[level] <= radius + 1e-6)) {
            visited[level++] = 0;
            return;
        }
        BigInteger high = upper[column[level]];
        if (next < 0 || high != null && high.bitLength() <= 63 && high.longValue() < (long) next) return;
        value[level--] = (long) next;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
