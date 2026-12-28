// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Inventory-constrained seed search followed by optional base-material/seed tradeoffs. */
final class SeedPortfolio<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock, mandatory;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force;
    private final PlanningBudget budget;
    private SeedOptimization<K> search;
    private final PlanVerification<K> verified;
    private GraphPlan<K> best, checkedBest;
    private RefillFrontier<K> staging;
    private boolean flexible, complete;
    private DemandExpansion<K> rescheduling;
    private AllocationSearch.Candidate<K> assembling;
    private RefillWitnessCheck<K> replay;
    private GraphPlan<K> proposal;
    private long rescheduleWork, rescheduleCharge;
    private long rescheduleAllowance;
    private Map<K, BigInteger> rescheduleStock, rescheduleGoals;
    private K terminalProbe;
    private boolean multipleTerminals, probeTried;
    private boolean rescheduleTried;
    private Iterator<GraphRecipe<K>> direct;

    SeedPortfolio(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> stock, Map<K, Long> mandatory,
                  Set<K> external, Set<String> excluded, boolean force, PlanningBudget budget) {
        this(compiler, plan, stock, mandatory, external, excluded, force, budget, null);
    }

    SeedPortfolio(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> stock, Map<K, Long> mandatory,
                  Set<K> external, Set<String> excluded, boolean force, PlanningBudget budget, PlanVerification<K> verified) {
        this.verified = verified;
        try (var costs = budget.trace(PlanningCostTrace.Origin.SEED_OPTIMIZATION, PlanningCostTrace.Stage.PREPARE)) {
            this.compiler = compiler;
            best = plan;
            this.stock = stock;
            this.mandatory = mandatory;
            this.external = external;
            this.excluded = excluded;
            this.force = force;
            this.budget = budget;
            if (compiler.mode() == GraphMode.ACYCLIC) { complete = true; return; }
            search = searchFor(plan);
        }
    }

    private java.util.function.Consumer<GraphPlan<K>> improvements;

    void publishTo(java.util.function.Consumer<GraphPlan<K>> owner) {
        improvements = owner;
        if (search != null) search.publishTo(owner);
    }

    private SeedOptimization<K> searchFor(GraphPlan<K> plan) {
        // The coordinator retains the original verifier through both passes.
        // Re-test identity after every reschedule and option replacement.
        var next = new SeedOptimization<>(compiler, plan, stock, mandatory, external, excluded, force, budget, flexible);
        next.publishTo(improvements);
        if (verified != null) next.reuse(verified);
        return next;
    }

    boolean step() {
        try (var costs = budget.trace(PlanningCostTrace.Origin.SEED_OPTIMIZATION, PlanningCostTrace.Stage.SEARCH)) {
            return stepMeasured();
        }
    }

    private boolean stepMeasured() {
        if (complete) return true;
        if (!rescheduleTried) {
            rescheduleTried = true;
            boolean missingSeed = !best.feasible() && best.seeds().keySet().stream().anyMatch(best.missingExact()::containsKey);
            if (missingSeed && best.recipes().size() <= 256) beginReschedule();
        }
        if (rescheduling != null) {
            long before = budget.threadTicks();
            boolean done = rescheduleWork >= rescheduleAllowance || rescheduling.step();
            rescheduleWork += charges.add(budget, before);
            if (!done) return false;
            var word = rescheduling.result();
            rescheduling.close(); rescheduling = null;
            if (word != null)
                assembling = new AllocationSearch.Candidate<>(word, best.recipes(), best.target(), best.amount(), stock,
                        mandatory, external, best.preserveSeeds(), force, true, budget, System.nanoTime())
                        .startupCatalog(compiler.verificationCatalog(), excluded);
            else if (!probeTried && !multipleTerminals && terminalProbe != null &&
                    !best.missingExact().containsKey(terminalProbe) && rescheduleWork < rescheduleAllowance) {
                // A finite one-unit terminal hypothesis retains the old nested
                // execution capability without forward loans. Search must finish
                // and Candidate must derive every actual deficit from its word.
                probeTried = true;
                rescheduleStock.merge(terminalProbe, BigInteger.ONE, BigInteger::add);
                rescheduling = new DemandExpansion<>(best.recipes(), rescheduleStock, rescheduleGoals, external, budget);
                return false;
            }
            releaseReschedule();
            return false;
        }
        if (replay != null) {
            if (!staging.step() || !replay.step(proposal)) return false;
            if (replay.accepted()) {
                best = checkedBest = staging.result();
                if (improvements != null) improvements.accept(best);
                var previous = search;
                search = null;
                previous.close();
                search = searchFor(best);
            }
            staging = null;
            replay.reset(); replay = null; proposal = null;
            return false;
        }
        if (assembling != null) {
            if (!assembling.step()) return false;
            var p = assembling.plan;
            if (direct != null) {
                if (p != null && assembling.terminalDeficits() && assembling.checkedBill(p, compiler, stock, external) &&
                        p.missingExact().equals(best.missingExact())) {
                    staging = RefillFrontier.trade(best, MissingMaterialExpansion.terminalResult(p), budget);
                }
            } else if (p != null && (p.feasible() && !best.feasible() || dominates(p, best) || terminalReplacement(p))) {
                // Reuse a matching arithmetic fold but still check the bill,
                // recipe bindings, physical prefixes and any production claim.
                proposal = p;
                staging = RefillFrontier.seed(best, p, budget);
                replay = new RefillWitnessCheck<>(compiler, stock, external, mandatory, excluded, force, budget);
                replay.fromAssembly(assembling);
            }
            assembling.close(); assembling = null;
            return false;
        }
        if (direct != null) return directTrade();
        if (!search.step()) return false;
        best = takeSearchResult();
        boolean sameDomain = search.unchangedPurchaseDomain();
        search.close();
        search = null;
        // Never turn a runnable order into a refill request. Fixed-material
        // search already considers all actual inventory on feasible orders.
        if (!flexible && !best.feasible() && !best.seeds().isEmpty() && budget.remainingWork() >= 8192) {
            flexible = true;
            if (!sameDomain) {
                search = searchFor(best);
                return false;
            }
        }
        if (flexible && !best.feasible() && compiler.producers(best.target()).size() > 1) {
            direct = compiler.producers(best.target()).iterator();
            return false;
        }
        return finish();
    }

    // A stock-optimal flow can already use the smallest loan. Such a
    // starting point yields no improvement event for equal bills that spend
    // less of a *different* stock key. Test direct batches as alternatives,
    // without recursively expanding producers or reopening the seed search.
    private boolean directTrade() {
        budget.check();
        if (staging != null) {
            if (!staging.step()) return false;
            var joined = staging.result();
            staging = null;
            if (joined != best) {
                if (!PlanRetention.sameWitness(joined, best)) checkedBest = joined;
                best = joined;
                if (improvements != null) improvements.accept(best);
            }
            return false;
        }
        if (!direct.hasNext()) return finish();
        var recipe = direct.next();
        if (excluded.contains(recipe.id()) || best.recipes().containsKey(recipe.id()) ||
                recipe.inputs().containsKey(best.target())) return false;
        long yield = recipe.outputs().getOrDefault(best.target(), 0L);
        if (yield > 0) {
            var word = new PlanStep.Batch(recipe.id(), 1 + (best.amount() - 1) / yield);
            assembling = new AllocationSearch.Candidate<>(word, Map.of(recipe.id(), recipe),
                    best.target(), best.amount(), stock, mandatory, external, true, force, true, budget, System.nanoTime())
                    .startupCatalog(compiler.verificationCatalog(), excluded);
        }
        return false;
    }

    private boolean finish() {
        complete = true;
        budget.note("seed_material_tradeoffs", "verified_options=" + (1 + best.alternatives().size()) + "; base_material_search=" + flexible);
        return true;
    }

    private void beginReschedule() {
        // Reuse only the solver's bound support, with its finite nonseed
        // deficit funded. Do not copy an unrelated, potentially huge inventory
        // or allocate scratch before reserving its conservative upper bound.
        long keys = (long) mandatory.size() + 1;
        for (var recipe : best.recipes().values()) { budget.check(); keys += recipe.inputs().size(); }
        long bytes = 256L + 192L * keys + 128L * ((long) mandatory.size() + 1);
        if (!budget.tryReserve(bytes)) return;
        rescheduleCharge = bytes;
        rescheduleAllowance = Math.min(262_144, budget.remainingWork() / 8);
        var held = rescheduleStock = new LinkedHashMap<K, BigInteger>();
        for (var recipe : best.recipes().values()) for (K key : recipe.inputs().keySet()) fundRescheduleKey(key, held);
        var goals = rescheduleGoals = new LinkedHashMap<K, BigInteger>();
        for (var entry : mandatory.entrySet()) {
            fundRescheduleKey(entry.getKey(), held);
            goals.put(entry.getKey(), BigInteger.valueOf(entry.getValue()));
        }
        fundRescheduleKey(best.target(), held);
        BigInteger reserve = goals.getOrDefault(best.target(), BigInteger.ZERO);
        goals.put(best.target(), BigInteger.valueOf(best.amount()).add(force ? reserve.max(PlanningInventory.exactAmount(stock, best.target())) : reserve));
        rescheduling = new DemandExpansion<>(best.recipes(), held, goals, external, budget);
    }

    private void fundRescheduleKey(K key, Map<K, BigInteger> held) {
        budget.check();
        if (held.containsKey(key)) return;
        BigInteger have = PlanningInventory.exactAmount(stock, key);
        if (!best.seeds().containsKey(key) && compiler.producers(key).isEmpty())
            have = have.add(best.missingExact().getOrDefault(key, BigInteger.ZERO));
        held.put(key, have);
        if (!external.contains(key) && compiler.producers(key).isEmpty() && !mandatory.containsKey(key) && !key.equals(best.target())) {
            if (terminalProbe == null) terminalProbe = key;
            else if (!terminalProbe.equals(key)) multipleTerminals = true;
        }
    }

    private boolean terminalReplacement(GraphPlan<K> proposal) {
        // A verified terminal bill may replace artificial intermediate/cycle
        // seeds. This is a boundary preference, never a price between materials.
        for (K key : proposal.missingExact().keySet()) {
            budget.check();
            if (!compiler.producers(key).isEmpty()) return false;
        }
        for (K key : best.missingExact().keySet()) {
            budget.check();
            if (!compiler.producers(key).isEmpty()) return true;
        }
        return false;
    }

    private void releaseReschedule() {
        rescheduleStock = rescheduleGoals = null;
        budget.release(rescheduleCharge); rescheduleCharge = 0;
    }

    static <K> boolean dominates(GraphPlan<K> left, GraphPlan<K> right) {
        if (right.feasible() && !left.feasible()) return false;
        for (var e : left.seeds().entrySet()) if (e.getValue() > right.seeds().getOrDefault(e.getKey(), 0L)) return false;
        for (var e : left.missingExact().entrySet()) if (e.getValue().compareTo(right.missingExact().getOrDefault(e.getKey(), BigInteger.ZERO)) > 0) return false;
        // Initial inventory use includes startup loans and paid materials.
        // Comparing each key separately avoids inventing a price for fluids/items.
        for (var e : left.initialExact().entrySet()) if (e.getValue().compareTo(right.initialExact().getOrDefault(e.getKey(), BigInteger.ZERO)) > 0) return false;
        return true;
    }

    private GraphPlan<K> takeSearchResult() {
        var plan = search.result();
        if (search.productionVerifiedResult(plan)) checkedBest = plan;
        return plan;
    }

    boolean productionVerifiedResult(GraphPlan<K> plan) {
        return PlanRetention.sameWitness(checkedBest, plan) ||
                search != null && search.productionVerifiedResult(plan);
    }

    GraphPlan<K> result() {
        return search == null ? best : search.result();
    }

    @Override
    public void close() {
        staging = null;
        if (rescheduling != null) { rescheduling.close(); rescheduling = null; }
        if (replay != null) { replay.reset(); replay = null; proposal = null; }
        if (assembling != null) { assembling.close(); assembling = null; }
        releaseReschedule();
        if (search != null) {
            best = takeSearchResult();
            search.close();
            search = null;
        }
    }
}
