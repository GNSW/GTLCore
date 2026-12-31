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
        final int index;
        int outputs, level = 1;
        Rule(CapturedRecipe<K> recipe, int index) { this.recipe = recipe; this.index = index; }
        boolean ready() { return enabled.cardinality() == recipe.inputs().size(); }
    }
    private record Edge<K>(Rule<K> rule, int slot, K returned) {}

    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private Set<K> advances = Set.of();
    private final PlanningBudget budget;
    private final Map<Integer, Rule<K>> rules = new HashMap<>();
    private final Map<K, ArrayDeque<Edge<K>>> consumers = new HashMap<>();
    private final ArrayDeque<K> needed = new ArrayDeque<>(), available = new ArrayDeque<>();
    private final Map<K, Integer> reached = new HashMap<>();
    private final Map<Integer, Integer> gateways;
    private boolean hasReturns;
    private final ArrayDeque<Rule<K>> publishing = new ArrayDeque<>();
    private Iterator<Integer> providers = Collections.emptyIterator();
    private Rule<K> reading;
    private int slot, candidate;
    private boolean complete, declined;
    private long memory;
    CapturedFlowSupport(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                        Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        this(entries, producers, stock, external, budget, false);
    }

    CapturedFlowSupport(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                        Map<K, Long> stock, Set<K> external, PlanningBudget budget, boolean trackLevels) {
        gateways = trackLevels ? new HashMap<>() : null;
        this.entries = entries;
        this.producers = producers;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
    }

    void advances(Set<K> keys) { advances = keys; }

    void root(K key) {
        if (consumers.containsKey(key) || !reserve(320)) return;
        consumers.put(key, new ArrayDeque<>());
        needed.addLast(key);
        if (external.contains(key) || advances.contains(key) || PlanningInventory.exactAmount(stock, key).signum() > 0)
            publish(key, 0);
    }

    private boolean reserve(long bytes) {
        if (declined || !budget.tryReserve(bytes)) {
            declined = true;
            return false;
        }
        memory += bytes;
        return true;
    }

    private void publish(K key, int level) {
        if (!reached.containsKey(key) && reserve(gateways == null ? 96 : 128)) {
            reached.put(key, level);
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
                reading = new Rule<>(recipe, id);
                rules.put(id, reading);
                slot = candidate = 0;
                if (reading.ready()) publishing.addLast(reading);
            } else if (!needed.isEmpty()) {
                providers = producers.getOrDefault(needed.removeFirst(), List.of()).iterator();
            } else if (!publishing.isEmpty()) {
                var rule = publishing.getFirst();
                if (rule.outputs < rule.recipe.outputs().size()) {
                    var output = rule.recipe.outputs().get(rule.outputs++);
                    if (output.amount() > 0) {
                        publish(output.what(), rule.level);
                        if (gateways != null && reached.getOrDefault(output.what(), -1) == rule.level)
                            gateways.merge(rule.level, rule.index, (a, b) -> a.equals(b) ? a : -1);
                    }
                } else if (!rule.returns.isEmpty()) publish(rule.returns.removeFirst(), rule.level);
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
        if (!reserve(128)) return;
        var list = consumers.get(key);
        hasReturns |= value.remaining() != null;
        list.addLast(new Edge<>(reading, slot, value.remaining()));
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
            if (edge.returned() != null) publish(edge.returned(), rule.level);
        } else {
            rule.enabled.set(edge.slot());
            if (edge.returned() != null) rule.returns.addLast(edge.returned());
            if (rule.ready()) {
                if (gateways != null) rule.level = reached.get(available.getFirst()) + 1;
                publishing.addLast(rule);
            }
        }
    }

    // In the optimistic FIFO closure an output's distance is at most
    // one plus the last required input's distance. The first physical
    // firing to reach level d or higher must therefore cross level d.
    // If only one producer crosses it, at least one firing is necessary.
    boolean requiredFor(int index, K target) {
        if (!complete || hasReturns || gateways == null) return false;
        var rule = rules.get(index);
        return rule != null && rule.level <= reached.getOrDefault(target, 0) &&
                gateways.getOrDefault(rule.level, -1) == index;
    }

    // Input nodes remain indexed even if all alternatives using that
    // material were filtered out of the stock-only count model.
    Set<K> indexedInputs(Set<K> discovered) { return complete ? consumers.keySet() : discovered; }

    boolean supports(K key) { return !complete || reached.containsKey(key); }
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
        if (gateways != null) gateways.clear();
        available.clear();
        needed.clear();
        publishing.clear();
    }
}
