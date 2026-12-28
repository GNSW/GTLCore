// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * Shared exact completion of a small kernel of parent disagreements.
 * A shell of changes to the majority is proposed, never imposed on the caller.
 * Its scores can discard a witness but do not certify any negative result.
 */
final class CountPackingConsensus implements AutoCloseable {
    private static final int WORD = Long.SIZE, BLOCK = Integer.numberOfTrailingZeros(WORD);
    // A whole projected row is strictly below 2^50 before scaling. Reserve
    // two bits for combining two rows and subtracting a pattern minimum.
    private static final int SCALE = 1 << (Long.SIZE - 50 - 4);
    private enum Stage { POLL, BASE, PICK, RANK, CENTER, CHANGE, PRODUCT, TABLE, INDEX, SHELL, SCREEN, MATCH, VERIFY, DONE }

    private final long[][] a;
    private final long[] c;
    private final double[] z;
    private final int n, m, d, votes, width;
    private final PlanningBudget budget;
    private final int[] incidence, inside, outside;
    private final long[] bound;
    private final double[] logOdds;
    private final boolean[] center;
    private long memory;
    private Stage stage = Stage.POLL;
    private boolean found;
    private double omitted, diameter;
    private int k, count, depth, masks, words;
    private int ops, read;
    private long origin;
    private int row, j, l, i;
    private double[][] inv, gain, pair;
    private double[] marginal, error, temp, col, level;
    private int[] path;
    private long[][] right, left, map, filter;
    private long[] residue, low, end, scale, ratio, start, valid;
    private int[] bits, unit;
    private long seen;
    private int slot, block, phase;
    private final double range;
    private double best = Double.POSITIVE_INFINITY;

    static CountPackingConsensus create(long[][] a, long[] capacity, long[] profit, long target,
            double[] prices, int width, int voters, int[] incidence,
            PlanningBudget budget, long grant) {
        int n = profit.length, d = a.length + 1;
        // A useful residual core has enough variables to span the material axes,
        // but fits in one machine word of alternatives for each old diagram lane.
        if (a.length == 0 || voters < 2 || width <= 1 ||
                d > BLOCK + Integer.SIZE - 1 - Integer.numberOfLeadingZeros(width)) return null;
        long base = (11L * d + 41) * n;
        if (Math.min(grant, budget.remainingWork()) <= base / 4) return null;
        long bytes = 1536L + 24L * n + 8L * d;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var result = new CountPackingConsensus(a, capacity, profit, target, prices,
                    width, voters, incidence, budget, bytes);
            bytes = 0;
            return result;
        } finally {
            budget.release(bytes);
        }
    }

    private CountPackingConsensus(long[][] a, long[] capacity, long[] profit, long target,
            double[] prices, int width, int voters, int[] incidence,
            PlanningBudget budget, long bytes) {
        this.incidence = incidence;
        this.a = a; c = profit; z = prices; votes = voters;
        this.width = width; this.budget = budget; memory = bytes;
        n = c.length; m = a.length; d = m + 1;
        bound = Arrays.copyOf(capacity, d); bound[m] = -target;
        inside = new int[n]; outside = new int[n];
        logOdds = new double[n]; center = new boolean[n];
        range = Math.log(width);
    }

    private long coefficient(int r, int id) { return r == m ? -c[id] : a[r][id]; }
    private int sign(int id) { return center[id] ? -1 : 1; }

    private void poll() {
        double p = (double) incidence[j] / votes;
        double change = 2 * p * (1. - p);
        // Keep all decisions carrying at least half the maximum Bernoulli
        // variance. The expected distance of two parents budgets the rest.
        if (change >= .25) inside[k++] = j;
        else {
            center[j] = p >= .5;
            diameter += change;
        }
        ops += 5; read += 2;
        if (++j != n) return;
        depth = (int) Math.rint(diameter);
        if (k < Math.max(d, BLOCK) || k - BLOCK >= Integer.SIZE - 1 ||
                (1 << (k - BLOCK)) > width || depth == 0) {
            stage = Stage.DONE;
            return;
        }
        masks = 1 << (k - BLOCK);
        words = (masks + 63) >>> BLOCK;
        j = 0;
        stage = Stage.BASE;
    }

    private void base() {
        double w = 0.;
        for (int r = 0; r < d; r++) {
            long term = coefficient(r, j);
            w += z[r] * term;
            if (center[j]) bound[r] -= term;
        }
        ops += 3 * d + 13; read += 5 * d + 3;
        if (!Double.isFinite(w)) { stage = Stage.DONE; return; }
        logOdds[j] = Math.abs(w);
        if (i < k && inside[i] == j) i++;
        else omitted += 1. / (1. + Math.exp(Math.abs(w)));
        if (++j == n) {
            j = i = 0;
            stage = Stage.PICK;
        }
    }

    // Minimum absolute price first. Keep the most ambiguous whole word as
    // the inner table. Stop once the omitted tail costs at most one reversal.
    private void pick() {
        if (phase < BLOCK) {
            int pos = phase;
            for (int t = phase + 1; t < k; t++) if (logOdds[inside[t]] < logOdds[inside[pos]]) pos = t;
            int z = inside[pos];
            inside[pos] = inside[phase];
            inside[phase++] = z;
            ops += k + 1; read += 4 * k + 4;
            if (phase == BLOCK)
                for (int t = 0; t < k; t++) logOdds[inside[t]] = Double.POSITIVE_INFINITY;
            return;
        }
        if (j == 0) l = -1;
        int stop = Math.min(n, j + WORD);
        while (j < stop) {
            if (logOdds[j] < (l < 0 ? Double.POSITIVE_INFINITY : logOdds[l])) l = j;
            j++;
        }
        ops += WORD + 5;
        read += 3 * WORD + 4;
        if (j < n) return;
        j = 0;
        if (l >= 0) {
            outside[count++] = l;
            omitted -= 1. / (1. + Math.exp(logOdds[l]));
            logOdds[l] = Double.POSITIVE_INFINITY;
            ops += 6;
        }
        if (l < 0 || omitted <= 1. || count == n - k) stage = Stage.RANK;
    }

    private void rank(long room) {
        stage = Stage.DONE;
        if (depth > count || d * (count + (long) depth + masks) > room ||
                count > room / d / count || 4L * d * depth + 12L * d > CountPortfolioPolicy.MIN_QUANTUM) return;
        long bytes = 3072L + 8L * count * (d + 16) + 4L * count * (count - 1) +
                8L * d * (d + 64 + masks + WORD * (2 + words)) + 8L * words;
        if (!budget.tryReserveSpare(bytes)) return;
        memory += bytes;
        inv = new double[d][d]; gain = new double[count][]; pair = new double[count][];
        marginal = new double[count]; error = new double[d]; temp = new double[Math.max(BLOCK, d)]; col = new double[d];
        level = new double[depth + 1]; path = new int[depth];
        for (int r = 0; r < d; r++) { inv[r][r] = 1.; error[r] = bound[r] * z[r] - 1.; }
        right = new long[d][WORD]; left = new long[d][masks];
        map = new long[d][WORD]; filter = new long[d][WORD * words];
        low = new long[d]; end = new long[d]; scale = new long[d]; ratio = new long[d];
        start = new long[d]; residue = new long[d]; bits = new int[d]; unit = new int[d];
        valid = new long[words];
        read += 6 * d + count + 20;
        ops += 3 * d + 20;
        stage = Stage.CENTER;
    }

    // U has price-scaled material columns (negative output in the final row).
    // Estimate the residual covariance by I + U diag(p * (1 - p)) U^T.
    // Rank one updates yield its inverse H. If e is the expected headroom
    // less one price unit, the score of an external displacement v is
    //   sum(v) - v^T H e + (v^T H v)/2.
    // Its linear and pair coefficients are reused for each shell point.
    private void invert() {
        int id = inside[j];
        double dot = 0.;
        for (int r = 0; r < d; r++) dot += col[r] = z[r] * coefficient(r, id);
        double p = 1. / (1. + Math.exp(dot));
        double q = 0.;
        for (int r = 0; r < d; r++) {
            error[r] -= p * col[r];
            double v = 0.;
            for (int t = 0; t < d; t++) v += inv[r][t] * col[t];
            temp[r] = v;
            q += col[r] * v;
        }
        double w = p * (1. - p) / (1. + p * (1. - p) * q);
        for (int r = 0; r < d; r++)
            for (int t = 0; t < d; t++) inv[r][t] -= w * temp[r] * temp[t];
        ops += 5 * d * d + 7 * d + 12; read += 6 * d * d + 10 * d + 5;
        if (++j == k) { j = 0; stage = Stage.CHANGE; }
    }

    private void change() {
        int id = outside[j];
        // Materialize one column per visit, never a square allocation.
        gain[j] = new double[d];
        pair[j] = new double[j];
        double val = 0.;
        for (int r = 0; r < d; r++) val += gain[j][r] = sign(id) * z[r] * coefficient(r, id);
        for (int r = 0; r < d; r++) {
            double v = 0.;
            for (int t = 0; t < d; t++) v += inv[r][t] * gain[j][t];
            temp[r] = v;
            val += v * (.5 * gain[j][r] - error[r]);
        }
        ops += 2 * d * d + 8 * d + 2;
        read += 2 * d * d + 9 * d + 2;
        if (!Double.isFinite(val)) { stage = Stage.DONE; return; }
        marginal[j] = val;
        i = 0;
        if (j++ != 0) stage = Stage.PRODUCT;
        else if (j == count) stage = Stage.TABLE;
    }

    private void product() {
        double sum = 0.;
        for (int r = 0; r < d; r++) sum += gain[i][r] * temp[r];
        pair[j - 1][i] = sum;
        ops += 2 * d + 1; read += 2 * d + 2;
        if (++i == j - 1) stage = j == count ? Stage.TABLE : Stage.CHANGE;
    }

    // The remaining core splits into a lookup word and at most width other
    // subsets. Index threshold inequalities by power-of-two bins. Each bit
    // denotes a concrete subset. Quantization can only admit extra subsets.
    // For each capacity r we also index h*A_r - g*c with h,g nonnegative.
    // Remove the least possible contribution of the lookup word before
    // querying the other side. Final acceptance always uses the exact rows.
    private void table() {
        long[] v = right[row];
        for (int t = 1; t < WORD; t++)
            v[t] = v[t & (t - 1)] + coefficient(row, inside[Integer.numberOfTrailingZeros(t)]);
        long lo = 0, hi = 0;
        for (long y : v) { lo = Math.min(lo, y); hi = Math.max(hi, y); }
        low[row] = lo;
        int b = Math.max(0, Long.SIZE - BLOCK - Long.numberOfLeadingZeros(hi - lo));
        bits[row] = b;
        end[row] = 1L << (b + BLOCK);
        for (int t = 0; t < WORD; t++) map[row][(int) ((v[t] - lo) >>> b)] |= 1L << t;
        for (int t = 1; t < WORD; t++) map[row][t] |= map[row][t - 1];
        ops += 10 * WORD + 10; read += 11 * WORD + 10;
        if (row == m) { j = i = 0; stage = Stage.SHELL; return; }
        double[] tmp = temp;
        for (int t = 0; t < BLOCK; t++) {
            int id = inside[t];
            double x = a[row][id] / (double) Math.max(1L, c[id]);
            int p = t;
            while (p > 0 && tmp[p - 1] > x) { tmp[p] = tmp[p - 1]; p--; }
            tmp[p] = x;
        }
        double median = (tmp[BLOCK / 2] + tmp[BLOCK / 2 - 1]) * .5;
        long h = scale[row] = Math.round(SCALE / Math.max(1., median));
        long g = ratio[row] = Math.round(SCALE * Math.min(1., median));
        long offset = 0;
        for (int t = 0; t < BLOCK; t++) {
            int id = inside[t];
            offset += Math.min(0L, h * a[row][id] - g * c[id]);
        }
        // The caller bounds full row magnitudes by 2^50.
        lo = hi = 0;
        for (int t = BLOCK; t < k; t++) {
            int id = inside[t];
            long val = h * a[row][id] - g * c[id];
            lo += Math.min(0L, val);
            hi += Math.max(0L, val);
        }
        origin = lo;
        start[row] = lo + offset;
        unit[row] = Math.max(0, Long.SIZE - BLOCK - Long.numberOfLeadingZeros(hi - lo));
        ops += 10 * k + 48; read += 13 * k + 60;
        j = 0; stage = Stage.INDEX;
    }

    private void index() {
        int stop = Math.min(masks, j + WORD);
        int word = j >>> BLOCK;
        for (int t = j; t < stop; t++) {
            int previous = t & (t - 1);
            if (t != 0) {
                int id = inside[BLOCK + Integer.numberOfTrailingZeros(t)];
                if (row == 0) left[m][t] = left[m][previous] - c[id];
                left[row][t] = left[row][previous] + a[row][id];
            }
            long h = scale[row], g = ratio[row];
            long y = h * left[row][t] + g * left[m][t] - origin;
            filter[row][((int) (y >>> unit[row])) * words + word] |= 1L << t;
        }
        for (int t = 1; t < WORD; t++) filter[row][t * words + word] |= filter[row][(t - 1) * words + word];
        ops += 17 * (stop - j) + WORD; read += 18 * (stop - j) + 3 * WORD;
        j = stop;
        if (j == masks) { row++; stage = Stage.TABLE; }
    }

    // Generate just one exterior shell. Skip displacements whose current
    // predicted mass is below one lane out of the old diagram's width.
    private void shell() {
        if (j > count - depth + i) {
            if (i == 0) stage = Stage.DONE;
            else j = path[--i] + 1;
            ops += 2; read++;
            return;
        }
        double v = level[i] + marginal[j];
        for (int s = 0; s < i; s++) v += pair[j][path[s]];
        path[i] = j++;
        ops += i + 2; read += 2 * i + 3;
        if (i + 1 < depth) level[++i] = v;
        else if (v <= best + range) {
            best = Math.min(v, best);
            stage = Stage.SCREEN;
        }
    }

    private void screen() {
        for (int r = 0; r < d; r++) {
            long q = bound[r];
            for (int p = 0; p < depth; p++) {
                int at = outside[path[p]];
                q -= sign(at) * coefficient(r, at);
            }
            residue[r] = q;
        }
        Arrays.fill(valid, -1L);
        valid[words - 1] >>>= words * WORD - masks;
        ops += 2L * d * depth + 2; read += d * (4L * depth + 2) + words;
        for (int r = 0; r < m; r++) {
            long val = scale[r] * residue[r] + ratio[r] * residue[m] - start[r];
            ops += 6; read += 6;
            if (val < 0) { stage = Stage.SHELL; return; }
            long key = val >>> unit[r];
            if (key >= WORD) continue;
            int at = (int) key * words;
            for (int p = 0; p < words; p++) valid[p] &= filter[r][at + p];
            ops += words; read += 3 * words;
        }
        block = 0; stage = Stage.MATCH;
    }

    private void match() {
        while (block < words && valid[block] == 0) { block++; read++; }
        if (block == words) { stage = Stage.SHELL; return; }
        int at = slot = WORD * block + Long.numberOfTrailingZeros(valid[block]);
        valid[block] &= valid[block] - 1;
        seen = -1L;
        ops += 4; read += 3;
        for (int r = m; r >= 0; r--) {
            long q = residue[r] - left[r][at] - low[r];
            ops += 2; read += 3;
            if (q < 0) return;
            if (q >= end[r]) continue;
            seen &= map[r][(int) (q >>> bits[r])];
            ops += 2; read += 4;
            if (seen == 0) return;
        }
        stage = Stage.VERIFY;
    }

    private void verify() {
        int tail = Long.numberOfTrailingZeros(seen);
        seen &= seen - 1;
        if (seen == 0) stage = Stage.MATCH;
        ops += 3;
        for (int r = 0; r < d; r++) {
            ops += 1; read += 3;
            if (residue[r] - left[r][slot] < right[r][tail]) return;
        }
        for (int t = 0; t < depth; t++) {
            int id = outside[path[t]];
            center[id] = !center[id];
        }
        int mask = slot * WORD + tail;
        for (int t = 0; t < k; t++) center[inside[t]] = (mask & (1 << t)) != 0;
        ops += 2 * k + 2 * depth; read += 2 * k + 4 * depth;
        found = true; stage = Stage.DONE;
    }

    boolean advance(long grant) {
        if (stage == Stage.DONE) return true;
        budget.checkpoint();
        long room = Math.min(grant, budget.remainingWork());
        if (room <= 0) { stage = Stage.DONE; return true; }
        ops = read = 0;
        while (stage != Stage.DONE) {
            long need = switch (stage) {
                case POLL -> 3L;
                case PICK -> 4L * WORD + 12;
                case BASE -> 4L * d + 20;
                case RANK -> 5L * d + count + 50;
                case CENTER -> 4L * d * d + 8L * d + 15;
                case CHANGE -> 2L * d * d + 8L * d + 12;
                case PRODUCT -> 2L * d + 4;
                case TABLE -> 10L * WORD + 14L * k + 60;
                case INDEX -> 16L * WORD;
                case SHELL -> depth + 4L;
                case SCREEN -> 2L * d * depth + 3L * words * d + 6L * d + 3;
                case MATCH -> 4L * d + words + 4;
                case VERIFY -> 2L * d + 2L * k + 2L * depth + 5;
                case DONE -> 0;
            };
            long paid = (2 * ops + read + 3) >>> 2;
            if (need > CountPortfolioPolicy.MIN_QUANTUM || room - paid < need) { stage = Stage.DONE; break; }
            if (paid + need > CountPortfolioPolicy.MIN_QUANTUM) break;
            switch (stage) {
                case POLL -> poll();
                case BASE -> base();
                case PICK -> pick();
                case RANK -> rank(room - paid);
                case CENTER -> invert();
                case CHANGE -> change();
                case PRODUCT -> product();
                case TABLE -> table();
                case INDEX -> index();
                case SHELL -> shell();
                case SCREEN -> screen();
                case MATCH -> match();
                case VERIFY -> verify();
                case DONE -> {}
            }
        }
        budget.wordOperations(ops, read);
        return stage == Stage.DONE;
    }

    boolean[] result() { return found ? center : null; }

    @Override public void close() {
        stage = Stage.DONE;
        budget.release(memory); memory = 0;
    }
}
