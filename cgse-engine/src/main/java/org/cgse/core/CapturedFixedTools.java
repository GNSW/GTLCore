// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Optional, positive-only input view for the existing physical state planner.
 * A stocked exact fixed point can avoid both wear and enumerating alternate
 * tools. It remains a real input with its original key, rule and return.
 */
final class CapturedFixedTools<K> implements AutoCloseable {
    private final List<CapturedCatalog.Entry<K>> sources;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final List<CapturedCatalog.Entry<K>> selected = new ArrayList<>();
    private List<CapturedRecipe.Input<K>> changed;
    // Simultaneous slots in one firing cannot each claim the same tool.
    // Retain the original choices where a stocked projection runs out.
    private Map<K, Long> claimed;
    private List<CapturedRecipe.Candidate<K>> fixed;
    private int slot, candidate;
    private long bytes;
    private boolean matched;

    CapturedFixedTools(List<CapturedCatalog.Entry<K>> sources, Map<K, Long> stock,
                       Set<K> external, PlanningBudget budget) {
        this.sources = sources;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
    }

    static boolean possible(CapturedRecipe.Input<?> input, CapturedRecipe.Candidate<?> value) {
        return input.candidates().size() > 1 && value.family() != null && !value.configuration() &&
                !value.reusable() && value.stack().amount() == 1 && value.stack().what().equals(value.remaining());
    }

    private boolean eligible(CapturedRecipe.Input<K> input, CapturedRecipe.Candidate<K> value) {
        if (!possible(input, value)) return false;
        var key = value.stack().what();
        var family = value.family();
        return !external.contains(key) && stock.getOrDefault(key, 0L) -
                (claimed == null ? 0L : claimed.getOrDefault(key, 0L)) >= input.multiplier() &&
                family.accepts(key) && family.capacity(key) == Long.MAX_VALUE && key.equals(family.nominalAfterOne(key));
    }

    boolean step() {
        budget.compilationCheck();
        if (bytes == 0 && !reserve(256L + 24L * sources.size())) return true;
        if (selected.size() == sources.size()) return true;
        var source = sources.get(selected.size());
        var recipe = source.recipe();
        if (slot < recipe.inputs().size()) {
            var input = recipe.inputs().get(slot);
            if (input.multiplier() > 0 && input.candidates().size() > 1 && candidate < input.candidates().size()) {
                var value = input.candidates().get(candidate++);
                if (eligible(input, value)) {
                    // Keep every stocked fixed point. Two simultaneous slots
                    // can require distinct tools even when both return intact.
                    if (!reserve(fixed == null ? 112 : 32)) return true;
                    if (fixed == null) fixed = new ArrayList<>(1);
                    fixed.add(value);
                }
                return false;
            }
            if (fixed != null && fixed.size() < input.candidates().size()) {
                if (changed == null) {
                    if (!reserve(384L + 144L * recipe.inputs().size())) return true;
                    changed = new ArrayList<>(recipe.inputs());
                    claimed = new HashMap<>();
                }
                // Reserve one admissible representative, not all alternatives.
                // The physical solve remains responsible for the joint binding.
                var key = fixed.get(0).stack().what();
                if (!claimed.containsKey(key) && !reserve(128)) return true;
                claimed.merge(key, input.multiplier(), Math::addExact);
                changed.set(slot, new CapturedRecipe.Input<>(input.multiplier(), fixed, input.mode()));
            }
            fixed = null;
            slot++;
            candidate = 0;
        } else {
            if (changed == null) selected.add(source);
            else {
                selected.add(new CapturedCatalog.Entry<>(source.id(), source.binding(),
                        new CapturedRecipe<>(changed, recipe.outputs(), recipe.external(), true)));
                matched = true;
                changed = null; claimed = null;
            }
            slot = 0;
        }
        return false;
    }

    List<CapturedCatalog.Entry<K>> result() {
        return matched && selected.size() == sources.size() ? selected : null;
    }

    private boolean reserve(long extra) {
        if (!budget.tryReserve(extra)) return false;
        bytes += extra;
        return true;
    }

    @Override public void close() {
        if (bytes > 0) budget.release(bytes);
        bytes = 0;
        selected.clear();
        changed = null; claimed = null;
        fixed = null;
    }
}
