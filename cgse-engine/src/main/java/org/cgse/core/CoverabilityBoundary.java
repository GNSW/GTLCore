// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Materialize and replay a fixed boundary over the original transitions.
 * The owner keeps its states immutable for the duration of this cursor. */
final class CoverabilityBoundary<K> implements AutoCloseable {
    private final PlanningBudget budget;
    private final String scope;
    private final ExecutionProof.Kind kind;
    private final List<K> keys;
    private final List<BigInteger> initial, goal;
    private final List<GraphRecipe<K>> recipes;
    private final Collection<List<BigInteger>> states;
    private final List<List<BigInteger>> inputs = new ArrayList<>(), outputs = new ArrayList<>();
    private List<BigInteger> input, output;
    private ExecutionProof.Certificate certificate;
    private ExecutionProof.Replay replay;
    private long memory;

    CoverabilityBoundary(PlanningBudget budget, String scope, ExecutionProof.Kind kind,
                         List<K> keys, List<BigInteger> initial, List<BigInteger> goal,
                         List<GraphRecipe<K>> recipes, Collection<List<BigInteger>> states) {
        this.budget = budget;
        this.scope = scope;
        this.kind = kind;
        this.keys = keys;
        this.initial = initial;
        this.goal = goal;
        this.recipes = recipes;
        this.states = states;
    }

    boolean step() {
        if (memory == 0) {
            // The replay indexes existing immutable states. Only dominance
            // needs another tuple per state with one coordinate removed.
            long state = kind == ExecutionProof.Kind.FORWARD_DOMINANCE ? 224L + 8L * keys.size() : 112L;
            long scratch = 1024L + 192L * keys.size() + 96L * recipes.size();
            if (states.size() > (Long.MAX_VALUE - scratch) / state) return true;
            long bytes = scratch + state * states.size();
            if (!budget.tryReserveSpare(bytes)) return true;
            memory = bytes;
        }
        if (inputs.size() < recipes.size()) {
            var recipe = recipes.get(inputs.size());
            if (input == null) {
                long bytes = 192L + 17L * keys.size() +
                        96L * (recipe.inputs().size() + (long) recipe.outputs().size());
                if (!budget.tryReserveSpare(bytes)) return true;
                memory += bytes;
                input = new ArrayList<>(keys.size());
                output = new ArrayList<>(keys.size());
            }
            while (input.size() < keys.size()) {
                budget.check();
                K key = keys.get(input.size());
                input.add(BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L)));
                output.add(BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L)));
                if (budget.yieldRequested()) return false;
            }
            inputs.add(List.copyOf(input));
            outputs.add(List.copyOf(output));
            input = output = null;
            return false;
        }
        if (replay == null) {
            budget.operations(PlanningBudget.Operation.SCAN, 1, states.size());
            budget.operations(PlanningBudget.Operation.SCAN, 1, inputs.size());
            budget.operations(PlanningBudget.Operation.SCAN, 1, outputs.size());
            certificate = new ExecutionProof.Certificate(scope, kind, initial, goal, inputs, outputs,
                    List.copyOf(states), Set.of());
            replay = new ExecutionProof.Replay(certificate);
        }
        replay.replay(budget);
        if (replay.result() == null) return false;
        if (verified()) budget.exportProof(sink -> sink.add(certificate));
        return true;
    }

    boolean verified() {
        return replay != null && replay.result() == CountProof.Verdict.VERIFIED;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
