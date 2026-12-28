// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Necessary first-use test for a source decision. A missing input of the
 * unique producer is mandatory until its first successful push. Follow such
 * edges backward to the first choice. For each alternative, a chain ending
 * at a short terminal prevents even the first firing. One possible route is
 * only a hint. A blocked choice needs a terminal on EVERY alternative.
 */
final class FirstSupply<K> {
    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock;
    private final PlanningBudget budget;
    private List<GraphRecipe<K>> options;
    K key;
    private final long width;
    private Iterator<GraphRecipe<K>> support;
    private Iterator<K> required;
    private CatalogIndex<K> subset;
    private long estimate = 1024;
    private double fill;
    private int cursor, steps;
    private K checkpoint;
    private int next;
    private GraphRecipe<K> recipe;
    private boolean possible;
    private GraphPlan<K> offered;
    private QuantityAnalysis<K> quantities;
    private long held;
    int ordinal;

    static <K> FirstSupply<K> begin(GraphCompiler<K> compiler, K target, Map<K, Long> stock,
                                     GraphCompiler.Compiled<K> graph, PlanningBudget budget) {
        // Consult the already indexed degree before admitting a scan. A
        // declined turn has not traversed a single source or input arc.
        long width = graph.recipes().size() + (long) graph.selected().size();
        var sources = compiler.producers(target);
        if (sources.size() == 1) {
            if (graph.selected().size() < 2 || sources.get(0).slots().size() != 1) return null;
        } else {
            long opening = stock.getOrDefault(target, 0L);
            // A return cannot start its own absent target. This index
            // walk would immediately revisit the target and stop on a
            // nonproductive hint. Let first-production analysis proceed.
            if (!worthChecking(sources, opening, width) ||
                    opening == 0 && sources.get(0).inputs().containsKey(target)) return null;
        }
        return new FirstSupply<>(compiler, target, stock, width, budget);
    }

    // Prefer a cheap existing count projection unless there is an opening
    // balance to exploit, or even the family exceeds its vertices and ports.
    private static <K> boolean worthChecking(List<GraphRecipe<K>> sources, long opening, long width) {
        if (sources.size() < 2) return false;
        var primary = sources.get(0);
        return opening > 0 || sources.size() > width + primary.inputs().size() + primary.executionOutputs().size();
    }

    private FirstSupply(GraphCompiler<K> compiler, K target, Map<K, Long> stock, long width, PlanningBudget budget) {
        this.compiler = compiler;
        this.stock = stock;
        this.key = target;
        this.width = width;
        this.budget = budget;
        checkpoint = target;
        next = 1;
    }

    boolean applicable() { return options != null; }

    boolean step() {
        for (int i = 0; i < 32; i++) {
            if (options == null) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                var choices = compiler.producers(key);
                if (choices.size() > 1) {
                    if (!worthChecking(choices, stock.getOrDefault(key, 0L), width)) return true;
                    options = choices;
                    continue;
                }
                if (choices.size() != 1 || choices.get(0).slots().size() != 1) return true;
                var input = choices.get(0).slots().get(0);
                if (stock.getOrDefault(input.key(), 0L) >= input.amount()) return true;
                if (revisited(input.key())) return true;
                key = input.key();
                continue;
            }
            if (cursor == options.size()) return true;
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (recipe == null) {
                recipe = options.get(cursor);
                checkpoint = key;
                steps = 0;
                next = 1;
            }
            if (recipe.slots().size() != 1) return hint();
            var input = recipe.slots().get(0);
            K required = input.key();
            long have = stock.getOrDefault(required, 0L);
            if (have >= input.amount() || revisited(required)) return hint();
            var upstream = compiler.producers(required);
            if (upstream.isEmpty()) {
                // Prefer a partially stocked terminal for a possible bill.
                // This does not compare quantities of different materials.
                double ratio = (double) have / input.amount();
                if (offered == null && ratio > fill) {
                    fill = ratio;
                    ordinal = cursor;
                }
                recipe = null;
                cursor++;
            } else if (upstream.size() == 1) {
                recipe = upstream.get(0);
            } else return hint();
        }
        return options != null && cursor == options.size();
    }

    // Constant-space cycle detection on both walks. Seeing a repeated
    // material ends the shortcut, never a negative proof.
    private boolean revisited(K material) {
        if (material.equals(checkpoint)) return true;
        if (++steps == next) {
            checkpoint = material;
            steps = 0;
            if (next <= Integer.MAX_VALUE / 2) next *= 2;
        }
        return false;
    }

    private boolean hint() {
        if (offered != null) return true;
        possible = true;
        ordinal = cursor;
        return true;
    }

    void afterOffer(GraphPlan<K> plan) {
        offered = plan;
        cursor++;
        recipe = null;
    }

    // The chosen supplier can be priced on its own only after all its
    // siblings have failed the necessary first-use test. For every other
    // backward-reachable material the support must contain ALL producers.
    // Include real coproduct arcs. Never infer absence from a search miss.
    boolean quantityStep() {
        if (quantities != null) return quantities.step();
        if (support == null) {
            if (!step()) return false;
            if (cursor != options.size() || !covers(offered.target())) return true;
            support = offered.recipes().values().iterator();
        }
        for (int i = 0; i < 32; i++) {
            if (subset != null) {
                if (!subset.step(budget)) continue;
                quantities = new QuantityAnalysis<>(subset.result(), offered.target(), offered.amount(), stock,
                        Set.of(), Map.of(), Set.of(), budget, true);
                subset = null;
                return false;
            }
            if (required != null && required.hasNext()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (!covers(required.next())) return true;
            } else if (support.hasNext()) {
                budget.check();
                var entry = support.next();
                estimate += 384L + 192L * entry.executionOutputs().size();
                required = entry.inputs().keySet().iterator();
            } else {
                if (!budget.tryReserve(estimate)) return true;
                held = estimate;
                subset = new CatalogIndex<>(List.copyOf(offered.recipes().values()), compiler);
            }
        }
        return false;
    }

    private boolean covers(K material) {
        var list = compiler.producers(material);
        if (list.isEmpty()) return true;
        if (!material.equals(key) && list.size() > 1) return false;
        var source = list.get(material.equals(key) ? ordinal : 0);
        return offered.recipes().get(source.id()) == source;
    }

    boolean proved() { return quantities != null && quantities.blocked(); }

    void close() {
        if (quantities != null) quantities.discard();
        quantities = null;
        subset = null;
        budget.release(held);
        held = 0;
        offered = null;
    }

    boolean blocked() { return !possible && cursor == options.size(); }
}
