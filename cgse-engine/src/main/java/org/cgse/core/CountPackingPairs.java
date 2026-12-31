// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * Two simultaneous exchanges around near-feasible states of a Boolean walk.
 * For a row with slack s, the two column deltas must satisfy u + v <= s.
 * Index one exchange in a cumulative bitmap, then query with s - v. A bin
 * may admit extra pairs. Only exact checks of ALL rows can return a point.
 * Omitting columns or centers cannot yield a negative result for the model.
 */
final class CountPackingPairs implements AutoCloseable {
    // Up to 16 * 16 inner pairs, four words per lookup. Indexing the
    // tightest 16 rows at 5 bits resolution takes at most 16 KiB.
    private static final int INNER = 32, INDEX_ROWS = 16, BIN_BITS = 5, BINS = 1 << BIN_BITS;
    private final PlanningBudget budget;
    private final long[][] load;
    private final long[] value;
    private final long target;
    private final int d, inner, words;
    private final int[] rank;
    private final double[] scale;
    private final long[][] points, balances;
    private final int[] hash;
    private final double[] loss;
    private int worst, count, focus;
    private final long prepareCost, rowCost, probeCost;
    private long memory;

    private long[] index, before, base, possible;
    private int[] removed, inserted, shift, rows;
    private int out, into, sideA, sideB, stride;
    private int take, give, cursor, word, arithmetic, scans;
    private boolean solved, start = true, checking;

    static CountPackingPairs create(PlanningBudget b, long[][] load, long[] value, long target, Integer[] rank,
            double[] scale, int radius, int bits, long grant) {
        int inner = Math.min(INNER, radius), extent = Math.min(rank.length, radius + radius / 2);
        int window = Integer.SIZE - Integer.numberOfLeadingZeros(rank.length);
        int pairs = inner / 2 * (inner - inner / 2);
        if (extent < 4 || grant < (long) pairs * scale.length) return null;
        long bytes = 512L + 4L * extent + 8L * scale.length + (80L + 8L * (bits + scale.length)) * window;
        if (!b.tryReserveSpare(bytes)) return null;
        try {
            b.wordOperations(0, extent + scale.length);
            var result = new CountPackingPairs(b, load, value, target, rank, scale, extent, inner, window, bits, bytes);
            bytes = 0;
            return result;
        } finally {
            b.release(bytes);
        }
    }

    private CountPackingPairs(PlanningBudget b, long[][] load, long[] value, long target, Integer[] rank,
            double[] scale, int extent, int inner, int window, int bits, long bytes) {
        budget = b;
        this.load = load;
        this.value = value;
        this.target = target;
        this.rank = new int[extent];
        for (int i = 0; i < extent; i++) this.rank[i] = rank[i];
        this.scale = scale.clone();
        this.inner = inner;
        words = (inner / 2 * (inner - inner / 2) + 63) >>> 6;
        d = scale.length;
        // Hold back one indivisible operation from the global account.
        // The request and the population are charged only for visited entries.
        int pairs = inner / 2 * (inner - inner / 2);
        prepareCost = units(d * (d + 3) / 2 + 3 * extent + 7 * pairs + 2 * words * inner,
                window + 2 * inner * words + extent);
        rowCost = units(3 * inner + 4 + 5 * pairs + BINS * words, BINS * words);
        int rows = Math.min(d, INDEX_ROWS);
        probeCost = units(words + 5 + rows * (7 + words) + 14 + 9 * d, words * rows + words);
        memory = bytes;
        points = new long[window][bits];
        balances = new long[window][d];
        hash = new int[window];
        loss = new double[window];
    }

    // Called on a new local low. A hash collision only discards a hint.
    void observe(long[] bits, long[] slack, double cost, int label) {
        if (!Double.isFinite(cost) || count == loss.length && cost >= loss[worst]) return;
        budget.wordOperations(0, 2 * count + 1);
        for (int k = 0; k < count; k++) if (hash[k] == label) return;
        budget.wordOperations(0, bits.length + d);
        int id = count < loss.length ? count++ : worst;
        loss[id] = cost;
        hash[id] = label;
        System.arraycopy(bits, 0, points[id], 0, bits.length);
        System.arraycopy(slack, 0, balances[id], 0, d);
        for (int k = 0; k < count; k++) if (loss[k] > loss[worst]) worst = k;
    }

    private boolean open() {
        int slots = Math.min(d, INDEX_ROWS) * BINS * words;
        long bytes = 512L + 8L * (slots + words * (inner * 2 + 1)) + 16L * d + 8L * rank.length;
        if (count == 0 || !budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        index = new long[slots];
        before = new long[2 * inner * words];
        possible = new long[words];
        base = new long[d];
        shift = new int[d];
        rows = new int[d];
        removed = new int[rank.length];
        inserted = new int[rank.length];
        return true;
    }

    private long weight(int col, int r) {
        return r == d - 1 ? -value[col] : load[col][r];
    }

    private boolean prepare() {
        focus = 0;
        for (int i = 1; i < count; i++) if (loss[i] < loss[focus]) focus = i;
        if (!Double.isFinite(loss[focus])) return false;
        loss[focus] = Double.POSITIVE_INFINITY;
        long[] bits = points[focus], slack = balances[focus];
        sideA = sideB = out = into = 0;
        for (int k = 0; k < rank.length; k++) {
            int j = rank[k];
            if ((bits[j >>> 6] & (1L << j)) != 0) {
                removed[out++] = j;
                if (k < inner) sideA++;
            } else {
                inserted[into++] = j;
                if (k < inner) sideB++;
            }
        }
        // Most negative normalized headroom first.
        for (int r = 0; r < d; r++) {
            int z = r;
            double s = slack[r] * scale[r];
            while (z > 0 && s < slack[rows[z - 1]] * scale[rows[z - 1]]) {
                rows[z] = rows[z - 1];
                z--;
            }
            rows[z] = r;
            arithmetic += r - z + 2;
        }
        int pairs = sideA * sideB;
        stride = (pairs + 63) >>> 6;
        Arrays.fill(before, 0);
        for (int bit = 0; bit < pairs; ++bit) {
            before[(bit / sideB) * words + (bit >>> 6)] |= 1L << bit;
            before[(inner + bit % sideB) * words + (bit >>> 6)] |= 1L << bit;
        }
        for (int k = 1; k < inner; k++) for (int z = k * words; z < k * words + stride; z++) {
            before[z] |= before[z - words];
            int i = z + inner * words;
            before[i] |= before[i - words];
        }
        scans += count + before.length + rank.length;
        arithmetic += 3 * rank.length + 7 * pairs + 2 * stride * inner;
        cursor = 0;
        give = take = 1;
        return true;
    }

    // Each physical column is below 2^50 in magnitude. Offset all deltas
    // by the row's range so their unsigned bucket numbers are monotone.
    private void row() {
        int r = rows[cursor];
        long min = weight(rank[0], r), max = min;
        for (int a = 1; a < inner; a++) {
            long w = weight(rank[a], r);
            min = Math.min(min, w);
            max = Math.max(max, w);
        }
        long range = base[r] = max - min;
        int sh = shift[r] = Math.max(0, Long.SIZE - Long.numberOfLeadingZeros(range * 2) - BIN_BITS);
        int start = cursor++ * BINS * stride;
        Arrays.fill(index, start, start + BINS * stride, 0);
        int bit = 0;
        for (int a = 0; a < sideA; a++) {
            long dif = range - weight(removed[a], r);
            for (int b = 0; b < sideB; b++, bit++) {
                int bucket = (int) ((dif + weight(inserted[b], r)) >>> sh);
                index[start + bucket * stride + (bit >>> 6)] |= 1L << bit;
            }
        }
        for (int i = start + stride; i < start + BINS * stride; ++i) index[i] |= index[i - stride];
        scans += BINS * stride;
        arithmetic += 3 * inner + 4 + 5 * bit + BINS * stride;
    }

    // Represent the earlier removal and earlier addition in the index.
    // Strict prefixes guarantee four different columns even on exact ties.
    private boolean query() {
        int ai = (Math.min(sideA, give) - 1) * words;
        int bi = (inner + Math.min(sideB, take) - 1) * words;
        int live = 0;
        for (int i = 0; i < stride; ++i) {
            possible[i] = before[ai + i] & before[bi + i];
            if (possible[i] != 0) ++live;
        }
        arithmetic += stride + 5;
        for (int k = 0; k < cursor; ++k) {
            int r = rows[k];
            long limit = base[r] + balances[focus][r] + weight(removed[give], r) - weight(inserted[take], r);
            arithmetic += 5;
            if (limit < 0) return false;
            long bin = limit >>> shift[r];
            if (bin >= BINS - 1) continue;
            int offset = (k * BINS + (int) bin) * stride;
            int fresh = 0;
            for (int i = 0; i < stride; i++)
                if (possible[i] != 0 && (possible[i] &= index[offset + i]) != 0) fresh++;
            scans += stride;
            arithmetic += 2 + live;
            if (fresh == 0) return false;
            live = fresh;
        }
        return true;
    }

    private boolean fits(int bit) {
        int a = removed[bit / sideB], b = inserted[bit % sideB], c = removed[give], e = inserted[take];
        long[] slack = balances[focus];
        arithmetic += 6;
        for (int i = 0; i < d; i++) {
            int r = rows[i];
            arithmetic += 5;
            if (slack[r] + weight(a, r) + weight(c, r) < weight(b, r) + weight(e, r)) return false;
        }
        for (int r = 0; r < d; r++) slack[r] += weight(a, r) + weight(c, r) - weight(b, r) - weight(e, r);
        long[] bits = points[focus];
        bits[a >>> 6] ^= 1L << a;
        bits[b >>> 6] ^= 1L << b;
        bits[c >>> 6] ^= 1L << c;
        bits[e >>> 6] ^= 1L << e;
        arithmetic += 4 * d + 8;
        return true;
    }

    private static long units(int operations, int scans) {
        return PlanningBudget.units((long) operations * PlanningBudget.Operation.INTEGER.ticks
                + (long) scans * PlanningBudget.Operation.SCAN.ticks);
    }

    // One mask query or one exact hit per iteration. Even if all columns
    // collide in a bucket, the remaining bits survive a service boundary.
    boolean step(long credit) {
        if (solved) return true;
        budget.checkpoint();
        long room = Math.min(credit, Math.min(budget.remainingWork(), CountPortfolioPolicy.MIN_QUANTUM));
        long needed = start ? prepareCost : cursor < Math.min(d, INDEX_ROWS) ? rowCost : probeCost;
        if (room < needed) return true;
        arithmetic = scans = 0;
        if (start) {
            if (index == null && !open()) return true;
            if (!prepare()) return true;
            start = stride == 0 || out < 2 || into < 2;
        } else if (cursor < Math.min(d, INDEX_ROWS)) {
            row();
        } else {
            do {
                if (!checking && query()) {
                    word = 0;
                    checking = true;
                }
                if (checking) {
                    while (word < stride && possible[word] == 0) {
                        word++;
                        scans++;
                    }
                    if (word < stride) {
                        int bit = word * 64 + Long.numberOfTrailingZeros(possible[word]);
                        possible[word] &= possible[word] - 1;
                        if (fits(bit)) {
                            solved = true;
                            break;
                        }
                        continue;
                    }
                    checking = false;
                }
                if (++take == into) {
                    take = 1;
                    if (++give == out) {
                        start = true;
                        break;
                    }
                }
            } while (units(arithmetic, scans) + probeCost <= room);
        }
        budget.wordOperations(arithmetic, scans);
        return solved;
    }

    // Gains in this packing view are nonnegative. Leave a suspended
    // population child untouched on a miss.
    long supply(long[] bits, long[] free) {
        if (!solved) return -1;
        budget.wordOperations(1, d + points[focus].length);
        System.arraycopy(points[focus], 0, bits, 0, bits.length);
        System.arraycopy(balances[focus], 0, free, 0, free.length);
        return target + balances[focus][d - 1];
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
