// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reuse an auxiliary count assignment through the canonical scheduling and validation tools. */
final class CapturedFlowWitness<K> implements AutoCloseable {
    static final long BASE_ORDER_WORK = 32_768;


    private final K target;
    private final long amount, started = System.nanoTime();
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final boolean preserve, force;
    private final GraphMode mode;
    private final PlanningBudget budget;
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final long searchStarted, allowance;
    private CountScheduleInput<K> model;
    private CountSchedule<K> schedule;
    private AllocationSearch.Candidate<K> assembly;
    private PlanVerification<K> verification;
    private ForceCraftProof<K> production;
    private PlanningBudget.CandidateObservation observation;
    private GraphPlan<K> result;
    private long memory;
    private boolean done, orderRejected;
    private final boolean fundedPreview;

    CapturedFlowWitness(List<GraphRecipe<K>> recipes, Map<String, BigInteger> counts, K target, long amount,
                        Map<K, Long> stock, Set<K> external, Map<K, Long> seeds, boolean preserve, boolean force,
                        PlanningBudget budget) {
        this(recipes, counts, target, amount, stock, external, seeds, preserve, force, budget, GraphMode.FULL);
    }

    CapturedFlowWitness(List<GraphRecipe<K>> recipes, Map<String, BigInteger> counts, K target, long amount,
                        Map<K, Long> stock, Set<K> external, Map<K, Long> seeds, boolean preserve, boolean force,
                        PlanningBudget budget, GraphMode mode) {
        this(recipes, counts, target, amount, stock, external, seeds, preserve, force, budget, mode, null, false, false);
    }

    CapturedFlowWitness(List<GraphRecipe<K>> recipes, Map<String, BigInteger> counts, K target, long amount,
                        Map<K, Long> stock, Set<K> external, Map<K, Long> seeds, boolean preserve, boolean force,
                        PlanningBudget budget, GraphMode mode, PlanStep order, boolean fundedPreview,
                        boolean balancedFirst) {
        // An ordered witness begins assembly in this constructor. Hypothetical
        // arrivals must not start the first real execution metric.
        this.fundedPreview = fundedPreview;
        this.mode = mode;
        this.target = target; this.amount = amount; this.stock = stock; this.external = external;
        this.seeds = seeds; this.preserve = preserve; this.force = force; this.budget = budget;
        searchStarted = budget.searchWork();
        // A dense binding can be cheap to find but expensive to restore and replay.
        // Scale this positive trial by the actual witness, retaining the order cap
        // and at least three quarters of remaining search for general planning.
        long work = BASE_ORDER_WORK;
        if (budget.nextEnabled()) {
            for (var recipe : recipes) {
                budget.compilationCheck();
                work += 64L * (1L + recipe.slots().size() + recipe.outputs().size());
            }
        }
        allowance = Math.min(work, budget.remainingWork() / 4);
        long bytes = 512L + 160L * (recipes.size() + seeds.size());
        // Even a small remaining share can schedule a concrete single binding.
        // NEXT charges the actual schedule, with the same request-wide limits.
        if (allowance < (budget.nextEnabled() ? 1 : 1024) || !budget.tryReserve(bytes)) { done = true; return; }
        memory = bytes;
        try (var costs = budget.trace(PlanningCostTrace.Origin.ALLOCATION, PlanningCostTrace.Stage.PREPARE)) {
            // A stock walk has already paid the slots in order. Reordering
            // its counts can lose that witness. Keep the same assembly,
            // physical replay and forced-production proof as counted plans.
            if (order != null) {
                for (var recipe : recipes) {
                    budget.compilationCheck();
                    this.recipes.put(recipe.id(), recipe);
                }
                assemble(order);
                return;
            }
            Map<K, BigInteger> goals = new LinkedHashMap<>();
            seeds.forEach((key, value) -> { budget.compilationCheck(); goals.put(key, BigInteger.valueOf(value)); });
            goals.merge(target, BigInteger.valueOf(amount), BigInteger::add);
            model = CountScheduleInput.fixed(recipes, goals, stock, external, budget);
            if (model == null) { done = true; return; }
            model.graphMode = mode;
            BigInteger[] values = new BigInteger[recipes.size()];
            for (int i = 0; i < recipes.size(); i++) {
                budget.compilationCheck(); var recipe = recipes.get(i);
                this.recipes.put(recipe.id(), recipe); values[i] = counts.getOrDefault(recipe.id(), BigInteger.ZERO);
            }
            // After an unfunded or stalled projection, share scarce stock
            // on the first pass. The same rotations and replay checks apply.
            schedule = CountSchedule.forFlow(model, values, budget, balancedFirst).retainWitnessForAssembly();
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }

    boolean step() {
        var observed = observation;
        long work = observed == null ? 0 : budget.threadWork(), nanos = observed == null ? 0 : System.nanoTime();
        try (var costs = budget.trace(PlanningCostTrace.Origin.ALLOCATION, PlanningCostTrace.Stage.OTHER)) {
            return stepMeasured();
        } finally { if (observed != null) observed.step(work, nanos); }
    }

    private boolean stepMeasured() {
        if (done) return true;
        budget.phase(assembly == null ? PlanningBudget.Phase.SOLVE : PlanningBudget.Phase.VERIFY);
        // A scheduling slice limits discovery. Once a physical order exists,
        // finish assembly and verification under the request's own limits.
        if (assembly == null && budget.searchWork() - searchStarted >= allowance &&
                !schedule.checkingOrder()) {
            if (budget.nextEnabled()) budget.note("candidate_flow", "inconclusive; witness_work=" + allowance);
            finishObservation(PlanningBudget.CandidateOutcome.INCONCLUSIVE); done = true; return true;
        }
        if (verification != null) {
            if (!verification.step()) return false;
            if (force) {
                if (production == null) production = new ForceCraftProof<>(assembly.plan, verification, seeds, budget);
                if (!production.step()) return false;
                if (!production.proved()) { rejectOrder(); return done; }
            }
            result = assembly.plan; done = true;
            finishObservation(PlanningBudget.CandidateOutcome.ACCEPTED);
            budget.note("candidate_flow", (fundedPreview ? "verified_when_supplied" : "verified_execution") +
                    "; recipes=" + recipes.size() + "; work=" + (budget.searchWork() - searchStarted));
        } else if (assembly != null) {
            if (!assembly.step()) return false;
            if (assembly.plan == null) rejectOrder();
            else verification = new PlanVerification<>(assembly.plan, budget, assembly);
        } else if (schedule.step()) {
            if (schedule.witness() == null) orderRejected = done = true;
            else assemble(schedule.witness());
        }
        return done;
    }

    private void assemble(PlanStep order) {
        if (!fundedPreview) observation = budget.observeCandidate(PlanningBudget.CandidateOrigin.ALLOCATION);
        long work = budget.threadWork(), nanos = System.nanoTime();
        try {
            assembly = new AllocationSearch.Candidate<>(order, recipes, target, amount, stock,
                    seeds, external, preserve, force, false, budget, started, mode);
        } finally { if (observation != null) observation.step(work, nanos); }
    }

    private void rejectOrder() {
        finishObservation(PlanningBudget.CandidateOutcome.REJECTED);
        if (production != null) production.close(); production = null;
        if (verification != null) verification.close(); verification = null;
        assembly.close(); assembly = null;
        orderRejected = done = schedule == null || !schedule.retryAfterRejectedWitness();
    }

    void lotQuotas(Map<String, CountLotProjection.Quota> quotas) {
        if (schedule != null) schedule.lotQuotas(quotas);
    }

    boolean orderRejected() { return orderRejected; }

    GraphPlan<K> result() { return result; }

    private void finishObservation(PlanningBudget.CandidateOutcome outcome) {
        if (observation != null) observation.finish(outcome);
        observation = null;
    }

    @Override public void close() {
        finishObservation(PlanningBudget.CandidateOutcome.ABANDONED);
        if (production != null) production.close(); production = null;
        if (verification != null) verification.close(); verification = null;
        if (assembly != null) assembly.close(); assembly = null;
        if (schedule != null) schedule.close(); schedule = null;
        if (model != null) model.close(); model = null;
        budget.release(memory); memory = 0; done = true; recipes.clear();
    }
}
