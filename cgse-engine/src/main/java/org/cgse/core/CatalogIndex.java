// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/** Resumable producer indexing, including immutable publication of large catalogs. */
public final class CatalogIndex<K> {

    private final List<GraphRecipe<K>> catalog;
    private final Map<K, List<GraphRecipe<K>>> producers = new LinkedHashMap<>();
    private final Set<String> ids = new HashSet<>();
    private int cursor;
    private final GraphCompiler<K> parent;
    private Iterator<K> outputs;
    private Iterator<Map.Entry<K, List<GraphRecipe<K>>>> freezing;
    private GraphCompiler<K> result;

    public CatalogIndex(List<GraphRecipe<K>> catalog) {
        this(catalog, null);
    }

    CatalogIndex(List<GraphRecipe<K>> catalog, GraphCompiler<K> parent) {
        this.catalog = List.copyOf(catalog);
        this.parent = parent;
    }

    public boolean step(PlanningBudget budget) {
        if (result != null) { budget.checkCancellation(); return true; }
        budget.compilationCheck();
        if (cursor < catalog.size()) {
            GraphRecipe<K> recipe = catalog.get(cursor);
            if (outputs == null) {
                if (!ids.add(recipe.id())) throw new IllegalArgumentException("Duplicate recipe ID: " + recipe.id());
                outputs = recipe.executionOutputs().keySet().iterator();
            }
            for (int i = 0; i < 32 && outputs.hasNext(); i++)
                producers.computeIfAbsent(outputs.next(), ignored -> new ArrayList<>()).add(recipe);
            if (!outputs.hasNext()) {
                cursor++;
                outputs = null;
            }
        } else {
            if (freezing == null) freezing = producers.entrySet().iterator();
            if (freezing.hasNext()) {
                var entry = freezing.next();
                entry.setValue(List.copyOf(entry.getValue()));
            } else {
                var index = Collections.unmodifiableMap(producers);
                var frozen = new GraphRecipeCatalog<>(catalog, index);
                result = new GraphCompiler<>(frozen, index, parent == null ? GraphMode.FULL : parent.mode(),
                        parent == null ? null : parent.verificationCatalog());
                ids.clear();
                return true;
            }
        }
        return false;
    }

    public GraphCompiler<K> result() {
        if (result == null) throw new IllegalStateException("Catalog index incomplete");
        return result;
    }
}
