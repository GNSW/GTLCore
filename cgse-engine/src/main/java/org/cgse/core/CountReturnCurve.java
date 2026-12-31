// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Separate gross startup requirements from a net stock relaxation.
 *
 * A family of otherwise identical columns consumes one stock in different
 * lots. Replace all uses by the smallest net loss for pricing, keeping just
 * one count n. The inverse calculation below gives the exact stock needed
 * to run those n actions in isolation and restores an attaining allocation.
 * Other inputs, coupled producers and the final order still require replay.
 *
 * The sparse incidence scan also rejects private slot columns, projections
 * and other returned inputs. In particular equal net changes on a second
 * stock do not imply equal physical preconditions there.
 */
final class CountReturnCurve<K> implements AutoCloseable {
    private static final class Tier {
        final int group, column;
        final BigInteger loss, refund, need;
        BigInteger runs = ZERO;

        Tier(int group, int column, BigInteger loss, BigInteger refund) {
            this.group = group;
            this.column = column;
            this.loss = loss;
            this.refund = refund;
            need = loss.add(refund);
        }
    }

    private static final class Group<K> {
        final BalancedFlow.Material<K> row;
        final PriorityQueue<Tier> pending;
        final List<Tier> order = new ArrayList<>();
        Tier lead;
        int width, seen;
        BalancedFlow.Material<K> previous;
        BigInteger rate;
        boolean gain, rejected;

        Group(BalancedFlow.Material<K> row, PlanningBudget budget) {
            this.row = row;
            pending = new PriorityQueue<>((a, b) -> {
                budget.check();
                int cmp = a.need.compareTo(b.need);
                return cmp != 0 ? cmp : Integer.compare(a.column, b.column);
            });
        }

        void observe(BalancedFlow.Material<K> m, int j, BigInteger coefficient) {
            if (m == row || rejected) return;
            if (previous != m) {
                if (previous != null && seen != width) rejected = true;
                seen = 0;
                previous = m;
                rate = coefficient;
            }
            seen++;
            if (m.key == null || m.projected || m.perPush || coefficient.signum() == 0 ||
                    m.refund(j).signum() != 0 || !rate.equals(coefficient) || !rate.equals(m.support.get(j)))
                rejected = true;
            if (coefficient.signum() > 0) gain = true;
        }
    }

    private enum Phase { SELECT, VERIFY, SORT, IDLE, PRICE, RESET, INVERT, STARTUP, PAYMENT }

    private final List<BalancedFlow.Material<K>> materials, returned;
    private final List<Group<K>> groups = new ArrayList<>();
    private final Map<K, Long> stock;
    private final PlanningBudget budget;
    private final int columns;
    private long memory;
    private Phase phase = Phase.SELECT;
    private Tier[] tiers;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private int index, cursor, candidates, guard;
    private boolean forward;
    private boolean trapped;
    private Group<K> group;
    private Tier best;
    private BigInteger total, left, held, threshold;
    private List<CountDualTableau.Debit> payments;
    private long temporary;

    CountReturnCurve(List<BalancedFlow.Material<K>> materials, List<BalancedFlow.Material<K>> returned,
                     Map<K, Long> stock, int columns, PlanningBudget budget) {
        this.materials = materials;
        this.returned = returned;
        this.stock = stock;
        this.columns = columns;
        this.budget = budget;
    }

    // One charged step per incidence or queue operation. The caller owns
    // the continuation and the charge, including resumption after a pivot.
    boolean compile(CountStockFolding<K> folding) {
        switch (phase) {
            case SELECT -> select(folding);
            case VERIFY -> verify();
            case SORT -> sort();
            default -> throw new IllegalStateException();
        }
        return phase == Phase.IDLE;
    }

    private void select(CountStockFolding<K> folding) {
        if (index == returned.size()) {
            index = 0;
            phase = candidates == 0 ? Phase.IDLE : Phase.VERIFY;
            return;
        }
        var m = returned.get(index);
        if (terms == null) {
            if (m.index <= 0 || m.raw || m.perPush || m.projected || m.drain != -2 ||
                    m.mostRefund.signum() == 0 || m.terms != m.support) { index++; return; }
            long bytes = 768L + 448L * m.terms.size() + (tiers == null ? 8L * columns : 0);
            if (!budget.tryReserve(bytes)) { index++; return; }
            memory += bytes;
            if (tiers == null) tiers = new Tier[columns];
            group = new Group<>(m, budget);
            groups.add(group);
            terms = m.terms.entrySet().iterator();
        }
        if (!terms.hasNext() || group.rejected) {
            if (!group.rejected) candidates++;
            terms = null;
            index++;
            return;
        }
        var term = terms.next();
        if (term.getValue().signum() >= 0) return;
        int j = term.getKey();
        if (tiers[j] != null) {
            var other = groups.get(tiers[j].group);
            if (!other.rejected) candidates--;
            other.rejected = true;
            group.rejected = true;
            return;
        }
        if (group.lead != null && folding != null && folding.gainIndex(j) != folding.gainIndex(group.lead.column)) {
            group.rejected = true;
            return;
        }
        var t = new Tier(groups.size() - 1, j, term.getValue().negate(), m.refund(j));
        tiers[j] = t;
        group.pending.add(t);
        group.width++;
        if (group.lead == null || t.loss.compareTo(group.lead.loss) < 0) group.lead = t;
    }

    private void verify() {
        if (index == materials.size()) { index = 0; phase = Phase.SORT; return; }
        var row = materials.get(index);
        if (terms == null) terms = row.terms.entrySet().iterator();
        if (!terms.hasNext()) { terms = null; index++; return; }
        var t = terms.next();
        var tier = tiers[t.getKey()];
        if (tier == null) return;
        var g = groups.get(tier.group);
        if (g.rejected) return;
        g.observe(row, t.getKey(), t.getValue());
        if (g.rejected && --candidates == 0) {
            terms = null;
            phase = Phase.IDLE;
        }
    }

    private void sort() {
        if (index == groups.size()) { phase = Phase.IDLE; return; }
        var g = groups.get(index);
        if (g.rejected || !g.gain || g.seen != g.width) {
            g.rejected = true;
            index++;
        } else if (g.pending.isEmpty()) {
            g.row.curve = index++;
        } else g.order.add(g.pending.remove());
    }

    boolean omitted(int column) {
        var t = tiers == null ? null : tiers[column];
        if (t == null) return false;
        var g = groups.get(t.group);
        return !g.rejected && g.lead != t;
    }

    BigInteger lift(int column, BigInteger count) {
        var t = tiers == null ? null : tiers[column];
        return t == null || groups.get(t.group).rejected ? count : t.runs;
    }

    void begin() {
        // The previous separator has been copied into the dictionary.
        budget.release(temporary);
        temporary = 0;
        trapped = false;
        index = 0;
        phase = Phase.PRICE;
    }

    boolean mayBeTrapped() { return trapped; }

    boolean price(CountDualTableau tableau, CountStockFolding<K> folding) {
        switch (phase) {
            case PRICE -> {
                if (index == returned.size()) { phase = Phase.IDLE; break; }
                var row = returned.get(index);
                if (row.index <= 0 || row.raw || row.perPush || row.projected ||
                        row.surplus < 0) index++;
                else if (row.curve >= 0) {
                    group = groups.get(row.curve);
                    total = left = tableau.count(group.lead.column);
                    held = ZERO;
                    best = null;
                    cursor = 0;
                    phase = Phase.RESET;
                } else if (row.physicalReturns()) {
                    held = row.available(stock);
                    threshold = row.requiredPeak.compareTo(held) > 0 ? row.requiredPeak : null;
                    guard = -1;
                    terms = row.terms.entrySet().iterator();
                    phase = Phase.STARTUP;
                } else startDrain(row, tableau);
            }
            case RESET -> {
                if (cursor < group.order.size()) group.order.get(cursor++).runs = ZERO;
                else { cursor = 0; phase = Phase.INVERT; }
            }
            case INVERT -> invert(tableau);
            case STARTUP -> startup(returned.get(index), tableau);
            case PAYMENT -> pay(returned.get(index), tableau, folding);
            default -> throw new IllegalStateException();
        }
        return phase == Phase.IDLE;
    }

    // Prepending an action with loss b and refund h to a suffix requiring
    // f units costs b + max(h, f). For h <= f keep the smallest b. The
    // remaining contenders cost at least the next gross input in sorted
    // order. Skip whole runs until that input can compete. This visits
    // O(width) breakpoints even when the delivery count exceeds long.
    private void invert(CountDualTableau tableau) {
        if (left.signum() == 0) {
            var row = group.row;
            var lead = group.lead;
            var available = row.ending(tableau).add(total.multiply(lead.loss));
            if (available.compareTo(held) < 0) {
                // f is increasing: all solutions with at least this count
                // must raise supply to f, regardless of the final split.
                tableau.requirePayment(List.of(new CountDualTableau.Debit(row.surplus, row.stockUnit),
                        new CountDualTableau.Debit(lead.column, lead.loss)), held.subtract(available),
                        lead.column, held);
                phase = Phase.IDLE;
            } else { index++; phase = Phase.PRICE; }
            return;
        }
        var t = cursor == group.order.size() ? null : group.order.get(cursor);
        if (t != null && t.refund.compareTo(held) <= 0) {
            if (best == null || t.loss.compareTo(best.loss) < 0) best = t;
            cursor++;
        } else if (t != null && (best == null || t.need.compareTo(held.add(best.loss)) < 0)) {
            t.runs = t.runs.add(ONE);
            held = t.need;
            left = left.subtract(ONE);
        } else {
            var n = t == null ? left : left.min(t.need.subtract(held).divide(best.loss));
            best.runs = best.runs.add(n);
            held = held.add(n.multiply(best.loss));
            left = left.subtract(n);
        }
    }

    // Before the first firing requiring h units only cheaper firings
    // can add to opening stock. Ignore all intervening losses. Condition
    // this bound on an active catalyst or gain that needs at least h.
    private void startup(BalancedFlow.Material<K> m, CountDualTableau tableau) {
        if (terms.hasNext()) {
            var entry = terms.next();
            if (entry.getValue().signum() < 0) return;
            int j = entry.getKey();
            var refund = m.refund(j);
            if (refund.signum() == 0) return;
            var need = refund.subtract(entry.getValue());
            if (need.compareTo(held) <= 0 || threshold != null && need.compareTo(threshold) >= 0 ||
                    tableau.count(j).signum() == 0) return;
            threshold = need;
            // A common prerequisite holds even if this firing disappears
            // from the next support. Otherwise guard it by its own column.
            guard = need.compareTo(m.requiredPeak) <= 0 ? -1 : j;
        } else if (threshold == null || !startPayment(m, threshold.subtract(held), true)) {
            startDrain(m, tableau);
        }
    }

    // If the actions are not interchangeable, keep all of them. After
    // the last debit returning at least h only smaller refunds can drain
    // those h units. If no such debit fires, the opening stock suffices
    // for the same inequality. Translate physical losses through folding.
    private void startDrain(BalancedFlow.Material<K> m, CountDualTableau tableau) {
        guard = -1;
        terms = null;
        phase = Phase.PRICE;
        if (m.mostRefund.signum() == 0) { index++; return; }
        var ending = m.ending(tableau);
        if (m.physicalReturns() && m.mostRefund.compareTo(ending) > 0) trapped = true;
        threshold = m.mostRefund.min(m.available(stock));
        if (startPayment(m, threshold.subtract(ending), false))
            payments.add(new CountDualTableau.Debit(m.surplus, m.stockUnit));
        else index++;
    }

    private boolean startPayment(BalancedFlow.Material<K> m, BigInteger deficit, boolean forward) {
        long bytes = 256L + 160L * m.terms.size();
        if (deficit.signum() <= 0 || !budget.tryReserve(bytes)) return false;
        this.forward = forward;
        left = deficit;
        temporary = bytes;
        payments = new ArrayList<>();
        terms = m.terms.entrySet().iterator();
        phase = Phase.PAYMENT;
        return true;
    }

    private void pay(BalancedFlow.Material<K> m, CountDualTableau tableau, CountStockFolding<K> folding) {
        if (left.signum() > 0 && terms.hasNext()) {
            var entry = terms.next();
            int j = entry.getKey();
            var delta = entry.getValue();
            if (forward) {
                if (delta.signum() <= 0 || m.refund(j).subtract(delta).compareTo(threshold) >= 0) return;
            } else {
                if (delta.signum() >= 0 || m.refund(j).compareTo(threshold) >= 0) return;
                delta = folding.convert(j, delta.negate());
                j = folding.column(j);
            }
            left = left.subtract(delta.multiply(tableau.count(j)));
            payments.add(new CountDualTableau.Debit(j, delta));
        } else {
            terms = null;
            if (left.signum() > 0) {
                // Without a producer that can fire below the threshold,
                // the first increase to it is impossible. No amount of
                // this action's own returned material can finance it.
                if (forward && guard >= 0 && payments.isEmpty()) tableau.excludeUnfunded(guard);
                else tableau.requirePayment(payments, left, guard, forward ? threshold.subtract(held) : threshold);
                payments = null;
                phase = Phase.IDLE;
            } else {
                budget.release(temporary);
                temporary = 0;
                payments = null;
                if (forward) startDrain(m, tableau);
                else { index++; phase = Phase.PRICE; }
            }
        }
    }

    @Override public void close() {
        budget.release(memory + temporary);
        memory = temporary = 0;
    }
}
