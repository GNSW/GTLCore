// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * A proposal distribution, never a cut. Condition a Bernoulli prior on the target and
 * capacities using a Gaussian approximation to the still-unassigned columns. Every
 * proposed prefix gets an exact, small suffix query. No failed query proves anything.
 * The population owns the clock, its incumbent and all state outside this trial.
 */
final class CountPackingVolume implements AutoCloseable {
    private static final int TAIL = Byte.SIZE; // one byte of exact assignments
    private static final int BLOCK = 7; // prefix sums over 128 possible bit patterns
    private static final int WIDTH = 1 << BLOCK;
    private static final double TOLERANCE = 1.e-6;

    /** Own a compact copy of the priced point, not the simplex tableau. */
    static final class Prior {
        final int[] rank;
        final double[] price, cost, point;

        Prior(CountPackingCore.Relaxation lp, int[] ranked) {
            rank = ranked.clone();
            point = Arrays.copyOf(lp.point, rank.length);
            price = new double[lp.m];
            cost = new double[rank.length];
            for (int r = 0; r < price.length; r++) price[r] = Math.max(0, lp.price(r));
            for (int i = 0; i < cost.length; i++) cost[i] = Math.abs(lp.cost[i]) * lp.objectiveScale;
        }

        static long bytes(int n, int m) { return 256L + 20L * n + 8L * m; }
    }

    private final CountPackingStructure structure;
    private final Prior prior;
    private final PlanningBudget budget;
    private final SplittableRandom random;
    private final int n, m, prefix, groups, choices, words, low, other;
    private final int[] ids, rows, assignment, tags, order;
    private final boolean[] fixed;
    private final double gap, confidence;
    private final double[][] columns, inverse, odds;
    private final double[] intercept, offset, change, base, vector, weights;
    private final long[][] loads, sums, limits, accepts;
    private final long[] bound, candidates, scratch;
    private long memory, samples;
    private int index, priced, cursor;
    private double left, right;
    private BigInteger[] result;
    private enum Stage { ROWS, TEMPERATURE, MOMENTS, POSTERIOR, ODDS, TABLES, DRAW }
    private Stage stage = Stage.ROWS;

    static CountPackingVolume create(CountPackingStructure s, Prior p, PlanningBudget b, long available, long epoch) {
        if (p == null || s.span != null || available < s.profit.length * 4L) return null;
        double gap = -s.target, mean = 0, loss = 0;
        for (int i = 0; i < s.profit.length; i++) {
            gap += p.point[i] * s.profit[i];
            mean += s.profit[i];
        }
        // A small evolving face, not a domain reduction. Even a column later in
        // this ordering can occur in an original-stock solution.
        int n = 0;
        for (int j : p.rank) {
            loss += p.cost[j];
            if (loss > gap + TOLERANCE) break;
            n++;
        }
        b.wordOperations(4 * p.rank.length, p.rank.length);
        if (!(gap > 0) || !(mean > 0) || n < 2) return null;
        int d = s.matrix.length + 2, prefix = Math.max(1, n - TAIL);
        int suffix = 1 << (n - prefix), words = (suffix + 63) >>> 6, groups = (prefix + BLOCK - 1) / BLOCK;
        long bytes = 8192L + 2L * p.rank.length + 160L * (d + n) + 8L * d * (d + 2L * n);
        // Only earlier blocks contribute to each prefix decision. Sum
        // ceil(j / BLOCK) over j in [0, prefix), not a rectangular table.
        long full = (prefix - 1L) / BLOCK, partial = (prefix - 1L) % BLOCK;
        long oddsBlocks = BLOCK * full * (full + 1) / 2 + (full + 1) * partial;
        bytes += (long) WIDTH * (oddsBlocks + (long) groups * (d - 1)) * 8 + 16L * suffix;
        bytes += 8L * (d - 1) * (suffix + (suffix + 1L) * words);
        // A complete draw needs, at a minimum, the inverse updates, lookup tables
        // and one pass over the prefix. Never take a full restart for setup alone.
        long startup = (long) n * d * d + (long) groups * WIDTH * (d - 1)
                + (long) prefix * (prefix - 1) * d / 2;
        // This auxiliary proposal must not evict another unfinished search.
        if (available < startup || !b.tryReserveSpare(bytes)) return null;
        try {
            var sampler = new CountPackingVolume(s, p, b, n, gap, mean / s.profit.length, epoch, bytes);
            bytes = 0;
            return sampler;
        } finally { b.release(bytes); }
    }

    private CountPackingVolume(CountPackingStructure s, Prior p, PlanningBudget b, int n,
                               double gap, double mean, long epoch, long bytes) {
        structure = s; prior = p; budget = b; this.gap = gap; memory = bytes;
        this.n = n; m = s.matrix.length;
        // A concentration heuristic for thin constrained faces. This
        // changes only relative draw probabilities, never column bounds.
        confidence = Math.sqrt((double) n / (m + 1));
        random = new SplittableRandom(0x6a09e667f3bcc909L + (epoch >>> 1) * 0x9e3779b97f4a7c15L);
        prefix = Math.max(1, n - TAIL); groups = (prefix + BLOCK - 1) / BLOCK;
        choices = 1 << (n - prefix); words = (choices + 63) >>> 6;
        fixed = new boolean[p.rank.length];
        for (int j = n; j < p.rank.length; j++) fixed[p.rank[j]] = p.point[p.rank[j]] > .5;
        ids = new int[n];
        double size = 0;
        for (int j = 0; j < n; j++) {
            ids[j] = p.rank[n - 1 - j];
            size += p.point[ids[j]];
        }
        double wanted = size - gap / mean;
        low = Math.max(0, Math.min(n, (int) Math.round(wanted)));
        other = Math.max(0, Math.min(n, low <= wanted ? low + 1 : low - 1));
        if ((epoch & 1) != 0) for (int j = n - 1; j > 0; j--) {
            int k = random.nextInt(j + 1), t = ids[k]; ids[k] = ids[j]; ids[j] = t;
        }
        b.wordOperations(3 * n, p.rank.length + n);
        int d = m + 2;
        columns = new double[n][d]; inverse = new double[d][d]; odds = new double[prefix][];
        intercept = new double[prefix]; offset = new double[prefix];
        change = new double[d]; base = new double[d]; vector = new double[d]; weights = new double[n];
        rows = new int[m + 1]; assignment = new int[groups]; tags = new int[choices]; order = new int[choices];
        loads = new long[m + 1][n]; bound = new long[m + 1]; candidates = new long[words]; scratch = new long[choices];
        sums = new long[m + 1][groups * WIDTH]; limits = new long[m + 1][choices];
        accepts = new long[m + 1][(choices + 1) * words];
    }

    /** One row, factor update or proposal. All work goes to the caller's clock. */
    boolean advance(long grant) {
        // No new offer, full setup or repeated RNG draw at a budget boundary.
        // A time-slice pause is handled by the owner, not this trial grant.
        long remaining = Math.min(grant, budget.remainingWork());
        if (remaining <= 0) return true;
        int d = inverse.length;
        long need = switch (stage) {
            case ROWS -> fixed.length + n + m;
            case TEMPERATURE -> 5L * fixed.length;
            case MOMENTS -> 8L * n + 8;
            case POSTERIOR -> 3L * d * d + 6L * d + 10;
            case ODDS -> WIDTH + 2L * BLOCK * d;
            case TABLES -> cursor < groups ? WIDTH : choices * 6L;
            case DRAW -> cursor < prefix ? groups + 5L : (long) rows.length * (groups + words + TAIL + 1);
        };
        if (remaining < need) return true;
        switch (stage) {
            case ROWS -> {
                row(index++);
                if (index == m + 1) { stage = Stage.TEMPERATURE; index = 0; right = gap / (priced + 1); }
            }
            case TEMPERATURE -> {
                price();
                if (++index == Integer.SIZE) { stage = Stage.MOMENTS; index = 0; }
            }
            case MOMENTS -> {
                moments(index++);
                if (index == m + 2) { stage = Stage.POSTERIOR; index = n; }
            }
            case POSTERIOR -> {
                if (!posterior(--index)) return true;
                if (index == 0) stage = Stage.TABLES;
                else if (index < prefix) stage = Stage.ODDS;
            }
            case ODDS -> {
                prepareOdds(index, cursor++);
                if (cursor * BLOCK >= index) { cursor = 0; stage = Stage.POSTERIOR; }
            }
            case TABLES -> {
                if (cursor < groups) prepareLoad(index, cursor++);
                else {
                    table(index++);
                    cursor = 0;
                    if (index == m + 1) stage = Stage.DRAW;
                }
            }
            case DRAW -> {
                if (cursor < prefix) {
                    draw(remaining);
                } else {
                    int bits = complete();
                    if (bits >= 0) { finish(bits); return true; }
                    samples++; cursor = 0;
                }
            }
        }
        return false;
    }

    private void row(int r) {
        long[] source = r == m ? structure.profit : structure.matrix[r];
        long rhs = r == m ? -structure.target : structure.rhs[r];
        for (int i = 0; i < source.length; i++) if (fixed[i]) rhs -= r == m ? -source[i] : source[i];
        bound[r] = rhs;
        for (int j = 0; j < n; j++) loads[r][j] = r == m ? -source[ids[j]] : source[ids[j]];
        if (r == m) rows[0] = r;
        else {
            if (prior.price[r] > TOLERANCE) priced++;
            int pos = r + 1;
            while (pos > 1 && prior.price[rows[pos - 1]] < prior.price[r]) {
                rows[pos] = rows[pos - 1]; pos--;
            }
            rows[pos] = r;
        }
        budget.wordOperations(source.length + n, source.length + n + r);
    }

    // Allocate the continuous gap between expected binary reversals and the
    // positive slacks. The scalar expected loss is monotone in temperature.
    private void price() {
        double t = .5 * (left + right), total = (priced + 1) * t;
        for (double c : prior.cost) total += c / (1 + Math.exp(c / t));
        if (total > gap) right = t;
        else left = t;
        budget.wordOperations(8 * prior.cost.length, prior.cost.length);
    }

    private void moments(int r) {
        inverse[r][r] = 1;
        // Conditioning on two adjacent cardinalities reduces common-mode error.
        // A tenth of a unit is a soft numerical width, not an integer constraint.
        if (r == m + 1) {
            for (var column : columns) column[r] = 10;
            base[r] = low * 10; change[r] = (other - low) * 10;
            budget.wordOperations(2, n); return;
        }
        long[] a = loads[r];
        double mean = 0, variance = 0, room = bound[r], spread = 0;
        for (long w : a) mean += w;
        mean /= n;
        for (int i = 0; i < n; i++) {
            double v = a[i] - mean, x = prior.point[ids[i]];
            variance += v * v; room -= a[i] * x; spread += x * (1 - x) * v * v;
        }
        double sigma = Math.sqrt(Math.max(variance / n, spread));
        double margin = .5 * (left + right) / (r == m ? 1 : Math.max(prior.price[r], TOLERANCE));
        double width = Math.max(margin, .1 * Math.sqrt(variance / n));
        // Nearly unpriced rows still have finite capacity.
        width = Math.min(width, Math.max(room, 1.5 * sigma));
        margin = Math.min(margin, Math.max(room, sigma));
        width = Math.max(Math.ulp(1.), width);
        for (int i = 0; i < n; i++) columns[i][r] = (a[i] - mean) / width;
        base[r] = (bound[r] - mean * low - margin) / width; change[r] = mean * (low - other) / width;
        budget.wordOperations(15 * n + 16, n * 2);
    }

    /**
     * H = (I + sum of var_i w_i w_i' over later columns)^-1.
     * The conditional log odds add w_j' H (remaining - w_j/2) to the prior
     * log odds. Cache this affine function of prior bits, then apply Sherman-Morrison.
     */
    private boolean posterior(int j) {
        int id = ids[j], d = inverse.length;
        double p = prior.point[id];
        if (p < TOLERANCE || p > 1 - TOLERANCE) {
            double flip = 1. / (1. + Math.exp(2 * prior.cost[id] / (left + right)));
            p = p < .5 ? flip : 1 - flip;
        }
        p = Math.max(TOLERANCE, Math.min(1 - TOLERANCE, p));
        double[] w = columns[j];
        double variance = p * (1 - p), gain = 0, shift = 0, pivot = 0;
        for (int r = 0; r < d; r++) {
            double u = 0;
            for (int a = 0; a < d; a++) u += inverse[r][a] * w[a];
            vector[r] = u; pivot += u * w[r]; shift += u * change[r]; gain += u * (base[r] - .5 * w[r]);
        }
        budget.wordOperations(2 * d * d + 10 * d + 22, d * d);
        if (!(pivot >= 0) || !Double.isFinite(gain) || !Double.isFinite(shift)) return false;
        if (j < prefix) {
            intercept[j] = confidence * (Math.log(p / (1 - p)) + gain);
            offset[j] = confidence * shift;
            odds[j] = new double[(j + BLOCK - 1) / BLOCK * WIDTH];
        }
        double multiplier = variance / (1. + variance * pivot);
        for (int r = 0; r < d; r++) {
            double k = vector[r] * multiplier;
            for (int a = 0; a < d; a++) inverse[r][a] -= k * vector[a];
            base[r] -= w[r] * p;
        }
        budget.wordOperations(2 * d * d + 2 * d, d * d);
        return true;
    }

    private void prepareOdds(int j, int g) {
        int first = g * BLOCK, end = Math.min(j, first + BLOCK), d = vector.length;
        for (int i = first; i < end; i++) {
            double a = 0;
            for (int r = 0; r < d; r++) a -= vector[r] * columns[i][r];
            weights[i] = confidence * a;
        }
        int head = g * WIDTH;
        var tab = odds[j];
        for (int q = 1; q < WIDTH; q++) {
            int c = first + Integer.numberOfTrailingZeros(q);
            tab[head + q] = tab[head + (q & (q - 1))] + (c < j ? weights[c] : 0);
        }
        int cols = end - first;
        budget.wordOperations(2 * cols * d + 2 * cols + WIDTH, cols * d + 2 * WIDTH);
    }

    private void prepareLoad(int r, int g) {
        int head = g * WIDTH;
        var tab = sums[r];
        for (int q = 1; q < WIDTH; q++) {
            int c = g * BLOCK + Integer.numberOfTrailingZeros(q);
            tab[head + q] = tab[head + (q & (q - 1))] + (c < prefix ? loads[r][c] : 0);
        }
        budget.wordOperations(WIDTH, 2 * WIDTH);
    }

    // Merge the sorted sums with their translate, keeping original suffix bits.
    // Signed targets are handled identically to capacities.
    private void table(int r) {
        var a = loads[r];
        long[] key = limits[r], masks = accepts[r];
        tags[0] = 0;
        for (int j = prefix, count = 1; j < n; j++, count <<= 1) {
            int lo = 0, hi = 0;
            for (int k = 0; k < count * 2; k++) {
                if (hi == count || lo < count && key[lo] <= key[hi] + a[j]) {
                    scratch[k] = key[lo]; order[k] = tags[lo++];
                } else {
                    scratch[k] = key[hi] + a[j]; order[k] = tags[hi++] | count;
                }
            }
            System.arraycopy(scratch, 0, key, 0, 2 * count);
            System.arraycopy(order, 0, tags, 0, 2 * count);
        }
        for (int i = 0; i < choices; i++) {
            System.arraycopy(masks, i * words, masks, (i + 1) * words, words);
            masks[(i + 1) * words + (tags[i] >>> 6)] |= 1L << tags[i];
        }
        budget.wordOperations(4 * choices, (words + 10) * choices);
    }

    private void draw(long remaining) {
        if (cursor == 0) Arrays.fill(assignment, 0);
        int terms = 0, from = cursor;
        long limit = Math.min(CountPortfolioPolicy.MIN_QUANTUM, remaining) * 4;
        while (cursor < prefix) {
            int j = cursor++;
            // The first trial prefix preserves the LP corner. In a zero-cost
            // face, symmetric Bernoulli flips can otherwise destroy a sparse
            // point before the exact suffix query gets a chance to complete it.
            boolean choose;
            if (samples == 0) choose = prior.point[ids[j]] > .5;
            else {
                double logit = intercept[j] + ((samples & 1) == 0 ? offset[j] : 0);
                double[] tab = odds[j];
                for (int g = 0; g * WIDTH < tab.length; g++) { logit += tab[g * WIDTH + assignment[g]]; terms++; }
                choose = random.nextDouble() * (1 + Math.exp(-logit)) < 1.;
            }
            if (choose) assignment[j / BLOCK] |= 1 << (j % BLOCK);
            if (3L * (terms + groups) + 17L * (cursor - from + 1) + groups > limit) break;
        }
        budget.wordOperations(terms + (samples == 0 ? 1 : 8) * (cursor - from), terms + cursor - from + (from == 0 ? groups : 0));
    }

    private int complete() {
        Arrays.fill(candidates, -1);
        candidates[words - 1] >>>= (-choices) & 63;
        int checks = 0, scans = 0;
        try {
            for (int r : rows) {
                var tab = sums[r]; long room = bound[r];
                for (int g = 0; g < groups; g++) room -= tab[g * WIDTH + assignment[g]];
                checks += groups; scans += groups + 2;
                var key = limits[r];
                if (room >= key[choices - 1]) continue;
                if (room < key[0]) return -1;
                int l = 1, h = choices - 1;
                while (l < h) {
                    int mid = (l + h) >>> 1; checks++; scans++;
                    if (key[mid] <= room) l = mid + 1;
                    else h = mid;
                }
                var masks = accepts[r]; long any = 0;
                for (int i = 0; i < words; i++) any |= candidates[i] &= masks[l * words + i];
                checks += words; scans += words;
                if (any == 0) return -1;
            }
            for (int i = 0; i < words; i++)
                if (candidates[i] != 0) return 64 * i + Long.numberOfTrailingZeros(candidates[i]);
            return -1;
        } finally { budget.wordOperations(checks, scans); }
    }

    private void finish(int bits) {
        var x = structure.lower.clone();
        for (int j = 0; j < fixed.length; j++) if (fixed[j]) x[structure.columns[j]] = BigInteger.ONE;
        for (int j = 0; j < n; j++) {
            int t = j < prefix ? assignment[j / BLOCK] >>> (j % BLOCK) : bits >>> (j - prefix);
            if ((t & 1) != 0) x[structure.columns[ids[j]]] = BigInteger.ONE;
        }
        budget.wordOperations(0, fixed.length + n);
        if (structure.accepts(x)) result = x;
    }

    BigInteger[] result() { return result; }
    @Override public void close() { budget.release(memory); memory = 0; }
}
