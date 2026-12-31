// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Map;
import java.util.Set;

/** Builds depth and price proposals. Only the ordinary planner can validate them. */
final class GraphSourceScout<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final K target;
    private final Map<K, Long> stock;
    private final Set<K> external, seeds;
    private final boolean force;
    private final PlanningBudget budget;
    private GraphSourceRanking<K> ranking;
    private GraphSourceAssignment<K> route;
    private boolean byCost, done, pending;

    GraphSourceScout(GraphCompiler<K> compiler, K target, Map<K, Long> stock, Set<K> external,
                     Set<K> seeds, boolean force, PlanningBudget budget) {
        this.compiler = compiler;
        this.target = target;
        this.stock = stock;
        this.external = external;
        this.seeds = seeds;
        this.force = force;
        this.budget = budget;
        ranking = GraphSourceRanking.create(compiler, stock, external, target, force, budget);
        done = ranking == null;
    }

    /** Poll on every visit, including the final one. An unconsumed proposal
     * remains attached to this owner until the next poll or explicit close. */
    boolean step() {
        if (done || pending) return done;
        if (!ranking.step()) return false;
        if (route == null)
            route = new GraphSourceAssignment<>(compiler, target, 1L, stock, seeds, Map.of(), external::contains,
                    Set.of(), Map.of(), Map.of(), force, byCost, false, budget);
        if (!route.step(ranking)) return false;
        pending = true;
        return done = byCost || route.result() == null;
    }

    Map<K, Integer> poll() {
        if (!pending) return null;
        pending = false;
        byCost = true;
        var result = route.result();
        route.close();
        route = null;
        return result == null || result.isEmpty() ? null : result;
    }

    @Override public void close() {
        if (ranking != null) ranking.close();
        if (route != null) route.close();
        ranking = null;
        route = null;
        pending = false;
        done = true;
    }
}
