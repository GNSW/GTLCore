// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Retained Boolean LP/LCG search with its own reversible coordinate snapshot. */
final class CountLpSearch implements AutoCloseable {
    private final PlanningBudget budget;
    private final CountCanonicalModel canonical;
    private final CountLcg search;
    private final CountReduction.Coordinates coordinates;
    private final int[] column;
    private final boolean singleWord;
    private BigInteger[] counts;
    private final AnytimeQueue queue;
    private AnytimeQueue.Ticket near, wide;
    private long memory;
    private boolean complete, coreInfeasible;
    private CountModelViews.View sharingView;
    private CountFactCursor publishedCuts = new CountFactCursor();
    private CountLpProximity proximity;
    private boolean priced;
    private CountLpCoreSearch core;

    private CountLpSearch(PlanningBudget budget, CountCanonicalModel canonical, CountLcg search,
                          CountReduction.Coordinates coordinates, int[] representatives, long memory) {
        this.budget = budget;
        this.canonical = canonical;
        this.search = search;
        this.coordinates = coordinates;
        // Compile the two permutations once. The cost of lifting one
        // Boolean point belongs to the scout, not to the result reader.
        int[] order = canonical.order();
        singleWord = order.length <= Long.SIZE;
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
        queue = new AnytimeQueue(budget);
        queue.add(CountLcg.class);
    }

    static CountLpSearch create(CountReduction reduction, int originalVariables, PlanningBudget budget) {
        int variables = reduction.variables();
        var original = reduction.rows();
        if (variables < 2 || originalVariables < variables) return null;
        long bytes = 4096L + 256L * variables + 128L * original.size() + 96L * originalVariables;
        if (!budget.tryReserveAfterCache(bytes)) return null;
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
                if (!CountLpProjection.finite(row.upper())) return null;
                BigInteger maximum = BigInteger.ZERO;
                int free = 0;
                boolean rowWeighted = false;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    int id = term.getKey();
                    if (!CountLpProjection.finite(term.getValue())) return null;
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
                    budget.wordOperations(0, row.terms().size());
                    for (int id : row.terms().keySet()) if (!lower[id].equals(upper[id])) degrees[id]++;
                }
            }
            int overlap = 0;
            for (int degree : degrees) if (degree > 1) overlap++;
            // Prefer this route for intersecting weighted choices. Pure unit
            // structure and isolated rows retain the cheaper existing solvers.
            if (!weighted || overlap < 2) return null;
            canonical = CountCanonicalModel.create(source, lower, upper, budget);
            if (canonical == null) canonical = CountCanonicalModel.unchanged(source, lower, upper, budget);
            if (canonical == null) return null;
            var coordinates = reduction.coordinates();
            if (coordinates.roots().size() != originalVariables) throw new IllegalArgumentException("Coordinate length mismatch");
            search = new CountLcg(canonical.rows(), canonical.lower(), canonical.upper(), budget).learnedRelaxation();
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
        if (complete) return true;
        budget.checkpoint();
        var choice = queue.select();
        try (var turn = choice.begin()) {
            if (choice == near) return stepProximity();
            if (choice == wide) return stepCore();
            // A single-word Boolean box can be covered by the exact prefix.
            // On wider boxes keep normal service for the competing repair lanes.
            if (singleWord && !search.exploredBox()) turn.focus();
            if (search.step()) {
                accept(search.counts());
                return complete = true;
            }
            if (near == null && search.relaxationPoint() != null) {
                // Each optional neighborhood pays its own conversion and
                // enumeration costs. Only the unrestricted arm imports rows.
                near = queue.add(CountLpProximity.class);
                wide = queue.add(CountLpCoreSearch.class);
                turn.progress();
            }
            return false;
        }
    }

    private boolean stepProximity() {
        if (proximity == null) {
            proximity = priced
                    ? CountLpProximity.createPriced(canonical.rows(), canonical.lower(), canonical.upper(),
                            search.relaxationPoint(), search.relaxationPreference(), budget)
                    : CountLpProximity.create(canonical.rows(), canonical.lower(), canonical.upper(),
                            search.relaxationPoint(), search.relaxationPreference(), budget);
            if (proximity == null) {
                // A price restriction can eliminate enough coordinates for
                // the next index to fit even when the ordinary one could not.
                if (priced || search.relaxationPreference() == null) near.finish();
                priced = true;
                return false;
            }
        }
        if (!proximity.step()) return false;
        accept(proximity.counts());
        proximity.close();
        proximity = null;
        if (priced) near.finish();
        priced = true;
        return complete = counts != null;
    }

    private boolean stepCore() {
        if (core == null) {
            core = CountLpCoreSearch.create(canonical.rows(), canonical.lower(), canonical.upper(),
                    search.relaxationPoint(), search.relaxationPreference(), budget);
            if (core == null) { wide.finish(); return false; }
        }
        if (!core.step()) return false;
        accept(core.counts());
        coreInfeasible = core.infeasible();
        core.close();
        core = null;
        wide.finish();
        return complete = coreInfeasible || counts != null;
    }

    boolean retained() { return !complete; }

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
