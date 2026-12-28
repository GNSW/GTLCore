// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Contract an empty single-use intermediate P -> M -> C when each C
 * needs an integral number k of P and M is the only tracked net gain of P.
 *
 * Ignore physical preconditions temporarily and look at any executable
 * prefix. Its number of P firings is >= k times its number of C firings.
 * Replacing that count by equality at every prefix can only add tokens
 * to the remaining places. Thus a contracted sequence must exist, and
 * even a trap on the contracted net gives a necessary condition. Drop
 * one link in a closed chain rather than eliminating an entire cycle.
 *
 * The converse is not assumed. Expand all counts and let the ordinary
 * schedule and plan checks handle the original intermediate inventory.
 */
final class CountStockFolding<K> implements AutoCloseable {
    private enum Phase { INDEX, ROOT, WALK, UNWIND, ROWS, DONE }

    private final PlanningBudget budget;
    private final List<BalancedFlow.Material<K>> rows;
    private final Map<K, Long> stock;
    private Phase phase;
    private int[] parent, path, place;
    private byte[] state;
    private BigInteger[] ratio;
    private int index, node, depth, eliminated;
    private Iterator<Map.Entry<Integer, BigInteger>> arc;
    private Map<Integer, BigInteger> folded;
    private long memory;
    private boolean failed;

    CountStockFolding(List<BalancedFlow.Material<K>> rows, int columns,
                      Map<K, Long> stock, PlanningBudget budget) {
        this.rows = rows;
        this.stock = stock;
        this.budget = budget;
        // Reserve the rewrite atomically. Failure keeps the original net.
        long bytes = 1024L + 192L * columns;
        if (!budget.tryReserve(bytes)) { phase = Phase.DONE; return; }
        memory = bytes;
        parent = new int[columns];
        path = new int[columns];
        place = new int[columns];
        state = new byte[columns];
        ratio = new BigInteger[columns];
        Arrays.fill(parent, -1);
        phase = Phase.INDEX;
    }

    boolean step() {
        for (int i = 0; i < 64 && phase != Phase.DONE; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            switch (phase) {
                case INDEX -> index();
                case ROOT -> {
                    if (index == parent.length) {
                        phase = eliminated == 0 ? Phase.DONE : Phase.ROWS;
                        index = 0;
                    } else if (state[index] != 0) index++;
                    else { node = index++; phase = Phase.WALK; }
                }
                case WALK -> walk();
                case UNWIND -> unwind();
                case ROWS -> fold();
                default -> throw new IllegalStateException();
            }
        }
        return phase == Phase.DONE;
    }

    boolean failed() { return failed; }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) {
            failed = true;
            phase = Phase.DONE;
            return false;
        }
        memory += bytes;
        return true;
    }

    private void index() {
        if (index == rows.size()) { index = 0; phase = Phase.ROOT; return; }
        var m = rows.get(index);
        if (m.projected || m.perPush) { index++; return; }
        if (arc == null) arc = m.terms.entrySet().iterator();
        if (!arc.hasNext()) { arc = null; index++; return; }
        var t = arc.next();
        if (t.getValue().signum() <= 0) return;
        if (index == 0 && t.getValue().compareTo(largest) > 0) largest = t.getValue();
        int j = t.getKey();
        // Keep the only gain also on uncontracted columns. Any second
        // gain rules out both contraction and the return test below.
        place[j] = parent[j] == -1 ? index : -1;
        parent[j] = -2;
        if (place[j] <= 0 || m.key == null || m.terms.size() != 2 ||
                m.available(stock).signum() != 0) return;
        for (var other : m.terms.entrySet()) {
            if (other.getValue().signum() >= 0) continue;
            var qr = other.getValue().negate().divideAndRemainder(t.getValue());
            if (qr[1].signum() != 0) return;
            parent[j] = other.getKey();
            ratio[j] = qr[0];
        }
    }

    private void walk() {
        if (state[node] != 0 || parent[node] < 0) {
            if (state[node] != 2) {
                parent[node] = node;
                ratio[node] = ONE;
                state[node] = 2;
            }
            phase = Phase.UNWIND;
            return;
        }
        state[node] = 1;
        path[depth++] = node;
        node = parent[node];
    }

    private void unwind() {
        if (depth == 0) { phase = Phase.ROOT; return; }
        int j = path[--depth];
        if (state[j] == 2) return;
        int next = parent[j];
        parent[j] = parent[next];
        if (!ratio[next].equals(ONE)) {
            if (!reserve(40L + (ratio[next].bitLength() >>> 3))) return;
            budget.operation(PlanningBudget.Operation.INTEGER, ratio[next].bitLength());
            ratio[j] = ratio[j].multiply(ratio[next]);
        }
        state[j] = 2;
        rows.get(place[j]).projected = true;
        eliminated++;
    }

    private void fold() {
        if (index == rows.size()) { phase = Phase.DONE; return; }
        var m = rows.get(index);
        if (m.projected || m.perPush) { index++; return; }
        if (arc == null) arc = m.terms.entrySet().iterator();
        if (arc.hasNext()) {
            var a = arc.next();
            int j = a.getKey();
            if (folded == null) {
                if (parent[j] == j) return;
                if (!reserve(192L + 160L * m.terms.size())) return;
                folded = new LinkedHashMap<>();
                arc = m.terms.entrySet().iterator();
                return;
            }
            var v = a.getValue();
            if (!ratio[j].equals(ONE)) {
                if (ratio[j].bitLength() > 128 && !reserve(ratio[j].bitLength() >>> 3)) return;
                budget.operation(PlanningBudget.Operation.INTEGER, ratio[j].bitLength());
                v = v.multiply(ratio[j]);
            }
            folded.merge(parent[j], v, BigInteger::add);
        } else {
            if (folded != null) {
                m.support = folded;
                folded = null;
            }
            index++;
            arc = null;
        }
    }

    /**
     * The contracted net has a feasible word whenever the original does.
     * Take a shortest such word for the given target and raw bill. Every
     * debit with a sole nontarget gain must feed a later consumer of that
     * gain, or the debit could be deleted. If only one action can spend it
     * and that action replenishes the debited stock, even the last useful
     * debit precedes a receipt. If there is no debit, all opening stock
     * remains. Apply all these bounds to the same shortest word.
     */
    BigInteger finalReserve(BalancedFlow.Material<K> m, BigInteger opening) {
        if (parent == null || m.drain < 0 || m.source == -1) return ZERO;
        int gain = place[parent[m.drain]];
        if (gain <= 0) return ZERO;
        int consumer = rows.get(gain).drain;
        if (consumer < 0) return ZERO;
        var returned = m.support.get(parent[consumer]);
        return returned == null || returned.signum() <= 0 ? ZERO : opening.min(returned);
    }

    private enum Pass { PRICE, GAINS, BYPASS }

    private Pass pass = Pass.PRICE;
    private int openingRow, consumers;
    private BigInteger largest = ONE, quantity, batches;
    private BigInteger held, start, highest, cheapest, direct, weight, bypass;

    // Single output, no refunds. For any threshold above the stock,
    // the first gain costing at least that much has to pay its precursor
    // chain out of smaller gains and the stock. Or they pay for delivery.
    // Use the two extremes to avoid one row per price. See surplus-pivots.txt.
    // Read at most one incidence per step, including bypass producers.
    boolean opening(CountDualTableau tableau, BigInteger amount) {
        if (eliminated == 0 || openingRow == rows.size()) {
            openingRow = 0; // a basis restart builds a fresh tableau
            return true;
        }
        var m = rows.get(openingRow);
        if (m.index <= 0 || m.raw || m.terms == m.support) {
            openingRow++;
            return false;
        }
        var goal = rows.get(0);
        if (quantity == null) {
            quantity = CheckedAmounts.ceilDiv(amount, goal.lotUnit()).multiply(goal.lotUnit());
            batches = CheckedAmounts.ceilDiv(quantity, largest);
        }
        if (arc == null) {
            if (pass == Pass.PRICE) held = m.available(stock);
            arc = m.support.entrySet().iterator();
        }
        if (arc.hasNext()) {
            var e = arc.next();
            int j = e.getKey();
            var d = e.getValue();
            switch (pass) {
                case PRICE -> price(m, j, d, goal.terms.get(j));
                case GAINS -> {
                    if (d.signum() > 0 && m.terms.get(j).subtract(d).compareTo(start) < 0) {
                        if (weight.bitLength() > Long.SIZE)
                            budget.operation(PlanningBudget.Operation.INTEGER, weight.bitLength());
                        if (!tableau.term(j, weight.equals(ONE) ? d : d.multiply(weight))) failed = true;
                    }
                }
                case BYPASS -> {
                    if (m.support.getOrDefault(j, ZERO).signum() >= 0 && !tableau.term(j, bypass)) failed = true;
                }
            }
            return false;
        }
        arc = null;
        if (pass != Pass.PRICE) {
            if (pass == Pass.GAINS && bypass != null) {
                pass = Pass.BYPASS;
                arc = goal.terms.entrySet().iterator();
                return false;
            }
            tableau.end();
            start = highest;
            highest = null;
        }
        if (start != null && cheapest != null && beginOpening(tableau, goal.terms.size())) return false;
        pass = Pass.PRICE;
        held = start = highest = cheapest = direct = weight = bypass = null;
        consumers = 0;
        openingRow++;
        return false;
    }

    private void price(BalancedFlow.Material<K> m, int j, BigInteger d, BigInteger output) {
        if (d.signum() > 0) {
            // Only the root of the contracted chain can contribute a
            // positive output here. Its predecessors can only debit this row.
            var paid = m.terms.get(j).subtract(d);
            if (paid.compareTo(held) > 0) {
                start = start == null ? paid : start.min(paid);
                highest = highest == null ? paid : highest.max(paid);
            }
        } else if (output != null && d.signum() < 0) {
            var cost = d.negate();
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(quantity.bitLength(), cost.bitLength()));
            var charge = CheckedAmounts.ceilDiv(quantity.multiply(cost), output);
            direct = direct == null ? charge : direct.min(charge);
            cheapest = cheapest == null ? cost : cheapest.min(cost);
            consumers++;
        }
    }

    private boolean beginOpening(CountDualTableau tableau, int producers) {
        var due = cheapest.multiply(batches);
        if (consumers == producers) due = due.max(direct);
        var need = start.min(due).subtract(held);
        if (need.signum() <= 0) return false;
        // When the delivery is cheaper it caps both thresholds and
        // the first row already dominates the second.
        if (start.equals(highest) || due.compareTo(start) <= 0) highest = null;
        weight = ONE;
        if (consumers < producers) {
            // With F cheaper receipts and B bypass batches, either
            // F >= need or F + cheapest*B >= due-held. Take the lower
            // supporting line, clearing denominators exactly.
            var charge = due.subtract(held);
            var rate = cheapest.multiply(need);
            budget.operation(PlanningBudget.Operation.INTEGER, rate.bitLength());
            var gcd = CheckedAmounts.gcd(rate, charge);
            bypass = rate.divide(gcd);
            weight = charge.divide(gcd);
        }
        pass = Pass.GAINS;
        if (!tableau.begin(need.multiply(weight).negate())) failed = true;
        return true;
    }

    // A necessary prefilter for equal supports. Equal signatures
    // can still denote distinct gains and require the full comparison.
    int gainIndex(int j) { return place == null ? -1 : place[j]; }

    int column(int j) { return eliminated == 0 ? j : parent[j]; }

    BigInteger convert(int j, BigInteger amount) {
        return eliminated == 0 || parent[j] == j ? amount : amount.multiply(ratio[j]);
    }

    BigInteger count(CountDualTableau tableau, int j) {
        return convert(j, tableau.count(column(j)));
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
