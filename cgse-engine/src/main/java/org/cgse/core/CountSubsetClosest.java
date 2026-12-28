// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * Candidate generator for an equality over two-valued domains. The lattice
 * has rows (2 e_i, 2 a_i). Subtracting a subset from (1,...,1,2 target)
 * leaves a vector of squared length n with a zero final coordinate.
 * Floating projections order the search only. The residual and the final
 * equality are checked with exact arithmetic. Exhaustion proves nothing.
 */
final class CountSubsetClosest implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    // Reduce the ill-conditioned input cheaply, then require stronger
    // reduction after projecting the shorter rows back from exact integers.
    private static final double INITIAL_DELTA = .98, REFINED_DELTA = .999;
    private enum Stage { INITIAL, REDUCE, PROJECT, ENUMERATE, DONE }

    private final PlanningBudget budget;
    private final long[] values;
    private final long target;
    private final int n;
    private final long[][] vectors;
    private final long[] support;
    private final int[] order, stale;
    private final double[][] mu, sums;
    private final double[] norm, centers, remaining, bounds;
    private final long[] choice, stride;
    private long memory, work, progress, visits, candidate = -1, flip;
    private int pivot, column, next, depth, pass;
    private boolean refined, entering;
    private Stage stage = Stage.INITIAL;

    static long bytes(int n) {
        return 2048L + 256L * (n + 1) + 32L * (n + 1) * (n + 1);
    }

    static CountSubsetClosest create(long[] values, long target, PlanningBudget budget) {
        int n = values.length;
        if (n < 2 || n >= Long.SIZE - 1) return null;
        long bytes = bytes(n);
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new CountSubsetClosest(values, target, budget, bytes);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountSubsetClosest(long[] values, long target, PlanningBudget budget, long bytes) {
        this.values = values.clone();
        this.target = target;
        this.budget = budget;
        memory = bytes;
        n = values.length;
        vectors = new long[n + 1][n + 1];
        support = new long[n + 1];
        order = new int[n];
        mu = new double[n + 1][n + 1];
        norm = new double[n + 1];
        sums = new double[n][n];
        centers = new double[n];
        remaining = new double[n + 1];
        bounds = new double[n];
        stale = new int[n];
        choice = new long[n];
        stride = new long[n];
    }

    boolean step() {
        if (stage == Stage.DONE) return true;
        long before = budget.threadTicks();
        try {
            budget.check();
            switch (stage) {
                case INITIAL -> initialize();
                case REDUCE -> reduce();
                case PROJECT -> project();
                case ENUMERATE -> enumerate();
                default -> throw new IllegalStateException();
            }
        } catch (ArithmeticException invalid) {
            // An intermediate basis update can outgrow a machine word even
            // though the original coefficients fit. Discard only this hint.
            stage = Stage.DONE;
        } finally {
            work += charges.add(budget, before);
        }
        if (stage == Stage.DONE)
            budget.note("count_subset_closest", "variables=" + n + "; visits=" + visits +
                    "; pass=" + pass + "; work=" + work + "; witness=" + (candidate >= 0));
        return stage == Stage.DONE;
    }

    private void initialize() {
        long adjusted = target, mass = 0;
        for (int i = 0; i < n; i++) {
            if (values[i] < 0) {
                adjusted = Math.subtractExact(adjusted, values[i]);
                flip |= 1L << i;
            }
            long weight = Math.absExact(values[i]);
            mass = Math.addExact(mass, weight);
            int j = i;
            while (j > 0 && Math.abs(values[order[j - 1]]) > weight) {
                order[j] = order[j - 1];
                j--;
            }
            budget.charge(1 + i - j);
            order[j] = i;
        }
        if (adjusted < 0 || adjusted > mass) { stage = Stage.DONE; return; }
        if (adjusted > mass - adjusted) {
            adjusted = mass - adjusted;
            flip ^= (1L << n) - 1;
        }
        // Gram matrix 4 (I + a a^T). Its rank-one update gives the
        // initial factors directly, without subtracting nearly equal norms.
        double prefix = 1, total = 0;
        for (int i = 0; i < n; i++) {
            budget.charge(n - i + 2L);
            long weight = Math.abs(values[order[i]]);
            vectors[i][i] = 2;
            vectors[i][n] = Math.multiplyExact(2, weight);
            support[i] = (1L << i) | (1L << n);
            double w = weight;
            double sum = prefix + w * w;
            norm[i] = 4 * sum / prefix;
            for (int j = i + 1; j < n; j++) mu[j][i] = Math.abs(values[order[j]]) * w / sum;
            mu[n][i] = (.5 * prefix + w * (adjusted - .5 * total)) / sum;
            prefix = sum;
            total += w;
        }
        Arrays.fill(vectors[n], 1);
        vectors[n][n] = Math.multiplyExact(2, adjusted);
        support[n] = -1L >>> (Long.SIZE - n - 1);
        beginReduction();
    }

    private void beginReduction() {
        stage = Stage.REDUCE;
        pivot = 1;
        next = 0;
    }

    private static long nearest(double value) {
        if (!(Math.abs(value) < 0x1p63)) throw new ArithmeticException();
        return (long) Math.rint(value);
    }

    private void subtract(int k, int j, long q) {
        long mask = support[j];
        budget.charge(Long.bitCount(mask) + j + 1L);
        for (long bits = mask; bits != 0; bits &= bits - 1) {
            int i = Long.numberOfTrailingZeros(bits);
            long t = Math.subtractExact(vectors[k][i], Math.multiplyExact(q, vectors[j][i]));
            vectors[k][i] = t;
            if (t == 0) support[k] &= ~(1L << i);
            else support[k] |= 1L << i;
        }
        mu[k][j] -= q;
        for (int i = 0; i < j; i++) mu[k][i] -= q * mu[j][i];
    }

    private void reduce() {
        // The target is reduced like one extra row, never swapped into the basis.
        int k = pivot;
        while (next >= 0) {
            int j = next--;
            long q = nearest(mu[k][j]);
            budget.check();
            if (q != 0) subtract(k, j, q);
            if (k < n && j == k - 1) {
                double m = mu[k][j];
                double combined = norm[k] + m * m * norm[j];
                if (!(combined > 0) || !Double.isFinite(combined)) throw new ArithmeticException();
                if (combined < (refined ? REFINED_DELTA : INITIAL_DELTA) * norm[j]) {
                    swap(k, m, combined);
                    pivot = Math.max(1, k - 1);
                    next = pivot - 1;
                    return;
                }
            }
            if (q != 0) return;
        }
        progress++;
        if (++pivot <= n) next = pivot - 1;
        else if (!refined) {
            pivot = column = 0;
            stage = Stage.PROJECT;
        } else startPass();
    }

    private void swap(int k, double m, double combined) {
        int j = k - 1;
        budget.charge(n - k + 1L);
        double s = m * norm[j] / combined;
        norm[k] *= norm[j] / combined;
        norm[j] = combined;
        long[] v = vectors[j]; vectors[j] = vectors[k]; vectors[k] = v;
        long bits = support[j]; support[j] = support[k]; support[k] = bits;
        double[] row = mu[j]; mu[j] = mu[k]; mu[k] = row;
        mu[j][j] = 0;
        mu[k][j] = s;
        for (int i = k + 1; i <= n; i++) {
            double t = mu[i][k];
            mu[i][k] = mu[i][j] - m * t;
            mu[i][j] = t + s * mu[i][k];
        }
        progress++;
    }

    // The first reduction replaces very large coefficients with shorter
    // integer rows. Rebuild the projections from these exact rows, giving
    // the equation coordinate enough weight to separate it from the box.
    private void project() {
        int i = pivot, j = column;
        long mask = support[i] & support[j];
        budget.charge(Long.bitCount(mask) + j + 1L);
        double dot = 0;
        for (long bits = mask; bits != 0; bits &= bits - 1) {
            int k = Long.numberOfTrailingZeros(bits);
            dot += (double) vectors[i][k] * vectors[j][k] * (k == n ? n : 1);
        }
        for (int k = 0; k < j; k++) dot -= mu[i][k] * mu[j][k] * norm[k];
        if (j < i) {
            mu[i][j] = dot / norm[j];
            column++;
        } else {
            if (i < n && (!(dot > 0) || !Double.isFinite(dot))) throw new ArithmeticException();
            norm[i] = dot;
            column = 0;
            if (++pivot > n) {
                refined = true;
                beginReduction();
            }
        }
    }

    private void startPass() {
        // For an isotropic residual on a sphere, i/n of its squared
        // length lies in i coordinates on average. Try the central part
        // first, then widen to the complete sphere. Never infer a proof.
        double radius = n - Math.max(0, norm[n]) + 1e-6;
        if (!(radius >= 0) || !Double.isFinite(radius)) { stage = Stage.DONE; return; }
        budget.charge(3L * n);
        for (int i = 0; i < n; i++) {
            double f = (double) i / n;
            double sigma = StrictMath.sqrt(2 * f * (1 - f) / (n + 2));
            bounds[i] = pass >= 2 ? 0 : radius * Math.max(0, f - (pass + 1) * sigma);
            stale[i] = n - 1;
            sums[i][n - 1] = -mu[n][i];
        }
        remaining[n] = radius;
        depth = n - 1;
        entering = true;
        stage = Stage.ENUMERATE;
    }

    private void enumerate() {
        for (int step = 0; step < Long.SIZE; step++) {
            if (depth == n) {
                if (++pass <= 2) startPass();
                else stage = Stage.DONE;
                return;
            }
            int i = depth;
            if (entering) {
                int top = stale[i];
                budget.charge(top - i + 1L);
                // Reuse the untouched suffix of each dot product. Carry
                // its highest changed coordinate down to unreached levels.
                for (int j = top; j > i; j--) sums[i][j - 1] = sums[i][j] - choice[j] * mu[j][i];
                if (i > 0) stale[i - 1] = Math.max(stale[i - 1], top);
                stale[i] = i + 1;
                centers[i] = sums[i][i];
                choice[i] = nearest(centers[i]);
                stride[i] = centers[i] >= choice[i] ? 1 : -1;
                entering = false;
                visits++;
            } else {
                // Nearest integer first, then alternate the two sides.
                choice[i] = Math.addExact(choice[i], stride[i]);
                stride[i] = Math.subtractExact(stride[i] < 0 ? 1L : -1L, stride[i]);
            }
            budget.check();
            double diff = choice[i] - centers[i];
            remaining[i] = remaining[i + 1] - norm[i] * diff * diff;
            if (!(remaining[i] >= bounds[i])) depth++;
            else if (i == 0) {
                if (verify()) { stage = Stage.DONE; return; }
            } else {
                depth--;
                entering = true;
            }
        }
    }

    private boolean verify() {
        long mask = flip;
        for (int i = 0; i <= n; i++) {
            budget.charge(n + 1L);
            long v = vectors[n][i];
            for (int j = 0; j < n; j++) v = Math.addExact(v, Math.multiplyExact(choice[j], vectors[j][i]));
            if (i == n) {
                if (v != 0) return false;
            } else if (v == -1) mask ^= 1L << order[i];
            else if (v != 1) return false;
        }
        budget.charge(n);
        long total = 0;
        for (int i = 0; i < n; i++) if ((mask & (1L << i)) != 0) total = Math.addExact(total, values[i]);
        if (total != target) return false;
        candidate = mask;
        return true;
    }

    boolean enumerating() { return stage == Stage.ENUMERATE; }
    long candidate() { return candidate; }
    long progress() { return progress + visits; }
    long work() { return work; }

    @Override public void close() {
        stage = Stage.DONE;
        budget.release(memory);
        memory = 0;
    }
}
