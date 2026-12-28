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
 *     d A x + b k >= 0,   k = 1 + stride z,   minimize z.
 *
 * If d is odd, k and the repeat count must both be odd. Otherwise the
 * stride is one. Reduce each row by gcd(d, b) without rounding stock.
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
    private boolean fixed;
    private BigInteger stride = ONE;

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

    // For a nonnegative opening b, a full lot g divides every net
    // firing amount. If b falls short of a multiple of d*g by 0 < h
    // <= g times the minimum repeat count, then 0 < h*k/(d*g) <= 1.
    // In whole lots the exact opening is therefore q*k - 1, where
    // q = ceil(b/(d*g)). Return q*g, or null for the general row.
    static BigInteger blockSlope(BigInteger b, BigInteger g, BigInteger d) {
        var period = g.multiply(d);
        var qr = b.divideAndRemainder(period);
        if (qr[1].signum() == 0) return null;
        var tolerance = d.testBit(0) ? g.multiply(valueOf(3)) : g.shiftLeft(1);
        if (period.subtract(qr[1]).compareTo(tolerance) > 0) return null;
        return qr[0].add(ONE).multiply(g);
    }

    // Same stop/continue convention as step(). Reuse the original
    // columns, row list, stock credits and work ledger in either basis.
    private boolean beginBlock(BigInteger maxZ) {
        tableau = new CountDualTableau(fixed ? columns : columns + 1, budget);
        tableau.rankBySupply();
        if (fixed) {
            tableau.observeRepair();
            return false;
        }
        if (!tableau.begin(maxZ) || !tableau.term(columns, ONE.negate())) return true;
        tableau.end();
        return !tableau.minimize(columns);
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
            // For odd d the smallest possible repeat count is three.
            if (shares.testBit(0)) {
                stride = TWO;
                maxBlock = shares.divide(valueOf(3));
            }
            var maxZ = maxBlock.subtract(ONE).divide(stride);
            // A fractional basis can ask for the unique unit block
            // directly. After a failed physical order retain the scaled
            // column, even at z=0, to explore a different integral basis.
            fixed = maxZ.signum() == 0 && original != null;
            return beginBlock(maxZ);
        }
        if (cursor < rows.size()) {
            var m = rows.get(cursor);
            if (terms == null) {
                var b = cursor == 0 ? target.negate() : available(m);
                if (fixed) {
                    // For integral A x and k=1 the exact inequality is
                    // A x + floor(b/d) >= 0, including a negative opening.
                    multiplier = ONE;
                    if (!tableau.begin(CheckedAmounts.floorDiv(b, shares))) return true;
                } else {
                    var slope = b.signum() > 0 && !m.raw && !m.perPush && m.index > 0
                            ? blockSlope(b, m.lotUnit(), shares) : null;
                    BigInteger opening;
                    if (slope != null) {
                        multiplier = ONE;
                        opening = slope.subtract(m.lotUnit());
                    } else {
                        var gcd = CheckedAmounts.gcd(b, shares);
                        opening = CheckedAmounts.quotient(b, gcd);
                        slope = opening;
                        multiplier = CheckedAmounts.quotient(shares, gcd);
                    }
                    if (!tableau.begin(opening) || !tableau.term(columns, slope.multiply(stride))) return true;
                }
                if (m.key == null) m.periodSurplus = tableau.stockVariable();
                // Use original columns. Private-lot and stock substitutions
                // were computed for a different right hand side.
                terms = m.terms.entrySet().iterator();
            }
            if (terms.hasNext()) {
                var t = terms.next();
                var a = t.getValue();
                return !tableau.term(t.getKey(), multiplier.equals(ONE) ? a : a.multiply(multiplier));
            }
            tableau.end();
            terms = null;
            cursor++;
            return false;
        }
        if (!tableau.step()) {
            // Inspect only the first feasible dictionary. When there
            // are more fractional pairs than columns, try coupling the
            // openings through a common block before separating pairs.
            // z is still fixed to zero. This second basis never requests
            // another repair and the first one releases its storage now.
            if (!fixed || !tableau.denseRepair()) return false;
            budget.note("count_period_scale", "retaining block column");
            tableau.close();
            fixed = false;
            cursor = 0;
            return beginBlock(ZERO);
        }
        if (tableau.attained()) {
            var block = fixed ? ONE : tableau.count(columns).multiply(stride).add(ONE);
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
