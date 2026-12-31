// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Sparse recipe/material SCCs of one proposed multiset, never shared between requests. */
final class CountScheduleTopology<K> implements AutoCloseable {
    private final CountScheduleInput<K> model;
    private final BigInteger[] counts;
    private final PlanningBudget budget;
    private final Map<K, Integer> keys = new HashMap<>();
    // Preserve the input traversal order so unrelated components retain
    // their existing order. Edge zero terminates each adjacency list.
    private int[] head, tail, next, to;
    private int[] path, pending, index, low, component;
    private int nodes, edges, root, depth, top, serial, groups, recipe;
    private int[] recipeGroup;
    private int recipeGroups, members, largest, dimensions;
    private BitSet singleResource;
    private int closing = -1;
    private long memory;
    private boolean done;
    private long[] slack, peakReturn;
    private boolean ordering;
    private int firstStocked;

    private final boolean netSupply;
    private enum Configuration { FIXED, EXTERNAL, ORDER_ONLY, NET_SUPPLY }

    /** Only for ranking active firings. A returned input with zero net
     * production cannot reopen a closed input threshold. */
    static <K> CountScheduleTopology<K> netSupply(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget) {
        return new CountScheduleTopology<>(model, counts, budget, Configuration.NET_SUPPLY);
    }

    boolean connected(int recipe, K key) {
        var material = keys.get(key);
        return material != null && available() && component[recipe] == component[material];
    }

    CountScheduleTopology(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget) {
        this(model, counts, budget, Configuration.FIXED);
    }

    CountScheduleTopology(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget,
                          boolean allowExternalConfiguration) {
        this(model, counts, budget, allowExternalConfiguration ? Configuration.EXTERNAL : Configuration.FIXED);
    }

    /** Finite per-push debits can guide an order. They cannot justify
     * fixed-count cycle, seed or impossibility reasoning. */
    static <K> CountScheduleTopology<K> batchOrder(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget) {
        return new CountScheduleTopology<>(model, counts, budget, Configuration.ORDER_ONLY).forOrdering();
    }

    private CountScheduleTopology(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget,
                                  Configuration configuration) {
        this.model = model; this.counts = counts; this.budget = budget;
        netSupply = configuration == Configuration.NET_SUPPLY;
        if (configuration == Configuration.FIXED) {
            if (model.batchSensitive(counts)) { done = true; return; }
        } else if (configuration == Configuration.EXTERNAL) {
            // Unused recipes and unlimited configuration supplies introduce no
            // finite per-push resource constraint in this proposed multiset.
            for (int i = 0; i < counts.length; i++) {
                if (counts[i].signum() == 0 || !model.recipes.get(i).batchSensitiveInputs()) continue;
                for (var slot : model.recipes.get(i).slots()) {
                    budget.check();
                    if (slot.configuration() && !slot.reusable() && !model.external.contains(slot.key())) {
                        done = true; return;
                    }
                }
            }
        }
        // Include coproduct keys outside the backward constrained closure.
        long ports = 0;
        for (int i = 0; i < counts.length; i++) {
            budget.check();
            if (counts[i].signum() > 0) ports += model.recipes.get(i).inputs().size() + (long) model.recipes.get(i).outputs().size();
        }
        if (ports >= Integer.MAX_VALUE - counts.length) { done = true; return; }
        long bytes = 2048L + 64L * counts.length + 224L * ports;
        if (!budget.tryReserve(bytes)) { done = true; return; }
        memory = bytes;
        nodes = counts.length;
        head = new int[nodes + (int) ports];
        tail = new int[head.length];
        next = new int[(int) ports + 1];
        to = new int[next.length];
    }

    /** Only the ordering heuristic can ignore fully funded dependencies.
     * Cycle and seed analysis require the original physical graph. */
    CountScheduleTopology<K> forOrdering() {
        ordering = model.graphMode == GraphMode.FULL;
        return this;
    }

    boolean step() {
        if (done) return true;
        for (int operation = 0; operation < 64; operation++) {
            budget.check();
            if (recipe < counts.length) {
                int id = recipe++;
                if (counts[id].signum() == 0) continue;
                var rule = model.recipes.get(id);
                for (var input : rule.inputs().entrySet()) {
                    budget.check();
                    K key = input.getKey();
                    if (model.external.contains(key)) continue;
                    int resource = node(key);
                    link(resource, id);
                    if (slack != null) debit(resource - counts.length, counts[id],
                            input.getValue(), rule.outputs().getOrDefault(key, 0L));
                }
                for (K key : rule.outputs().keySet()) {
                    budget.check();
                    if (netSupply && rule.outputs().get(key) <= rule.inputs().getOrDefault(key, 0L)) continue;
                    if (!model.external.contains(key)) link(id, node(key));
                }
            } else if (component == null) {
                path = new int[nodes];
                pending = new int[nodes];
                index = new int[nodes];
                low = new int[nodes];
                component = new int[nodes];
                recipeGroup = new int[counts.length];
            } else if (closing >= 0) {
                assign();
            } else if (depth == 0) {
                if (serial == nodes) return done = true;
                if (index[root] == 0) visit(root);
                root++;
            } else {
                advance();
            }
        }
        return false;
    }

    private int node(K key) {
        Integer old = keys.get(key);
        if (old != null) return old;
        // The bounded transfer view is a lower bound even on a wide inventory.
        if (ordering) {
            long amount = model.stock.getOrDefault(key, 0L);
            // The earlier nodes had zero stock. They cannot pay any input
            // before a producer runs. Never enumerate the entire inventory
            // to decide if an order-only edge reduction might be useful.
            if (slack == null && amount > 0) {
                long bytes = 64L + 16L * next.length;
                if (budget.tryReserve(bytes)) {
                    memory += bytes;
                    firstStocked = nodes;
                    slack = new long[next.length];
                    peakReturn = new long[next.length];
                } else ordering = false;
            }
            if (slack != null) slack[nodes - counts.length] = amount;
        }
        keys.put(key, nodes);
        return nodes++;
    }

    // In any word, every loss can precede the last debit except that
    // debit's own loss. Initial stock therefore pays every prefix when
    // it covers sum(count * max(in-out,0)) + max(min(in,out)).
    private void debit(int key, BigInteger count, long input, long output) {
        long left = slack[key];
        if (left < 0) return;
        long returned = Math.min(input, output);
        peakReturn[key] = Math.max(peakReturn[key], returned);
        long loss = input - returned;
        if (loss > 0)
            slack[key] = count.bitLength() > 63 || count.longValue() > left / loss ? -1 : left - count.longValue() * loss;
    }

    private void link(int from, int dest) {
        int end = tail[from];
        edges++;
        if (end == 0) head[from] = edges;
        else next[end] = edges;
        to[edges] = dest;
        tail[from] = edges;
    }

    // Iterative Tarjan. The active DFS path and the set not yet assigned
    // to an SCC differ when a back edge has kept a child open.
    private void visit(int id) {
        index[id] = low[id] = ++serial;
        // A sink is a finished singleton. Preserve its original SCC
        // number, but omit inactive recipes from the dispatch index.
        if (head[id] == 0) {
            component[id] = ++groups;
            if (id < counts.length && counts[id].signum() != 0) {
                largest = Math.max(largest, 1);
                recipeGroup[id] = ++recipeGroups;
            }
            return;
        }
        path[depth++] = id;
        pending[top++] = id;
    }

    private void advance() {
        int id = path[depth - 1];
        int edge = head[id];
        if (edge != 0) {
            head[id] = next[edge];
            int child = to[edge];
            // Drop the supply edge only. Physical actions still pay all debits.
            if (slack != null && child >= firstStocked &&
                    slack[child - counts.length] >= peakReturn[child - counts.length]) return;
            if (index[child] == 0) visit(child);
            else if (component[child] == 0) low[id] = Math.min(low[id], index[child]);
            return;
        }
        depth--;
        if (low[id] == index[id]) {
            groups++;
            closing = id;
            members = dimensions = 0;
            assign();
        } else {
            int parent = path[depth - 1];
            low[parent] = Math.min(low[parent], low[id]);
        }
    }

    private void assign() {
        int id = pending[--top];
        component[id] = groups;
        // Material-only components have a place in the graph, but never
        // contain a dispatch. Keep a compact order for ready scans.
        if (id < counts.length) {
            if (members == 0) recipeGroups++;
            largest = Math.max(largest, ++members);
            recipeGroup[id] = recipeGroups;
        } else dimensions++;
        if (id == closing) {
            if (members > 1 && dimensions == 1) {
                if (singleResource == null) singleResource = new BitSet();
                singleResource.set(recipeGroups);
            }
            closing = -1;
        }
    }

    // Keep the order and component map. Tarjan work lists, links and
    // opening-stock tests are dead after the last component closes.
    void seal() {
        if (head == null || !available()) return;
        head = tail = next = to = path = pending = index = low = null;
        slack = peakReturn = null;
        long retained = 2048L + 64L * counts.length + 224L * keys.size();
        budget.release(memory - retained);
        memory = retained;
    }

    boolean available() { return done && component != null; }
    int recipeGroups() { return recipeGroups; }
    int largestGroup() { return largest; }
    BitSet singleResource() { return singleResource; }

    // Every recipe in a nontrivial SCC has at least one input in it.
    K resource(int recipe) {
        for (var key : model.recipes.get(recipe).inputs().keySet()) {
            budget.check();
            var node = keys.get(key);
            if (node != null && component[recipe] == component[node]) return key;
        }
        throw new IllegalStateException();
    }

    int[] membership() { return recipeGroup; }
    int position(int recipe) { return recipeGroups + 1 - recipeGroup[recipe]; }

    // Roots close in reverse topological order.
    int[] result() {
        if (!available()) return null;
        int[] result = new int[counts.length];
        for (int i = 0; i < result.length; i++) {
            budget.check();
            result[i] = groups + 1 - component[i];
        }
        return result;
    }

    int component(K key) {
        Integer id = keys.get(key);
        return !available() || id == null ? -1 : groups + 1 - component[id];
    }

    @Override public void close() { budget.release(memory); memory = 0; }
}
