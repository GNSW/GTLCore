// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Necessary startup support clauses, rechecked with every omitted loan granted. */
final class SeedSupport<K> {

    private final List<GraphRecipe<K>> recipes;
    private final List<K> choices;
    private final Map<K, BigInteger> base, loans;
    private final Set<K> external, returned;
    private final K target;
    private final BigInteger amount;
    private final boolean force;
    private final PlanningBudget budget;

    SeedSupport(List<GraphRecipe<K>> recipes, List<K> choices, Map<K, BigInteger> base, Map<K, BigInteger> loans,
                Set<K> external, Set<K> mandatory, K target, long amount, boolean force, PlanningBudget budget) {
        this.recipes = recipes;
        this.choices = choices;
        this.base = base;
        this.loans = loans;
        this.external = external;
        returned = new HashSet<>(choices);
        returned.addAll(mandatory);
        if (!force && base.containsKey(target)) returned.remove(target);
        this.target = target;
        this.amount = BigInteger.valueOf(amount);
        this.force = force;
        this.budget = budget;
    }

    BitSet conflict(BitSet selected) {
        Map<K, BigInteger> initial = initial(selected);
        Set<K> unlimited = closure(initial);
        if (!blocked(initial, unlimited)) return null;
        BitSet cut = new BitSet();
        for (int i = 0; i < choices.size(); i++) {
            budget.check();
            K key = choices.get(i);
            if (!selected.get(i) && !unlimited.contains(key) && loans.get(key).compareTo(initial.getOrDefault(key, BigInteger.ZERO)) > 0)
                cut.set(i);
        }
        // Recompute from original arcs, with every source of every omitted
        // seed enabled. This checks the scope of the clause, not just the
        // failed assignment that suggested it.
        if (!verified(cut)) throw new IllegalStateException("Invalid startup support explanation");
        // Shortening a verified cut is optional. Yield only between
        // independent rechecks, retaining every untested selector.
        for (int i = cut.nextSetBit(0); i >= 0 && !budget.yieldRequested(); i = cut.nextSetBit(i + 1)) {
            cut.clear(i);
            if (!verified(cut)) cut.set(i);
        }
        return cut;
    }

    boolean verified(BitSet cut) {
        BitSet allowed = new BitSet();
        allowed.set(0, choices.size());
        allowed.andNot(cut);
        Map<K, BigInteger> initial = initial(allowed);
        return blocked(initial, closure(initial));
    }

    private Map<K, BigInteger> initial(BitSet selected) {
        var result = new LinkedHashMap<>(base);
        for (int i = selected.nextSetBit(0); i >= 0; i = selected.nextSetBit(i + 1)) result.put(choices.get(i), loans.get(choices.get(i)));
        return result;
    }

    // Before the first strictly increasing firing for a coordinate
    // its balance cannot exceed its opening value. Pure returns and
    // net debits therefore never justify an unlimited supply.
    private boolean grows(GraphRecipe<K> recipe, K key) {
        return recipe.batchSensitiveInputs() || recipe.outputs().get(key) > recipe.inputs().getOrDefault(key, 0L);
    }

    BigInteger floor(Map<K, BigInteger> opening) {
        return SeedLaunch.floor(recipes, target, opening, external, budget);
    }

    boolean blocked(Map<K, BigInteger> opening) {
        return blocked(opening, closure(opening));
    }

    private boolean blocked(Map<K, BigInteger> initial, Set<K> unlimited) {
        BigInteger reserve = force || returned.contains(target) ? initial.getOrDefault(target, BigInteger.ZERO) : BigInteger.ZERO;
        return !unlimited.contains(target) && initial.getOrDefault(target, BigInteger.ZERO).compareTo(reserve.add(amount)) < 0;
    }

    private static final class Watch<K> {
        final GraphRecipe<K> recipe;
        final Iterator<Map.Entry<K, Long>> inputs;
        Watch<K> next;

        Watch(GraphRecipe<K> recipe) {
            this.recipe = recipe;
            inputs = recipe.inputs().entrySet().iterator();
        }
    }

    // Amounts stay fixed while unbounded supplies only grow. Park an action
    // on its first unsatisfied input and resume just after that input as soon
    // as it is supplied. Each physical arc is tested at most once per probe.
    private Set<K> closure(Map<K, BigInteger> initial) {
        return closure(initial, null);
    }

    // Can any producer be supplied before using this material?
    // Its own input cannot be supplied by a recipe reading it, even
    // indirectly, without forming a physical return path.
    boolean independent(K key, Map<K, BigInteger> initial) {
        return closure(initial, key).contains(key);
    }

    private Set<K> closure(Map<K, BigInteger> initial, K omitted) {
        long memory = 512L + 224L * recipes.size();
        if (!budget.tryReserve(memory)) return scan(initial, omitted);
        try {
            Set<K> unlimited = new HashSet<>(external);
            if (omitted == null && !blocked(initial, unlimited)) return unlimited;
            Map<K, Watch<K>> waiting = new HashMap<>();
            Deque<Watch<K>> ready = new ArrayDeque<>();
            var pending = recipes.iterator();
            loop:
            while (!ready.isEmpty() || pending.hasNext()) {
                Watch<K> watch = ready.isEmpty() ? new Watch<>(pending.next()) : ready.removeLast();
                if (omitted != null && watch.recipe.inputs().containsKey(omitted)) {
                    budget.check();
                    continue;
                }
                while (watch.inputs.hasNext()) {
                    budget.check();
                    var input = watch.inputs.next();
                    K key = input.getKey();
                    if (!unlimited.contains(key) && initial.getOrDefault(key, BigInteger.ZERO)
                            .compareTo(BigInteger.valueOf(input.getValue())) < 0) {
                        watch.next = waiting.put(key, watch);
                        continue loop;
                    }
                }
                for (K output : watch.recipe.outputs().keySet()) {
                    budget.check();
                    if (!grows(watch.recipe, output) || !unlimited.add(output)) continue;
                    if ((omitted == null ? target : omitted).equals(output)) return unlimited;
                    for (var wake = waiting.remove(output); wake != null; wake = wake.next) {
                        budget.check();
                        ready.addLast(wake);
                    }
                }
            }
            return unlimited;
        } finally {
            budget.release(memory);
        }
    }

    private Set<K> scan(Map<K, BigInteger> initial, K omitted) {
        Set<K> unlimited = new HashSet<>(external);
        boolean changed;
        do {
            changed = false;
            for (var recipe : recipes) {
                if (omitted != null && recipe.inputs().containsKey(omitted)) {
                    budget.check();
                    continue;
                }
                boolean enabled = true;
                for (var input : recipe.inputs().entrySet()) {
                    budget.check();
                    if (!unlimited.contains(input.getKey()) && initial.getOrDefault(input.getKey(), BigInteger.ZERO)
                            .compareTo(BigInteger.valueOf(input.getValue())) < 0) {
                        enabled = false;
                        break;
                    }
                }
                // Outputs are optimistic unbounded supplies; inputs are never
                // spent. Failure of this relaxation is a necessary condition.
                if (enabled) for (K output : recipe.outputs().keySet()) {
                    budget.check();
                    if (grows(recipe, output)) changed |= unlimited.add(output);
                }
            }
        } while (changed);
        return unlimited;
    }
}
