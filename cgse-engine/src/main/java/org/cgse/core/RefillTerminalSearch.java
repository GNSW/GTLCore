// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Bounded structural count proposal with only true terminal purchases. The
 * existing bill remains live until the original physical word is verified. */
final class RefillTerminalSearch<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> original;
    private final Map<K, Long> stock;
    private final Set<K> external, terminal;
    private final Set<String> excluded;
    private final boolean force;
    private final PlanningBudget budget;
    private final long allowance;
    private GraphSupplyView<K> view;
    private CountDemandSearch<K> search;
    private AllocationSearch.Candidate<K> restoring;
    private GraphPlan<K> proposal, result;
    private Set<K> supplied;
    private Map<K, BigInteger> deficits;
    private Iterator<Map.Entry<K, BigInteger>> funding;
    private long work, memory, resultBytes;
    private PlanVerification<K> replay;
    private boolean done;
    private Map<K, Long> requestedSeeds;

    RefillTerminalSearch(GraphCompiler<K> compiler, GraphPlan<K> original, Map<K, Long> stock,
                         Set<K> external, Set<K> terminal, Set<String> excluded, boolean force,
                         PlanningBudget budget) {
        this(compiler, original, stock, external, terminal, excluded, force, budget,
                Math.min(4_194_304, budget.remainingWork() / 4));
    }

    RefillTerminalSearch(GraphCompiler<K> compiler, GraphPlan<K> original, Map<K, Long> stock,
                         Set<K> external, Set<K> terminal, Set<String> excluded, boolean force,
                         PlanningBudget budget, long maximumWork) {
        this.compiler = compiler; this.original = original; this.stock = stock;
        this.external = external; this.terminal = terminal; this.excluded = excluded;
        this.force = force; this.budget = budget;
        requestedSeeds = original.seeds();
        // This positive-only tail does not borrow the established quality
        // pass's share. Every stage still consumes the request's hard cap.
        allowance = Math.min(Math.max(0, maximumWork), budget.remainingWork());
    }

    RefillTerminalSearch<K> requestedSeeds(Map<K, Long> seeds) { requestedSeeds = seeds; return this; }

    boolean step() {
        if (done) return true;
        long before = budget.threadTicks(); String failure = budget.failureDetail();
        try {
            budget.checkpoint();
            if (work >= allowance || allowance < 32768) return finish();
            if (supplied == null) {
                long bytes = 1024L + 96L * (external.size() + terminal.size());
                if (!budget.tryReserve(bytes)) return finish();
                memory += bytes;
                supplied = new LinkedHashSet<>(external);
                for (K key : terminal) {
                    if (remaining(before) <= 0) return finish();
                    budget.check(); supplied.add(key);
                }
                view = GraphSupplyView.bounded(compiler, supplied, budget, remaining(before));
                if (view == null) return finish();
                search = new CountDemandSearch<>(view.compiler(), original.target(), original.amount(), stock,
                        supplied, requestedSeeds, excluded, original.preserveSeeds(), force, budget, System.nanoTime())
                        .structuralOnly(remaining(before));
                return false;
            }
            if (search != null) {
                if (!search.step()) return false;
                proposal = search.result(); search.close(); search = null;
                if (proposal == null || !proposal.feasible()) return finish();
                restoring = new AllocationSearch.Candidate<>(proposal.steps(), view.originals(), original.target(), original.amount(),
                        stock, requestedSeeds, supplied, original.preserveSeeds(), force, true, budget, System.nanoTime(), compiler.mode())
                        .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded);
                return false;
            }
            if (restoring != null) {
                if (replay == null) {
                    if (!restoring.step()) return false;
                    proposal = restoring.plan;
                    if (proposal == null || !proposal.feasible()) return finish();
                    // The projected word dropped terminal ports. Check the full
                    // bindings and their original prefixes before repricing.
                    replay = new PlanVerification<>(proposal, budget, restoring);
                }
                if (!replay.step()) return false;
                replay.close(); replay = null;
                restoring.close(); restoring = null;
                long bytes = 512L + 160L * ((long) proposal.initialExact().size() + proposal.recipes().size());
                if (!budget.tryReserve(bytes)) return finish();
                resultBytes = bytes;
                memory += bytes;
                deficits = new LinkedHashMap<>(); funding = proposal.initialExact().entrySet().iterator();
            }
            for (int scan = 0; scan < 32 && funding.hasNext(); scan++) {
                budget.check(); var entry = funding.next(); K key = entry.getKey();
                if (external.contains(key)) continue;
                BigInteger gap = entry.getValue().subtract(PlanningInventory.exactAmount(stock, key));
                if (gap.signum() > 0) {
                    // Projected ports do not exempt any physical purchase.
                    // No intermediate/cyclic missing key may escape this tail.
                    if (!terminal.contains(key)) return finish();
                    deficits.put(key, gap);
                }
            }
            if (funding.hasNext()) return false;
            result = GraphPlan.ownedRefill(proposal, proposal.steps(), proposal.recipes(), proposal.initialExact(), deficits,
                    deficits.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : original.result(), budget.nodes());
            return finish();
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            budget.failureDetail(failure);
            return finish();
        } finally { work += charges.add(budget, before); }
    }

    private long remaining(long before) { return Math.max(0, allowance - work - charges.pending(budget, before)); }

    private boolean finish() {
        done = true;
        budget.note("refill_terminal", "structural_witness=" + (result != null) + "; work=" + work);
        return true;
    }

    GraphPlan<K> result() { return result; }

    long takeResultCharge() {
        if (result == null) return 0;
        long bytes = resultBytes;
        memory -= bytes;
        resultBytes = 0;
        return bytes;
    }

    @Override public void close() {
        if (search != null) { search.close(); search = null; }
        if (replay != null) { replay.close(); replay = null; }
        if (restoring != null) { restoring.close(); restoring = null; }
        if (view != null) { view.close(); view = null; }
        budget.release(memory); memory = resultBytes = 0;
    }
}
