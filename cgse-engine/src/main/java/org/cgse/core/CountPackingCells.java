// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import static org.cgse.core.PlanningBudget.Operation.INTEGER;
import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * Match two sparse changes to a rounded packing solution. A feasible point
 * satisfies A x <= b, including the negative production row. For prices w >= 0
 * the gap w b - sum min(0, w A_j) pays for ALL deviations from the preferred
 * sign of each column, plus any slack. Charge only the deviations already
 * chosen. Hash nearby changes on the most expensive rows; this deliberately
 * incomplete neighborhood can only return a witness, never exclude a point.
 */
final class CountPackingCells implements AutoCloseable {
    // Positive slot indices and a power-of-two mask derived from 4*points.
    static final int POINT_LIMIT = Integer.MAX_VALUE / 4;
    private static final int PAGE = 256;
    private record Block(int[] first, int[] hashes, int[] next, long[] masks, CountPackingValues values) {}
    static final int PROBE_PAGE = 32;
    // Use half a probe page for adjacent buckets, leaving room for collisions.
    static final int RANKED_AXES = Integer.numberOfTrailingZeros(PROBE_PAGE / 2);
    private final PlanningBudget budget;
    private final int dimensions, rows, stride, columns;
    private final boolean packed;
    private static final long GUARD = 0x8000800080008000L;
    private final long seed;
    private final CountPackingExchange.Subsets subsets;
    private final int[] axes, delta;
    private final long[] price, width, flip, prefix, rightBase;
    private final java.util.ArrayList<Block> blocks = new java.util.ArrayList<>();
    private final CountPackingValues.Width storage;
    private final int count;
    private int indexed, slots;
    private long memory;
    private int points, offset, hash, bucket, neighbors, link, currentHash, blocker;
    private long right, solution;
    private boolean streaming, probing, feasible;

    static CountPackingCells create(long[][] a, long[] b, long seed, long flexible, long[] price,
                                    int radius, PlanningBudget budget, CountPackingSchedule.Ranked ranked) {
        int n = a[0].length, half = n / 2;
        // Prefix reuse requires the depth-first iterator, selected by a nonzero mask.
        if (flexible == 0 || n > 64 || n < 2 || (n & 1) != 0) return null;
        int free = Long.bitCount(flexible & ((1L << half) - 1));
        int count;
        if (ranked == null) {
            count = CountPackingExchange.combinations(half, radius, free, budget);
        } else {
            long prefix = (1L << free) - 1;
            if (n != Long.SIZE || free != ranked.free() || flexible != (prefix | (prefix << half))) return null;
            radius = ranked.radius();
            count = ranked.points();
        }
        if (count > POINT_LIMIT) return null;
        int page = Math.min(count, PAGE);
        var storage = CountPackingValues.width(a, 0, half, budget);
        long bytes = 8192L + b.length * 1024L + 16L * page;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            long[] units = null;
            if (storage != CountPackingValues.Width.SHORT) {
                units = factors(a, half, budget);
                if (units != null) storage = CountPackingValues.Width.SHORT;
            }
            long table = (page + 1L) * (16 + storage.bytes * b.length);
            if (!budget.tryReserveSpare(table)) return null;
            bytes += table;
            long padding = (page + 1L) * 2 * (-b.length & 3);
            boolean pack = storage == CountPackingValues.Width.SHORT && count >= n &&
                    b.length >= 8 && (padding == 0 || budget.tryReserveSpare(padding));
            if (pack) bytes += padding;
            var result = new CountPackingCells(a, b, seed, flexible, price, radius, budget,
                    count, storage, ranked, units, pack);
            if (pack && !result.packed && padding != 0) {
                budget.release(padding);
                bytes -= padding;
            }
            result.memory = bytes;
            bytes = 0;
            return result;
        } catch (ArithmeticException overflow) {
            // Decline if fixed-point prices are too large for the optional index.
            return null;
        } finally {
            budget.release(bytes);
        }
    }

    // If all entries of a row are multiples of u > 0, Ax <= b iff
    // (A/u)x <= floor(b/u), including the negative production row.
    // Prove the stored (left) sum fits before narrowing. Unit changes
    // are local to this index. The original pricing and rows survive.
    private static long[] factors(long[][] a, int half, PlanningBudget budget) {
        long[] result = new long[a.length];
        for (int i = 0; i < a.length; i++) {
            long sum = 0, unit = 0;
            int operations = 0;
            for (int j = 0; j < a[i].length; j++) {
                long x = a[i][j];
                if (x == Long.MIN_VALUE) return null;
                x = Math.abs(x);
                if (j < half) sum = Math.addExact(sum, x);
                while (unit != 1 && x != 0) {
                    long r = unit % x;
                    unit = x; x = r; operations++;
                }
            }
            budget.operations(INTEGER, 64, operations + a[i].length + half);
            if (unit == 0) unit = 1;
            if (sum / unit > Short.MAX_VALUE) return null;
            result[i] = unit;
        }
        return result;
    }

    private CountPackingCells(long[][] a, long[] b, long seed, long flexible, long[] price, int radius,
                              PlanningBudget budget, int count, CountPackingValues.Width storage,
                              CountPackingSchedule.Ranked ranked, long[] units, boolean pack) {
        this.budget = budget;
        this.seed = seed;
        this.price = units == null ? price : price.clone();
        dimensions = b.length;
        columns = a[0].length;
        int stride = dimensions + 1;
        prefix = new long[33 * stride];
        flip = new long[columns * stride];
        rightBase = b.clone();
        long[] span = new long[dimensions];
        long gap = 0;
        for (int i = 0; i < dimensions; i++) {
            if (units != null) {
                budget.operations(INTEGER, 64, columns + 1);
                rightBase[i] = Math.floorDiv(b[i], units[i]);
            }
            if (price[i] < 0) throw new IllegalArgumentException("Negative row price");
            gap = Math.addExact(gap, Math.multiplyExact(price[i], b[i]));
        }
        // Row absolute sums and residuals already fit by CountPackingStructure.
        // Store left = A * change, right = b - A * (seed + change).
        for (int j = 0; j < columns; j++) {
            budget.operations(INTEGER, 64, dimensions * 4);
            boolean selected = (seed & (1L << j)) != 0;
            long reduced = 0;
            for (int i = 0; i < dimensions; i++) {
                long v = a[i][j];
                reduced = Math.addExact(reduced, Math.multiplyExact(price[i], v));
                span[i] += Math.abs(v);
                if (units != null) v /= units[i];
                if (selected) rightBase[i] -= v;
                flip[j * stride + i] = selected == (j < columns / 2) ? -v : v;
            }
            if (reduced < 0) gap = Math.subtractExact(gap, reduced);
            flip[j * stride + dimensions] = selected ? Math.max(0, Math.negateExact(reduced)) : Math.max(0, reduced);
        }
        if (gap < 0) throw new ArithmeticException("Empty priced face");
        prefix[dimensions] = gap;

        int size = Math.min(ranked != null ? RANKED_AXES : dimensions <= 6 ? 4 : 5, dimensions);
        int splits = ranked != null ? ranked.splits() : dimensions <= 6 ? 3 : 4;
        axes = new int[size];
        width = new long[size];
        for (int j = 0; j < size; j++) {
            budget.operations(INTEGER, 64, 2 * dimensions);
            int axis = -1;
            double maximum = 0;
            for (int i = 0; i < dimensions; i++) {
                double range = (double) span[i] * price[i];
                if (range > maximum) { maximum = range; axis = i; }
            }
            if (axis < 0) throw new ArithmeticException("Insufficient priced axes");
            span[axis] = 0;
            axes[j] = axis;
            // Adjacent cells are in the new row units. Retain the raw
            // slack allowance, which also includes b mod u >= 0.
            if (units != null) this.price[axis] = Math.multiplyExact(units[axis], price[axis]);
            // The unique overflow would mean a width of 2^63. Every row
            // activity lies strictly within +/- 2^60, so a width of Long.MAX_VALUE
            // induces the very same two cells, indexed -1 and 0.
            long reach = gap / this.price[axis] / splits;
            width[j] = reach == Long.MAX_VALUE ? reach : reach + 1;
        }
        // Additive hash: all subsets of adjacent cells use the same precomputed shifts.
        delta = new int[1 << size];
        for (int i = 1; i < delta.length; i++) {
            int bit = Integer.numberOfTrailingZeros(i);
            delta[i] = delta[i & (i - 1)] + (int) (0x9e3779b97f4a7c15L * (bit + 1) >>> (bit * 7));
        }
        this.count = count;
        int groups = (dimensions + 3) / 4;
        packed = pack && groups + size < dimensions && combine(groups);
        rows = packed ? groups : dimensions;
        this.stride = rows + (packed ? size : 0) + 1;
        this.storage = packed ? CountPackingValues.Width.LONG : storage;
        allocate(Math.min(count, PAGE));
        subsets = new CountPackingExchange.Subsets(0, columns / 2, radius, flexible, budget, ranked != null);
    }

    // Translate the complete left and right subset ranges by a common
    // origin per row. Every attainable prefix then lies in [0, 32767].
    // Add signed increments as whole words: arithmetic modulo 2^64 is
    // linear, and the final translated values cannot cross fields. With
    // the high bit of each right field set, subtraction cannot borrow
    // between rows. That bit survives exactly when left <= right.
    // Hash axes and the priced slack retain their scalar coordinates.
    private boolean combine(int groups) {
        int half = columns / 2;
        int width = dimensions + 1;
        int extent = groups + axes.length;
        long[] origin = new long[dimensions];
        for (int row = 0; row < dimensions; row++) {
            budget.operations(INTEGER, 64, 2 * columns + 8);
            long low = 0, high = 0, min = rightBase[row], max = min;
            if (min < -32767 || max > 32767) return false;
            for (int j = 0; j < half; j++) {
                long a = flip[j * width + row], b = flip[(j + half) * width + row];
                if (b < -32767 || b > 32767) return false;
                if (a < 0) low += a; else high += a;
                if (b < 0) min += b; else max += b;
            }
            long bias = -Math.min(low, min);
            if (Math.max(high, max) + bias > 32767) return false;
            origin[row] = bias;
        }
        long[] part = new long[extent + 1];
        for (int j = 0; j < columns; j++) {
            budget.operations(INTEGER, 64, 2 * dimensions + 2 * extent + 1);
            java.util.Arrays.fill(part, 0L);
            int base = j * width;
            for (int i = 0; i < dimensions; i++) part[i >>> 2] += flip[base + i] << (16 * (i & 3));
            for (int i = 0; i < axes.length; i++) part[groups + i] = flip[base + axes[i]];
            part[extent] = flip[base + dimensions];
            System.arraycopy(part, 0, flip, j * (extent + 1), extent + 1);
        }
        budget.operations(INTEGER, 64, 6 * dimensions);
        java.util.Arrays.fill(part, GUARD);
        for (int i = 0; i < dimensions; i++) {
            prefix[i >>> 2] += origin[i] << (16 * (i & 3));
            part[i >>> 2] += (origin[i] + rightBase[i]) << (16 * (i & 3));
        }
        for (int i = 0; i < axes.length; i++) part[groups + i] = rightBase[axes[i]];
        System.arraycopy(part, 0, rightBase, 0, extent);
        prefix[extent] = prefix[dimensions];
        return true;
    }

    // Allocate only for actual left points. An unfinished table still
    // supplies a legal neighborhood; it cannot prove a negative.
    private void allocate(int n) {
        blocks.add(new Block(new int[4 * n], new int[n], new int[n], new long[n],
                new CountPackingValues(n * rows, storage)));
    }

    private boolean grow() {
        int n = Math.min(count - points, PAGE);
        long bytes = 256L + n * (32L + storage.bytes * rows);
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        allocate(n);
        return true;
    }

    private boolean stream() {
        if (points == 0) return true;
        slots = Integer.highestOneBit(points * 4);
        System.arraycopy(rightBase, 0, prefix, 0, stride - 1);
        subsets.reset(columns / 2, columns);
        streaming = true;
        return false;
    }

    private int head(int h, int insert) {
        h *= 0x9e3779b9;
        int slot = (h ^ (h >>> 16)) & (slots - 1);
        var first = blocks.get(slot / (PAGE * 4)).first;
        int offset = slot % (PAGE * 4), previous = first[offset];
        if (insert != 0) first[offset] = insert;
        return previous;
    }

    boolean step() {
        if (streaming && indexed < points) {
            int end = Math.min(points, indexed + PROBE_PAGE);
            budget.wordOperations(2 * (end - indexed), 4 * (end - indexed));
            while (indexed < end) {
                var block = blocks.get(indexed / PAGE);
                int pos = indexed % PAGE;
                block.next[pos] = head(block.hashes[pos], ++indexed);
            }
            return false;
        }
        if (probing) return probe();
        long mask = subsets.next();
        if (mask == -1L) return streaming || stream();
        int from = subsets.changed * stride;
        int ops = (streaming ? 4 : 2) * axes.length;
        if (subsets.changed < subsets.count) {
            int index = subsets.chosen[subsets.changed] * stride;
            long credit = prefix[from + stride - 1] - flip[index + stride - 1];
            ops += stride;
            if (credit < 0) {
                budget.operations(INTEGER, 64, 1);
                subsets.skipChildren();
                return false;
            }
            for (int i = 0; i < stride - 1; i++)
                prefix[from + stride + i] = prefix[from + i] + flip[index + i];
            from += stride;
            prefix[from + stride - 1] = credit;
        }
        int code = 0, active = 0;
        budget.wordOperations(ops, streaming ? 0 : rows + 2);
        for (int j = 0; j < axes.length; j++) {
            int i = axes[j];
            long value = prefix[from + (packed ? rows + j : i)], cell = Math.floorDiv(value, width[j]);
            code += delta[1 << j] * (int) cell;
            // In the lower neighboring cell even the closest integer is
            // (remainder + 1) units away. Cell indices may be negative.
            // width * price <= gap / splits + price, which fits unsigned.
            // The difference uses the same residue even if cell*width wraps.
            if (streaming && Long.compareUnsigned((value - cell * width[j] + 1) * price[i],
                    prefix[from + stride - 1]) <= 0)
                active |= 1 << j;
        }
        if (streaming) {
            offset = from;
            right = mask;
            bucket = neighbors = active;
            hash = code;
            probing = true;
            return probe();
        } else {
            if (points > 0 && points % PAGE == 0 && !grow()) return stream();
            var block = blocks.get(points / PAGE);
            int pos = points++ % PAGE;
            block.hashes[pos] = code;
            block.masks[pos] = mask;
            block.values.put(prefix, from, pos * rows, rows);
        }
        return false;
    }

    private boolean probe() {
        int probes = 0, visits = 0, compared = 0;
        // One bounded page even when all points collide.
        while (probes + visits < PROBE_PAGE) {
            if (link == 0) {
                if (bucket < 0) { probing = false; break; }
                currentHash = hash - delta[bucket];
                link = head(currentHash, 0);
                bucket = bucket == 0 ? -1 : (bucket - 1) & neighbors;
                probes++;
                continue;
            }
            visits++;
            var block = blocks.get((link - 1) / PAGE);
            int p = (link - 1) % PAGE;
            link = block.next[p];
            if (block.hashes[p] != currentHash) continue;
            int j = 0;
            int base = p * rows;
            // Entries in the same cell often fail on the same row.
            // Start there, wrapping once before accepting a witness.
            int k = blocker;
            while (j < rows) {
                long left = block.values.get(base + k), limit = prefix[offset + k];
                if (packed ? ((limit - left) & GUARD) != GUARD : left > limit) break;
                if (++k == rows) k = 0;
                j++;
            }
            compared += Math.min(rows, j + 1) * (packed ? 2 : 1);
            blocker = k;
            if (j == rows) {
                solution = seed ^ block.masks[p] ^ right;
                feasible = true;
                break;
            }
        }
        budget.wordOperations(probes * 2 + compared, visits * 3);
        return feasible;
    }

    boolean feasible() { return feasible; }
    long assignment() { return solution; }
    @Override public void close() {
        blocks.clear();
        budget.release(memory);
        memory = 0;
    }
}
