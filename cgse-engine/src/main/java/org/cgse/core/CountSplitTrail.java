// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;

/**
 * Optional continuation of the ordinary source cursor. Each decision
 * distributes the still uncovered amount over the current lot and its
 * successors. Before the last selected lot every minimal cover leaves
 * positive demand. Its last count is forced by ceiling division. Hence
 * descending these intervals visits every minimal cover of a fixed
 * positive row, even for unequal yields. This is a proposal domain, not
 * an infeasibility or a global coverage argument for the whole graph.
 *
 * Store one path, with no arrays indexed by inventory or by the product
 * of domain sizes. Replaying a prefix deterministically regenerates the
 * demands for subsequent rows. Changing a digit invalidates its suffix.
 */
final class CountSplitTrail implements AutoCloseable {
    private final PlanningBudget budget;
    private record Choice(BigInteger count, long bytes) {}
    private final ArrayList<Choice> path = new ArrayList<>();
    private int depth;
    private long retained;
    private boolean first = true, exhausted;

    CountSplitTrail(PlanningBudget budget) { this.budget = budget; }

    boolean exhausted() { return exhausted; }

    /** A false return suspends backtracking at the current digit. */
    boolean advance() {
        if (first) {
            first = false;
            return true;
        }
        while (depth > 0) {
            budget.check();
            int i = --depth;
            var last = path.get(i);
            if (last.count.signum() > 0) {
                path.set(i, new Choice(last.count.subtract(BigInteger.ONE), last.bytes));
                depth = 0;
                return true;
            }
            path.remove(i);
            budget.release(last.bytes);
            retained -= last.bytes;
            if (!budget.continueTurn()) return false;
        }
        exhausted = true;
        return true;
    }

    BigInteger choose(BigInteger upper) {
        if (depth == path.size()) {
            long bytes = 96L + ((upper.bitLength() + 63L) >>> 6) * 8L;
            budget.reserve(bytes);
            retained += bytes;
            path.add(new Choice(upper, bytes));
        }
        var pick = path.get(depth++).count;
        if (pick.compareTo(upper) > 0) throw new IllegalStateException("Source interval changed during replay");
        return pick;
    }

    @Override public void close() {
        path.clear();
        budget.release(retained);
        retained = 0;
    }
}
