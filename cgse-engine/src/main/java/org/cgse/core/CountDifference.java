// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Active difference rows of an integer domain. Index them during incidence
 * compilation. A label starts at the declared lower bound. A row
 * a(x-y) <= b, a > 0, raises y from x, so only x's changes wake that row.
 * Labels are private search data, never inferred original-model bounds.
 */
final class CountDifference implements AutoCloseable {
    private static final class Vertex {
        final int id;
        final List<Edge> outgoing = new ArrayList<>();
        BigInteger value;
        Edge parent;
        boolean queued;
        int depth;

        Vertex(int id, BigInteger value) { this.id = id; this.value = value; }
    }

    private record Edge(Vertex from, Vertex to, BigInteger weight, BigInteger scale,
                        ExactLinearProgram.Constraint row) {}

    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final Map<Integer, Vertex> nodes = new HashMap<>();
    private final ArrayDeque<Vertex> ready = new ArrayDeque<>();
    private Vertex current, end, walk;
    private int next;
    private long memory;
    private Map<Vertex, Integer> visited;
    private List<CountProof.Row> axioms;
    private List<CountProof.Fraction> weights;
    private CountProof.Certificate proof;

    CountDifference(BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
    }

    /** False only on workspace refusal. Other row shapes stay in LCG. */
    boolean index(ExactLinearProgram.Constraint row) {
        if (row.terms().size() != 2) return true;
        var terms = row.terms().entrySet().iterator();
        var a = terms.next();
        var b = terms.next();
        if (a.getValue().signum() == 0 || !a.getValue().equals(b.getValue().negate())) return true;
        int x = a.getValue().signum() > 0 ? a.getKey() : b.getKey();
        int y = a.getValue().signum() > 0 ? b.getKey() : a.getKey();
        BigInteger scale = a.getValue().abs();
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(row.upper().bitLength(), scale.bitLength()));
        var qr = row.upper().divideAndRemainder(scale);
        if (qr[1].signum() != 0) return true; // The dual replay cannot round a premise.
        long bytes = (memory == 0 ? 512 : 0) + 192L + (qr[0].bitLength() + 7L) / 8 +
                (nodes.containsKey(x) ? 0 : 384L) + (nodes.containsKey(y) ? 0 : 384L);
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        var from = nodes.computeIfAbsent(x, id -> new Vertex(id, lower[id]));
        var to = nodes.computeIfAbsent(y, id -> new Vertex(id, lower[id]));
        from.outgoing.add(new Edge(from, to, qr[0], scale, row));
        if (from.value.subtract(qr[0]).compareTo(to.value) > 0) enqueue(from);
        return true;
    }

    private void enqueue(Vertex v) {
        if (!v.queued) {
            v.queued = true;
            ready.addLast(v);
        }
    }

    boolean ready() { return !ready.isEmpty(); }

    /** One active arc or one predecessor. A missing proof is inconclusive. */
    boolean step() {
        if (walk != null) return explain();
        if (current == null || next == current.outgoing.size()) {
            current = ready.pollFirst();
            if (current == null) return true;
            current.queued = false;
            next = 0;
        }
        var e = current.outgoing.get(next++);
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(current.value.bitLength(), e.weight.bitLength()));
        BigInteger value = current.value.subtract(e.weight);
        var v = e.to;
        if (value.compareTo(v.value) <= 0) return false;
        v.value = value;
        v.parent = e;
        v.depth = current.depth + 1;
        if (v.depth >= nodes.size() || upper[v.id] != null && value.compareTo(upper[v.id]) > 0) {
            end = walk = v;
            visited = new IdentityHashMap<>();
            axioms = new ArrayList<>();
            weights = new ArrayList<>();
        } else if (!v.outgoing.isEmpty()) enqueue(v);
        return false;
    }

    private boolean explain() {
        budget.check();
        var at = visited.putIfAbsent(walk, axioms.size());
        if (at == null && walk.parent != null) {
            if (!budget.tryReserveSpare(320)) return true;
            memory += 320;
            axioms.add(CountProof.row(walk.parent.row));
            weights.add(new CountProof.Fraction(BigInteger.ONE, walk.parent.scale));
            walk = walk.parent.from;
            return false;
        }
        if (at == null) {
            if (upper[end.id] == null) return true;
            axioms.add(new CountProof.Row(Map.of(walk.id, BigInteger.ONE.negate()), lower[walk.id].negate()));
            axioms.add(new CountProof.Row(Map.of(end.id, BigInteger.ONE), upper[end.id]));
            var unit = new CountProof.Fraction(BigInteger.ONE, BigInteger.ONE);
            weights.add(unit);
            weights.add(unit);
        } else if (at != 0) {
            axioms = axioms.subList(at, axioms.size());
            weights = weights.subList(at, weights.size());
        }
        var candidate = new CountProof.Certificate("difference_cycle", lower.length, axioms, List.of(), weights, true);
        if (CountProof.replay(candidate, budget, CountProof::verify) == CountProof.Verdict.VERIFIED) {
            proof = candidate;
            budget.note("count_difference", "checked_negative_cycle; edges=" + axioms.size());
        }
        return true;
    }

    CountProof.Certificate proof() { return proof; }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
