// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Conflict-graph separation with independently checked pair witnesses. */
final class CountCliques implements AutoCloseable {
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final ExactRational[] point;
    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final Set<ExactLinearProgram.Constraint> known = new HashSet<>();
    private final NavigableMap<Integer, Map<Integer, Integer>> graph = new TreeMap<>();
    private final BitSet covered = new BitSet();
    private int cursor, start = -1;
    private long memory;
    private boolean complete;

    CountCliques(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                 ExactRational[] point, PlanningBudget budget) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.point = point;
        this.budget = budget;
        long bytes = 2048L + 256L * lower.length + 96L * rows.size();
        if (!CountProof.supportsClique(lower.length, 3) || !budget.tryReserve(bytes)) complete = true;
        else memory = bytes;
    }

    boolean step() {
        if (complete) return true;
        budget.check();
        if (cursor < rows.size()) {
            known.add(rows.get(cursor));
            compile(cursor++);
            return false;
        }
        var next = graph.higherKey(start);
        if (next == null) {
            budget.note("count_cliques", "complete; cuts=" + cuts.size());
            return complete = true;
        }
        start = next;
        var neighbours = graph.get(start);
        if (covered.get(start) || neighbours.size() < 2) return false;
        List<Integer> clique = new ArrayList<>();
        clique.add(start);
        Set<Integer> available = new TreeSet<>(neighbours.keySet());
        while (!available.isEmpty() && CountProof.supportsClique(lower.length, clique.size() + 1)) {
            int best = -1;
            for (int id : available) {
                budget.check();
                if (best < 0 || score(id).compareTo(score(best)) > 0) best = id;
            }
            clique.add(best);
            available.retainAll(graph.get(best).keySet());
        }
        if (clique.size() < 3) return false;
        // Every vertex of an isolated complete component has the same
        // maximal clique. Verify it once regardless of the starting literal.
        if (clique.stream().allMatch(id -> graph.get(id).size() == clique.size() - 1))
            clique.forEach(covered::set);
        ExactRational activity = ExactRational.ZERO;
        Map<Integer, BigInteger> terms = new TreeMap<>();
        BigInteger bound = BigInteger.ONE;
        for (int literal : clique) {
            int id = literal / 2;
            terms.put(id, (literal & 1) == 1 ? BigInteger.ONE : BigInteger.ONE.negate());
            bound = (literal & 1) == 1 ? bound.add(lower[id]) : bound.subtract(upper[id]);
            if (point != null) activity = activity.add(score(literal));
        }
        var cut = new ExactLinearProgram.Constraint(terms, bound);
        if (point != null && activity.compareTo(ExactRational.ONE) <= 0 || known.contains(cut)) return false;
        long bytes = 256L + 128L * terms.size();
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        if (certify("resource_clique", rows, lower, upper, clique, (a, b) -> graph.get(a).get(b), cut, budget)) {
            known.add(cut);
            cuts.add(cut);
        } else {
            budget.release(bytes);
            memory -= bytes;
        }
        return false;
    }

    /** A pair row can mention coordinates outside the clique. Include
     * every such endpoint and deduplicate repeated original premises. */
    static boolean certify(String scope, List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                           List<Integer> literals, java.util.function.IntBinaryOperator witness,
                           ExactLinearProgram.Constraint cut, PlanningBudget budget) {
        long pairs = (long) literals.size() * (literals.size() - 1) / 2;
        long bytes = 1024L + 16L * lower.length + 96L * pairs;
        if (!budget.tryReserve(bytes)) return false;
        try {
            var local = new HashMap<Integer, Integer>();
            var premises = new ArrayList<CountProof.Row>();
            var witnesses = new ArrayList<Integer>();
            var support = new BitSet();
            for (int i = 0; i < literals.size(); i++) for (int j = i + 1; j < literals.size(); j++) {
                budget.check();
                int index = witness.applyAsInt(literals.get(i), literals.get(j));
                Integer id = local.get(index);
                if (id == null) {
                    var row = rows.get(index);
                    long extra = 256L + 128L * row.terms().size();
                    if (!budget.tryReserve(extra)) return false;
                    bytes += extra;
                    id = premises.size();
                    local.put(index, id);
                    premises.add(CountProof.row(row));
                    for (int key : row.terms().keySet()) {
                        budget.check();
                        support.set(key);
                    }
                }
                witnesses.add(id);
            }
            long extra = 496L * support.cardinality();
            if (!budget.tryReserve(extra)) return false;
            bytes += extra;
            for (int id = support.nextSetBit(0); id >= 0; id = support.nextSetBit(id + 1)) {
                budget.check();
                premises.add(new CountProof.Row(Map.of(id, BigInteger.ONE.negate()), lower[id].negate()));
                if (upper[id] != null) premises.add(new CountProof.Row(Map.of(id, BigInteger.ONE), upper[id]));
            }
            var proof = new CountProof.Clique(scope, lower.length, premises, Arrays.asList(lower),
                    Arrays.asList(upper), literals, witnesses, CountProof.row(cut));
            if (CountProof.replay(proof, budget, CountProof::verify) != CountProof.Verdict.VERIFIED) return false;
            budget.exportProof(sink -> sink.add(proof));
            return true;
        } finally {
            budget.release(bytes);
        }
    }

    private ExactRational score(int literal) {
        if (point == null) return ExactRational.of(BigInteger.valueOf(graph.get(literal).size()));
        return (literal & 1) == 1 ? point[literal / 2].subtract(ExactRational.of(lower[literal / 2])) :
                ExactRational.of(upper[literal / 2]).subtract(point[literal / 2]);
    }

    private record Literal(int index, BigInteger weight) {}

    private void compile(int index) {
        var row = rows.get(index);
        BigInteger minimum = BigInteger.ZERO;
        List<Literal> literals = new ArrayList<>();
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey(), sign = term.getValue().signum();
            if (sign == 0) continue;
            BigInteger endpoint = sign > 0 ? lower[id] : upper[id];
            if (endpoint == null) return;
            minimum = minimum.add(term.getValue().multiply(endpoint));
            if (IntegerBounds.consecutive(lower[id], upper[id]))
                literals.add(new Literal(2 * id + (sign > 0 ? 1 : 0), term.getValue().abs()));
        }
        BigInteger capacity = row.upper().subtract(minimum);
        if (capacity.signum() < 0) return;
        literals.sort((a, b) -> {
            budget.check();
            return b.weight.compareTo(a.weight);
        });
        for (int i = 0; i < literals.size(); i++) for (int j = i + 1; j < literals.size(); j++) {
            budget.check();
            if (literals.get(i).weight.add(literals.get(j).weight).compareTo(capacity) <= 0) break;
            int a = literals.get(i).index, b = literals.get(j).index;
            if (graph.containsKey(a) && graph.get(a).containsKey(b)) continue;
            if (!budget.tryReserve(256L)) return;
            memory += 256L;
            graph.computeIfAbsent(a, unused -> new TreeMap<>()).put(b, index);
            graph.computeIfAbsent(b, unused -> new TreeMap<>()).put(a, index);
        }
    }

    List<ExactLinearProgram.Constraint> cuts() {
        return List.copyOf(cuts);
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
