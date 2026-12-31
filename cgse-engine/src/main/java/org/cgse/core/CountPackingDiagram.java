// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * A restricted binary choice diagram. A state is one concrete set of selected
 * columns. Truncating a layer never gives a bound. The LP and covariance model
 * only choose states to retain. The final balances are checked in integers.
 */
final class CountPackingDiagram implements AutoCloseable {
    private static final int BLOCK = CountPackingLayer.BLOCK, PATTERNS = 1 << BLOCK;
    // A single 4 KiB grade page. Each layer uses at most this much
    // breadth, scaled by the current choice's Bernoulli variance.
    private static final int WIDTH = CountPackingLayer.WIDTH;
    private enum Stage {
        PRICE,
        FACE,
        BOUNDS,
        INITIAL,
        TERMS,
        PIVOT,
        SOLVE,
        LINE,
        CAVITY,
        PRIOR,
        SORT,
        INITIALIZE,
        INVERSE,
        SHRINK,
        BLOCKS,
        SCORE,
        SELECT,
        COPY,
        ROW,
        TEST,
        NEIGHBORHOOD,
        BRIDGE,
        EXCHANGES,
        ESCAPE,
        CHOOSE,
        ROOTS,
        RESTORE,
        ROOT_COST,
        PROJECT,
        PARTNER,
        SWAP,
        DONE
    }
    private Stage stage = Stage.PRICE;
    private final int m, d, all;
    private final double gap;
    private final PlanningBudget budget;
    private long memory;
    private final long[][] a;
    private final long[] c, bound, table;
    private final double[] loss, x, price, z, rhs, step, temp, err, v, norm, odds, prob, grade, score;
    private final int[] rank, ids, position;
    private final double[] curvature;
    private final double[][] h;
    private byte[][] current, next;
    private final boolean[] fixed;
    private double[][] columns, basis;
    private double[] blocks;
    private int n, groups, j, t, pass, size, width, count, cursor, row, skip;
    private int integers, scans;
    private double lo, hi, potential, target, stepSize, descent, beta, tilt;
    private boolean accepted;
    private boolean rejected;
    private long[][] balance;
    private int[] sides, axes;
    private int active;
    private int limit, lead, peer, kept, free, pivot;
    private double merit;
    private boolean conditioned, displaced, diffuse;
    private boolean refit;
    private double dispersion;
    private enum Adjustment { NONE, PREFIX, RECENTER, LEVERAGE }
    private Adjustment adjustment = Adjustment.NONE;
    private int observed = -1, exterior, suggested;
    private final CountPackingLayer layer = new CountPackingLayer();

    // Only a completed, unconstrained posterior may propose a fresh section.
    int suggestedCount() { return rejected() && !conditioned ? suggested : 0; }

    private double center, predicted, uncertainty;

    // The leading packing is an independent, soft observation. Item count
    // is invariant under population order. No reference to the pool escapes.
    void observe(long[] best) {
        if (budget.remainingWork() < 2L * best.length) return;
        budget.wordOperations(2 * best.length, best.length);
        observed = 0;
        for (long word : best) observed += Long.bitCount(word);
    }

    // The caller establishes CountPackingStructure's long-safe literal
    // binary domain. All retained input arrays are immutable.
    static CountPackingDiagram create(long[][] a, long[] rhs, long[] c, long wanted, double[] x, double[] price,
            double[] loss, int[] rank, PlanningBudget budget, long work) {
        int d = rhs.length + 2, n = c.length;
        // Even the first scalar pass needs a binary search on temperature.
        long startup = Integer.SIZE * (19L * n + 3L * rhs.length + 3) / 4 + 2L * n;
        if (work < startup || budget.remainingWork() < startup) return null;
        double gap = -wanted;
        for (int i = 0; i < n; i++) gap += c[i] * x[i];
        budget.wordOperations(2 * n, 2 * n);
        if (!(gap > 0) || !Double.isFinite(gap)) return null;
        long bytes = 8192L + 16L * d * d + 192L * d + 144L * n + 64L * WIDTH;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var out = new CountPackingDiagram(a, rhs, c, wanted, x, price, loss, rank, budget, gap, bytes);
            bytes = 0;
            return out;
        } finally {
            budget.release(bytes);
        }
    }

    private CountPackingDiagram(long[][] a, long[] rhs, long[] c, long wanted, double[] x, double[] price,
            double[] loss, int[] rank, PlanningBudget budget, double gap, long bytes) {
        this.a = a;
        this.c = c;
        this.x = x;
        this.price = price;
        this.loss = loss;
        this.rank = rank;
        this.gap = gap;
        hi = gap;
        this.budget = budget;
        memory = bytes;
        all = c.length;
        m = rhs.length;
        d = m + 2;
        ids = new int[all];
        fixed = new boolean[all];
        norm = new double[all];
        prob = new double[all];
        odds = new double[all];
        z = new double[d];
        step = new double[d];
        temp = new double[d];
        err = new double[d];
        v = new double[Math.max(BLOCK, d)];
        h = new double[d][d];
        this.rhs = new double[d];
        curvature = new double[all];
        bound = Arrays.copyOf(rhs, m + 1);
        bound[m] = -wanted;
        score = new double[2 * WIDTH];
        grade = new double[WIDTH];
        position = new int[2 * WIDTH];
        table = new long[PATTERNS * ((all + BLOCK - 1) / BLOCK)];
    }

    private long coefficient(int r, int i) { return r == m ? -c[i] : a[r][i]; }
    private static double logistic(double price) { return 1 / (1 + Math.exp(price)); }
    private void price() {
        double t = .5 * (lo + hi), total = t;
        for (var p : price)
            if (p > 1.e-7) total += t;
        for (var q : loss) total += q * logistic(q / t);
        integers += 9 * all + m;
        scans += m + all;
        if (total > gap)
            hi = t;
        else
            lo = t;
        if (++pass >= Integer.SIZE) {
            stage = Stage.FACE;
            pass = 0;
        }
    }

    private void face(long work) {
        // Leave less than half an expected reversal in the fixed tail.
        double omitted = 0;
        n = all;
        while (n > 0 && (omitted += logistic(loss[rank[n - 1]] / hi)) <= .5) n--;
        integers += (all - n + 1) * 8;
        scans += 2 * all;
        if (n == 0 || work < (long) n * d * d) {
            stage = Stage.DONE;
            return;
        }
        groups = (n + BLOCK - 1) / BLOCK;
        long bytes = 512L + 16L * n * (4 + d) + 8L * PATTERNS * groups + 2L * WIDTH * (groups + 32L);
        if (!budget.tryReserveSpare(bytes)) {
            stage = Stage.DONE;
            return;
        }
        memory += bytes;
        current = new byte[WIDTH][groups];
        next = new byte[WIDTH][groups];
        columns = new double[n][d];
        basis = new double[n][d];
        blocks = new double[groups * PATTERNS];
        for (int i = 0; i < n; i++) ids[i] = rank[i];
        for (int i = n; i < all; i++) {
            int id = rank[i];
            fixed[id] = x[id] > .5;
            if (fixed[id]) {
                observed--;
                exterior++;
            }
        }
        integers += all - n;
        scans += 2 * all;
        stage = Stage.BOUNDS;
    }

    private void bounds() {
        for (int i = 0; i < all; i++)
            if (fixed[i]) bound[row] -= coefficient(row, i);
        double sum = 0, square = 0;
        for (int i = 0; i < n; i++) {
            double w = columns[i][row] = coefficient(row, ids[i]);
            sum += w;
            square += w * w;
        }
        double mean = sum / n;
        // A weak row still needs a positive slack price. Scale its floor
        // by the whole column spread. Preserve the LP's mean log odds
        // through the compensating change to the delivery equation.
        double seed = (row == m ? 1 : price[row]) / hi;
        z[row] = Math.max(seed, 1 / Math.sqrt(Math.max(1., square - sum * mean)));
        if (row != m)
            tilt += (z[row] - seed) * sum;
        else if (sum < 0)
            z[row] = Math.max(z[row], seed - tilt / sum);
        integers += all + 3 * n + 18;
        scans += 2 * all + n;
        if (++row > m) stage = Stage.INITIAL;
    }

    private double dot(double[] left, double[] right) {
        double out = 0;
        for (int r = 0; r <= m; r++) out += left[r] * right[r];
        return out;
    }

    // Minimize q.b + sum log(1+exp(-q.a)) - sum log(q) for positive
    // prices q. The Hessian is a weighted Gram matrix plus a positive diagonal.
    private void initial() {
        potential = 0;
        for (int r = 0; r <= m; r++) {
            Arrays.fill(h[r], 0);
            double s = 1 / z[r];
            h[r][r] = s * s;
            rhs[r] = bound[r] - s;
            potential += z[r] * bound[r] - Math.log(z[r]);
        }
        j = 0;
        stage = Stage.TERMS;
        integers += d * 12;
        scans += d * d;
    }

    private void term() {
        var w = columns[j];
        double q = dot(w, z), p = prob[j] = logistic(q);
        odds[j] = q;
        potential += Math.max(0., -q) + Math.log1p(Math.exp(-Math.abs(q)));
        double variance = p * (1 - p);
        for (int r = 0; r <= m; r++) {
            rhs[r] -= p * w[r];
            double factor = variance * w[r];
            for (int l = 0; l <= r; l++) h[r][l] += factor * w[l];
        }
        integers += d * (d + 5) + 24;
        scans += d * (d + 2);
        if (++j == n) {
            stage = Stage.PIVOT;
            row = 0;
        }
    }

    private void pivot() {
        double inv = 1 / Math.sqrt(h[row][row]);
        temp[row] = inv;
        v[row] = step[row] = rhs[row] * inv;
        for (int r = row + 1; r <= m; r++) {
            double f = h[r][row] *= inv;
            rhs[r] -= f * v[row];
            for (int l = row + 1; l <= r; l++) h[r][l] -= f * h[l][row];
        }
        int width = m - row;
        integers += width * (width + 4) + 4;
        scans += width * (width + 4) + 5;
        if (++row > m) stage = Stage.SOLVE;
    }

    private void solve() {
        descent = 0;
        stepSize = 1;
        for (int r = m; r >= 0; r--) {
            descent += v[r] * v[r];
            for (int l = r + 1; l <= m; l++) step[r] -= step[l] * h[l][r];
            step[r] *= temp[r];
            if (step[r] > 0) stepSize = Math.min(stepSize, .98 * z[r] / step[r]);
        }
        integers += d * (d + 9);
        scans += d * (d + 6);
        if (!Double.isFinite(descent)) {
            stage = Stage.DONE;
            return;
        }
        // End once the predicted reduction falls below half a nat
        // divided among all coordinates, or at the paid iteration ceiling.
        if (descent * d <= 1. || ++pass >= Integer.SIZE) {
            j = 0;
            // A positive marginal LP loss below the full delivery margin
            // signals a priced exterior which the endpoint may need. A
            // wholly tied face has no such ranking. This never fixes a bit.
            double boundary = n == all ? 0. : loss[rank[n]];
            scans += 2;
            integers += 2;
            if (!(boundary > 0. && boundary <= gap)) {
                stage = Stage.PRIOR;
                return;
            }
            for (int i = 0; i < n; i++) dispersion += prob[i] * (1 - prob[i]);
            // H is the sum of v_i*a_i*a_i' and a positive diagonal. Thus
            // |sum v_i*a_i'*step| <= sqrt(sum v_i * step'*H*step).
            // Keep a pending Newton move from deciding a half-item tie.
            uncertainty = Math.sqrt(dispersion * descent);
            integers += 3 * n + 8;
            scans += n;
            stage = Stage.CAVITY;
            return;
        }
        j = -1;
        stage = Stage.LINE;
    }

    private void line() {
        if (j < 0) {
            target = 0;
            for (int r = 0; r <= m; r++) {
                double q = temp[r] = z[r] - stepSize * step[r];
                target += q * bound[r] - Math.log(q);
            }
            integers += 12 * d;
            scans += 4 * d;
            j = 0;
        }
        double q = dot(columns[j], temp);
        target += Math.max(0., -q) + Math.log1p(Math.exp(-Math.abs(q)));
        integers += d * 2 + 18;
        scans += 2 * d;
        if (++j < n) return;
        if (target <= potential - .01 * descent * stepSize) {
            System.arraycopy(temp, 0, z, 0, d);
            scans += d;
            stage = Stage.INITIAL;
        } else if ((stepSize *= .5) > 1.e-6)
            j = -1;
        else {
            j = 0;
            stage = Stage.PRIOR;
        }
    }

    // Estimate the binary posterior after omitting one Bernoulli covariance.
    // L is the last Cholesky factor, H = L L', step = H^-1 times residual.
    // With v=p(1-p), h=a'H^-1a, sum(v*h)/sum(v) is the average squared
    // size of a whole-column move in the whitened coordinates. Above
    // one, require independent evidence for a change. No estimate is a cut.
    private void cavity() {
        var w = columns[j];
        double radius = 0., drift = 0.;
        for (int r = 0; r <= m; r++) {
            double y = w[r];
            drift += y * step[r];
            for (int l = 0; l < r; l++) y -= h[r][l] * v[l];
            y = v[r] = y * temp[r];
            radius += y * y;
        }
        double p = prob[j], leverage = p * (1 - p) * radius;
        dispersion -= leverage;
        double left = 1 - leverage;
        double logit = (drift + (p - .5) * radius) / left - odds[j];
        integers += d * (d + 6) + 24;
        scans += d * (d + 5) + 10;
        if (left > 0. && Double.isFinite(logit) && (dispersion >= 0. || observed >= 0)) {
            // Index by original column through sorting and the fixed prefix.
            // The later inverse pass can then reuse this storage.
            curvature[ids[j]] = logit;
            if (observed >= 0) {
                // Raw basis storage is free until inverse(), after pruning.
                norm[j] = radius;
                basis[j][0] = logistic(-logit);
                center += p;
                predicted += basis[j][0];
                integers += 12;
                scans += 4;
            }
            if (++j < n) return;
            diffuse = conditioned = dispersion >= 0.;
            if (!conditioned && observed >= 0) {
                double predictedCount = Math.rint(center);
                if (predictedCount >= 0 && predictedCount <= n) suggested = exterior + (int) predictedCount;
                boolean original = predictedCount == observed;
                displaced = !original;
                boolean revised = Math.rint(predicted) == observed;
                if (Math.abs(center - predicted) >= 1.) {
                    // A whole-item displacement: use the corroborated center,
                    // with the leave-one-out estimate for uncertain choices.
                    if (revised) adjustment = Adjustment.RECENTER;
                    else if (original) adjustment = Adjustment.PREFIX;
                } else if (revised && Math.abs(center - observed) > .5 + uncertainty) {
                    // Rounding alone can change the count. Keep continuous
                    // odds and use the posterior for ordering and support.
                    adjustment = Adjustment.LEVERAGE;
                }
                integers += 17;
            }
        }
        j = 0;
        stage = Stage.PRIOR;
    }

    private void prior() {
        double prior = prob[j];
        if (adjustment != Adjustment.NONE) {
            int id = ids[j];
            double p = basis[j][0];
            if (adjustment == Adjustment.RECENTER) {
                odds[j] = -curvature[id];
                prob[j] = p;
            }
            curvature[id] = p;
            scans += 7;
            integers += 2;
        }
        double norm2 = 1.;
        var w = columns[j];
        for (int r = 0; r <= m; r++) {
            double a = w[r] *= z[r];
            norm2 += a * a;
            if (j == 0) err[r] = bound[r] * z[r] - 1;
            err[r] -= a * prob[j];
        }
        // Add the nearest cardinality as a soft observation only.
        if (j == 0) err[d - 1] = 0;
        err[d - 1] += prob[j];
        w[d - 1] = 10;
        if (adjustment == Adjustment.LEVERAGE) {
            double p = basis[j][0];
            norm[j] *= p * (1 - p);
            scans += 4;
            integers += 3;
        } else norm[j] = conditioned ? logistic(Math.abs(curvature[ids[j]])) : (norm2 - 1) * prior * (1 - prior);
        integers += d * 7 + (conditioned ? 8 : 0);
        if (conditioned) scans += 2;
        scans += 4 * d;
        if (++j == n) {
            err[d - 1] = 10 * (Math.rint(err[d - 1]) - err[d - 1]);
            stage = Stage.SORT;
            j = 1;
        }
    }

    private void sort() {
        if (j < n) {
            // Hold influential uncertain choices for the suffix.
            int l = j;
            while (l > 0 && norm[l] < norm[l - 1]) {
                double a = norm[l];
                norm[l] = norm[l - 1];
                norm[l - 1] = a;
                a = odds[l];
                odds[l] = odds[l - 1];
                odds[l - 1] = a;
                a = prob[l];
                prob[l] = prob[l - 1];
                prob[l - 1] = a;
                int q = ids[l];
                ids[l] = ids[l - 1];
                ids[l - 1] = q;
                var c = columns[l];
                columns[l] = columns[l - 1];
                columns[l - 1] = c;
                --l;
            }
            scans += (j - l) * 20 + 2;
            j++;
        }
        if (j >= n) {
            for (int r = 0; r < d; r++) {
                Arrays.fill(h[r], 0);
                h[r][r] = 1;
            }
            scans += d * d;
            // On a second face the entropy center can already explain most
            // selected bits. Freeze only a prefix with at most one expected
            // reversal. No domain fact follows from this estimate.
            double uncertainty = 0;
            while (skip + 1 < n) {
                if (conditioned) uncertainty += norm[skip];
                else {
                    double p = adjustment == Adjustment.NONE ? prob[skip] : curvature[ids[skip]];
                    uncertainty += Math.min(p, 1 - p);
                }
                if (uncertainty > 1) break;
                skip++;
            }
            integers += 4 * n;
            scans += adjustment == Adjustment.NONE ? n : 2 * n;
            j = 0;
            stage = Stage.SHRINK;
        }
    }

    private void shrink() {
        if (j < skip) {
            int id = ids[j];
            boolean choose = fixed[id] = conditioned ? curvature[id] > 0. :
                    (adjustment == Adjustment.NONE ? prob[j] : curvature[id]) > .5;
            if (choose)
                for (int r = 0; r <= m; r++) bound[r] -= coefficient(r, id);
            double delta = prob[j] - (choose ? 1 : 0);
            for (int r = 0; r < d; r++) err[r] += delta * columns[j][r];
        } else {
            int x = j - skip;
            ids[x] = ids[j];
            prob[x] = prob[j];
            odds[x] = odds[j];
            columns[x] = columns[j];
        }
        integers += 4 * d;
        scans += 4 * d;
        if (++j == n) {
            if (adjustment != Adjustment.NONE) conditioned = true;
            n -= skip;
            groups = (n + BLOCK - 1) / BLOCK;
            j = n - 1;
            stage = Stage.INVERSE;
        }
    }

    // H is the inverse covariance of still undecided columns at each depth.
    // Store H.a, a'.H.a and the rank-one update coefficient for later scoring.
    private void inverse() {
        double level = CountPackingLayer.project(h, columns[j], basis[j]);
        double weight = CountPackingLayer.include(h, basis[j], prob[j] * (1 - prob[j]), level);
        curvature[j] = level;
        norm[j] = weight;
        integers += d * (3 * d + 5) + 8;
        scans += d * (3 * d + 4);
        if (!(level >= 0) || !Double.isFinite(level)) {
            stage = Stage.DONE;
            return;
        }
        if (--j < 0) {
            stage = Stage.INITIALIZE;
            j = 0;
            size = blend == null ? 1 : blend.routes;
        }
    }

    private void prepare() {
        if (blend != null && !refit) {
            // Restore the scalar saved in the reused scratch vector.
            double variance = prob[j] * (1 - prob[j]);
            norm[j] = variance / (1 + variance * curvature[j]);
            integers += 5;
            scans += 3;
        }
        double slot = 0;
        var direction = basis[j];
        for (int r = 0; r < d; r++) slot += direction[r] * err[r];
        beta = slot;
        integers += 2 * d;
        scans += 2 * d;
        cursor = t = 0;
        stage = blend == null ? Stage.BLOCKS : Stage.PROJECT;
    }

    private void block() {
        if (t * BLOCK < j) {
            int first = t * BLOCK, stop = Math.min(j, first + BLOCK), offset = t * PATTERNS;
            var direction = basis[j];
            for (int k = first; k < stop; k++) {
                double weight = 0;
                for (int r = 0; r < d; r++) weight += direction[r] * columns[k][r];
                beta += prob[k] * weight;
                v[k - first] = weight;
            }
            for (int b = 1; b < (1 << (stop - first)); b++)
                blocks[offset + b] = blocks[offset + (b & (b - 1))] + v[Integer.numberOfTrailingZeros(b)];
            integers += (stop - first) * (2 * d + 2) + PATTERNS;
            scans += (stop - first) * (2 * d + 2) + PATTERNS * 2;
            t++;
        }
        if (t * BLOCK >= j) {
            stage = Stage.SCORE;
            cursor = 0;
            width = Math.max(1, (int) (4 * WIDTH * prob[j] * (1 - prob[j])));
            width = Math.min(width, 2 * size);
            if (blend != null && j + 1 == n) width = Math.min(width, balance.length);
        }
    }

    // The parent grade combines negative log Bernoulli mass and half
    // the squared conditional residual. Only relative grades matter.
    private void score() {
        var mask = current[cursor];
        double u = beta;
        if (blend != null) {
            u += blend.offset[blend.path[cursor]];
            integers++;
            scans += 2;
        }
        for (int a = 0; a < t; a++) u -= blocks[a * PATTERNS + mask[a]];
        // chi' = chi + (v/(1+vh))*u*u - 2*(x-p)*u + (x-p)^2*h.
        double p = prob[j], h = curvature[j];
        double a = grade[cursor] + (.5 * norm[j] * u + p) * u + .5 * p * p * h;
        score[cursor] = a;
        score[cursor + size] = a - u + (.5 - p) * h + odds[j];
        position[cursor] = cursor;
        position[cursor + size] = cursor + size;
        integers += t + 15;
        scans += 2 * t + 10;
        if (++cursor == size) {
            layer.reset(2 * size);
            stage = width == size * 2 ? Stage.COPY : Stage.SELECT;
            cursor = 0;
        }
    }

    private void select() {
        if (layer.select(score, position, width)) stage = Stage.COPY;
        integers += layer.comparisons;
        scans += layer.scans;
    }

    private void copy() {
        int k = position[cursor], r = k >= size ? k - size : k;
        var out = next[cursor];
        System.arraycopy(current[r], 0, out, 0, (j + BLOCK - 1) / BLOCK);
        if (j % BLOCK == 0) out[j / BLOCK] = 0;
        if (k >= size) out[j / BLOCK] |= (byte) (1 << (j % BLOCK));
        grade[cursor] = score[k];
        if (blend != null) {
            blend.destination[cursor] = blend.path[r];
            scans += 2;
        }
        integers += 4;
        scans += 4 + (j + BLOCK - 1) / BLOCK;
        if (++cursor == width) {
            var old = current;
            current = next;
            next = old;
            if (blend != null) {
                int[] lanes = blend.path;
                blend.path = blend.destination;
                blend.destination = lanes;
            }
            size = width;
            if (++j == n) {
                row = m;
                t = 0;
                stage = Stage.ROW;
            } else
                stage = Stage.INITIALIZE;
        }
    }

    private void row() {
        int first = t * BLOCK, stop = Math.min(n, first + BLOCK), offset = t * PATTERNS;
        for (int b = 1; b < (1 << (stop - first)); b++)
            table[offset + b] =
                    table[offset + (b & (b - 1))] + coefficient(row, ids[first + Integer.numberOfTrailingZeros(b)]);
        if (balance != null && blend == null) {
            if (first == 0) step[row] = 0;
            step[row] += table[offset + (1 << (stop - first)) - 1];
            if (stop == n) {
                step[row] /= n;
                // The worst possible loss among omitted choices bounds
                // which rows can contribute to this mask's deficit.
                temp[row] = Double.POSITIVE_INFINITY;
                for (int e = n; e < limit; e++) {
                    int id = ids[e];
                    double delta = coefficient(row, id) - step[row];
                    temp[row] = Math.min(temp[row], fixed[id] ? delta : -delta);
                }
                integers += 3 * (limit - n);
                scans += 3 * (limit - n);
            }
            integers += 2;
            scans++;
        }
        integers += PATTERNS;
        scans += 3 * PATTERNS;
        if (++t == groups) {
            cursor = count = 0;
            stage = Stage.TEST;
        }
    }

    private void test() {
        // Rows use exact signed integer sums. The proposal passes every
        // retained row here and is then rechecked against the full model.
        var mask = current[cursor];
        long remaining = bound[row];
        for (int j = 0; j < groups; j++) remaining -= table[j * PATTERNS + mask[j]];
        integers += groups + 1;
        scans += 2 * groups + 3;
        if (balance != null) {
            if (blend != null) {
                int id = blend.flipped();
                remaining += fixed[id] ? coefficient(row, id) : -coefficient(row, id);
                blend.blocked[cursor] |= remaining < 0;
                scans += 8;
                integers += 4;
                if (row == 0 && !blend.blocked[cursor]) {
                    completeRoot();
                    accepted = true;
                    stage = Stage.DONE;
                    return;
                }
            }
            balance[cursor][row] = remaining;
            if (++cursor == size) {
                cursor = t = 0;
                if (--row >= 0) stage = Stage.ROW;
                else {
                    j = n;
                    if (blend != null) conditioned = true;
                    stage = Stage.NEIGHBORHOOD;
                }
            }
            return;
        }
        if (remaining >= 0) {
            current[cursor] = current[count];
            current[count++] = mask;
        }
        if (++cursor < size) return;
        if (count == 0) {
            rejected = true;
            stage = Stage.DONE;
            return;
        }
        if (--row >= 0) {
            size = count;
            t = 0;
            stage = Stage.ROW;
            return;
        }
        mask = current[0];
        for (int j = 0; j < n; j++) fixed[ids[j]] = (mask[j / BLOCK] & (1 << (j % BLOCK))) != 0;
        scans += n * 2;
        integers += 2 * n;
        accepted = true;
        stage = Stage.DONE;
    }

    double[] completionPrices() { return z; }

    // After a rejected diagram the prices are read-only. A consumer
    // outliving the relay can keep the vector with its existing charge.
    static long priceBytes(double[] prices) { return 24L + 8L * prices.length; }

    long closeKeepingPrices() {
        if (memory == 0) throw new IllegalStateException("Diagram already closed");
        long bytes = priceBytes(z);
        memory -= bytes;
        close();
        return bytes;
    }
    int completionWidth() { return rejected() && !conditioned && !displaced ? width : 0; }

    boolean rejected() { return rejected && n < all && memory != 0; }
    boolean preparing() { return blend == null && (rejected() || stage == Stage.ROW || stage == Stage.TEST); }

    // The ordinary row filter only permutes terminal masks. On failure,
    // try the priced endpoints or a fixed choice contradicted by the live
    // population. Unanimity and truncation imply no domain restrictions.
    boolean reopen(long[] differences, int[] order, long room) {
        if (!rejected()) return false;
        budget.checkpoint();
        room = Math.min(room, budget.remainingWork());
        rejected = false;
        int arithmetic = 4 * all;
        int reads = 6 * all + width;
        // Both routes need the full integer ledger. The original external
        // route also scans at least one axis per dissenting column.
        room -= (2 * arithmetic + reads + 3) / 4 + (m + 1L) * (groups * PATTERNS + (groups + 1L) * width);
        if (room < width + 2L * n) return false;
        budget.wordOperations(arithmetic, reads);
        Arrays.fill(norm, 0);
        for (int w = 0; w < differences.length; w++) {
            long diverse = differences[w];
            while (diverse != 0) {
                norm[order[64 * w + Long.numberOfTrailingZeros(diverse)]] = 1;
                diverse &= diverse - 1;
            }
        }
        for (int i = 0; i < n; i++) norm[ids[i]] = 0;
        limit = n;
        for (int i = 0; i < all; i++) if (norm[i] != 0) ids[limit++] = i;
        if (!conditioned && (limit == n || room < (long) (limit - n) * width + 2L * n)) return false;
        long bytes = 128L + 4L * (n + d) + width * (32L + 8L * (m + 1));
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        balance = new long[width][m + 1];
        sides = new int[n];
        axes = new int[d];
        Arrays.fill(grade, 0, width, Double.POSITIVE_INFINITY);
        row = m;
        size = width;
        t = 0;
        stage = Stage.ROW;
        return true;
    }

    // A move outside the face must replace an active item of the opposite
    // sign. Use the mean column as its stand-in for the first estimate.
    private void escape() {
        int e = ids[j];
        var slack = balance[cursor];
        if (j == n) {
            active = 0;
            for (int r = m; r >= 0; r--) {
                if (slack[r] + temp[r] >= 0) continue;
                axes[active++] = r;
                rhs[r] = slack[r] - step[r];
                err[r] = slack[r] + step[r];
            }
            integers += d + 2 * active;
            scans += 2 * d + 4 * active;
        }
        double loss = 0;
        for (int k = 0; k < active; k++) {
            int r = axes[k];
            double amount = fixed[e] ? rhs[r] + coefficient(r, e) : err[r] - coefficient(r, e);
            integers++;
            scans += 3;
            if (amount < 0) {
                integers += 2;
                scans++;
                loss -= z[r] * amount;
                if (loss >= grade[cursor]) break;
            }
        }
        if (loss < grade[cursor]) {
            grade[cursor] = loss;
            position[cursor] = e;
        }
        scans += 5;
        if (++j < limit) return;
        j = n;
        if (++cursor == width) stage = Stage.CHOOSE;
    }

    // An unresolved exterior may require more than an exchange. Each
    // route reverses one frozen choice, with the same active covariance.
    // The categorical decision is carried alongside the ordinary masks.
    private Blend blend;
    private final class Blend {
        private final int[] source = new int[Math.min(WIDTH, all - n)];
        private final double[] offset = new double[source.length];
        private int[] path = new int[WIDTH], destination = new int[WIDTH];
        private final boolean[] blocked = new boolean[WIDTH];
        private final double cutoff = Math.log(width - 1.);
        private int routes;

        private int flipped() { return source[path[cursor]]; }

        // No new masks have been inserted yet. If all suggested roots
        // are unusable, the original one-exchange ledger is still valid.
        private void decline() {
            cursor = 0;
            j = n;
            long bytes = rootBytes();
            budget.release(bytes);
            memory -= bytes;
            blend = null;
            stage = Stage.ESCAPE;
        }

        private void restore() {
            // The exchange stage may have reused columns, err and basis.
            int id = ids[j];
            norm[id] = 1;
            double[] col = columns[j];
            for (int r = 0; r <= m; r++) {
                if (j == 0) err[r] = z[r] * bound[r] - 1;
                col[r] = z[r] * coefficient(r, id);
                err[r] -= prob[j] * col[r];
            }
            col[d - 1] = 10.;
            if (j == 0) err[d - 1] = 0.;
            err[d - 1] += prob[j];
            integers += 6 * d + 6;
            scans += 10 * d + 6;
            if (++j != n) return;
            // Conditional on the material rows, the last coordinate
            // minimizes the quadratic at k* = p.sum - H_last.e / (10 H_kk).
            // Try the other adjacent count as a soft observation only.
            double count = err[d - 1] - dot(h[d - 1], err) / (10. * h[d - 1][d - 1]);
            double seats = Math.floor(count) + Math.ceil(count) - Math.rint(count);
            integers += 2 * d + 14;
            scans += 2 * d;
            if (!Double.isFinite(seats) || seats < 0 || seats > n) {
                decline();
                return;
            }
            err[d - 1] = 10. * (seats - err[d - 1]);
            j = 0;
            stage = Stage.ROOT_COST;
        }

        private void root() {
            int id = rank[j++];
            scans += 2;
            if (norm[id] == 0) {
                double item = reversalCost(id);
                if (item <= cutoff) {
                    double value = 0.;
                    // On a diffuse face use conditional mass. If this
                    // approximation depends strongly on a single item,
                    // start all retained roots with equal weight.
                    if (diffuse) {
                        double sign = fixed[id] ? -1. : 1.;
                        for (int r = 0; r <= m; r++)
                            v[r] = err[r] - sign * z[r] * coefficient(r, id);
                        v[d - 1] = err[d - 1] - 10. * sign;
                        value = item;
                        for (int r = 0; r < d; r++)
                            value += .5 * v[r] * (dot(h[r], v) + h[r][d - 1] * v[d - 1]);
                        integers += d * (2 * d + 9) + 6;
                        scans += d * (2 * d + 10) + 4;
                    }
                    if (Double.isFinite(value)) {
                        source[routes] = id;
                        path[routes] = routes;
                        grade[routes++] = value;
                        scans += 3;
                    }
                }
            }
            if (j < all && routes < source.length) return;
            if (routes == 0) {
                decline();
                return;
            }
            if (!refit) {
                // Only the pair search overwrites the suffix directions.
                j = 0;
                size = routes;
                stage = Stage.INITIALIZE;
                return;
            }
            for (int r = 0; r < d; r++) {
                Arrays.fill(h[r], 0);
                h[r][r] = 1;
            }
            scans += d * d;
            j = n - 1;
            stage = Stage.INVERSE;
        }

        private void project() {
            int id = source[cursor];
            double v = 10. * basis[j][d - 1];
            for (int r = 0; r <= m; r++)
                v += coefficient(r, id) * z[r] * basis[j][r];
            offset[cursor] = fixed[id] ? v : -v;
            integers += 3 * d + 4;
            scans += 4 * d + 4;
            if (++cursor == routes) stage = Stage.BLOCKS;
        }
    }

    private double reversalCost(int id) {
        double value = 0.;
        for (int r = 0; r <= m; r++) value += z[r] * coefficient(r, id);
        scans += 3 * d + 5;
        integers += 2 * d + 4;
        return fixed[id] ? -value : value;
    }

    private long rootBytes() { return 512L + 9L * WIDTH + 12L * Math.min(WIDTH, all - n); }

    private void roots(long room, boolean borrowed) {
        long bytes = rootBytes();
        stage = Stage.ESCAPE;
        integers += 24;
        if (width <= 1 || !(h[d - 1][d - 1] > 0.) ||
                (!borrowed && room < (long) n * d * (refit ? d : 1)) || !budget.tryReserveSpare(bytes)) return;
        memory += bytes;
        blend = new Blend();
        j = 0;
        Arrays.fill(norm, 0.);
        scans += all;
        stage = Stage.RESTORE;
    }

    private void choose() {
        cursor = 0;
        for (int i = 1; i < width; i++) if (grade[i] < grade[cursor]) cursor = i;
        scans += 2 * width;
        if (!Double.isFinite(grade[cursor])) {
            stage = Stage.DONE;
            return;
        }
        grade[cursor] = Double.POSITIVE_INFINITY;
        lead = position[cursor];
        var slack = balance[cursor];
        for (int r = 0; r <= m; r++)
            slack[r] += fixed[lead] ? coefficient(r, lead) : -coefficient(r, lead);
        integers += d;
        scans += 3 * d;
        merit = Double.POSITIVE_INFINITY;
        kept = j = 0;
        free = n;
        peer = -1;
        stage = Stage.PARTNER;
    }

    // Find the best weighted deficit after one actual swap. The second
    // swap may reallocate resources in either direction, using other columns.
    private void partner() {
        var slack = balance[cursor];
        boolean chosen = (current[cursor][j / BLOCK] & (1 << (j % BLOCK))) != 0;
        int id = ids[j];
        sides[chosen ? kept++ : --free] = id;
        integers += 2;
        scans += 4;
        if (chosen != fixed[lead]) {
            double loss = 0;
            for (int r = m; r >= 0; r--) {
                long amount = slack[r] + (chosen ? coefficient(r, id) : -coefficient(r, id));
                integers++;
                scans += 2;
                if (amount < 0) {
                    integers += 2;
                    scans++;
                    loss -= z[r] * amount;
                    if (loss >= merit) break;
                }
            }
            if (loss < merit) {
                merit = loss;
                peer = id;
            }
        }
        if (++j != n) return;
        if (peer < 0) {
            stage = Stage.CHOOSE;
            return;
        }
        pivot = -1;
        for (int r = 0; r <= m; r++) {
            slack[r] += fixed[lead] ? -coefficient(r, peer) : coefficient(r, peer);
            if (slack[r] < 0 && (pivot < 0 || z[r] * slack[r] < z[pivot] * slack[pivot])) pivot = r;
        }
        integers += 3 * d;
        scans += 6 * d;
        if (pivot < 0) {
            complete(-1, -1);
            return;
        }
        j = 0;
        t = free;
        stage = kept == 0 || free == n ? Stage.CHOOSE : Stage.SWAP;
    }

    private void swap() {
        int give = sides[j], take = sides[t];
        scans += 3;
        var slack = balance[cursor];
        if (give != peer && take != peer) {
            integers++;
            scans += 3;
            if (slack[pivot] + coefficient(pivot, give) >= coefficient(pivot, take)) {
                int r = m;
                while (r >= 0) {
                    if (r != pivot) {
                        integers++;
                        scans += 3;
                        if (slack[r] + coefficient(r, give) < coefficient(r, take)) break;
                    }
                    r--;
                }
                if (r < 0) {
                    complete(give, take);
                    return;
                }
            }
        }
        if (++t == n) {
            t = free;
            if (++j == kept) stage = Stage.CHOOSE;
        }
    }

    private void completeRoot() {
        for (int k = 0; k < n; k++) fixed[ids[k]] = (current[cursor][k / BLOCK] & (1 << (k % BLOCK))) != 0;
        if (blend != null) {
            int id = blend.flipped();
            fixed[id] = !fixed[id];
            scans += 4;
        }
        integers += 2 * n;
        scans += 2 * n;
    }

    private void complete(int give, int take) {
        completeRoot();
        fixed[lead] = !fixed[lead];
        fixed[peer] = !fixed[peer];
        if (give >= 0) {
            fixed[give] = false;
            fixed[take] = true;
        }
        integers += 2;
        scans += 6;
        accepted = true;
        stage = Stage.DONE;
    }


    // In a diffuse face a whole frozen column may still have significant
    // posterior mass. Index the terminal balances once. For each transfer
    // a terminal must afford the difference in every physical row.
    private Bridge bridge;
    private final class Bridge {
        private static final int STRIDE = Long.SIZE;
        private final int words = (width + 63) >>> 6;
        private final long[] index = new long[STRIDE * words * d], hits = new long[words];
        private final long[] low = new long[d], high = new long[d];
        private final int[] shift = new int[d];
        private final int[] donors = new int[all], buyers = new int[all], source = new int[all];
        private final double cutoff = Math.log(width - 1.);
        private final long bytes;
        private int giveCount = n, takeCount = n, from, to, axis, lane, offered, ranked;
        private boolean checking;

        private Bridge(long bytes) {
            this.bytes = bytes;
            // Revisit ambiguous interior decisions by decreasing influence.
            // The exterior is reserved for the diffuse covariance case.
            boolean interior = blend == null && adjustment != Adjustment.NONE;
            if (interior) offered = all;
            for (int i = 0; i < n; i++) {
                int id = ids[i];
                int seat = interior ? n - i - 1 : i;
                donors[seat] = buyers[seat] = id;
                source[id] = i + 1;
            }
            j = -1;
            scans += 4 * n + all;
            integers += (interior ? 3 : 1) * n + 12;
        }

        private void offer() {
            int i = rank[offered++];
            if (source[i] != 0 && blend != null) {
                // Visit the LP's unresolved endpoints first after a displacement.
                donors[ranked] = buyers[ranked++] = i;
                integers++;
                scans += 2;
            } else if (source[i] == 0) {
                // The soft tail spends less than one expected seat per
                // omitted column, including choices unanimous in the pool.
                if (reversalCost(i) <= cutoff) {
                    if (fixed[i]) donors[giveCount++] = i;
                    else buyers[takeCount++] = i;
                }
            }
            scans += 2;
        }

        private void index() {
            if (j < 0) {
                long a = Long.MAX_VALUE, b = Long.MIN_VALUE;
                for (int i = 0; i < width; i++) {
                    long value = balance[i][axis];
                    a = Math.min(a, value);
                    b = Math.max(b, value);
                }
                low[axis] = a;
                high[axis] = b;
                // Integer bins retain the boundary. They can add tests,
                // never validate a transfer or lose a tie by rounding.
                shift[axis] = Math.max(0, Long.SIZE - Long.numberOfTrailingZeros(STRIDE) - Long.numberOfLeadingZeros(b - a));
                integers += 2 * width + 8;
                scans += 2 * width + 3;
                j = 0;
            }
            int word = j >>> 6, offset = axis * STRIDE * words + word;
            int end = Math.min(width, j + STRIDE);
            for (int i = j; i < end; i++) {
                int bin = (int) ((balance[i][axis] - low[axis]) >>> shift[axis]);
                index[offset + bin * words] |= 1L << i;
            }
            long suffix = 0;
            for (int bin = STRIDE - 1; bin >= 0; bin--) {
                int at = offset + bin * words;
                suffix |= index[at];
                index[at] = suffix;
            }
            integers += 6 * (end - j) + 3 * STRIDE;
            scans += 6 * (end - j) + 2 * STRIDE;
            j = end;
            if (j == width) {
                j = -1;
                axis++;
            }
        }

        private void match() {
            integers += 4;
            // Both orientations are considered. At least one changed
            // column must belong to the decision graph. Pair (0,0)
            // would undo itself, so start at (0,1).
            if (++to == (from >= n ? n : takeCount)) {
                to = 0;
                if (++from == giveCount) {
                    budget.release(bytes);
                    memory -= bytes;
                    bridge = null;
                    cursor = 0;
                    j = n;
                    stage = Stage.NEIGHBORHOOD;
                    return;
                }
            }
            int g = donors[from], b = buyers[to];
            scans += 2;
            if (g == b) return;
            Arrays.fill(hits, -1L);
            hits[words - 1] = -1L >>> (words * 64 - width);
            scans += words + 1;
            for (int r = m; r >= 0; r--) {
                long need = coefficient(r, b) - coefficient(r, g);
                integers += 3;
                scans += 6;
                if (need > high[r]) return;
                if (need <= low[r]) continue;
                int bin = (int) ((need - low[r]) >>> shift[r]);
                int offset = (r * STRIDE + bin) * words;
                long any = 0;
                for (int k = 0; k < words; k++) {
                    hits[k] &= index[offset + k];
                    any |= hits[k];
                }
                integers += 2 * words + 5;
                scans += 3 * words + 1;
                if (any == 0) return;
            }
            lane = 0;
            checking = true;
        }

        private boolean selected(int id) {
            int pos = source[id] - 1;
            if (pos < 0 && blend != null) {
                scans += 2;
                return fixed[id] ^ (id == blend.flipped());
            }
            return pos < 0 ? fixed[id] : (current[cursor][pos / BLOCK] & (1 << (pos % BLOCK))) != 0;
        }

        private void verify() {
            scans += words;
            while (lane < words && hits[lane] == 0) lane++;
            if (lane == words) {
                checking = false;
                return;
            }
            cursor = 64 * lane + Long.numberOfTrailingZeros(hits[lane]);
            hits[lane] &= hits[lane] - 1;
            int g = donors[from], b = buyers[to];
            integers += 15;
            scans += 14;
            if (!selected(g) || selected(b)) return;
            for (int r = m; r >= 0; r--) {
                integers += 2;
                scans += 6;
                if (balance[cursor][r] + coefficient(r, g) < coefficient(r, b)) return;
            }
            lead = g;
            peer = b;
            complete(-1, -1);
        }

        private long need() {
            if (offered < all) return 3L * d + 8;
            if (axis <= m) return 2L * width + 8L * STRIDE + 8;
            return checking ? 2L * n + 3L * d + 32 : (6L + 2L * words) * d + 16;
        }

        private void advance() {
            if (offered < all) offer();
            else if (axis <= m) index();
            else if (checking) verify();
            else match();
        }
    }

    // Two further changes may reuse an unchecked interior degree of freedom.
    // This is only a preference among heuristics. Neither an empty projection
    // nor an exhausted neighborhood certifies infeasibility.
    private Exchanges exchanges;

    private void neighborhood(long room) {
        stage = displaced ? Stage.ROOTS : Stage.ESCAPE;
        if (conditioned && width > 1) {
            conditioned = false;
            long span = (width + 63L) >>> 6;
            // Each endpoint is read both for its extrema and for its bin.
            // Refuse an index that cannot finish even those two passes.
            long setup = (m + 1L) * (6L * width + 2 * Bridge.STRIDE * span);
            long charge = 512 + 12L * all + 24L * d + 8L * span * (1 + d * Bridge.STRIDE);
            integers += 20;
            if (room >= setup && budget.tryReserveSpare(charge)) {
                memory += charge;
                bridge = new Bridge(charge);
                stage = Stage.BRIDGE;
                return;
            }
        }
        if (blend != null) {
            stage = Stage.DONE;
            return;
        }
        // A unanimous pool may still enter the priced transfer. If no
        // dissent remains, the original escape has no exterior to visit.
        if (limit == n) {
            stage = Stage.DONE;
            return;
        }
        int picked = 0;
        for (int i = 0; i < groups; i++) picked += Integer.bitCount(current[0][i]);
        integers += 2 * groups;
        scans += groups;
        if (Math.min(picked, n - picked) <= d || room < (long) d * (n + width) + n) return;
        long words = (n + 63) >>> 6;
        long bytes = 1152L + 32 * words + d * (72 + 8 * Exchanges.STRIDE * words);
        if (!budget.tryReserveSpare(bytes)) return;
        memory += bytes;
        exchanges = new Exchanges(bytes);
        refit = true;
        row = 0;
        Arrays.fill(norm, 0);
        scans += all;
        j = 0;
        stage = Stage.EXCHANGES;
    }

    private enum Move { INDEX, SCREEN, ANCHOR, ORDER, PICK, MATES, REFIT, MATCH, VERIFY }

    // The diagram's floating-point arrays are now scratch. Keep current,
    // balance, step and temp intact to allow an exterior search afterwards.
    private final class Exchanges {
        private static final int BINS = Long.SIZE, STRIDE = BINS + 1;
        private final long bytes;
        private final int words = (n + 63) >>> 6;
        private final long[] cuts = new long[d * STRIDE * words];
        private final long[] drops = new long[words], takes = new long[words], hits = new long[words];
        private final long[] chosen = new long[words];
        private final long[] min = new long[d], max = new long[d], slack = new long[d];
        private final double[] scale = new double[d], upper = new double[d], inverse = new double[d];
        private final double[] precision = new double[d], radius = new double[d], band = new double[d];
        private int word, side, flip, sign, other, mate, examined;
        private boolean drop;
        private Move move = Move.INDEX;

        private Exchanges(long bytes) { this.bytes = bytes; }

        private int bin(int r, long amount) {
            if (amount < min[r]) return -1;
            if (amount > max[r]) return BINS;
            return Math.min(BINS - 1, (int) ((amount - min[r]) * scale[r]));
        }

        // A shared prefix index over whole columns. Query bins include
        // the boundary, so ties and coarsening can only add exact checks.
        private void index() {
            int r = row;
            if (j == 0) {
                double sum = 0;
                long low = Long.MAX_VALUE, high = Long.MIN_VALUE;
                for (int i = 0; i < n; i++) {
                    long e = coefficient(r, ids[i]);
                    low = Math.min(low, e);
                    high = Math.max(high, e);
                    double q = columns[i][r] = e - step[r];
                    sum += q * q;
                }
                min[r] = low;
                max[r] = high;
                double variance = Math.max(1., sum / n);
                scale[r] = BINS / (high - low + 1.);
                band[r] = Math.sqrt(variance / 2);
                v[r] = (step[r] - low - band[r]) * scale[r];
                upper[r] = (step[r] - low + band[r]) * scale[r];
                inverse[r] = 1. / Math.sqrt(variance);
                radius[r] = Math.max(step[r] - low, high - step[r]);
                double s = 1. / z[r];
                precision[r] = 1. / (2 * variance + s * s);
                integers += 5 * n + 24;
                scans += 3 * n + 8;
            }
            int stop = Math.min(n, j + Long.SIZE);
            int offset = r * STRIDE * words + (j >>> 6);
            for (int i = j; i < stop; i++) {
                int b = bin(r, coefficient(r, ids[i]));
                cuts[offset + (b + 1) * words] |= 1L << i;
                double x = columns[i][r];
                norm[i] += x * x * precision[r];
                basis[i][r] = x * inverse[r];
            }
            long union = 0;
            for (int b = 1; b <= BINS; b++) {
                int at = offset + b * words;
                union |= cuts[at];
                cuts[at] = union;
            }
            integers += (stop - j) * 9 + BINS;
            scans += (stop - j) * 10 + 2 * BINS;
            if ((j = stop) == n) {
                j = 0;
                if (++row > m) move = Move.SCREEN;
            }
        }

        private void atLeast(int r, int b, long[] mask) {
            int head = (r * STRIDE + b) * words;
            for (int k = 0; k < words; k++) mask[k] &= ~cuts[head + k];
            integers += 2 * words;
            scans += 3 * words;
        }

        private void atMost(int r, int b, long[] mask) {
            int head = (r * STRIDE + b + 1) * words;
            for (int k = 0; k < words; k++) mask[k] &= cuts[head + k];
            integers += words;
            scans += 3 * words;
        }

        private int pop(long[] mask) {
            while (word < words) {
                long bits = mask[word];
                scans++;
                if (bits != 0) {
                    mask[word] = bits & (bits - 1);
                    integers += 3;
                    scans++;
                    return 64 * word + Long.numberOfTrailingZeros(bits);
                }
                word++;
            }
            return -1;
        }

        private boolean selected(int i) {
            return (current[cursor][i / BLOCK] & (1 << (i % BLOCK))) != 0;
        }

        // Estimate the first flip with the unknown mate replaced by the
        // active mean. The width is one standard error of a two-item mean.
        private void screen() {
            var left = balance[cursor];
            Arrays.fill(drops, -1L);
            Arrays.fill(takes, -1L);
            drops[words - 1] = takes[words - 1] = -1L >>> (words * 64 - n);
            active = 0;
            for (int r = 0; r <= m; r++) {
                if (left[r] >= radius[r]) continue;
                axes[active++] = r;
                err[r] = -left[r] * inverse[r];
                if (left[r] + band[r] >= radius[r]) continue;
                double offset = left[r] * scale[r];
                int low = (int) (v[r] - offset), high = (int) (upper[r] + offset);
                if (low > 0) atLeast(r, Math.min(BINS, low), drops);
                if (high < BINS - 1) atMost(r, Math.max(-1, high), takes);
                integers += 7;
                scans += 6;
            }
            integers += 2 * d + active + 2;
            scans += 3 * d + 3 * active + 2 * words + 2;
            word = side = 0;
            move = Move.ANCHOR;
        }

        private void anchor() {
            int id = pop(side == 0 ? drops : takes);
            if (id < 0) {
                word = 0;
                if (++side == 2) move = ++cursor == width ? Move.ORDER : Move.SCREEN;
                return;
            }
            scans += 2;
            integers += 2;
            if (selected(id) != (side == 0)) return;
            double cost = 0.;
            for (int k = 0; k < active; k++) {
                int r = axes[k];
                double e = basis[id][r];
                double missing = side == 0 ? err[r] - e : err[r] + e;
                scans += 3;
                integers += 2;
                if (missing > 0.) {
                    cost += missing * missing;
                    integers += 2;
                }
                if (cost >= grade[cursor]) return;
            }
            position[WIDTH + cursor] = id;
            grade[cursor] = cost;
            scans += 2;
        }

        // One best anchor per terminal. After removing a terminal only
        // update its ancestors in the tournament, using existing storage.
        private void winner(int k) {
            int l = 2 * k, r = l + 1;
            int a = l >= width ? l - width : position[l], b = r >= width ? r - width : position[r];
            position[k] = grade[a] < grade[b] || grade[a] == grade[b] && a < b ? a : b;
            integers += 5;
            scans += 5;
        }

        private void pick() {
            cursor = width == 1 ? 0 : position[1];
            if (!Double.isFinite(grade[cursor])) {
                budget.release(bytes);
                memory -= bytes;
                exchanges = null;
                cursor = 0;
                j = n;
                stage = Stage.ROOTS;
                return;
            }
            grade[cursor] = Double.POSITIVE_INFINITY;
            for (int k = (cursor + width) >>> 1; k > 0; k >>>= 1) winner(k);
            flip = position[WIDTH + cursor];
            sign = selected(flip) ? 1 : -1;
            for (int r = 0; r <= m; r++) {
                double q = balance[cursor][r] + sign * columns[flip][r];
                rhs[r] = (q - 1. / z[r]) * precision[r] - z[r];
            }
            integers += 6 * d + 3;
            scans += 6 * d + 4;
            Arrays.fill(chosen, 0);
            for (int k = 0; k < groups; k++) {
                long part = current[cursor][k];
                int bit = k * BLOCK, lane = bit >>> 6;
                chosen[lane] |= part << bit;
                if ((bit & 63) > 64 - BLOCK && lane + 1 < words)
                    chosen[lane + 1] |= part >>> (64 - bit);
            }
            integers += 5 * groups;
            scans += 4 * groups + words;
            examined = j = 0;
            move = Move.MATES;
        }

        // The remaining two changes have diagonal variance 2*variance.
        // Include the exponential slack (mean 1/z) from the entropy model.
        // Drop terms common to every possible mate of this anchor.
        private void rate() {
            score[j] = Double.POSITIVE_INFINITY;
            integers += 2;
            scans += 3;
            if (selected(j) != (sign > 0)) {
                double dot = 0.;
                for (int r = 0; r <= m; r++) dot += columns[j][r] * rhs[r];
                score[j] = norm[j] - 2 * sign * dot;
                integers += 2 * d + 2;
                scans += 2 * d + 2;
            }
            if (++j == n) move = Move.REFIT;
        }

        // Spend one mate alternative for each of the three changes still
        // open after the anchor. Never reuse either column in the last pair.
        private void refit() {
            if (examined++ == 3) { move = Move.PICK; return; }
            mate = 0;
            for (int i = 1; i < n; i++) if (score[i] < score[mate]) mate = i;
            scans += 2 * n;
            if (!Double.isFinite(score[mate])) { move = Move.PICK; return; }
            score[mate] = Double.POSITIVE_INFINITY;
            for (int k = 0; k < words; k++) {
                drops[k] = chosen[k];
                takes[k] = ~chosen[k];
            }
            takes[words - 1] &= -1L >>> (words * 64 - n);
            int give = sign > 0 ? flip : mate, take = sign > 0 ? mate : flip;
            drops[give >>> 6] &= ~(1L << give);
            takes[take >>> 6] &= ~(1L << take);
            integers += words + 10;
            scans += 3 * words + 6;
            active = 0;
            for (int r = 0; r <= m; r++) {
                long delta = coefficient(r, ids[give]) - coefficient(r, ids[take]);
                slack[r] = balance[cursor][r] + delta;
                if (slack[r] >= 0) continue;
                axes[active++] = r;
                int low = bin(r, min[r] - slack[r]), high = bin(r, max[r] + slack[r]);
                if (low > 0) atLeast(r, low, drops);
                if (high < BINS - 1) atMost(r, high, takes);
                integers += 11;
                scans += 7;
            }
            integers += 3 * d;
            scans += 5 * d;
            if (active == 0) { publish(-1, -1); return; }
            int x = 0, y = 0;
            for (int k = 0; k < words; k++) {
                x += Long.bitCount(drops[k]);
                y += Long.bitCount(takes[k]);
            }
            scans += 2 * words;
            integers += 4 * words;
            if (x == 0 || y == 0) return;
            drop = x < y;
            other = 0;
            move = Move.MATCH;
        }

        // Iterate only the smaller side. All still-negative axes must be
        // met by the same last column, then check the full integer ledger.
        private void match() {
            word = other;
            j = pop(drop ? drops : takes);
            other = word;
            if (j < 0) { move = Move.REFIT; return; }
            System.arraycopy(drop ? takes : drops, 0, hits, 0, words);
            scans += 2 * words;
            for (int k = 0; k < active; k++) {
                int r = axes[k];
                long term = coefficient(r, ids[j]);
                if (drop) atMost(r, bin(r, term + slack[r]), hits);
                else atLeast(r, bin(r, term - slack[r]), hits);
                long any = 0;
                for (long x : hits) any |= x;
                integers += words + 6;
                scans += words + 5;
                if (any == 0) return;
            }
            word = 0;
            move = Move.VERIFY;
        }

        private void verify() {
            int id = pop(hits);
            if (id < 0) { move = Move.MATCH; return; }
            int give = ids[drop ? j : id], take = ids[drop ? id : j];
            for (int r = m; r >= 0; r--) {
                integers += 2;
                scans += 3;
                if (slack[r] + coefficient(r, give) < coefficient(r, take)) return;
            }
            publish(give, take);
        }

        private void publish(int give, int take) {
            lead = ids[flip];
            peer = ids[mate];
            complete(give, take);
        }

        private long need() {
            return switch (move) {
                case INDEX -> 5L * n + 640;
                case SCREEN -> (21L + 4L * words) * d;
                case ANCHOR -> 4L * d + words + 8;
                case ORDER -> 4L * width;
                case PICK -> 80 + 6L * d + 4L * groups;
                case MATES -> 2L * d + 8;
                case REFIT -> 3L * n + (10L + 3L * words) * d + 40;
                case MATCH -> (8L + 3L * words) * d + 6L * words + 12;
                case VERIFY -> 2L * n + 3L * d + words + 20;
            };
        }

        private void act() {
            switch (move) {
                case INDEX -> index();
                case SCREEN -> screen();
                case ANCHOR -> anchor();
                case ORDER -> {
                    for (int k = width - 1; k > 0; k--) winner(k);
                    move = Move.PICK;
                }
                case PICK -> pick();
                case MATES -> rate();
                case REFIT -> refit();
                case MATCH -> match();
                case VERIFY -> verify();
            }
        }
    }

    boolean[] result() { return accepted ? fixed : null; }
    private boolean parked;

    boolean parked() { return parked; }

    // A normal visit owns its decreasing grant, even across worker migration.
    boolean advance(long allowance) {
        return advance(allowance, false);
    }

    // A sampler may lend only its remaining turn. Hitting that turn's
    // boundary yields the diagram without consuming the sampler's next step.
    boolean advance(long allowance, boolean borrowed) {
        parked = false;
        if (stage == Stage.DONE) return true;
        budget.checkpoint();
        long room = Math.min(allowance, budget.remainingWork());
        integers = scans = 0;
        while (stage != Stage.DONE) {
            long available = room - ((2 * integers + scans + 3) >> 2);
            long need = switch (stage) {
                case PRICE,FACE -> 6L*all+d;
                case BOUNDS -> 4L*all+16;
                case TERMS,PIVOT,INITIAL -> (long)d*(d+12)+32;
                case SOLVE -> (long)d*(d+12)+32+2*n;
                case CAVITY -> (long)d*(d+8)+40;
                case LINE,PRIOR,SHRINK -> 12L*d+32;
                case SORT -> 8L*n+d*d;
                case INVERSE -> 3L*d*d+6*d+10;
                case INITIALIZE -> 2L*d + (blend == null ? 0 : 4);
                case BLOCKS -> BLOCK*(2L*d+3)+PATTERNS;
                case SELECT -> 5L * (layer.span() + 1);
                case SCORE,COPY -> groups+16L;
                case ROW -> 2L*PATTERNS + (balance == null || blend != null ? 0L : 3L * (limit - n));
                case TEST -> groups+2L*n+(blend == null ? 4 : 16);
                case ROOTS -> all + 16L;
                case RESTORE -> 8L*d+16;
                case ROOT_COST -> 2L*d*d+11*d+20;
                case PROJECT -> 3L*d+6;
                case NEIGHBORHOOD -> 2L * groups + (conditioned ?
                        (adjustment == Adjustment.NONE ? 2L : 3L) * all + 32 : all + 12);
                case BRIDGE -> bridge.need();
                case EXCHANGES -> exchanges.need();
                case ESCAPE -> (j == n ? 6L : 3L) * d + 12;
                case CHOOSE -> width+2L*d+12;
                case PARTNER -> 6L*d+2L*n+18;
                case SWAP -> 2L*d+2L*n+16;
                case DONE -> 0L;
            };
            if (available < need) {
                if (borrowed) parked = true;
                else stage = Stage.DONE;
                break;
            }
            if (2*integers+scans>0 && ((2*integers+scans+3)>>2)+need>CountPortfolioPolicy.MIN_QUANTUM) break;
            switch(stage) {
                case PRICE -> price();
                case FACE -> face(available);
                case BOUNDS -> bounds();
                case INITIAL -> initial();
                case TERMS -> term();
                case PIVOT -> pivot();
                case SOLVE -> solve();
                case LINE -> line();
                case CAVITY -> cavity();
                case PRIOR -> prior();
                case SORT -> sort();
                case INVERSE -> inverse();
                case SHRINK -> shrink();
                case INITIALIZE -> prepare();
                case BLOCKS -> block();
                case SCORE -> score();
                case SELECT -> select();
                case COPY -> copy();
                case ROW -> row();
                case TEST -> test();
                case NEIGHBORHOOD -> neighborhood(available);
                case BRIDGE -> bridge.advance();
                case EXCHANGES -> exchanges.act();
                case ESCAPE -> escape();
                case CHOOSE -> choose();
                case ROOTS -> roots(available, borrowed);
                case RESTORE -> blend.restore();
                case ROOT_COST -> blend.root();
                case PROJECT -> blend.project();
                case PARTNER -> partner();
                case SWAP -> swap();
                case DONE -> {}
            }
        }
        budget.wordOperations(integers,scans);
        return stage==Stage.DONE;
    }

    @Override public void close() {
        stage = Stage.DONE;
        parked = false;
        bridge = null;
        blend = null;
        budget.release(memory);
        memory = 0;
    }
}
