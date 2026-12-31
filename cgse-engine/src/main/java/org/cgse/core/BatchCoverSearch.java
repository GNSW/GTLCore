// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Minimum cost nonnegative integer cover of one positive demand with
 * unlimited lots from the same feed. The caller pays for, and owns, the
 * input vectors. Each advance examines one lot, label or predecessor.
 */
final class BatchCoverSearch implements AutoCloseable {
    private enum Phase { START, PAIR, EXACT, EDGES, SEARCH, TRACE, DONE }
    private record Label(BigInteger state, BigInteger cost, BigInteger net, Label previous, int source) {}
    private record Edge(BigInteger cost, BigInteger output, int source) {}
    private static final Comparator<Label> ORDER = Comparator.comparing(Label::cost)
            .thenComparing(Label::net).thenComparing(Label::state);
    private final PlanningBudget budget;
    private final List<BigInteger> input = new ArrayList<>(), output = new ArrayList<>();
    private final Map<Integer, BigInteger> counts = new HashMap<>();
    private BigInteger need, single, singleRuns, cutoff, target, modulus, gcd = BigInteger.ZERO;
    private int anchor, at, cheapest;
    private boolean direct, improved, complete;
    private Map<BigInteger, Label> best;
    private TreeSet<Label> queue;
    private Label current;
    private RefillBatchCounts<?> pair;
    private boolean commonRate = true;
    private ExactLots exact;
    private List<Edge> edges;
    private Phase phase = Phase.START;
    private long memory;

    BatchCoverSearch(BigInteger need, PlanningBudget budget) {
        this.need = need;
        this.budget = budget;
    }

    void add(BigInteger a, BigInteger c) {
        int i = input.size();
        input.add(c);
        output.add(a);
        gcd = gcd.gcd(a);
        var runs = CheckedAmounts.ceilDiv(need, a);
        var cost = c.multiply(runs);
        if (single == null || cost.compareTo(single) < 0) {
            single = cost;
            cheapest = i;
            singleRuns = runs;
        }
        int ratio = c.multiply(output.get(anchor)).compareTo(input.get(anchor).multiply(a));
        commonRate &= ratio == 0;
        if (ratio < 0 || ratio == 0 && a.compareTo(output.get(anchor)) < 0) anchor = i;
    }

    /**
     * With cheapest rate p/m, a batch (input c, output a) adds reduced
     * cost m*c-p*a >= 0. Discarding one surplus output adds p. Paths to
     * need mod m lower-bound all covers, since anchor batches add zero.
     * Among equal distances prefer smaller net output. If net <= need,
     * adding (need-net)/m anchors attains the bound. Otherwise the best
     * residue would require negative anchors and we try finite demand states.
     */
    private void start(boolean finite) {
        direct = finite;
        cutoff = direct ? single : single.multiply(modulus).subtract(need.multiply(input.get(anchor)));
        target = direct ? need : need.mod(modulus);
        edges = new ArrayList<>();
        // Allocate only reached residues. Neither modulus nor demand needs to
        // fit in an array index. A finite retry shares the original allowance.
        best = new TreeMap<>();
        queue = new TreeSet<>(ORDER);
        var root = new Label(BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO, null, -1);
        best.put(root.state, root); queue.add(root);
        phase = Phase.EDGES; at = 0;
    }

    private void addEdge(int i) {
        BigInteger a = output.get(i).divide(gcd);
        BigInteger c = direct ? input.get(i) : modulus.multiply(input.get(i)).subtract(input.get(anchor).multiply(a));
        // The ordinary path already evaluates every single recipe. With
        // nonnegative edge costs, no extension can beat this bound.
        if (c.compareTo(cutoff) < 0 && (direct || a.mod(modulus).signum() != 0)) edges.add(new Edge(c, a, i));
    }

    /** Work is charged by the sliced caller, including construction of the input. */
    boolean step() {
        switch (phase) {
            case START -> {
                need = CheckedAmounts.ceilDiv(need, gcd);
                modulus = output.get(anchor).divide(gcd);
                if (single.equals(CheckedAmounts.ceilDiv(need.multiply(input.get(anchor)), modulus)))
                    return keepSingle();
                // Two lots need no residue graph. Reuse the Euclidean
                // reductions from backward expansion. Preserve the single
                // source on ties, regardless of the minimizing counts.
                if (input.size() == 2 &&
                        reserve(1536L + 8L * (need.bitLength() + (long) single.bitLength()))) {
                    pair = new RefillBatchCounts<>(output.get(0).divide(gcd), input.get(0),
                            output.get(1).divide(gcd), input.get(1), need, budget);
                    phase = Phase.PAIR;
                } else if (commonRate && input.size() > 2 && need.compareTo(modulus) > 0 &&
                        reserveArithmetic()) {
                    exact = new ExactLots();
                    phase = Phase.EXACT;
                } else start(need.compareTo(modulus) <= 0);
            }
            case EXACT -> {
                if (!exact.step()) return false;
                releaseGraph();
                if (counts.isEmpty()) start(false);
                else {
                    phase = Phase.DONE;
                    improved = complete = true;
                    return true;
                }
            }
            case PAIR -> {
                if (pair.stepCost() > 1) budget.charge(pair.stepCost() - 1);
                if (!pair.advance()) return false;
                var x = pair.firstCount();
                var y = pair.secondCount();
                var cost = x.multiply(input.get(0)).add(y.multiply(input.get(1)));
                if (cost.equals(single)) return keepSingle();
                counts.put(0, x);
                counts.put(1, y);
                releaseGraph();
                phase = Phase.DONE;
                improved = complete = true;
                return true;
            }
            case EDGES -> {
                addEdge(at++);
                if (at == input.size()) phase = Phase.SEARCH;
            }
            case SEARCH -> {
                if (!advance()) {
                    // A failed allocation leaves the optimum open. In contrast,
                    // an empty queue excludes every strict improvement.
                    if (current == null) return keepSingle();
                    releaseGraph();
                    phase = Phase.DONE;
                    return true;
                }
            }
            case TRACE -> {
                if (current.previous == null) {
                    releaseGraph();
                    phase = Phase.DONE;
                    improved = complete = true;
                    return true;
                }
                if (current.source >= 0) counts.merge(current.source, BigInteger.ONE, BigInteger::add);
                current = current.previous;
            }
            case DONE -> { return true; }
        }
        return false;
    }

    private boolean keepSingle() {
        releaseGraph();
        phase = Phase.DONE;
        counts.put(cheapest, singleRuns);
        complete = true;
        return true;
    }

    boolean improved() { return improved; }
    boolean complete() { return complete; }
    boolean enumerating() { return phase == Phase.EDGES || phase == Phase.SEARCH; }
    BigInteger count(int index) { return counts.getOrDefault(index, BigInteger.ZERO); }

    /**
     * Equal prices make an exact cover optimal. For anchor a and two other
     * lots b,c, solve a*z + b*x + c*y = need. Modulo g=gcd(a,b), all possible
     * y are y0 + stride*t. Then the least nonnegative x is (h + v*t) mod m
     * with m=a/g. Minimize b*x + c*y, leaving nonnegative room for anchors.
     * Try a linear number of supports. A miss leaves the full search intact.
     */
    private final class ExactLots {
        private int second = -1, third = -1;
        private BigInteger b, g, m, inverse, c, y0, stride, h, v;

        boolean step() {
            if (pair != null) {
                if (pair.stepCost() > 1) budget.charge(pair.stepCost() - 1);
                if (!pair.advance()) return false;
                BigInteger t = pair.secondCount();
                pair = null;
                return fit(h.add(v.multiply(t)).mod(m), y0.add(stride.multiply(t)));
            }
            if (second == -1) {
                if (at == output.size()) return true;
                int i = at++;
                if (i == anchor) return false;
                b = output.get(i).divide(gcd);
                if (b.compareTo(need) > 0 || b.mod(modulus).signum() == 0) return false;
                budget.operations(PlanningBudget.Operation.INTEGER, need.bitLength(), 12);
                second = i;
                g = modulus.gcd(b);
                m = modulus.divide(g);
                inverse = b.divide(g).modInverse(m);
                var qr = need.divideAndRemainder(g);
                return qr[1].signum() == 0 && fit(qr[0].multiply(inverse).mod(m), BigInteger.ZERO);
            }
            if (at == output.size()) return true;
            third = at++;
            if (third == anchor) return false;
            c = output.get(third).divide(gcd);
            if (c.equals(b) || c.compareTo(need) > 0 || c.mod(modulus).signum() == 0) return false;
            budget.operations(PlanningBudget.Operation.INTEGER, need.bitLength(), 24);
            var d = g.gcd(c);
            if (need.mod(d).signum() != 0) return false;
            stride = g.divide(d);
            var unit = c.divide(d);
            y0 = stride.equals(BigInteger.ONE) ? BigInteger.ZERO :
                    need.divide(d).multiply(unit.modInverse(stride)).mod(stride);
            var left = need.subtract(c.multiply(y0));
            if (left.signum() < 0) return false;
            h = left.divide(g).multiply(inverse).mod(m);
            if (y0.signum() > 0 && fit(h, y0)) return true;
            v = unit.negate().multiply(inverse).mod(m);
            if (v.signum() == 0) return false;
            // Over one period t < m, the first count in this auxiliary
            // two-lot cover is 1+v-floor((h+v*t)/m), always positive.
            // The price differs from b*x + c*y by a constant. A later
            // period only increases y. Reuse the sliced Euclidean solver.
            pair = new RefillBatchCounts<>(m, b.multiply(m), v, b.multiply(v).add(c.multiply(stride)),
                    m.multiply(v.add(BigInteger.ONE)).subtract(h), budget);
            return false;
        }

        private boolean fit(BigInteger x, BigInteger y) {
            BigInteger left = need.subtract(b.multiply(x));
            if (y.signum() > 0) left = left.subtract(c.multiply(y));
            if (left.signum() < 0) return false;
            var qr = left.divideAndRemainder(modulus);
            if (qr[1].signum() != 0) throw new IllegalStateException("Invalid lot residue");
            counts.put(anchor, qr[0]);
            counts.put(second, x);
            if (y.signum() > 0) counts.put(third, y);
            return true;
        }
    }

    private boolean advance() {
        if (current != null && at < edges.size()) {
            var edge = edges.get(at++);
            var next = current.state.add(edge.output);
            return relax(direct ? next.min(target) : next.mod(modulus), edge.cost, edge.output, edge.source);
        }
        current = queue.pollFirst(); at = 0;
        if (current == null) return false;
        if (current.state.equals(target)) {
            if (!direct) {
                if (current.net.compareTo(need) > 0) { releaseGraph(); start(true); return true; }
                var anchors = need.subtract(current.net).divide(modulus);
                if (anchors.signum() > 0) counts.put(anchor, anchors);
            }
            phase = Phase.TRACE;
            return true;
        }
        if (direct) return true;
        // Discards commute with every batch. Move them all to the end and
        // skip full periods, which can only increase reduced cost.
        var surplus = current.state.subtract(target).mod(modulus);
        return relax(target, input.get(anchor).multiply(surplus), surplus.negate(), -1);
    }

    private boolean relax(BigInteger state, BigInteger cost, BigInteger gain, int source) {
        var distance = current.cost.add(cost);
        if (distance.compareTo(cutoff) >= 0) return true;
        var proposal = new Label(state, distance, current.net.add(gain), current, source);
        Label old = best.get(state);
        if (old != null && ORDER.compare(old, proposal) <= 0) return true;
        if (old == null) {
            if (!reserve(512)) return false;
        } else queue.remove(old);
        best.put(state, proposal); queue.add(proposal);
        return true;
    }

    private boolean reserveArithmetic() {
        long bytes = 4096L + 16L * need.bitLength();
        if (!budget.tryReserveSpare(bytes)) return false;
        memory = bytes;
        return true;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    private void releaseGraph() {
        pair = null;
        exact = null;
        queue = null;
        best = null;
        edges = null;
        current = null;
        budget.release(memory);
        memory = 0;
    }

    @Override public void close() { releaseGraph(); }
}
