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
    private boolean declined, batchSensitive, blocked;
    private int[] unmet;
    private int checking, reached;
    private Iterator<K> outputs = Collections.emptyIterator();
    private K gained;
    private Iterator<Integer> unlocking = Collections.emptyIterator();
    private GraphRecipe<K> active;
    private long memory;

    RegionOrder(List<GraphRecipe<K>> recipes, Set<K> internal, Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        this.recipes = recipes;
        this.internal = internal;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
        declined = !reserve(512L + 48L * recipes.size());
        queued = declined ? null : new boolean[recipes.size()];
        done = declined ? null : new boolean[recipes.size()];
    }

    boolean step() {
        if (declined) return true;
        budget.check();
        if (unmet != null) return activate();
        if (index < recipes.size()) {
            var recipe = recipes.get(index);
            batchSensitive |= recipe.batchSensitiveInputs();
            for (K key : recipe.inputs().keySet()) if (internal.contains(key) && !external.contains(key)) {
                budget.check();
                if (!reserve(128)) {
                    declined = true;
                    return true;
                }
                consumers.computeIfAbsent(key, ignored -> new ArrayList<>()).add(index);
                sleeping.merge(key, 1, Integer::sum);
                available.putIfAbsent(key, PlanningInventory.exactAmount(stock, key));
            }
            if (enabled(recipe)) enqueue(index);
            index++;
            return false;
        }
        if (ready.isEmpty()) {
            if (ordered.size() == recipes.size() || batchSensitive) return true;
            unmet = new int[recipes.size()];
            return false;
        }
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
     * A positive net output of any reachable recipe may pay every later
     * debit of that material. Ignore all losses, including earlier uses of
     * the opening stock. This tests full support only, never any subset.
     */
    private boolean activate() {
        if (checking < recipes.size()) {
            int id = checking++;
            if (!done[id]) for (var input : recipes.get(id).inputs().entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                K key = input.getKey();
                if (internal.contains(key) && !external.contains(key) && shortOf(key, input.getValue())) unmet[id]++;
            }
            if (unmet[id] == 0) ready.addLast(id);
            return false;
        }
        if (unlocking.hasNext()) {
            int id = unlocking.next();
            if (unmet[id] > 0 && shortOf(gained, recipes.get(id).inputs().get(gained)) && --unmet[id] == 0)
                ready.addLast(id);
            return false;
        }
        if (outputs.hasNext()) {
            gained = outputs.next();
            if (RecipeCountModel.change(active, gained) > 0) {
                // The first gain wakes every incidence exactly once.
                var waiting = consumers.remove(gained);
                if (waiting != null) unlocking = waiting.iterator();
            }
            return false;
        }
        if (ready.isEmpty()) {
            blocked = reached < recipes.size();
            return true;
        }
        active = recipes.get(ready.removeFirst());
        reached++;
        outputs = active.outputs().keySet().iterator();
        return false;
    }

    private boolean shortOf(K key, long cost) {
        return PlanningInventory.exactAmount(stock, key).compareTo(BigInteger.valueOf(cost)) < 0;
    }

    boolean blockedSupport() { return blocked; }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    void close() {
        budget.release(memory);
        memory = 0;
    }
}
