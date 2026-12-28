// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import static java.lang.Math.*;

// A common range of recipe workloads is a private guess. For a row a*x<=b
// and p<=x<=q, A*p-B*q<=b where A and B are its total positive and
// negative magnitudes. Exact rows also give B*p-A*q<=-b. Each projected
// constraint raises the required q for one or more possible lower p.
final class CountBatchBand {
    private final int[] width, offset;
    private final int n;
    private final PlanningBudget budget;
    private final int[] needed = new int[Integer.SIZE];
    private int last = Integer.SIZE - 1, ceiling, bottom, top;

    CountBatchBand(int[] width, PlanningBudget budget) {
        this.width = width;
        this.budget = budget;
        n = width.length;
        offset = new int[n];
    }

    // The translated lower endpoints can be far apart. The least
    // upper endpoint relative to the minimum origin is at most 31.
    // The greatest endpoint is within 31 of the largest lower as well.

    boolean align(BigInteger[] lo) {
        budget.wordOperations(6 * n, 2 * n);
        int first = 0;
        while (first < n && width[first] == 0) first++;
        if (first == n) return false;
        BigInteger origin = lo[first];
        for (int j = first + 1; j < n; j++)
            if (width[j] != 0) {
                int bits = max(lo[j].bitLength(), origin.bitLength());
                if (bits > Long.SIZE) budget.operation(PlanningBudget.Operation.INTEGER, bits);
                origin = origin.min(lo[j]);
            }
        int floor = 0;
        for (int j = first; j < n; j++)
            if (width[j] != 0) {
                int bits = max(lo[j].bitLength(), origin.bitLength());
                if (bits > Long.SIZE) budget.operations(PlanningBudget.Operation.INTEGER, bits, 2);
                BigInteger distance = lo[j].subtract(origin);
                // Reserve room for the endpoint and the "past end" mark.
                if (distance.bitLength() >= Integer.SIZE || distance.intValue() > Integer.MAX_VALUE - Integer.SIZE)
                    return false;
                offset[j] = distance.intValue();
                floor = max(floor, offset[j]);
                ceiling = max(ceiling, offset[j] + width[j]);
                last = min(last, offset[j] + width[j]);
            }
        budget.wordOperations(last + 1, last + 1);
        for (int p = 0; p <= last; p++) needed[p] = max(floor, p);
        return true;
    }

    void project(int[] ids, int[] amount, int bound, boolean exact) {
        budget.wordOperations(5 * ids.length, 2 * ids.length);
        long rhs = bound, positive = 0, negative = 0;
        for (int k = 0; k < ids.length; k++) {
            int a = amount[k];
            rhs += (long) a * offset[ids[k]];
            if (a > 0)
                positive += a;
            else
                negative -= a;
        }
        if (exact) require(negative, positive, -rhs);
        require(positive, negative, rhs);
    }

    private void require(long positive, long negative, long rhs) {
        budget.wordOperations(5 * (last + 1), last + 1);
        for (int p = 0; p <= last; p++) {
            long required = positive * p - rhs;
            if (required <= negative * needed[p]) continue;
            if (required > negative * ceiling) {
                last = p - 1;
                break;
            }
            // A zero denominator has already made the row either
            // satisfied or impossible. Magnitudes sum to at most
            // Integer.MAX_VALUE, so all products above fit in long.
            needed[p] = (int) ((required - 1) / negative + 1);
        }
    }

    boolean choose(boolean reject) {
        // A conflict for [bottom,top] also excludes every subinterval.
        // Nothing is learned for the unrestricted search.
        budget.wordOperations(5 * (last + 1), 2 * (last + 1));
        if (reject)
            for (int p = bottom; p <= last; p++) needed[p] = max(needed[p], top + 1);
        int span = ceiling;
        for (int p = 0; p <= last; p++) {
            int q = needed[p], gap = q - p;
            if (q > ceiling || gap >= ceiling) continue;
            // Among equally wide bands try one that keeps every
            // recipe off the common floor, then minimize the peak.
            if (gap < span || gap == span && bottom == 0) {
                bottom = p;
                top = q;
                span = gap;
            }
        }
        if (span >= ceiling) return false;
        // A small sum projection scans the possible values and bitset
        // windows. Compare the predicted cost of one extra projection
        // to the work removed from the unrestricted problem.
        long original = 0, narrowed = 0;
        budget.wordOperations(9 * n, n);
        for (int j = 0; j < n; j++)
            if (width[j] > 0) {
                int d = min(width[j], top - offset[j]) - max(0, bottom - offset[j]);
                original += width[j] * (width[j] + 1);
                narrowed += d * (d + 1);
            }
        return original - narrowed >= narrowed;
    }

    int restrict(int j) {
        int low = max(0, bottom - offset[j]);
        int high = min(width[j], top - offset[j]);
        return (-1 << low) & (-1 >>> (31 - high));
    }
}
