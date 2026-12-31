// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Exact capacitated flow for signed network-matrix subproblems, including
 * bipartite allocation/Hall constraints. A multi-resource hyperedge is refused.
 * Infeasible cuts are translated back into independently checked Farkas weights.
 */
final class CountNetwork implements CountContinuation.WithProof {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private static final class Stop extends RuntimeException {

        Stop() {
            super(null, null, false, false);
        }
    }

    private static final class Edge {

        final int to, reverse;
        final BigInteger initial;
        BigInteger residual;
        BigInteger cost = BigInteger.ZERO;

        Edge(int to, int reverse, BigInteger capacity) {
            this.to = to;
            this.reverse = reverse;
            initial = residual = capacity;
        }
    }

    private final List<ExactLinearProgram.Constraint> original, rows = new ArrayList<>();
    private final BitSet equalities = new BitSet();
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final List<List<Edge>> graph = new ArrayList<>();
    private Edge[] variables;
    private int[] orientation, level, next, path;
    private BigInteger[] pathFlow;
    private int source, sink, ground;
    private BigInteger required, delivered = BigInteger.ZERO;
    private BigInteger[] counts;
    private long memory, work;
    private final long allowance;
    private final Shipment seed;
    private final ExactLinearProgram.Constraint resource;
    private Pricing pricing;
    private BigInteger[] certifiedLow, certifiedHigh;
    private CountLcg repair;
    private long until, augmentations;
    private boolean paused;
    private boolean initialized, complete, infeasible;
    private BigInteger[] costs;
    private boolean optimized;
    private int cancelledCycles;
    private long optimizationStart;

    /** Costs are a caller-defined objective in this model, never a sum of unlike material units. */
    CountNetwork minimize(BigInteger[] value) {
        if (value.length != lower.length) throw new IllegalArgumentException("Network objective dimension");
        // The feasibility construction caps redundant circulation at the total
        // demand. With nonnegative costs a minimum has a cycle-free witness.
        if (Arrays.stream(value).allMatch(v -> v.signum() >= 0)) costs = value.clone();
        return this;
    }

    CountNetwork(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this(rows, lower, upper, budget, -1, 0);
    }

    CountNetwork(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                 PlanningBudget budget, int pricedRow, long quantum) {
        this(rows, lower, upper, budget, pricedRow, quantum, null, null);
    }

    /** A chosen two-sided incidence cover, with no authority to export a
     * proof. CountTransit owns the visit, deadline and original-row checks. */
    static CountNetwork seed(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                             PlanningBudget budget, int[] from, int[] to) {
        return new CountNetwork(rows, lower, upper, budget, -1, 0, from, to);
    }

    private CountNetwork(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                         PlanningBudget budget, int pricedRow, long quantum, int[] from, int[] to) {
        original = rows;
        this.lower = lower.clone();
        this.upper = upper.clone();
        this.budget = budget;
        resource = pricedRow < 0 ? null : rows.get(pricedRow);
        // An ordinary network remains a one-shot call. Resource pricing is
        // an owned portfolio search with the same quanta as the other arms.
        allowance = resource == null && from == null ? Math.min(131072, budget.remainingWork() / 16) : budget.remainingWork();
        long terms = rows.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 4096 + 768L * lower.length + 512L * rows.size() + 256L * terms;
        if (resource != null) {
            bytes += 1024L + 256L * lower.length + 512L * rows.size() + 192L * terms;
            resume(quantum);
        }
        boolean fits = resource == null && from == null ? lower.length <= 1024 && rows.size() <= 2048 :
                CountModelViews.admissible(lower.length, rows.size(), terms, budget);
        if (!fits || from == null && allowance < 2048 || !budget.tryReserve(bytes)) complete = true;
        else memory = bytes;
        seed = from == null || complete ? null : new Shipment(from, to);
    }

    @Override public long work() { return work; }
    @Override public long progress() { return augmentations; }
    @Override public boolean paused() { return paused; }

    @Override
    public boolean matches(List<ExactLinearProgram.Constraint> model, BigInteger[] low, BigInteger[] high) {
        return resource != null && original == model && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }

    @Override
    public void resume(long quantum) {
        if (resource == null) throw new IllegalStateException("One-shot network");
        until = CountContinuation.deadline(work, quantum, budget);
        paused = false;
    }

    @Override
    public boolean step() {
        if (complete) return true;
        if (repair != null) {
            long started = budget.threadTicks();
            try {
                if (!repair.step()) return false;
            } finally {
                work += charges.add(budget, started);
            }
            // These domains may be a strict subset. Only export a witness.
            counts = repair.counts();
            return finish(counts == null ? "other_constraints" : "verified_resource_repair");
        }
        if (resource != null && work >= until) {
            paused = true;
            return true;
        }
        try {
            if (seed != null) return seed.advance();
            charge();
            if (!initialized) {
                initialized = true;
                prepare();
                return complete;
            }
            if (resource != null) {
                if (!delivered.equals(required)) return pricing.augment();
                capture();
                if (counts != null) return finish("verified_resource_flow");
                certifyCut(true);
                if (repair != null) return false;
                return finish(infeasible ? "certified_resource_bound" : "other_constraints");
            }
            if (delivered.equals(required)) {
                if (costs != null && !optimized) {
                    if (optimizationStart == 0) optimizationStart = work;
                    if (cancelledCycles < 32 && work - optimizationStart < Math.min(16384, allowance / 4)) {
                        if (cancelNegativeCycle()) {
                            cancelledCycles++;
                            return false;
                        }
                    }
                    optimized = true;
                }
                capture();
                return finish("verified_witness; cost_cycles=" + cancelledCycles);
            }
            if (!breadth()) {
                certifyCut();
                return finish(infeasible ? "certified_min_cut" : "uncertified_cut");
            }
            Arrays.fill(next, 0);
            BigInteger sent;
            while ((sent = send(source, required.subtract(delivered))).signum() > 0) delivered = delivered.add(sent);
            return false;
        } catch (Stop stopped) {
            // The current flow is still feasible after every cycle update.
            // Keep the last exactly validated witness on an optimization cutoff.
            return finish(counts == null ? "work_limit" : "verified_witness; optimization_limit");
        }
    }

    private void capture() {
        BigInteger[] candidate = lower.clone();
        for (int i = 0; i < variables.length; i++) if (variables[i] != null)
            candidate[i] = candidate[i].add(variables[i].initial.subtract(variables[i].residual));
        for (var row : original) {
            if (resource != null) charge();
            if (!satisfied(row, candidate)) {
                // The priced graph may omit other, non-network rows.
                if (resource != null) return;
                throw new IllegalStateException("Network witness violates original constraints");
            }
        }
        counts = candidate;
    }

    private boolean satisfied(ExactLinearProgram.Constraint row, BigInteger[] candidate) {
        BigInteger sum = BigInteger.ZERO;
        for (var term : row.terms().entrySet()) {
            charge();
            sum = sum.add(term.getValue().multiply(candidate[term.getKey()]));
        }
        return sum.compareTo(row.upper()) <= 0;
    }

    /** Bellman-Ford cycle cancellation augments an exact bottleneck, never one unit at a time. */
    private boolean cancelNegativeCycle() {
        if (counts == null) capture();
        int n = ground + 1, changed = -1;
        BigInteger[] distance = new BigInteger[n];
        Arrays.fill(distance, BigInteger.ZERO);
        int[] parent = new int[n];
        Edge[] edgeTo = new Edge[n];
        for (int round = 0; round < n; round++) {
            changed = -1;
            for (int from = 0; from < n; from++) for (var edge : graph.get(from)) {
                charge();
                if (edge.to >= n || edge.residual.signum() == 0) continue;
                BigInteger candidate = distance[from].add(edge.cost);
                if (candidate.compareTo(distance[edge.to]) < 0) {
                    distance[edge.to] = candidate;
                    parent[edge.to] = from;
                    edgeTo[edge.to] = edge;
                    changed = edge.to;
                }
            }
            if (changed < 0) return false;
        }
        int start = changed;
        for (int i = 0; i < n; i++) {
            charge();
            start = parent[start];
        }
        List<Edge> cycle = new ArrayList<>();
        BigInteger delta = null, cost = BigInteger.ZERO;
        int at = start;
        do {
            charge();
            Edge edge = edgeTo[at];
            if (edge == null || cycle.size() > n) return false;
            cycle.add(edge);
            cost = cost.add(edge.cost);
            delta = delta == null ? edge.residual : delta.min(edge.residual);
            at = parent[at];
        } while (at != start);
        if (cost.signum() >= 0 || delta.signum() <= 0) return false;
        // No yields or local-limit checks during this atomic circulation update.
        for (var edge : cycle) {
            edge.residual = edge.residual.subtract(delta);
            var reverse = graph.get(edge.to).get(edge.reverse);
            reverse.residual = reverse.residual.add(delta);
        }
        capture();
        return true;
    }

    private void prepare() {
        if (resource != null) {
            costs = new BigInteger[lower.length];
            Arrays.fill(costs, BigInteger.ZERO);
            for (var term : resource.terms().entrySet()) {
                charge();
                int i = term.getKey();
                if (lower[i].equals(upper[i])) continue;
                if (term.getValue().signum() < 0) {
                    finish("signed_price");
                    return;
                }
                costs[i] = term.getValue();
            }
        }
        for (var row : original) {
            charge();
            if (resource != null) {
                if (row != resource && row.terms().size() >= 2) addUnitProjection(row);
                continue;
            }
            var normalized = CountReduction.normalize(row);
            if (normalized.terms().size() == 1) {
                var e = normalized.terms().entrySet().iterator().next();
                if (e.getValue().equals(BigInteger.ONE)) upper[e.getKey()] = upper[e.getKey()] == null ? normalized.upper() : upper[e.getKey()].min(normalized.upper());
                else lower[e.getKey()] = lower[e.getKey()].max(normalized.upper().negate());
            } else rows.add(normalized);
        }
        for (int i = 0; i < lower.length; i++) if (upper[i] != null && upper[i].compareTo(lower[i]) < 0) {
            finish("empty_domain_deferred_to_bounds");
            return;
        }
        // Identical rows are the same constraint, not parallel incidences.
        Map<Map<Integer, BigInteger>, BigInteger> distinct = new LinkedHashMap<>();
        for (var row : rows) distinct.merge(row.terms(), row.upper(), BigInteger::min);
        rows.clear();
        Set<Map<Integer, BigInteger>> used = new HashSet<>();
        for (var entry : distinct.entrySet()) {
            charge();
            if (!used.add(entry.getKey())) continue;
            Map<Integer, BigInteger> opposite = new LinkedHashMap<>();
            for (var term : entry.getKey().entrySet()) {
                charge();
                opposite.put(term.getKey(), term.getValue().negate());
            }
            if (entry.getValue().negate().equals(distinct.get(opposite))) {
                equalities.set(rows.size());
                used.add(opposite);
            }
            rows.add(new ExactLinearProgram.Constraint(entry.getKey(), entry.getValue()));
        }
        List<List<Integer>> incidence = new ArrayList<>();
        for (int i = 0; i < lower.length; i++) incidence.add(new ArrayList<>());
        for (int r = 0; r < rows.size(); r++) for (var term : rows.get(r).terms().entrySet()) {
            charge();
            if (!term.getValue().abs().equals(BigInteger.ONE)) {
                finish("non_network_coefficients");
                return;
            }
            if (!lower[term.getKey()].equals(upper[term.getKey()])) incidence.get(term.getKey()).add(r);
        }
        for (var list : incidence) if (list.size() > 2) {
            if (resource != null) {
                retainIncidenceCover(incidence);
                break;
            }
            finish("shared_hyperedge");
            return;
        }
        orientation = new int[rows.size()];
        for (int start = 0; start < rows.size(); start++) if (orientation[start] == 0) {
            orientation[start] = 1;
            Deque<Integer> queue = new ArrayDeque<>();
            queue.add(start);
            while (!queue.isEmpty()) {
                int a = queue.removeFirst();
                for (int variable : rows.get(a).terms().keySet()) {
                    charge();
                    if (incidence.get(variable).size() != 2) continue;
                    int b = incidence.get(variable).get(0) == a ? incidence.get(variable).get(1) : incidence.get(variable).get(0);
                    int sign = -orientation[a] * rows.get(a).terms().get(variable).signum() * rows.get(b).terms().get(variable).signum();
                    if (orientation[b] != 0 && orientation[b] != sign) {
                        finish("non_network_signs");
                        return;
                    }
                    if (orientation[b] == 0) {
                        orientation[b] = sign;
                        queue.addLast(b);
                    }
                }
            }
        }
        allocateGraph(rows.size());
        BigInteger[] demands = new BigInteger[ground + 1];
        Arrays.fill(demands, BigInteger.ZERO);
        for (int r = 0; r < rows.size(); r++) {
            var row = rows.get(r);
            BigInteger value = row.upper();
            for (var term : row.terms().entrySet()) {
                charge();
                value = value.subtract(term.getValue().multiply(lower[term.getKey()]));
            }
            demands[r] = value.multiply(BigInteger.valueOf(orientation[r]));
            demands[ground] = demands[ground].subtract(demands[r]);
        }
        required = BigInteger.ZERO;
        for (BigInteger demand : demands) if (demand.signum() > 0) required = required.add(demand);
        // Keep slack and originally unbounded arcs strictly residual even if
        // the whole shipment travels over one arc. Its price then respects
        // the unbounded column in the independent dual calculation.
        BigInteger bound = resource == null ? required : required.add(BigInteger.ONE);
        for (int id = 0; id < lower.length; id++) {
            charge();
            if (incidence.get(id).isEmpty()) continue;
            int from = ground, to = ground;
            for (int r : incidence.get(id)) {
                if (orientation[r] * rows.get(r).terms().get(id).signum() > 0) to = r;
                else from = r;
            }
            BigInteger capacity = upper[id] == null ? bound : upper[id].subtract(lower[id]).min(bound);
            variables[id] = add(from, to, capacity);
            if (costs != null) {
                variables[id].cost = costs[id];
                graph.get(to).get(variables[id].reverse).cost = costs[id].negate();
            }
        }
        for (int r = 0; r < rows.size(); r++)
            if (!equalities.get(r)) add(orientation[r] > 0 ? ground : r, orientation[r] > 0 ? r : ground, bound);
        attach(demands);
        if (resource != null) pricing = new Pricing(demands);
    }

    /**
     * Derived cuts and extra coupling rows can turn ordinary edges into
     * hyperedges. Keep a maximal degree-two submatrix for pricing, preferring
     * rows that cover unique columns and breaking ties in favor of pure
     * supply/demand rows. Keep the unmodified rows for the witness check.
     */
    private void retainIncidenceCover(List<List<Integer>> incidence) {
        var mixed = new BitSet(rows.size());
        int[] overlap = new int[rows.size()];
        var order = new Integer[rows.size()];
        for (int r = 0; r < rows.size(); r++) {
            order[r] = r;
            int signs = 0;
            for (var entry : rows.get(r).terms().entrySet()) {
                charge();
                signs |= entry.getValue().signum() > 0 ? 1 : 2;
                if (incidence.get(entry.getKey()).size() > 2) overlap[r]++;
            }
            if (signs == 3) mixed.set(r);
        }
        Arrays.sort(order, (left, right) -> {
            charge();
            int compared = Integer.compare(overlap[left], overlap[right]);
            return compared != 0 ? compared : Boolean.compare(mixed.get(left), mixed.get(right));
        });
        byte[] degree = new byte[lower.length];
        var keep = new BitSet(rows.size());
        for (int r : order) {
            charge();
            boolean fits = true;
            for (int i : rows.get(r).terms().keySet()) {
                charge();
                if (degree[i] == 2) { fits = false; break; }
            }
            if (fits) {
                for (int i : rows.get(r).terms().keySet()) degree[i]++;
                keep.set(r);
            }
        }
        for (var list : incidence) list.clear();
        int n = 0;
        for (int r = keep.nextSetBit(0); r >= 0; r = keep.nextSetBit(r + 1)) {
            var row = rows.get(r);
            rows.set(n, row);
            equalities.set(n, equalities.get(r));
            for (int id : row.terms().keySet()) {
                charge();
                incidence.get(id).add(n);
            }
            n++;
        }
        rows.subList(n, rows.size()).clear();
    }

    /** Eliminate only fixed terms. Omission of any other row is a relaxation. */
    private void addUnitProjection(ExactLinearProgram.Constraint row) {
        var terms = new LinkedHashMap<Integer, BigInteger>();
        BigInteger limit = row.upper();
        for (var entry : row.terms().entrySet()) {
            charge();
            int i = entry.getKey();
            var coefficient = entry.getValue();
            if (lower[i].equals(upper[i])) limit = limit.subtract(coefficient.multiply(lower[i]));
            else if (coefficient.abs().equals(BigInteger.ONE)) terms.put(i, coefficient);
            else if (coefficient.signum() != 0) return;
        }
        if (terms.size() >= 2) rows.add(new ExactLinearProgram.Constraint(terms, limit));
    }

    private record Label(int vertex, BigInteger value, int order) implements Comparable<Label> {
        @Override
        public int compareTo(Label other) {
            int cmp = value.compareTo(other.value);
            // Visit equally cheap alternatives in discovery order, keeping
            // shorter exchanges ahead of long zero-cost detours.
            return cmp != 0 ? cmp : Integer.compare(order, other.order);
        }
    }

    /**
     * Primal-dual transportation over the signed incidence matrix. Demand
     * and supply balances are fixed, so shortest paths can start at one
     * outstanding supply and end at any unsatisfied demand. Super arcs are
     * bookkeeping only. Reduced costs on the interior stay nonnegative.
     */
    private final class Pricing {
        final BigInteger[] potential = new BigInteger[ground + 1];
        private final BigInteger[] distance = new BigInteger[ground + 1];
        private final int[] visited = new int[ground + 1];
        private final int[] exit = new int[ground + 1];
        private final long[] seen = new long[ground + 1];
        private final PriorityQueue<Label> queue = new PriorityQueue<>();
        private int supply;

        Pricing(BigInteger[] demands) {
            Arrays.fill(potential, BigInteger.ZERO);
            Arrays.fill(exit, -1);
            Arrays.fill(seen, -1);
            for (var edge : graph.get(sink)) exit[edge.to] = edge.reverse;
            // Subtract the least incoming cost at each demand, then the
            // least remaining outgoing cost at each supply. This exposes
            // cheap admissible paths before the first shortest path search.
            for (int sign : new int[] {1, -1}) for (int u = 0; u <= ground; u++) {
                charge();
                if (demands[u].signum() != sign) continue;
                BigInteger min = null;
                for (var edge : graph.get(u)) {
                    charge();
                    int v = edge.to;
                    if (v > ground) continue;
                    var arc = sign < 0 ? edge : graph.get(v).get(edge.reverse);
                    if (arc.residual.signum() <= 0) continue;
                    var cost = reduced(sign < 0 ? u : v, arc);
                    if (min == null || cost.compareTo(min) < 0) min = cost;
                }
                if (min != null) potential[u] = sign < 0 ? potential[u].subtract(min) : potential[u].add(min);
            }
        }

        private BigInteger reduced(int u, Edge arc) {
            return arc.cost.add(potential[u]).subtract(potential[arc.to]);
        }

        boolean augment() {
            var starts = graph.get(source);
            while (starts.get(supply).residual.signum() == 0) {
                charge();
                supply++;
            }
            int start = starts.get(supply).to;
            path[start] = source;
            next[start] = supply;
            distance[start] = BigInteger.ZERO;
            seen[start] = augmentations;
            int count = 0;
            int order = 0;
            queue.clear();
            queue.add(new Label(start, BigInteger.ZERO, order++));
            while (!queue.isEmpty()) {
                charge();
                var label = queue.remove();
                int u = label.vertex;
                if (!distance[u].equals(label.value)) continue;
                var edges = graph.get(u);
                if (exit[u] >= 0 && edges.get(exit[u]).residual.signum() > 0) {
                    path[sink] = u;
                    next[sink] = exit[u];
                    pushPath(label.value, count);
                    return false;
                }
                visited[count++] = u;
                for (int j = 0; j < edges.size(); j++) {
                    charge();
                    var edge = edges.get(j);
                    int v = edge.to;
                    if (v > ground || edge.residual.signum() <= 0) continue;
                    var cost = reduced(u, edge);
                    if (cost.signum() < 0) throw new IllegalStateException("Negative residual price");
                    var candidate = label.value.add(cost);
                    if (seen[v] == augmentations && distance[v].compareTo(candidate) <= 0) continue;
                    seen[v] = augmentations;
                    distance[v] = candidate;
                    path[v] = u;
                    next[v] = j;
                    // A zero-priced last edge already reaches a demand at
                    // the current settled distance. No tie can improve it.
                    if (cost.signum() == 0 && exit[v] >= 0 &&
                            graph.get(v).get(exit[v]).residual.signum() > 0) {
                        path[sink] = v;
                        next[sink] = exit[v];
                        pushPath(candidate, count);
                        return false;
                    }
                    queue.add(new Label(v, candidate, order++));
                }
            }
            for (int i = 0; i <= ground; i++) {
                charge();
                level[i] = seen[i] == augmentations ? 0 : -1;
            }
            certifyCut();
            return finish(infeasible ? "certified_min_cut" : "uncertified_cut");
        }

        private void pushPath(BigInteger length, int count) {
            // Add min(distance, length) - length. Unsettled vertices get
            // zero, and newly available reverse arcs have reduced cost zero.
            if (length.signum() > 0) for (int j = 0; j < count; j++) {
                charge();
                int i = visited[j];
                potential[i] = potential[i].add(distance[i].subtract(length));
            }
            BigInteger sent = required.subtract(delivered);
            for (int v = sink; v != source; v = path[v]) {
                charge();
                sent = sent.min(graph.get(path[v]).get(next[v]).residual);
            }
            for (int v = sink; v != source; v = path[v]) {
                charge();
                var edge = graph.get(path[v]).get(next[v]);
                edge.residual = edge.residual.subtract(sent);
                var reverse = graph.get(v).get(edge.reverse);
                reverse.residual = reverse.residual.add(sent);
            }
            delivered = delivered.add(sent);
            augmentations++;
        }
    }

    private Edge add(int from, int to, BigInteger capacity) {
        Edge forward = new Edge(to, graph.get(to).size(), capacity);
        Edge reverse = new Edge(from, graph.get(from).size(), BigInteger.ZERO);
        graph.get(from).add(forward);
        graph.get(to).add(reverse);
        return forward;
    }

    private void allocateGraph(int size) {
        ground = size;
        source = ground + 1;
        sink = source + 1;
        for (int i = 0; i <= sink; i++) graph.add(new ArrayList<>());
        level = new int[graph.size()];
        next = new int[graph.size()];
        path = new int[graph.size()];
        pathFlow = new BigInteger[graph.size()];
        variables = new Edge[lower.length];
    }

    private void attach(BigInteger[] demands) {
        for (int r = 0; r < demands.length; r++) {
            if (demands[r].signum() > 0) add(r, sink, demands[r]);
            else if (demands[r].signum() < 0) add(source, r, demands[r].negate());
        }
    }

    private boolean visit(int node, Deque<Integer> queue) {
        for (var edge : graph.get(node)) {
            charge();
            if (edge.residual.signum() > 0 && level[edge.to] < 0) {
                level[edge.to] = level[node] + 1;
                if (edge.to == sink) return true;
                queue.addLast(edge.to);
            }
        }
        return false;
    }

    /**
     * The caller already selected one negative and one positive unit
     * endpoint per free column. No normalization, pair elimination or
     * orientation search is needed. Yield between level visits, augmenting
     * paths and verification rows. A failed projection releases no proof.
     */
    private final class Shipment {
        private final int[] from, to;
        private BigInteger[] demands, candidate;
        private Deque<Integer> queue;
        private boolean linked, pushing;
        private int checked;

        Shipment(int[] from, int[] to) {
            this.from = from;
            this.to = to;
        }

        boolean advance() {
            if (demands == null) {
                allocateGraph(original.size());
                demands = new BigInteger[ground + 1];
                demands[ground] = BigInteger.ZERO;
                for (int r = 0; r < ground; r++) {
                    charge();
                    demands[r] = original.get(r).upper();
                    demands[ground] = demands[ground].subtract(demands[r]);
                }
                return false;
            }
            if (required == null) {
                for (int j = 0; j < lower.length; j++) {
                    charge();
                    demands[from[j]] = demands[from[j]].add(lower[j]);
                    demands[to[j]] = demands[to[j]].subtract(lower[j]);
                    variables[j] = add(from[j], to[j], upper[j].subtract(lower[j]));
                }
                required = BigInteger.ZERO;
                return false;
            }
            if (!linked) {
                for (var value : demands) {
                    charge();
                    if (value.signum() > 0) required = required.add(value);
                }
                for (int r = 0; r < ground; r++) add(ground, r, required);
                attach(demands);
                linked = true;
                return false;
            }
            if (delivered.equals(required)) {
                if (candidate == null) {
                    candidate = lower.clone();
                    for (int j = 0; j < lower.length; j++) {
                        charge();
                        candidate[j] = candidate[j].add(variables[j].initial.subtract(variables[j].residual));
                    }
                    return false;
                }
                if (checked < original.size()) {
                    if (!satisfied(original.get(checked++), candidate)) return finish("invalid_transport_seed");
                    return false;
                }
                counts = candidate;
                return finish("transport_seed");
            }
            if (!pushing) {
                if (queue == null) {
                    Arrays.fill(level, -1);
                    level[source] = 0;
                    queue = new ArrayDeque<>();
                    queue.add(source);
                }
                if (visit(queue.removeFirst(), queue)) {
                    pushing = true;
                    queue = null;
                    Arrays.fill(next, 0);
                } else if (queue.isEmpty()) return finish("no_transport_seed");
                return false;
            }
            var sent = send(source, required.subtract(delivered));
            if (sent.signum() == 0) pushing = false;
            else {
                delivered = delivered.add(sent);
                augmentations++;
            }
            return false;
        }
    }

    private boolean breadth() {
        Arrays.fill(level, -1);
        level[source] = 0;
        Deque<Integer> queue = new ArrayDeque<>();
        queue.add(source);
        while (!queue.isEmpty()) {
            if (visit(queue.removeFirst(), queue)) return true;
        }
        return level[sink] >= 0;
    }

    private BigInteger send(int node, BigInteger flow) {
        if (flow.signum() == 0) return flow;
        // A long admissible path must not consume the Java call stack.
        int depth = 0;
        path[0] = node;
        pathFlow[0] = flow;
        while (depth >= 0) {
            charge();
            node = path[depth];
            if (node == sink) {
                BigInteger sent = pathFlow[depth];
                for (int i = 0; i < depth; i++) {
                    charge();
                    Edge edge = graph.get(path[i]).get(next[path[i]]);
                    edge.residual = edge.residual.subtract(sent);
                    Edge reverse = graph.get(edge.to).get(edge.reverse);
                    reverse.residual = reverse.residual.add(sent);
                }
                return sent;
            }
            boolean advanced = false;
            while (next[node] < graph.get(node).size()) {
                charge();
                Edge edge = graph.get(node).get(next[node]);
                if (edge.residual.signum() > 0 && level[edge.to] == level[node] + 1) {
                    path[depth + 1] = edge.to;
                    pathFlow[depth + 1] = pathFlow[depth].min(edge.residual);
                    depth++;
                    advanced = true;
                    break;
                }
                next[node]++;
            }
            if (!advanced) {
                level[node] = -1;
                if (--depth >= 0) next[path[depth]]++;
            }
        }
        return BigInteger.ZERO;
    }

    private void certifyCut() {
        certifyCut(false);
    }

    // For cost c, each free column's reduced cost is c + y A where
    // y[r] = orientation[r] * (potential[ground] - potential[r]).
    // Recheck signs and the weighted sum, including bounds, independently.
    private void certifyCut(boolean priced) {
        var axioms = new ArrayList<ExactLinearProgram.Constraint>();
        var weights = new ArrayList<ExactRational>();
        BigInteger rhs = priced ? resource.upper() : BigInteger.ZERO;
        BigInteger[] coefficients = new BigInteger[lower.length];
        Arrays.fill(coefficients, BigInteger.ZERO);
        if (priced) {
            axioms.add(resource);
            weights.add(ExactRational.of(BigInteger.ONE));
            for (var term : resource.terms().entrySet()) {
                charge();
                coefficients[term.getKey()] = term.getValue();
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            BigInteger multiplier = priced ? pricing.potential[ground].subtract(pricing.potential[r]) :
                    BigInteger.valueOf((level[r] >= 0 ? 1 : 0) - (level[ground] >= 0 ? 1 : 0));
            if (orientation[r] < 0) multiplier = multiplier.negate();
            if (multiplier.signum() < 0 && !equalities.get(r)) return;
            var row = rows.get(r);
            if (priced) rhs = rhs.add(multiplier.multiply(row.upper()));
            if (multiplier.signum() < 0) {
                // An equality may use either original inequality direction.
                // Keep Farkas multipliers nonnegative in the exported proof.
                Map<Integer, BigInteger> opposite = new LinkedHashMap<>();
                row.terms().forEach((id, coefficient) -> opposite.put(id, coefficient.negate()));
                axioms.add(new ExactLinearProgram.Constraint(opposite, row.upper().negate()));
            } else axioms.add(row);
            weights.add(ExactRational.of(multiplier.abs()));
            for (var term : rows.get(r).terms().entrySet()) {
                charge();
                coefficients[term.getKey()] = coefficients[term.getKey()].add(term.getValue().multiply(multiplier));
            }
        }
        if (priced && !overdrawn(coefficients, rhs)) return;
        for (int id = 0; id < lower.length; id++) {
            charge();
            if (coefficients[id].signum() >= 0) {
                axioms.add(new ExactLinearProgram.Constraint(Map.of(id, BigInteger.ONE.negate()), lower[id].negate()));
                weights.add(ExactRational.of(coefficients[id]));
            } else {
                if (upper[id] == null) return;
                axioms.add(new ExactLinearProgram.Constraint(Map.of(id, BigInteger.ONE), upper[id]));
                weights.add(ExactRational.of(coefficients[id].negate()));
            }
        }
        // A retained flow yields between complete augmentations. "until"
        // is a yield point, not a fresh hard cap on this atomic replay.
        long limit = Math.min(1_000_000L, Math.min(allowance - work, budget.remainingWork()));
        if (limit <= 0) return;
        var proof = CountProof.certificate(priced ? "network_resource" : "network_min_cut", lower.length,
                axioms, List.of(), weights.toArray(ExactRational[]::new), true);
        var verdict = CountProof.verify(proof, limit, units -> {
            budget.charge(units);
            work += units;
        });
        if (verdict != CountProof.Verdict.VERIFIED) return;
        infeasible = true;
        budget.exportProof(sink -> sink.add(proof));
    }

    /**
     * The weighted sum d x <= rhs remains necessary when the omitted rows
     * are put back. Each coordinate can spend at most the entire slack above
     * its minimizing endpoint. A negative slack still needs the proof below.
     */
    private boolean overdrawn(BigInteger[] d, BigInteger rhs) {
        BigInteger slack = rhs;
        for (int i = 0; i < d.length; i++) {
            charge();
            var endpoint = d[i].signum() < 0 ? upper[i] : lower[i];
            if (endpoint == null) return false;
            slack = slack.subtract(d[i].multiply(endpoint));
        }
        if (slack.signum() < 0) return true;

        var low = lower.clone();
        var high = upper.clone();
        var faceLow = lower.clone();
        var faceHigh = upper.clone();
        int changed = 0;
        for (int i = 0; i < d.length; i++) {
            charge();
            if (d[i].signum() == 0 || lower[i].equals(upper[i])) continue;
            var delta = slack.divide(d[i].abs());
            if (d[i].signum() > 0) {
                faceHigh[i] = lower[i];
                var bound = lower[i].add(delta);
                if (upper[i] == null || upper[i].compareTo(bound) > 0) {
                    high[i] = bound;
                    changed++;
                }
            } else {
                faceLow[i] = upper[i];
                var bound = upper[i].subtract(delta);
                if (lower[i].compareTo(bound) < 0) {
                    low[i] = bound;
                    changed++;
                }
            }
        }
        if (changed != 0) {
            certifiedLow = low;
            certifiedHigh = high;
        }
        // Search the cheapest face with all original constraints, including
        // those outside the flow graph. Tighten only this private search
        // by complementary slackness. An affordable solution can lie on a
        // more expensive face when slack is positive.
        if (work < until) {
            var restricted = new ArrayList<>(original);
            for (int r = 0; r < rows.size(); r++) {
                charge();
                if (equalities.get(r) ||
                        orientation[r] * pricing.potential[ground].compareTo(pricing.potential[r]) <= 0) continue;
                var row = rows.get(r);
                var opposite = new LinkedHashMap<Integer, BigInteger>();
                for (var entry : row.terms().entrySet()) {
                    charge();
                    opposite.put(entry.getKey(), entry.getValue().negate());
                }
                restricted.add(new ExactLinearProgram.Constraint(opposite, row.upper().negate()));
            }
            if (until - work >= 1024)
                repair = CountLcg.proposal(restricted, faceLow, faceHigh, budget, until - work, false);
        }
        return false;
    }

    void publishBounds(CountModelViews models, CountModelViews.View view) {
        if (certifiedLow == null || view == null || original != view.rows() || !models.sharesBounds(view)) return;
        // The same rows on a narrower branch only prove branch-local bounds.
        if (!matches(view.rows(), view.lower(), view.upper())) {
            var known = models.domains(view);
            if (!matches(view.rows(), known.lower(), known.upper())) return;
        }
        if (models.publishBounds(view, certifiedLow, certifiedHigh)) certifiedLow = certifiedHigh = null;
    }

    private void charge() {
        if (work >= allowance) {
            budget.checkpoint();
            throw new Stop();
        }
        budget.check();
        work++;
    }

    private boolean finish(String reason) {
        complete = true;
        budget.note("count_network", reason + "; rows=" + (seed == null ? rows.size() : original.size()) + "; work=" + work);
        return true;
    }

    @Override
    public BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public boolean infeasible() {
        return infeasible;
    }

    @Override
    public void close() {
        if (repair != null) repair.close();
        repair = null;
        budget.release(memory);
        memory = 0;
    }
}
