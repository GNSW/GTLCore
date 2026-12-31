// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.Map;
import java.util.Set;

/** Compares completed bills within one request; no search state or inventory is cached. */
final class RefillPreviewSelection<K> extends RefillComparison<K> {
    private final GraphPlan<K> retained, proposed;
    private boolean less, more, retainedTerminal = true, proposedTerminal = true;
    private GraphPlan<K> result;
    private final Set<K> sources;
    private final Map<K, Long> stock;
    private int oldProduced, newProduced, oldAbsent, newAbsent;
    private final Share held = new Share(), replacement = new Share();

    /** A dimensionless tie break between stocked cycle forms. A change of
     * unit (for example, buckets to millibuckets) cannot change this order. */
    private static final class Share {
        private BigInteger need = BigInteger.ZERO, opening = BigInteger.ONE;

        void observe(BigInteger gap, BigInteger stock) {
            if (gap.multiply(opening).compareTo(need.multiply(stock)) > 0) {
                need = gap;
                opening = stock;
            }
        }

        boolean smallerThan(Share other) {
            return need.multiply(other.opening).compareTo(other.need.multiply(opening)) < 0;
        }
    }

    RefillPreviewSelection(GraphPlan<K> retained, GraphPlan<K> proposed, PlanningBudget budget) {
        this(retained, proposed, budget, null, Map.of());
    }

    RefillPreviewSelection(GraphPlan<K> retained, GraphPlan<K> proposed, PlanningBudget budget,
                           Set<K> sources, Map<K, Long> stock) {
        super(proposed, retained, budget);
        this.sources = sources;
        this.stock = stock;
        this.retained = retained; this.proposed = proposed;
    }

    @Override void observe(K key, BigInteger value, boolean reverse, int comparison) {
        var plan = reverse ? retained : proposed;
        boolean terminal = plan.missingBoundary(key).source() ==
                GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE;
        if (sources != null && sources.contains(key)) {
            var opening = PlanningInventory.exactAmount(stock, key);
            if (reverse) oldProduced++;
            else newProduced++;
            if (opening.signum() == 0) {
                if (reverse) oldAbsent++;
                else newAbsent++;
            } else (reverse ? held : replacement).observe(value, opening);
        }
        if (reverse) retainedTerminal &= terminal;
        else proposedTerminal &= terminal;
        less |= comparison < 0;
        more |= comparison > 0;
    }

    boolean step() {
        if (result != null) return true;
        if (!advance()) return false;
        // An exact per-key improvement wins even if available stock
        // changes which source boundary is visible. Incomparable bills
        // retain the existing terminal and catalyst policy priorities.
        if (less != more) result = less ? proposed : retained;
        // After Pareto comparison, still prefer a pure terminal bill.
        // When both borrow intermediates, fewer cycle types alone can
        // hide new purchases scattered over many different raw inputs.
        else if (sources != null && oldProduced > 0 && newProduced > 0 &&
                retained.missingExact().size() != proposed.missingExact().size())
            result = retained.missingExact().size() < proposed.missingExact().size() ? retained : proposed;
        else if (sources != null && oldProduced != newProduced)
            result = oldProduced < newProduced ? retained : proposed;
        else if (sources != null && oldAbsent != newAbsent)
            result = oldAbsent < newAbsent ? retained : proposed;
        else if (sources != null && oldAbsent == 0 && oldProduced == retained.missingExact().size() &&
                newProduced == proposed.missingExact().size() && held.smallerThan(replacement))
            result = retained;
        else result = retainedTerminal && !proposedTerminal ? retained : proposed;
        return true;
    }

    GraphPlan<K> result() { return result; }
}
