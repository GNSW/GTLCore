// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/**
 * Optional ranking of source changes by distance from an unpaid material
 * or unresolved region. The ordinary frontier always retains every key.
 */
final class GraphSourceOrder<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final PlanningBudget budget;
    private final Map<K, GraphRecipe<K>> selected;
    private final Set<String> active;
    private final Iterator<Map.Entry<K, GraphRecipe<K>>> routes;
    private final Iterator<GraphRecipe<K>> unresolved;
    private final Map<K, List<K>> consumers = new HashMap<>();
    private final Set<K> visited = new HashSet<>();
    private final Deque<K> affected = new ArrayDeque<>(), preferred = new ArrayDeque<>();
    private Iterator<K> inputs, affectedKeys;
    private K product;
    private long memory;
    private boolean done;

    GraphSourceOrder(GraphCompiler<K> compiler, Map<K, GraphRecipe<K>> selected, GraphPlan<K> candidate,
                     GraphCompiler.Region<K> region, PlanningBudget budget) {
        this.compiler = compiler;
        this.selected = selected;
        this.budget = budget;
        routes = selected.entrySet().iterator();
        affectedKeys = candidate.missingExact().keySet().iterator();
        unresolved = region == null ? Collections.emptyIterator() : region.recipes().iterator();
        // A missing support index merely permits more ranking hints.
        // This operation never traverses an execution word to count it.
        active = region == null ? candidate.activeBindings() : null;
    }

    boolean step() {
        if (done) return true;
        do {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (inputs != null && inputs.hasNext()) {
                if (!reserve()) return decline();
                consumers.computeIfAbsent(inputs.next(), k -> new ArrayList<>()).add(product);
            } else if (routes.hasNext()) {
                var entry = routes.next();
                var recipe = entry.getValue();
                if (active != null && !active.contains(recipe.id())) continue;
                product = entry.getKey();
                inputs = recipe.inputs().keySet().iterator();
            } else if (affectedKeys.hasNext()) {
                K key = affectedKeys.next();
                if (visited.contains(key)) continue;
                if (!reserve()) return decline();
                visited.add(key);
                affected.addLast(key);
            } else if (unresolved.hasNext()) {
                affectedKeys = unresolved.next().outputs().keySet().iterator();
            } else if (!affected.isEmpty()) {
                K key = affected.removeFirst();
                // Eligibility and exclusions remain with the owner.
                if (selected.containsKey(key) && compiler.producers(key).size() > 1)
                    preferred.addFirst(key);
                affectedKeys = consumers.getOrDefault(key, List.of()).iterator();
            } else {
                if (!preferred.isEmpty()) budget.note("source_order",
                        "related=" + preferred.size() + "; selected=" + selected.size());
                return done = true;
            }
        } while (budget.continueTurn());
        return false;
    }

    // Front insertion in reverse order puts the nearest producer first.
    K poll() {
        return preferred.pollFirst();
    }

    private boolean reserve() {
        if (!budget.tryReserveSpare(128)) return false;
        memory += 128;
        return true;
    }

    private boolean decline() {
        preferred.clear();
        return done = true;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
