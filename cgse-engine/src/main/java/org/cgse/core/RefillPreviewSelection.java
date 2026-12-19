// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.Iterator;
import java.util.Map;

/** Compares completed bills within one request; no search state or inventory is cached. */
final class RefillPreviewSelection<K> {
    private final GraphPlan<K> retained, proposed;
    private final PlanningBudget budget;
    private Iterator<Map.Entry<K, BigInteger>> entries;
    private boolean reverse, less, more, retainedTerminal = true, proposedTerminal = true;
    private GraphPlan<K> result;

    RefillPreviewSelection(GraphPlan<K> retained, GraphPlan<K> proposed, PlanningBudget budget) {
        this.retained = retained; this.proposed = proposed; this.budget = budget;
        entries = proposed.missingExact().entrySet().iterator();
    }

    boolean step() {
        if (result != null) return true;
        for (int i = 0; i < 64; i++) {
            budget.check();
            if (entries.hasNext()) {
                var entry = entries.next();
                var plan = reverse ? retained : proposed;
                boolean terminal = plan.missingBoundary(entry.getKey()).source() ==
                        GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE;
                if (reverse) retainedTerminal &= terminal;
                else proposedTerminal &= terminal;
                if (reverse && proposed.missingExact().containsKey(entry.getKey())) continue;
                int comparison = reverse ? -1 : entry.getValue().compareTo(
                        retained.missingExact().getOrDefault(entry.getKey(), BigInteger.ZERO));
                less |= comparison < 0;
                more |= comparison > 0;
            } else if (!reverse) {
                reverse = true;
                entries = retained.missingExact().entrySet().iterator();
            } else {
                // An exact per-key improvement wins even if available stock
                // changes which source boundary is visible. Incomparable bills
                // retain the existing terminal and catalyst policy priorities.
                if (less != more) result = less ? proposed : retained;
                else result = retainedTerminal && !proposedTerminal ? retained : proposed;
                return true;
            }
        }
        return false;
    }

    GraphPlan<K> result() { return result; }
}
