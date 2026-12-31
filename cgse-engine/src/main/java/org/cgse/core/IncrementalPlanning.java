// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Verified candidates for a changed order. A declined repair is inconclusive.
 * The request owner decides whether to widen the model. */
final class IncrementalPlanning {
    private IncrementalPlanning() {}

    // Bound the synchronous candidate, including physical replay.
    private static final int MAX_STATES = 1024;
    private static final int MAX_PORTS = 8192;

    /** Only positive occurrences in the submitted program establish a domain.
     * A recipe table can contain dormant bindings. History can belong to an
     * earlier program which used the same ids for different physical inputs. */
    static List<String> selectedStates(GraphPlan<?> plan) {
        var active = plan.patternTimesExact().keySet();
        if (active.size() < 2 || active.size() > MAX_STATES) return List.of();
        return List.copyOf(active);
    }

    private record Path<K>(List<GraphRecipe<K>> stages, int slot, Set<K> materials) {}

    static <K> boolean validStateBindings(GraphPlan<K> plan, List<String> selected) {
        return plan.recipes().size() == selected.size() && path(plan, selected) != null;
    }

    private static <K> Path<K> path(GraphPlan<K> plan, List<String> selected) {
        if (!plan.feasible() || !plan.missingExact().isEmpty() || !plan.seeds().isEmpty() ||
                selected.size() < 2 || selected.size() > MAX_STATES) return null;
        var active = plan.patternTimesExact();
        if (active.isEmpty() || active.size() > selected.size()) return null;
        var ids = new HashSet<>(selected);
        if (ids.size() != selected.size() || !ids.containsAll(active.keySet())) return null;
        var first = plan.recipes().get(selected.get(0));
        var other = plan.recipes().get(selected.get(1));
        if (first == null || other == null) return null;
        int width = first.slots().size();
        if (width > MAX_PORTS / selected.size() - 2 || other.slots().size() != width) return null;
        int slot = -1;
        for (int i = 0; i < width; i++) {
            if (!first.slots().get(i).equals(other.slots().get(i))) {
                if (slot >= 0) return null;
                slot = i;
            }
        }
        if (slot < 0) return null;
        var fixed = new HashSet<K>();
        fixed.add(plan.target());
        for (int i = 0; i < width; i++) {
            var input = first.slots().get(i);
            if (input.configuration() || input.key().equals(plan.target())) return null;
            if (i != slot) fixed.add(input.key());
        }
        var byInput = new HashMap<K, GraphRecipe<K>>();
        var successor = new HashMap<K, K>();
        var outputs = new HashSet<K>();
        for (String id : selected) {
            var recipe = plan.recipes().get(id);
            if (recipe == null || !id.equals(recipe.id()) || !first.binding().equals(recipe.binding()) ||
                    recipe.slots().size() != width || !recipe.configurationInputs().isEmpty() ||
                    recipe.outputs().size() != 2 || recipe.outputs().getOrDefault(plan.target(), 0L) != 1) return null;
            for (int i = 0; i < width; i++)
                if (i != slot && !first.slots().get(i).equals(recipe.slots().get(i))) return null;
            var state = recipe.slots().get(slot);
            if (state.amount() != 1 || state.inputSlot() != first.slots().get(slot).inputSlot() ||
                    fixed.contains(state.key()) || byInput.put(state.key(), recipe) != null) return null;
            for (var entry : recipe.outputs().entrySet()) {
                K out = entry.getKey();
                if (out.equals(plan.target())) continue;
                if (entry.getValue() != 1 || fixed.contains(out) || !outputs.add(out)) return null;
                successor.put(state.key(), out);
            }
        }
        K head = null;
        for (K key : byInput.keySet()) {
            if (outputs.contains(key)) continue;
            if (head != null) return null;
            head = key;
        }
        var ordered = new ArrayList<GraphRecipe<K>>(selected.size());
        for (K key = head; key != null && byInput.containsKey(key); key = successor.get(key))
            ordered.add(byInput.get(key));
        // Unique predecessors exclude a cycle reachable from a head. A detached
        // cycle or a second chain must not be silently omitted either.
        if (ordered.size() != selected.size()) return null;
        fixed.add(head);
        fixed.addAll(outputs);
        return new Path<>(ordered, slot, fixed);
    }

    /**
     * All selected occurrences run the same binding, debit the same fixed
     * inputs and return one target and one next state. For state i the only
     * varying payment is x[i] <= held[i] + x[i-1]. Topological order realizes
     * those inequalities directly, so no expansion of the old word is needed.
     * Inventory includes settled inputs and irrevocable target receipts only.
     */
    static <K> GraphPlan<K> repairStates(GraphPlan<K> plan, List<String> selected,
                                          Map<String, BigInteger> pending, Map<K, Long> inventory,
                                          BigInteger pendingTarget) {
        if (selected.isEmpty()) selected = selectedStates(plan);
        var path = path(plan, selected);
        if (path == null || inventory.size() > path.materials.size() ||
                !path.materials.containsAll(inventory.keySet())) return null;
        for (long amount : inventory.values()) if (amount < 0) return null;
        long due = plan.amount() - inventory.getOrDefault(plan.target(), 0L);
        if (due <= 0 || !pendingTarget.equals(BigInteger.valueOf(due))) return null;
        var active = plan.patternTimesExact();
        long left = due;
        for (var entry : pending.entrySet()) {
            BigInteger runs = entry.getValue();
            if (runs.signum() <= 0 || runs.bitLength() > 63 || runs.longValue() > left ||
                    runs.compareTo(active.getOrDefault(entry.getKey(), BigInteger.ZERO)) > 0) return null;
            left -= runs.longValue();
        }
        if (left != 0) return null;
        // Retain all old firings that the new states can still pay for.
        var kept = new long[path.stages.size()];
        long previous = 0, moved = 0;
        for (int i = 0; i < kept.length; i++) {
            var stage = path.stages.get(i);
            long requested = pending.getOrDefault(stage.id(), BigInteger.ZERO).longValueExact();
            long held = inventory.getOrDefault(stage.slots().get(path.slot).key(), 0L);
            previous = available(requested, previous, held);
            kept[i] = previous;
            moved += requested - previous;
        }
        // Replace only unfunded occurrences. Each extra firing supplies the
        // next stage, so it never takes a state away from a retained firing.
        previous = 0;
        var word = new ArrayList<PlanStep>();
        for (int i = 0; i < kept.length; i++) {
            var stage = path.stages.get(i);
            long n = kept[i];
            if (moved > 0) {
                long held = inventory.getOrDefault(stage.slots().get(path.slot).key(), 0L);
                n = available(n + moved, previous, held);
                moved -= n - kept[i];
            }
            previous = n;
            if (n > 0) word.add(new PlanStep.Batch(stage.id(), n));
        }
        if (moved != 0) return null;
        // Carry the entire selected path across a shorter suffix, without
        // promoting other recipes that happened to share the binding table.
        var bindings = plan.recipes();
        if (bindings.size() != selected.size()) {
            bindings = new LinkedHashMap<>();
            for (String id : selected) bindings.put(id, plan.recipes().get(id));
        }
        var candidate = GraphPlan.ownedRefill(plan, FrozenPlanSteps.owned(word), bindings,
                ExactAmounts.copy(inventory), Map.of(),
                GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, 0);
        // Neither unchanged counts nor a local correction certify the fixed
        // inputs, batch prefix, or delivery. Replay the entire candidate.
        return PlanVerifier.fundedBatches(candidate) ? candidate : null;
    }

    private static long available(long requested, long previous, long held) {
        return previous >= requested ? requested : previous + Math.min(requested - previous, held);
    }
}
