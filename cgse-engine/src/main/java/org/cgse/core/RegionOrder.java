// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Tries each recipe once, waking only consumers of a resource just produced. */
final class RegionOrder<K> {

    private final List<GraphRecipe<K>> recipes;
    private final Set<K> internal, external;
    private final Map<K, Long> stock;
    private final PlanningBudget budget;
    private final Map<K, BigInteger> available = new HashMap<>();
    private final Map<K, List<Integer>> consumers = new HashMap<>();
    private final Map<K, Integer> sleeping = new HashMap<>();
    private final Deque<Integer> ready = new ArrayDeque<>();
    private final List<GraphRecipe<K>> ordered = new ArrayList<>();
    private final boolean[] queued, done;
    private int index;
    private long memory;

    RegionOrder(List<GraphRecipe<K>> recipes, Set<K> internal, Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        this.recipes = recipes;
        this.internal = internal;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
        queued = new boolean[recipes.size()];
        done = new boolean[recipes.size()];
        reserve(128L + 40L * recipes.size());
    }

    boolean step() {
        budget.check();
        if (index < recipes.size()) {
            var recipe = recipes.get(index);
            for (K key : recipe.inputs().keySet()) if (internal.contains(key) && !external.contains(key)) {
                budget.check();
                consumers.computeIfAbsent(key, ignored -> new ArrayList<>()).add(index);
                sleeping.merge(key, 1, Integer::sum);
                available.putIfAbsent(key, PlanningInventory.exactAmount(stock, key));
                reserve(128);
            }
            if (enabled(recipe)) enqueue(index);
            index++;
            return false;
        }
        if (ready.isEmpty()) return true;
        int id = ready.removeFirst();
        queued[id] = false;
        var recipe = recipes.get(id);
        if (done[id]) return false;
        if (!enabled(recipe)) {
            watch(id, 1);
            return false;
        }
        done[id] = true;
        ordered.add(recipe);
        for (var input : recipe.inputs().entrySet()) if (internal.contains(input.getKey()) && !external.contains(input.getKey())) {
            budget.check();
            available.merge(input.getKey(), BigInteger.valueOf(input.getValue()).negate(), BigInteger::add);
        }
        for (var output : recipe.outputs().entrySet()) {
            budget.check();
            K key = output.getKey();
            if (external.contains(key)) continue;
            available.merge(key, BigInteger.valueOf(output.getValue()), BigInteger::add);
            // A shared catalyst may have thousands of already queued consumers.
            // Returning it must not rescan that whole list after every recipe.
            if (sleeping.getOrDefault(key, 0) == 0) continue;
            for (int consumer : consumers.getOrDefault(key, List.of())) {
                budget.check();
                if (!done[consumer]) enqueue(consumer);
            }
        }
        return ordered.size() == recipes.size();
    }

    private boolean enabled(GraphRecipe<K> recipe) {
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            if (internal.contains(input.getKey()) && !external.contains(input.getKey()) &&
                    available.getOrDefault(input.getKey(), PlanningInventory.exactAmount(stock, input.getKey()))
                            .compareTo(BigInteger.valueOf(input.getValue())) < 0)
                return false;
        }
        return true;
    }

    private void enqueue(int id) {
        if (!queued[id]) {
            queued[id] = true;
            watch(id, -1);
            // Prefer the newly enabled return before consuming another copy of
            // its shared catalyst. Failed choices still go back to sleep.
            ready.addFirst(id);
        }
    }

    private void watch(int id, int change) {
        for (K key : recipes.get(id).inputs().keySet()) if (internal.contains(key) && !external.contains(key)) {
            budget.check();
            sleeping.merge(key, change, Integer::sum);
        }
    }

    List<GraphRecipe<K>> result() {
        return ordered.size() == recipes.size() ? List.copyOf(ordered) : null;
    }

    /**
     * Called after a stalled small-region trial. Ignore all losses and let any
     * reachable positive gain pay an arbitrary later debit. Induction on first
     * uses then rules out firing *all* these recipes if one remains unreachable.
     * This says nothing about subsets, extra feed or alternative purchases.
     */
    boolean blockedSupport() {
        for (var recipe : recipes) if (recipe.batchSensitiveInputs()) return false;
        // The successful prefix is already reachable. Reuse the drained queue's flags.
        System.arraycopy(done, 0, queued, 0, done.length);
        int reached = ordered.size(), before;
        do {
            before = reached;
            for (int i = 0; i < recipes.size(); i++) {
                if (queued[i] || !canActivate(recipes.get(i))) continue;
                queued[i] = true;
                reached++;
            }
        } while (reached != before);
        return reached < recipes.size();
    }

    private boolean canActivate(GraphRecipe<K> recipe) {
        debit: for (var input : recipe.inputs().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            K key = input.getKey();
            if (external.contains(key) || !internal.contains(key) ||
                    PlanningInventory.exactAmount(stock, key).compareTo(BigInteger.valueOf(input.getValue())) >= 0) continue;
            for (int j = 0; j < queued.length; j++) if (queued[j]) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (RecipeCountModel.change(recipes.get(j), key) > 0) continue debit;
            }
            return false;
        }
        return true;
    }

    private void reserve(long bytes) {
        budget.reserve(bytes);
        memory += bytes;
    }

    void close() {
        budget.release(memory);
        memory = 0;
    }
}
