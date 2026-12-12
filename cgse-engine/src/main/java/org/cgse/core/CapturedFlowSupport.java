// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.*;

/**
 * Request-local reachability for the positive flow proposal only. A supported
 * key may have insufficient quantity. Absence never changes catalog coverage,
 * a supply preview or a negative proof. All indices refer to captured entries.
 */
final class CapturedFlowSupport<K> implements AutoCloseable {
    private static final class Rule<K> {
        final CapturedRecipe<K> recipe;
        final BitSet enabled = new BitSet();
        final ArrayDeque<K> returns = new ArrayDeque<>();
        int outputs;
        Rule(CapturedRecipe<K> recipe) { this.recipe = recipe; }
        boolean ready() { return enabled.cardinality() == recipe.inputs().size(); }
    }
    private record Edge<K>(Rule<K> rule, int slot, K returned) {}

    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final Map<Integer, Rule<K>> rules = new HashMap<>();
    private final Map<K, ArrayDeque<Edge<K>>> consumers = new HashMap<>();
    private final ArrayDeque<K> needed = new ArrayDeque<>(), available = new ArrayDeque<>();
    private final Set<K> reached = new HashSet<>();
    private final ArrayDeque<Rule<K>> publishing = new ArrayDeque<>();
    private Iterator<Integer> providers = Collections.emptyIterator();
    private Rule<K> reading;
    private int slot, candidate;
    private boolean complete, declined;
    private long memory;

    CapturedFlowSupport(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                        Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        this.entries = entries;
        this.producers = producers;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
    }

    void root(K key) {
        if (consumers.containsKey(key) || !reserve(320)) return;
        consumers.put(key, new ArrayDeque<>());
        needed.addLast(key);
        if (external.contains(key) || PlanningInventory.exactAmount(stock, key).signum() > 0) publish(key);
    }

    private boolean reserve(long bytes) {
        if (declined || !budget.tryReserve(bytes)) {
            declined = true;
            return false;
        }
        memory += bytes;
        return true;
    }

    private void publish(K key) {
        if (!reached.contains(key) && reserve(96)) {
            reached.add(key);
            available.addLast(key);
        }
    }

    // One producer, candidate, output or dependency edge per iteration. Finish
    // indexing all alternatives before allowing a support mask to escape.
    boolean step() {
        for (int i = 0; i < 32 && !complete && !declined; i++) {
            budget.compilationCheck();
            if (reading != null) index();
            else if (providers.hasNext()) {
                int id = providers.next();
                if (rules.containsKey(id)) continue;
                var recipe = entries.get(id).recipe();
                if (recipe.captureBounded() || !reserve(512L + 8L * recipe.inputs().size())) {
                    declined = true;
                    break;
                }
                reading = new Rule<>(recipe);
                rules.put(id, reading);
                slot = candidate = 0;
                if (reading.ready()) publishing.addLast(reading);
            } else if (!needed.isEmpty()) {
                providers = producers.getOrDefault(needed.removeFirst(), List.of()).iterator();
            } else if (!publishing.isEmpty()) {
                var rule = publishing.getFirst();
                if (rule.outputs < rule.recipe.outputs().size()) {
                    var output = rule.recipe.outputs().get(rule.outputs++);
                    if (output.amount() > 0) publish(output.what());
                } else if (!rule.returns.isEmpty()) publish(rule.returns.removeFirst());
                else publishing.removeFirst();
            } else if (!available.isEmpty()) propagate();
            else {
                complete = true;
                budget.note("flow_support", "sources=" + rules.size() + "; reached=" + reached.size() +
                        "; dependencies=" + consumers.size() + "; negative_proofs=false");
            }
        }
        return complete || declined;
    }

    private void index() {
        if (slot == reading.recipe.inputs().size()) {
            reading = null;
            return;
        }
        var input = reading.recipe.inputs().get(slot);
        if (candidate == input.candidates().size()) {
            slot++;
            candidate = 0;
            return;
        }
        var value = input.candidates().get(candidate++);
        K key = value.stack().what();
        root(key);
        if (reserve(128)) consumers.get(key).addLast(new Edge<>(reading, slot, value.remaining()));
    }

    private void propagate() {
        var edges = consumers.get(available.getFirst());
        if (edges == null || edges.isEmpty()) {
            available.removeFirst();
            return;
        }
        var edge = edges.removeFirst();
        var rule = edge.rule();
        if (rule.ready()) {
            // A late alternative may enable a new conditional return but must
            // not activate any of the other candidates' returns.
            if (edge.returned() != null) publish(edge.returned());
        } else {
            rule.enabled.set(edge.slot());
            if (edge.returned() != null) rule.returns.addLast(edge.returned());
            if (rule.ready()) publishing.addLast(rule);
        }
    }

    boolean supports(K key) { return !complete || reached.contains(key); }
    boolean supportsEntry(int index) {
        var rule = rules.get(index);
        return !complete || rule == null || rule.ready();
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
        consumers.clear();
        rules.clear();
        reached.clear();
        available.clear();
        needed.clear();
        publishing.clear();
    }
}
