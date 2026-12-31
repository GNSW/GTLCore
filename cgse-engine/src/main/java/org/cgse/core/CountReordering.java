// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Reopen a paid count vector at smaller finite openings. A final-inventory
 * request is immutable. An automatic loan belongs only to the old word.
 * The fixed route changes the word, the demand route may also change counts.
 * Both issue proposals to the same verification and archive queue.
 */
final class CountReordering<K> implements AutoCloseable {
    private enum Route { FIXED, DEMAND }
    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> original;
    private final Map<K, Long> stock, mandatory;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force;
    private final PlanningBudget budget;
    private final Map<K, BigInteger> held = new LinkedHashMap<>(), goals = new LinkedHashMap<>();
    private final Iterator<GraphRecipe<K>> recipes;
    private Iterator<Map.Entry<String, GraphRecipe<K>>> displaced = Collections.emptyIterator();
    private RefillProducerOrder<K> domain;
    private Map<String, GraphRecipe<K>> support;
    private Iterator<K> inputs = Collections.emptyIterator();
    private final Iterator<Map.Entry<K, Long>> seeds;
    private final Iterator<Map.Entry<K, BigInteger>> missing;
    private final Set<K> returned = new HashSet<>(), skipped = new HashSet<>();
    private Iterator<K> outputs = Collections.emptyIterator();
    private CountOpeningBounds<K> bounds;
    private int checked;
    private SequenceSummary<K> summary;
    private boolean prepared;
    private long memory;
    private K reduced;
    private BigInteger previous, retry;
    private AnytimeQueue orders;
    private IncumbentOrder<K> fixed;
    private DemandExpansion<K> searching;
    private AllocationSearch.Candidate<K> assembling;
    private GraphPlan<K> offer;

    CountReordering(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> held,
                    Set<K> external, Map<K, Long> mandatory, Set<String> excluded,
                    boolean force, PlanningBudget budget) {
        this.compiler = compiler;
        original = plan;
        stock = held;
        this.mandatory = mandatory;
        this.external = external;
        this.excluded = excluded;
        this.force = force;
        this.budget = budget;
        support = plan.recipes();
        recipes = plan.recipes().values().iterator();
        seeds = mandatory.entrySet().iterator();
        missing = plan.missingExact().entrySet().iterator();
    }

    GraphPlan<K> offered() { return offer; }

    void summary(SequenceSummary<K> source) { summary = source; }

    // Only the variable-count move can use producers displaced by a
    // source change. The fixed word and its receipt keep their own IDs.
    void include(Map<String, GraphRecipe<K>> previous, RefillProducerOrder<K> order) {
        if (order == null || previous == support || compiler.mode() != GraphMode.FULL) return;
        displaced = previous.entrySet().iterator();
        domain = order;
    }

    void share(RefillWitnessCheck<K> check) { check.fromAssembly(assembling); }

    boolean step() {
        budget.checkpoint();
        if (offer != null) {
            assembling.close(); assembling = null;
            offer = null;
        }
        if (assembling != null) {
            if (!assembling.step()) return false;
            offer = assembling.plan;
            if (offer == null) { assembling.close(); assembling = null; }
            return false;
        }
        if (orders != null) return order();
        if (bounds != null) {
            if (!bounds.step()) return false;
            while (checked < bounds.size()) {
                budget.check();
                K key = bounds.key(checked);
                if (original.missingExact().containsKey(key) && (bounds.usedUp(checked) ||
                        !returned.contains(key) && !goals.containsKey(key) && !external.contains(key) &&
                        !original.seeds().containsKey(key) && bounds.repeatedReduction(checked))) {
                    budget.reserve(64);
                    memory += 64;
                    skipped.add(key);
                }
                checked++;
                if (budget.yieldRequested()) return false;
            }
            bounds.close();
            bounds = null;
        }
        if (retry != null) {
            launch(retry);
            retry = null;
            return false;
        }
        do {
            budget.check();
            if (!prepared) {
                if (inputs.hasNext()) fund(inputs.next());
                else if (outputs.hasNext()) {
                    K key = outputs.next();
                    if (original.missingExact().containsKey(key) && returned.add(key)) {
                        budget.reserve(64);
                        memory += 64;
                    }
                } else if (displaced.hasNext()) {
                    var entry = displaced.next();
                    var recipe = entry.getValue();
                    if (!recipe.id().equals(entry.getKey()) || original.recipes().containsKey(recipe.id()) ||
                            excluded.contains(recipe.id()) || recipe.batchSensitiveInputs() ||
                            !domain.contains(compiler, recipe)) continue;
                    long bytes = 96L + (support == original.recipes() ? 128L + 96L * support.size() : 0L);
                    if (!budget.tryReserveSpare(bytes)) continue;
                    memory += bytes;
                    if (support == original.recipes()) support = new LinkedHashMap<>();
                    support.put(recipe.id(), recipe);
                    inputs = recipe.inputs().keySet().iterator();
                    outputs = recipe.outputs().keySet().iterator();
                } else if (recipes.hasNext()) {
                    var recipe = recipes.next();
                    if (recipe.batchSensitiveInputs()) return true;
                    if (support != original.recipes()) support.put(recipe.id(), recipe);
                    inputs = recipe.inputs().keySet().iterator();
                    outputs = recipe.outputs().keySet().iterator();
                } else if (seeds.hasNext()) {
                    var seed = seeds.next();
                    fund(seed.getKey());
                    goals.put(seed.getKey(), BigInteger.valueOf(seed.getValue()));
                } else {
                    K target = original.target();
                    fund(target);
                    BigInteger reserve = goals.getOrDefault(target, BigInteger.ZERO);
                    if (force) reserve = reserve.max(PlanningInventory.exactAmount(stock, target));
                    goals.put(target, reserve.add(BigInteger.valueOf(original.amount())));
                    prepared = true;
                    // One projection checks every coordinate, including
                    // terminals shared by several branches of the word.
                    if (returned.size() < original.missingExact().size()) {
                        bounds = new CountOpeningBounds<>(support.values(), goals, held, external, budget);
                        return false;
                    }
                }
            } else {
                if (!missing.hasNext()) return true;
                var gap = missing.next();
                reduced = gap.getKey();
                previous = held.get(reduced);
                if (external.contains(reduced) || previous == null || previous.signum() <= 0 || skipped.contains(reduced)) continue;
                // At a reusable opening, try actual stock first. Keep the
                // adjacent integer opening too: zero stock may not start a cycle.
                BigInteger adjacent = previous.subtract(BigInteger.ONE);
                if (original.seeds().getOrDefault(reduced, 0L) > mandatory.getOrDefault(reduced, 0L)
                        && gap.getValue().compareTo(BigInteger.ONE) > 0) {
                    retry = adjacent;
                    launch(previous.subtract(gap.getValue()));
                } else launch(adjacent);
                return false;
            }
        } while (budget.continueTurn());
        return false;
    }

    private void fund(K key) {
        if (held.containsKey(key)) return;
        budget.reserve(384);
        memory += 384;
        held.put(key, external.contains(key) ? original.initialExact().getOrDefault(key, BigInteger.ZERO) :
                PlanningInventory.exactAmount(stock, key).add(original.missingExact().getOrDefault(key, BigInteger.ZERO)));
    }

    private void launch(BigInteger opening) {
        held.put(reduced, opening);
        orders = new AnytimeQueue(budget);
        // Reordering cannot change a terminal debit. If the old word
        // already starts at this opening or its balance is short, let the
        // variable-count lane handle the change to the end inventory.
        if (returned.contains(reduced) && (summary == null ||
                summary.required(reduced).compareTo(opening) > 0 &&
                summary.delta(reduced).add(opening).compareTo(goals.getOrDefault(reduced, BigInteger.ZERO)) >= 0))
            orders.add(Route.FIXED);
        orders.add(Route.DEMAND);
    }

    private boolean order() {
        var ticket = orders.select();
        if (ticket == null) {
            held.put(reduced, previous);
            orders = null;
            return false;
        }
        PlanStep word;
        var bindings = original.recipes();
        boolean resumed = false;
        try (var turn = ticket.begin()) {
            if (ticket.key() == Route.FIXED) {
                if (fixed == null) fixed = new IncumbentOrder<>(original, held, goals, external, compiler.mode(), budget);
                if (!fixed.step()) return false;
                word = fixed.word();
                fixed.close(); fixed = null;
            } else {
                bindings = support;
                if (searching == null)
                    searching = new DemandExpansion<>(bindings, held, goals, external, budget).protectFinalGoals();
                if (!searching.step()) return false;
                word = searching.result();
                // A former loan is a useful return target once deliveries
                // are covered. Never require it of another permutation.
                long reserve = original.seeds().getOrDefault(reduced, 0L);
                if (word != null && reserve > mandatory.getOrDefault(reduced, 0L)) {
                    var goal = BigInteger.valueOf(reserve);
                    if (reduced.equals(original.target())) goal = goal.add(BigInteger.valueOf(original.amount()));
                    resumed = searching.replenish(reduced, goal);
                }
                if (!resumed) { searching.close(); searching = null; }
            }
            if (!resumed) ticket.finish();
        }
        if (word != null)
            assembling = new AllocationSearch.Candidate<>(word, bindings, original.target(), original.amount(),
                    stock, mandatory, external, original.preserveSeeds(), force, true, budget,
                    System.nanoTime(), compiler.mode()).startupCatalog(compiler.mode() == GraphMode.FULL ?
                    compiler.verificationCatalog() : compiler.catalog(), excluded);
        return false;
    }

    @Override public void close() {
        if (bounds != null) bounds.close();
        bounds = null;
        if (searching != null) searching.close();
        if (fixed != null) fixed.close();
        if (assembling != null) assembling.close();
        searching = null; fixed = null; assembling = null;
        orders = null;
        budget.release(memory); memory = 0;
    }
}
