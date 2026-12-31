// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import org.cgse.core.CountPackingLpProjection.Frame;

/**
 * Private Boolean candidate search with a retained LP basis at each depth.
 * Numerical failures and exhausted branches never prove the face infeasible.
 * Only exact checks of every input row can publish a candidate.
 */
final class CountPackingLpSearch implements AutoCloseable {
    private final CountPackingLpProjection projection;
    private final PlanningBudget budget;
    private final int n, m, total;
    private long assignment, nodes, pivots, refusals, implications;
    private int depth;
    private enum RootPhase { COLD, PRIMAL, READY }
    private RootPhase root = RootPhase.COLD;
    private boolean complete, feasible, warm;

    static CountPackingLpSearch create(long[][] rows, long[] bounds, PlanningBudget budget) {
        var model = CountPackingLpProjection.create(rows, bounds, budget);
        return model == null ? null : new CountPackingLpSearch(model);
    }

    /** Takes ownership of one projected domain, including its paid root. */
    CountPackingLpSearch(CountPackingLpProjection projection) {
        this.projection = projection;
        budget = projection.budget;
        n = projection.n;
        m = projection.m;
        total = projection.total;
        complete = projection.empty;
    }

    boolean warm(CountPackingLpProjection.Root source) {
        if (root != RootPhase.COLD || complete || !projection.warm(source)) return false;
        root = RootPhase.READY;
        warm = true;
        return true;
    }

    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        if (depth < 0) { complete = true; return true; }
        var frame = projection.frame(depth);
        if (root != RootPhase.READY) {
            root = RootPhase.PRIMAL;
            long before = frame.pivots;
            int state = frame.primal();
            pivots += frame.pivots - before;
            if (state < 0) { refusals++; complete = true; return true; }
            if (state == 0) return false;
            root = RootPhase.READY;
            frame.newBox();
        }
        if (frame.branch >= 0) {
            if (frame.turn == 2) { depth--; return false; }
            boolean value = frame.turn++ == 0 ? frame.first : !frame.first;
            var child = projection.child(depth, frame.branch, value);
            if (child == null) { refusals++; depth--; return false; }
            depth++;
            return false;
        }
        int state = dual(frame);
        if (state < 0) { refusals++; depth--; return false; }
        if (state == 0) return false;
        nodes++;
        long fixed = frame.fixed;
        var box = projection.tighten(frame.cost, fixed, frame.ones);
        if (box == null) { depth--; return false; }
        // A priced implication changes this node's box. Reoptimize the retained
        // basis before branching or rounding; siblings inherit only their parent.
        if (box.fixed() != fixed) {
            projection.apply(frame, box);
            implications += Long.bitCount(box.fixed() ^ fixed);
            frame.newBox();
            return false;
        }
        int branch = -1; double nearest = 1;
        long mask = frame.ones;
        for (int i = 0; i < n; i++) {
            budget.check(); double value = frame.point[i];
            if (!Double.isFinite(value)) { refusals++; depth--; return false; }
            if ((frame.fixed & (1L << i)) != 0) continue;
            if (value >= 0.5) mask |= 1L << i;
            if (value > 1e-6 && value < 1 - 1e-6 && Math.abs(value - 0.5) < nearest) {
                nearest = Math.abs(value - 0.5); branch = i;
            }
        }
        if (projection.valid(mask)) { assignment = mask; feasible = complete = true; return true; }
        // Extra mixed rows need not belong to this numerical relaxation.
        // An integral LP point violating one is a declined proposal, not UNSAT.
        if (branch < 0) { refusals++; depth--; return false; }
        frame.branch = branch; frame.first = frame.point[branch] >= 0.5;
        return false;
    }

    private int dual(Frame frame) {
        int leave = -1; double violation = 1e-7, required = 0;
        budget.charge(m);
        for (int r = 0; r < m; r++) {
            int id = frame.basis[r];
            double low = id < n && (frame.fixed & (1L << id)) != 0 ? ((frame.ones & (1L << id)) != 0 ? 1 : 0) : 0;
            double high = id < n ? ((frame.fixed & (1L << id)) != 0 ? low : 1) : Double.POSITIVE_INFINITY;
            double need = frame.point[id] < low ? low - frame.point[id] : frame.point[id] > high ? high - frame.point[id] : 0;
            if (Math.abs(need) > violation && (!frame.bland || leave < 0 || id < frame.basis[leave])) {
                if (!frame.bland) violation = Math.abs(need);
                leave = r; required = need;
            }
        }
        if (leave < 0) return 1;
        if (!frame.distinctBasis()) return -1;
        int enter = -1; double best = Double.POSITIVE_INFINITY;
        budget.charge((total + 3L) / 4);
        for (int i = 0; i < total; i++) if (!frame.basic[i] && (i >= n || (frame.fixed & (1L << i)) == 0)) {
            double direction = i < n && frame.point[i] > 0.5 ? -1 : 1;
            double improve = -frame.tableau[leave][i] * direction * Math.signum(required);
            if (improve <= 1e-10) continue;
            double ratio = Math.max(0, -frame.cost[i] * direction) / improve;
            if (ratio < best - 1e-10) { best = ratio; enter = i; }
        }
        if (enter < 0) return -1;
        double delta = -required / frame.tableau[leave][enter];
        budget.charge(m + 1L);
        for (int r = 0; r < m; r++) frame.point[frame.basis[r]] -= frame.tableau[r][enter] * delta;
        frame.point[enter] += delta;
        frame.point[frame.basis[leave]] = Math.rint(frame.point[frame.basis[leave]]);
        if (!frame.pivot(leave, enter)) return -1;
        pivots++;
        return 0;
    }

    boolean feasible() { return feasible; }
    long assignment() {
        if (!feasible) throw new IllegalStateException("No LP candidate");
        return assignment;
    }
    String statistics() {
        return "nodes=" + nodes + "; pivots=" + pivots + "; refusals=" + refusals +
                "; implications=" + implications + "; narrow=" + projection.narrowBounds + "; wide=" + projection.wideBounds +
                "; price_builds=" + projection.priceBuilds + "; price_reuses=" + projection.priceReuses + "; warm=" + warm + "; witness=" + feasible;
    }

    @Override public void close() {
        complete = true;
        projection.close();
    }
}
