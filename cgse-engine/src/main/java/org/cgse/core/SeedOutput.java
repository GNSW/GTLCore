// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * A root may also be a real input. A useful forced word must cover
 * both net inventory and physical output. Append a non-consumed place
 * for gross production, even when the target is an external input.
 * Candidate IDs still name the original recipes for assembly and replay.
 */
final class SeedOutput<K> implements AutoCloseable {
    private final K target;
    private final long amount;
    private final List<GraphRecipe<K>> actions;
    private final PlanningBudget budget;
    private final Object gross = new Object();
    private final Object gain;
    private final Map<String, GraphRecipe<Object>> rows = new HashMap<>();
    private long memory;
    private boolean declined;

    SeedOutput(K target, long amount, boolean external, List<GraphRecipe<K>> actions, PlanningBudget budget) {
        this.target = target;
        // Unlimited external supply erases the balance row. Net growth
        // still requires at least one strictly productive firing.
        this.gain = external ? new Object() : null;
        this.amount = amount;
        this.actions = actions;
        this.budget = budget;
    }

    boolean step() {
        if (declined || ready()) return true;
        var recipe = actions.get(rows.size());
        long bytes = 960L + 88L * recipe.slots().size() + 192L * recipe.inputs().size() + 128L * recipe.outputs().size();
        if (!budget.tryReserve(bytes)) {
            declined = true;
            close();
            return true;
        }
        memory += bytes;
        var slots = new ArrayList<GraphRecipe.Slot<Object>>(recipe.slots().size());
        for (var s : recipe.slots()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            slots.add(new GraphRecipe.Slot<>(s.key(), s.amount(), s.inputSlot(), s.configuration(), s.reusable()));
        }
        var out = new LinkedHashMap<Object, Long>(recipe.outputs());
        budget.operations(PlanningBudget.Operation.SCAN, 0, out.size());
        long credit = recipe.executionOutputs().getOrDefault(target, 0L);
        if (credit > 0) out.put(gross, credit);
        if (gain != null && recipe.outputs().getOrDefault(target, 0L) > recipe.inputs().getOrDefault(target, 0L))
            out.put(gain, 1L);
        rows.put(recipe.id(), new GraphRecipe<>(recipe.id(), recipe.binding(), slots, out));
        return ready();
    }

    boolean ready() { return !declined && rows.size() == actions.size(); }

    BackwardCoverability<Object> search(List<GraphRecipe<K>> order, Map<K, BigInteger> initial,
            Map<K, BigInteger> goals, Set<K> external, long room) {
        var rules = new ArrayList<GraphRecipe<Object>>(order.size());
        for (var r : order) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            rules.add(rows.get(r.id()));
        }
        var augmented = new LinkedHashMap<Object, BigInteger>(goals);
        augmented.put(gross, BigInteger.valueOf(amount));
        if (gain != null) augmented.put(gain, BigInteger.ONE);
        return new BackwardCoverability<>(rules, new LinkedHashMap<>(initial), augmented, new HashSet<>(external),
                List.of(), budget, room);
    }

    @Override public void close() {
        rows.clear();
        budget.release(memory);
        memory = 0;
    }
}
