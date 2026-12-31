// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * Order a Boolean exchange. Soften the rounded LP at the
 * requested target using the dual of Bernoulli entropy with positive slacks.
 * Scores are hints only, including on a face with no strict interior. No
 * multiplier, score or failure here is a constraint or certificate.
 */
final class CountPackingCenter implements AutoCloseable {
    private final long[][] a;
    private final long[] b;
    private final PlanningBudget budget;
    private final int weight;
    private final double[] u, trial, direction, score, probability, weighted;
    private final double[][] lower;
    private long memory;
    private int row;
    private final int[] positions = new int[N];
    private int freedom;
    private long preferred;
    private double value, decrease, step;
    private boolean initialized, complete, ready;
    private static final int N = Long.SIZE;

    static CountPackingCenter create(long[][] a, long[] b, int fractional, double[] prices, PlanningBudget budget, int weight) {
        if (weight <= 0) throw new IllegalArgumentException("Nonpositive slack weight");
        int m = b.length;
        long bytes = 2048L + 8L * (m * (m + 8L) + 6 * N);
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var result = new CountPackingCenter(a, b, fractional, prices, budget, bytes, weight);
            bytes = 0;
            return result;
        } finally { budget.release(bytes); }
    }

    private CountPackingCenter(long[][] a, long[] b, int fractional, double[] prices, PlanningBudget budget, long bytes, int weight) {
        this.weight = weight;
        this.a = a; this.b = b; this.budget = budget; memory = bytes;
        int m = b.length;
        lower = new double[m][m];
        u = prices.clone(); trial = new double[m]; direction = new double[m];
        score = new double[N]; probability = new double[N]; weighted = new double[N];

        // At LP prices the available slack is shared by positive rows
        // and nearly free bits. Price inactive rows by weight over norm.
        double gap = product(u);
        for (double value : score) gap -= Math.min(0, value);
        double scale = ((double) weight * m + fractional) / Math.max(0.1, gap);
        for (int r = 0; r < m; r++) {
            budget.operations(PlanningBudget.Operation.SCAN, 0, N);
            double norm = 0;
            for (long value : a[r]) norm += Math.abs((double)value);
            u[r] = Math.max(scale * prices[r], weight / Math.max(1, norm));
        }
    }

    int weight() { return weight; }

    private double product(double[] x) {
        Arrays.fill(score, 0);
        double linear = 0;
        for (int i = 0; i < x.length; i++) {
            budget.operations(PlanningBudget.Operation.INTEGER, 64, N + 1);
            linear += x[i] * b[i];
            for (int j = 0; j < N; j++) score[j] += x[i] * a[i][j];
        }
        return linear;
    }

    private double objective(double[] x) {
        double value = product(x);
        budget.charge(4L * N + x.length);
        for (double t : x) value -= weight * Math.log(t);
        for (int j = 0; j < N; j++) {
            double e = Math.exp(-Math.abs(score[j]));
            value += Math.max(0, -score[j]) + Math.log1p(e);
            probability[j] = (score[j] > 0 ? e : 1) / (1 + e);
        }
        return value;
    }

    // Factor one row per turn. With D = diag(u) the scaled Hessian
    // weight I + (D A) diag(p(1-p)) (D A)' is positive definite.
    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        if (!initialized) {
            value = objective(u);
            if (!Double.isFinite(value)) return complete = true;
            initialized = true;
        }
        if (row < b.length) {
            int i = row++;
            budget.operations(PlanningBudget.Operation.INTEGER, 64, (3 + i) * N + i * (i + 1) / 2 + 4 * i + 4);
            double residual = b[i];
            for (int j = 0; j < N; j++) {
                double p = probability[j];
                residual -= a[i][j] * p;
                weighted[j] = u[i] * a[i][j] * p * (1 - p);
            }
            double rhs = u[i] * residual - weight;
            for (int k = 0; k <= i; k++) {
                double sum = 0;
                for (int j = 0; j < N; j++) sum += weighted[j] * a[k][j];
                sum *= u[k];
                for (int j = 0; j < k; j++) sum -= lower[i][j] * lower[k][j];
                if (k < i) {
                    lower[i][k] = sum / lower[k][k];
                    rhs -= lower[i][k] * direction[k];
                } else {
                    if (!(sum > -weight)) return complete = true;
                    lower[i][i] = Math.sqrt(weight + sum);
                    direction[i] = rhs / lower[i][i];
                }
            }
            return false;
        }
        if (row++ == b.length) {
            budget.operations(PlanningBudget.Operation.INTEGER, 64, b.length * (b.length + 5) / 2);
            step = 1; decrease = 0;
            for (int i = b.length - 1; i >= 0; i--) {
                decrease += direction[i] * direction[i];
                for (int k = i + 1; k < b.length; k++) direction[i] -= lower[k][i] * direction[k];
                direction[i] /= lower[i][i];
                if (direction[i] > 0) step = Math.min(step, 0.95 / direction[i]);
            }
            if (!Double.isFinite(decrease)) return complete = true;
            if (decrease <= 1e-10) return finish();
            // The Newton scratch holds the last accepted scores while
            // backtracking. Rejecting a trial must not move the baseline.
            budget.operations(PlanningBudget.Operation.SCAN, 0, N);
            System.arraycopy(score, 0, weighted, 0, N);
        }
        budget.operations(PlanningBudget.Operation.INTEGER, 64, b.length);
        for (int i = 0; i < b.length; i++) trial[i] = u[i] * (1 - step * direction[i]);
        double next = objective(trial);
        double improvement = 0.1 * step * decrease;
        if (Double.isFinite(next) && next < value && next <= value - improvement) {
            System.arraycopy(trial, 0, u, 0, u.length);
            value = next;
            row = 0;
            // Forced bits can have diverging prices even after their
            // marginals have saturated. A saturated score moving back
            // toward zero may still change its preferred value.
            budget.operations(PlanningBudget.Operation.INTEGER, 64, N);
            for (int j = 0; j < N; j++) {
                double t = score[j], p = probability[j];
                if (Math.abs(t - weighted[j]) <= Math.sqrt(Math.ulp(1.0)) * Math.max(1, Math.abs(t))) continue;
                if (Math.min(p, 1 - p) > Math.ulp(1.0) || t * weighted[j] < 0 ||
                        Math.abs(t) < Math.abs(weighted[j])) return false;
            }
            return finish();
        } else if (value - improvement == value) {
            objective(u);
            return finish();
        } else step *= 0.5;
        return false;
    }

    // Two independent assignments disagree with probability 2p(1-p).
    // Use this effective dimension for a second, narrower free block.
    int freedom(int fractional) { return Math.min(fractional, freedom); }
    boolean ready() { return ready; }

    private boolean finish() {
        double mass = 0;
        for (int i = 0; i < N; i++) {
            mass += 2 * probability[i] * (1 - probability[i]);
            int k = i;
            while (k > 0 && Math.abs(score[positions[k - 1]]) > Math.abs(score[i])) {
                positions[k] = positions[k - 1]; k--;
            }
            budget.operations(PlanningBudget.Operation.SCAN, 0, i - k + 1);
            positions[k] = i;
        }
        for (int i = 0; i < N; i++) if (score[positions[i]] < 0) preferred |= 1L << i;
        budget.operations(PlanningBudget.Operation.INTEGER, 64, N * 4);
        freedom = Math.max(2 * CountPackingCells.RANKED_AXES, (int) Math.rint(mass));
        ready = true;
        return complete = true;
    }

    /** Reorder the current projected rows and the reverse map together.
     * positions maps a fixed score rank to its current position. */
    long arrange(CountPackingSchedule.Ranked window, int[] free) {
        if (!ready) throw new IllegalStateException();
        int[] map = new int[N], original = free.clone();
        budget.operations(PlanningBudget.Operation.SCAN, 0, 4 * N);
        long mask = 0;
        int half = N / 2;
        for (int i = 0; i < N; i++) {
            int j = window.left(i % half) ^ (i / half);
            map[i] = positions[j]; free[i] = original[map[i]];
            if ((preferred & (1L << j)) != 0) mask |= 1L << i;
            positions[j] = i;
        }
        long[] copy = new long[N];
        for (long[] r : a) {
            budget.operations(PlanningBudget.Operation.SCAN, 0, 2 * N);
            System.arraycopy(r, 0, copy, 0, N);
            for (int j = 0; j < N; j++) r[j] = copy[map[j]];
        }
        return mask;
    }

    @Override public void close() { budget.release(memory); memory = 0; }
}
