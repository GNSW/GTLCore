// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;

/**
 * In a tightly constrained integer system many rows can have similar slack.
 * Fit A x + s 1 = b by diagonally preconditioned least squares, including the
 * unknown common slack s. Neither the fit nor its rounding can exclude a point.
 * CountJump repairs the proposal and checks every original row exactly.
 */
final class CountResidualFit implements AutoCloseable {
    private record Row(int[] index, double[] coefficient) {}

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] low, high;
    private final int n;
    private final Row[] rows;
    private final double[] diagonal, point, gradient, direction, residual, image;
    private long bytes;
    private double norm, denominator, alpha;
    private int cursor, iteration, input, indexed;
    private boolean updating;
    private CountJump repair;

    static CountResidualFit create(List<ExactLinearProgram.Constraint> rows,
                                   BigInteger[] low, BigInteger[] high, PlanningBudget budget) {
        if (!budget.nextEnabled() || budget.proofJournal() != null || rows.size() <= low.length ||
                !CountJump.supportsSize(low.length, rows.size(), 0)) return null;
        // A double must distinguish nearby counts to produce a useful seed.
        boolean wideDomain = false;
        for (int i = 0; i < low.length; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            if (low[i] == null || high[i] == null || high[i].bitLength() > 52 || low[i].bitLength() > 52) return null;
            if (high[i].subtract(low[i]).compareTo(BigInteger.ONE) > 0) wideDomain = true;
        }
        if (!wideDomain) return null;
        int count = 0;
        long entries = 0;
        for (var row : rows) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            entries += row.terms().size();
            if (row.terms().size() >= 2) count++;
        }
        if (count <= low.length || !CountJump.supportsSize(low.length, rows.size(), entries) ||
                !CountModelViews.admissible(low.length, rows.size(), entries, budget)) return null;
        long bytes = 1024L + 160L * low.length + 128L * count + 16L * entries;
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new CountResidualFit(rows, low, high, budget, count, bytes);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountResidualFit(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                             PlanningBudget budget, int count, long bytes) {
        this.original = rows;
        this.low = low;
        this.high = high;
        this.budget = budget;
        this.bytes = bytes;
        n = low.length;
        this.rows = new Row[count];
        diagonal = new double[n + 1];
        point = new double[n + 1];
        gradient = new double[n + 1];
        direction = new double[n + 1];
        residual = new double[count];
        image = new double[count];
        budget.charge(n);
        for (int i = 0; i < n; i++) point[i] = (low[i].doubleValue() + high[i].doubleValue()) * .5;
    }

    // Consume a single sparse row per step so a worker can yield even
    // during construction. Direction holds column sums until the first pass.
    private boolean initialize() {
        if (input < original.size()) {
            var row = original.get(input++);
            if (row.terms().size() < 2) return false;
            int size = row.terms().size();
            budget.charge(1L + size);
            if (row.upper().bitLength() > 52) return true;
            int[] ids = new int[size];
            double[] a = new double[size];
            double b = row.upper().doubleValue();
            int j = 0;
            for (var term : row.terms().entrySet()) {
                if (term.getValue().bitLength() > 52) return true;
                int i = ids[j] = term.getKey();
                double value = a[j++] = term.getValue().doubleValue();
                b -= value * point[i];
                diagonal[i] += value * value;
                direction[i] += value;
            }
            rows[indexed] = new Row(ids, a);
            residual[indexed] = b;
            transpose(rows[indexed], b);
            indexed++;
            return false;
        }
        // For opposing pairs A and -A, the common slack is orthogonal
        // to every column. Leave these bands to the exact row searches.
        budget.charge(n);
        boolean coupled = false;
        for (int i = 0; i < n; i++) coupled |= direction[i] != 0;
        if (!coupled) return true;
        Arrays.fill(direction, 0);
        diagonal[n] = indexed;
        return !nextDirection();
    }

    private void transpose(Row row, double value) {
        gradient[n] += value;
        for (int j = 0; j < row.index.length; j++)
            gradient[row.index[j]] += row.coefficient[j] * value;
    }

    private boolean nextDirection() {
        budget.charge(2L * (n + 1));
        double next = 0;
        for (int i = 0; i <= n; i++) {
            if (diagonal[i] == 0) continue;
            next += gradient[i] * gradient[i] / diagonal[i];
        }
        if (!(next > 0) || !Double.isFinite(next)) return false;
        double beta = norm == 0 ? 0 : next / norm;
        for (int i = 0; i <= n; i++) if (diagonal[i] > 0)
            direction[i] = gradient[i] / diagonal[i] + beta * direction[i];
        norm = next;
        denominator = 0;
        return true;
    }

    boolean step() {
        if (repair != null) return repair.step();
        if (norm == 0) return initialize();
        if (cursor < rows.length) {
            Row row = rows[cursor];
            budget.charge(1L + row.index.length);
            if (updating) {
                residual[cursor] -= alpha * image[cursor];
                transpose(row, residual[cursor]);
            } else {
                double value = direction[n];
                for (int j = 0; j < row.index.length; j++)
                    value += direction[row.index[j]] * row.coefficient[j];
                image[cursor] = value;
                denominator += value * value;
            }
            cursor++;
            return false;
        }
        cursor = 0;
        if (updating) {
            updating = false;
            if (nextDirection()) return false;
        } else {
            if (!(denominator > 0)) return true;
            alpha = norm / denominator;
            budget.charge(n + 1L);
            double movement = 0;
            for (int i = 0; i <= n; i++) {
                double delta = alpha * direction[i];
                point[i] += delta;
                if (!Double.isFinite(point[i])) return true;
                if (i < n) movement = Math.max(movement, Math.abs(delta));
            }
            // Once corrections are sub-unit, hand the discrete choices to
            // the existing integer worker. A singular fit is only a hint.
            if (++iteration < n + 1 && movement > .25) {
                Arrays.fill(gradient, 0);
                updating = true;
                return false;
            }
        }
        budget.charge(n);
        var seed = new BigInteger[n];
        for (int i = 0; i < n; i++) seed[i] = BigInteger.valueOf(Math.round(point[i]));
        budget.note("count_residual_fit", "rows=" + rows.length + "; variables=" + n +
                "; iterations=" + iteration + "; integer_repair");
        repair = new CountJump(original, low, high, budget, CountPortfolioPolicy.MAX_QUANTUM, seed);
        return false;
    }

    BigInteger[] counts() { return repair == null ? null : repair.counts(); }

    @Override public void close() {
        if (repair != null) repair.close();
        budget.release(bytes);
        bytes = 0;
    }
}
