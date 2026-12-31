// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Hall filtering of an exact-one / unit-capacity relaxation, with row-sum proofs. */
final class CountHall implements AutoCloseable {

    private record Edge(int variable, int resource) {}

    private final PlanningBudget budget;
    private List<ExactLinearProgram.Constraint> rows;
    private CountHallSupport support;
    private final BigInteger[] lower, upper;
    private BitSet active;
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> capacityCuts = new ArrayList<>();
    private final List<Integer> demands = new ArrayList<>(), capacities = new ArrayList<>();
    private final List<List<Edge>> graph = new ArrayList<>();
    private final List<CountProof.Row> axioms = new ArrayList<>();
    private int[] owner, resource, matched, mates, components;
    private int[] nonnegativeAxioms, zeroAxioms;
    private BitSet reachesFree;
    private long memory, matchingBuilds, augmentations, proofWork, supported, repairs;
    private int group, edge, attempts, matchingGroup;
    private boolean complete, initialized, matchingReady;
    private int[] predecessor, via;

    CountHall(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        long scratch = 1024L + 32L * rows.size() + 8L * lower.length;
        if (!budget.tryReserve(scratch)) complete = true;
        else {
            memory = scratch;
            support = new CountHallSupport(rows, lower, upper, budget);
        }
    }

    boolean step() {
        if (complete) return true;
        if (support != null) {
            if (!support.step()) return false;
            rows = support.rows;
            active = support.variables;
            support = null;
            if (rows.isEmpty()) return finish();
            long bytes = 4096L + 32L * lower.length + 736L * active.cardinality() + 128L * rows.size();
            if (!budget.tryReserve(bytes)) return finish();
            memory += bytes;
        }
        if (!initialized) {
            initialized = true;
            prepare();
            return complete;
        }
        if (!matchingReady) {
            prepareMatching();
            return complete;
        }
        while (group < graph.size() && edge == graph.get(group).size()) {
            group++;
            edge = 0;
        }
        if (group == graph.size()) return finish();
        budget.check();
        var choice = graph.get(group).get(edge++);
        if (upper[choice.variable()].signum() == 0) return false;
        int r = choice.resource();
        // Alternating cycles and paths ending at a FREE resource both
        // support an edge. SCC membership alone is insufficient on a
        // rectangular graph. Parallel variables may share the same edge.
        if (mates[group] == r || components[mates[group]] == components[r] || reachesFree.get(r)) {
            supported++;
            return false;
        }
        int displaced = matched[r];
        matched[mates[group]] = -1;
        matched[r] = -1;
        repairs++;
        BitSet left = new BitSet(), right = new BitSet();
        try {
            if (displaced >= 0 && !augment(displaced, r, left, right))
                certifyMeasured(choice, left, right);
        } finally {
            matched[mates[group]] = group;
            matched[r] = displaced;
        }
        attempts++;
        return false;
    }

    private void certifyMeasured(Edge choice, BitSet left, BitSet right) {
        long before = budget.threadTicks();
        try {
            certify(choice, left, right);
        } finally {
            proofWork += budget.workSince(before);
        }
    }

    private void prepareMatching() {
        if (matchingGroup == 0) {
            Arrays.fill(matched, -1);
            matchingBuilds++;
            predecessor = new int[graph.size()];
            via = new int[graph.size()];
            if (graph.size() > matched.length) {
                BitSet all = new BitSet(), resources = new BitSet();
                all.set(0, graph.size());
                resources.set(0, matched.length);
                certifyMeasured(null, all, resources);
                finish();
                return;
            }
        }
        if (matchingGroup < graph.size()) {
            BitSet left = new BitSet(), right = new BitSet();
            if (!augment(matchingGroup++, -1, left, right)) {
                // A failed augmentation exposes a deficient set. Only
                // its independently verified consequence can be used.
                certifyMeasured(null, left, right);
                finish();
            }
            return;
        }
        matchingReady = true;
        mates = new int[graph.size()];
        for (int r = 0; r < matched.length; r++) if (matched[r] >= 0) mates[matched[r]] = r;

        // Contract matched resource -> group -> alternative resource into one
        // arc. This is only an analysis of the same unit-capacity relaxation.
        var forward = new ArrayList<List<Integer>>();
        var reverse = new ArrayList<List<Integer>>();
        for (int r = 0; r < matched.length; r++) {
            forward.add(new ArrayList<>());
            reverse.add(new ArrayList<>());
        }
        for (int g = 0; g < graph.size(); g++) for (var e : graph.get(g)) {
            budget.check();
            forward.get(mates[g]).add(e.resource());
            reverse.get(e.resource()).add(mates[g]);
        }
        reachesFree = new BitSet();
        var pending = new ArrayDeque<Integer>();
        for (int r = 0; r < matched.length; r++) if (matched[r] < 0) {
            reachesFree.set(r);
            pending.add(r);
        }
        while (!pending.isEmpty()) for (int r : reverse.get(pending.removeFirst())) {
            budget.check();
            if (!reachesFree.get(r)) {
                reachesFree.set(r);
                pending.addLast(r);
            }
        }
        var order = new ArrayList<Integer>();
        BitSet visited = new BitSet();
        for (int r = 0; r < matched.length; r++) visit(r, forward, visited, order);
        components = new int[matched.length];
        Arrays.fill(components, -1);
        for (int i = order.size() - 1; i >= 0; i--) {
            int root = order.get(i);
            if (components[root] >= 0) continue;
            components[root] = root;
            pending.add(root);
            while (!pending.isEmpty()) for (int r : reverse.get(pending.removeFirst())) {
                budget.check();
                if (components[r] < 0) {
                    components[r] = root;
                    pending.addLast(r);
                }
            }
        }
    }

    private void visit(int r, List<List<Integer>> forward, BitSet visited, List<Integer> order) {
        if (visited.get(r)) return;
        var stack = new ArrayDeque<Integer>();
        stack.push(r);
        while (!stack.isEmpty()) {
            int id = stack.pop();
            if (id < 0) {
                order.add(~id);
            } else if (!visited.get(id)) {
                visited.set(id);
                stack.push(~id);
                var next = forward.get(id);
                for (int i = next.size() - 1; i >= 0; i--) {
                    budget.check();
                    if (!visited.get(next.get(i))) stack.push(next.get(i));
                }
            }
        }
    }

    private void prepare() {
        var indices = new HashMap<ExactLinearProgram.Constraint, Integer>();
        int pairs = 0;
        for (int r = 0; r < rows.size(); r++) {
            budget.check();
            var candidate = rows.get(r);
            indices.put(candidate, r);
            if (candidate.terms().size() == 2 && candidate.upper().equals(BigInteger.ONE) &&
                    candidate.terms().values().stream().allMatch(BigInteger.ONE::equals)) pairs++;
            axioms.add(CountProof.row(candidate));
        }
        owner = new int[lower.length];
        resource = new int[lower.length];
        Arrays.fill(owner, -1);
        Arrays.fill(resource, -1);
        for (int r = 0; r < rows.size(); r++) {
            budget.check();
            var row = rows.get(r);
            if (!row.upper().equals(BigInteger.ONE.negate()) || row.terms().size() < 2 ||
                    row.terms().entrySet().stream().anyMatch(e -> !e.getValue().equals(BigInteger.ONE.negate()) || owner[e.getKey()] >= 0))
                continue;
            var opposite = new TreeMap<Integer, BigInteger>();
            for (int id : row.terms().keySet()) opposite.put(id, BigInteger.ONE);
            if (!indices.containsKey(new ExactLinearProgram.Constraint(opposite, BigInteger.ONE))) continue;
            int id = demands.size();
            demands.add(r);
            graph.add(new ArrayList<>());
            row.terms().keySet().forEach(j -> owner[j] = id);
        }
        if (demands.size() < 2) {
            finish();
            return;
        }
        if (pairs > 0) compilePairCapacities(pairs);
        for (int r = 0; r < rows.size(); r++) {
            budget.check();
            var row = rows.get(r);
            if (!row.upper().equals(BigInteger.ONE) || row.terms().isEmpty() ||
                    row.terms().values().stream().anyMatch(c -> !c.equals(BigInteger.ONE)))
                continue;
            int distinct = -1;
            boolean useful = false, overlaps = false;
            for (int j : row.terms().keySet()) {
                budget.check();
                if (owner[j] < 0) continue;
                if (resource[j] >= 0) overlaps = true;
                if (distinct < 0) distinct = owner[j];
                else if (distinct != owner[j]) useful = true;
            }
            if (!useful || overlaps) continue;
            int id = capacities.size();
            capacities.add(r);
            row.terms().keySet().forEach(j -> { if (owner[j] >= 0) resource[j] = id; });
        }
        for (int j = active.nextSetBit(0); j >= 0; j = active.nextSetBit(j + 1)) if (owner[j] >= 0) {
            budget.check();
            if (resource[j] < 0) {
                resource[j] = capacities.size();
                capacities.add(axioms.size());
                axioms.add(new CountProof.Row(Map.of(j, BigInteger.ONE), BigInteger.ONE));
            }
            if (upper[j].signum() != 0) graph.get(owner[j]).add(new Edge(j, resource[j]));
        }
        // Explicit domain axioms also justify dropping outside positive terms.
        nonnegativeAxioms = new int[lower.length];
        zeroAxioms = new int[lower.length];
        Arrays.fill(zeroAxioms, -1);
        for (int j = active.nextSetBit(0); j >= 0; j = active.nextSetBit(j + 1)) {
            nonnegativeAxioms[j] = axioms.size();
            axioms.add(new CountProof.Row(Map.of(j, BigInteger.ONE.negate()), BigInteger.ZERO));
            if (upper[j].signum() == 0) {
                zeroAxioms[j] = axioms.size();
                axioms.add(new CountProof.Row(Map.of(j, BigInteger.ONE), BigInteger.ZERO));
            }
        }
        matched = new int[capacities.size()];
    }

    /** Disjoint complete conflict components are certified unit-capacity resources. */
    private void compilePairCapacities(int pairs) {
        long bytes = 1024L + 128L * active.cardinality() + 256L * pairs;
        if (!budget.tryReserve(bytes)) return;
        try {
            Map<Integer, Map<Integer, Integer>> adjacent = new TreeMap<>();
            for (int r = 0; r < rows.size(); r++) {
                budget.check();
                var row = rows.get(r);
                if (!row.upper().equals(BigInteger.ONE) || row.terms().size() != 2 ||
                        row.terms().values().stream().anyMatch(c -> !c.equals(BigInteger.ONE))) continue;
                var ids = row.terms().keySet().iterator();
                int a = ids.next(), b = ids.next();
                if (owner[a] < 0 || owner[b] < 0 || owner[a] == owner[b] ||
                        lower[a].signum() != 0 || lower[b].signum() != 0 ||
                        !BigInteger.ONE.equals(upper[a]) || !BigInteger.ONE.equals(upper[b])) continue;
                adjacent.computeIfAbsent(a, unused -> new TreeMap<>()).put(b, r);
                adjacent.computeIfAbsent(b, unused -> new TreeMap<>()).put(a, r);
            }
            var visited = new BitSet();
            for (int root : adjacent.keySet()) {
                if (visited.get(root)) continue;
                var component = new ArrayList<Integer>();
                var pending = new ArrayDeque<Integer>();
                visited.set(root);
                pending.add(root);
                while (!pending.isEmpty()) {
                    int id = pending.removeFirst();
                    component.add(id);
                    for (int next : adjacent.get(id).keySet()) {
                        budget.check();
                        if (!visited.get(next)) { visited.set(next); pending.add(next); }
                    }
                }
                // A connected component alone is not a capacity. Every pair
                // must conflict; a single missing edge leaves the old relaxation.
                if (component.size() < 3 || !CountProof.supportsClique(lower.length, component.size()) ||
                        component.stream().anyMatch(id -> adjacent.get(id).size() != component.size() - 1)) continue;
                certifyCapacity(component, adjacent);
            }
        } finally { budget.release(bytes); }
    }

    private void certifyCapacity(List<Integer> component, Map<Integer, Map<Integer, Integer>> reasons) {
        var terms = new TreeMap<Integer, BigInteger>();
        component.forEach(id -> terms.put(id, BigInteger.ONE));
        var cut = new ExactLinearProgram.Constraint(terms, BigInteger.ONE);
        var literals = component.stream().map(id -> 2 * id + 1).toList();
        if (!CountCliques.certify("hall_pair_capacity", rows, lower, upper, literals,
                (a, b) -> reasons.get(a / 2).get(b / 2), cut, budget)) return;
        int resourceId = capacities.size();
        capacities.add(axioms.size());
        axioms.add(CountProof.row(cut));
        capacityCuts.add(cut);
        component.forEach(id -> resource[id] = resourceId);
    }

    private boolean augment(int g, int forbidden, BitSet left, BitSet right) {
        var pending = new ArrayDeque<Integer>();
        left.set(g);
        pending.add(g);
        while (!pending.isEmpty()) {
            int current = pending.removeFirst();
            augmentations++;
            budget.check();
            for (var edge : graph.get(current)) {
                budget.check();
                int r = edge.resource();
                if (r == forbidden || right.get(r)) continue;
                right.set(r);
                int owner = matched[r];
                if (owner < 0) {
                    // Testing a forced edge is a read-only repair query.
                    if (forbidden >= 0) return true;
                    // Commit the initial matching path at a free endpoint.
                    for (;;) {
                        matched[r] = current;
                        if (current == g) return true;
                        r = via[current];
                        current = predecessor[current];
                    }
                }
                if (!left.get(owner)) {
                    left.set(owner);
                    predecessor[owner] = current;
                    via[owner] = r;
                    pending.addLast(owner);
                }
            }
        }
        return false;
    }

    private void certify(Edge choice, BitSet left, BitSet right) {
        var parents = new TreeMap<Integer, BigInteger>();
        for (int g = left.nextSetBit(0); g >= 0; g = left.nextSetBit(g + 1)) parents.put(demands.get(g), BigInteger.ONE);
        if (choice != null) right.set(choice.resource());
        for (int r = right.nextSetBit(0); r >= 0; r = right.nextSetBit(r + 1)) parents.put(capacities.get(r), BigInteger.ONE);
        var terms = new TreeMap<Integer, BigInteger>();
        BigInteger bound = BigInteger.ZERO;
        for (int index : parents.keySet()) {
            var row = axioms.get(index);
            bound = bound.add(row.upper());
            for (var e : row.terms().entrySet()) {
                budget.check();
                terms.merge(e.getKey(), e.getValue(), BigInteger::add);
            }
        }
        // Deleted zero-domain edges may appear with a negative coefficient;
        // their explicit x <= 0 axiom cancels them. Positive outside terms use x >= 0.
        int forced = choice == null ? -1 : choice.variable();
        for (var term : terms.entrySet()) if (term.getKey() != forced && term.getValue().signum() != 0) {
            int j = term.getKey();
            BigInteger coefficient = term.getValue();
            if (coefficient.signum() < 0 && upper[j].signum() != 0) return;
            // Domain indices belong to this exact Hall invocation. Avoid a
            // linear scan of all source rows for every coefficient of every
            // certificate, without changing any proof premise.
            int index = coefficient.signum() > 0 ? nonnegativeAxioms[j] : zeroAxioms[j];
            if (index < 0) return;
            parents.merge(index, coefficient.abs(), BigInteger::add);
        }
        if (choice == null ? bound.signum() >= 0 : !BigInteger.ONE.equals(terms.get(forced)) || bound.signum() > 0) return;
        var cut = new ExactLinearProgram.Constraint(choice == null ? Map.of() : Map.of(forced, BigInteger.ONE), bound);
        if (cuts.contains(cut)) return;
        var premises = new ArrayList<CountProof.Row>();
        Map<Integer, BigInteger> factors = new TreeMap<>();
        for (var entry : parents.entrySet()) {
            budget.check();
            factors.put(premises.size(), entry.getValue());
            premises.add(axioms.get(entry.getKey()));
        }
        var proof = new CountProof.Derivation(choice == null ? "hall_deficit" : "hall_forced_edge", lower.length, premises,
                List.of(new CountProof.Combination(factors, BigInteger.ONE, CountProof.row(cut))));
        if (CountProof.replay(proof, budget, CountProof::verify) != CountProof.Verdict.VERIFIED) return;
        cuts.add(cut);
        budget.exportProof(sink -> sink.add(proof));
    }

    private boolean finish() {
        complete = true;
        if (!demands.isEmpty()) budget.note("count_hall", "groups=" + demands.size() + "; attempts=" + attempts + "; cuts=" + cuts.size() +
                "; pair_capacities=" + capacityCuts.size() +
                "; matching_builds=" + matchingBuilds + "; augmentations=" + augmentations + "; supported=" + supported +
                "; repairs=" + repairs + "; proof_work=" + proofWork);
        return true;
    }

    List<ExactLinearProgram.Constraint> cuts() {
        var result = new ArrayList<>(capacityCuts);
        result.addAll(cuts);
        return List.copyOf(result);
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
