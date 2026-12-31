// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Retained median partition for both packing indexes. No point is removed:
 * the sample guides layout only. The query bounds come from complete leaves. */
final class CountPackingPartition {
    private int low, high, i, j, axis, pivot;
    private boolean active, backward;

    boolean step(CountPackingValues vectors, int[] order, int begin, int end,
            long[] spread, long[] min, long[] max, boolean measured, PlanningBudget budget) {
        int dimensions = spread.length;
        if (!active) {
            if (!measured) {
                int start = order[begin] * dimensions;
                budget.operations(PlanningBudget.Operation.SCAN, 0, 2 * dimensions);
                vectors.copy(start, min, 0, dimensions);
                vectors.copy(start, max, 0, dimensions);
                for (int sample = 1; sample < 8; sample++) {
                    int id = order[begin + (int) ((long) sample * (end - begin - 1) / 7)] * dimensions;
                    budget.operations(PlanningBudget.Operation.INTEGER, 64, 2 * dimensions);
                    for (int r = 0; r < dimensions; r++) {
                        long value = vectors.get(id + r);
                        min[r] = Math.min(min[r], value);
                        max[r] = Math.max(max[r], value);
                    }
                }
            }
            double widest = -1;
            for (int r = 0; r < dimensions; r++) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                double width = (double) (measured ? spread[r] : max[r] - min[r]) / Math.max(1, spread[r]);
                if (width > widest) { widest = width; axis = r; }
            }
            active = true;
            low = begin;
            high = end - 1;
            restart(order);
        }
        int middle = (begin + end) >>> 1;
        // Retain the direction too: even one pivot scan can span the table.
        for (int remaining = 1024; remaining > 0; remaining--) {
            int point = order[backward ? j : i];
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int comparison = Long.compare(vectors.get(point * dimensions + axis), vectors.get(pivot * dimensions + axis));
            if (comparison == 0) comparison = Integer.compare(point, pivot);
            if (!backward) {
                if (comparison < 0) i++;
                else backward = true;
                continue;
            }
            if (comparison > 0) { j--; continue; }
            backward = false;
            if (i <= j) {
                order[j--] = order[i];
                order[i++] = point;
            }
            if (i <= j) continue;
            if (middle <= j) high = j;
            else if (middle >= i) low = i;
            else { active = false; return true; }
            if (low >= high) { active = false; return true; }
            restart(order);
        }
        return false;
    }

    private void restart(int[] order) {
        i = low;
        j = high;
        pivot = order[(i + j) >>> 1];
    }
}
