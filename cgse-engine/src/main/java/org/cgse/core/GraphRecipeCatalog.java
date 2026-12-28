// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.*;

/** Immutable recipe ownership and a bounded, inventory-independent startup index.
 * Preparation is charged and sliced by the guard that first needs it. */
final class GraphRecipeCatalog<K> extends AbstractList<GraphRecipe<K>> implements RandomAccess {
    private static final long MAX_STARTUP_BYTES = 16L << 20;
    private final List<GraphRecipe<K>> recipes;
    // Borrow the owning compiler's immutable physical-output index. No second
    // per-key hash table or unbudgeted recipe scan is needed for boundaries.
    private Map<K, List<GraphRecipe<K>>> producers;
    record Startup<K>(Map<K, List<GraphRecipe<K>>> growing, Map<K, List<GraphRecipe<K>>> returned,
                      Set<K> transfers, Set<K> lotGains) {}
    private volatile Startup<K> startup;
    private long startupBytes;

    GraphRecipeCatalog(List<GraphRecipe<K>> recipes) { this.recipes = List.copyOf(recipes); }
    @Override public GraphRecipe<K> get(int index) { return recipes.get(index); }
    @Override public int size() { return recipes.size(); }
    List<GraphRecipe<K>> fixedRecipes() { return recipes; }

    /** Attach exactly once, before the owning compiler is published. */
    void producerIndex(Map<K, List<GraphRecipe<K>>> index) {
        if (producers != null) throw new IllegalStateException("Producer index already attached");
        producers = Collections.unmodifiableMap(index);
    }

    boolean producerIndexAvailable() { return producers != null; }
    boolean soleProducer(Object key, GraphRecipe<?> recipe) {
        var sources = producers == null ? null : producers.get(key);
        return sources != null && sources.size() == 1 && sources.get(0) == recipe;
    }

    boolean onlySourceIn(Object key, Map<String, ?> region) {
        var sources = producers == null ? null : producers.get(key);
        return sources != null && sources.size() == 1 && region.containsKey(sources.get(0).id());
    }

    boolean hasProducer(Object key) {
        // Explicit orderings may include keys with zero physical producers.
        var recipes = producers == null ? null : producers.get(key);
        return recipes != null && !recipes.isEmpty();
    }

    Startup<K> startup() { return startup; }

    /** The caller transfers a completed index and must never mutate it again. */
    synchronized Startup<K> rememberStartup(Map<K, List<GraphRecipe<K>>> index,
                                           Map<K, List<GraphRecipe<K>>> returned, Set<K> transfers, Set<K> lotGains, long bytes) {
        if (startup == null && bytes <= MAX_STARTUP_BYTES) {
            startupBytes = bytes;
            startup = new Startup<>(Collections.unmodifiableMap(index), Collections.unmodifiableMap(returned),
                    Collections.unmodifiableSet(transfers), Collections.unmodifiableSet(lotGains));
        }
        return startup;
    }

    synchronized GraphCompiler.CacheEntry startupMetrics() {
        return new GraphCompiler.CacheEntry(startup == null ? 0 : 1,
                startup == null ? 0 : startup.growing.size() + startup.returned.size(), startupBytes, 0, 0, 0);
    }
}
