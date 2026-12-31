// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * Optional ACYCLIC orientation for a closed transfer block feeding one fixed
 * order recipe. No production loop, external supply, state or boundary choice
 * is modeled here. A hint still needs ordinary recovery and physical checks.
 */
final class AcyclicUnitFlow {
    private static final int MAX_KEYS = 64;
    private static final int MAX_EDGES = 96;
    private static final int MAX_CIRCULATIONS = 16;

    private AcyclicUnitFlow() {}

    record Hint<K>(List<K> order, Map<String, BigInteger> counts, Map<K, BigInteger> missing) {}

    private record Edge(String id, int from, int to) {}

    static <K> Hint<K> propose(List<GraphRecipe<K>> recipes, Map<K, Long> stock, Set<K> external,
                               Map<K, BigInteger> finalSeeds, K target, long amount, boolean forceCraft,
                               PlanningBudget budget) {
        // A network cut, if recorded, is local to these rows. Only a
        // physically verified candidate can leave this projection.
        if (!budget.acyclicUnitFlow() || recipes.size() < 3 ||
                recipes.size() > MAX_EDGES + 1 || !finalSeeds.isEmpty() || amount <= 0 || external.contains(target) ||
                (!forceCraft && PlanningInventory.exactAmount(stock, target).signum() != 0) ||
                budget.remainingWork() < 65_536) return null;
        long bytes = 65_536L + recipes.size() * 2048L;
        if (!budget.tryReserve(bytes)) return null;
        try {
            return build(recipes, stock, external, target, BigInteger.valueOf(amount), budget);
        } finally {
            budget.release(bytes);
        }
    }

    private static <K> Hint<K> build(List<GraphRecipe<K>> recipes, Map<K, Long> stock, Set<K> external,
                                     K target, BigInteger amount, PlanningBudget budget) {
        var indices = new LinkedHashMap<K, Integer>();
        var edges = new ArrayList<Edge>();
        var ids = new HashSet<String>();
        GraphRecipe<K> terminal = null;
        for (var recipe : recipes) {
            budget.check();
            if (recipe.outputs().size() != 1 || !recipe.configurationInputs().isEmpty() ||
                    recipe.hasInputReturns() || !ids.add(recipe.id())) return null;
            var product = recipe.outputs().entrySet().iterator().next();
            if (product.getValue() != 1L) return null;
            if (target.equals(product.getKey())) {
                if (terminal != null || recipe.slots().isEmpty() || recipe.slots().size() > MAX_KEYS) return null;
                terminal = recipe;
                continue;
            }
            if (recipe.slots().size() != 1 || recipe.slots().get(0).amount() != 1L) return null;
            K from = recipe.slots().get(0).key();
            if (target.equals(from) || !budget.sameUnit(from, product.getKey())) return null;
            int a = indices.computeIfAbsent(from, ignored -> indices.size());
            int b = indices.computeIfAbsent(product.getKey(), ignored -> indices.size());
            if (indices.size() > MAX_KEYS) return null;
            edges.add(new Edge(recipe.id(), a, b));
        }
        if (terminal == null || !indices.keySet().containsAll(terminal.inputs().keySet())) return null;
        var keys = List.copyOf(indices.keySet());
        var outgoing = new ArrayList<List<Integer>>();
        var incoming = new ArrayList<List<Integer>>();
        for (int i = 0; i < keys.size(); i++) {
            outgoing.add(new ArrayList<>());
            incoming.add(new ArrayList<>());
        }
        for (int i = 0; i < edges.size(); i++) {
            outgoing.get(edges.get(i).from()).add(i);
            incoming.get(edges.get(i).to()).add(i);
        }
        if (!connected(edges, outgoing, false, budget) || !connected(edges, incoming, true, budget)) return null;
        var balance = new BigInteger[keys.size()];
        BigInteger total = ZERO;
        for (int i = 0; i < keys.size(); i++) {
            budget.check();
            K key = keys.get(i);
            if (external.contains(key) || !budget.sameUnit(keys.get(0), key)) return null;
            BigInteger available = PlanningInventory.exactAmount(stock, key);
            if (available.signum() < 0) return null;
            BigInteger needed = amount.multiply(BigInteger.valueOf(terminal.inputs().getOrDefault(key, 0L)));
            balance[i] = available.subtract(needed);
            total = total.add(balance[i]);
        }

        // Summing the rows cancels every internal transfer. When total is
        // negative, zero refill is impossible in this projection alone.
        BigInteger gap = total.negate().max(ZERO);
        int variables = edges.size() + (gap.signum() == 0 ? 0 : keys.size());
        var rows = new ArrayList<ExactLinearProgram.Constraint>();
        var terms = new ArrayList<Map<Integer, BigInteger>>();
        for (int i = 0; i < keys.size(); i++) terms.add(new LinkedHashMap<>());
        for (int i = 0; i < edges.size(); i++) {
            var edge = edges.get(i);
            terms.get(edge.from()).put(i, ONE);
            terms.get(edge.to()).put(i, ONE.negate());
        }
        var refill = new LinkedHashMap<Integer, BigInteger>();
        for (int i = 0; i < keys.size(); i++) {
            budget.check();
            if (gap.signum() > 0) {
                terms.get(i).put(edges.size() + i, ONE.negate());
                refill.put(edges.size() + i, ONE);
            }
            rows.add(new ExactLinearProgram.Constraint(terms.get(i), balance[i]));
        }
        if (!refill.isEmpty()) rows.add(new ExactLinearProgram.Constraint(refill, gap));

        var lower = new BigInteger[variables];
        Arrays.fill(lower, ZERO);
        BigInteger[] flow;
        try (var network = new CountNetwork(rows, lower, new BigInteger[variables], budget)) {
            // CountNetwork caps its own work at 1/16 of the remaining search
            // account. No minimization, retries, or second solve on failure.
            while (!network.step()) {}
            flow = network.counts();
        }
        if (flow == null) return null;
        var missing = new LinkedHashMap<K, BigInteger>();
        for (int i = 0; i < variables - edges.size(); i++) {
            var added = flow[edges.size() + i];
            if (added.signum() > 0) missing.put(keys.get(i), added);
        }
        int removed = cancelCirculations(edges, flow, outgoing, budget);
        if (removed < 0) return null;

        // Emit only positive transfers in topological order. Include every
        // untouched vertex too, so the ordinary DAG filter can rank all ports.
        int[] degree = new int[keys.size()];
        for (int i = 0; i < edges.size(); i++) if (flow[i].signum() > 0) {
            var edge = edges.get(i);
            degree[edge.to()]++;
        }
        var queue = new ArrayDeque<Integer>();
        // A purchased input with no incoming transfer is a source of this
        // allocation. Rank it before idle vertices so an unused back edge
        // does not reopen that supply boundary in the filtered catalog.
        for (int i = 0; i < degree.length; i++)
            if (degree[i] == 0 && missing.containsKey(keys.get(i))) queue.add(i);
        for (int i = 0; i < degree.length; i++)
            if (degree[i] == 0 && !missing.containsKey(keys.get(i))) queue.add(i);
        var order = new ArrayList<K>();
        var counts = new LinkedHashMap<String, BigInteger>();
        while (!queue.isEmpty()) {
            budget.check();
            int from = queue.removeFirst();
            order.add(keys.get(from));
            for (int i : outgoing.get(from)) {
                if (flow[i].signum() == 0) continue;
                var edge = edges.get(i);
                counts.put(edge.id(), flow[i]);
                if (--degree[edge.to()] == 0) queue.addLast(edge.to());
            }
        }
        if (order.size() != keys.size()) return null;
        order.add(target);
        counts.put(terminal.id(), amount);
        budget.note("acyclic_unit_flow", "keys=" + keys.size() + "; edges=" + edges.size() +
                "; removed=" + removed + "; gap=" + gap);
        return new Hint<>(List.copyOf(order), Collections.unmodifiableMap(counts), Collections.unmodifiableMap(missing));
    }

    /** Require one reversible transfer block, not several unrelated sets of materials. */
    private static boolean connected(List<Edge> edges, List<List<Integer>> ports, boolean reverse, PlanningBudget budget) {
        var seen = new BitSet();
        var queue = new ArrayDeque<Integer>();
        queue.add(0);
        seen.set(0);
        while (!queue.isEmpty()) {
            for (int i : ports.get(queue.removeFirst())) {
                budget.check();
                var edge = edges.get(i);
                int next = reverse ? edge.from() : edge.to();
                if (!seen.get(next)) {
                    seen.set(next);
                    queue.addLast(next);
                }
            }
        }
        return seen.cardinality() == ports.size();
    }

    /** Removing the minimum positive circulation preserves every material row.
     * Each pass eliminates at least one edge, including for antiparallel pairs. */
    private static int cancelCirculations(List<Edge> edges, BigInteger[] flow, List<List<Integer>> outgoing,
                                          PlanningBudget budget) {
        int size = outgoing.size();
        int[] parent = new int[size], state = new int[size];
        for (int removed = 0; removed <= MAX_CIRCULATIONS; removed++) {
            Arrays.fill(parent, -1);
            Arrays.fill(state, 0);
            // DFS over positive edges. A grey successor is an ancestor.
            boolean changed = false;
            for (int i = 0; i < size && !changed; i++)
                if (state[i] == 0) changed = cancelOne(i, edges, flow, outgoing, parent, state, budget);
            if (!changed) return removed;
        }
        return -1;
    }

    private static boolean cancelOne(int from, List<Edge> edges, BigInteger[] flow, List<List<Integer>> outgoing,
                                     int[] parent, int[] state, PlanningBudget budget) {
        state[from] = 1;
        for (int i : outgoing.get(from)) {
            budget.check();
            var edge = edges.get(i);
            if (flow[i].signum() <= 0) continue;
            int to = edge.to();
            if (state[to] == 0) {
                parent[to] = i;
                if (cancelOne(to, edges, flow, outgoing, parent, state, budget)) return true;
            } else if (state[to] == 1) {
                BigInteger delta = flow[i];
                for (int v = from; v != to; v = edges.get(parent[v]).from()) delta = delta.min(flow[parent[v]]);
                flow[i] = flow[i].subtract(delta);
                for (int v = from; v != to; v = edges.get(parent[v]).from())
                    flow[parent[v]] = flow[parent[v]].subtract(delta);
                return true;
            }
        }
        state[from] = 2;
        return false;
    }
}
