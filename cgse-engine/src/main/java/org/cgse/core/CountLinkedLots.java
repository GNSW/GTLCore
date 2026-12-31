// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;
import static org.cgse.core.PlanningBudget.Operation.INTEGER;
import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * Propose counts for coupled flows after the ordinary balance search stalls.
 * Try leaving private empty ports empty, and restoring working inventory.
 * The restricted problem supplies neither a bound nor an infeasibility proof.
 * The caller rechecks all original rows, credits, bindings and physical order.
 */
final class CountLinkedLots<K> implements AutoCloseable {
    private enum Stage { JOIN, FLATTEN, BUILD, SOLVE, LIFT, FIX, DONE }

    private final List<BalancedFlow.Material<K>> rows;
    private final Map<K, Long> stock;
    private final PlanningBudget budget;
    private final BigInteger amount;
    private final int count, purchases;
    private Stage stage = Stage.JOIN;
    private long bytes;
    private int[] parent, column, touched;
    private BigInteger[] weight, sums, point, result;
    private final Set<BigInteger> seen = new HashSet<>();
    private final BitSet fixed = new BitSet();
    private BigInteger period, divisor, shift, paid;
    private BitSet growing;
    private boolean second;
    private int at, end, variables, purchase, size, live, emit;
    private CountDualTableau table;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;

    CountLinkedLots(List<BalancedFlow.Material<K>> rows, Map<K, Long> stock, BigInteger amount,
                    int count, int purchases, PlanningBudget budget) {
        this.rows = rows;
        this.stock = stock;
        this.amount = period = divisor = amount;
        this.count = count;
        this.purchases = purchases;
        this.budget = budget;
        budget.operations(SCAN, 0, count);
        if (count > Integer.MAX_VALUE / 2 || count > Integer.MAX_VALUE - purchases ||
                !reserve(1088L + count * 544L + (rows.size() + 7L) / 8)) {
            stage = Stage.DONE;
            return;
        }
        growing = new BitSet(rows.size());
        parent = new int[2 * count];
        column = new int[parent.length];
        weight = new BigInteger[parent.length];
        touched = new int[count];
        sums = new BigInteger[count];
        end = count;
    }

    private boolean reserve(long n) {
        if (!budget.tryReserveSpare(n)) { stage = Stage.DONE; return false; }
        bytes += n;
        return true;
    }

    boolean step() {
        if (stage == Stage.DONE) return true;
        do {
            budget.operation(SCAN, 0);
            switch (stage) {
                case JOIN -> {
                    if (at < rows.size()) join(rows.get(at));
                    else if (!second && !growing.isEmpty()) {
                        second = true;
                        at = growing.nextSetBit(0);
                    }
                    else if (end == count) stage = Stage.DONE;
                    else { stage = Stage.FLATTEN; at = end; }
                }
                case FLATTEN -> {
                    if (at > 0) flatten(--at);
                    else {
                        purchase = variables;
                        table = new CountDualTableau(variables + purchases, budget);
                        table.observePeriod();
                        stage = Stage.BUILD;
                    }
                }
                case BUILD -> build();
                case SOLVE -> {
                    if (!table.step()) {
                        if (!table.atRelaxation()) return false;
                        stage = Stage.DONE;
                    } else if (!table.attained()) stage = Stage.DONE;
                    else { point = new BigInteger[count]; at = 0; stage = Stage.LIFT; }
                }
                case LIFT -> lift();
                case FIX -> {
                    var n = result[at];
                    budget.operation(INTEGER, Math.max(n.bitLength(), period.bitLength()));
                    if (n.signum() > 0 && n.remainder(period).signum() == 0) fixed.set(column[at]);
                    if (++at == count) {
                        at = 0;
                        table = new CountDualTableau(variables, budget);
                        stage = Stage.BUILD;
                    }
                }
                default -> throw new IllegalStateException();
            }
        } while (stage != Stage.DONE && budget.continueTurn());
        return stage == Stage.DONE;
    }

    private BigInteger scale(BigInteger value, BigInteger factor) {
        if (factor == null || factor.equals(ONE) || value.signum() == 0) return value;
        long bits = (long) value.bitLength() + factor.bitLength() + 1;
        long words = (bits + 63) >>> 6;
        if (bits > 128) {
            if (bits >= Integer.MAX_VALUE || !reserve(8 * words)) {
                stage = Stage.DONE;
                return ZERO;
            }
            budget.charge(words * words);
        } else budget.operation(INTEGER, (int) bits);
        return value.multiply(factor);
    }

    // Parents are newer nodes. Shorten one link per step so even a long
    // chain built in adversarial registration order remains interruptible.
    private int root(int i) {
        budget.operation(SCAN, 0);
        int p = parent[i];
        if (p == 0) return i;
        if (parent[p] == 0) return p;
        weight[i] = scale(weight[i], weight[p]);
        parent[i] = parent[p];
        return -1;
    }

    private void join(BalancedFlow.Material<K> m) {
        int i = m.source, j = m.drain;
        if (i < 0 || j < 0 || m.available(stock).signum() > 0) { at++; return; }
        // A private port ax >= by can remain slack. Join tight or
        // contracting ratios first. A surplus-producing bypass may
        // otherwise tie the ends of a balanced chain at the wrong ratio.
        if (!second && m.terms.get(i).compareTo(m.terms.get(j).negate()) > 0) {
            growing.set(at++);
            return;
        }
        int x = root(i), y = root(j);
        if (x < 0 || y < 0) return;
        at++;
        if (second) {
            at = growing.nextSetBit(at);
            if (at < 0) at = rows.size();
        }
        if (x == y) return;
        // a X = b Y gives X = (b/g) Z and Y = (a/g) Z. The other rows
        // (including non-tree links) are still imposed on the lifted point.
        var a = scale(m.terms.get(i), weight[i]);
        var b = scale(m.terms.get(j).negate(), weight[j]);
        if (stage == Stage.DONE) return;
        budget.operation(INTEGER, Math.max(a.bitLength(), b.bitLength()));
        var g = a.gcd(b);
        weight[x] = b.divide(g);
        weight[y] = a.divide(g);
        parent[x] = parent[y] = end++;
    }

    private void flatten(int i) {
        int p = parent[i];
        if (p == 0) column[i] = variables++;
        else {
            column[i] = column[p];
            weight[i] = scale(weight[i], weight[p]);
        }
    }

    private void build() {
        if (at == rows.size()) {
            if (result != null) table.propagateBounds();
            stage = Stage.SOLVE;
            return;
        }
        var m = rows.get(at);
        if (terms == null) {
            if (m.perPush) { at++; return; }
            size = live = 0;
            emit = -1;
            shift = paid = ZERO;
            terms = m.terms.entrySet().iterator();
        }
        if (terms.hasNext()) {
            var t = terms.next();
            int i = t.getKey(), j = column[i];
            var a = t.getValue();
            if (result != null && (m.raw || fixed.get(j))) {
                var delta = scale(a, result[i]);
                if (m.raw) paid = paid.subtract(delta);
                if (fixed.get(j)) { shift = shift.add(delta); return; }
            }
            if (sums[j] == null) { touched[size++] = j; sums[j] = ZERO; }
            if (sums[j].signum() != 0) live--;
            sums[j] = sums[j].add(scale(a, weight[i]));
            if (sums[j].signum() != 0) live++;
            return;
        }
        if (emit < 0) {
            var h = at == 0 ? amount.negate() : m.key == null || m.workingStock(stock) ? ZERO : m.available(stock);
            if (result != null) {
                // The period adjustment cannot increase any terminal bill.
                if (m.raw) h = h.max(paid);
                h = CheckedAmounts.floorDiv(h.add(shift), period);
            }
            if (live == 0) {
                if (h.signum() < 0) stage = Stage.DONE;
            } else if (!table.begin(h) || result == null && m.raw && purchases > 0 && !table.purchase(purchase++))
                stage = Stage.DONE;
            emit = 0;
        } else if (emit < size) {
            int j = touched[emit++];
            if (sums[j].signum() != 0 && !table.term(j, sums[j])) stage = Stage.DONE;
            sums[j] = null;
        } else {
            if (live > 0) table.end();
            terms = null;
            at++;
        }
    }

    private void lift() {
        int j = column[at];
        var n = scale(table.count(j), weight[at]);
        if (result != null) n = fixed.get(j) ? result[at] : scale(n, period);
        else if (n.signum() > 0) {
            budget.operation(INTEGER, Math.max(n.bitLength(), period.bitLength()));
            divisor = divisor.gcd(n);
            if (!seen.add(n)) period = period.gcd(n);
        }
        if (stage == Stage.DONE) return;
        point[at] = n;
        if (++at < count) return;
        table.close();
        table = null;
        // Repeated lot sizes vote for a common period. Fix groups already
        // aligned with it; allow inactive alternatives to pay for a turn.
        // Keep the original point if the residual problem fails.
        boolean retry = result == null && !period.equals(divisor);
        result = point;
        at = 0;
        stage = retry ? Stage.FIX : Stage.DONE;
    }

    BigInteger[] counts() { return result; }

    @Override public void close() {
        if (table != null) table.close();
        budget.release(bytes);
        bytes = 0;
    }
}
