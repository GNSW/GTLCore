// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * Fit a packet of private conversions when neither set of balances has
 * to be tight. Solve the row-normalized least squares problem by CGLS.
 * This uses only the two sparse products A*d and A^T*r, never A^T*A.
 * After rounding, try integral unit moves that lower the sum of positive
 * residuals. Even a perfect floating point fit is just a proposal. The
 * caller checks all unscaled inequalities with the original BigIntegers.
 */
final class CountLotFit implements AutoCloseable {
    private enum Phase { BUILD, TRANSPOSE, DIRECTION, PRODUCT, UPDATE, RESIDUAL, SCORE, MOVE, EXCHANGE, DONE }

    private final List<ExactLinearProgram.Constraint> rows;
    private final PlanningBudget budget;
    private final int[] start, column;
    private final double[] matrix, rhs, residual, product;
    private final double[] estimate, gradient, direction;
    private long bytes;
    private Phase phase = Phase.BUILD;
    private int row, used, iteration;
    private double norm, denominator, tolerance, priorViolation = Double.POSITIVE_INFINITY;
    private double[] swap;
    private int add, increase, decrease;
    private double improvement;
    private BigInteger[] point;

    static CountLotFit create(List<ExactLinearProgram.Constraint> rows, int n, int entries,
                              PlanningBudget budget) {
        int m = rows.size();
        // CGLS also supplies minimum-norm proposals on underdetermined
        // systems. Admission depends on the sparse arrays, not an assumed
        // iteration count; convergence may take a single product.
        if (n <= 0 || m == 0 || m > Integer.MAX_VALUE - 9 || entries < 0 || entries > Integer.MAX_VALUE - 8)
            return null;
        long bytes = 1024L + 16L * entries + 64L * m + 128L * n;
        return budget.tryReserveSpare(bytes) ? new CountLotFit(rows, n, entries, budget, bytes) : null;
    }

    private CountLotFit(List<ExactLinearProgram.Constraint> rows, int n, int entries,
                        PlanningBudget budget, long bytes) {
        this.rows = rows;
        this.budget = budget;
        this.bytes = bytes;
        start = new int[rows.size() + 1];
        column = new int[entries];
        matrix = new double[entries];
        rhs = new double[rows.size()];
        residual = new double[rows.size()];
        product = new double[rows.size()];
        estimate = new double[n];
        gradient = new double[n];
        direction = new double[n];
    }

    double[] hint() { return point == null ? null : estimate; }

    BigInteger[] proposal() { return point; }

    boolean step() {
        if (phase == Phase.DONE) return true;
        do {
            switch (phase) {
                case BUILD -> build();
                case TRANSPOSE -> transpose();
                case DIRECTION -> direction();
                case PRODUCT -> product();
                case UPDATE -> update();
                case RESIDUAL -> residual();
                case SCORE -> score();
                case MOVE -> move();
                case EXCHANGE -> exchange();
                default -> throw new IllegalStateException();
            }
        } while (phase != Phase.DONE && budget.continueTurn());
        return phase == Phase.DONE;
    }

    private void build() {
        var constraint = rows.get(row);
        double scale = 0;
        var gcd = BigInteger.ZERO;
        for (var term : constraint.terms().entrySet()) {
            budget.check();
            double a = term.getValue().doubleValue();
            if (!gcd.equals(BigInteger.ONE)) gcd = gcd.gcd(term.getValue());
            column[used] = term.getKey();
            matrix[used++] = a;
            scale = Math.max(Math.abs(a), scale);
        }
        if (!(scale > 0) || !Double.isFinite(scale)) { phase = Phase.DONE; return; }
        // Every integral LHS is divisible by gcd, even for a negative
        // demand row. Round the RHS down before normalizing its units.
        var upper = constraint.upper();
        if (!gcd.equals(BigInteger.ONE)) upper = upper.subtract(upper.mod(gcd));
        double b = upper.doubleValue() / scale;
        if (!Double.isFinite(b)) { phase = Phase.DONE; return; }
        rhs[row] = residual[row] = b;
        tolerance = Math.max(tolerance, Math.ulp(Math.max(1, Math.abs(b))) * 32);
        budget.operations(SCAN, 0, used - start[row] + 1);
        for (int k = start[row]; k < used; k++) matrix[k] /= scale;
        start[++row] = used;
        if (row == rows.size()) { row = 0; phase = Phase.TRANSPOSE; }
    }

    private void transpose() {
        budget.operations(SCAN, 0, start[row + 1] - start[row] + 1);
        for (int k = start[row]; k < start[row + 1]; k++)
            gradient[column[k]] += residual[row] * matrix[k];
        if (++row == rows.size()) { row = 0; phase = Phase.DIRECTION; }
    }

    private void direction() {
        budget.operations(SCAN, 0, 2 * gradient.length);
        double next = 0;
        for (double g : gradient) next += g * g;
        if (!Double.isFinite(next)) { phase = Phase.DONE; return; }
        if (next == 0) { round(); return; }
        double beta = iteration == 0 ? 0 : next / norm;
        norm = next;
        for (int j = 0; j < gradient.length; j++) direction[j] = gradient[j] + beta * direction[j];
        denominator = 0;
        phase = Phase.PRODUCT;
    }

    private void product() {
        budget.operations(SCAN, 0, start[row + 1] - start[row] + 1);
        double t = 0;
        for (int k = start[row]; k < start[row + 1]; k++) t += direction[column[k]] * matrix[k];
        product[row] = t;
        denominator += t * t;
        if (++row == rows.size()) { row = 0; phase = Phase.UPDATE; }
    }

    private void update() {
        double alpha = norm / denominator;
        if (!Double.isFinite(alpha)) { round(); return; }
        budget.operations(SCAN, 0, 2 * gradient.length + residual.length);
        for (int j = 0; j < gradient.length; j++) estimate[j] += alpha * direction[j];
        if (++iteration == Math.min(gradient.length, rows.size())) { round(); return; }
        for (int i = 0; i < residual.length; i++) residual[i] -= alpha * product[i];
        Arrays.fill(gradient, 0);
        phase = Phase.TRANSPOSE;
    }

    private void round() {
        budget.operations(SCAN, 0, 2 * gradient.length);
        point = new BigInteger[estimate.length];
        for (int j = 0; j < estimate.length; j++) {
            if (!Double.isFinite(estimate[j])) { point = null; phase = Phase.DONE; return; }
            point[j] = BigInteger.valueOf(Math.max(0L, Math.round(estimate[j])));
        }
        phase = Phase.RESIDUAL;
    }

    private void residual() {
        budget.operations(SCAN, 0, start[row + 1] - start[row] + 1);
        double value = -rhs[row];
        for (int k = start[row]; k < start[row + 1]; k++)
            value += matrix[k] * point[column[k]].doubleValue();
        residual[row] = value;
        if (++row < rows.size()) return;
        row = 0;
        budget.operations(SCAN, 0, residual.length);
        double violation = 0;
        for (double r : residual) violation += Math.max(0, r);
        // A rounded exchange must actually reduce the recomputed residual.
        // Stop on stagnation, including floating-point cancellation.
        if (violation > tolerance && violation < priorViolation) {
            priorViolation = violation;
            // The two Krylov vectors can hold the change in total violation
            // for a unit increment and a unit decrement of each column.
            budget.operations(SCAN, 0, 2 * point.length);
            Arrays.fill(gradient, 0);
            Arrays.fill(direction, 0);
            phase = Phase.SCORE;
            return;
        }
        phase = Phase.DONE;
    }

    private void score() {
        budget.operations(SCAN, 0, 2 * (start[row + 1] - start[row]) + 1);
        double r = residual[row], old = Math.max(r, 0);
        for (int k = start[row]; k < start[row + 1]; k++) {
            gradient[column[k]] += Math.max(r + matrix[k], 0) - old;
            direction[column[k]] += Math.max(r - matrix[k], 0) - old;
        }
        if (++row == rows.size()) { row = 0; phase = Phase.MOVE; }
    }

    private void move() {
        budget.operations(SCAN, 0, 2 * point.length);
        int id = -1, sign = 0;
        double best = -tolerance;
        for (int j = 0; j < point.length; j++) {
            if (gradient[j] < best) { id = j; sign = 1; best = gradient[j]; }
            if (point[j].signum() > 0 && direction[j] < best) { id = j; sign = -1; best = direction[j]; }
        }
        if (id < 0) {
            add = 0;
            increase = -1;
            improvement = -tolerance;
            if (swap == null) swap = new double[point.length];
            phase = Phase.EXCHANGE;
            return;
        }
        point[id] = point[id].add(BigInteger.valueOf(sign));
        phase = Phase.RESIDUAL;
    }

    // A single increase can exceed a capacity and a single decrease can
    // break a covering row, while exchanging them helps. The cost of a
    // decrement changes only on rows shared with the increment. Reuse
    // the single-move scores and accumulate these differences one row at
    // a time. Scratch storage is linear in the number of conversions.
    private void exchange() {
        if (row == 0) {
            budget.operations(SCAN, 0, point.length);
            System.arraycopy(direction, 0, swap, 0, point.length);
        }
        int until = start[row + 1];
        budget.operations(SCAN, 0, until - start[row] + 1);
        for (int k = start[row]; k < until; k++) if (column[k] == add) {
            double r = residual[row], shifted = r + matrix[k];
            double delta = Math.max(shifted, 0) - Math.max(r, 0);
            budget.operations(SCAN, 0, 2 * (until - start[row]));
            for (int j = start[row]; j < until; j++)
                swap[column[j]] += Math.max(shifted - matrix[j], 0) - Math.max(r - matrix[j], 0) - delta;
            break;
        }
        if (++row != rows.size()) return;
        row = 0;
        budget.operations(SCAN, 0, point.length);
        for (int j = 0; j < point.length; j++) {
            double cost = gradient[add] + swap[j];
            if (j != add && point[j].signum() > 0 && cost < improvement) {
                improvement = cost;
                increase = add;
                decrease = j;
            }
        }
        if (++add != point.length) return;
        if (increase < 0) { phase = Phase.DONE; return; }
        point[increase] = point[increase].add(BigInteger.ONE);
        point[decrease] = point[decrease].subtract(BigInteger.ONE);
        phase = Phase.RESIDUAL;
    }

    @Override public void close() {
        budget.release(bytes);
        bytes = 0;
    }
}
