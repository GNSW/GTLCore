// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Replay a balance proposal using the ordinary count and seed checks. */
final class BalanceTrial<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount, started;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final boolean preserve;
    private final PlanningBudget budget;
    private final BalancedFlow<K> flow;
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final Map<K, BigInteger> funded = new LinkedHashMap<>();
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private long memory, scheduleStart, allowance;
    private int index;
    private BigInteger[] values;
    private CountScheduleInput<K> model;
    private CountSchedule<K> schedule;
    private AllocationSearch.Candidate<K> assembly;
    private GraphPlan<K> proposal;
    private Map<K, BigInteger> incumbent;
    private Map<K, Long> required = Map.of();

    BalanceTrial(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                 boolean preserve, boolean preview, PlanningBudget budget, long started) {
        this.compiler = compiler;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.external = external;
        this.preserve = preserve;
        this.budget = budget;
        this.started = started;
        try (var visit = service.enter(budget)) {
            flow = new BalancedFlow<>(compiler, null, null, target, amount, stock, external, preview, budget);
            flow.preserve(preserve);
        }
    }

    /** Preserve assembly and short schedules across an optional handoff.
     * Long-running order recovery can yield once it has spent half as much
     * work as finding these counts. Its exact continuation stays live. */
    boolean checking() {
        if (paired != null) return assembly != null;
        return values != null && (schedule == null || assembly != null || schedule.checkingOrder() ||
                service.search() - scheduleStart < scheduleStart / 2);
    }

    int discoveredRecipes() { return flow.discoveredRecipes(); }

    boolean delayedOrder() {
        return schedule != null && !checking() && schedule.reconsiderOrder();
    }

    boolean hasAlternatives() { return flow.hasAlternatives(); }
    boolean jointBill() { return flow.jointBill(); }

    boolean stockSearchUseful() { return flow.stockSearchUseful(); }

    GraphPlan<K> result() { return proposal; }

    AllocationSearch.Candidate<K> assembly() { return assembly; }

    void trimWitness(GraphPlan<K> plan) {
        improve(plan, Map.of());
        flow.trimWitness();
    }

    // A lot trial uses relaxed quantities to choose counts and order.
    // Always assemble the witness against the unmodified inventory.
    private Map<K, Long> physicalStock;

    void priceAgainst(Map<K, Long> actual) { physicalStock = actual; }

    boolean preferCounts() { return flow.preferCounts(); }

    boolean needsExchange() { return flow.needsExchange(); }

    boolean tight() { return paired == null || paired.tight(); }

    void improve(GraphPlan<K> plan, Map<K, Long> required) {
        this.required = required;
        incumbent = plan.missingExact();
        flow.improve(plan);
    }

    // A paused order may be interleaved with a different count proposal.
    // Keep the global ledger shared and charge this scan only its own steps.
    boolean step() {
        try (var visit = service.enter(budget)) {
            return advance();
        }
    }

    private CountReverseSchedule<K> reverse;
    private CountPairedDemand<K> paired;

    private void assemble(PlanStep word) {
        assembly = new AllocationSearch.Candidate<>(word, recipes, target, amount,
                physicalStock == null ? stock : physicalStock,
                required, external, preserve, true, true, budget, started, GraphMode.FULL)
                .startupCatalog(compiler.verificationCatalog(), Set.of());
    }

    private void beginSchedule() {
        scheduleStart = service.search();
        allowance = budget.remainingWork() / 8;
    }

    // A fixed firing word can finish validation after the proposal turn.
    // Failure must not start rescaling, new counts, or another schedule.
    boolean settleAssembly() {
        try (var visit = service.enter(budget)) {
            return assembly == null || checkAssembly(true);
        }
    }

    private boolean checkAssembly(boolean settling) {
        if (!assembly.step()) return false;
        var plan = assembly.plan;
        var expected = paired == null ? flow.gaps() : paired.gaps();
        if (physicalStock != null) {
            if (expected.isEmpty()) proposal = plan;
            return true;
        }
        if (plan != null && (incumbent == null ? plan.missingExact().equals(expected) :
                improves(plan.missingExact()))) proposal = plan;
        return proposal != null || paired != null || settling || finishOrder();
    }

    private boolean advance() {
        if (reverse != null) {
            if (!reverse.step()) return false;
            var fold = reverse.fold();
            reverse.close();
            reverse = null;
            if (fold == null) return true;
            assemble(fold.word());
            assembly.fromSchedule(fold);
            return false;
        }
        if (assembly != null) return checkAssembly(false);
        if (paired != null) {
            if (service.search() - scheduleStart >= allowance) return true;
            budget.check();
            if (!paired.step()) return false;
            if (paired.witness() == null) return true;
            paired.bindings(recipes);
            assemble(paired.witness());
            return false;
        }
        if (schedule != null) {
            if (!schedule.step()) return service.search() - scheduleStart >= allowance &&
                    !schedule.checkingOrder() && finishOrder();
            if (schedule.witness() == null) return finishOrder();
            assemble(schedule.witness());
            assembly.fromSchedule(schedule.takeFold());
            return false;
        }
        if (values == null) {
            if (!flow.step()) return false;
            if (!flow.success()) {
                // The count search had no point to schedule. Use its unused
                // ordering phase for a constructive suffix instead.
                beginSchedule();
                paired = allowance > 0 ? flow.paired() : null;
                return paired == null;
            }
            if (incumbent != null && !improves(flow.gaps())) return true;
            int size = flow.active().size();
            if (!reserve(512L + 192L * size)) return true;
            values = new BigInteger[size];
        }
        if (index < values.length) {
            var recipe = flow.active().get(index);
            recipes.put(recipe.id(), recipe);
            values[index++] = flow.counts().get(recipe.id());
            if (!flow.gaps().isEmpty()) {
                for (var key : recipe.inputs().keySet()) {
                    budget.compilationCheck();
                    if (funded.containsKey(key)) continue;
                    var have = PlanningInventory.exactAmount(stock, key);
                    var extra = flow.gaps().getOrDefault(key, BigInteger.ZERO);
                    if (have.signum() == 0 && extra.signum() == 0) continue;
                    if (!reserve(320)) return true;
                    funded.put(key, have.add(extra));
                }
            }
            return false;
        }
        var available = flow.gaps().isEmpty() ? stock : PlanningInventory.exactSnapshot(funded);
        model = CountScheduleInput.fixed(flow.active(), Map.of(target, BigInteger.valueOf(amount)), available, external, budget);
        if (model == null) return true;
        model.graphMode = GraphMode.FULL;
        beginSchedule();
        if (flow.reversing()) {
            reverse = new CountReverseSchedule<>(model, values, budget, allowance);
            return false;
        }
        schedule = CountSchedule.forFlow(model, values, budget, false).lotQuotas(flow.quotas()).retainWitnessForAssembly();
        return false;
    }

    private boolean finishOrder() {
        if (!flow.rescale()) return true;
        if (assembly != null) { assembly.close(); assembly = null; }
        schedule.close();
        schedule = null;
        model.close();
        model = null;
        recipes.clear();
        funded.clear();
        values = null;
        index = 0;
        budget.release(memory);
        memory = 0;
        return false;
    }

    private boolean improves(Map<K, BigInteger> bill) {
        boolean less = bill.size() < incumbent.size();
        for (var entry : bill.entrySet()) {
            budget.check();
            int order = entry.getValue().compareTo(incumbent.getOrDefault(entry.getKey(), BigInteger.ZERO));
            if (order > 0) return false;
            less |= order < 0;
        }
        return less;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    @Override public void close() {
        if (paired != null) paired.close();
        if (reverse != null) reverse.close();
        if (assembly != null) assembly.close();
        if (schedule != null) schedule.close();
        if (model != null) model.close();
        flow.close();
        budget.release(memory);
        memory = 0;
    }
}
