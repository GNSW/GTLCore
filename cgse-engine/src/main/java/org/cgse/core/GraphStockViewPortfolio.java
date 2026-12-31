// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bounded, retained demand views; each source heuristic gets a turn. */
final class GraphStockViewPortfolio<K> implements AutoCloseable {

    private final List<GraphStockViewWork<K>> views = new ArrayList<>();
    private final java.util.BitSet done = new java.util.BitSet();
    private final PlanningBudget budget;
    private final long allowance, continuationAllowance;
    private GraphSourceRanking<K> ranking;
    private GraphSourceRanking<K> localRanking;
    private GraphSourceRanking<K> quantitativeRanking;
    private GraphPlan<K> result;
    private int proposalView = -1;
    private final Family original = new Family(false), quantitative = new Family(true);
    private Family selected = original;
    private long searchTicks, until;
    private boolean continuing, paused, complete;
    private final GraphSupportNeighborhood<K> neighborhood;
    private boolean jointActive, jointTried, viewsComplete;
    private final java.util.function.IntFunction<GraphStockViewWork<K>> viewFactory;
    private boolean quantitativeAdded;
    private int pausedMissingKeys = Integer.MAX_VALUE;

    GraphStockViewPortfolio(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                            Set<K> external, Map<K, Long> seeds, Set<String> excluded, boolean preserve,
                            boolean force, CatalystPolicy policy, PlanningBudget budget, long started) {
        this.budget = budget;
        neighborhood = new GraphSupportNeighborhood<>(compiler, target, amount, stock, external, seeds, excluded, preserve, force, budget, started);
        allowance = Math.min(4_194_304, budget.remainingWork() / 4);
        continuationAllowance = Math.min(8_388_608, budget.remainingWork() / 2);
        until = allowance;
        viewFactory = variant -> new GraphStockViewWork<>(compiler, target, amount,
                stock, external, seeds, excluded, preserve, force, policy, budget, started, variant, () -> {
                    if (variant >= 8) {
                        if (quantitativeRanking == null) quantitativeRanking = GraphSourceRanking.createQuantitative(compiler, stock, external, target,
                                force, budget, Math.max(0, until - searchWork()));
                        return quantitativeRanking;
                    }
                    if (variant >= 4) {
                        if (localRanking == null) localRanking = GraphSourceRanking.createLocal(compiler, stock, external, target,
                                force, budget, Math.max(0, until - searchWork()));
                        return localRanking;
                    }
                    if (ranking == null) ranking = GraphSourceRanking.create(compiler, stock, external, target, force,
                            budget, Math.max(0, until - searchWork()));
                    return ranking;
                }).neighborhood(neighborhood);
        for (int variant : new int[] { 0, 4, 5, 3, 2, 1 }) views.add(viewFactory.apply(variant));
        original.live = views.size();
    }

    void forward(PlanChannel<K> owner, PlanChannel.Scope scope) {
        neighborhood.forward(owner, scope);
    }

    boolean confirmedInfeasible() { return neighborhood.confirmedInfeasible(); }

    boolean step() {
        budget.checkpoint();
        if (complete || paused || result != null) return true;
        if (jointActive) {
            long before = budget.threadSearchTicks();
            try {
                if (!neighborhood.step()) return false;
                jointActive = false;
                if (neighborhood.confirmedInfeasible()) return complete = true;
                result = neighborhood.result();
                if (result != null) {
                    proposalView = -1;
                    return true;
                }
            } finally {
                searchTicks += budget.threadSearchTicks() - before;
            }
        }
        if (searchWork() >= until || viewsComplete) {
            if (!jointTried) {
                jointTried = true;
                if (neighborhood.beginTurn(Math.min(262144, budget.remainingWork() / 16))) {
                    jointActive = true;
                    return false;
                }
            }
            if (viewsComplete) {
                if (addQuantitativeViews()) return false;
                if (neighborhood.retained()) pause();
                else complete = true;
                return true;
            }
            int live = 0;
            boolean refined = false;
            for (int i = 0; i < views.size(); i++) if (!done.get(i)) {
                live++;
                refined |= views.get(i).refined();
            }
            // When the other source views have finished, let an advancing
            // demand boundary use their remaining share instead of discarding
            // a nearly completed witness at an arbitrary portfolio cutoff.
            if (!continuing && live == 1 && refined && searchWork() < continuationAllowance) {
                continuing = true;
                until = continuationAllowance;
                budget.note("stock_view", "continue_refined_frontier; work=" + searchWork());
            } else {
                // A local quota hands control back; it is not exhaustion of
                // these source choices. Pause only between complete steps so
                // partial graph construction and repair retain their state.
                pause();
                return true;
            }
        }
        int active = selected.active;
        var view = views.get(active);
        boolean sampling = (!quantitativeAdded || selected == quantitative) && !view.sampled();
        long before = budget.threadSearchTicks();
        try {
            boolean finished = view.step();
            var fork = view.takeFork();
            if (fork != null) {
                views.add(fork);
                if (fork.quantitative()) quantitative.live++;
                else original.live++;
            }
            if (finished) {
                result = view.result();
                if (result != null) {
                    proposalView = active;
                    return true;
                }
                done.set(active);
                selected.live--;
                view.close();
            }
        } finally {
            long ticks = budget.threadSearchTicks() - before;
            searchTicks += ticks;
            selected.ticks += ticks;
            selected.turnTicks += ticks;
        }
        // Newly admitted source heuristics share an exploration allowance.
        // Observed refinement may earn additional turns, bounded by charged
        // work so an established continuation keeps running. Once the original
        // views finish, the new family can use the entire remainder.
        // Probe both families before allowing one to spend the entire
        // first grant on retries. Keep its cursor and partial repairs.
        if (done.get(active) || PlanningBudget.units(selected.turnTicks) >= 32_768 || sampling && view.sampled()) {
            selected.next();
            if (addQuantitativeViews()) return false;
            if (original.live == 0 && quantitative.live == 0) {
                viewsComplete = true;
                return false;
            }
            selected = quantitative.live > 0 && (original.live == 0 || quantitative.ticks < original.ticks / 8 || quantitativePromising()) ?
                    quantitative : original;
            return false;
        }
        return false;
    }

    /**
     * Exploration has a guaranteed small share, but a productive new family
     * must not stay confined to it while older views expand increasingly costly
     * branches. Compare observed repair costs after refinement, and stop granting
     * extra turns once charged work catches up with the still-live original
     * family. An atomic step may overshoot; the shared hard budget still applies.
     * These estimates select a turn; they cannot discard a source or prove that
     * the lower-cost proposal is executable.
     */
    private boolean quantitativePromising() {
        if (quantitative.ticks >= original.ticks) return false;
        double originalCost = Double.POSITIVE_INFINITY, quantitativeCost = Double.POSITIVE_INFINITY;
        for (int i = 0; i < views.size(); i++) if (!done.get(i) && views.get(i).refined()) {
            var view = views.get(i);
            if (view.quantitative()) quantitativeCost = Math.min(quantitativeCost, view.estimatedRepairCost());
            else originalCost = Math.min(originalCost, view.estimatedRepairCost());
        }
        return quantitativeCost < originalCost;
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
    void validationWork(int view, long used) {
        if (used < 0) throw new IllegalArgumentException("Negative validation work");
        validationTicks(view, used > Long.MAX_VALUE / PlanningBudget.WORK_SCALE ?
                Long.MAX_VALUE : used * PlanningBudget.WORK_SCALE);
    }

    void validationTicks(int view, long ticks) {
        if (ticks < 0) throw new IllegalArgumentException("Negative validation work");
        if (complete) return;
        // Both families spend the parent grant, including the validator.
        // Feedback chooses who runs next; it cannot refund this turn.
        searchTicks = add(searchTicks, ticks);
        if (view >= 0) {
            var source = views.get(view);
            Family family = source.quantitative() ? quantitative : original;
            family.ticks = add(family.ticks, ticks);
            // Feedback can already have rotated the cursor. Never charge its
            // successor's turn for the previous witness's final validation.
            if (result != null && proposalView == view) family.turnTicks = add(family.turnTicks, ticks);
            source.validationTicks(ticks);
        }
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
        if (proposalView >= 0) {
            views.get(proposalView).feedback(feedback);
            // The rejected view retains its repair state; its siblings also
            // retain their turns. A proposal is not portfolio completion.
            selected.next();
            selected = quantitative.live > 0 && (original.live == 0 || quantitative.ticks < original.ticks / 8) ?
                    quantitative : original;
        } else neighborhood.rejectCandidate();
        result = null;
        proposalView = -1;
    }

    boolean paused() {
        return paused;
    }

    long searchWork() { return PlanningBudget.units(searchTicks); }

    IntegerCountSearch<K> takeFullSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                         Map<K, Long> seeds, Set<K> external, Set<String> excluded,
                                         boolean preserve, boolean force, PlanningBudget budget, long started,
                                         OrderProofs<K> proofs) {
        if (!paused || complete || jointActive || result != null) return null;
        return neighborhood.takeFullSearch(compiler, target, amount, stock, seeds, external, excluded,
                preserve, force, budget, started, proofs);
    }

    int missingKeys() {
        return pausedMissingKeys;
    }

    private void pause() {
        paused = true;
        pausedMissingKeys = Integer.MAX_VALUE;
        for (int i = 0; i < views.size(); i++)
            if (!done.get(i)) pausedMissingKeys = Math.min(pausedMissingKeys, views.get(i).missingKeys());
    }

    void resume(long quota) {
        if (!paused || complete || quota <= 0) throw new IllegalStateException("No paused stock frontier");
        long extra = Math.min(quota, budget.remainingWork());
        // A sibling may have spent the last unit since this view paused.
        // Never reactivate with until == searchWork(): the owner can pick
        // the same paused view forever before publishing its verified bill.
        if (extra == 0) budget.requireSearchRoom();
        until = add(searchWork(), extra);
        continuing = true;
        paused = false;
        jointTried = false;
        addQuantitativeViews();
        budget.note("stock_view", "resume_retained_frontier; work=" + searchWork() + "; quota=" + extra);
    }

    private boolean addQuantitativeViews() {
        if (quantitativeAdded) return false;
        quantitativeAdded = true;
        quantitative.active = views.size();
        quantitative.fairCursor = quantitative.active;
        quantitative.live = 2;
        views.add(viewFactory.apply(8));
        views.add(viewFactory.apply(9));
        viewsComplete = false;
        selected = quantitative;
        budget.note("stock_view", "quantity_views_after_initial_scout; work=" + searchWork());
        return true;
    }

    /** Independent fair cursors keep new views from reordering old continuations. */
    private final class Family {

        private final boolean quantity;
        private int active, fairCursor, dispatches, live;
        private long ticks, turnTicks;

        private Family(boolean quantity) {
            this.quantity = quantity;
        }

        private boolean eligible(int i) {
            return !done.get(i) && views.get(i).quantitative() == quantity;
        }

        private void next() {
            turnTicks = 0;
            if (live == 0) return;
            int fair = -1;
            for (int next = 1; next <= views.size(); next++) {
                int candidate = (fairCursor + next) % views.size();
                if (eligible(candidate)) {
                    fair = candidate;
                    break;
                }
            }
            if (fair < 0) throw new IllegalStateException("Missing live source view");
            boolean sampled = true;
            for (int i = 0; i < views.size(); i++) if (eligible(i) && !views.get(i).sampled()) sampled = false;
            int preferred = fair;
            if (sampled && ++dispatches % 4 != 0) {
                for (int i = 0; i < views.size(); i++) if (eligible(i) &&
                        views.get(i).estimatedRepairCost() < views.get(preferred).estimatedRepairCost())
                    preferred = i;
            }
            if (preferred == fair) fairCursor = fair;
            active = preferred;
        }
    }

    @Override
    public void close() {
        complete = true;
        paused = false;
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
