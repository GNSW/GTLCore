// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * IC3/PDR for monotone material coverability. A frame is a downward-closed
 * overapproximation, represented by excluded upward cones. Minimal predecessor
 * queries are exact for ordinary Petri transitions, including unbounded stocks.
 */
final class PdrCoverability<K> implements AutoCloseable {

    private static final class Stop extends RuntimeException {

        Stop() {
            super(null, null, false, false);
        }
    }

    private static final class Obligation {

        final List<BigInteger> cube;
        final int level;
        final Obligation next;
        final PlanStep edge;
        int action;

        Obligation(List<BigInteger> cube, int level, Obligation next, PlanStep edge) {
            this.cube = cube;
            this.level = level;
            this.next = next;
            this.edge = edge;
        }
    }

    private final List<K> keys;
    private final List<GraphRecipe<K>> recipes;
    private final List<BackwardCoverability.Action<K>> actions = new ArrayList<>();
    private final List<List<List<BigInteger>>> frames = new ArrayList<>();
    private final Deque<Obligation> obligations = new ArrayDeque<>();
    private final List<BigInteger> initial, goal;
    private final PlanningBudget budget;
    private long work, memory;
    private int depth = 1, pushFrame = 1, pushIndex, lemmas, generalized;
    private List<List<BigInteger>> pushing;
    private boolean propagating;
    private ArrayList<BigInteger> generalizing;
    private int coordinate, tested;
    private BigInteger removed;
    private CoverabilityBoundary<K> checking;
    private BackwardCoverability.Result result;
    private PlanStep witness;

    PdrCoverability(List<GraphRecipe<K>> recipes, List<K> keys, List<BigInteger> initial, List<BigInteger> goal,
                    Collection<BackwardCoverability.Action<K>> macros, PlanningBudget budget) {
        this.recipes = recipes;
        this.keys = keys;
        this.initial = initial;
        this.goal = goal;
        this.budget = budget;
        if (recipes.stream().anyMatch(GraphRecipe::batchSensitiveInputs)) {
            result = BackwardCoverability.Result.UNKNOWN;
            return;
        }
        try {
            reserve(2048L + 256L * keys.size() + 96L * (recipes.size() + (long) macros.size()));
            actions.addAll(macros);
            Set<String> supplied = new HashSet<>();
            for (var macro : macros) {
                charge();
                if (macro.program() instanceof PlanStep.Batch batch && batch.runs() == 1) supplied.add(batch.recipe());
            }
            for (var recipe : recipes) {
                charge();
                if (supplied.contains(recipe.id())) continue;
                long terms = recipe.inputs().size() + (long) recipe.outputs().size();
                reserve(512L + 256L * terms);
                budget.operations(PlanningBudget.Operation.SCAN, 1, recipe.inputs().size());
                budget.operations(PlanningBudget.Operation.SCAN, 1, recipe.outputs().size());
                actions.add(new BackwardCoverability.Action<>(new PlanStep.Batch(recipe.id(), 1), SequenceSummary.recipe(recipe)));
            }
            frames.add(new ArrayList<>());
            frames.add(new ArrayList<>());
            obligations.push(new Obligation(goal, 1, null, null));
        } catch (Stop stopped) {
            result = BackwardCoverability.Result.UNKNOWN;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    boolean step() {
        if (result != null) return true;
        try {
            if (checking != null) return verifyInvariant();
            if (tested == 0) charge();
            if (propagating) return push();
            if (obligations.isEmpty()) {
                propagating = true;
                pushFrame = 1;
                pushIndex = 0;
                pushing = null;
                reserve(192L);
                frames.add(new ArrayList<>());
                return false;
            }
            Obligation active = obligations.peek();
            if (generalizing != null) return generalize(active);
            if (leq(active.cube, initial)) {
                List<PlanStep> path = new ArrayList<>();
                for (Obligation at = active; at.next != null; at = at.next) path.add(at.edge);
                witness = new PlanStep.Sequence(path);
                return finish(BackwardCoverability.Result.WITNESS);
            }
            if (excluded(active.cube, active.level)) {
                obligations.pop();
                return false;
            }
            if (active.level == 0) throw new IllegalStateException("PDR predecessor is neither initial nor excluded");
            if (active.action < actions.size()) {
                var action = actions.get(active.action);
                List<BigInteger> predecessor = predecessor(active.cube, action.summary());
                if (excluded(predecessor, active.level - 1)) active.action++;
                else {
                    reserve(128L + 96L * keys.size());
                    obligations.push(new Obligation(predecessor, active.level - 1, active, action.program()));
                }
                return false;
            }
            generalizing = new ArrayList<>(active.cube);
            coordinate = 0;
            return false;
        } catch (Stop stopped) {
            return finish(BackwardCoverability.Result.UNKNOWN);
        }
    }

    private boolean push() {
        if (pushFrame > depth) {
            depth++;
            propagating = false;
            obligations.push(new Obligation(goal, depth, null, null));
            return false;
        }
        if (pushing == null) {
            pushing = List.copyOf(frames.get(pushFrame));
            pushIndex = 0;
        }
        if (pushIndex < pushing.size()) {
            var cube = pushing.get(pushIndex);
            var accepted = inductive(cube, pushFrame);
            if (accepted == null) return false;
            if (accepted) add(pushFrame + 1, cube);
            pushIndex++;
            return false;
        }
        if (new HashSet<>(frames.get(pushFrame)).equals(new HashSet<>(frames.get(pushFrame + 1)))) {
            // Recheck the final inductive invariant using only the original
            // transitions. Macros or frame bookkeeping cannot certify closure.
            checking = new CoverabilityBoundary<>(budget, "pdr:inductive_material_invariant",
                    ExecutionProof.Kind.BACKWARD_CLOSURE, keys, initial, goal, recipes, frames.get(pushFrame));
            return verifyInvariant();
        }
        pushFrame++;
        pushing = null;
        return false;
    }

    private boolean verifyInvariant() {
        if (!checking.step()) return false;
        return finish(checking.verified() ? BackwardCoverability.Result.CLOSED : BackwardCoverability.Result.UNKNOWN);
    }

    private boolean generalize(Obligation active) {
        if (coordinate < generalizing.size()) {
            if (removed == null) {
                if (generalizing.get(coordinate).signum() == 0) {
                    coordinate++;
                    return false;
                }
                removed = generalizing.set(coordinate, BigInteger.ZERO);
            }
            var accepted = inductive(generalizing, active.level - 1);
            if (accepted == null) return false;
            if (accepted) generalized++;
            else generalizing.set(coordinate, removed);
            coordinate++;
            removed = null;
            return false;
        }
        var cube = List.copyOf(generalizing);
        for (int i = 1; i <= active.level; i++) add(i, cube);
        generalizing = null;
        obligations.pop();
        return false;
    }

    // A suspended implication owns its unchanged cube and frame until
    // the last transition is checked or a counterexample is found.
    private Boolean inductive(List<BigInteger> cube, int relativeTo) {
        if (tested == 0 && leq(cube, initial)) return false;
        while (tested < actions.size()) {
            var action = actions.get(tested++);
            if (!excluded(predecessor(cube, action.summary()), relativeTo)) {
                tested = 0;
                return false;
            }
            if (tested < actions.size() && budget.yieldRequested()) return null;
        }
        tested = 0;
        return true;
    }

    private List<BigInteger> predecessor(List<BigInteger> after, SequenceSummary<K> action) {
        List<BigInteger> before = new ArrayList<>();
        for (int k = 0; k < keys.size(); k++) {
            charge();
            K key = keys.get(k);
            before.add(action.required(key).max(after.get(k).subtract(action.delta(key))));
        }
        return List.copyOf(before);
    }

    private boolean excluded(List<BigInteger> cube, int frame) {
        if (frame == 0) return !leq(cube, initial);
        for (var blocked : frames.get(frame)) if (leq(blocked, cube)) return true;
        return false;
    }

    private void add(int frame, List<BigInteger> cube) {
        if (excluded(cube, frame)) return;
        reserve(128L + 96L * keys.size());
        lemmas++;
        frames.get(frame).removeIf(old -> leq(cube, old));
        frames.get(frame).add(cube);
    }

    private boolean leq(List<BigInteger> a, List<BigInteger> b) {
        for (int i = 0; i < a.size(); i++) {
            charge();
            if (a.get(i).compareTo(b.get(i)) > 0) return false;
        }
        return true;
    }

    private boolean finish(BackwardCoverability.Result value) {
        result = value;
        budget.note("pdr_cover", "result=" + value + "; frames=" + depth + "; lemmas=" + lemmas + "; generalized=" + generalized + "; work=" + work);
        return true;
    }

    private void charge() {
        budget.check();
        work++;
    }

    private void reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) throw new Stop();
        memory += bytes;
    }

    BackwardCoverability.Result result() {
        return result;
    }

    PlanStep witness() {
        return witness;
    }

    @Override
    public void close() {
        if (checking != null) checking.close();
        checking = null;
        budget.release(memory);
        memory = 0;
    }
}
