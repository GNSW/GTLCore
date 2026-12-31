// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Exact suffix table for repeated queries in one Boolean face. All assignments
 * are retained. Forced suffix values are query premises. The owning search
 * has bounded every row activity and bound by 2^60 before this point. */
final class CountPackingTail implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget budget;
    private final int[] rejected, rejectedPoint;
    private final int offset, size, dimensions, points;
    private final long[][] coefficients;
    private final CountPackingValues vectors;
    private final Axis axis;
    private final CountPackingPartition partition = new CountPackingPartition();
    private final long[] minimum, maximum, spread, common, possible, query, stricter;
    private final long[] suffixMinimum, positive, negative;
    private final int[] order, from, to, left, right, stack;
    private long memory, fixed, selected, assignment;
    private int cursor, phase, nodes = 1, pending;
    private boolean ready, complete, feasible;
    private CountPackingProjection projection;
    private boolean projectionAttempted, projected;
    private long queryWork;

    // Leaves use a linear filter on one block. Only wider suffixes
    // can prune an entire child through a precomputed subtree bound.
    private static final int LEAF = 8;

    // The point count itself must fit an array index. The full
    // row-major product is checked separately for non-scalar tables.
    static final int MAX_WIDTH = Integer.SIZE - 2;

    static int firstWidth() { return Integer.SIZE - Integer.numberOfLeadingZeros(LEAF); }
    private static int nodes(int points) { return 2 * ((points - 1) / LEAF + 1); }

    static CountPackingTail create(long[][] coefficients, int offset, PlanningBudget budget) {
        long allRows = CountPackingQuery.rowMask(coefficients.length);
        int size = coefficients[0].length - offset;
        if (offset < 0 || size < 1 || coefficients[0].length > Long.SIZE)
            throw new IllegalArgumentException("Packing tail width");
        if (size > MAX_WIDTH) return null;
        int points = 1 << size, nodes = nodes(points);
        var width = CountPackingValues.width(coefficients, offset, coefficients[0].length, budget);
        // Six long vectors per row, the optional axis and query state,
        // object/array headers and a stack for at most 30 binary levels.
        long bytes = 2048L + 64L * coefficients.length + 8L * size;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var axis = Axis.project(coefficients, offset, budget);
            if (axis == null && points > Integer.MAX_VALUE / coefficients.length) {
                budget.release(bytes);
                return null;
            }
            long table = axis == null ? points * (8L + width.bytes * coefficients.length) +
                    nodes * (44L + 8L * coefficients.length) : points * (4L + width.bytes);
            if (!budget.tryReserveSpare(table)) { budget.release(bytes); return null; }
            bytes += table;
            return new CountPackingTail(coefficients, offset, budget, bytes, width, allRows, axis);
        } catch (RuntimeException failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountPackingTail(long[][] coefficients, int offset, PlanningBudget budget, long memory,
                             CountPackingValues.Width width, long allRows, Axis axis) {
        this.coefficients = coefficients; this.offset = offset; this.budget = budget; this.memory = memory;
        size = coefficients[0].length - offset; dimensions = coefficients.length; points = 1 << size;
        this.axis = axis;
        vectors = new CountPackingValues(axis == null ? points * dimensions : points, width);
        order = new int[points];
        if (axis != null) {
            minimum = maximum = spread = common = possible = query = stricter =
                    suffixMinimum = positive = negative = null;
            from = to = left = right = stack = rejected = rejectedPoint = null;
            return;
        }
        int capacity = nodes(points);
        minimum = new long[capacity * dimensions];
        maximum = new long[dimensions]; spread = new long[dimensions]; query = new long[dimensions];
        suffixMinimum = new long[dimensions]; positive = new long[dimensions]; negative = new long[dimensions];
        common = new long[capacity]; possible = new long[capacity];
        stricter = new long[capacity]; stricter[0] = allRows;
        from = new int[capacity]; to = new int[capacity];
        rejectedPoint = new int[points];
        rejected = new int[capacity];
        left = new int[capacity]; right = new int[capacity]; stack = new int[64];
        // This complete Boolean box has an exact row spread without enumerating
        // its points. Relative spreads guide partitioning, never exclusions.
        for (int r = 0; r < dimensions; r++) {
            budget.operations(PlanningBudget.Operation.INTEGER, 64, 3 * size);
            for (int i = offset; i < offset + size; i++) {
                long value = coefficients[r][i], bit = 1L << (i - offset);
                spread[r] += Math.abs(value);
                suffixMinimum[r] += Math.min(0, value);
                if (value > 0) positive[r] |= bit;
                else if (value < 0) negative[r] |= bit;
            }
        }
    }

    long queryWork() { return queryWork; }
    int scalarWidth() { return axis == null ? -1 : axis.width; }

    static long estimatedBuild(int rows, int bits, boolean scalar) {
        // Each scalar merge costs 3 integer operations and 4 scans per
        // output (2.5 work). Fewer than twice as many outputs as points
        // are visited over all levels. General nodes also scan rows at
        // leaves and joins and partition the order at successive levels.
        return (1L << bits) * (scalar ? 5 : 4L * rows + 3L * bits);
    }

    /** One table point or one index node, with construction retained on yield. */
    boolean prepare() {
        if (ready) return true;
        budget.checkpoint();
        if (axis != null) return ready = axis.prepare(vectors, order, budget);
        if (phase == 0) {
            if (cursor == points) {
                phase = 1; from[0] = 0; to[0] = points; stack[pending++] = 0;
                return false;
            }
            int previous = cursor & (cursor - 1), variable = Integer.numberOfTrailingZeros(cursor);
            budget.operations(PlanningBudget.Operation.INTEGER, 64, dimensions);
            for (int r = 0; r < dimensions; r++)
                vectors.set(cursor * dimensions + r, cursor == 0 ? 0 :
                        vectors.get(previous * dimensions + r) + coefficients[r][offset + variable]);
            order[cursor] = cursor; cursor++;
            return false;
        }
        if (pending == 0) return ready = true;
        int node = stack[--pending];
        if (node >= 0) build(node);
        else join(~node);
        return false;
    }

    void begin(long undecided, long selected, long[] slacks) {
        if (!ready) throw new IllegalStateException("Unprepared suffix table");
        long mask = (1L << size) - 1;
        fixed = (~(undecided >>> offset)) & mask;
        this.selected = (selected >>> offset) & fixed;
        complete = feasible = false;
        if (axis != null) {
            cursor = axis.begin(vectors, order, slacks, fixed, this.selected, budget);
            return;
        }
        // slacks = b - fixed activity - minimum remaining activity. Restore
        // the full suffix RHS, including forced coordinates checked by masks.
        // Construction is complete, so its temporary maxima can hold this
        // query's correction masks. Batch the bounded accounting instead of
        // updating the shared work counter once or twice for every row.
        budget.operations(PlanningBudget.Operation.INTEGER, 64, 3 * dimensions);
        int correctionCount = 0;
        for (int r = 0; r < dimensions; r++) {
            maximum[r] = (this.selected & positive[r]) | (fixed & ~this.selected & negative[r]);
            correctionCount += Long.bitCount(maximum[r]);
        }
        if (correctionCount != 0)
            budget.operations(PlanningBudget.Operation.INTEGER, 64, 2 * correctionCount);
        for (int r = 0; r < dimensions; r++) {
            long bound = slacks[r] + suffixMinimum[r];
            // The full free suffix minimum is immutable. A fixed coordinate
            // needs a correction only when it takes its adverse endpoint:
            // positive coefficient at one, or negative coefficient at zero.
            for (long bits = maximum[r]; bits != 0; bits &= bits - 1)
                bound += Math.abs(coefficients[r][offset + Long.numberOfTrailingZeros(bits)]);
            query[r] = bound;
        }
        pending = 1; stack[0] = 0;
        projected = false;
        // Current-query acceleration, not cross-request cache preparation.
        // Pay for the projection only after the measured traversals
        // would have amortized its construction. Refusal preserves the
        // ordinary index and never changes query scope.
        long estimate = (long) points * (dimensions + size);
        if (!projectionAttempted && queryWork >= estimate) {
            projectionAttempted = true;
            for (int r = 0; r < dimensions; r++) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (positive[r] == 0 && negative[r] != 0) {
                    projection = CountPackingProjection.create(vectors, points, dimensions, r, budget);
                    break;
                }
            }
        }
    }

    /** Exact orthant query; a failed query only closes its caller's prefix. */
    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        if (axis != null) {
            if (cursor == points) return complete = true;
            budget.wordOperations(2, 2);
            int id = fixed == points - 1 ? (int) selected : order[cursor++];
            if (vectors.get(id) > axis.limit) return complete = true;
            if ((((long) id ^ selected) & fixed) != 0) return false;
            assignment = (long) id << offset;
            return feasible = complete = true;
        }
        if (!projected) {
            if (projection != null) {
                if (!projection.prepare()) return false;
                if (projection.rejects(query)) return complete = true;
            }
            projected = true;
        }
        long before = budget.threadTicks();
        try { return advance(); }
        finally { queryWork += charges.add(budget, before); }
    }

    private boolean advance() {
        if (pending == 0) return complete = true;
        int node = stack[--pending];
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        if ((common[node] & fixed & ~selected) != 0 || (selected & ~possible[node]) != 0) return false;
        // Recheck the last separating row against this query. The remembered
        // coordinate is an ordering hint, never a cached failure or bound.
        int first = rejected[node] == 0 ? dimensions - 1 : rejected[node] - 1;
        int rejection = CountPackingQuery.reject(minimum, node * dimensions, query, first, stricter[node], budget);
        if (rejection >= 0) { rejected[node] = rejection + 1; return false; }
        if (left[node] != 0) {
            stack[pending++] = right[node]; stack[pending++] = left[node];
            return false;
        }
        for (int p = from[node]; p < to[node]; p++) {
            int id = order[p];
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if ((((long) id ^ selected) & fixed) != 0) continue;
            int pointFirst = rejectedPoint[id] == 0 ? dimensions - 1 : rejectedPoint[id] - 1;
            int pointRejection = CountPackingQuery.reject(vectors, id * dimensions, query, pointFirst, budget);
            if (pointRejection >= 0) rejectedPoint[id] = pointRejection + 1;
            else { assignment = (long) id << offset; feasible = complete = true; return true; }
        }
        return false;
    }

    /** Proportional suffixes have one exact integer activity. Keep all
     * masks in sorted activity order, including equal sums: a later query
     * can distinguish them by fixing any subset of the coordinates. */
    private static final class Axis {
        private final long[] unit, scale;
        private int half = 1, plain = 1, shifted = 1, width;
        private long limit, minimum, maximum;

        private Axis(int size, int rows) {
            unit = new long[size];
            scale = new long[rows];
        }

        // Normalize the last nonzero column to primitive signed scale.
        // Every proportional integer column is an integral multiple of
        // this vector (Bezout). Test divisibility and the quotient, so
        // large coefficients never require a product in a long.
        static Axis project(long[][] rows, int from, PlanningBudget budget) {
            int n = rows[0].length;
            var axis = new Axis(n - from, rows.length);
            int pivot = -1;
            for (int j = n - 1; j >= 0; j--) {
                long multiple;
                if (pivot < 0) {
                    multiple = 0;
                    int divisions = 0;
                    for (int r = 0; r < rows.length; r++) {
                        long x = Math.abs(rows[r][j]);
                        if (x != 0) pivot = r;
                        while (x != 0) {
                            long next = multiple % x;
                            multiple = x; x = next; divisions++;
                        }
                    }
                    budget.wordOperations(divisions, rows.length);
                    if (pivot >= 0) {
                        budget.wordOperations(rows.length, rows.length);
                        for (int r = 0; r < rows.length; r++) axis.scale[r] = rows[r][j] / multiple;
                    }
                } else {
                    multiple = rows[pivot][j] / axis.scale[pivot];
                    for (int r = 0; r < rows.length; r++) {
                        long a = rows[r][j], c = axis.scale[r];
                        if (c == 0 ? a != 0 : a / c != multiple || a % c != 0) {
                            budget.wordOperations(2 * r + 3, 2 * r + 2);
                            return j < from ? axis : null;
                        }
                    }
                    budget.wordOperations(2 * rows.length + 1, 2 * rows.length);
                }
                if (j >= from) {
                    axis.unit[j - from] = multiple;
                    axis.minimum += Math.min(0, multiple);
                    axis.maximum += Math.max(0, multiple);
                }
                axis.width++;
            }
            return axis;
        }

        // Merge the sorted masks and a translated copy backwards in
        // place. The unconsumed sources occupy at most max(plain,shifted)
        // cells, so neither head is overwritten before it has been read.
        boolean prepare(CountPackingValues values, int[] order, PlanningBudget budget) {
            budget.wordOperations(3, 4);
            long delta = unit[Integer.numberOfTrailingZeros(half)];
            int at = plain + shifted - 1;
            int id = order[shifted - 1];
            long moved = values.get(id) + delta;
            if (plain != 0 && values.get(order[plain - 1]) > moved) {
                order[at] = order[--plain];
            } else {
                order[at] = id | half;
                values.set(id | half, moved);
                if (--shifted == 0) {
                    half <<= 1;
                    if (half == order.length) return true;
                    plain = shifted = half;
                }
            }
            return false;
        }

        int begin(CountPackingValues values, int[] order, long[] slacks,
                  long fixed, long selected, PlanningBudget budget) {
            // Undo the endpoint implied by each slack once for the
            // primitive activity. A negative scale reverses the interval.
            long min = minimum, max = maximum;
            int holes = Long.bitCount(fixed);
            budget.wordOperations(4 * holes, holes);
            for (long bits = fixed; bits != 0; bits &= bits - 1) {
                int j = Long.numberOfTrailingZeros(bits);
                long x = (selected & 1L << j) == 0 ? 0 : unit[j];
                min += x - Math.min(0, unit[j]);
                max += x - Math.max(0, unit[j]);
            }
            long lower = min;
            limit = max;
            budget.wordOperations(3 * scale.length, 2 * scale.length);
            for (int r = 0; r < scale.length; r++) {
                if (scale[r] > 0) limit = Math.min(limit, min + Math.floorDiv(slacks[r], scale[r]));
                else if (scale[r] < 0) lower = Math.max(lower, max - Math.floorDiv(-slacks[r], scale[r]));
                else if (slacks[r] < 0) return order.length;
            }
            if (lower > limit) return order.length;
            if (fixed == order.length - 1) return 0;
            int lo = 0, hi = order.length;
            int comparisons = 0;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                comparisons++;
                if (values.get(order[mid]) < lower) lo = mid + 1;
                else hi = mid;
            }
            budget.wordOperations(comparisons, 2 * comparisons);
            return lo;
        }
    }

    private void build(int node) {
        int begin = from[node], end = to[node], start = order[begin];
        if (end - begin > LEAF) {
            if (!partition.step(vectors, order, begin, end, spread, query, maximum, false, budget)) {
                stack[pending++] = node;
                return;
            }
            int middle = (begin + end) >>> 1;
            int a = nodes++, b = nodes++;
            left[node] = a; right[node] = b;
            from[a] = begin; to[a] = middle; from[b] = middle; to[b] = end;
            stack[pending++] = ~node; stack[pending++] = b; stack[pending++] = a;
            return;
        }
        budget.operations(PlanningBudget.Operation.SCAN, 0, 2 * dimensions);
        vectors.copy(start * dimensions, minimum, node * dimensions, dimensions);
        long all = start, any = start;
        for (int p = begin + 1; p < end; p++) {
            int id = order[p]; all &= id; any |= id;
            budget.operations(PlanningBudget.Operation.INTEGER, 64, dimensions + 2);
            for (int r = 0; r < dimensions; r++) {
                long value = vectors.get(id * dimensions + r);
                minimum[node * dimensions + r] = Math.min(minimum[node * dimensions + r], value);
            }
        }
        common[node] = all; possible[node] = any;
    }

    private void join(int node) {
        int a = left[node], b = right[node];
        CountPackingQuery.join(minimum, stricter, dimensions, node, a, b, budget);
        budget.operations(PlanningBudget.Operation.INTEGER, 64, 2);
        common[node] = common[a] & common[b]; possible[node] = possible[a] | possible[b];
    }

    boolean feasible() { return feasible; }
    long assignment() {
        if (!feasible) throw new IllegalStateException("No suffix witness");
        return assignment;
    }
    @Override public void close() {
        if (projection != null) projection.close();
        projection = null;
        budget.release(memory); memory = 0;
    }
}
