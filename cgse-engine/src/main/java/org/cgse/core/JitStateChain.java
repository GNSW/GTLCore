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

/** A finite path of already selected, concrete states for one repeated operation.
 * A different physical return can move the next firing back along the path.
 * No equivalence of keys, durability arithmetic or new binding is inferred. */
final class JitStateChain<K> {
    // Bound optional work on the owner thread. Larger and branching programs
    // retain the normal resumable replan.
    private static final int MAX_STATES = 1024;
    private static final int MAX_PORTS = 8192;

    private final List<GraphRecipe<K>> stages;
    private final int slot;
    private final Set<K> materials;

    private JitStateChain(List<GraphRecipe<K>> stages, int slot, Set<K> materials) {
        this.stages = stages;
        this.slot = slot;
        this.materials = materials;
    }

    static <K> JitStateChain<K> capture(GraphPlan<K> plan) {
        var counts = plan.patternTimesExact();
        if (!plan.seeds().isEmpty() || counts.size() < 2 || counts.size() > MAX_STATES) return null;
        var ids = counts.keySet().iterator();
        var first = plan.recipes().get(ids.next());
        var other = plan.recipes().get(ids.next());
        int width = first.slots().size();
        if (width > MAX_PORTS / counts.size() - 2 || other.slots().size() != width) return null;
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
        for (String id : counts.keySet()) {
            var recipe = plan.recipes().get(id);
            if (!id.equals(recipe.id()) || !first.binding().equals(recipe.binding()) ||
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
        var ordered = new ArrayList<GraphRecipe<K>>(counts.size());
        for (K key = head; key != null && byInput.containsKey(key); key = successor.get(key))
            ordered.add(byInput.get(key));
        // Unique predecessors exclude a cycle reachable from a head. A detached
        // cycle or a second chain must not be silently omitted either.
        if (ordered.size() != counts.size()) return null;
        fixed.add(head);
        fixed.addAll(outputs);
        return new JitStateChain<>(ordered, slot, fixed);
    }

    GraphPlan<K> resume(GraphPlan<K> plan, Map<K, Long> inventory, BigInteger pending) {
        if (inventory.size() > materials.size() || !materials.containsAll(inventory.keySet())) return null;
        long left = plan.amount() - inventory.getOrDefault(plan.target(), 0L);
        if (left < 0 || !pending.equals(BigInteger.valueOf(left))) return null;
        var word = new ArrayList<PlanStep>();
        long carried = 0;
        for (var stage : stages) {
            if (left == 0) break;
            K input = stage.slots().get(slot).key();
            long n = carried + Math.min(left - carried, inventory.getOrDefault(input, 0L));
            if (n == 0) continue;
            word.add(new PlanStep.Batch(stage.id(), n));
            left -= n;
            carried = Math.min(n, left);
        }
        if (left != 0) return null;
        var initial = new LinkedHashMap<K, BigInteger>();
        inventory.forEach((k, n) -> initial.put(k, BigInteger.valueOf(n)));
        return GraphPlan.ownedRefill(plan, FrozenPlanSteps.owned(word), plan.recipes(), initial, Map.of(),
                GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, 0);
    }

    /** Both words have the same number of unit deliveries and the same
     * non-state inputs. Each state has exactly one consumer and one producer
     * at most. Refresh only the changed rows, including any truncated tail. */
    void reconcile(K target, List<PlanStep> word, Map<String, BigInteger> runs, Map<K, BigInteger> inputs,
                   Map<K, BigInteger> outputs, Set<K> changed) {
        int pos = 0;
        for (var stage : stages) {
            var batch = pos < word.size() ? (PlanStep.Batch) word.get(pos) : null;
            long count = 0;
            if (batch != null && batch.recipe().equals(stage.id())) {
                count = batch.runs();
                pos++;
            }
            var n = BigInteger.valueOf(count);
            if (n.equals(runs.getOrDefault(stage.id(), BigInteger.ZERO))) continue;
            K input = stage.slots().get(slot).key();
            K output = null;
            for (K key : stage.outputs().keySet()) if (!key.equals(target)) output = key;
            if (count == 0) {
                runs.remove(stage.id());
                inputs.remove(input);
                outputs.remove(output);
            } else {
                runs.put(stage.id(), n);
                inputs.put(input, n);
                outputs.put(output, n);
            }
            changed.add(input);
            changed.add(output);
        }
    }
}
