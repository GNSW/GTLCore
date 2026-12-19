// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.*;

/** Display-only transfer from a finite FULL preview to its verified physical retry. */
final class CapturedRefillSources<K> implements AutoCloseable {
    private final GraphPlan<K> preview, restored;
    private final PlanningBudget budget;
    private final Iterator<K> missing;
    private final Map<K, GraphPlan.MissingSource> labels = new LinkedHashMap<>();
    private final Set<K> cyclic = new HashSet<>();
    private final Set<K> pathKeys = new LinkedHashSet<>();
    private final Map<String, GraphRecipe<K>> bindings = new HashMap<>();
    private final List<List<GraphRecipe<K>>> cycles = new ArrayList<>();
    private Iterator<GraphRecipe<K>> recipes;
    private List<GraphRecipe<K>> path;
    private int cycle;
    private long memory;

    CapturedRefillSources(GraphPlan<K> preview, GraphPlan<K> restored, PlanningBudget budget) {
        this.preview = preview;
        this.restored = restored;
        this.budget = budget;
        missing = restored.missingExact().keySet().iterator();
    }

    boolean step() {
        for (int i = 0; i < 64; i++) {
            if (missing.hasNext()) {
                if (!budget.tryRefillDiagnostic()) return true;
                K key = missing.next();
                if (!restored.missingExact().get(key).equals(preview.missingExact().get(key))) continue;
                var source = preview.missingBoundary(key).source();
                if (source == GraphPlan.MissingSource.UNASSESSED) continue;
                if (!reserve(320)) return true;
                if (source == GraphPlan.MissingSource.CYCLE_BOUNDARY) cyclic.add(key);
                else labels.put(key, source);
            } else if (cyclic.isEmpty() || cycle == preview.refillCycles().size()) {
                return true;
            } else if (!budget.tryRefillCycleView()) {
                return true;
            } else if (recipes == null) {
                recipes = restored.recipes().values().iterator();
            } else if (recipes.hasNext()) {
                // One pass over selected bindings, even for many overlapping
                // cycles. Multiple transitions of one binding are ambiguous.
                var recipe = recipes.next();
                if (!reserve(96)) return true;
                String binding = recipe.binding();
                bindings.put(binding, bindings.containsKey(binding) ? null : recipe);
            } else {
                var original = preview.refillCycles().get(cycle);
                if (path == null) {
                    if (original.isEmpty()) { cycle++; continue; }
                    if (!reserve(128L + 16L * original.size())) return true;
                    path = new ArrayList<>(original.size());
                    pathKeys.clear();
                }
                var row = remap(original.get(path.size()));
                if (row == null) {
                    // A display-only edge must never substitute a different
                    // tool state or collide with a recovered execution ID.
                    path = null;
                    cycle++;
                } else {
                    // RefillCycleView orders the rows around a closed path.
                    // A single path can explain several missing materials.
                    var previous = path.isEmpty() ? original.get(original.size() - 1) : path.get(path.size() - 1);
                    for (K key : row.inputs().keySet()) {
                        if (cyclic.contains(key) && previous.outputs().getOrDefault(key, 0L) >
                                previous.inputs().getOrDefault(key, 0L)) pathKeys.add(key);
                    }
                    path.add(row);
                    if (path.size() == original.size()) {
                        if (!pathKeys.isEmpty()) {
                            cycles.add(Collections.unmodifiableList(path));
                            for (K key : pathKeys) labels.put(key, GraphPlan.MissingSource.CYCLE_BOUNDARY);
                        }
                        path = null;
                        cycle++;
                    }
                }
            }
        }
        return false;
    }

    private GraphRecipe<K> remap(GraphRecipe<K> row) {
        if (row.slots().size() > PlanRingView.MAX_SLOTS || row.outputs().size() > PlanRingView.MAX_SLOTS) return null;
        var selected = restored.recipes().get(row.id());
        if (selected != null) return selected.equals(row) ? selected : null;
        var renamed = bindings.get(row.binding());
        if (renamed != null)
            return renamed.slots().equals(row.slots()) && renamed.outputs().equals(row.outputs()) ? renamed : null;
        if (bindings.containsKey(row.binding()) || preview.recipes().containsKey(row.id())) return null;
        return row; // Unselected catalog source in both plans.
    }

    GraphPlan<K> result() {
        if (labels.isEmpty()) return restored;
        return restored.withMissingSources(GraphPlan.MissingSource.UNASSESSED, labels).withRefillCycles(cycles);
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    @Override public void close() { budget.release(memory); memory = 0; }
}
