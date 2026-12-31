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
    private int shared;

    RefillComparison(GraphPlan<K> left, GraphPlan<K> right, PlanningBudget budget) {
        this.budget = budget;
        compare(left.missingExact(), right.missingExact());
    }

    final void compare(Map<K, ? extends Number> first, Map<K, ? extends Number> second) {
        left = first;
        right = second;
        entries = first.entrySet().iterator();
        reverse = false;
        shared = 0;
    }

    final boolean advance() {
        boolean visited = false;
        while (true) {
            if (pending == null && !entries.hasNext()) {
                if (!reverse && !omitReverse(right, right.size() - shared)) {
                    entries = right.entrySet().iterator();
                    reverse = true;
                } else if (!nextDimension()) return true;
                continue;
            }
            if (visited && !budget.continueTurn()) return false;
            visited = true;
            budget.check();
            if (pending == null) pending = entries.next();
            var e = pending;
            K key = e.getKey();
            var value = amount(e.getValue());
            // A common key has already contributed its exact difference.
            // Its second visit still counts towards source/share statistics.
            var other = reverse ? null : right.get(key);
            int order = reverse ? (left.containsKey(key) ? 0 : -value.signum())
                    : value.compareTo(amount(other));
            observe(key, value, reverse, order);
            if (other != null) shared++;
            pending = null;
        }
    }

    private static BigInteger amount(Number value) {
        return value == null ? BigInteger.ZERO :
                value instanceof BigInteger exact ? exact : BigInteger.valueOf(value.longValue());
    }

    abstract void observe(K key, BigInteger value, boolean reverse, int order);
    // Ranking can need every entry. The componentwise order only needs
    // to know whether the other side has a positive unmatched key.
    boolean omitReverse(Map<K, ? extends Number> other, int unseen) { return false; }
    boolean nextDimension() { return false; }
}
