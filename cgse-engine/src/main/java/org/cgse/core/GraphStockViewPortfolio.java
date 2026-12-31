// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Demand views and their joint support advance on the same measured service clock. */
final class GraphStockViewPortfolio<K> implements AutoCloseable, PlanningBudget.Reclaimable {

    private final List<GraphStockViewWork<K>> views = new ArrayList<>();
    private final List<AnytimeQueue.Ticket> tickets = new ArrayList<>();
    private final PlanningBudget budget;
    private final AnytimeQueue queue;
    private final AnytimeQueue.Ticket support;
    private GraphSourceRanking<K> ranking;
    private GraphSourceRanking<K> localRanking;
    private GraphSourceRanking<K> quantitativeRanking;
    private GraphPlan<K> result;
    private int proposalView = -1;
    private long searchTicks;
    private boolean complete, active, ranked;
    private final GraphSupportNeighborhood<K> neighborhood;

    GraphStockViewPortfolio(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                            Set<K> external, Map<K, Long> seeds, Set<String> excluded, boolean preserve,
                            boolean force, CatalystPolicy policy, PlanningBudget budget, long started) {
        this.budget = budget;
        neighborhood = new GraphSupportNeighborhood<>(compiler, target, amount, stock, external, seeds, excluded, preserve, force, budget, started);
        queue = new AnytimeQueue(budget);
        support = queue.add("joint");
        for (int variant : new int[] { 0, 4, 5, 3, 2, 1, 8, 9 }) {
            addView(new GraphStockViewWork<>(compiler, target, amount,
                    stock, external, seeds, excluded, preserve, force, policy, budget, started, variant, () -> {
                        if (variant >= 8) {
                            if (quantitativeRanking == null) quantitativeRanking = GraphSourceRanking.createQuantitative(compiler, stock, external, target,
                                    force, budget);
                            return quantitativeRanking;
                        }
                        if (variant >= 4) {
                            if (localRanking == null) localRanking = GraphSourceRanking.createLocal(compiler, stock, external, target,
                                    force, budget);
                            return localRanking;
                        }
                        if (ranking == null) ranking = GraphSourceRanking.create(compiler, stock, external, target, force,
                                budget);
                        return ranking;
                    }).neighborhood(neighborhood));
            if (variant != 0) tickets.get(tickets.size() - 1).ready(false);
        }
    }

    private void addView(GraphStockViewWork<K> view) {
        tickets.add(queue.add(views.size()));
        views.add(view);
    }

    private void retire(int id) {
        tickets.get(id).finish();
        views.get(id).close();
    }

    void forward(PlanChannel<K> owner, PlanChannel.Scope scope) {
        neighborhood.forward(owner, scope);
    }

    boolean confirmedInfeasible() { return neighborhood.confirmedInfeasible(); }

    boolean step() {
        budget.checkpoint();
        if (complete || result != null) return true;
        support.ready(neighborhood.ready());
        var ticket = queue.select();
        if (ticket == null) return complete = true;
        active = true;
        long before = budget.threadSearchTicks();
        try (var turn = ticket.begin()) {
            if (ticket == support) {
                if (!neighborhood.step()) return false;
                if (neighborhood.confirmedInfeasible()) return complete = true;
                result = neighborhood.result();
                proposalView = -1;
                return result != null;
            }
            int id = (int) ticket.key();
            var view = views.get(id);
            boolean refined = view.refined();
            // A funded word may still owe a scan of the entire startup
            // catalog. Give that check one vote through nested queues.
            // Source changes and retries resume ordinary measured service.
            if (view.fundedStartupPending()) turn.focus();
            boolean finished = view.step();
            if (!ranked && (view.rankingUseful() || finished)) {
                ranked = true;
                for (int i = 1; i < tickets.size(); i++) tickets.get(i).ready(true);
            }
            var fork = view.takeFork();
            if (fork != null) addView(fork);
            if (!refined && view.refined()) turn.progress();
            if (!finished) return false;
            result = view.result();
            if (result == null) {
                retire(id);
                return false;
            }
            proposalView = id;
            return true;
        } finally {
            searchTicks = add(searchTicks, budget.threadSearchTicks() - before);
            active = false;
        }
    }

    GraphPlan<K> result() {
        return result;
    }

    GraphPlan<K> verifiedSupport() {
        return neighborhood.verifiedWitness();
    }

    int proposalView() {
        if (result == null || complete) throw new IllegalStateException("No candidate awaiting validation");
        return proposalView;
    }

    /** Work is already charged to the request; attribute it to the proposing frontier too. */
    void validationTicks(int view, long ticks) {
        if (ticks < 0) throw new IllegalArgumentException("Negative validation work");
        if (complete) return;
        searchTicks = add(searchTicks, ticks);
        (view >= 0 ? tickets.get(view) : support).account(ticks);
        if (view >= 0) views.get(view).validationTicks(ticks);
    }

    private static long add(long a, long b) {
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    void feedback(CandidateFeedback feedback) {
        if (result == null || complete) throw new IllegalStateException("No portfolio candidate awaiting validation");
        budget.checkpoint();
        budget.note("stock_view", "validation=" + feedback + "; view=" + proposalView + "; work=" + searchWork());
        if (feedback == CandidateFeedback.ACCEPTED) {
            close();
            return;
        }
        if (proposalView >= 0) views.get(proposalView).feedback(feedback);
        else neighborhood.rejectCandidate();
        result = null;
        proposalView = -1;
    }

    long searchWork() { return PlanningBudget.units(searchTicks); }

    IntegerCountSearch<K> takeFullSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                         Map<K, Long> seeds, Set<K> external, Set<String> excluded,
                                         boolean preserve, boolean force, PlanningBudget budget, long started,
                                         OrderProofs<K> proofs) {
        if (complete || active || result != null) return null;
        active = true;
        try {
            return neighborhood.takeFullSearch(compiler, target, amount, stock, seeds, external, excluded,
                    preserve, force, budget, started, proofs);
        } finally { active = false; }
    }

    /** Called only on the thread driving the sibling, before retrying the
     * reservation itself. Never retry a failed step or touch a live handoff. */
    @Override public void trim(long request, PlanningBudget.Pressure level) {
        if (complete || active) return;
        long need = budget.shortage(request);
        if (need <= 0) return;
        if (level == PlanningBudget.Pressure.RETIRE) {
            releaseOptionalViews(request);
            return;
        }
        boolean required = level == PlanningBudget.Pressure.CHECKPOINT;
        if (!required) {
            long pages = neighborhood.trimRankings(need);
            if (pages > 0) budget.note("stock_view", "reclaim_pages; bytes=" + pages);
        }
        if (reclaim(quantitativeRanking, request, required)) quantitativeRanking = null;
        if (reclaim(localRanking, request, required)) localRanking = null;
        if (reclaim(ranking, request, required)) ranking = null;
        if (required) for (int i = views.size() - 1; i >= 0 && budget.shortage(request) > 0; i--) {
            if (i != proposalView && views.get(i).compact())
                budget.note("stock_view", "reclaim_checkpoint; view=" + i);
        }
    }

    // Discard only fully reproducible work, and only if it would fund the request.
    private void releaseOptionalViews(long request) {
        long bytes = 0;
        for (int i = 0; i < views.size(); i++) if (i != proposalView) bytes += views.get(i).discardableBytes();
        if (bytes < budget.shortage(request)) return;
        while (budget.shortage(request) > 0) {
            int victim = -1;
            for (int i = 0; i < views.size(); i++) {
                var view = views.get(i);
                if (i == proposalView || view.discardableBytes() == 0) continue;
                if (victim < 0 || view.estimatedRepairCost() > views.get(victim).estimatedRepairCost()) victim = i;
            }
            if (victim < 0) break;
            retire(victim);
            budget.note("stock_view", "reclaim_scout; view=" + victim);
        }
    }

    private boolean reclaim(GraphSourceRanking<K> index, long request, boolean required) {
        if (index == null || budget.shortage(request) == 0) return false;
        if (!required) for (var view : views) if (view.uses(index)) return false;
        for (var view : views) view.detach(index);
        long bytes = index.retainedBytes();
        index.close();
        budget.note("stock_view", "reclaim_ranking; bytes=" + bytes);
        return true;
    }

    @Override
    public void close() {
        complete = true;
        for (var view : views) view.close();
        if (ranking != null) ranking.close();
        ranking = null;
        if (localRanking != null) localRanking.close();
        localRanking = null;
        if (quantitativeRanking != null) quantitativeRanking.close();
        quantitativeRanking = null;
        neighborhood.close();
    }
}
