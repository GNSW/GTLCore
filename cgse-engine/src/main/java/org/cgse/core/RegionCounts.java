// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact count propagation and compressed scheduling within one selected SCC. */
final class RegionCounts<K> implements AutoCloseable {

    private final List<GraphRecipe<K>> recipes;
    private final Map<K, BigInteger> demand, goals;
    private final Map<K, Long> stock;
    private Map<K, Long> seedCredits = Map.of();
    private final Set<K> external;
    private final boolean preserve, raisedTarget;
    private final PlanningBudget budget;
    private long allowance;
    private long work, stepStarted;
    private final Map<String, GraphRecipe<K>> byId = new LinkedHashMap<>();
    private final Map<K, Long> reserve = new LinkedHashMap<>();
    private RecipeCountModel<K> model;
    private CountBounds bounds;
    private ReturnedStockBounds<K> returns;
    private Map<K, BigInteger> topUp = Map.of();
    private CountLcg alternatives;
    private CountSchedule<K> schedule;
    private CountProgram<K> countedProgram;
    private CountRecurrence<K> recurrence;
    private SummaryComputation<K> computation;
    private RegionSelection.Choice<K> result;
    private boolean complete, demandBlocked;
    private int refinements;
    private BigInteger[] counts;
    private PlanStep body;

    Map<K, BigInteger> topUp() { return topUp; }
    boolean demandBlocked() { return demandBlocked; }

    RegionCounts<K> seedCredits(Map<K, Long> credits) {
        if (model != null) throw new IllegalStateException("Region counts already started");
        seedCredits = credits;
        return this;
    }

    /** Small-SCC ratio recovery keeps its full quota, including sparse propagation-cycle elimination. */
    RegionCounts<K> scoutRegions(boolean enabled) {
        if (enabled && recipes.size() > 6) allowance = Math.min(allowance, 32_768);
        return this;
    }

    RegionCounts(List<GraphRecipe<K>> recipes, Map<K, BigInteger> demand, Map<K, Long> stock,
                 Set<K> external, K target, long amount, boolean force, boolean preserve, PlanningBudget budget) {
        long before = budget.threadWork();
        this.recipes = recipes;
        this.demand = new LinkedHashMap<>(demand);
        this.goals = new LinkedHashMap<>(this.demand);
        if (force && recipes.stream().anyMatch(recipe -> recipe.outputs().containsKey(target)))
            this.goals.merge(target, PlanningInventory.exactAmount(stock, target).add(BigInteger.valueOf(amount)), BigInteger::max);
        raisedTarget = !Objects.equals(goals.get(target), this.demand.get(target));
        // The force-craft stock offset is a production floor, not another
        // delivery obligation. Seed refinement adds to the real demand only;
        // adding it to stock + amount repeatedly manufactures excess stock.
        this.stock = stock;
        this.external = external;
        this.preserve = preserve;
        this.budget = budget;
        allowance = Math.min(262_144, budget.remainingWork() / 4);
        recipes.forEach(recipe -> byId.put(recipe.id(), recipe));
        work = budget.threadWork() - before;
    }

    boolean step() {
        stepStarted = budget.threadWork();
        try {
            return advance();
        } finally {
            work += budget.threadWork() - stepStarted;
        }
    }

    private long currentWork() {
        return work + budget.threadWork() - stepStarted;
    }

    private boolean advance() {
        budget.check();
        if (complete) return true;
        if (currentWork() >= allowance) return finish("work_limit");
        if (model == null) {
            model = RecipeCountModel.region(recipes, goals, stock, external, budget);
            if (model == null) return finish("model_limit");
            bounds = new CountBounds(recipes.size(), model.constraints, budget);
        }
        if (bounds != null) {
            if (!bounds.step()) return false;
            if (bounds.blocked()) {
                demandBlocked = refinements == 0 && !raisedTarget;
                return finish("selected_counts_blocked");
            }
            if (budget.nextEnabled() && refinements == 0) {
                if (returns == null) returns = new ReturnedStockBounds<>(model);
                if (!returns.step()) return false;
            }
            counts = bounds.lowerBounds();
            BigInteger[] upper = bounds.upperBounds();
            if (returns != null) {
                topUp = returns.shortfalls(counts, upper);
                returns.close();
                returns = null;
            }
            bounds.close();
            bounds = null;
            if (!topUp.isEmpty()) {
                // A local cut is never a proof for the rest of the catalog.
                // Restore this count vector with the missing circulation in
                // hand. The enclosing graph computes the actual prefix bill.
                Map<K, BigInteger> trial = new LinkedHashMap<>();
                for (K key : model.keys) {
                    budget.check();
                    trial.put(key, PlanningInventory.exactAmount(stock, key).add(topUp.getOrDefault(key, BigInteger.ZERO)));
                }
                model.close();
                model = RecipeCountModel.region(recipes, goals, PlanningInventory.exactSnapshot(trial), external, budget);
                if (model == null) return finish("return_model_limit");
                budget.note("region_returns", "trial_keys=" + topUp.size());
            }
            // Multiple producers or a propagation cutoff can leave a lower
            // bound that is not a solution. It is never an infeasibility proof.
            for (var row : model.constraints) {
                BigInteger sum = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    sum = sum.add(term.getValue().multiply(counts[term.getKey()]));
                }
                if (sum.compareTo(row.upper()) > 0) {
                    if (recipes.size() > 64 || allowance - currentWork() < 1024) return finish("counts_incomplete");
                    alternatives = new CountLcg(model.constraints, counts, upper, budget,
                            Math.min(32768, allowance - currentWork()));
                    return false;
                }
            }
            recurrence = new CountRecurrence<>(model, counts, recipes.stream().map(SequenceSummary::recipe).toList(), budget);
        }
        if (alternatives != null) {
            if (!alternatives.step()) return false;
            counts = alternatives.counts();
            alternatives.close();
            alternatives = null;
            if (counts == null) return finish("count_alternatives_incomplete");
            // This selected-region solution is only a proposal. Preserve all
            // upstream boundary ports in its program and check startup/seed
            // requirements before the enclosing graph can accept it.
            recurrence = new CountRecurrence<>(model, counts, recipes.stream().map(SequenceSummary::recipe).toList(), budget);
        }
        if (recurrence != null) {
            if (!recurrence.step()) return false;
            body = recurrence.witness();
            recurrence.close();
            recurrence = null;
            if (body != null) computation = new SummaryComputation<>(body, byId, budget);
            else countedProgram = new CountProgram<>(recipes, counts, budget);
        }
        if (countedProgram != null) {
            if (!countedProgram.step()) return false;
            SequenceSummary<K> summary = countedProgram.available() ? countedProgram.summary() : null;
            Map<K, Long> seeds = summary == null ? null : seedRequirements(summary);
            if (seeds != null) {
                result = new RegionSelection.Choice<>(countedProgram.program(), summary, BigInteger.ONE, seeds);
            }
            countedProgram.close();
            countedProgram = null;
            // Prefer a schedule with large dispatchable batches. The binary
            // program remains a verified fallback, rather than replacing a
            // readily available bulk schedule with many small alternations.
            schedule = new CountSchedule<>(model, counts, budget, true);
        }
        if (computation == null) {
            if (!schedule.step()) return false;
            if (schedule.result() == CountSchedule.Result.WITNESS) body = schedule.witness();
            else return finish("schedule_" + schedule.result() + "; funded_preview=" + (result != null));
            computation = new SummaryComputation<>(body, byId, budget);
        }
        if (!computation.step()) return false;
        SequenceSummary<K> summary = computation.result();
        boolean changed = false;
        Map<K, Long> seeds = seedRequirements(summary);
        if (seeds == null) return finish("seed_capacity");
        seeds.forEach((key, seed) -> reserve.merge(key, seed, Math::max));
        for (var entry : reserve.entrySet()) {
            K key = entry.getKey();
            long additional = Math.max(0, entry.getValue() - seedCredits.getOrDefault(key, 0L));
            BigInteger goal = demand.getOrDefault(key, BigInteger.ZERO).add(BigInteger.valueOf(additional));
            if (PlanningInventory.exactAmount(stock, key).add(summary.delta(key)).compareTo(goal) < 0) {
                goals.merge(key, goal, BigInteger::max);
                changed = true;
            }
        }
        // Retain a concrete funded preview while refining its seed demand.
        // A later local limit must not discard an already verified program.
        result = new RegionSelection.Choice<>(body, summary, BigInteger.ONE, Map.copyOf(reserve));
        if (changed) {
            if (++refinements >= 4) return finish("seed_refinement_limit");
            close();
            model = null;
            schedule = null;
            computation = null;
            return false;
        }
        return finish("witness");
    }

    private boolean finish(String detail) {
        complete = true;
        budget.note("region_counts", detail + "; recipes=" + recipes.size() + "; work=" + currentWork());
        close();
        return true;
    }

    RegionSelection.Choice<K> result() {
        return result;
    }

    private Map<K, Long> seedRequirements(SequenceSummary<K> summary) {
        Map<K, Long> seeds = new LinkedHashMap<>();
        if (preserve) for (K key : model.keys) if (!model.external.contains(key) &&
                summary.delta(key).signum() >= 0 && summary.required(key).signum() > 0) {
                    budget.check();
                    if (summary.required(key).compareTo(ExactAmounts.LONG_MAX) > 0) return null;
                    seeds.put(key, summary.required(key).longValueExact());
                }
        return Map.copyOf(seeds);
    }

    @Override
    public void close() {
        if (computation != null) computation.close();
        computation = null;
        if (recurrence != null) recurrence.close();
        if (bounds != null) bounds.close();
        if (returns != null) returns.close();
        if (alternatives != null) alternatives.close();
        if (schedule != null) schedule.close();
        if (countedProgram != null) countedProgram.close();
        if (model != null) model.close();
    }
}
