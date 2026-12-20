// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Look for periodicity while separating a fractional point, or after a
 * complete integral flow failed physical ordering.
 * Fix the target and its independently checked raw credits. Let d divide both
 * the target and the available amounts of every terminal material. For a row
 * with signed opening b and net coefficients A, find a short integral block x
 * covering k of the d shares by solving
 *
 *     d A x + b (1 + z) >= 0,   k = 1 + z,   minimize z.
 *
 * Each row is divided by gcd(d, b) before insertion. Unlike rounding stock
 * down, this lets a block use fractional shares of prepaid intermediates.
 * Only k dividing d yields a proposal. Multiplying x by d/k then satisfies
 * the original inequalities with the very same stock and credits. A block
 * need not be physically executable, so no negative conclusion is exported.
 */
final class CountPeriodScale<K> implements AutoCloseable {
    private final int columns;
    private final List<BalancedFlow.Material<K>> rows;
    private final Map<K, Long> stock;
    private final Map<K, BigInteger> credits;
    private final BigInteger target;
    private final PlanningBudget budget;
    private final Iterator<BigInteger> counts;
    private final Iterator<CapturedFlowAllocation.Variant> variants;
    private final CountDualTableau original;
    private BigInteger shares, multiplier, repeats;
    private CountDualTableau tableau;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private int cursor;
    private boolean measuring = true;

    CountPeriodScale(List<BalancedFlow.Material<K>> rows, int columns, Map<K, Long> stock, BigInteger target,
                     Map<K, BigInteger> credits, Map<String, BigInteger> counts,
                     List<CapturedFlowAllocation.Variant> variants, PlanningBudget budget) {
        this(rows, columns, stock, target, credits, counts, variants, budget, null);
    }

    CountPeriodScale(List<BalancedFlow.Material<K>> rows, int columns, Map<K, Long> stock, BigInteger target,
                     Map<K, BigInteger> credits, Map<String, BigInteger> counts,
                     List<CapturedFlowAllocation.Variant> variants, PlanningBudget budget, CountDualTableau original) {
        this.rows = rows;
        this.columns = columns;
        this.stock = stock;
        this.target = shares = target;
        this.credits = credits;
        this.counts = counts.values().iterator();
        this.variants = variants.iterator();
        this.budget = budget;
        this.original = original;
    }

    private BigInteger available(BalancedFlow.Material<K> row) {
        if (row.key == null) return ZERO;
        var held = row.available(stock);
        return row.raw ? held.add(credits.getOrDefault(row.key, ZERO)) : held;
    }

    boolean step() {
        if (measuring) {
            if (shares.equals(ONE)) return true;
            if (cursor < rows.size()) {
                var m = rows.get(cursor++);
                if (original != null && m.purchase >= 0) {
                    var credit = original.fixedCredit(m.purchase);
                    if (credit == null) return true;
                    if (credit.signum() > 0) credits.put(m.key, credit);
                }
                if (m.raw) shares = shares.gcd(available(m));
                return false;
            }
            // If all physical bindings already admit the entire repetition
            // factor, the fixed-count scheduler can try that period directly.
            var maxBlock = shares.shiftRight(1);
            if (original == null) {
                BigInteger n;
                if (counts.hasNext()) n = counts.next();
                else if (variants.hasNext()) n = variants.next().firings();
                else return true;
                if (n.remainder(shares).signum() == 0) return false;
            } else if (maxBlock.equals(ONE)) {
                // With just one possible block size let the original search
                // finish first. A rejected integral point may still retry it.
                return true;
            }
            measuring = false;
            cursor = 0;
            budget.note("count_period_scale", "shares=" + shares);
            tableau = new CountDualTableau(columns + 1, budget);
            // k must repeat at least twice. Express k <= floor(d/2)
            // before the first pivot, using z = k - 1.
            if (!tableau.begin(maxBlock.subtract(ONE)) || !tableau.term(columns, ONE.negate())) return true;
            tableau.end();
            return !tableau.minimize(columns);
        }
        if (cursor < rows.size()) {
            var m = rows.get(cursor);
            if (terms == null) {
                var b = cursor == 0 ? target.negate() : available(m);
                var gcd = b.gcd(shares);
                var opening = b.divide(gcd);
                multiplier = shares.divide(gcd);
                if (!tableau.begin(opening) || !tableau.term(columns, opening)) return true;
                if (m.key == null) m.periodSurplus = tableau.stockVariable();
                // Use original columns. Private-lot and stock substitutions
                // were computed for a different right hand side.
                terms = m.terms.entrySet().iterator();
            }
            if (terms.hasNext()) {
                var t = terms.next();
                return !tableau.term(t.getKey(), t.getValue().multiply(multiplier));
            }
            tableau.end();
            terms = null;
            cursor++;
            return false;
        }
        if (!tableau.step()) return false;
        if (tableau.attained()) {
            var block = tableau.count(columns).add(ONE);
            var qr = shares.divideAndRemainder(block);
            if (qr[1].signum() == 0 && qr[0].compareTo(ONE) > 0) {
                repeats = qr[0];
                budget.note("count_period_scale", "block=" + block + "; repeats=" + repeats);
            }
        }
        return true;
    }

    boolean found() { return repeats != null; }
    boolean attempted() { return tableau != null; }

    BigInteger count(int column) { return tableau.count(column).multiply(repeats); }

    @Override public void close() {
        if (tableau != null) tableau.close();
        tableau = null;
    }
}
