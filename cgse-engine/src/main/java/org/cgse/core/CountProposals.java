// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Stock and bounded or open purchases share the same primal producers.
 * Each producer gets a private overlay on the same sparse rows. Startup
 * adjustments cannot change another producer's constraints. Only the
 * enclosing order or purchase box can certify proposals and own proofs.
 */
final class CountProposals<K> implements AutoCloseable {
    private final AnytimeQueue queue;
    private final PlanningBudget budget;
    private final AnytimeQueue.Ticket demand;
    private Supplier<RecipeCountModel<K>> compile;
    private RecipeCountModel<K> rows;
    private CountDemandSearch<K> amounts;
    private CountCyclicStockSearch<K> cycles;
    private AllocationSearch.Candidate<K> assembly;
    private GraphPlan<K> result;

    CountProposals(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> supplied,
                   Set<K> physical, Map<K, Long> seeds, Set<String> excluded, boolean preserve,
                   boolean force, boolean cyclic, PlanningBudget budget, long started) {
        this.budget = budget;
        queue = new AnytimeQueue(budget);
        compile = () -> physical == null ?
                RecipeCountModel.create(compiler, target, amount, stock, seeds, supplied, excluded, force, budget) :
                RecipeCountModel.terminalProposal(compiler, target, amount, stock, seeds, supplied, excluded, force, budget);
        amounts = new CountDemandSearch<>(compiler, target, amount, stock, supplied, seeds, excluded,
                preserve, force, budget, started);
        if (physical != null) amounts.terminalBoundary(physical);
        demand = queue.add(amounts);
        if (cyclic && compiler.mode() == GraphMode.FULL) {
            cycles = new CountCyclicStockSearch<>(compiler, target, amount, stock, supplied, seeds, excluded,
                    preserve, force, budget, started);
            if (physical != null) cycles.terminalBoundary(physical, null);
            queue.add(cycles);
        }
    }

    boolean step() {
        if (compile != null) {
            rows = compile.get();
            compile = null;
            if (rows == null) return true;
            amounts.shareRows(rows);
            if (cycles != null) cycles.borrow(rows);
            return false;
        }
        if (result != null || rows == null) return true;
        var lane = queue.select();
        if (lane == null) return true;
        try (var turn = lane.begin()) {
            budget.dispatch();
            if (lane == demand) {
                if (!amounts.step()) return false;
                result = amounts.result();
                if (result != null) assembly = amounts.assembly();
                else { amounts.close(); amounts = null; }
            } else {
                if (!cycles.step()) return false;
                result = cycles.result();
                if (result != null) assembly = cycles.assembly();
                else {
                    if (cycles.openingBlocked() && amounts != null) {
                        // Only this shared domain is exhausted. No physical word
                        // can satisfy the other projection in this box either.
                        demand.finish();
                        amounts.close();
                        amounts = null;
                    }
                    cycles.close(); cycles = null;
                }
            }
            lane.finish();
        }
        return result != null || amounts == null && cycles == null;
    }

    boolean reordering() { return amounts != null && amounts.reordering() && cycles == null; }

    GraphPlan<K> result() { return result; }
    AllocationSearch.Candidate<K> assembly() { return assembly; }

    @Override public void close() {
        compile = null;
        if (amounts != null) { amounts.close(); amounts = null; }
        if (cycles != null) { cycles.close(); cycles = null; }
        if (rows != null) { rows.close(); rows = null; }
    }
}
