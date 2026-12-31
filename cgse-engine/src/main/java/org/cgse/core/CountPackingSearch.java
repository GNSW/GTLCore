// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/** Exact Boolean search inside one proposed packing core. The owner reserves
 * its bounded workspace; a closed core says nothing about the outside fixings. */
final class CountPackingSearch implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final long[][] coefficients, thresholds, thresholdMasks, slacks, suffixMaximum;
    private final long[] undecided, selected, positive, negative;
    private final int[] choices;
    private int[] shifts;
    private int[][] buckets;
    private long indexMemory;
    private final boolean[] prepared;
    private final PlanningBudget budget;
    private final int size;
    private final long seed;
    private long pendingRows, forcedValues;
    private int depth;
    private boolean complete, feasible;
    private CountPackingTail tail;
    private long tailWork, refusedAt = -1;
    private final int indexable;
    private int tailWidth, desired, refusedWidth, scalar;
    private boolean tailActive, tailQuery;
    private CountPackingConflicts conflicts;
    private long[] conflictForces;

    void reuse(CountCdcl source) {
        if (complete || conflicts != null) return;
        conflicts = CountPackingConflicts.create(source, size, depth, seed, undecided, selected, choices, budget);
        if (conflicts != null) conflictForces = new long[2];
    }

    /** Takes ownership of coefficients. All row activities must fit below 2^60. */
    CountPackingSearch(long[][] coefficients, long[] bounds, long seed, PlanningBudget budget) {
        if (coefficients.length != bounds.length)
            throw new IllegalArgumentException("Packing row count");
        pendingRows = CountPackingQuery.rowMask(bounds.length);
        size = coefficients[0].length;
        if (size < 1 || size > 64) throw new IllegalArgumentException("Packing core width");
        this.coefficients = coefficients;
        indexable = Math.min(size - 1, CountPackingTail.MAX_WIDTH);
        desired = CountPackingTail.firstWidth() - 1;
        this.seed = seed;
        this.budget = budget;
        slacks = new long[size + 1][bounds.length];
        suffixMaximum = new long[bounds.length][size + 1];
        undecided = new long[size + 1];
        selected = new long[size + 1];
        choices = new int[size + 1];
        prepared = new boolean[size + 1];
        undecided[0] = size == 64 ? -1L : (1L << size) - 1;
        thresholds = new long[bounds.length][size];
        thresholdMasks = new long[bounds.length][size + 1];
        positive = new long[bounds.length];
        negative = new long[bounds.length];
        for (int r = 0; r < bounds.length; r++) {
            if (coefficients[r].length != size || bounds[r] <= -(1L << 60) || bounds[r] >= 1L << 60)
                throw new IllegalArgumentException("Packing row range");
            long magnitude = Math.abs(bounds[r]);
            slacks[0][r] = bounds[r];
            var sorted = new Integer[size];
            for (int i = 0; i < size; i++) {
                budget.check();
                long a = coefficients[r][i];
                if (a <= -(1L << 60) || a >= 1L << 60 || Math.abs(a) >= (1L << 60) - magnitude)
                    throw new IllegalArgumentException("Packing activity range");
                magnitude += Math.abs(a);
                slacks[0][r] -= Math.min(0, a);
                sorted[i] = i;
            }
            // Decisions consume a prefix of the core's compiled order. Forced
            // holes only make this maximum conservative, never too small.
            budget.operations(PlanningBudget.Operation.INTEGER, 64, size);
            for (int i = size - 1; i >= 0; i--)
                suffixMaximum[r][i] = Math.max(suffixMaximum[r][i + 1], Math.abs(coefficients[r][i]));
            final int row = r;
            Arrays.sort(sorted, (a, b) -> {
                budget.check();
                return Long.compare(Math.abs(coefficients[row][a]), Math.abs(coefficients[row][b]));
            });
            for (int i = size - 1; i >= 0; i--) {
                budget.check();
                int variable = sorted[i];
                thresholds[r][i] = Math.abs(coefficients[r][variable]);
                thresholdMasks[r][i] = thresholdMasks[r][i + 1] | (1L << variable);
                if (coefficients[r][variable] > 0) positive[r] |= 1L << variable;
                else if (coefficients[r][variable] < 0) negative[r] |= 1L << variable;
            }
        }
        buildIndex();
    }

    /** Bound the exact threshold search by its integer interval. The optional
     * table owns its reservation; declining it preserves the original search. */
    private void buildIndex() {
        long bytes = 64L + 576L * positive.length;
        if (!budget.tryReserveSpare(bytes)) return;
        try {
            shifts = new int[positive.length];
            buckets = new int[positive.length][];
            for (int r = 0; r < positive.length; r++) {
                int shift = shifts[r] = Math.max(0, 64 - Long.numberOfLeadingZeros(thresholds[r][size - 1]) - 7);
                int count = (int) (thresholds[r][size - 1] >>> shift) + 1;
                var starts = buckets[r] = new int[count + 1];
                int at = 0;
                // At most 129 interval boundaries and 64 thresholds. Charge
                // this bounded pass once before filling the retained table.
                budget.operations(PlanningBudget.Operation.SCAN, 0, count + 1 + size);
                for (int b = 0; b <= count; b++) {
                    long limit = (long) b << shift;
                    while (at < size && thresholds[r][at] < limit) at++;
                    starts[b] = at;
                }
            }
            indexMemory = bytes;
        } catch (RuntimeException failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    /** One retained node. Parent activities remain intact while its child propagates. */
    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        // General box queries already measure useful visits separately.
        // Exclude index construction from both growth signals.
        boolean sample = depth > 0 && tailWidth < indexable && (!tailActive || tailQuery && tailWidth <= scalar) &&
                Long.numberOfTrailingZeros(undecided[depth]) >= size - indexable;
        long before = sample ? budget.threadTicks() : 0;
        try { return advance(); }
        finally { if (sample) tailWork += charges.add(budget, before); }
    }

    private boolean advance() {
        if (depth < 0) { complete = true; return true; }
        if (tailActive) {
            if (!tail.prepare()) return false;
            if (!tailQuery) {
                tail.begin(undecided[depth], selected[depth], slacks[depth]);
                tailQuery = true;
            }
            if (!tail.step()) return false;
            tailActive = tailQuery = false;
            if (tail.feasible()) {
                long prefix = (1L << (size - tailWidth)) - 1;
                selected[depth] = (selected[depth] & prefix) | tail.assignment();
                feasible = complete = true;
                return true;
            }
            depth--;
            return false;
        }
        if (!prepared[depth]) {
            if (!propagate()) { depth--; return false; }
            prepared[depth] = true;
            if (undecided[depth] == 0) {
                feasible = complete = true;
                return true;
            }
            int width = size - Long.numberOfTrailingZeros(undecided[depth]);
            if (width <= indexable && width > tailWidth) consider(width);
            if (width <= tailWidth) { tailActive = true; return false; }
        }
        if (choices[depth] == 2) { depth--; return false; }
        int variable = Long.numberOfTrailingZeros(undecided[depth]);
        long bit = 1L << variable;
        boolean value = choices[depth]++ == 0 ? (seed & bit) != 0 : (seed & bit) == 0;
        pendingRows = 0;
        budget.operations(PlanningBudget.Operation.INTEGER, 64, positive.length);
        for (int r = 0; r < positive.length; r++) {
            long a = coefficients[r][variable];
            long loss = value ? Math.max(0, a) : Math.max(0, -a);
            slacks[depth + 1][r] = slacks[depth][r] - loss;
            if (loss != 0) pendingRows |= 1L << r;
        }
        if (conflicts != null) conflicts.branch(depth, variable, value);
        undecided[depth + 1] = undecided[depth] & ~bit;
        selected[depth + 1] = selected[depth] | (value ? bit : 0);
        depth++;
        choices[depth] = 0;
        prepared[depth] = false;
        return false;
    }

    // Pay for a table only after comparable work in already visited
    // suffixes. Point generation and joins scan all rows. Median splits
    // instead scan the point order once per depth. Extending one bit
    // doubles the cells, so past rebuilds form a geometric series.
    private void consider(int width) {
        long measured = tailWork + (tail == null ? 0 : tail.queryWork());
        while (desired < indexable && measured >=
                CountPackingTail.estimatedBuild(positive.length, desired + 1, desired < scalar)) desired++;
        int widthMin = Math.max(width, Math.max(CountPackingTail.firstWidth(), tailWidth + 1));
        if (desired < widthMin) return;
        int largest = budget.availableBytes() > refusedAt ? desired : Math.min(desired, refusedWidth - 1);
        if (largest < widthMin) return;
        for (int w = largest; w >= widthMin; w--) {
            var next = CountPackingTail.create(coefficients, size - w, budget);
            if (next == null) continue;
            if (tail != null) tail.close();
            tailWork = measured;
            tail = next;
            if (scalar == 0) scalar = next.scalarWidth();
            tailWidth = w;
            return;
        }
        refusedAt = budget.availableBytes();
        refusedWidth = widthMin;
    }

    private boolean propagate() {
        for (;;) {
            long forceZero = 0, forceOne = 0;
            while (pendingRows != 0) {
                int r = Long.numberOfTrailingZeros(pendingRows);
                pendingRows &= pendingRows - 1;
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                long slack = slacks[depth][r];
                if (slack < 0) return false;
                if (slack >= suffixMaximum[r][Math.min(size, Long.numberOfTrailingZeros(undecided[depth]))]) continue;
                int low = 0, high = size, scans = 0;
                if (buckets != null) {
                    int bucket = (int) (slack >>> shifts[r]);
                    high = buckets[r][bucket + 1];
                    // Unit-width intervals already identify the exact upper
                    // bound, including coefficients equal to the current slack.
                    low = shifts[r] == 0 ? high : buckets[r][bucket];
                    scans = shifts[r] == 0 ? 1 : 2;
                }
                while (low < high) {
                    scans++;
                    int mid = (low + high) >>> 1;
                    if (thresholds[r][mid] <= slack) low = mid + 1;
                    else high = mid;
                }
                budget.operations(PlanningBudget.Operation.SCAN, 0, scans);
                // All coefficients strictly larger than this row's slack
                // force their favorable value. Already assigned bits are gone.
                long forced = thresholdMasks[r][low] & undecided[depth];
                forceZero |= forced & positive[r];
                forceOne |= forced & negative[r];
                if ((forceZero & forceOne) != 0) return false;
            }
            if (conflicts != null) {
                conflictForces[0] = forceZero; conflictForces[1] = forceOne;
                if (!conflicts.propagate(depth, undecided[depth], conflictForces)) return false;
                forceZero = conflictForces[0]; forceOne = conflictForces[1];
            }
            long forced = forceZero | forceOne;
            if (forced == 0) return true;
            forcedValues += Long.bitCount(forced);
            budget.operations(PlanningBudget.Operation.SCAN, 0, positive.length);
            for (int r = 0; r < positive.length; r++) {
                long adverse = (forceOne & positive[r]) | (forceZero & negative[r]);
                if (adverse != 0) pendingRows |= 1L << r;
                if (adverse != 0) budget.operations(PlanningBudget.Operation.INTEGER, 64, Long.bitCount(adverse));
                while (adverse != 0) {
                    int variable = Long.numberOfTrailingZeros(adverse);
                    adverse &= adverse - 1;
                    slacks[depth][r] -= Math.abs(coefficients[r][variable]);
                }
            }
            if (conflicts != null) conflicts.assign(depth, forceZero, forceOne);
            selected[depth] |= forceOne;
            undecided[depth] &= ~forced;
        }
    }

    boolean feasible() { return feasible; }
    long assignment() {
        if (!feasible) throw new IllegalStateException("No packing witness");
        return selected[depth];
    }
    long forcedValues() { return forcedValues; }
    @Override public void close() {
        if (conflicts != null) conflicts.close();
        conflicts = null; conflictForces = null;
        if (tail != null) tail.close();
        tail = null;
        buckets = null; shifts = null;
        budget.release(indexMemory); indexMemory = 0;
    }
}
