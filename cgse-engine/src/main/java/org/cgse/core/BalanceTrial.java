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
    private long memory;
    private int index;
    private BigInteger[] values;
    private CountScheduleInput<K> model;
    private CountSchedule<K> schedule;
    private AllocationSearch.Candidate<K> assembly;
    private PlanVerification<K> packetReplay;
    private GraphPlan<K> proposal;
    private boolean repricing;
    private Map<K, Long> required = Map.of();

    BalanceTrial(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                 boolean preserve, boolean preview, PlanningBudget budget, long started) {
        this.compiler = compiler;
        this.target = target;
        this.amount = amount;
        // Share an owned snapshot with both the balance and the schedule.
        // Explicit zero entries must not create a different stock domain.
        this.stock = PlanningInventory.snapshot(stock);
        this.external = external;
        this.preserve = preserve;
        this.budget = budget;
        this.started = started;
        flow = new BalancedFlow<>(compiler, null, null, target, amount, this.stock, external, preview, budget);
        flow.preserve(preserve);
    }

    /** The first productive scan and replay deliver a pending proposal.
     * Order retries yield to other live frontiers without dropping the cursor. */
    boolean checking() {
        if (flow.offeredPacket() != null) return true;
        if (paired != null) return assembly != null;
        return values != null && (schedule == null || assembly != null || schedule.deliveringOrder());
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

    boolean paymentPending() { return flow.paymentPending() || paired != null && !paired.gaps().isEmpty(); }

    boolean solvingStock() { return paired == null && flow.solvingStock(); }

    boolean preferCounts() { return flow.preferCounts(); }

    boolean needsExchange() { return flow.needsExchange(); }

    boolean tight() { return paired == null || paired.tight(); }

    void improve(GraphPlan<K> plan, Map<K, Long> required) {
        this.required = required;
        repricing = true;
        flow.improve(plan);
    }

    // A paused order may be interleaved with a different count proposal.
    // Keep the global ledger shared and charge this scan only its own steps.
    private CountReverseSchedule<K> reverse;
    private CountPairedDemand<K> paired, probe;
    private boolean probed, suspendedFlow;

    private void assemble(PlanStep word) {
        assembly = new AllocationSearch.Candidate<>(word, recipes, target, amount,
                physicalStock == null ? stock : physicalStock,
                required, external, preserve, true, true, budget, started, GraphMode.FULL)
                .startupCatalog(compiler.verificationCatalog(), Set.of());
    }

    // A fixed firing word can finish validation after the proposal turn.
    // Failure must not start rescaling, new counts, or another schedule.
    boolean settleAssembly() {
        return assembly == null || checkAssembly(true);
    }

    private boolean checkAssembly(boolean settling) {
        if (!assembly.step()) return false;
        var plan = assembly.plan;
        var expected = paired == null ? flow.gaps() : paired.gaps();
        if (physicalStock != null) {
            if (expected.isEmpty()) proposal = plan;
            if (!suspendedFlow) return true;
        } else if (plan != null && (repricing || plan.missingExact().equals(expected))) {
            // A proposed bill can have a different stock opening. Compare
            // the replayed word at the caller's receipt boundary.
            proposal = plan;
        }
        if (proposal != null || settling) return true;
        if (!suspendedFlow) return paired != null || finishOrder();
        assembly.close();
        assembly = null;
        paired.close();
        paired = null;
        suspendedFlow = false;
        recipes.clear();
        return false;
    }

    boolean step() {
        var packet = flow.offeredPacket();
        if (packet != null) {
            String before = budget.failureDetail();
            try {
                if (assembly == null) {
                    assembly = new AllocationSearch.Candidate<>(packet.proposal, packet.bindings, target, amount,
                            physicalStock == null ? stock : physicalStock, required, external,
                            preserve, true, false, budget, started, GraphMode.FULL)
                            .startupCatalog(compiler.verificationCatalog(), Set.of());
                }
                // A balanced binary assignment is a proposal only. A stop
                // before completion of the first replay must not expose it
                // through result(), including during a portfolio handoff.
                if (packetReplay == null) {
                    if (!assembly.step()) return false;
                    if (assembly.plan != null) packetReplay = assembly.pendingReplay();
                }
                if (assembly.plan != null) {
                    if (packetReplay != null && !packetReplay.step()) return false;
                    proposal = assembly.plan;
                    return true;
                }
            } catch (PlanningBudget.Exhausted limit) {
                if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
                budget.failureDetail(before);
            }
            if (packetReplay != null) { packetReplay.close(); packetReplay = null; }
            if (assembly != null) assembly.close();
            assembly = null;
            flow.declinePacket();
            // Fall through. The next flow step retires the optional
            // word and continues with the original inventory.
        }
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
            budget.check();
            if (!paired.step()) return false;
            if (paired.witness() == null) return true;
            paired.bindings(recipes);
            assemble(paired.witness());
            return false;
        }
        if (schedule != null) {
            if (!schedule.step()) return false;
            if (schedule.witness() == null) return finishOrder();
            assemble(schedule.witness());
            assembly.fromSchedule(schedule.takeFold());
            return false;
        }
        if (values == null) {
            if (!flow.step()) {
                // A stalled stock relaxation has already built the physical
                // rows. Advance one suffix cursor on each yield, keeping the
                // dictionary live. Only a complete proposal can displace it.
                if (!probed && !repricing && flow.preferCounts()) {
                    probe = flow.paired();
                    probed = probe != null;
                }
                if (probe != null && probe.step()) {
                    var completed = probe;
                    probe = null;
                    if (completed.witness() == null) completed.close();
                    else {
                        paired = completed;
                        suspendedFlow = true;
                        paired.bindings(recipes);
                        assemble(paired.witness());
                    }
                }
                return false;
            }
            if (!flow.success()) {
                paired = probed ? probe : flow.paired();
                probe = null;
                return paired == null;
            }
            if (probe != null) { probe.close(); probe = null; }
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
        if (flow.reversing()) {
            reverse = new CountReverseSchedule<>(model, values, budget);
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

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    @Override public void close() {
        if (packetReplay != null) packetReplay.close();
        if (probe != null) probe.close();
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
