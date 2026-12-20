// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * A nonincreasing linear form on two balances, plus last-use inequalities.
 * For any threshold t take the mandatory reactions whose returns are worth
 * at least t. Just after the last such firing the pool still holds t, and
 * it has already paid at least the sum of their mandatory net losses.
 * The strongest threshold can be found by one descending sweep.
 *
 * Round balances down to multiples of the gcd of all their net changes.
 * Their residues cannot change. This also works on relaxed configuration
 * charges: the relaxed balance after any prefix dominates its physical one.
 */
final class ReturnPrefixBound<K> {
    private final RecipeCountModel<K> model;
    private final BigInteger[] low;
    private final K left, right;
    private final Map<Integer, BigInteger> a, b;
    private final NavigableMap<BigInteger, BigInteger> byReturn = new TreeMap<>();
    private Iterator<Integer> it;
    private boolean second, sweep, done, blocked;
    private BigInteger x = ONE, y = ZERO, unitA = ZERO, unitB = ZERO, available;

    ReturnPrefixBound(RecipeCountModel<K> model, BigInteger[] low, int first, int other) {
        this.model = model;
        this.low = low;
        left = model.rowKeys.get(first);
        right = model.rowKeys.get(other);
        a = model.constraints.get(first).terms();
        b = model.constraints.get(other).terms();
        it = a.keySet().iterator();
    }

    boolean step() {
        for (int i = 0; i < 32 && !done; i++) {
            model.budget.check();
            if (sweep) {
                var entry = byReturn.pollLastEntry();
                if (entry == null) done = true;
                else {
                    available = available.subtract(entry.getValue());
                    if (available.compareTo(entry.getKey()) < 0) done = blocked = true;
                }
            } else if (it.hasNext()) {
                int j = it.next();
                if (second && a.containsKey(j)) continue;
                var u = a.getOrDefault(j, ZERO);
                var v = b.getOrDefault(j, ZERO);
                if (available == null) price(u, v);
                else charge(j, u.multiply(x).add(v.multiply(y)));
            } else if (!second) {
                second = true;
                it = b.keySet().iterator();
            } else if (available == null) {
                if (unitA.signum() == 0 || unitB.signum() == 0 || y.signum() == 0) return true;
                available = usable(PlanningInventory.exactAmount(model.stock, left), unitA, x)
                        .add(usable(PlanningInventory.exactAmount(model.stock, right), unitB, y));
                second = false;
                it = a.keySet().iterator();
            } else sweep = true;
        }
        return done;
    }

    // The smallest y/x preventing an increase on any source of the first
    // material. The next pass must also check every upper bound on y/x.
    private void price(BigInteger u, BigInteger v) {
        unitA = unitA.gcd(u);
        unitB = unitB.gcd(v);
        if (u.signum() >= 0) return;
        if (v.signum() <= 0) { done = true; return; }
        if (u.negate().multiply(x).compareTo(v.multiply(y)) > 0) {
            x = v;
            y = u.negate();
        }
    }

    private static BigInteger usable(BigInteger value, BigInteger unit, BigInteger weight) {
        return value.subtract(value.remainder(unit)).multiply(weight);
    }

    private void charge(int j, BigInteger loss) {
        if (loss.signum() < 0) { done = true; return; }
        if (low[j].signum() <= 0) return;
        var outputs = model.recipes.get(j).executionOutputs();
        var returned = usable(valueOf(outputs.getOrDefault(left, 0L)), unitA, x)
                .add(usable(valueOf(outputs.getOrDefault(right, 0L)), unitB, y));
        byReturn.merge(returned, loss.multiply(low[j]), BigInteger::add);
    }

    boolean blocked() { return blocked; }
}
