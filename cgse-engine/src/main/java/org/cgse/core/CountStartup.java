// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.ExactLinearProgram.Constraint;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * A quantity box anchored at the original inventory. Selected transitions
 * may make their net gains unlimited. Independently rescan all transitions
 * against this box before separating a necessary startup condition.
 */
final class CountStartup<K> implements AutoCloseable {
    // With nonnegative integer counts, ALL implications share a single
    // disjunction: sum(disabled)=0 OR sum(exits)>=1. Keep one violating
    // guard too, for clients which branch on one physical binding at a time.
    record Cut(CountGuard guard, Constraint idle, Constraint active, CountConflict conflict) {}

    private enum Phase { SELECT, GROW, SEPARATE, DONE }

    private final RecipeCountModel<K> model;
    private final BigInteger[] counts;
    private final PlanningBudget budget;
    private final Map<K, List<Integer>> consumers = new HashMap<>();
    private final Set<K> unbounded = new HashSet<>();
    private final Deque<Integer> ready = new ArrayDeque<>();
    private final Map<Integer, BigInteger> disabled = new LinkedHashMap<>(), exits = new LinkedHashMap<>();
    private final int[] waiting;
    private Phase phase = Phase.SELECT;
    private long memory;
    private int index, missing, blocked = -1;
    private Iterator<Map.Entry<K, Long>> inputs;
    private Iterator<K> outputs;
    private Iterator<Integer> releasing;
    private Cut cut;

    CountStartup(RecipeCountModel<K> model, BigInteger[] counts, PlanningBudget budget) {
        this.model = model;
        this.counts = counts;
        this.budget = budget;
        if (counts.length != model.recipes.size()) throw new IllegalArgumentException("Incomplete support");
        waiting = reserve(1024L + 32L * counts.length) ? new int[counts.length] : null;
    }

    private boolean reserve(long bytes) {
        if (budget.tryReserveSpare(bytes)) {
            memory += bytes;
            return true;
        }
        phase = Phase.DONE;
        return false;
    }

    Cut cut() { return cut; }

    boolean step() {
        while (phase != Phase.DONE) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            switch (phase) {
                case SELECT -> select();
                case GROW -> grow();
                case SEPARATE -> separate();
                default -> throw new IllegalStateException();
            }
            if (!budget.continueTurn()) break;
        }
        return phase == Phase.DONE;
    }

    private void select() {
        if (index == counts.length) {
            phase = missing == 0 ? Phase.DONE : Phase.GROW;
            return;
        }
        if (inputs == null) {
            if (counts[index].signum() == 0) { index++; return; }
            inputs = model.recipes.get(index).inputs().entrySet().iterator();
        }
        if (!inputs.hasNext()) {
            if (waiting[index] == 0) ready.addLast(index);
            else missing++;
            inputs = null;
            index++;
            return;
        }
        var input = inputs.next();
        K key = input.getKey();
        if (available(input)) return;
        var list = consumers.get(key);
        if (!reserve(list == null ? 192 : 32)) return;
        if (list == null) consumers.put(key, list = new ArrayList<>());
        list.add(index);
        waiting[index]++;
    }

    private void grow() {
        if (releasing != null && releasing.hasNext()) {
            int next = releasing.next();
            if (--waiting[next] == 0) {
                if (--missing == 0) phase = Phase.DONE;
                else ready.addLast(next);
            }
        } else if (outputs != null && outputs.hasNext()) {
            K key = outputs.next();
            if (model.external.contains(key) || unbounded.contains(key) ||
                    !increases(model.recipes.get(index), key) || !reserve(96)) return;
            unbounded.add(key);
            releasing = consumers.getOrDefault(key, List.of()).iterator();
        } else if (!ready.isEmpty()) {
            index = ready.removeFirst();
            outputs = model.recipes.get(index).outputs().keySet().iterator();
        } else {
            index = 0;
            phase = Phase.SEPARATE;
            outputs = null;
        }
    }

    // Independently of the waiting list, inspect every concrete recipe.
    // A first transition leaving the box must be enabled in it and must
    // increase a finite coordinate. No disabled recipe can precede it.
    private void separate() {
        if (index == counts.length) {
            phase = Phase.DONE;
            if (blocked >= 0) publish();
            return;
        }
        var recipe = model.recipes.get(index);
        if (outputs == null) {
            if (inputs == null) inputs = recipe.inputs().entrySet().iterator();
            if (inputs.hasNext()) {
                if (!available(inputs.next()) && reserve(96)) {
                    disabled.put(index, ONE);
                    if (blocked == -1 && counts[index].signum() > 0) blocked = index;
                    inputs = null;
                    index++;
                }
                return;
            }
            inputs = null;
            outputs = recipe.outputs().keySet().iterator();
        }
        if (outputs.hasNext()) {
            K key = outputs.next();
            if (model.external.contains(key) || unbounded.contains(key) || !increases(recipe, key)) return;
            if (counts[index].signum() != 0) { phase = Phase.DONE; return; }
            if (!reserve(96)) return;
            exits.put(index, ONE);
        }
        outputs = null;
        index++;
    }

    private boolean available(Map.Entry<K, Long> input) {
        K key = input.getKey();
        return model.external.contains(key) || unbounded.contains(key) || model.stock.getOrDefault(key, 0L) >= input.getValue();
    }

    private static <K> boolean increases(GraphRecipe<K> recipe, K key) {
        // Configuration charged per push is ignored in the gain, but its
        // entire first batch is still required before a recipe is enabled.
        long consumed = recipe.inputs().getOrDefault(key, 0L) - recipe.configurationInputs().getOrDefault(key, 0L)
                + recipe.reusableInputs().getOrDefault(key, 0L);
        return recipe.outputs().getOrDefault(key, 0L) > consumed;
    }

    private Constraint any(Map<Integer, BigInteger> ids) {
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        for (int id : ids.keySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            terms.put(id, ONE.negate());
        }
        return new Constraint(terms, ONE.negate());
    }

    private void publish() {
        if (!reserve(768L + 448L * (disabled.size() + (long) exits.size()))) return;
        var idle = new Constraint(disabled, ZERO);
        var active = any(disabled);
        var guard = new CountGuard(blocked, any(exits));
        var conflict = new CountConflict(List.of(active, new Constraint(exits, ZERO)));
        cut = new Cut(guard, idle, active, conflict);
        budget.note("count_startup", "quantity_box; recipe=" + blocked + "; repairs=" + exits.size() +
                "; disabled=" + disabled.size());
        budget.exportProof(this::archive);
    }

    @Override public void close() {
        phase = Phase.DONE;
        budget.release(memory);
        memory = 0;
    }

    private void archive(CountProof.Export sink) {
        long cells = (long) model.keys.size() * (model.recipes.size() - exits.size() + 2L);
        if (cells > (Long.MAX_VALUE - 512L) / 192L ||
                !sink.prepare(12L * cells + model.recipes.size(), 96L * cells)) {
            sink.markIncomplete();
            return;
        }
        long bytes = 512L + 192L * cells;
        if (!budget.tryReserveSpare(bytes)) { sink.markIncomplete(); return; }
        try {
            var vectors = encode();
            // A box is shared by every blocked goal. The historical proof
            // format still validates one goal per record.
            for (var id : disabled.keySet()) {
                if (!sink.prepare(5L * cells + 3, 96L * cells)) return;
                var goal = new ArrayList<BigInteger>();
                for (var key : model.keys) goal.add(BigInteger.valueOf(model.recipes.get(id).inputs().getOrDefault(key, 0L)));
                var certificate = new ExecutionProof.Certificate("startup_cut:recipe=" + id + "; zero_repairs=" + exits.keySet(),
                        ExecutionProof.Kind.STARTUP_BOX, vectors.initial, goal, vectors.inputs, vectors.outputs,
                        List.of(), vectors.unlimited);
                if (ExecutionProof.verify(certificate, 5L * cells + 3) != CountProof.Verdict.VERIFIED ||
                        !sink.add(certificate)) { sink.markIncomplete(); return; }
            }
        } finally {
            budget.release(bytes);
        }
    }

    private record Vectors(List<BigInteger> initial, List<List<BigInteger>> inputs,
                           List<List<BigInteger>> outputs, Set<Integer> unlimited) {}

    private Vectors encode() {
        List<BigInteger> initial = new ArrayList<>();
        List<List<BigInteger>> inputs = new ArrayList<>(), outputs = new ArrayList<>();
        Set<Integer> unlimited = new LinkedHashSet<>();
        for (int k = 0; k < model.keys.size(); k++) {
            if ((k & 255) == 0) budget.checkpoint();
            K key = model.keys.get(k);
            initial.add(PlanningInventory.exactAmount(model.stock, key));
            if (unbounded.contains(key) || model.external.contains(key)) unlimited.add(k);
        }
        for (int i = 0; i < model.recipes.size(); i++) if (!exits.containsKey(i)) {
            var recipe = model.recipes.get(i);
            List<BigInteger> in = new ArrayList<>(), out = new ArrayList<>();
            budget.checkpoint();
            for (K key : model.keys) {
                in.add(BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L)));
                out.add(BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L)).add(BigInteger.valueOf(
                        recipe.configurationInputs().getOrDefault(key, 0L) - recipe.reusableInputs().getOrDefault(key, 0L))));
            }
            inputs.add(List.copyOf(in));
            outputs.add(List.copyOf(out));
        }
        return new Vectors(List.copyOf(initial), inputs, outputs, Set.copyOf(unlimited));
    }
}
