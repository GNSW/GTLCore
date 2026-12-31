// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Retained Boolean LP/LCG search with its own reversible coordinate snapshot. */
final class CountLpSearch implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final PlanningBudget budget;
    private final CountCanonicalModel canonical;
    private final CountLcg search;
    private final CountReduction.Coordinates coordinates;
    private final int[] column;
    private BigInteger[] counts;
    private long memory, work, until, sliceStarted;
    private boolean complete, coreInfeasible;
    private final long progressLimit;
    private long lastCuts;
    private int idleProgressTurns;
    private boolean progressFinished;
    private CountModelViews.View sharingView;
    private CountFactCursor publishedCuts = new CountFactCursor();
    private CountLpProximity proximity;
    private boolean proximityTried;
    private boolean pricedProximityTried;
    private long pricedAfter = Long.MAX_VALUE;
    private long proximityWork;
    private CountLpCoreSearch core;
    private long coreAfter = Long.MAX_VALUE;

    private CountLpSearch(PlanningBudget budget, CountCanonicalModel canonical, CountLcg search,
                          CountReduction.Coordinates coordinates, int[] representatives, long memory) {
        this.budget = budget;
        this.canonical = canonical;
        this.search = search;
        this.coordinates = coordinates;
        // Compile the two permutations once. The cost of lifting one
        // Boolean point belongs to the scout, not to the result reader.
        int[] order = canonical.order();
        int[] inverse = new int[order.length];
        for (int j = 0; j < order.length; j++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            inverse[order[j]] = j;
        }
        column = new int[coordinates.roots().size()];
        for (int i = 0; i < column.length; i++) {
            budget.check();
            int root = coordinates.roots().get(i);
            column[i] = root < 0 ? -1 : inverse[Arrays.binarySearch(representatives, root)];
        }
        this.memory = memory;
        long remaining = budget.remainingWork();
        // This is the first visit, not ownership of the root search budget.
        // Keep the LP basis/LCG frontier for later turns while the remaining
        // representations and finite-domain specialists get their first visit.
        until = Math.min(262144, remaining / 4);
        // One frontier-owned opportunity, never renewed on a parent resume.
        // Preferential LP work is capped at half of the entrance allowance:
        // productive cuts must still leave room for complementary candidates.
        // Ordinary steps and sharing continue to charge the same request.
        progressLimit = remaining / 2;
    }

    static CountLpSearch create(CountReduction reduction, int originalVariables, PlanningBudget budget) {
        int variables = reduction.variables();
        var original = reduction.rows();
        if (variables < 2 || variables > 128 || original.size() > 512 || originalVariables < variables) return null;
        long preparationStarted = budget.threadTicks();
        long preparationLimit = Math.min(65536, budget.remainingWork() / 16);
        if (preparationLimit < 1024) return null;
        long bytes = 4096L + 256L * variables + 128L * original.size() + 96L * originalVariables;
        if (!budget.tryReserve(bytes)) return null;
        CountCanonicalModel canonical = null;
        CountLcg search = null;
        try {
            BigInteger[] lower = reduction.lower(), upper = reduction.upper();
            for (int i = 0; i < variables; i++) {
                budget.check();
                if (lower[i].signum() < 0 || upper[i] == null || upper[i].compareTo(BigInteger.ONE) > 0) return null;
            }
            var source = new ArrayList<ExactLinearProgram.Constraint>();
            int[] degrees = new int[variables];
            boolean weighted = false;
            for (var row : original) {
                if (row.upper().bitLength() > 1024) return null;
                BigInteger maximum = BigInteger.ZERO;
                int free = 0;
                boolean rowWeighted = false;
                for (var term : row.terms().entrySet()) {
                    if (budget.workSince(preparationStarted) >= preparationLimit) return null;
                    budget.check();
                    int id = term.getKey();
                    if (term.getValue().bitLength() > 1024) return null;
                    BigInteger endpoint = term.getValue().signum() > 0 ? upper[id] : lower[id];
                    if (endpoint.signum() != 0) maximum = maximum.add(term.getValue());
                    if (!lower[id].equals(upper[id])) {
                        free++;
                        rowWeighted |= term.getValue().abs().compareTo(BigInteger.ONE) > 0;
                    }
                }
                // Domain-tautological rows need not be copied into every LP.
                if (maximum.compareTo(row.upper()) <= 0) continue;
                source.add(row);
                if (free > 1) {
                    weighted |= rowWeighted;
                    for (int id : row.terms().keySet()) if (!lower[id].equals(upper[id])) degrees[id]++;
                }
            }
            int overlap = 0;
            for (int degree : degrees) if (degree > 1) overlap++;
            long estimate = (variables + 2L) * (source.size() + variables + 2L);
            // Prefer this route for intersecting weighted choices. Pure unit
            // structure and isolated rows retain the cheaper existing solvers.
            if (!weighted || overlap < 2 || budget.remainingWork() < Math.max(16384L, 8 * estimate)) return null;
            canonical = CountCanonicalModel.create(source, lower, upper, budget);
            if (canonical == null) canonical = CountCanonicalModel.unchanged(source, lower, upper, budget);
            if (canonical == null) return null;
            var coordinates = reduction.coordinates();
            if (coordinates.roots().size() != originalVariables) throw new IllegalArgumentException("Coordinate length mismatch");
            search = new CountLcg(canonical.rows(), canonical.lower(), canonical.upper(), budget,
                    Math.min(262144, budget.remainingWork() / 4)).learnedRelaxation();
            if (!search.learnedRelaxationEnabled()) return null;
            var result = new CountLpSearch(budget, canonical, search, coordinates, reduction.representatives(), bytes);
            canonical = null;
            search = null;
            bytes = 0;
            budget.note("count_lp_search", "weighted_overlap; variables=" + variables + "; rows=" + source.size());
            return result;
        } finally {
            if (search != null) search.close();
            if (canonical != null) canonical.close();
            budget.release(bytes);
        }
    }

    boolean step() {
        if (complete || work >= until) return true;
        long before = budget.threadTicks();
        boolean proximityVisit = false;
        try {
            if (proximity != null && (!pricedProximityTried || work >= pricedAfter)) {
                proximityVisit = true;
                if (!proximity.step()) return false;
                accept(proximity.counts());
                proximity.close();
                proximity = null;
                if (counts != null) return complete = true;
                // Only the owner of the original request-wide scout may extend
                // it. Preserve the shallow opportunity before trying the LP
                // aggregate's cheaper, deeper changes; never regrant on resume.
                if (!pricedProximityTried) {
                    pricedProximityTried = true;
                    // Retain this LP point, but leave the rest of the initial
                    // LP sample available for a cheap proof/witness. Spending
                    // the deeper neighborhood here could park that proof and
                    // dispatch millions of work to unrelated scouts first.
                    pricedAfter = until;
                    proximity = CountLpProximity.createPriced(canonical.rows(), canonical.lower(), canonical.upper(),
                            search.relaxationPoint(), search.relaxationPreference(), budget);
                }
                return false;
            }
            if (core != null && work >= coreAfter) {
                proximityVisit = true;
                if (!core.step()) return false;
                accept(core.counts());
                coreInfeasible = core.infeasible();
                core.close();
                core = null;
                if (coreInfeasible || counts != null) return complete = true;
                return false;
            }
            if (!proximityTried && search.relaxationPoint() != null) {
                proximityVisit = true;
                proximityTried = true;
                proximity = CountLpProximity.create(canonical.rows(), canonical.lower(), canonical.upper(),
                        search.relaxationPoint(), search.relaxationPreference(), budget);
                if (proximity != null && !budget.claimLpProximity()) {
                    proximity.close();
                    proximity = null;
                }
                core = CountLpCoreSearch.create(canonical.rows(), canonical.lower(), canonical.upper(),
                        search.relaxationPoint(), search.relaxationPreference(), budget);
                if (core != null && !budget.claimLpCore()) { core.close(); core = null; }
                // Keep the initial LP proof/witness sample ahead of the larger
                // candidate core, just as for the price-ordered neighborhood.
                coreAfter = until;
                return false;
            }
            if (!search.stepWithin(until - work)) return false;
            complete = !search.paused();
            if (complete) accept(search.counts());
            return true;
        } finally {
            long spent = charges.add(budget, before);
            work += spent;
            if (proximityVisit) proximityWork += spent;
        }
    }

    private long progressRemaining() {
        // The candidate scout has its own small request-wide cap. Its work is
        // charged globally and in every visit, but must not also consume the
        // productive LP frontier's separate preferential-search allowance.
        return progressFinished ? 0 : progressLimit - (work - proximityWork);
    }

    /** Extend a completed sample only while it is producing certified new cuts. */
    boolean continueOnCuts() {
        long remaining = progressRemaining();
        if (!retained() || remaining <= 0) return false;
        if (search.paused() && search.relaxationMinimum() > remaining) {
            progressFinished = true;
            return false;
        }
        // Finish the root and its bounded neighborhoods. A pending child
        // keeps its basis on ordinary rotation, but only useful cuts can
        // earn it preferential service.
        if (search.pendingRootRelaxation() || proximity != null && !proximity.complete() ||
                core != null && !core.complete()) {
            resumePriority(remaining);
            return true;
        }
        long cuts = search.cutProgress();
        if (cuts > lastCuts) idleProgressTurns = 0;
        else idleProgressTurns++;
        lastCuts = cuts;
        // A short dry interval is normal while learned cuts propagate. Stop
        // the preferential run after four completed samples without a new cut.
        if (cuts == 0 || idleProgressTurns >= 4) {
            progressFinished = true;
            return false;
        }
        resumePriority(remaining);
        return true;
    }

    // Protect the initial sample and its cut-driven continuation. Only
    // compare cumulative service when ordinary alternation has taken over.
    long ordinaryService() { return progressRemaining() <= 0 ? work : 0; }

    boolean retained() {
        return !complete;
    }

    String activeStrategy() {
        if (core != null && work >= coreAfter && proximity == null) return "count_lp_core";
        return proximity == null || pricedProximityTried && work < pricedAfter ? "count_lp_lcg" : "count_lp_proximity";
    }

    void shareRows() {
        search.shareRows();
    }

    // Keep the solver's own inverse. Its writer and any blocked cut
    // belong only to the old view pool, even for equal-looking domains.
    void detachView() {
        sharingView = null;
        publishedCuts = null;
    }

    void publishCuts(CountModelViews models, CountReduction reduction) {
        if (models == null || publishedCuts == null) return;
        var cuts = search.sharedRows();
        if (!publishedCuts.ready(cuts.size(), budget)) return;
        if (sharingView == null) sharingView = models.registerLp(reduction, canonical);
        models.publishCuts(sharingView, cuts, publishedCuts, this);
    }

    void resume(long allowance) {
        if (!retained() || allowance <= 0) throw new IllegalStateException("No retained LP search");
        sliceStarted = work;
        // A replacement before the first visit sets the initial grant.
        long previous = work == 0 && !search.paused() ? 0 : until;
        until = CountPortfolioPolicy.extendTurn(previous, work, allowance, budget.remainingWork());
    }

    private void resumePriority(long remaining) {
        resume(262144);
        until = work + Math.min(until - work, remaining);
    }

    /** Owned effort since the last handoff, excluding work in other frontiers. */
    long sliceWork() {
        return work - sliceStarted;
    }

    boolean infeasible() {
        return coreInfeasible || search.infeasible();
    }

    // All three private searches check this exact canonical domain.
    // The LCG arm exports consequences but imports no restrictions.
    // Its siblings need not pay for a second LCG pass over the rows.
    // A count assignment still requires physical scheduling and replay.
    private void accept(BigInteger[] point) {
        if (point == null) return;
        var result = coordinates.offsets().toArray(BigInteger[]::new);
        for (int i = 0; i < column.length; i++) {
            int j = column[i];
            if (j >= 0 && point[j].signum() != 0) result[i] = result[i].add(coordinates.factors().get(i));
        }
        counts = result;
    }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public void close() {
        if (core != null) core.close();
        core = null;
        if (proximity != null) proximity.close();
        proximity = null;
        search.close();
        canonical.close();
        budget.release(memory);
        memory = 0;
    }
}
