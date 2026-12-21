// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * A dual certificate for one terminal on a closed balance. A recipe can
 * distribute value among several outputs. Every physical column, including
 * every allowed slot binding, must have nonpositive net output value.
 * Price the target at (initial raw + debt) and the raw at the unsatisfied
 * target quantity. All other initial resources must be free. Summing
 * the column inequalities then shows that one less raw cannot suffice.
 *
 * Active columns of an attaining plan must be tight. This helps find a
 * small support, but is not needed to verify the certificate. The final
 * scan checks even unused columns. Failure says nothing about feasibility.
 */
final class CountCreditProof<K> implements AutoCloseable {
    private enum Phase { INDEX, TERMS, PROPAGATE, CLEAR, FIX, BUILD, SOLVE, CHECK, DONE }

    private record Term(int material, BigInteger net, Term next) {}

    private static final class Row {
        Term first;
        int outputs, inputs, single;
        BigInteger known = ZERO;
    }

    private final PlanningBudget budget;
    private final List<BalancedFlow.Material<K>> order;
    private final Map<K, Long> stock;
    private final BigInteger[] point;
    private final int raw;
    private Row[] rows;
    private BitSet dirty;
    private BigInteger[] fee;
    private CountDualTableau tableau;
    private long memory;
    private Phase phase = Phase.INDEX;
    private int index, producers, fixing, nextDirty;
    private boolean bulk, success;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private Term term;
    private ExactRational value;

    CountCreditProof(List<BalancedFlow.Material<K>> order, int raw, Map<K, Long> stock, BigInteger amount,
                     BigInteger debt, BigInteger[] point, PlanningBudget budget) {
        this.budget = budget;
        this.order = order;
        this.stock = stock;
        this.raw = raw;
        this.point = point;
        var wanted = amount.subtract(PlanningInventory.exactAmount(stock, order.get(0).key));
        if (wanted.signum() <= 0 || !reserve(1536L + 96L * order.size() + 256L * point.length)) {
            phase = Phase.DONE;
            return;
        }
        rows = new Row[point.length];
        dirty = new BitSet(point.length);
        fee = new BigInteger[order.size()];
        fee[0] = PlanningInventory.exactAmount(stock, order.get(raw).key).add(debt);
        fee[raw] = wanted;
    }

    private boolean reserve(long n) {
        if (!budget.tryReserve(n)) {
            phase = Phase.DONE;
            return false;
        }
        memory += n;
        return true;
    }

    boolean proved() { return success; }

    // The caller charges every advance and owns the search allowance.
    void advance() {
        switch (phase) {
            case INDEX -> index();
            case TERMS -> insert();
            case PROPAGATE -> propagate();
            case CLEAR -> clear();
            case FIX -> fix();
            case BUILD -> build();
            case SOLVE -> {
                if (!tableau.step()) return;
                if (!tableau.attained()) { phase = Phase.DONE; return; }
                index = 0;
                phase = Phase.CHECK;
            }
            case CHECK -> check();
            default -> throw new IllegalStateException();
        }
    }

    boolean done() { return phase == Phase.DONE; }
    boolean solving() { return phase == Phase.SOLVE; }

    private boolean active(int c) { return point[c] != null && point[c].signum() > 0; }

    private void index() {
        if (index == order.size()) {
            phase = Phase.PROPAGATE;
            return;
        }
        var m = order.get(index);
        if (terms == null) {
            if (m.perPush || m.raw && index != raw ||
                    index != 0 && index != raw && m.key != null &&
                            PlanningInventory.exactAmount(stock, m.key).signum() > 0) {
                if (index == raw || index == 0) { phase = Phase.DONE; return; }
                fee[index++] = ZERO;
                return;
            }
            producers = 0;
            bulk = false;
            terms = m.terms.entrySet().iterator();
        }
        if (terms.hasNext()) {
            var e = terms.next();
            if (e.getValue().signum() > 0) {
                if (active(e.getKey())) producers++;
                if (!e.getValue().equals(ONE)) bulk = true;
            }
            return;
        }
        // A dormant route can carry the same marginal cost as the chosen
        // one. With R -> T and R -> X -> T, fixing X to zero makes the
        // unused X -> T look free. Only suppress competing active bulk
        // exchanges in this sparse trial. Every column is still checked.
        if (m.key != null && index != raw && index != 0 && producers > 1 && bulk) {
            fee[index++] = ZERO;
            terms = null;
        } else {
            terms = m.terms.entrySet().iterator();
            phase = Phase.TERMS;
        }
    }

    private void insert() {
        if (!terms.hasNext()) {
            index++;
            terms = null;
            phase = Phase.INDEX;
            return;
        }
        var e = terms.next();
        var a = e.getValue();
        if (a.signum() == 0 || !reserve(64)) return;
        int c = e.getKey();
        var r = rows[c];
        if (r == null) rows[c] = r = new Row();
        r.first = new Term(index, a, r.first);
        dirty.set(c);
        if (fee[index] != null) r.known = r.known.add(a.multiply(fee[index]));
        else {
            if (a.signum() > 0) r.outputs++;
            else r.inputs++;
            r.single ^= index;
        }
    }

    // Each price is fixed at most once. Wake only incident columns.
    private void propagate() {
        int c = dirty.nextSetBit(nextDirty);
        if (c < 0 && nextDirty > 0) c = dirty.nextSetBit(0);
        if (c < 0) {
            index = 0;
            phase = Phase.BUILD;
            return;
        }
        dirty.clear(c);
        nextDirty = c + 1;
        var r = rows[c];
        int sign = r.known.signum();
        if (r.inputs == 0 && sign > 0 || r.outputs == 0 && sign < 0 && active(c)) {
            phase = Phase.DONE;
        } else if (r.outputs + r.inputs > 0 && sign == 0 && (r.inputs == 0 || active(c) && r.outputs == 0)) {
            // A column with no payment forces all output prices to
            // zero. On the tight face the converse holds as well.
            term = r.first;
            phase = Phase.CLEAR;
        } else if (active(c) && r.inputs + r.outputs == 1) {
            int i = r.single;
            var qr = r.known.negate().divideAndRemainder(order.get(i).terms.get(c));
            // Leave fractional prices to the rational dictionary.
            if (qr[1].signum() == 0) pin(i, qr[0]);
        }
    }

    private void clear() {
        if (term == null) { phase = Phase.PROPAGATE; return; }
        int i = term.material;
        term = term.next;
        if (fee[i] == null) pin(i, ZERO);
    }

    private void pin(int i, BigInteger price) {
        if (price.signum() < 0) { phase = Phase.DONE; return; }
        if (price.bitLength() > 128 && !reserve(64L + (price.bitLength() >>> 3))) return;
        fee[i] = price;
        fixing = i;
        terms = order.get(i).terms.entrySet().iterator();
        phase = Phase.FIX;
    }

    private void fix() {
        if (!terms.hasNext()) {
            terms = null;
            phase = term == null ? Phase.PROPAGATE : Phase.CLEAR;
            return;
        }
        var e = terms.next();
        var a = e.getValue();
        if (a.signum() == 0) return;
        int c = e.getKey();
        var r = rows[c];
        if (a.signum() > 0) r.outputs--;
        else r.inputs--;
        r.single ^= fixing;
        if (fee[fixing].signum() > 0) {
            if (fee[fixing].bitLength() > 128 && !reserve(64L + (fee[fixing].bitLength() >>> 3))) return;
            r.known = r.known.add(a.multiply(fee[fixing]));
        }
        dirty.set(c);
    }

    private void build() {
        if (index == rows.length) {
            index = 0;
            phase = tableau == null ? Phase.CHECK : Phase.SOLVE;
            return;
        }
        if (term == null) {
            var r = rows[index];
            if (r == null || r.outputs == 0 && r.known.signum() <= 0) { index++; return; }
            if (tableau == null) tableau = CountDualTableau.prices(order.size(), budget);
            if (!tableau.begin(r.known.negate())) { phase = Phase.DONE; return; }
            term = r.first;
        }
        if (fee[term.material] == null && !tableau.term(term.material, term.net.negate())) {
            phase = Phase.DONE;
            return;
        }
        term = term.next;
        if (term == null) {
            tableau.end();
            index++;
        }
    }

    private void check() {
        if (index == rows.length) {
            success = true;
            phase = Phase.DONE;
            return;
        }
        if (term == null) {
            var r = rows[index];
            if (r == null || r.outputs == 0 && r.known.signum() <= 0) { index++; return; }
            term = r.first;
            value = ExactRational.ZERO;
        }
        try {
            int i = term.material;
            var price = fee[i] == null ? tableau.price(i) : ExactRational.of(fee[i]);
            if (price.numerator().signum() < 0) { phase = Phase.DONE; return; }
            value = value.add(price.multiply(ExactRational.of(term.net)));
            term = term.next;
            if (term == null) {
                if (value.numerator().signum() > 0) phase = Phase.DONE;
                index++;
            }
        } catch (ExactRational.PrecisionLimit tooWide) {
            phase = Phase.DONE;
        }
    }

    @Override public void close() {
        if (tableau != null) tableau.close();
        budget.release(memory);
        memory = 0;
    }
}
