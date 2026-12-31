// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * A cardinality section of a priced Boolean model. The number of seats is
 * a proposal. All exclusions, including the covariance approximation and
 * layer truncation, are private to this search. Original rows remain intact.
 */
final class CountPackingSection implements AutoCloseable {
    private static final int WIDTH = CountPackingLayer.WIDTH, BLOCK = CountPackingLayer.BLOCK;
    private static final int MASKS = 1 << BLOCK;
    private final CountPackingLayer layer = new CountPackingLayer();
    private enum Stage {
        CENTER,
        FILL,
        AUDIT,
        MODEL,
        TERMS,
        FACTOR,
        NEWTON,
        UNIT,
        INIT,
        CHOOSE,
        ORDER,
        FIX,
        SUFFIX,
        PROJECT,
        RANK,
        SELECT,
        COPY,
        ROW,
        CHECK,
        POINT,
        BALANCE,
        MOVE,
        DONE
    }

    private final PlanningBudget budget;
    private final long[][] a;
    private final long[] profit, capacity;
    private final long target;
    private final int n, m, d, last, seats;
    private long memory;
    private final double[][] col, gram, dir, diag;
    private final double[] z, step, rhs, scaled, grad, var, prob, odds, influence;
    private final double[] level, update, free, dots;
    private final long[] bound, maskSum;
    private final int[] order, byInfluence, merge, rank;
    private int run, mandatory, forbidden;
    private final boolean[] pick;
    private final double[] score, mass, priority;
    private final int[] count;
    private int[] selected, pop;
    private byte[][] beam, future;
    private double[][] projection, next;
    private final double[] increment;
    private int drop, available, candidate, face;
    private Stage stage = Stage.CENTER;
    private int i, j, r, row, cut, pos, cells, card, choices, it;
    private double trace, frobenius, base;
    private int ops, scans;
    private int route, width, kept;
    private boolean corrected, found;

    // A successful tight-row fill skips the fit. Center and audit cost
    // 16n + 27 quarters per row, marking and filling at least 20n + 18
    // more. Building a gradient and pricing all items is no cheaper.
    static long setup(int items, int rows) {
        return ((rows + 1L) * (16L * items + 27) + 20L * items + 18 + 3) / 4;
    }

    static CountPackingSection create(long[][] a, long[] b, long[] profit, long target, int seats, double[] price,
            PlanningBudget budget, long room) {
        int n = profit.length, d = b.length + 2;
        if (b.length == 0 || seats <= 0 || seats >= n || price == null || price.length != d
                || Math.min(room, budget.remainingWork()) < setup(n, b.length))
            return null;
        int words = (n + BLOCK - 1) / BLOCK;
        // Three column tables, one small Hessian, block sums, two prefix
        // buffers and rank scratch. The marginal correction needs at most
        // max(2, d / 2) projected residuals per buffer.
        long bytes = 8192L + 24L * d * d + 256L * d + (192L + 24L * d) * n + WIDTH * (248L + 2L * words)
                + 16L * MASKS * words;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var out = new CountPackingSection(a, b, profit, target, seats, price, budget, bytes, words);
            bytes = 0;
            return out;
        } finally {
            budget.release(bytes);
        }
    }

    private CountPackingSection(long[][] a, long[] b, long[] profit, long target, int seats, double[] price,
            PlanningBudget budget, long memory, int words) {
        this.budget = budget;
        this.memory = memory;
        this.a = a;
        this.capacity = b;
        this.profit = profit;
        this.target = target;
        this.n = profit.length;
        this.m = b.length;
        this.d = m + 2;
        last = m + 1;
        this.seats = seats;
        col = new double[n][d];
        gram = new double[d][d];
        dir = new double[n][d];
        diag = new double[n][d];
        z = Arrays.copyOf(price, d);
        z[last] = 0;
        step = new double[Math.max(BLOCK, d)];
        rhs = new double[d];
        scaled = new double[d];
        grad = new double[d];
        var = new double[n];
        prob = new double[n];
        odds = new double[n];
        influence = new double[n];
        order = new int[n];
        byInfluence = new int[n];
        merge = new int[n];
        pick = new boolean[n];
        level = new double[n];
        update = new double[n];
        free = new double[d];
        bound = new long[last];
        dots = new double[words * MASKS];
        maskSum = new long[words * MASKS];
        score = new double[2 * WIDTH];
        priority = new double[2 * WIDTH];
        mass = new double[WIDTH];
        rank = new int[2 * WIDTH];
        selected = new int[WIDTH];
        pop = new int[WIDTH];
        count = new int[2 * WIDTH];
        beam = new byte[WIDTH][words];
        future = new byte[WIDTH][words];
        int lanes = Math.max(2, d / 2);
        projection = new double[lanes][d];
        next = new double[lanes][d];
        increment = new double[2 * WIDTH];
    }

    private long value(int i, int k) { return k == m ? -profit[i] : a[k][i]; }
    private static double dot(double[] a, double[] b) {
        double s = 0;
        for (int k = 0; k < a.length; k++) s += a[k] * b[k];
        return s;
    }

    // Add an exact count coordinate to the heuristic subproblem. For fixed
    // count K subtracting K times a row mean preserves its residual. Shift
    // the free dual coordinate to leave every initial column logit unchanged.
    private void center() {
        if (!(z[r] > 0.) || !Double.isFinite(z[r])) {
            stage = Stage.DONE;
            return;
        }
        long bound = r == m ? -target : capacity[r];
        // Both the k chosen columns and the n-k omitted columns give a
        // lower bound for this row, including the signed delivery row.
        // These products fit the signed box (n <= 512, row L1 < 2^50).
        // Only the guessed cardinality is abandoned on a contradiction.
        long sum = 0, low = Long.MAX_VALUE, high = Long.MIN_VALUE;
        for (int u = 0; u < n; u++) {
            long v = value(u, r);
            sum += v;
            low = Math.min(low, v);
            high = Math.max(high, v);
        }
        ops += 3 * n + 5;
        scans += n;
        if (seats * low > bound || sum - (n - seats) * high > bound) {
            stage = Stage.DONE;
            return;
        }
        // Equality fixes an entire class. Store the forced choices in
        // the order scratch until the first ranking pass takes ownership.
        if (low != high && (seats * low == bound || sum - (n - seats) * high == bound)) {
            boolean choose = seats * low != bound;
            int flag = choose ? 1 : -1;
            ops += 4 * n + 6;
            scans += 3 * n;
            for (int u = 0; u < n; u++) {
                if (value(u, r) == (choose ? high : low) || order[u] == flag) continue;
                if (order[u] != 0) {
                    stage = Stage.DONE;
                    return;
                }
                order[u] = flag;
                if (choose) mandatory++;
                else forbidden++;
            }
        }
        double avg = (double) sum / n;
        z[last] += z[r] * avg;
        for (int u = 0; u < n; u++) col[u][r] = value(u, r) - avg;
        rhs[r] = bound - seats * avg;
        ops += n + 5;
        scans += 2 * n + 3;
        if (++r == last) {
            rhs[last] = seats;
            for (var w : col) w[last] = 1.;
            scans += n;
            stage = mandatory + forbidden == 0 ? Stage.MODEL : Stage.FILL;
        }
    }

    private void fill() {
        if (mandatory > seats || forbidden > n - seats) {
            stage = Stage.DONE;
            return;
        }
        int open = seats - mandatory;
        for (int u = 0; u < n; u++) {
            pick[u] = order[u] > 0 || order[u] == 0 && open > 0;
            if (pick[u] && order[u] == 0) open--;
        }
        ops += 3 * n + 3;
        scans += 2 * n;
        row = m;
        stage = Stage.AUDIT;
    }

    private void audit() {
        long room = row == m ? -target : capacity[row];
        for (int u = 0; u < n; u++) if (pick[u]) room -= value(u, row);
        ops += n + 2;
        scans += 3 * n;
        if (room < 0) stage = Stage.MODEL;
        else if (--row < 0) {
            stage = Stage.DONE;
            found = true;
        }
    }

    // Fit the exponential-family approximation with the diagram's dual
    // prices as a warm start. Exponential slack has mean 1/z and variance
    // 1/z^2. The count equality has no slack or nonnegativity constraint.
    private void model() {
        for (int k = 0; k < d; k++) {
            Arrays.fill(gram[k], 0);
            double slack = k == last ? 0 : 1. / z[k];
            grad[k] = rhs[k] - slack;
            gram[k][k] = slack * slack;
        }
        ops += 4 * d;
        scans += d * d + 4 * d;
        i = 0;
        stage = Stage.TERMS;
    }

    private void term() {
        var w = col[i];
        double rate = dot(w, z), p = 1. / (1. + Math.exp(rate));
        double v = p * (1 - p);
        for (int k = 0; k < d; k++) grad[k] -= p * w[k];
        ops += 4 * d + 12;
        scans += 5 * d;
        // Keep every column in the gradient. Ignore low-curvature
        // terms only in the local preconditioner, never in the model.
        if (v * (2 * d) >= 1.) {
            for (int k = 0; k < d; k++) {
                double f = v * w[k];
                for (int l = 0; l <= k; l++) gram[k][l] += f * w[l];
            }
            ops += d * (d + 2);
            scans += d * (d + 2);
        }
        if (++i == n) {
            r = 0;
            stage = Stage.FACTOR;
        }
    }

    private void factor() {
        double f = gram[r][r];
        if (!(f > 0.)) {
            stage = Stage.DONE;
            return;
        }
        f = gram[r][r] = 1. / Math.sqrt(f);
        grad[r] *= f;
        for (int l = r + 1; l < d; l++) {
            double g = gram[l][r] *= f;
            grad[l] -= g * grad[r];
            for (int u = r + 1; u <= l; u++) gram[l][u] -= g * gram[u][r];
        }
        ops += (d - r) * (d - r + 5) + 4;
        scans += (d - r) * (d - r + 6) + 2;
        if (++r == d) stage = Stage.NEWTON;
    }

    private void newton() {
        double alpha = 1, desc = 0;
        for (int k = last; k >= 0; k--) {
            double u = grad[k];
            desc += u * u;
            for (int l = k + 1; l < d; l++) u -= step[l] * gram[l][k];
            step[k] = u * gram[k][k];
            if (k != last && step[k] > 0) alpha = Math.min(alpha, .98 * z[k] / step[k]);
        }
        ops += d * (d + 11);
        scans += d * (d + 8);
        if (!Double.isFinite(desc)) {
            stage = Stage.DONE;
            return;
        }
        for (int k = 0; k < d; k++) z[k] -= alpha * step[k];
        if (++it < 2 && desc * d > 1.) {
            stage = Stage.MODEL;
            return;
        }
        for (int k = 0; k < last; k++) {
            if (!(z[k] > 0.) || !Double.isFinite(z[k])) {
                stage = Stage.DONE;
                return;
            }
            scaled[k] = rhs[k] * z[k] - 1.;
        }
        scaled[last] = seats;
        stage = Stage.UNIT;
        i = 0;
    }

    private void unit() {
        var w = col[i];
        double price = odds[i] = dot(w, z);
        double p = prob[i] = 1. / (1 + Math.exp(price));
        double v = var[i] = p * (1 - p);
        for (int k = 0; k < last; k++) w[k] *= z[k];
        influence[i] = v * dot(w, w);
        if (!Double.isFinite(influence[i]) || !Double.isFinite(price)) {
            stage = Stage.DONE;
            return;
        }
        byInfluence[i] = i;
        trace += v;
        frobenius += v * v;
        ops += 5 * d + 20;
        scans += 7 * d + 7;
        if (++i != n) return;
        if (!(trace > 0.) || !(frobenius > 0.)) {
            stage = Stage.DONE;
            return;
        }
        run = 1;
        i = 0;
        stage = Stage.CHOOSE;
    }

    // Only dispatch order depends on this estimate. A rank and a copy
    // account for 17.5 units before block scans, plus selection on two
    // branches. The corrected pass keeps one projection per live prefix.
    private void init() {
        // Equivalent numbers of independent columns. First try the
        // participation ratio with a narrow Gaussian beam. A compact
        // support (one fair bit per 1/4 of variance) can afford breadth.
        // For a larger support prefer one-sided scoring near the leaves.
        ops += 32;
        if (route > 2) {
            stage = Stage.DONE;
            return;
        }
        int compact = (int) (4 * trace), broad = (int) Math.rint(trace * trace / frobenius);
        // Compare a wider scalar pass against a narrow vector pass in
        // units of the charged loops, not by a threshold on model size.
        // Common prefix rank, partition and copy, plus half the packed groups.
        long scalar = WIDTH * (27L + compact / (2 * BLOCK)) * compact;
        long vector = projection.length * ((27L + 4L * d) * broad +
                ((2L * 48 + 7) * last * Math.min(broad, 2 * d) + 3) / 4);
        boolean wide = route == (scalar <= vector ? 1 : 2);
        corrected = route != 0 && !wide;
        int active = wide ? compact : broad;
        if (active < 2) {
            route++;
            return;
        }
        cut = n - Math.min(n, active);
        width = wide ? WIDTH : corrected ? projection.length : 2 * d;
        card = seats;
        System.arraycopy(byInfluence, 0, order, 0, n);
        scans += n;
        i = cut;
        run = 1;
        stage = Stage.ORDER;
    }

    // Stable bottom-up merge, one run at a time. Select by variance
    // times squared length, then postpone the columns of greatest
    // expected displacement until their suffix is well determined.
    private void order() {
        boolean inside = stage == Stage.ORDER;
        int lo = inside ? cut : 0;
        int[] ids = inside ? order : byInfluence;
        int mid = Math.min(n, i + run), high = Math.min(n, i + 2 * run);
        int x = i, y = mid;
        for (int u = i; u < high; u++) {
            boolean first = y == high;
            if (!first && x < mid) {
                int a = ids[x], b = ids[y];
                double f = influence[a], g = influence[b];
                if (inside) {
                    f *= var[a];
                    g *= var[b];
                }
                first = f <= g;
                ops += inside ? 3 : 1;
                scans += inside ? 6 : 4;
            }
            merge[u] = first ? ids[x++] : ids[y++];
        }
        System.arraycopy(merge, i, ids, i, high - i);
        scans += 3 * (high - i);
        i = high;
        if (i < n) return;
        i = lo;
        run *= 2;
        if (run < n - lo) return;
        if (!inside) {
            stage = Stage.INIT;
            return;
        }
        System.arraycopy(scaled, 0, free, 0, d);
        System.arraycopy(capacity, 0, bound, 0, m);
        bound[m] = -target;
        scans += d * 2;
        i = 0;
        stage = Stage.FIX;
    }

    private void fix() {
        int id = order[i];
        boolean bit = pick[id] = i < cut && prob[id] > .5;
        if (bit) {
            --card;
            for (int k = 0; k < last; k++) bound[k] -= value(id, k);
        }
        double p = i < cut ? (bit ? 1. : 0.) : prob[id];
        for (int k = 0; k < d; k++) free[k] -= p * col[id][k];
        ops += 3 * d + 4;
        scans += 6 * d + 5;
        if (++i != n) return;
        if (card < 0 || card > n - cut) {
            route++;
            stage = Stage.INIT;
            return;
        }
        choices = n - cut;
        for (int l = 0; l < d; l++) {
            Arrays.fill(gram[l], 0.);
            gram[l][l] = 1.;
        }
        scans += d * d;
        stage = Stage.SUFFIX;
        i = choices;
    }

    // The last coordinate has no slack. Start the backward sweep
    // on the last active item, where its Schur complement is v.
    private void suffix() {
        --i;
        int id = order[i + cut];
        double[] w = col[id];
        var h = gram;
        if (i == choices - 1) {
            if (!(var[id] > 0)) {
                stage = Stage.DONE;
                return;
            }
            for (int k = 0; k < last; k++) h[k][last] = h[last][k] = -w[k];
            h[last][last] = dot(w, w) - 1 + 1. / var[id];
            ops += 3 * d + 4;
            scans += 4 * d;
        } else {
            if (corrected)
                for (int k = 0; k < d; k++) diag[i][k] = h[k][k];
            double q = level[i] = CountPackingLayer.project(h, w, dir[i]);
            if (!(q >= 0.) || !Double.isFinite(q)) {
                stage = Stage.DONE;
                return;
            }
            update[i] = CountPackingLayer.include(h, dir[i], var[id], q);
            ops += d * (3 * d + 5) + 9;
            scans += d * (3 * d + 6) + 7;
        }
        if (i == 0) {
            kept = 1;
            mass[0] = 0.;
            selected[0] = card;
            j = pos = 0;
            base = 0;
            stage = Stage.PROJECT;
        }
    }

    // Precompute a block sum of pair coefficients, common to all
    // surviving prefixes. Each route carries its exact remaining count.
    private void project() {
        int id = order[j + cut];
        var y = dir[j];
        if (corrected) {
            if (j == 0) {
                for (int k = 0; k < d; k++) projection[0][k] = dot(free, gram[k]);
                ops += 2 * d * d;
                scans += 2 * d * d;
            }
        } else if (pos == 0) {
            base = dot(free, y);
            for (int k = 0; k < d; k++) free[k] += prob[id] * col[id][k];
            ops += 4 * d;
            scans += 5 * d;
        }
        if (!corrected && pos < j) {
            int start = pos, stop = Math.min(j, pos + BLOCK);
            for (; pos < stop; pos++) step[pos - start] = dot(y, col[order[cut + pos]]);
            int offset = start / BLOCK * MASKS;
            for (int u = 1; u < (1 << (stop - start)); u++)
                dots[offset + u] = dots[offset + (u & (u - 1))] + step[Integer.numberOfTrailingZeros(u)];
            ops += 2 * d * (stop - start) + 2 * MASKS;
            scans += (2 * d + 2) * (stop - start) + 3 * MASKS;
            if (pos < j) return;
        }
        cells = (j + BLOCK - 1) / BLOCK;
        pos = 0;
        stage = Stage.RANK;
    }

    // Match the inverse Mills ratio and its first derivative
    // at zero, and its unit slope in the positive tail.
    private static double logCdf(double x) {
        double a = 2. / Math.PI, t = Math.abs(x);
        double y = (1 - a) * t;
        double q = a * t + Math.sqrt(a + y * y);
        double density = -.5 * t * t - .9189385332046727;
        return x < 0 ? density - Math.log(q) : Math.log1p(-Math.exp(density) / q);
    }

    // The propagated score is Bernoulli log-loss plus one half the
    // squared whitened residual. For ranking only, replace the Gaussian
    // slack on each marginal in turn by a positive exponential. Never
    // accumulate the correction across depths or use it as a bound.
    private void rank() {
        int id = order[j + cut];
        double u;
        if (!corrected) {
            var mask = beam[pos];
            u = base;
            for (int t = 0; t < cells; t++) u -= dots[t * MASKS + mask[t]];
            ops += cells;
            scans += 2 * cells + 2;
        } else {
            u = dot(projection[pos], col[id]) * (1 + level[j] * var[id]);
            ops += 2 * d + 3;
            scans += 2 * d + 3;
        }
        double p = prob[id], h = level[j];
        double cost = mass[pos] + (.5 * update[j] * u + p) * u + .5 * p * p * h;
        score[pos] = priority[pos] = cost;
        score[pos + kept] = priority[pos + kept] = cost - u + (.5 - p) * h + odds[id];
        count[pos] = selected[pos];
        count[pos + kept] = selected[pos] - 1;
        rank[pos] = pos;
        rank[pos + kept] = pos + kept;
        ops += 18;
        scans += 17;
        if (corrected) {
            increment[pos] = update[j] * u + p;
            increment[pos + kept] = increment[pos] - 1;
            ops += 3;
            scans += 3;
            if (choices - j <= 2 * d && 2 * kept > width) {
                double f0 = 0., f1 = 0.;
                var q = projection[pos];
                for (int k = 0; k < last; k++) {
                    double c = Math.min(1. - 1.e-8, Math.max(1.e-8, diag[j][k]));
                    double y = dir[j][k];
                    double a = q[k] + increment[pos] * y, b = a - y;
                    double inv = 1. / Math.sqrt(c * (1. - c)), bias = 2 * c - 1;
                    f0 += a * (a - 2) * (.5 / c) + logCdf((a + bias) * inv);
                    f1 += b * (b - 2) * (.5 / c) + logCdf((b + bias) * inv);
                }
                priority[pos] -= f0;
                priority[pos + kept] -= f1;
                ops += last * 48 + 2;
                scans += last * 7 + 5;
            }
        }
        int left = choices - j - 1;
        if (count[pos] > left || count[pos] < 0) priority[pos] = Double.POSITIVE_INFINITY;
        if (count[pos + kept] < 0 || count[pos + kept] > left) priority[pos + kept] = Double.POSITIVE_INFINITY;
        if (!Double.isFinite(score[pos]) || !Double.isFinite(score[pos + kept])) {
            stage = Stage.DONE;
            return;
        }
        if (Double.isNaN(priority[pos]) || Double.isNaN(priority[pos + kept])) {
            stage = Stage.DONE;
            return;
        }
        if (++pos != kept) return;
        pos = 0;
        layer.reset(2 * kept);
        stage = 2 * kept <= width ? Stage.COPY : Stage.SELECT;
    }

    private void select() {
        if (layer.select(priority, rank, width)) stage = Stage.COPY;
        ops += layer.comparisons;
        scans += layer.scans;
    }

    private void copy() {
        int index = rank[pos], old = index >= kept ? index - kept : index;
        var fresh = future[pos];
        System.arraycopy(beam[old], 0, fresh, 0, cells);
        if (j % BLOCK == 0) fresh[j / BLOCK] = 0;
        if (index >= kept) fresh[j / BLOCK] |= 1 << (j % BLOCK);
        mass[pos] = score[index];
        pop[pos] = count[index];
        ops += 4;
        scans += 9 + cells;
        if (corrected) {
            for (int k = 0; k < d; k++) next[pos][k] = projection[old][k] + dir[j][k] * increment[index];
            ops += 2 * d;
            scans += 3 * d + 2;
        }
        if (++pos < Math.min(2 * kept, width)) return;
        kept = pos;
        pos = 0;
        var a = beam;
        beam = future;
        future = a;
        var b = selected;
        selected = pop;
        pop = b;
        var c = projection;
        projection = next;
        next = c;
        if (++j < choices - 1)
            stage = Stage.PROJECT;
        else {
            for (int k = 0; k < kept; k++) {
                if (j % BLOCK == 0) beam[k][j / BLOCK] = 0;
                if (selected[k] == 1) beam[k][j / BLOCK] |= 1 << (j % BLOCK);
                score[k] = selected[k] == 0 || selected[k] == 1 ? 0. : Double.POSITIVE_INFINITY;
            }
            ops += 4 * kept;
            scans += 4 * kept;
            cells = (choices + BLOCK - 1) / BLOCK;
            row = m;
            stage = Stage.ROW;
        }
    }

    private void row() {
        int left = pos * BLOCK, right = Math.min(left + BLOCK, choices), offset = pos * MASKS;
        for (int u = 1; u < (1 << (right - left)); u++)
            maskSum[offset + u] =
                    maskSum[offset + (u & (u - 1))] + value(order[cut + left + Integer.numberOfTrailingZeros(u)], row);
        ops += 3 * MASKS;
        scans += 4 * MASKS;
        if (++pos == cells) {
            pos = 0;
            stage = Stage.CHECK;
        }
    }

    private void check() {
        long rem = bound[row];
        for (int u = 0; u < cells; u++) rem -= maskSum[u * MASKS + beam[pos][u]];
        if (rem < 0) {
            double shortage = z[row] * rem;
            score[pos] += Math.max(Double.MIN_VALUE, shortage * shortage);
        }
        ops += cells + 5;
        scans += 2 * cells + 8;
        if (++pos < kept) return;
        pos = 0;
        if (--row >= 0) {
            stage = Stage.ROW;
            return;
        }
        stage = Stage.POINT;
    }

    private void point() {
        int at = 0;
        for (int h = 1; h < kept; h++)
            if (score[h] < score[at]) at = h;
        ops += kept;
        scans += 2 * kept;
        if (!Double.isFinite(score[at])) {
            route++;
            stage = Stage.INIT;
            return;
        }
        var b = beam[at];
        for (int u = 0; u < choices; u++) pick[order[cut + u]] = (b[u / BLOCK] & (1 << (u % BLOCK))) != 0;
        ops += 2 * choices;
        scans += 3 * choices;
        if (score[at] == 0.) {
            stage = Stage.DONE;
            found = true;
            return;
        }
        // One complete cardinality-preserving neighborhood of the nearest
        // terminal. The merge scratch is idle until the next route.
        available = 0;
        for (int u = 0; u < n; u++) if (!pick[u]) merge[available++] = u;
        scans += 2 * n;
        candidate = available;
        drop = -1;
        row = m;
        stage = Stage.BALANCE;
    }

    // The fixed exterior was already deducted in fix(). Reconstruct just
    // this endpoint instead of preserving a dense width-by-rows ledger.
    private void balance() {
        long room = bound[row];
        for (int i = cut; i < n; i++) {
            int id = order[i];
            if (pick[id]) room -= value(id, row);
        }
        bound[row] = room;
        ops += choices;
        scans += 3 * choices + 2;
        if (--row < 0) stage = Stage.MOVE;
    }

    private void move() {
        if (candidate == available) {
            scans++;
            if (++drop == n) {
                route++;
                stage = Stage.INIT;
                return;
            }
            if (!pick[drop]) return;
            double narrowest = Double.POSITIVE_INFINITY;
            face = 0;
            for (int k = 0; k < m; k++) {
                long room = bound[k] + a[k][drop];
                ops += 3;
                scans += 3;
                if (room < 0) return;
                double price = z[k] * room;
                if (price < narrowest) {
                    face = k;
                    narrowest = price;
                }
            }
            candidate = 0;
            return;
        }
        int add = merge[candidate++];
        ops += 2;
        scans += 7;
        if (profit[drop] - profit[add] > bound[m] || a[face][add] - a[face][drop] > bound[face]) return;
        for (int k = 0; k < m; k++) {
            ops++;
            scans += 3;
            if (a[k][add] - a[k][drop] > bound[k]) return;
        }
        pick[drop] = false;
        pick[add] = found = true;
        stage = Stage.DONE;
    }

    // allowance is the remaining local lifetime, not a new grant or a
    // scheduler time slice. A call runs at most one charged quantum.
    boolean advance(long allowance) {
        if (stage == Stage.DONE) return true;
        budget.checkpoint();
        long left = Math.min(allowance, budget.remainingWork());
        ops = scans = 0;
        while (stage != Stage.DONE) {
            int need = switch (stage) {
                case CENTER -> 6 * n + 16;
                case FILL -> 2 * n + 4;
                case AUDIT -> (5 * n + 7) / 4;
                case MODEL, FACTOR, NEWTON -> d * (d + 14) + 16;
                case TERMS -> d * (d + 10) + 20;
                case UNIT -> 6 * d + 22;
                case INIT -> n + 32;
                case CHOOSE, ORDER -> 4 * n + d + 8;
                case FIX -> 4 * d + (i + 1 == n ? (d * d + 3) / 4 : 0) + 8;
                case SUFFIX -> (9 * d * d + 16 * d + 28) / 4;
                case PROJECT -> corrected ? (j == 0 ? (3 * d * d + 1) / 2 : 0)
                        : 4 * d + BLOCK * (2 * d + 3) + 2 * MASKS;
                case RANK -> (corrected ? 28 * d : cells + 1) + 48;
                case SELECT -> 2 * layer.span() + 8;
                case COPY -> (corrected ? 2 * d : 0) + cells + 20 +
                        (j + 2 == choices ? 3 * Math.min(width, 2 * kept) : 0);
                case ROW -> 3 * MASKS;
                case CHECK -> 2 * cells + 16;
                case POINT -> kept + 3 * n + 16;
                case BALANCE -> (5 * choices + 5) / 4;
                case MOVE -> 3 * d + 8;
                case DONE -> 0;
            };
            int paid = (2 * ops + scans + 3) >>> 2;
            if (left - paid < need) {
                stage = Stage.DONE;
                break;
            }
            if (paid + need > CountPortfolioPolicy.MIN_QUANTUM) {
                // CountPackingStructure currently admits n <= 512, d <= 34.
                // A wider future domain cannot spin on a zero-progress call.
                if (paid == 0) stage = Stage.DONE;
                break;
            }
            switch (stage) {
                case CENTER -> center();
                case FILL -> fill();
                case AUDIT -> audit();
                case MODEL -> model();
                case TERMS -> term();
                case FACTOR -> factor();
                case NEWTON -> newton();
                case UNIT -> unit();
                case INIT -> init();
                case CHOOSE, ORDER -> order();
                case FIX -> fix();
                case SUFFIX -> suffix();
                case PROJECT -> project();
                case RANK -> rank();
                case SELECT -> select();
                case COPY -> copy();
                case ROW -> row();
                case CHECK -> check();
                case POINT -> point();
                case BALANCE -> balance();
                case MOVE -> move();
                case DONE -> {}
            }
        }
        try {
            budget.wordOperations(ops, scans);
        } catch (RuntimeException failure) {
            found = false;
            close();
            throw failure;
        }
        return stage == Stage.DONE;
    }

    boolean preparing() { return choices == 0; }

    boolean[] result() { return found ? pick : null; }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
        stage = Stage.DONE;
    }
}
