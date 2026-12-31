// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/** Immutable consumer adjacency. A visible index always covers the complete catalog in source order. */
final class GraphSourceIndex<K> {
    final List<GraphRecipe<K>> recipes;
    final Map<K, int[]> consumers;
    final long bytes;

    private GraphSourceIndex(List<GraphRecipe<K>> recipes, Map<K, int[]> consumers, long entries) {
        this.recipes = recipes;
        this.consumers = Collections.unmodifiableMap(consumers);
        bytes = 1024L + 80L * consumers.size() + 4L * entries;
    }

    /** Each step consumes one input or freezes one completed adjacency list.
     * Until the last step no other request can observe the partial index. */
    static final class Builder<K> implements AutoCloseable {
        private final List<GraphRecipe<K>> recipes;
        private final PlanningBudget budget;
        private final Map<K, Ints> waiting = new HashMap<>();
        private final Map<K, int[]> consumers = new HashMap<>();
        private Iterator<K> inputs;
        private Iterator<Map.Entry<K, Ints>> freezing;
        private int id;
        private long memory, entries;
        private GraphSourceIndex<K> result;
        private boolean done;

        Builder(List<GraphRecipe<K>> recipes, PlanningBudget budget) {
            this.recipes = recipes;
            this.budget = budget;
        }

        private boolean reserve(long bytes) {
            if (!budget.tryReserve(bytes)) return false;
            memory += bytes;
            return true;
        }

        boolean step() {
            if (done) return true;
            budget.compilationScan();
            if (memory == 0 && !reserve(1024)) return done = true;
            if (id < recipes.size()) {
                if (inputs == null) inputs = recipes.get(id).inputs().keySet().iterator();
                if (!inputs.hasNext()) { inputs = null; id++; return false; }
                K key = inputs.next();
                var list = waiting.get(key);
                if (list == null) {
                    if (!reserve(192)) return done = true;
                    list = new Ints();
                    waiting.put(key, list);
                }
                if (!reserve(16)) return done = true;
                list.add(id);
                entries++;
                return false;
            }
            if (freezing == null) freezing = waiting.entrySet().iterator();
            if (freezing.hasNext()) {
                var entry = freezing.next();
                budget.compilationCharge((entry.getValue().size + 3L) / 4);
                consumers.put(entry.getKey(), entry.getValue().array());
                freezing.remove();
                return false;
            }
            result = new GraphSourceIndex<>(recipes, consumers, entries);
            return done = true;
        }

        GraphSourceIndex<K> result() { return result; }

        @Override public void close() {
            budget.release(memory);
            memory = 0;
            done = true;
        }
    }

    private static final class Ints {
        int[] values = new int[4];
        int size;
        void add(int value) {
            if (size == values.length) values = Arrays.copyOf(values, Math.multiplyExact(size, 2));
            values[size++] = value;
        }
        int[] array() { return Arrays.copyOf(values, size); }
    }
}
