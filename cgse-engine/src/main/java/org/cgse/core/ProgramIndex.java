// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/** Shared, read-only screen for proposed word edits. A miss only retires
 * an edit. It makes no claim about production feasibility or proofs. */
final class ProgramIndex<K> implements AutoCloseable {
    private static final class Frame {
        final PlanStep step;
        int next;
        Frame(PlanStep step) { this.step = step; }
    }
    private final Deque<Frame> stack = new ArrayDeque<>();
    private final Set<PlanStep> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<String> producers = new HashSet<>();
    private final Set<K> consumed = new HashSet<>(), emitted = new HashSet<>();
    private boolean first, forward, backward, returns;
    private final PlanningBudget budget;
    private final GraphPlan<K> plan;
    private GraphRecipe<K> recipe;
    private Iterator<Map.Entry<K, Long>> ports;
    private boolean debit, fresh, split, feedback, trim, repeated, internalBill, adjacent;
    private long size, memory;

    ProgramIndex(GraphPlan<K> plan, PlanningBudget budget) {
        this.plan = plan;
        this.budget = budget;
        stack.push(new Frame(plan.steps()));
    }

    boolean step() {
        if (stack.isEmpty() && ports == null) return true;
        do {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (ports != null) {
                if (ports.hasNext()) {
                    var port = ports.next();
                    var key = port.getKey();
                    if (debit) {
                        if (first) {
                            forward |= emitted.contains(key);
                            consumed.add(key);
                        }
                    } else if (port.getValue() > recipe.inputs().getOrDefault(key, 0L)) {
                        if (first) emitted.add(key);
                        if (consumed.contains(key)) {
                            feedback = true;
                            backward |= first;
                        } else fresh = true;
                        internalBill |= plan.missingExact().containsKey(key);
                    }
                } else if (!debit) {
                    // For a positive output never debited earlier the reverse
                    // demand is at least this entire batch's net gain (by
                    // induction from the end). A run of such batches cannot
                    // be shortened by the reverse flow rule.
                    trim |= !fresh && !recipe.batchSensitiveInputs();
                    ports = recipe.inputs().entrySet().iterator();
                    debit = true;
                } else ports = null;
                continue;
            }
            var frame = stack.peek();
            if (frame == null) return true;
            if (frame.step instanceof PlanStep.Batch batch) {
                stack.pop();
                recipe = plan.recipes().get(batch.recipe());
                if (recipe == null) return true;
                first = !producers.contains(batch.recipe());
                if (first) {
                    if (!reserve(128L + 64L * (recipe.inputs().size() + (long) recipe.outputs().size()))) return false;
                    producers.add(batch.recipe());
                    returns |= recipe.hasInputReturns() || recipe.outputs().isEmpty();
                } else split = true;
                ports = recipe.outputs().entrySet().iterator();
                debit = fresh = false;
                size++;
            } else if (frame.step instanceof PlanStep.Repeat repeat) {
                stack.pop();
                repeated |= repeat.times() > 1;
                if (repeat.times() > 0 && !descend(repeat.body())) return false;
                size++;
            } else {
                var children = ((PlanStep.Sequence) frame.step).children();
                if (frame.next == children.size()) {
                    stack.pop();
                    size++;
                } else {
                    var item = children.get(frame.next++);
                    adjacent |= frame.next > 1 && item instanceof PlanStep.Batch
                            && children.get(frame.next - 2) instanceof PlanStep.Batch;
                    if (!descend(item)) return false;
                }
            }
        } while (budget.continueTurn());
        return false;
    }

    private boolean descend(PlanStep step) {
        if (!(step instanceof PlanStep.Batch) && !seen.add(step)) {
            split = true;
            return true;
        }
        if (!reserve(80)) return false;
        stack.push(new Frame(step));
        return true;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) {
            aborted = true;
            return false;
        }
        memory += bytes;
        return true;
    }

    private boolean aborted;
    boolean stopped() { return aborted; }
    boolean factor() { return split; }
    // If the distinct firings are encountered in either topological
    // direction, interleaved batches are not themselves feedback. Removing
    // any counts would lower the net output of the last changed producer
    // in that order. Trimming requires preserving every signed delta.
    private boolean possibleCycle() { return returns || forward && backward; }
    boolean trim() { return trim && adjacent && possibleCycle(); }
    boolean order() { return feedback && possibleCycle() && (internalBill || split || repeated); }
    long size() { return size; }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
