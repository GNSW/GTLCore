// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Retained sparse-exchange matching inside a proposed Boolean face.
 * Each half may change a bounded number of seed coordinates (three by default).
 * An optional flexible mask allows all choices of selected LP-fractional coordinates;
 * its paid radius shrinks to keep both halves within the existing four-change table size.
 * Exhausting that
 * restricted neighborhood is never a proof about the original count model.
 * A retained left table is queried by exact integer boxes, without allocating
 * a vector or traversing every left entry for each right-hand combination. */
final class CountPackingExchange implements AutoCloseable {
    private final PlanningBudget budget;
    private final int[] rejected, rejectedPoint;
    private final long[] slack, seedChange, query, prefix, leftLimit;
    private final long seed, transfer;
    private final int size, dimensions, split, points, leafSize, rightRadius;
    private final CountPackingValues vectors;
    private final long[] masks, minimum, maximum, spread, stricter;
    private final int[] order, from, to, left, right, building, querying;
    private final Subsets subsets;
    private final CountPackingPartition partition = new CountPackingPartition();
    private boolean measured;
    private int cursor, phase, nodes = 1, builds, queries;
    private long memory, assignment, rightMask;
    private boolean complete, feasible;
    CountPackingExchange(long[][] a, long[] b, long seed, PlanningBudget budget) {
        this(a, b, seed, budget, 3);
    }
    CountPackingExchange(long[][] a, long[] b, long seed, PlanningBudget budget, int radius) {
        this(a, b, seed, budget, radius, 0);
    }
    CountPackingExchange(long[][] a, long[] b, long seed, PlanningBudget budget, int radius, long flexible) {
        this(a, b, seed, budget, radius, flexible, -1);
    }
    /** A separate, explicitly bounded domain; the legacy symmetric radius is unchanged. */
    CountPackingExchange(long[][] a, long[] b, long seed, PlanningBudget budget, int radius, long flexible, int otherRadius) {
        this(a, b, seed, budget, radius, flexible, otherRadius, false);
    }

    CountPackingExchange(long[][] a, long[] b, long seed, PlanningBudget budget, int radius, long flexible,
                         int otherRadius, boolean allowTransfer) {
        if (radius < 1 || radius > 4) throw new IllegalArgumentException("Exchange radius");
        if (otherRadius != -1 && (otherRadius < 1 || otherRadius > 4)) throw new IllegalArgumentException("Right exchange radius");
        if (a.length == 0) throw new IllegalArgumentException("Empty exchange face");
        size = a[0].length;
        dimensions = b.length;
        // More rows make an internal box expensive relative to an exact
        // short-circuit point check. Coarsen only the complementary domain;
        // the original sparse trial keeps its existing query order.
        leafSize = flexible == 0 ? 8 : Math.max(8, Integer.highestOneBit(Math.max(1, dimensions - 1)) << 1);
        split = size / 2;
        if (size < 2 || size > 64 || dimensions < 1 || dimensions > 35 || a.length != dimensions)             throw new IllegalArgumentException("Exchange shape");
        if (size < 64 && (flexible >>> size) != 0) throw new IllegalArgumentException("Flexible coordinates outside face");
        this.budget = budget;
        this.seed = seed;
        int combinations = 1, chosen = 1;
        for (int k = 1; k <= Math.min(radius, split); k++) { chosen = chosen * (split - k + 1) / k; combinations += chosen; }
        if (flexible != 0) {
            int cap = otherRadius < 0 ? combinations(Math.max(split, size - split), 4, 0, budget) : 65536;
            int leftFree = Long.bitCount(flexible & ((1L << split) - 1));
            int rightFree = Long.bitCount(flexible >>> split);
            while (otherRadius < 0 && radius > 0 && (combinations(split, radius, leftFree, budget) > cap ||
                    combinations(size - split, radius, rightFree, budget) > cap)) radius--;
            combinations = combinations(split, radius, leftFree, budget);
            if (combinations > cap || combinations(size - split, otherRadius < 0 ? radius : otherRadius, rightFree, budget) > cap)
                throw new IllegalArgumentException("Unbounded flexible exchange");
        }
        rightRadius = otherRadius < 0 ? radius : otherRadius;
        // Keep every 2+2 pair. Also index a second copy of each 0/1-paid
        // left subset with the cheapest paid right bit flipped. Pairing it
        // with two disjoint right flips reaches a 1+3 exchange without
        // enumerating triples or enlarging the streamed half.
        long movable = ~flexible & (-1L << split) & (-1L >>> (64 - size));
        int extra = 0;
        if (allowTransfer && radius == 2 && rightRadius == 2 && flexible != 0 && movable != 0) {
            int leftFree = Long.bitCount(flexible & ((1L << split) - 1));
            int copies = combinations(split, 1, leftFree, budget);
            if (copies <= 65536 - combinations) extra = copies;
        }
        var baseWidth = CountPackingValues.width(a, 0, split, budget);
        var width = extra == 0 || baseWidth == CountPackingValues.Width.LONG ? baseWidth :
                CountPackingValues.width(a, 0, Long.numberOfTrailingZeros(movable) + 1, budget);
        long bytes = workspace(combinations + extra, width);
        boolean reserved = budget.tryReserve(bytes);
        if (extra != 0 && !reserved) {
            extra = 0;
            width = baseWidth;
            bytes = workspace(combinations, width);
            reserved = budget.tryReserve(bytes);
        }
        transfer = extra == 0 ? 0 : Long.lowestOneBit(movable);
        points = combinations + extra;
        int capacity = capacity(points);
        if (!reserved) {
            complete = true;
            vectors = null;
            slack = seedChange = query = prefix = leftLimit = masks = minimum = maximum = spread = stricter = null;
            order = from = to = left = right = building = querying = rejected = rejectedPoint = null;
            subsets = null;
            return;
        }

        memory = bytes;
        try {
            slack = b.clone();
            leftLimit = flexible == 0 ? null : new long[dimensions];
            query = new long[dimensions];
            prefix = new long[(flexible == 0 ? Math.max(radius, rightRadius) + 1 : size + 1) * dimensions];
            seedChange = new long[dimensions * size];
            for (int r = 0; r < dimensions; r++) {
                long magnitude = Math.abs(b[r]);
                if (a[r].length != size || b[r] <=  - (1L << 60) || b[r] >= 1L << 60) throw new IllegalArgumentException("Exchange row range");
                for (int i = 0; i < size; i++) {
                    budget.check();
                    long v = a[r][i];
                    if (v <=  - (1L << 60) || v >= 1L << 60 || Math.abs(v) >= (1L << 60) - magnitude) throw new IllegalArgumentException("Exchange activity range");
                    magnitude += Math.abs(v);
                    boolean selected = (seed & (1L << i)) != 0;
                    if (selected)slack[r] -= v;
                    seedChange[r * size + i] = selected ?  - v : v;
                }

            }

            // Necessary one-sided bounds, calculated over the actual proposed
            // opposite domain: every improving flexible flip plus at most its radius
            // improving ordinary flips. A rejected left point cannot have a mate.
            // These bounds close only this neighborhood; they are never shared cuts.
            if (leftLimit != null) for (int r = 0; r < dimensions; r++) {
                var best = new long[rightRadius];
                for (int i = split; i < size; i++) {
                    long change = seedChange[r * size + i];
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    if ((flexible & (1L << i)) != 0) {
                        budget.operation(PlanningBudget.Operation.INTEGER, 64);
                        leftLimit[r] += Math.min(0, change);
                        continue;
                    }
                    budget.operations(PlanningBudget.Operation.SCAN, 0, rightRadius);
                    for (int k = 0; k < rightRadius; k++) if (change < best[k]) {
                        long old = best[k]; best[k] = change; change = old;
                    }
                }
                leftLimit[r] = slack[r] - leftLimit[r];
                budget.operations(PlanningBudget.Operation.INTEGER, 64, rightRadius + 1);
                for (long value : best) leftLimit[r] -= value;
            }
            vectors = new CountPackingValues(points * dimensions, width);
            masks = new long[points];
            order = new int[points];
            minimum = new long[capacity * dimensions];
            maximum = new long[dimensions];
            spread = new long[dimensions];
            stricter = new long[capacity];
            stricter[0] = (1L << dimensions) - 1;
            from = new int[capacity];
            to = new int[capacity];
            left = new int[capacity];
            right = new int[capacity];
            rejectedPoint = new int[points];
            rejected = new int[capacity];
            building = new int[64];
            querying = new int[64];
            subsets = new Subsets(0, split, Math.max(radius, rightRadius), flexible, budget);
            subsets.radius = radius;
        }
 catch (RuntimeException failure) {
            close();
            throw failure;
        }

    }
    private int capacity(int count) {
        // Median splits need a power-of-two leaf bound, including partial leaves.
        int leaves = 1;
        while (leaves * leafSize < count) leaves <<= 1;
        return 2 * leaves;
    }

    private long workspace(int count, CountPackingValues.Width width) {
        return 8192L + count * (16L + width.bytes * dimensions) +
                capacity(count) * (28L + 8L * dimensions) + 32L * size * dimensions;
    }

    private void add(long mask, long[] values, int offset) {
        if (leftLimit != null && CountPackingQuery.reject(values, offset, leftLimit, dimensions - 1, budget) >= 0) return;
        masks[cursor] = mask;
        order[cursor] = cursor;
        budget.operations(PlanningBudget.Operation.SCAN, 0, dimensions);
        vectors.put(values, offset, cursor * dimensions, dimensions);
        cursor++;
    }

    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        if (phase == 0) {
            long mask = subsets.next();
            if (mask == -1L) {
                if (cursor == 0) { complete = true; return true; }
                phase = 1;
                from[0] = 0;
                to[0] = cursor;
                building[builds++] = 0;
                return false;
            }

            updatePrefix();
            int offset = subsets.count * dimensions;
            if (transfer != 0 && subsets.costs[subsets.count] < 2) {
                int bit = Long.numberOfTrailingZeros(transfer);
                budget.operations(PlanningBudget.Operation.INTEGER, 64, dimensions);
                for (int r = 0; r < dimensions; r++)
                    query[r] = prefix[offset + r] + seedChange[r * size + bit];
                // The ordinary right envelope still bounds its disjoint subset.
                add(mask | transfer, query, 0);
            }
            add(mask, prefix, offset);
            return false;
        }

        if (phase == 1) {
            if (builds == 0) {
                phase = 2;
                subsets.radius = rightRadius;
                subsets.reset(split, size);
                return false;
            }

            int node = building[--builds];
            // Queries start only after every exact child bound has been joined.
            if (node >= 0) build(node);
            else join(~node);
            return false;
        }

        if (queries == 0) {
            rightMask = subsets.next();
            if (rightMask == -1L) {
                complete = true;
                return true;
            }

            updatePrefix();
            budget.operations(PlanningBudget.Operation.INTEGER, 64, dimensions);
            for (int r = 0; r < dimensions; r++) query[r] = slack[r] - prefix[subsets.count * dimensions + r];

            querying[queries++] = 0;
        }

        int node = querying[--queries];
        // Recheck the last separating row against this query. The remembered
        // coordinate is an ordering hint, never a cached failure or bound.
        int first = rejected[node] == 0 ? dimensions - 1 : rejected[node] - 1;
        int rejection = CountPackingQuery.reject(minimum, node * dimensions, query, first, stricter[node], budget);
        if (rejection >= 0) { rejected[node] = rejection + 1; return false; }

        if (left[node] != 0) {
            querying[queries++] = right[node];
            querying[queries++] = left[node];
            return false;
        }

        for (int p = from[node]; p < to[node]; p++) {
            int id = order[p];
            int pointFirst = rejectedPoint[id] == 0 ? dimensions - 1 : rejectedPoint[id] - 1;
            int pointRejection = CountPackingQuery.reject(vectors, id * dimensions, query, pointFirst, budget);
            if (pointRejection >= 0) rejectedPoint[id] = pointRejection + 1;
            else {
                // The transferred coordinate has a single physical owner.
                // A duplicated flip would pass the sums but cancel under XOR.
                if (transfer != 0) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    if ((masks[id] & rightMask) != 0) continue;
                }
                assignment = seed ^ masks[id] ^ rightMask;
                feasible = complete = true;
                return true;
            }
        }

        return false;
    }

    /** Adjacent lexicographic combinations retain every unchanged prefix sum. */
    private void updatePrefix() {
        for (int d = subsets.changed; d < subsets.count; d++) {
            budget.operations(PlanningBudget.Operation.INTEGER, 64, dimensions);
            int id = subsets.chosen[d];
            for (int r = 0; r < dimensions; r++)
                prefix[(d + 1) * dimensions + r] = prefix[d * dimensions + r] + seedChange[r * size + id];
        }
    }

    // Width over the unfiltered domain. Free flips are independent; in
    // each direction the best paid flips are the radius largest gains.
    // A transferred flip can accompany just one paid left flip. Filtering
    // may shrink these widths, so only the layout can consult this scale.
    private void measure() {
        long[] up = new long[subsets.radius], down = new long[subsets.radius];
        for (int r = 0; r < dimensions; r++) {
            long span = 0;
            budget.operations(PlanningBudget.Operation.SCAN, 0, 2 * subsets.radius + split);
            budget.operations(PlanningBudget.Operation.INTEGER, 64, split * (subsets.radius + 1) + 2 * subsets.radius);
            java.util.Arrays.fill(up, 0);
            java.util.Arrays.fill(down, 0);
            for (int i = 0; i < split; i++) {
                long value = seedChange[r * size + i];
                if ((subsets.flexible & (1L << i)) != 0) span += Math.abs(value);
                else keep(value > 0 ? up : down, Math.abs(value));
            }
            if (transfer != 0) {
                budget.operations(PlanningBudget.Operation.INTEGER, 64, 3);
                long value = seedChange[r * size + Long.numberOfTrailingZeros(transfer)];
                keep(value > 0 ? up : down, Math.abs(value));
            }
            for (int i = 0; i < subsets.radius; i++) span += up[i] + down[i];
            spread[r] = span;
        }
    }

    private static void keep(long[] best, long gain) {
        for (int i = 0; i < best.length; i++) if (gain > best[i]) {
            long old = best[i];
            best[i] = gain;
            gain = old;
        }
    }

    private void build(int node) {
        int begin = from[node], end = to[node], first = order[begin] * dimensions;
        if (node == 0 && end - begin > leafSize && !measured) {
            measure();
            measured = true;
        }
        if (end - begin > leafSize) {
            if (!partition.step(vectors, order, begin, end, spread, query, maximum, node == 0, budget)) {
                building[builds++] = node;
                return;
            }
            int middle = (begin + end) >>> 1;
            int a = nodes++, b = nodes++;
            left[node] = a; right[node] = b;
            from[a] = begin; to[a] = middle; from[b] = middle; to[b] = end;
            building[builds++] = ~node; building[builds++] = b; building[builds++] = a;
            return;
        }
        budget.operations(PlanningBudget.Operation.SCAN, 0, dimensions);
        vectors.copy(first, minimum, node * dimensions, dimensions);
        for (int p = begin + 1; p < end; p++) {
            int id = order[p] * dimensions;
            budget.operations(PlanningBudget.Operation.INTEGER, 64, dimensions);
            for (int r = 0; r < dimensions; r++) minimum[node * dimensions + r] = Math.min(minimum[node * dimensions + r], vectors.get(id + r));
        }
    }

    private void join(int node) {
        CountPackingQuery.join(minimum, stricter, dimensions, node, left[node], right[node], budget);
    }

    boolean feasible() {
        return feasible;
    }

    long assignment() {
        if (!feasible) throw new IllegalStateException("No exchange witness");
        return assignment;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }

    /** Exact number of assignments with free binary choices and a paid flip cap.
     * Saturation is an admission refusal, never a truncated enumeration. */
    static int combinations(int size, int radius, int free, PlanningBudget budget) {
        if (size < 0 || size > 32 || radius < 0 || radius > 4 || free < 0 || free > size)
            throw new IllegalArgumentException("Exchange combination shape");
        budget.operations(PlanningBudget.Operation.INTEGER, 64, 1 + Math.min(radius, size - free));
        long count = 1, term = 1;
        for (int i = 1; i <= Math.min(radius, size - free); i++) {
            term = term * (size - free - i + 1) / i; count += term;
        }
        long result = count << free;
        return (int) Math.min(Integer.MAX_VALUE, result);
    }
    static final class Subsets {
        int start, end, count, changed;
        final int[] chosen;
        boolean first = true, done;
        final long flexible;
        int radius;
        final int[] costs;
        private final boolean ranked;
        final PlanningBudget budget;
        Subsets(int start, int end, int radius, long flexible, PlanningBudget budget) {
            this(start, end, radius, flexible, budget, false);
        }

        Subsets(int start, int end, int radius, long flexible, PlanningBudget budget, boolean ranked) {
            this.ranked = ranked;
            this.flexible = flexible; this.radius = radius; this.budget = budget;
            chosen = new int[flexible == 0 ? radius : 32]; costs = new int[33];
            reset(start, end);
        }

        void reset(int start, int end) {
            this.start = start;
            this.end = end;
            // The indexed half is completed before probing. On the
            // streamed half keep half the free prefix as outer branches.
            // Inside each branch visit suffix sets by increasing largest
            // changed rank, so increasing the radius need not push every
            // low-rank combination behind newly admitted expensive flips.
            reverse = ranked && start > 0
                    ? start + Long.numberOfTrailingZeros(~(flexible >>> start)) / 2 : end;
            count = 0;
            changed = 0;
            previous = 0;
            skip = false;
            first = true;
            done = false;
        }

        private int reverse;
        private long previous;
        private boolean skip;

        void skipChildren() { skip = true; }

        private long nextFlexible() {
            // Siblings always advance in increasing rank. A suffix child
            // takes a smaller rank than its parent, never the same bit.
            // Popping still invalidates exactly the changed prefix.
            changed = count;
            int parent = count == 0 ? start - 1 : chosen[count - 1];
            int next = skip ? end : parent < reverse ? parent + 1 : reverse;
            int scans = 0;
            skip = false;
            for (;;) {
                int limit = count > 0 && chosen[count - 1] >= reverse ? chosen[count - 1] : end;
                while (next < limit) {
                    scans++;
                    int cost = ranked ? next - start + 1 : 1;
                    if (ranked) scans++;
                    if (costs[count] + cost > radius) {
                        // No ordinary flips remain. Jump directly to the next free bit.
                        next = Long.numberOfTrailingZeros(flexible & (-1L << next));
                        scans += 2;
                        if (next >= limit) break;
                    }
                    long bit = 1L << next;
                    if ((flexible & bit) != 0) cost = 0;
                    chosen[count] = next; costs[count + 1] = costs[count] + cost; count++;
                    previous |= bit;
                    budget.operations(PlanningBudget.Operation.SCAN, 0, scans + 3);
                    return previous;
                }
                if (count == 0) { done = true; budget.operations(PlanningBudget.Operation.SCAN, 0, scans); return -1L; }
                changed = --count;
                previous &= ~(1L << chosen[count]);
                next = chosen[count] + 1;
                scans++;
            }
        }
        long next() {
            if (done) return -1L;
            if (first) {
                first = false;
                return 0;
            }

            if (flexible != 0) return nextFlexible();
            int i = count - 1;
            while (i >= 0 && chosen[i] == end - count + i) i--;
            if (i < 0) {
                if (++count > Math.min(radius, end - start)) {
                    done = true;
                    return -1L;
                }

                changed = 0;
                for (i = 0; i < count; i++) chosen[i] = start + i;
            } else {
                changed = i;
                chosen[i]++;
                for (int j = i + 1; j < count; j++) chosen[j] = chosen[j - 1] + 1;
            }

            long mask = 0;
            for (int j = 0; j < count; j++) mask |= 1L << chosen[j];
            return mask;
        }

    }
}
