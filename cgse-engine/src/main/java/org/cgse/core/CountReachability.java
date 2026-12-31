// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;

/** Request-local execution search over all original sources, without count-branch assumptions. */
final class CountReachability<K> implements AutoCloseable {
    private final RecipeCountModel<K> model;
    private final ForwardCoverability<K> search;
    private long memory;
    private PlanCountComputation counting;
    private BigInteger[] counts;
    private boolean complete;

    /** Scout only. Bound the number of markings by stars and bars on the
     * moving coordinates. Every change is a multiple of the common lot,
     * so the fixed residues and read-only coordinates need no population.
     * A failed estimate defers the scout, never proves infeasibility. */
    static <K> boolean smallClosedPopulation(RecipeCountModel<K> model) {
        if (model.recipes.isEmpty()) return false;
        long bytes = 512L + 64L * model.keys.size();
        if (!model.budget.tryReserveSpare(bytes)) return false;
        try {
            var moving = new HashSet<K>();
            var lot = BigInteger.ZERO;
            boolean conserved = true;
            for (var recipe : model.recipes) {
                model.budget.check();
                if (recipe.batchSensitiveInputs()) return false;
                var net = BigInteger.ZERO;
                for (var key : recipe.inputs().keySet()) {
                    model.budget.operation(PlanningBudget.Operation.SCAN, 1);
                    if (model.external.contains(key)) continue;
                    var delta = RecipeCountModel.delta(recipe, key);
                    if (delta.signum() == 0) continue;
                    model.budget.wordOperations(2, 0);
                    moving.add(key);
                    net = net.add(delta);
                    lot = lot.gcd(delta);
                }
                for (var key : recipe.outputs().keySet()) {
                    model.budget.operation(PlanningBudget.Operation.SCAN, 1);
                    if (recipe.inputs().containsKey(key) || model.external.contains(key)) continue;
                    var delta = RecipeCountModel.delta(recipe, key);
                    if (delta.signum() == 0) continue;
                    model.budget.wordOperations(2, 0);
                    moving.add(key);
                    net = net.add(delta);
                    lot = lot.gcd(delta);
                }
                if (net.signum() > 0) return false;
                conserved &= net.signum() == 0;
            }
            if (moving.isEmpty()) return true;
            var population = BigInteger.ZERO;
            for (var key : moving) {
                model.budget.check();
                population = population.add(PlanningInventory.exactAmount(model.stock, key).divide(lot));
            }
            var capacity = BigInteger.valueOf(capacity(model, model.keys.size()));
            // With conservation one coordinate is determined by the others.
            int dimensions = moving.size() - (conserved ? 1 : 0);
            var states = BigInteger.ONE;
            for (int i = 1; i <= dimensions; i++) {
                model.budget.wordOperations(3, 0);
                var step = BigInteger.valueOf(i);
                states = states.multiply(population.add(step)).divide(step);
                if (states.compareTo(capacity) > 0) return false;
            }
            return true;
        } finally { model.budget.release(bytes); }
    }

    private static long capacity(RecipeCountModel<?> model, int dimensions) {
        int actions = model.recipes.size();
        var room = model.budget.availableBytes() - ForwardCoverability.indexBytes(dimensions, actions);
        return Math.max(0, room) / ForwardCoverability.frameBytes(dimensions, actions, false, dimensions);
    }

    static <K> CountReachability<K> create(RecipeCountModel<K> model) {
        if (model.recipes.stream().anyMatch(GraphRecipe::batchSensitiveInputs)) return null;
        // Sparse summaries and support scratch. Markings and the optional
        // dense closure proof acquire their own reservations on demand.
        long fixed = 4096L + 512L * (model.keys.size() + (long) model.recipes.size());
        if (model.incidences > (Long.MAX_VALUE - fixed) / 256L) return null;
        long bytes = fixed + 256L * model.incidences;
        if (!model.budget.tryReserveSpare(bytes)) return null;
        try {
            var produced = new HashSet<K>();
            var consumed = new HashMap<K, BigInteger>();
            for (var recipe : model.recipes) {
                model.budget.operations(PlanningBudget.Operation.SCAN, 1, recipe.outputs().size());
                produced.addAll(recipe.outputs().keySet());
                for (var term : recipe.inputs().entrySet()) {
                    model.budget.operation(PlanningBudget.Operation.SCAN, 1);
                    consumed.merge(term.getKey(), BigInteger.valueOf(term.getValue()), BigInteger::gcd);
                }
            }
            int finite = 0;
            for (var key : model.keys) {
                model.budget.check();
                if (!model.external.contains(key)) finite++;
            }
            // A base resource can only decrease by multiples of its input
            // gcd. If the product of its possible levels and those of the
            // other base resources exceeds the state capacity, also permit
            // these supplies in the startup relaxation. Keep every goal,
            // every produced/consumed material and every original recipe.
            long capacity = capacity(model, finite);
            for (var entry : consumed.entrySet()) {
                model.budget.check();
                var key = entry.getKey();
                if (model.external.contains(key) || produced.contains(key) || model.goal(key).signum() > 0) continue;
                var levels = PlanningInventory.exactAmount(model.stock, key).divide(entry.getValue()).add(BigInteger.ONE);
                if (levels.compareTo(BigInteger.valueOf(capacity)) > 0) {
                    capacity = 0;
                    break;
                }
                capacity /= levels.longValueExact();
            }
            var keys = new ArrayList<K>();
            var initial = new ArrayList<BigInteger>();
            var goal = new ArrayList<BigInteger>();
            for (var key : model.keys) {
                model.budget.check();
                // A relaxed negative is sound. Positive proposals still
                // require the original stock and all physical constraints.
                if (model.external.contains(key)) continue;
                if (model.goal(key).signum() == 0 && (!consumed.containsKey(key) ||
                        capacity == 0 && !produced.contains(key))) continue;
                keys.add(key);
                initial.add(PlanningInventory.exactAmount(model.stock, key));
                goal.add(model.goal(key));
            }
            model.budget.note("count_reachability_support", "materials=" + model.keys.size() +
                    "; tracked=" + keys.size() + "; recipes=" + model.recipes.size() + "; relaxed=" + (finite > keys.size()));
            var actions = new ArrayList<BackwardCoverability.Action<K>>();
            for (var recipe : model.recipes) {
                model.budget.charge(1L + recipe.inputs().size() + recipe.outputs().size());
                actions.add(new BackwardCoverability.Action<>(new PlanStep.Batch(recipe.id(), 1), SequenceSummary.recipe(recipe)));
            }
            var search = new ForwardCoverability<>(model.recipes, keys, initial, goal, actions, model.budget, false);
            return new CountReachability<>(model, search, bytes);
        } catch (RuntimeException | Error failure) {
            model.budget.release(bytes);
            throw failure;
        }
    }

    private CountReachability(RecipeCountModel<K> model, ForwardCoverability<K> search, long memory) {
        this.model = model;
        this.search = search;
        this.memory = memory;
    }

    boolean step() {
        if (complete) return true;
        if (!search.step()) return false;
        if (search.result() != BackwardCoverability.Result.WITNESS) return complete = true;
        if (counting == null) counting = new PlanCountComputation(search.witness());
        // Count a retained program cooperatively and charge repeated call edges,
        // not just the number of distinct recipes in the finished count vector.
        if (!counting.step(model.budget)) return false;
        var values = counting.result();
        counts = new BigInteger[model.recipes.size()];
        for (int i = 0; i < counts.length; i++) {
            model.budget.check();
            counts[i] = values.getOrDefault(model.recipes.get(i).id(), BigInteger.ZERO);
        }
        counting = null;
        return complete = true;
    }

    BackwardCoverability.Result result() { return complete ? search.result() : null; }

    PlanStep witness() { return search.witness(); }

    BigInteger[] counts() { return counts; }

    @Override
    public void close() {
        search.close();
        counting = null;
        counts = null;
        model.budget.release(memory);
        memory = 0;
    }
}
