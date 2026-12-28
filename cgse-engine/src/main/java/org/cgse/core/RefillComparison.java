// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.Iterator;
import java.util.Map;

/** Pay once per visited entry. Empty sides, dimension changes and the
 * final decision run in the same slice as the evidence that enables them. */
abstract class RefillComparison<K> {
    private final PlanningBudget budget;
    private Map<K, ? extends Number> left, right;
    private Iterator<? extends Map.Entry<K, ? extends Number>> entries;
    private Map.Entry<K, ? extends Number> pending;
    private boolean reverse;

    RefillComparison(GraphPlan<K> left, GraphPlan<K> right, PlanningBudget budget) {
        this.budget = budget;
        compare(left.missingExact(), right.missingExact());
    }

    final void compare(Map<K, ? extends Number> first, Map<K, ? extends Number> second) {
        left = first;
        right = second;
        entries = first.entrySet().iterator();
        reverse = false;
    }

    final boolean advance() { return advance(false); }

    final boolean advance(boolean publication) {
        int visited = 0;
        while (true) {
            if (pending == null && !entries.hasNext()) {
                if (!reverse) {
                    entries = right.entrySet().iterator();
                    reverse = true;
                } else if (!nextDimension()) return true;
                continue;
            }
            if (visited++ == 64) return false;
            if (publication) budget.dispatch();
            else budget.check();
            if (pending == null) pending = entries.next();
            var e = pending;
            K key = e.getKey();
            var value = amount(e.getValue());
            // A common key has already contributed its exact difference.
            // Its second visit still counts towards source/share statistics.
            int order = reverse ? (left.containsKey(key) ? 0 : -value.signum())
                    : value.compareTo(amount(right.get(key)));
            observe(key, value, reverse, order);
            pending = null;
        }
    }

    private static BigInteger amount(Number value) {
        return value == null ? BigInteger.ZERO :
                value instanceof BigInteger exact ? exact : BigInteger.valueOf(value.longValue());
    }

    abstract void observe(K key, BigInteger value, boolean reverse, int order);
    boolean nextDimension() { return false; }
}
