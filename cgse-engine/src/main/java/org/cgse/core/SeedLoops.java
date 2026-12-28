// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Return paths in the selected physical word. An input may be read
 * without becoming an output, including when another available route
 * happens to manufacture that same key.
 */
final class SeedLoops<K> {
    private final Map<K, List<GraphRecipe<K>>> producers = new HashMap<>();
    private final Deque<K> todo = new ArrayDeque<>();
    private final Set<K> walked = new HashSet<>();
    private K root;
    private Iterator<K> keys;
    private Map<K, BigInteger> lost;

    void include(GraphRecipe<K> recipe) {
        for (K key : recipe.executionOutputs().keySet())
            producers.computeIfAbsent(key, ignored -> new ArrayList<>()).add(recipe);
    }

    boolean produces(K key) {
        return producers.containsKey(key);
    }

    // The index and traversal workspace are reused for every
    // material query on this word.
    static long indexBytes(GraphRecipe<?> row) {
        return 80L + 192L * row.executionOutputs().size() + 64L * row.inputs().size();
    }

    static <K> boolean uncovered(SequenceSummary<K> fold, K key, Map<K, Long> retained) {
        return fold.delta(key).signum() >= 0 &&
                fold.required(key).compareTo(BigInteger.valueOf(retained.getOrDefault(key, 0L))) > 0;
    }

    boolean inspect(SequenceSummary<K> fold, Map<K, Long> retained, Set<K> external, PlanningBudget budget) {
        if (keys == null) keys = fold.required().keySet().iterator();
        if (root != null) {
            K key = root;
            if (advance(budget)) {
                if (lost == null) lost = new LinkedHashMap<>();
                lost.put(key, fold.required(key));
            }
        } else if (keys.hasNext()) {
            K key = keys.next();
            if (!external.contains(key) && produces(key) && uncovered(fold, key, retained))
                begin(key);
        } else return true;
        return false;
    }

    Map<K, BigInteger> additional() { return lost == null ? Map.of() : lost; }

    K pending() {
        return root;
    }

    void begin(K key) {
        root = key;
        todo.add(key);
        walked.clear();
        walked.add(key);
    }

    /** Advance one vertex. A positive answer closes the current query. */
    boolean advance(PlanningBudget budget) {
        if (todo.isEmpty()) {
            root = null;
            return false;
        }
        K key = todo.removeFirst();
        for (GraphRecipe<K> recipe : producers.getOrDefault(key, List.of())) {
            for (K input : recipe.inputs().keySet()) {
                budget.check();
                if (input.equals(root)) {
                    root = null;
                    todo.clear();
                    return true;
                }
                if (walked.add(input)) todo.add(input);
            }
        }
        return false;
    }

    /** Index the selected word once. Inactive bindings, zero repetitions
     * and virtual reads cannot supply the return leg of a circulation. */
    static final class Word<K> implements AutoCloseable {
        private final GraphPlan<K> plan;
        private final PlanningBudget budget;
        private final SeedLoops<K> loops = new SeedLoops<>();
        private PlanCountComputation index;
        private Iterator<String> rows;
        private long indexBytes, edgeBytes;

        Word(GraphPlan<K> plan, PlanningBudget budget) {
            this.plan = plan;
            this.budget = budget;
            var known = plan.knownPatternTimes();
            if (known != null) rows = known.keySet().iterator();
            else index = new PlanCountComputation(plan.steps());
        }

        boolean step(SequenceSummary<K> summary, Set<K> external) {
            if (index != null) {
                var live = index.stepSupport(budget);
                long bytes = index.indexBytes();
                budget.reserve(bytes - indexBytes);
                indexBytes = bytes;
                if (live == null) return false;
                rows = live.iterator();
                index = null;
            }
            for (int i = 0; i < 24; i++) {
                budget.check();
                if (rows != null && rows.hasNext()) {
                    GraphRecipe<K> row = plan.recipes().get(rows.next());
                    long bytes = indexBytes(row);
                    budget.reserve(bytes);
                    edgeBytes += bytes;
                    loops.include(row);
                } else {
                    if (rows != null) {
                        rows = null;
                        budget.release(indexBytes);
                        indexBytes = 0;
                    }
                    if (loops.inspect(summary, plan.seeds(), external, budget)) return true;
                }
            }
            return false;
        }

        Map<K, BigInteger> additional() { return loops.additional(); }

        @Override public void close() {
            budget.release(indexBytes + edgeBytes);
            indexBytes = edgeBytes = 0;
        }
    }
}
