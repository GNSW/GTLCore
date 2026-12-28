// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Optimistic forward closure on net material changes. Every positive
 * opening, terminal purchase and unpriced configuration is a source.
 * Ignore quantities and do not deplete sources. The first use of an
 * unreached column would need a token in an initially empty place that
 * none of its predecessors could ever increase. Such columns can be
 * fixed to zero before even constructing the integer dictionary.
 *
 * The rows belong to this trial only. Synthetic slot places split one
 * firing into selection(s) followed by a recipe, never the reverse.
 */
final class CountStockReachability<K> implements AutoCloseable {
    private enum Phase { BUILD, START, FIRE, FILTER, DONE }

    private static final class Column<K> {
        final List<BalancedFlow.Material<K>> outputs = new ArrayList<>();
        int missing;
        Product product;
    }

    // If every way to increase a required product first pays at least h
    // units of some material, that material must reach h in a real prefix.
    // Count a column once per row, even for a returned tool with zero net.
    private static final class Product {
        int sources, row = -1, covered;
        boolean required;
        BigInteger minimum;

        void observe(BalancedFlow.Material<?> input, BigInteger amount) {
            if (amount.signum() <= 0) return;
            if (row != input.index) {
                row = input.index;
                covered = 0;
                minimum = amount;
            } else minimum = minimum.min(amount);
            if (++covered == sources) input.requiredPeak = input.requiredPeak.max(minimum);
        }
    }

    private final PlanningBudget budget;
    private final List<BalancedFlow.Material<K>> rows;
    private final Map<K, Long> stock;
    private final Deque<Column<K>> ready = new ArrayDeque<>();
    private final Column<K>[] columns;
    private final BitSet reached;
    private Phase phase;
    private Iterator<Map.Entry<Integer, BigInteger>> arc;
    private Column<K> current;
    private Product product;
    private int item, position;
    private long memory, incidences, widestPool, pairs;
    private BigInteger targetLot = ONE, prepaid = ZERO;
    private boolean split, join, indexed;

    @SuppressWarnings("unchecked")
    CountStockReachability(List<BalancedFlow.Material<K>> rows, int size,
                           Map<K, Long> stock, PlanningBudget budget) {
        this.budget = budget;
        this.rows = rows;
        this.stock = stock;
        if (reserve(512L + 160L * size + 144L * rows.size())) {
            columns = (Column<K>[]) new Column<?>[size];
            reached = new BitSet(rows.size());
            phase = Phase.BUILD;
        } else {
            columns = null;
            reached = null;
        }
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) {
            phase = Phase.DONE;
            return false;
        }
        memory += bytes;
        return true;
    }

    boolean step() {
        for (int i = 0; i < 64 && phase != Phase.DONE; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            switch (phase) {
                case BUILD -> build();
                case START -> {
                    if (item == columns.length) { phase = Phase.FIRE; item = 0; }
                    else {
                        var c = columns[item++];
                        if (c != null && c.missing == 0) ready.addLast(c);
                    }
                }
                case FIRE -> fire();
                case FILTER -> filter();
                default -> throw new IllegalStateException();
            }
        }
        return phase == Phase.DONE;
    }

    private void build() {
        if (item == rows.size()) { item = 0; phase = Phase.START; return; }
        var m = rows.get(item);
        if (arc == null) {
            if (m.key != null && (m.raw || m.perPush || m.available(stock).signum() > 0)) {
                item++;
                return;
            }
            arc = m.terms.entrySet().iterator();
        }
        if (!arc.hasNext()) { arc = null; item++; return; }
        var t = arc.next();
        int j = t.getKey();
        var c = columns[j];
        if (c == null) columns[j] = c = new Column<>();
        if (t.getValue().signum() < 0) c.missing++;
        else if (t.getValue().signum() > 0 && reserve(32)) c.outputs.add(m);
    }

    private void fire() {
        if (arc != null) {
            if (!arc.hasNext()) { arc = null; return; }
            var a = arc.next();
            if (a.getValue().signum() >= 0) return;
            var c = columns[a.getKey()];
            if (--c.missing == 0) ready.addLast(c);
        } else if (current != null && position < current.outputs.size()) {
            var m = current.outputs.get(position++);
            if (!reached.get(m.index)) {
                reached.set(m.index);
                arc = m.terms.entrySet().iterator();
            }
        } else {
            current = ready.pollFirst();
            position = 0;
            if (current == null) phase = Phase.FILTER;
        }
    }

    private void filter() {
        if (item == rows.size()) { indexed = true; phase = Phase.DONE; return; }
        var m = rows.get(item);
        if (arc == null) {
            arc = m.terms.entrySet().iterator();
            product = !m.raw && !m.perPush ? new Product() : null;
        }
        if (!arc.hasNext()) {
            if (product != null) product.required = item == 0 || m.requiredPeak.signum() > 0 &&
                    (m.key == null || m.requiredPeak.compareTo(m.available(stock)) > 0);
            arc = null;
            item++;
            incidences += m.terms.size();
            if (m.pool()) {
                long size = m.terms.size();
                widestPool = Math.max(widestPool, size);
                pairs += Math.min(Long.MAX_VALUE - pairs, size * (size - 1));
            }
            split |= m.source >= 0 && m.drain == -2;
            join |= m.drain >= 0 && m.source == -2;
            return;
        }
        var t = arc.next();
        int j = t.getKey();
        var c = columns[j];
        if (c != null && c.missing > 0) { arc.remove(); return; }
        // Rows are visited in demand order. Remember just one required
        // coproduct per column. Missing an implication is safe, counting
        // only the selected producers in its denominator would not be.
        if (product != null) {
            if (c != null && c.product != null && c.product.required)
                c.product.observe(m, m.refund(j).subtract(t.getValue()));
            if (t.getValue().signum() > 0) {
                product.sources++;
                if (c != null && (c.product == null || !c.product.required)) c.product = product;
            }
        }
        if (item == 0) targetLot = targetLot.max(t.getValue());
        else if (!m.raw && !m.perPush && m.key != null) {
            // No column was needed if every incident material was already
            // supplied. Its positive receipts can be prepaid for many turns.
            if (c == null && m.fundedRow && t.getValue().signum() > 0) {
                prepaid = prepaid.max(m.available(stock).divide(t.getValue()));
            }
            // Index the surviving arcs here, rather than traversing the
            // entire matrix a second time to find private conversions.
            if (t.getValue().signum() > 0) m.source = m.source == -1 ? j : -2;
            if (t.getValue().signum() < 0) {
                m.drain = m.drain == -1 ? j : -2;
                if (m.paysRefund) {
                    var h = m.refund(j);
                    m.leastRefund = m.leastRefund == null ? h : m.leastRefund.min(h);
                    m.mostRefund = m.mostRefund.max(h);
                }
            }
        }
    }

    boolean preferLinkedLots() { return indexed && pairs != 0 && rows.size() > columns.length; }

    enum Deferral { NONE, POOLS, RECURRING_POOLS, WORKING }

    // Eliminating one stocked row couples pairs of incident columns.
    // First price without working stocks if just one pivot can touch the
    // whole matrix, or on a long underfunded horizon. At lower pressure
    // skip only shared pools, keeping all private credit. A failed price
    // check on the sparse stock point favors the original inequalities.
    Deferral deferral(BigInteger amount, boolean includePools) {
        return deferral(amount, includePools, false);
    }

    Deferral deferral(BigInteger amount, boolean includePools, boolean recurringOnly) {
        if (!indexed || !split || !join || widestPool == 0) return Deferral.NONE;
        var turns = amount.subtract(ONE).divide(targetLot).add(ONE);
        boolean shortStock = prepaid.compareTo(turns) < 0;
        boolean recurring = turns.compareTo(valueOf(columns.length)) >= 0;
        if (recurringOnly && !recurring) return Deferral.NONE;
        if (widestPool * (widestPool - 1) >= incidences || shortStock && (pairs >= incidences || recurring))
            return Deferral.WORKING;
        if (includePools && (pairs >= incidences || shortStock && pairs >= (long) rows.size() + columns.length))
            return recurring ? Deferral.RECURRING_POOLS : Deferral.POOLS;
        return Deferral.NONE;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
