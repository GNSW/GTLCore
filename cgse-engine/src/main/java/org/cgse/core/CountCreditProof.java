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
 * The cheap proof fixes target and raw prices and gives all other stock
 * zero value. When several intermediates are prepaid, the inventory proof
 * instead includes the initial marking in the linear inequalities.
 *
 * Active columns of an attaining plan must be tight. This helps find a
 * small support, but is not needed to verify the certificate. The final
 * scan checks even unused columns. Failure says nothing about feasibility.
 */
final class CountCreditProof<K> implements AutoCloseable {
    private enum Phase { INDEX, TERMS, PROPAGATE, CLEAR, FIX, INVENTORY, PROJECT, BUILD, SOLVE, CHECK, DONE }

    private record Term(int material, BigInteger net, Term next) {}

    private static final class Row {
        Term first;
        int outputs, inputs, single;
        BigInteger known = ZERO;
        // Leave the original term lists intact for the final check.
        // A root owns a flat list of absorbed rows. Only an untouched
        // row may be absorbed, so the representative is one hop away.
        Row root, joined;
        boolean mobile, tight;
        Link incoming;
        Row next, back;

        boolean pending() { return outputs != 0 || known.signum() > 0; }
        boolean retained() { return root == null ? pending() : root == this; }
    }

    private record Link(Row row, int variable, BigInteger coefficient, Link previous) {}

    private final PlanningBudget budget;
    private final List<BalancedFlow.Material<K>> order;
    private final Map<K, Long> stock;
    private final BigInteger[] point;
    private final int raw;
    private Row[] rows;
    private BigInteger goal, purchase;
    private BitSet surplus;
    private BitSet dirty;
    private BigInteger[] fee;
    private CountDualTableau tableau;
    private long memory;
    private Phase phase = Phase.INDEX;
    private int index, fixing, nextDirty;
    private boolean success, reverse;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private Term term;
    private ExactRational value;
    private ExactRational[] lifted;
    private Row joined;
    private Link inverse;
    private Row roots, deferred, frontier;

    CountCreditProof(List<BalancedFlow.Material<K>> order, int raw, Map<K, Long> stock, BigInteger amount,
                     BigInteger debt, BigInteger[] point, PlanningBudget budget) {
        this(order, raw, stock, amount, debt, point, budget, false);
    }

    /** With nonnegative prices, a unit raw price and all other purchases free,
     * goal * p[target] >= sum(initial[i] * p[i]) + debt is a lower bound
     * on this purchase. Only the original columns and this inequality are
     * used for verification, even if stock-flow preprocessing folded rows. */
    static <K> CountCreditProof<K> withInventory(List<BalancedFlow.Material<K>> order, int raw,
                                                 Map<K, Long> stock, BigInteger amount, BigInteger debt,
                                                 BigInteger[] point, PlanningBudget budget) {
        return new CountCreditProof<>(order, raw, stock, amount, debt, point, budget, true);
    }

    private CountCreditProof(List<BalancedFlow.Material<K>> order, int raw, Map<K, Long> stock, BigInteger amount,
                             BigInteger debt, BigInteger[] point, PlanningBudget budget, boolean inventory) {
        this.budget = budget;
        this.order = order;
        this.stock = stock;
        this.raw = raw;
        this.point = point;
        var wanted = amount.subtract(PlanningInventory.exactAmount(stock, order.get(0).key));
        int n = point.length + (inventory ? 1 : 0);
        if (wanted.signum() <= 0 || n < 0 || !reserve(1536L + 96L * order.size() + 256L * n)) {
            phase = Phase.DONE;
            return;
        }
        rows = new Row[n];
        dirty = new BitSet(point.length);
        fee = new BigInteger[order.size()];
        if (inventory) {
            goal = amount;
            purchase = debt;
            fee[raw] = ONE;
            rows[point.length] = new Row();
        } else {
            fee[0] = PlanningInventory.exactAmount(stock, order.get(raw).key).add(debt);
            fee[raw] = wanted;
        }
    }

    // An attained lower bound must value every leftover intermediate
    // at zero. This is only support selection: the independently checked
    // inventory inequality and all inactive columns still have to pass.
    void tightSupport(BitSet surplus) {
        this.surplus = surplus;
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
            case INVENTORY -> inventory();
            case PROJECT -> project();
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
        // Only active competing lots suppress a price in the sparse
        // trial. A dormant route can carry the same marginal cost as a
        // selected one. Every physical column is still checked.
        if (m.perPush || m.raw && index != raw || surplus != null && surplus.get(index) ||
                goal == null && index != 0 && index != raw && m.key != null &&
                        (m.competingLots || PlanningInventory.exactAmount(stock, m.key).signum() > 0)) {
            if (index == raw || index == 0) { phase = Phase.DONE; return; }
            fee[index++] = ZERO;
            return;
        }
        terms = m.terms.entrySet().iterator();
        phase = Phase.TERMS;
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
        add(r, index, a);
        dirty.set(c);
    }

    private void add(Row r, int index, BigInteger a) {
        r.first = new Term(index, a, r.first);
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
            phase = Phase.INVENTORY;
            return;
        }
        dirty.clear(c);
        nextDirty = c + 1;
        var r = rows[c];
        // Track the final width while scanning dirty rows. Repricing
        // can change the same row several times before propagation ends.
        r.tight = (goal == null || surplus != null) && active(c);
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

    private void inventory() {
        if (index == order.size()) {
            index = 0;
            if (roots == null) phase = Phase.BUILD;
            else phase = Phase.PROJECT;
            return;
        }
        int i = index++;
        if (ZERO.equals(fee[i])) return;
        var m = order.get(i);
        if (goal == null) {
            // Fixed target and raw prices. Every stocked intermediate
            // already has price zero. Unpriced pairs have no stock term.
            if (fee[i] == null && m.terms.size() == 2) linkOffers(i, m);
            return;
        }
        var a = m.key == null ? ZERO : PlanningInventory.exactAmount(stock, m.key);
        if (i == 0) a = a.subtract(goal);
        if (i == raw) a = a.add(purchase);
        if (a.signum() == 0) {
            if (surplus != null && fee[i] == null && m.terms.size() == 2) linkOffers(i, m);
            return;
        }
        if (reserve(96)) add(rows[point.length], i, a);
    }

    // Two opposite occurrences and no opening value. With a > 0,
    // a*p + u <= 0 and -a*p + v <= 0 project to u+v <= 0 when
    // u <= 0 or v >= 0 follows from signs alone. Record which
    // endpoint of the interval to use in the inverse substitution.
    private void linkOffers(int i, BalancedFlow.Material<K> m) {
        var it = m.terms.entrySet().iterator();
        var a = it.next();
        var b = it.next();
        var x = a.getValue();
        if (x.signum() == 0 || !x.negate().equals(b.getValue())) return;
        var left = rows[a.getKey()];
        var right = rows[b.getKey()];
        if (bounded(left, x)) offer(i, x, left, right);
        if (bounded(right, b.getValue())) offer(i, b.getValue(), right, left);
    }

    private static boolean bounded(Row r, BigInteger a) {
        return a.signum() > 0
                ? r.outputs == 1 && r.known.signum() <= 0
                : r.inputs == 1 && r.known.signum() >= 0;
    }

    private void offer(int i, BigInteger a, Row leaf, Row other) {
        if (!reserve(64)) return;
        leaf.mobile = true;
        if (other.incoming == null) {
            other.next = roots;
            roots = other;
        }
        other.incoming = new Link(leaf, i, a, other.incoming);
    }

    // Grow each group outwards from a row which cannot be removed,
    // then cover components with no such anchor. Attach a child only
    // once. The reverse attachment order lifts its price before that
    // price is needed to evaluate the parent.
    private void project() {
        if (frontier == null) {
            boolean first = roots != null;
            Row r = first ? roots : deferred;
            if (r == null) { phase = Phase.BUILD; return; }
            if (first) roots = r.next;
            else deferred = r.next;
            if (r.root != null) return;
            if (first && r.mobile) {
                r.next = deferred;
                deferred = r;
                return;
            }
            frontier = r;
            frontier.back = null;
        }
        if (frontier.incoming == null) {
            frontier = frontier.back;
            return;
        }
        var edge = frontier.incoming;
        frontier.incoming = edge.previous;
        if (edge.row.root != null) return;
        join(edge, frontier);
        if (edge.row.incoming != null) {
            edge.row.back = frontier;
            frontier = edge.row;
        }
    }

    private void join(Link edge, Row other) {
        if (lifted == null) {
            if (!reserve(32L + 8L * fee.length)) return;
            lifted = new ExactRational[fee.length];
        }
        if (!reserve(768)) return;
        var leaf = edge.row;
        lifted[edge.variable] = ExactRational.ZERO;
        inverse = new Link(leaf, edge.variable, edge.coefficient, inverse);
        Row root = other.root == null ? other : other.root;
        leaf.root = root;
        root.root = root;
        leaf.joined = root.joined;
        root.joined = leaf;
        root.known = root.known.add(leaf.known);
    }

    private void build() {
        // Complementary slackness on an attaining mix: each positive-run
        // column must preserve value. Enforce that locally, also on a sum
        // of tight rows. This avoids pivoting on one dense stock row which
        // couples unrelated prices. CHECK still tests the stock inequality
        // and the original columns independently, including unused ones.
        if (index == (surplus == null ? rows.length : point.length)) {
            index = 0;
            phase = tableau == null ? Phase.CHECK : Phase.SOLVE;
            return;
        }
        if (term == null) {
            var r = rows[index];
            if (r == null || !r.retained()) { index++; return; }
            joined = r.joined;
            if (tableau == null) tableau = CountDualTableau.prices(order.size(), budget);
            if (!tableau.begin(reverse ? r.known : r.known.negate())) { phase = Phase.DONE; return; }
            term = r.first;
        }
        int i = term.material;
        if (fee[i] == null && (lifted == null || lifted[i] == null)) {
            var a = reverse ? term.net : term.net.negate();
            boolean stored = rows[index].joined == null ? tableau.term(i, a) : tableau.priceTerm(i, a);
            if (!stored) { phase = Phase.DONE; return; }
        }
        term = term.next;
        if (term == null && joined != null) {
            term = joined.first;
            joined = joined.joined;
        } else if (term == null) {
            tableau.end();
            reverse = !reverse && rows[index].tight;
            if (!reverse) index++;
        }
    }

    // Substitute in reverse order. Each removed price is initially
    // zero, so evaluating its leaf gives just the other terms. Once
    // lifted, recheck every original inequality, including the leaves.
    private void check() {
        if (index == rows.length) {
            success = true;
            phase = Phase.DONE;
            return;
        }
        if (term == null) {
            var r = inverse == null ? rows[index] : inverse.row;
            if (r == null || r.root == null && !r.pending()) { index++; return; }
            term = r.first;
            value = ExactRational.ZERO;
        }
        try {
            int i = term.material;
            var price = fee[i] != null ? ExactRational.of(fee[i])
                    : lifted != null && lifted[i] != null ? lifted[i] : tableau.price(i);
            if (price.numerator().signum() < 0) { phase = Phase.DONE; return; }
            value = value.add(price.multiply(ExactRational.of(term.net)));
            term = term.next;
            if (term == null && inverse != null) {
                lifted[inverse.variable] = value.negate().divide(ExactRational.of(inverse.coefficient));
                inverse = inverse.previous;
            } else if (term == null) {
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
