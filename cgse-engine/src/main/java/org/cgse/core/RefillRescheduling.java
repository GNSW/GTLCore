// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optional executable reordering of a finite bill, never a source of cutoff deficits. */
final class RefillRescheduling<K> implements AutoCloseable {
    private final GraphPlan<K> original;
    private GraphPlan<K> result;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final Collection<GraphRecipe<K>> available;
    private final Set<String> excluded;
    private final boolean force;
    private GraphMode graphMode = GraphMode.FULL;
    private final PlanningBudget budget;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final String failure;
    private final long allowance;
    private long memory;
    private Iterator<K> missing;
    private Map<K, BigInteger> held, goals;
    private DemandExpansion<K> searching;
    private AllocationSearch.Candidate<K> assembling;
    private RefillFrontier<K> comparing;
    private PlanVerification<K> replay;
    private GraphPlan<K> staged;
    private GraphPlan<K> proposal;
    private boolean done;
    private int attempts;

    RefillRescheduling(GraphPlan<K> plan, Map<K, Long> stock, Set<K> external,
                       boolean force, boolean ignoreTargetStock, PlanningBudget budget) {
        this(plan, stock, external, force, ignoreTargetStock, plan.recipes().values(), Set.of(), budget);
    }

    RefillRescheduling(GraphPlan<K> plan, Map<K, Long> stock, Set<K> external,
                       boolean force, boolean ignoreTargetStock, Collection<GraphRecipe<K>> available,
                       Set<String> excluded, PlanningBudget budget) {
        original = result = plan;
        this.stock = ignoreTargetStock && stock.containsKey(plan.target()) ?
                PlanningInventory.withAmount(stock, plan.target(), BigInteger.ZERO) : stock;
        this.external = external; this.force = force; this.budget = budget;
        this.available = available; this.excluded = excluded;
        failure = budget.failureDetail();
        allowance = Math.min(16_384, budget.remainingWork() / 8);
        missing = plan.missingExact().keySet().iterator();
        // This pass repairs final-seed rounding. Larger domains retain their
        // completed bill and their other existing search opportunities.
        done = plan.seeds().isEmpty() || plan.recipes().size() > 256 || allowance < 512;
    }

    RefillRescheduling<K> graphMode(GraphMode mode) {
        graphMode = Objects.requireNonNull(mode); return this;
    }

    boolean step() {
        if (done) return true;
        try (var visit = service.enter(budget)) {
            budget.checkpoint();
            if (service.work() >= allowance) return finish();
            if (replay != null) {
                if (!replay.step()) return false;
                result = proposal.feasible() ? proposal : staged;
                replay.close(); replay = null;
                assembling.close(); assembling = null;
                if (proposal.feasible()) return finish();
                budget.note("refill_reschedule", "verified_finite_bill; reduced_seed_rounding");
                done = true;
                return false;
            }
            if (comparing != null) {
                if (!comparing.step()) return false;
                boolean better = comparing.primary() == proposal;
                if (better) {
                    var ranked = comparing.result();
                    staged = GraphPlan.ownedRefill(proposal, proposal.steps(), proposal.recipes(),
                            proposal.initialExact(), proposal.missingExact(), original.result(), budget.nodes())
                            .withAlternatives(ranked.alternatives());
                }
                comparing = null;
                if (better) {
                    // Candidate funded its own prefix under a modified inventory.
                    // Validate the replacement against the exact promised bill.
                    var funded = proposal.fundedForVerification();
                    replay = assembling.proposed == proposal && proposal.steps() == assembling.witness && assembling.summary != null
                            ? PlanVerification.refillFolded(funded, budget, proposal.steps(), assembling.summary)
                            : PlanVerification.refill(funded, budget);
                    return false;
                }
                proposal = null;
                assembling.close(); assembling = null;
            }
            if (assembling != null) {
                if (!assembling.step()) return false;
                proposal = assembling.plan;
                if (proposal != null && proposal.seeds().equals(original.seeds())) {
                    if (proposal.feasible()) replay = new PlanVerification<>(proposal, budget, assembling);
                    else comparing = RefillFrontier.reduction(original, proposal, budget);
                } else {
                    proposal = null;
                    assembling.close(); assembling = null;
                }
                return false;
            }
            if (searching != null) {
                if (!searching.step()) return false;
                PlanStep word = searching.result(); searching.close(); searching = null;
                if (word != null)
                    assembling = new AllocationSearch.Candidate<>(word, original.recipes(), original.target(), original.amount(),
                            stock, original.seeds(), external, original.preserveSeeds(), force, true, budget, System.nanoTime(), graphMode)
                            .startupCatalog(available, excluded);
                return false;
            }
            while (missing.hasNext() && attempts < 4) {
                budget.check(); K key = missing.next();
                // One less unit is a concrete finite hypothesis. No input can
                // be borrowed during execution, and failure retains the bill.
                if (original.missingExact().get(key).compareTo(BigInteger.ONE) <= 0) continue;
                if (held == null && !prepare()) return finish();
                attempts++;
                BigInteger available = held.getOrDefault(key, BigInteger.ZERO);
                held.put(key, available.subtract(BigInteger.ONE));
                try { searching = new DemandExpansion<>(original.recipes(), held, goals, external, budget).protectFinalGoals(); }
                finally { held.put(key, available); }
                return false;
            }
            return finish();
        } catch (PlanningBudget.Exhausted limit) {
            budget.failureDetail(failure); return finish();
        }
    }

    private boolean prepare() {
        long support = original.seeds().size() + 1L;
        for (var recipe : original.recipes().values()) {
            budget.check();
            if (recipe.batchSensitiveInputs()) return false;
            support += recipe.inputs().size();
        }
        long bytes = 512 + support * 384;
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        held = new LinkedHashMap<>(); goals = new LinkedHashMap<>();
        for (var recipe : original.recipes().values()) for (K key : recipe.inputs().keySet()) fund(key);
        for (var seed : original.seeds().entrySet()) {
            fund(seed.getKey()); goals.put(seed.getKey(), BigInteger.valueOf(seed.getValue()));
        }
        fund(original.target());
        BigInteger reserve = goals.getOrDefault(original.target(), BigInteger.ZERO);
        if (force) reserve = reserve.max(PlanningInventory.exactAmount(stock, original.target()));
        goals.put(original.target(), reserve.add(BigInteger.valueOf(original.amount())));
        return true;
    }

    private void fund(K key) {
        budget.check();
        if (held.containsKey(key)) return;
        held.put(key, external.contains(key) ? original.initialExact().getOrDefault(key, BigInteger.ZERO) :
                PlanningInventory.exactAmount(stock, key).add(original.missingExact().getOrDefault(key, BigInteger.ZERO)));
    }
    private boolean finish() { done = true; return true; }
    GraphPlan<K> result() { return result; }
    @Override public void close() {
        if (searching != null) { searching.close(); searching = null; }
        if (replay != null) { replay.close(); replay = null; }
        if (assembling != null) { assembling.close(); assembling = null; }
        staged = null;
        held = goals = null; comparing = null; proposal = null;
        budget.release(memory); memory = 0;
    }
}
