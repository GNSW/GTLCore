// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * Exact supports of a bounded sum, in nonnegative contribution coordinates.
 * A bit in layer k represents a sum of terms [0,k) on a path to an accepted sum.
 * The two numerical passes read the same paths, including holes in the domains.
 */
final class CountMessagePaths {
    static final int CACHED_SUM = (1 << Short.SIZE) - 1;
    private final int stride;
    private final int[] ids, coefficients, widths, domain;
    private final long[][] live;
    private final int[] first, end;
    private final int minimum, target, words;
    private boolean valid;
    private int used;
    private long edges;
    private short[] sources;
    private int[] start, finish;
    private long retained;

    // The owning factor fixes the term order and widths before construction.
    CountMessagePaths(int[] ids, int[] coefficients, int[] widths, int minimum, int target) {
        this.ids = ids;
        this.coefficients = coefficients;
        this.widths = widths;
        int terms = ids.length;
        int largest = 0;
        for (int id : ids) largest = Math.max(largest, widths[id]);
        stride = largest + 1;
        this.minimum = minimum;
        this.target = target;
        words = (target >>> 6) + 1;
        domain = new int[terms];
        live = new long[terms + 1][words];
        live[0][0] = 1;
        first = new int[terms + 1];
        end = new int[terms + 1];
        end[0] = 1;
        first[terms] = minimum;
        end[terms] = target + 1;
    }

    int shift(int k, int v) {
        int a = coefficients[k];
        return a > 0 ? a * v : -a * (widths[ids[k]] - v);
    }

    // A supported (term, value) has at least one edge. Each edge needs
    // just its source sum, since the shift fixes its destination. Store
    // them lazily on the first numerical pass, in ascending sum order.
    void cache(PlanningBudget budget) {
        if (!valid || edges == 0 || sources != null || target > CACHED_SUM ||
                edges > Integer.MAX_VALUE - 8 || ids.length > (Integer.MAX_VALUE - 8) / stride) return;
        int slots = ids.length * stride;
        long bytes = 96L + 8L * slots + 2L * edges;
        if (!budget.tryReserveSpare(bytes)) return;
        retained = bytes;
        budget.charge(2L * slots);
        sources = new short[(int) edges];
        start = new int[slots];
        finish = new int[slots];
    }

    void release(PlanningBudget budget) {
        if (retained == 0) return;
        sources = null;
        start = finish = null;
        used = 0;
        budget.release(retained);
        retained = 0;
    }

    // Read 64 consecutive bits beginning at an arbitrary offset. The source
    // word must exist. A missing upper word contributes zeros.
    private long read(long[] bits, int offset) {
        int word = offset >>> 6, tail = offset & 63;
        long result = bits[word] >>> tail;
        // Trial scratch may also hold words from a previous, wider row.
        if (tail != 0 && word + 1 < words) result |= bits[word + 1] << (64 - tail);
        return result;
    }

    /** Returns -1 for an empty row, 0 at a fixed point and 1 for a domain reduction. */
    int filter(int[] masks, long[] scratch, PlanningBudget budget) {
        int n = ids.length;
        budget.charge(n);
        if (valid) {
            int k = 0;
            while (k < n && masks[ids[k]] == domain[k]) k++;
            if (k == n) return 0;
        }
        release(budget);
        valid = false;
        edges = 0;
        int result = project(masks, scratch, live, budget);
        valid = result >= 0;
        return result;
    }

    // A rounding attempt borrows one set of layers for all rows. It must
    // never change the cached domains or layers of the current DFS frame.
    int trial(int[] masks, long[] scratch, long[][] layers, PlanningBudget budget) {
        // Rounding fixes and narrows many columns. Translate by the live
        // minima, then reflect the sum when its upper tail is shorter.
        // All shifts are nonnegative so a word can discard overflowing sums.
        int n = ids.length, base = 0, span = 0;
        budget.charge(3L * n);
        for (int k = 0; k < n; k++) {
            int bits = masks[ids[k]];
            if (bits == 0) return -1;
            int low = Integer.numberOfTrailingZeros(bits);
            int high = 31 - Integer.numberOfLeadingZeros(bits);
            base += shift(k, coefficients[k] > 0 ? low : high);
            span += Math.abs(coefficients[k]) * (high - low);
        }
        int lo = Math.max(0, minimum - base), hi = Math.min(span, target - base);
        if (hi < lo) return -1;
        if (lo == 0 && hi == span) return 0;
        if (Math.min(hi, span - lo) < Long.SIZE) {
            if (hi <= span - lo) return singleWord(ids, coefficients, masks, layers, budget, lo, hi, 1);
            return singleWord(ids, coefficients, masks, layers, budget, span - hi, span - lo, -1);
        }
        budget.charge(2L * words);
        Arrays.fill(layers[0], 0, words, 0L);
        layers[0][0] = 1;
        Arrays.fill(layers[ids.length], 0, words, 0L);
        return project(masks, scratch, layers, budget);
    }

    private static int singleWord(int[] ids, int[] coefficients, int[] masks, long[][] layers,
                                  PlanningBudget budget, int lo, int hi, int sign) {
        long sums = 1;
        int operations = 0;
        for (int k = 0; k < ids.length; k++) {
            int bits = masks[ids[k]];
            if ((bits & (bits - 1)) == 0) continue;
            int a = coefficients[k] * sign;
            int origin = a > 0 ? Integer.numberOfTrailingZeros(bits) : 31 - Integer.numberOfLeadingZeros(bits);
            layers[k][0] = sums;
            long next = sums;
            for (int rest = bits ^ (1 << origin); rest != 0; rest &= rest - 1) {
                int distance = a * (Integer.numberOfTrailingZeros(rest) - origin);
                if (distance < Long.SIZE) next |= sums << distance;
            }
            operations += 2 + Integer.bitCount(bits);
            sums = next;
        }
        budget.charge(operations + 2L * ids.length);
        long suffix = sums & (-1L << lo) & (-1L >>> (63 - hi));
        if (suffix == 0) return -1;
        int changed = 0;
        for (int k = ids.length - 1; k >= 0; k--) {
            int id = ids[k], bits = masks[id];
            if ((bits & (bits - 1)) == 0) continue;
            int a = coefficients[k] * sign;
            int origin = a > 0 ? Integer.numberOfTrailingZeros(bits) : 31 - Integer.numberOfLeadingZeros(bits);
            long prev = 0;
            int supported = 0;
            budget.charge(2L + Integer.bitCount(bits));
            for (int rest = bits; rest != 0; rest &= rest - 1) {
                int v = Integer.numberOfTrailingZeros(rest);
                int distance = a * (v - origin);
                if (distance >= Long.SIZE) continue;
                long live = layers[k][0] & (suffix >>> distance);
                if (live != 0) supported |= 1 << v;
                prev |= live;
            }
            suffix = prev;
            if (supported != bits) {
                masks[id] = supported;
                changed = 1;
            }
        }
        return changed;
    }

    private int project(int[] masks, long[] scratch, long[][] layers, PlanningBudget budget) {
        int n = ids.length;
        // The last layer accepts a whole interval. The backward pass checks
        // reachability while filtering the last term, including holes.
        for (int k = 0; k < n - 1; k++) {
            int i = ids[k];
            long[] prev = layers[k], next = layers[k + 1];
            budget.charge((1L + Integer.bitCount(masks[i])) * words);
            Arrays.fill(next, 0, words, 0L);
            for (int values = masks[i]; values != 0; values &= values - 1) {
                int d = shift(k, Integer.numberOfTrailingZeros(values));
                int whole = d >>> 6, tail = d & 63;
                for (int w = whole; w < words; w++) {
                    long bits = prev[w - whole] << tail;
                    if (tail != 0 && w > whole) bits |= prev[w - whole - 1] >>> (64 - tail);
                    next[w] |= bits;
                }
            }
        }
        int loWord = minimum >>> 6, hiWord = target >>> 6;
        if (minimum == target) layers[n][hiWord] = 1L << (target & 63);
        else {
            budget.charge(hiWord - loWord + 1L);
            Arrays.fill(layers[n], loWord, hiWord + 1, -1L);
            layers[n][loWord] &= -1L << (minimum & 63);
            layers[n][hiWord] &= -1L >>> (63 - (target & 63));
        }
        int changed = 0;
        boolean index = layers == live;
        for (int k = n - 1; k >= 0; k--) {
            int i = ids[k], supported = 0;
            long[] prev = layers[k], next = layers[k + 1];
            budget.charge((3L + (index ? 2 : 1) * Integer.bitCount(masks[i])) * words);
            Arrays.fill(scratch, 0, words, 0L);
            for (int values = masks[i]; values != 0; values &= values - 1) {
                int v = Integer.numberOfTrailingZeros(values);
                int d = shift(k, v);
                long viable = 0;
                for (int w = 0; w < words - (d >>> 6); w++) {
                    long bits = prev[w] & read(next, (w << 6) + d);
                    scratch[w] |= bits;
                    if (index) edges += Long.bitCount(bits);
                    viable |= bits;
                }
                if (viable != 0) supported |= 1 << v;
            }
            if (supported == 0) return -1;
            if (supported != masks[i]) changed = 1;
            masks[i] = supported;
            if (layers != live) {
                if (k > 0) System.arraycopy(scratch, 0, prev, 0, words);
                continue;
            }
            domain[k] = supported;
            int lo = words, hi = -1;
            for (int w = 0; w < words; w++) if ((prev[w] = scratch[w]) != 0) {
                lo = Math.min(lo, w);
                hi = w;
            }
            first[k] = (lo << 6) + Long.numberOfTrailingZeros(prev[lo]);
            end[k] = ((hi + 1) << 6) - Long.numberOfLeadingZeros(prev[hi]);
        }
        // Every retained edge has a complete path, hence pruning all
        // unsupported values at once cannot invalidate a retained edge.
        return changed;
    }

    void clear(int layer, double[] array, PlanningBudget budget) {
        budget.charge(end[layer] - first[layer]);
        Arrays.fill(array, first[layer], end[layer], 0);
    }

    /** Process adjacent values up to the original one-convolution span.
     * A null adjoint selects the forward pass. Keep the input value order
     * and ascending sum order for the reverse dot products. */
    int advance(int k, int value, double[] probabilities,
                double[] prefix, double[] next, double[] adjoint, double[] message, PlanningBudget budget) {
        int span = Math.min(end[k] - first[k], end[k + 1] - first[k + 1]);
        int stop = Math.min(widths[ids[k]] + 1, value + prefix.length / span);
        long cost = 0;
        while (value < stop) {
            int v = value++;
            cost++;
            if ((domain[k] & (1 << v)) == 0) continue;
            int d = shift(k, v);
            if (sources == null) cost += accumulate(k, v, d, probabilities[v], prefix, next, adjoint, message);
            else cost += cached(k, v, d, probabilities[v], prefix, next, adjoint, message);
        }
        budget.charge(cost);
        return value;
    }

    private int cached(int k, int v, int d, double probability, double[] prefix, double[] next,
                       double[] adjoint, double[] message) {
        int slot = k * stride + v;
        int cost = 2;
        if (finish[slot] == 0) {
            long[] from = live[k], to = live[k + 1];
            start[slot] = used;
            for (int w = 0; w < words - (d >>> 6); w++) {
                int base = w << 6;
                for (long bits = from[w] & read(to, base + d); bits != 0; bits &= bits - 1)
                    sources[used++] = (short) (base + Long.numberOfTrailingZeros(bits));
            }
            finish[slot] = used;
            cost += words + used - start[slot];
        }
        int a = start[slot], b = finish[slot];
        if (adjoint == null) {
            for (int n = a; n < b; n++) {
                int s = Short.toUnsignedInt(sources[n]);
                next[s + d] += prefix[s] * probability;
            }
        } else {
            double sum = 0;
            for (int n = a; n < b; n++) {
                int s = Short.toUnsignedInt(sources[n]);
                sum += prefix[s] * adjoint[s + d];
                next[s] += probability * adjoint[s + d];
            }
            message[v] = sum;
        }
        return cost + (adjoint == null ? 1 : 2) * (b - a);
    }

    private long accumulate(int k, int v, int d, double probability, double[] prefix, double[] next,
                           double[] adjoint, double[] message) {
        long[] from = live[k], to = live[k + 1];
        int start = Math.max(first[k], first[k + 1] - d) >>> 6;
        int last = (Math.min(end[k], end[k + 1] - d) - 1) >> 6;
        long count = 0;
        double sum = 0;
        for (int w = start; w <= last; w++) {
            int base = w << 6;
            long bits = from[w] & read(to, base + d);
            count += Long.bitCount(bits);
            if (adjoint == null) {
                for (; bits != 0; bits &= bits - 1) {
                    int s = base + Long.numberOfTrailingZeros(bits);
                    next[s + d] += prefix[s] * probability;
                }
            } else {
                for (; bits != 0; bits &= bits - 1) {
                    int s = base + Long.numberOfTrailingZeros(bits);
                    sum += prefix[s] * adjoint[s + d];
                    next[s] += probability * adjoint[s + d];
                }
            }
        }
        if (adjoint != null) message[v] = sum;
        return 5 + Math.max(0, last - start + 1) + (adjoint == null ? count : 2 * count);
    }

    // Exact contribution of each variable to one resource balance.
    // The input row has checked nonnegative total span fitting in an int.
    // After zero terms have been removed, fixing the first column
    // of a pair forces the second. This also covers a unary residue.
    private static int forced(int[] ids, int[] a, int rhs, int[] mask, PlanningBudget budget) {
        int x = ids[0], left = 0;
        if (ids.length == 1) {
            budget.wordOperations(4, 1);
            long v = (long) rhs / a[0];
            if (rhs % a[0] != 0 || v < 0 || v >= Integer.SIZE || (mask[x] & (1 << v)) == 0) return -1;
            if (mask[x] == (1 << v)) return 0;
            mask[x] = 1 << v;
            return 1;
        }
        int y = ids[1], right = 0;
        budget.wordOperations(6 * Integer.bitCount(mask[x]), 2);
        for (int z = mask[x]; z != 0; z &= z - 1) {
            long rest = rhs - (long) a[0] * Integer.numberOfTrailingZeros(z);
            long v = rest / a[1];
            if (v >= 0 && v < Integer.SIZE && rest % a[1] == 0 && (mask[y] & (1 << v)) != 0) {
                left |= Integer.lowestOneBit(z);
                right |= 1 << v;
            }
        }
        if (left == 0) return -1;
        if (mask[x] == left && mask[y] == right) return 0;
        mask[x] = left;
        mask[y] = right;
        return 1;
    }

    // Paths use positions relative to the current minimum. A fixed term
    // contributes no width, and the shorter tail always fits the initial
    // owner's scratch. No mutable state is shared between two solvers.
    static int tight(int[] ids, int[] a, int rhs, int[] mask, long[][] layers, long[] scratch, PlanningBudget budget) {
        if (ids.length == 1 || ids.length == 2) return forced(ids, a, rhs, mask, budget);
        int terms = 0;
        long low = rhs;
        int span = 0, largest = 0;
        boolean robust = true;
        budget.wordOperations(5 * ids.length, 2 * ids.length);
        for (int k = 0; k < ids.length; k++) {
            int z = mask[ids[k]];
            if (z == 0) return -1;
            int l = Integer.numberOfTrailingZeros(z), h = 31 - Integer.numberOfLeadingZeros(z);
            low -= (long) a[k] * (a[k] > 0 ? l : h);
            if (l != h) {
                terms++;
                int weight = Math.abs(a[k]), block = weight * (h - l);
                // Removing any one previous term leaves at least
                // span-largest. If the next contiguous progression
                // bridges that interval, its sum has no holes either.
                if (robust && (weight > span - largest + 1 || Integer.bitCount(z) != h - l + 1)) robust = false;
                span += block;
                largest = Math.max(largest, block);
            }
        }
        if (low < 0 || low > span) return -1;
        int goal = (int) Math.min(low, span - low), sign = goal == low ? 1 : -1;
        if (robust && goal >= largest) return 0;
        if (goal < 64) return singleWord(ids, a, mask, layers, budget, goal, goal, sign);
        int upper = (goal >>> 6) + 1, depth = 0, prior = 0, length = 1;
        layers[0][0] = 1;
        for (int k = 0; k < ids.length && depth < terms - 1; k++) {
            int z = mask[ids[k]];
            if ((z & (z - 1)) == 0) continue;
            int t = a[k] * sign;
            int l = Integer.numberOfTrailingZeros(z), h = 31 - Integer.numberOfLeadingZeros(z);
            int origin = t > 0 ? l : h;
            prior += Math.abs(t) * (h - l);
            int used = (Math.min(goal, prior) >>> 6) + 1;
            long[] prev = layers[depth++], next = layers[depth];
            budget.charge(used + (long) Integer.bitCount(z) * length);
            System.arraycopy(prev, 0, next, 0, length);
            Arrays.fill(next, length, used, 0);
            for (int rest = z ^ (1 << origin); rest != 0; rest &= rest - 1) {
                int d = t * (Integer.numberOfTrailingZeros(rest) - origin);
                int word = d >>> 6, tail = d & 63;
                int end = Math.min(length, used - word);
                for (int j = 0; j < end; j++) next[j + word] |= prev[j] << tail;
                if (tail != 0)
                    for (int j = 0; j < Math.min(length, used - word - 1); j++)
                        next[j + word + 1] |= prev[j] >>> (64 - tail);
            }
            length = used;
        }
        long[] after = layers[terms];
        budget.wordOperations(0, upper);
        Arrays.fill(after, 0, upper, 0);
        after[upper - 1] = 1L << (goal & 63);
        int edits = 0;
        for (int k = ids.length - 1; k >= 0; k--) {
            int id = ids[k], z = mask[id];
            if ((z & (z - 1)) == 0) continue;
            int t = a[k] * sign;
            int l = Integer.numberOfTrailingZeros(z), h = 31 - Integer.numberOfLeadingZeros(z);
            int origin = t > 0 ? l : h;
            span -= Math.abs(t) * (h - l);
            length = (Math.min(goal, span) >>> 6) + 1;
            long[] before = layers[depth--];
            int supported = 0;
            budget.charge((long) (Integer.bitCount(z) + 2) * length);
            Arrays.fill(scratch, 0, length, 0);
            for (int rest = z; rest != 0; rest &= rest - 1) {
                int v = Integer.numberOfTrailingZeros(rest), d = t * (v - origin);
                int word = d >>> 6, tail = d & 63;
                long found = 0;
                for (int j = 0; j < length && j + word < upper; j++) {
                    long x = after[j + word] >>> tail;
                    if (tail != 0 && j + word + 1 < upper) x |= after[j + word + 1] << (64 - tail);
                    long live = x & before[j];
                    found |= live;
                    scratch[j] |= live;
                }
                if (found != 0) supported |= 1 << v;
            }
            if (supported == 0) return -1;
            if (z != supported) {
                edits = 1;
                mask[id] = supported;
            }
            System.arraycopy(scratch, 0, before, 0, length);
            after = before;
            upper = length;
        }
        return edits;
    }
}
