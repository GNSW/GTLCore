// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.IntPredicate;

/** Sparse half sums of tight signed pairs. Only checked implications enter the count model. */
final class CountZeroHalfCuts implements AutoCloseable {
    private static final class Node {
        final List<Edge> edges = new ArrayList<>();
        final int id;
        Node parent;
        Edge from;
        int depth;
        boolean color;
        Node(int id) { this.id = id; }
    }
    private record Edge(Node a, Node b, int source, boolean flip) {}

    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower;
    private final IntPredicate half;
    private final Map<Integer, Node> nodes = new LinkedHashMap<>();
    private final ArrayDeque<Node> queue = new ArrayDeque<>();
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final Set<ExactLinearProgram.Constraint> known = new HashSet<>();
    // Indices are signed columns. Only opposite signs may cancel each other.
    private final Map<Integer, List<Integer>> incident = new HashMap<>();
    private Iterator<Node> roots;
    private int row, edge, demand, combinations;
    private long work, memory, scratch, retained;
    private Iterator<Map.Entry<Integer, BigInteger>> scanning;
    private int first, second, sign;
    private BigInteger offset;
    private boolean complete;
    private Node left, right, deferred;
    private Sum sum;
    private BitSet neighbors;
    private int next;

    static CountZeroHalfCuts pairs(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                   BigInteger[] upper, PlanningBudget budget) {
        if (lower.length < 2 || lower.length > CountProof.MAX_VARIABLES || rows.size() < 2) return null;
        return new CountZeroHalfCuts(rows, lower, id -> lower[id].signum() == 0 && BigInteger.ONE.equals(upper[id]), budget);
    }

    // Place each selected coordinate half a unit above its lower bound.
    // Other coordinates stay at their actual lower bounds.
    CountZeroHalfCuts(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                      IntPredicate half, PlanningBudget budget) {
        this.rows = rows;
        this.lower = lower;
        this.half = half;
        this.budget = budget;
        reserve(2048L);
    }

    boolean step() {
        if (complete) return true;
        long start = budget.threadTicks();
        try {
            do {
                if (row < rows.size()) {
                    if (index(rows.get(row))) {
                        row++;
                        scanning = null;
                    }
                } else if (sum != null && sum.pending != null) sum.merge();
                else if (left != null) aggregateCycle();
                else if (roots == null || roots.hasNext() || !queue.isEmpty()) forest();
                else if (neighbors != null) reduceDemand();
                else if (!incident.isEmpty() && demand < rows.size()) beginDemand(rows.get(demand++));
                else complete = true;
            } while (!complete && budget.continueTurn());
        } finally { work += charges.add(budget, start); }
        if (complete && !nodes.isEmpty()) budget.note("count_zero_half", "cuts=" + cuts.size() +
                "; combinations=" + combinations + "; columns=" + nodes.size() + "; work=" + work);
        return complete;
    }

    private boolean index(ExactLinearProgram.Constraint input) {
        if (scanning == null) {
            budget.check();
            if (input.terms().size() < 2 || known.contains(input)) return true;
            first = second = -1;
            sign = 0;
            offset = BigInteger.ZERO;
            scanning = input.terms().entrySet().iterator();
        }
        while (scanning.hasNext()) {
            var term = scanning.next();
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int id = term.getKey();
            var value = term.getValue();
            if (half.test(id)) {
                if (second >= 0 || !value.abs().equals(BigInteger.ONE)) return true;
                if (first < 0) first = id;
                else second = id;
                sign += value.signum();
            }
            if (lower[id].signum() != 0) {
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(lower[id].bitLength(), value.bitLength()));
                offset = offset.add(lower[id].multiply(value));
            }
            if (budget.yieldRequested()) return false;
        }
        if (second < 0 || !offset.add(BigInteger.valueOf(sign / 2)).equals(input.upper())) return true;
        long bytes = 224L + (nodes.containsKey(first) ? 0 : 256) + (nodes.containsKey(second) ? 0 : 256);
        if (!reserve(bytes)) return true;
        var left = nodes.computeIfAbsent(Math.min(first, second), Node::new);
        var right = nodes.computeIfAbsent(Math.max(first, second), Node::new);
        var link = new Edge(left, right, row, sign != 0);
        left.edges.add(link);
        right.edges.add(link);
        known.add(input);
        return true;
    }

    // On the translated point, like signs give an odd RHS, unlike signs an
    // even RHS. A non-tree edge with inconsistent color closes precisely a
    // fundamental cycle with odd translated RHS. Each endpoint occurs twice.
    private void forest() {
        budget.check();
        if (roots == null) roots = nodes.values().iterator();
        if (queue.isEmpty()) {
            if (!roots.hasNext()) return;
            Node root = roots.next();
            if (root.parent == null) {
                root.parent = root;
                queue.add(root);
            }
            return;
        }
        Node node = queue.peek();
        var link = node.edges.get(edge++);
        Node other = link.a == node ? link.b : link.a;
        boolean color = node.color ^ link.flip;
        if (other.parent == null) {
            other.parent = node;
            other.from = link;
            other.depth = node.depth + 1;
            other.color = color;
            // Give higher-degree siblings the first opportunity to
            // connect the next layer. Deferring one low-degree neighbor
            // preserves breadth order without sorting dense adjacency lists.
            if (deferred == null) deferred = other;
            else if (deferred.edges.size() < other.edges.size()) queue.add(other);
            else {
                queue.add(deferred);
                deferred = other;
            }
        } else if (link.a == node && other.color != color && !clique(link)) {
            left = node;
            right = other;
            combinations++;
            sum = new Sum();
            sum.add(rows.get(link.source));
        }
        if (edge == node.edges.size()) {
            queue.remove();
            edge = 0;
            if (deferred != null) {
                queue.add(deferred);
                deferred = null;
            }
        }
    }

    // CountCliques covers triangles on three consistent signed literals.
    // An extra bound premise changes the scope and needs separate replay.
    private boolean clique(Edge edge) {
        var a = edge.a;
        var b = edge.b;
        if (a.parent != b.parent || a.from == null || b.from == null) return false;
        var ab = rows.get(edge.source).terms();
        var ac = rows.get(a.from.source).terms();
        var bc = rows.get(b.from.source).terms();
        return ab.size() == 2 && ac.size() == 2 && bc.size() == 2 &&
                ab.get(a.id).equals(ac.get(a.id)) && ab.get(b.id).equals(bc.get(b.id)) &&
                ac.get(a.parent.id).equals(bc.get(a.parent.id));
    }

    private void aggregateCycle() {
        if (left == right) {
            sum.halve();
            left = right = null;
            clearSum();
        } else if (left.depth >= right.depth) {
            sum.add(rows.get(left.from.source));
            left = left.parent;
        } else {
            sum.add(rows.get(right.from.source));
            right = right.parent;
        }
    }

    // A cycle capacity may cancel several terms of a demand. Visit only
    // capacities touching this residual, in order of verified discovery.
    private void beginDemand(ExactLinearProgram.Constraint row) {
        budget.check();
        if (row.terms().size() < 2) return;
        for (var term : row.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (!incident.containsKey(opposite(term))) continue;
            if (!workspace(96L + 8L * ((cuts.size() + 63L) / 64))) return;
            neighbors = new BitSet(cuts.size());
            next = 0;
            sum = new Sum();
            sum.add(row);
            return;
        }
    }

    private static int opposite(Map.Entry<Integer, BigInteger> term) {
        return 2 * term.getKey() + (term.getValue().signum() > 0 ? 0 : 1);
    }

    private void follow(Map.Entry<Integer, BigInteger> term) {
        var ids = incident.get(opposite(term));
        if (ids == null) return;
        for (int index : ids) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (index >= next) neighbors.set(index);
        }
    }

    private void reduceDemand() {
        budget.check();
        int index = neighbors.nextSetBit(next);
        if (index >= 0 && sum.terms.size() > 1) {
            next = index + 1;
            var capacity = cuts.get(index);
            if (sum.reduce(capacity) && !complete)
                for (var term : capacity.terms().entrySet()) follow(term);
            return;
        }
        if (sum.terms.size() <= 1 && sum.axioms.size() > 1) {
            var raw = new ExactLinearProgram.Constraint(sum.terms, sum.rhs);
            BigInteger divisor = sum.terms.isEmpty() ? BigInteger.ONE : raw.coefficientGcd();
            sum.submit(CountReduction.normalize(raw), divisor, false);
        }
        neighbors = null;
        clearSum();
    }

    private final class Sum {
        private Iterator<Map.Entry<Integer, BigInteger>> pending;
        private final TreeMap<Integer, BigInteger> terms = new TreeMap<>();
        private final List<CountProof.Row> axioms = new ArrayList<>();
        private final Map<Integer, BigInteger> weights = new LinkedHashMap<>();
        private BigInteger rhs = BigInteger.ZERO;

        void add(ExactLinearProgram.Constraint row) {
            budget.check();
            if (!workspace(512L + 384L * row.terms().size())) return;
            weights.put(axioms.size(), BigInteger.ONE);
            axioms.add(CountProof.row(row));
            rhs = rhs.add(row.upper());
            pending = row.terms().entrySet().iterator();
            merge();
        }

        void merge() {
            while (pending.hasNext()) {
                budget.check();
                var term = pending.next();
                terms.merge(term.getKey(), term.getValue(), BigInteger::add);
                if (neighbors != null) follow(term);
                if (budget.yieldRequested()) return;
            }
            pending = null;
        }

        void halve() {
            if (!workspace(1024L + 896L * terms.size())) return;
            var result = new LinkedHashMap<Integer, BigInteger>();
            for (var term : terms.entrySet()) {
                budget.check();
                int id = term.getKey();
                var coefficient = term.getValue();
                // Every half-valued column occurs twice. An odd coefficient
                // on another column needs the actual -x <= -lower premise.
                if (coefficient.testBit(0)) {
                    if (half.test(id)) return;
                    weights.put(axioms.size(), BigInteger.ONE);
                    axioms.add(new CountProof.Row(Map.of(id, BigInteger.ONE.negate()), lower[id].negate()));
                    rhs = rhs.subtract(lower[id]);
                }
                var value = coefficient.shiftRight(1);
                if (value.signum() != 0) result.put(id, value);
            }
            if (rhs.testBit(0)) submit(new ExactLinearProgram.Constraint(result, rhs.shiftRight(1)), BigInteger.TWO, true);
        }

        boolean reduce(ExactLinearProgram.Constraint capacity) {
            if (capacity.terms().size() >= 2L * terms.size()) return false;
            int cancelled = 0, added = 0;
            BigInteger numerator = null, denominator = null;
            for (var term : capacity.terms().entrySet()) {
                budget.check();
                BigInteger coefficient = terms.get(term.getKey());
                if (coefficient == null) { added++; continue; }
                if (coefficient.signum() * term.getValue().signum() >= 0) continue;
                cancelled++;
                if (numerator == null) {
                    numerator = coefficient.abs();
                    denominator = term.getValue().abs();
                } else if (!coefficient.abs().multiply(denominator).equals(term.getValue().abs().multiply(numerator))) return false;
            }
            if (added >= cancelled) return false;
            var gcd = numerator.gcd(denominator);
            var scale = denominator.divide(gcd);
            var add = numerator.divide(gcd);
            // Equal opposite ratios cancel together. Strictly fewer
            // entering terms guarantee a support decrease before mutation.
            long words = (Math.max(scale.bitLength(), add.bitLength()) + 63L) / 64;
            long growth = scale.equals(BigInteger.ONE) ? 0 : 8L * words * (terms.size() + (long) weights.size());
            if (!workspace(512L + growth + (256L + 8L * words) * capacity.terms().size())) return false;
            if (!scale.equals(BigInteger.ONE)) {
                terms.replaceAll((id, value) -> multiply(value, scale));
                weights.replaceAll((id, value) -> multiply(value, scale));
            }
            for (var term : capacity.terms().entrySet()) {
                BigInteger adjustment = multiply(term.getValue(), add);
                terms.merge(term.getKey(), adjustment, (a, b) -> {
                    BigInteger value = a.add(b);
                    return value.signum() == 0 ? null : value;
                });
            }
            weights.put(axioms.size(), add);
            axioms.add(CountProof.row(capacity));
            rhs = rhs.multiply(scale).add(capacity.upper().multiply(add));
            return true;
        }

        private BigInteger multiply(BigInteger value, BigInteger factor) {
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(value.bitLength(), factor.bitLength()));
            return value.multiply(factor);
        }

        void submit(ExactLinearProgram.Constraint row, BigInteger divisor, boolean capacity) {
            if (known.contains(row)) return;
            var proof = new CountProof.Derivation(capacity ? "zero_half_parity" : "zero_half_sparse_demand",
                    lower.length, axioms, List.of(new CountProof.Combination(weights, divisor, CountProof.row(row))));
            if (CountProof.replay(proof, budget, CountProof::verify) != CountProof.Verdict.VERIFIED) return;
            long bytes = 192L + 128L * row.terms().size() + (row.upper().bitLength() + 7L) / 8;
            for (var coefficient : row.terms().values()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                bytes += (coefficient.bitLength() + 7L) / 8;
            }
            if (!reserve(bytes + 128L + (capacity ? 160L * row.terms().size() : 0))) return;
            retained += bytes;
            if (capacity) {
                for (var term : row.terms().entrySet()) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    incident.computeIfAbsent(opposite(term) ^ 1, ignored -> new ArrayList<>()).add(cuts.size());
                }
            }
            cuts.add(row);
            known.add(row);
            budget.exportProof(sink -> sink.add(proof));
            if (row.terms().isEmpty() && row.upper().signum() < 0) complete = true;
        }
    }

    private void clearSum() {
        sum = null;
        budget.release(scratch);
        scratch = 0;
    }

    private boolean workspace(long bytes) {
        if (complete || !budget.tryReserveSpare(bytes)) { complete = true; return false; }
        scratch += bytes;
        return true;
    }

    private boolean reserve(long bytes) {
        if (complete || !budget.tryReserveSpare(bytes)) { complete = true; return false; }
        memory += bytes;
        return true;
    }

    List<ExactLinearProgram.Constraint> cuts() { return List.copyOf(cuts); }

    /** Keep the paid row storage with its consuming branch, without a second admission. */
    long transferBytes() {
        if (!complete || retained > memory) throw new IllegalStateException("Incomplete cut transfer");
        long bytes = retained;
        memory -= bytes;
        retained = 0;
        return bytes;
    }

    @Override public void close() {
        clearSum();
        budget.release(memory);
        memory = 0;
    }
}
