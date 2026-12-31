// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Request-local deterministic suffix, expressed in original recipe coordinates.
 * Its fixed counts select one completion, not all solutions of the source model.
 * Only a separate witness probe may use them; rejection never proves infeasibility.
 */
final class CountShellCompilation<K> implements AutoCloseable {

    interface Proposal extends AutoCloseable {
        boolean step();
        BigInteger[] counts();
        PlanStep witness();
        @Override void close();
    }

    private final RecipeCountModel<K> model;
    private final K target;
    private final PlanningBudget budget;
    private final BigInteger[] fixed;
    private final List<Integer> suffix = new ArrayList<>();
    private Map<K, Integer> producer = new HashMap<>(), consumers = new HashMap<>();
    private Deque<Integer> pending = new ArrayDeque<>();
    private Map<K, BigInteger> demand;
    private Map<K, BigInteger> remainingGoals;
    private boolean targetPeeled, hasFork, hasJoin, hasExchange, expanding;
    private long memory;
    private int scan;

    private CountShellCompilation(RecipeCountModel<K> model, K target, long bytes) {
        this.model = model;
        this.target = target;
        this.budget = model.budget;
        demand = new LinkedHashMap<>(model.goals);
        fixed = new BigInteger[model.recipes.size()];
        memory = bytes;
    }

    static <K> CountShellCompilation<K> create(RecipeCountModel<K> model, K target) {
        long bytes = 2048L + 1024L * model.recipes.size() + 256L * model.incidences;
        if (!model.budget.tryReserve(bytes)) return null;
        try {
            return new CountShellCompilation<>(model, target, bytes);
        } catch (RuntimeException | Error failure) {
            model.budget.release(bytes);
            throw failure;
        }
    }

    // A visit inspects one sparse recipe. No time or work mark survives a handoff.
    boolean step() {
        if (remainingGoals != null) return true;
        budget.check();
        if (scan < fixed.length) {
            index(scan++);
            return false;
        }
        if (!pending.isEmpty()) {
            if (peel(pending.removeFirst())) return false;
            // An oversized exact quantity could not be retained. An incomplete
            // suffix is unusable even if it already contains the target.
            targetPeeled = false;
        }
        // The residual solver numbers its first rows in boundary order.
        // Transfer the privately built map without losing discovery order
        // to the JVM's randomized iteration of immutable maps.
        remainingGoals = Collections.unmodifiableMap(demand);
        demand = null;
        producer = consumers = null;
        pending = null;
        budget.note("count_shell_compile", "recipes=" + fixed.length + "; peeled=" + peeled() +
                "; kernel_recipes=" + (fixed.length - peeled()) + "; scope=optional_original_coordinates");
        return true;
    }

    private void index(int i) {
        boolean cycles = model.graphMode == GraphMode.FULL;
        var recipe = model.recipes.get(i);
        if (cycles) {
            expanding |= recipe.outputs().size() > recipe.inputs().size();
            hasExchange |= recipe.outputs().size() >= 2 && recipe.hasInputReturns();
        }
        boolean inspect = cycles && recipe.outputs().size() >= 2 && !(hasFork && hasJoin);
        boolean returnsStock = false;
        for (K key : recipe.outputs().keySet()) {
            budget.check();
            producer.merge(key, i, (first, second) -> -1);
            if (inspect && model.stock.getOrDefault(key, 0L) > 0) returnsStock = true;
        }
        int unfunded = 0;
        for (K key : recipe.inputs().keySet()) {
            budget.check();
            consumers.merge(key, 1, Integer::sum);
            if (inspect && model.stock.getOrDefault(key, 0L) < recipe.inputs().get(key)) unfunded++;
        }
        hasFork |= inspect && !returnsStock && unfunded == 0 && recipe.outputs().size() == 2;
        hasJoin |= returnsStock && unfunded >= 2;
        // The remaining consumers are known only after the scan. Upstream
        // candidates initially skipped here are requeued by the last consumer.
        if (eligible(recipe)) pending.add(i);
    }

    private boolean peel(int id) {
        if (fixed[id] != null) return true;
        var recipe = model.recipes.get(id);
        if (!eligible(recipe)) return true;
        K output = recipe.outputs().keySet().iterator().next();
        if (producer.getOrDefault(output, -1) != id || consumers.getOrDefault(output, 0) != 0 ||
                model.external.contains(output) || !output.equals(target) &&
                        (model.goal(output).signum() > 0 || model.stock.getOrDefault(output, 0L) > 0))
            return true;
        BigInteger produced = BigInteger.valueOf(recipe.outputs().get(output));
        BigInteger needed = demand.getOrDefault(output, BigInteger.ZERO)
                .subtract(PlanningInventory.exactAmount(model.stock, output)).max(BigInteger.ZERO);
        BigInteger runs = CheckedAmounts.ceilDiv(needed, produced).max(CheckedAmounts.ceilDiv(
                model.productionGoals.getOrDefault(output, BigInteger.ZERO), produced));
        if (!charge(runs)) return false;
        fixed[id] = runs;
        targetPeeled |= output.equals(target);
        suffix.add(id);
        demand.remove(output);
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            K key = input.getKey();
            BigInteger next = demand.getOrDefault(key, BigInteger.ZERO)
                    .add(BigInteger.valueOf(input.getValue()).multiply(runs));
            if (!charge(next)) return false;
            demand.put(key, next);
            int remaining = consumers.merge(key, -1, Integer::sum);
            Integer upstream = producer.get(key);
            if (remaining == 0 && upstream != null && upstream >= 0) pending.addLast(upstream);
        }
        return true;
    }

    private static boolean eligible(GraphRecipe<?> recipe) {
        return recipe.outputs().size() == 1 && recipe.configurationInputs().isEmpty() &&
                recipe.reusableInputs().isEmpty() && Collections.disjoint(recipe.inputs().keySet(), recipe.outputs().keySet());
    }

    private boolean charge(BigInteger value) {
        int bits = value.bitLength();
        budget.operation(PlanningBudget.Operation.INTEGER, bits);
        // The base reservation includes 128 bytes of magnitude storage per
        // incidence. A product outside that estimate buys only the excess.
        long extra = (bits + 7L) / 8 - 128;
        if (extra <= 0) return true;
        if (!budget.tryReserve(extra)) return false;
        memory += extra;
        return true;
    }

    int peeled() {
        return suffix.size();
    }

    /** A fixed suffix offers no new count projection when every one of
     * its columns is already fixed to the same value by the root. A fully
     * deterministic word remains useful for direct physical assembly. */
    boolean alreadyFixed(BigInteger[] lower, BigInteger[] upper) {
        if (suffix.size() == fixed.length || lower == null || upper == null) return false;
        for (int id : suffix) {
            budget.check();
            if (!fixed[id].equals(lower[id]) || !fixed[id].equals(upper[id])) return false;
        }
        return true;
    }

    boolean targetPeeled() {
        return targetPeeled;
    }

    boolean possibleForkJoin() {
        return hasFork && hasJoin;
    }

    boolean possibleRendezvous() {
        return hasExchange && !expanding;
    }

    long entries() {
        return model.incidences;
    }

    Map<K, BigInteger> remainingGoals() {
        return remainingGoals;
    }

    RecipeCountModel<K> residual(RecipeCountModel<K> source) {
        List<GraphRecipe<K>> recipes = new ArrayList<>();
        for (int i = 0; i < fixed.length; i++) {
            budget.check();
            if (fixed[i] == null) recipes.add(source.recipes.get(i));
        }
        var model = RecipeCountModel.forShell(recipes, remainingGoals, source.stock, source.external, budget);
        if (model != null) {
            model.verificationRecipes = source.verificationRecipes;
            model.graphMode = source.graphMode;
            model.verificationExcluded = source.verificationExcluded;
        }
        return model;
    }

    /** Prefix proposals count original recipe IDs, with null for unused columns. */
    BigInteger[] restorePrefixAndCheck(RecipeCountModel<K> source, BigInteger[] prefix) {
        BigInteger[] residual = new BigInteger[fixed.length - peeled()];
        int next = 0;
        for (int i = 0; i < fixed.length; i++) {
            budget.check();
            if (fixed[i] == null) residual[next++] = prefix[i] == null ? BigInteger.ZERO : prefix[i];
        }
        return restoreAndCheck(source, residual);
    }

    BigInteger[] restoreAndCheck(RecipeCountModel<K> source, BigInteger[] candidate) {
        if (candidate == null || candidate.length != fixed.length - peeled()) return null;
        BigInteger[] result = fixed.clone();
        int next = 0;
        for (int i = 0; i < result.length; i++) {
            budget.check();
            if (result[i] == null) result[i] = candidate[next++];
            if (result[i].signum() < 0) return null;
        }
        for (var row : source.constraints) {
            BigInteger total = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.operation(PlanningBudget.Operation.INTEGER, term.getValue().bitLength());
                total = total.add(term.getValue().multiply(result[term.getKey()]));
            }
            if (total.compareTo(row.upper()) > 0) return null;
        }
        return result;
    }

    PlanStep lift(RecipeCountModel<K> source, PlanStep prefix) {
        List<PlanStep> children = new ArrayList<>();
        children.add(prefix);
        for (int i = suffix.size() - 1; i >= 0; i--) {
            budget.check();
            int id = suffix.get(i);
            if (fixed[id].signum() > 0) children.add(PlanStep.batch(source.recipes.get(id).id(), fixed[id]));
        }
        return new PlanStep.Sequence(children);
    }

    BigInteger fixed(int recipe) {
        return fixed[recipe];
    }

    @Override
    public void close() {
        suffix.clear();
        demand = null;
        producer = consumers = null;
        pending = null;
        remainingGoals = Map.of();
        budget.release(memory);
        memory = 0;
    }
}
