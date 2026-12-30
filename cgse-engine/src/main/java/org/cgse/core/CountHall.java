// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Hall filtering of an exact-one / unit-capacity relaxation, with row-sum proofs. */
final class CountHall implements AutoCloseable {

    private record Edge(int variable, int resource) {}

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final int[] active;
    private final int[] position;
    private final boolean localSupport;
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> capacityCuts = new ArrayList<>();
    private final List<Integer> demands = new ArrayList<>(), capacities = new ArrayList<>();
    private final List<List<Edge>> graph = new ArrayList<>();
    private final List<CountProof.Row> axioms = new ArrayList<>();
    private int[] owner, resource, matched, covering, mates, components;
    private int[] nonnegativeAxioms, zeroAxioms;
    private BitSet reachesFree;
    private long allowance;
    private long work, memory;
    private long matchingBuilds, augmentations, proofWork, supported, repairs;
    private int group, edge, attempts;
    private boolean complete, initialized, matchingReady, exhausted;

    CountHall(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        allowance = Math.min(32768, budget.remainingWork() / 64);
        boolean direct = lower.length <= 512 && rows.size() <= 2048;
        for (int j = 0; j < lower.length && direct; j++)
            direct = lower[j].signum() >= 0 && upper[j] != null && upper[j].compareTo(BigInteger.ONE) <= 0;
        localSupport = !direct;
        List<ExactLinearProgram.Constraint> chosen = rows;
        int[] variables = null;
        int[] positions = null;
        try {
            if (allowance < 4096 || lower.length > 8192 || rows.size() > 32768) complete = true;
            else if (!direct) {
                // Indexing remains bounded by the ambient model; the matching
                // and its quadratic pair workspace depend only on used terms.
                long scratch = 4096L + 32L * lower.length + 32L * Math.min(2048, rows.size());
                if (scratch > budget.availableBytes() / 8 || !budget.tryReserve(scratch)) complete = true;
                else {
                    memory = scratch;
                    var support = CountHallSupport.select(rows, lower, upper, budget, Math.min(8192, allowance / 4));
                    work += support.work();
                    chosen = support.rows();
                    variables = support.variables();
                    complete = chosen.isEmpty();
                    if (!complete) {
                        budget.charge((long) lower.length + variables.length);
                        work += (long) lower.length + variables.length;
                        positions = new int[lower.length];
                        Arrays.fill(positions, -1);
                        for (int i = 0; i < variables.length; i++) positions[variables[i]] = i;
                        budget.note("count_hall_support", "variables=" + lower.length + "->" + variables.length +
                                "; rows=" + rows.size() + "->" + chosen.size() + "; complete_rows_original_coordinates");
                    }
                }
            }
            if (!complete) {
                long bytes = 4096L + 32L * lower.length + 736L * (direct ? lower.length : variables.length) + 128L * chosen.size();
                if (!budget.tryReserve(bytes)) complete = true;
                else memory += bytes;
            }
            if (complete) { budget.release(memory); memory = 0; }
        } catch (RuntimeException | Error failure) {
            budget.release(memory); memory = 0;
            throw failure;
        }
        this.rows = chosen;
        active = variables;
        position = positions;
    }

    boolean step() {
        if (complete) return true;
        if (work >= allowance || cuts.size() >= 16) return finish();
        if (!initialized) {
            initialized = true;
            prepare();
            return complete;
        }
        if (!matchingReady) {
            matchingReady = true;
            prepareMatching();
            return complete || exhausted && finish();
        }
        while (group < graph.size() && edge == graph.get(group).size()) {
            group++;
            edge = 0;
        }
        if (group == graph.size()) return finish();
        charge();
        var choice = graph.get(group).get(edge++);
        if (upper[choice.variable()].signum() == 0) return false;
        if (covering != null) {
            int r = choice.resource();
            // Alternating cycles and paths ending at a FREE resource both
            // support an edge. SCC membership alone is insufficient on a
            // rectangular graph. Parallel variables may share the same edge.
            if (mates[group] == r || components[mates[group]] == components[r] || reachesFree.get(r)) {
                supported++;
                return false;
            }
            System.arraycopy(covering, 0, matched, 0, matched.length);
            int displaced = matched[r];
            matched[mates[group]] = -1;
            matched[r] = -1;
            repairs++;
            BitSet left = new BitSet(), right = new BitSet();
            if (displaced >= 0 && !augment(displaced, r, left, right) && !exhausted)
                certifyMeasured(choice, left, right);
            attempts++;
            return exhausted ? finish() : false;
        }
        // Other constraints and fixed-one assignments are deliberately relaxed.
        // Failing this larger matching problem still proves the edge impossible.
        Arrays.fill(matched, -1);
        matchingBuilds++;
        BitSet left = new BitSet(), right = new BitSet();
        for (int g = 0; g < graph.size(); g++) if (g != group) {
            left.clear();
            right.clear();
            if (!augment(g, choice.resource(), left, right)) {
                if (!exhausted) certifyMeasured(choice, left, right);
                break;
            }
            if (work >= allowance) return finish();
        }
        attempts++;
        return false;
    }

    private void certifyMeasured(Edge choice, BitSet left, BitSet right) {
        long before = work;
        try {
            certify(choice, left, right);
        } finally {
            proofWork += work - before;
        }
    }

    private void prepareMatching() {
        Arrays.fill(matched, -1);
        matchingBuilds++;
        // The full left side can itself be a deficient Hall set. Sum its
        // certified demands and capacities directly before looking for a
        // smaller alternating-tree obstruction.
        if (graph.size() > matched.length) {
            BitSet all = new BitSet(), resources = new BitSet();
            all.set(0, graph.size());
            resources.set(0, matched.length);
            certifyMeasured(null, all, resources);
            if (!cuts.isEmpty()) { finish(); return; }
        }
        for (int g = 0; g < graph.size(); g++) {
            BitSet left = new BitSet(), right = new BitSet();
            if (!augment(g, -1, left, right)) {
                // A completed failed augmentation proves a Hall deficit for
                // the entire relaxation. A cutoff proves nothing. Reuse the
                // same independently checked row sum instead of spending the
                // remaining allowance rebuilding this impossible matching.
                if (!exhausted) certifyMeasured(null, left, right);
                if (!cuts.isEmpty()) finish();
                return;
            }
        }
        covering = matched.clone();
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
            charge();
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
            charge();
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
                charge();
                if (components[r] < 0) {
                    components[r] = root;
                    pending.addLast(r);
                }
            }
        }
    }

    private void visit(int r, List<List<Integer>> forward, BitSet visited, List<Integer> order) {
        if (visited.get(r)) return;
        visited.set(r);
        for (int next : forward.get(r)) {
            charge();
            visit(next, forward, visited, order);
        }
        order.add(r);
    }

    private void prepare() {
        var indices = new HashMap<ExactLinearProgram.Constraint, Integer>();
        int pairs = 0;
        for (int r = 0; r < rows.size(); r++) {
            charge();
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
            charge();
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
        if (demands.size() < 2 || demands.size() > 128) {
            finish();
            return;
        }
        // A pair expansion costs two visits per edge and eight checks
        // per pair in its clique certificate. Price that work from actual
        // unit rows, within the existing Hall and request ceilings.
        if (pairs > 0) allowance = Math.max(allowance, Math.min(32768L,
                Math.min(budget.remainingWork(), allowance + 10L * pairs + 4L * lower.length + 128L * demands.size())));
        compilePairCapacities();
        for (int r = 0; r < rows.size(); r++) {
            charge();
            var row = rows.get(r);
            if (!row.upper().equals(BigInteger.ONE) || row.terms().isEmpty() ||
                    row.terms().values().stream().anyMatch(c -> !c.equals(BigInteger.ONE)))
                continue;
            int distinct = -1;
            boolean useful = false, overlaps = false;
            for (int j : row.terms().keySet()) {
                charge();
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
        for (int j = 0; j < owner.length; j++) if (owner[j] >= 0) {
            charge();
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
        for (int j = 0; j < lower.length; j++) {
            if (localSupport && position[j] < 0) continue;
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
    private void compilePairCapacities() {
        int n = localSupport ? active.length : lower.length;
        long bytes = 1024L + 96L * n + 5L * n * n;
        // Leave room for the original matching and its row-sum certificate.
        // The pair allowance is shared with the matching and proof phases.
        long remainingProof = 512L + rows.size() + 4L * n +
                2L * rows.stream().mapToLong(row -> row.terms().size()).sum();
        long capacityLimit = Math.max(0, allowance - remainingProof);
        if (work >= capacityLimit || !budget.tryReserve(bytes)) return;
        try {
            var adjacent = new BitSet[n];
            var reasons = new int[n][n];
            for (int i = 0; i < n; i++) adjacent[i] = new BitSet(n);
            for (int r = 0; r < rows.size(); r++) {
                charge();
                if (work >= capacityLimit) return;
                var row = rows.get(r);
                if (!row.upper().equals(BigInteger.ONE) || row.terms().size() != 2 ||
                        row.terms().values().stream().anyMatch(c -> !c.equals(BigInteger.ONE))) continue;
                var ids = row.terms().keySet().iterator();
                int a = ids.next(), b = ids.next();
                if (owner[a] < 0 || owner[b] < 0 || owner[a] == owner[b] ||
                        lower[a].signum() != 0 || lower[b].signum() != 0 ||
                        !BigInteger.ONE.equals(upper[a]) || !BigInteger.ONE.equals(upper[b])) continue;
                int pa = localSupport ? position[a] : a, pb = localSupport ? position[b] : b;
                adjacent[pa].set(pb);
                adjacent[pb].set(pa);
                reasons[pa][pb] = reasons[pb][pa] = r;
            }
            var visited = new BitSet(n);
            for (int root = 0; root < n && work < capacityLimit; root++) {
                if (visited.get(root) || adjacent[root].isEmpty()) continue;
                var component = new ArrayList<Integer>();
                var pending = new ArrayDeque<Integer>();
                visited.set(root);
                pending.add(root);
                while (!pending.isEmpty()) {
                    int id = pending.removeFirst();
                    component.add(id);
                    for (int next = adjacent[id].nextSetBit(0); next >= 0; next = adjacent[id].nextSetBit(next + 1)) {
                        charge();
                        if (work >= capacityLimit) return;
                        if (!visited.get(next)) { visited.set(next); pending.add(next); }
                    }
                }
                // A connected component alone is not a capacity. Every pair
                // must conflict; a single missing edge leaves the old relaxation.
                if (component.size() < 3 || component.size() > 128 ||
                        component.stream().anyMatch(id -> adjacent[id].cardinality() != component.size() - 1)) continue;
                certifyCapacity(component, reasons, capacityLimit);
            }
        } finally { budget.release(bytes); }
    }

    private void certifyCapacity(List<Integer> component, int[][] reasons, long capacityLimit) {
        long pairs = (long) component.size() * (component.size() - 1) / 2;
        // Account for the compact pair premises, domain axioms and independent
        // replay. Do not charge a copy of the unrelated full row catalog here.
        long checks = 128L + 4L * component.size() + 8L * pairs;
        long bytes = 1024L + 16L * lower.length + 496L * component.size() + 512L * pairs;
        if (work + checks > capacityLimit || !budget.tryReserve(bytes)) return;
        try {
            var premises = new ArrayList<CountProof.Row>();
            var witnesses = new ArrayList<Integer>();
            for (int i = 0; i < component.size(); i++) for (int j = i + 1; j < component.size(); j++) {
                witnesses.add(premises.size());
                premises.add(axioms.get(reasons[component.get(i)][component.get(j)]));
            }
            var members = localSupport ? component.stream().map(id -> active[id]).toList() : component;
            for (int id : members) {
                premises.add(new CountProof.Row(Map.of(id, BigInteger.ONE.negate()), lower[id].negate()));
                premises.add(new CountProof.Row(Map.of(id, BigInteger.ONE), upper[id]));
            }
            var terms = new TreeMap<Integer, BigInteger>();
            members.forEach(id -> terms.put(id, BigInteger.ONE));
            var cut = new ExactLinearProgram.Constraint(terms, BigInteger.ONE);
            var proof = new CountProof.Clique("hall_pair_capacity", lower.length, premises, Arrays.asList(lower),
                    Arrays.asList(upper), members.stream().map(id -> 2 * id + 1).toList(), witnesses, CountProof.row(cut));
            budget.charge(checks);
            work += checks;
            if (CountProof.verify(proof, checks) != CountProof.Verdict.VERIFIED) return;
            if (budget.proofJournal() != null) budget.proofJournal().add(proof);
            int resourceId = capacities.size();
            capacities.add(axioms.size());
            axioms.add(proof.consequence());
            capacityCuts.add(cut);
            members.forEach(id -> resource[id] = resourceId);
        } finally { budget.release(bytes); }
    }

    private boolean augment(int g, int forbidden, BitSet left, BitSet right) {
        if (work >= allowance) {
            exhausted = true;
            return false;
        }
        augmentations++;
        charge();
        if (left.get(g)) return false;
        left.set(g);
        for (var e : graph.get(g)) {
            charge();
            int r = e.resource();
            if (r == forbidden || right.get(r)) continue;
            right.set(r);
            if (matched[r] < 0 || augment(matched[r], forbidden, left, right)) {
                matched[r] = g;
                return true;
            }
            if (exhausted) return false;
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
                charge();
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
        var proof = new CountProof.Derivation(choice == null ? "hall_deficit" : "hall_forced_edge", lower.length, axioms,
                List.of(new CountProof.Combination(parents, BigInteger.ONE, CountProof.row(cut))));
        long checks = 512L + axioms.size() + parents.keySet().stream().mapToLong(i -> 4L + axioms.get(i).terms().size()).sum();
        if (work + checks > allowance) return;
        budget.charge(checks);
        work += checks;
        if (CountProof.verify(proof, checks) != CountProof.Verdict.VERIFIED) return;
        cuts.add(cut);
        if (budget.proofJournal() != null) budget.proofJournal().add(proof);
    }

    private void charge() {
        budget.check();
        work++;
    }

    private boolean finish() {
        complete = true;
        if (!demands.isEmpty()) budget.note("count_hall", "groups=" + demands.size() + "; attempts=" + attempts + "; cuts=" + cuts.size() +
                "; pair_capacities=" + capacityCuts.size() +
                "; matching_builds=" + matchingBuilds + "; augmentations=" + augmentations + "; supported=" + supported +
                "; repairs=" + repairs + "; proof_work=" + proofWork + "; work=" + work);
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
