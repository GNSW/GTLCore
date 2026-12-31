// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/** Dense bounded primal steps shared by the price oracle and its Boolean subproblems.
 * This tableau orders candidate work only. Its status cannot prove infeasibility. */
class CountPackingTableau {
    final PlanningBudget budget;
    final int n, m;
    final double[][] tableau;
    final double[] point, cost;
    final int[] basis;
    final boolean[] basic;
    long pivots;

    private final int[] anchor;
    private final long[] upper;
    private long visits;
    boolean bland;

    CountPackingTableau(int columns, int rows, PlanningBudget budget) {
        this.budget = budget;
        n = columns; m = rows;
        tableau = new double[m][n + m]; point = new double[n + m]; cost = new double[n + m];
        basis = new int[m]; basic = new boolean[n + m];
        anchor = new int[m]; upper = new long[(n + 63) >>> 6];
    }

    final void newBox() {
        visits = 0;
        bland = false;
    }

    // Brent's cycle detector, scoped to one fixed box and pivot rule. A
    // bound flip keeps the basis but changes the nonbasic column status.
    // Try least-index pivots after a repeat. A repeated numerical state
    // even under that rule only abandons this candidate.
    final boolean distinctBasis() {
        boolean save = (visits & (visits + 1)) == 0;
        budget.operations(PlanningBudget.Operation.SCAN, 0, m);
        boolean same = visits != 0 && Arrays.equals(anchor, basis);
        if (same || save) {
            budget.operations(PlanningBudget.Operation.SCAN, 0, n);
            for (int word = 0; word < upper.length; word++) {
                long bits = 0;
                int first = word << 6;
                for (int j = first; j < first + Math.min(64, n - first); j++)
                    if (!basic[j] && point[j] > 0.5) bits |= 1L << j;
                same &= upper[word] == bits;
                if (save) upper[word] = bits;
            }
            if (save) System.arraycopy(basis, 0, anchor, 0, m);
        }
        visits++;
        if (!same) return true;
        if (bland) return false;
        bland = true;
        visits = 0;
        return true;
    }

    // -1 numerical decline, 0 another pivot is needed, 1 optimal.
    final int primal() {
        int enter = -1; double gain = 1e-8;
        budget.charge((n + m + 3L) / 4);
        for (int i = 0; i < n + m; i++) if (!basic[i]) {
            double improvement = point[i] > 0.5 ? -cost[i] : cost[i];
            if (improvement > gain) { enter = i; gain = improvement; if (bland) break; }
        }
        if (enter < 0) return 1;
        double direction = point[enter] > 0.5 ? -1 : 1;
        double delta = enter < n ? 1 : Double.POSITIVE_INFINITY; int leave = -1;
        budget.charge(m);
        for (int r = 0; r < m; r++) {
            double a = tableau[r][enter] * direction, x = point[basis[r]];
            double step = a > 1e-10 ? x / a : a < -1e-10 && basis[r] < n ? (1 - x) / -a : Double.POSITIVE_INFINITY;
            if (step < delta - 1e-9 || Math.abs(step - delta) <= 1e-9 && leave >= 0 && basis[r] < basis[leave]) {
                delta = Math.max(0, step); leave = r;
            }
        }
        if (!Double.isFinite(delta)) return -1;
        // Normalized primal profit is bounded by n. Only a move too
        // small to change it reliably can stay on a degenerate orbit.
        if (gain * delta > Math.ulp((double) n)) newBox();
        else if (!distinctBasis()) return -1;
        for (int r = 0; r < m; r++) point[basis[r]] -= tableau[r][enter] * direction * delta;
        point[enter] += direction * delta;
        if (leave < 0) return 0;
        int outgoing = basis[leave];
        point[outgoing] = outgoing < n && point[outgoing] > 0.5 ? 1 : 0;
        return pivot(leave, enter) ? 0 : -1;
    }

    final boolean pivot(int leave, int enter) {
        int outgoing = basis[leave];
        double pivot = tableau[leave][enter];
        if (!Double.isFinite(pivot) || Math.abs(pivot) < 1e-12) return false;
        // A complete pivot is the continuation boundary. Charge every row
        // before mutating it, with cancellation checks between rows.
        double[] row = tableau[leave];
        budget.charge((n + m + 3L) / 4);
        for (int i = 0; i < n + m; i++) row[i] /= pivot;
        // At most n slack columns can leave the basis. On tall tables
        // their contribution is much cheaper than repeatedly scanning
        // the whole identity block. Skip only literal zero entries.
        long changed = 0;
        int dense = n + m;
        if (m > n && m <= Long.SIZE) {
            budget.wordOperations(m, m);
            for (int i = 0; i < m; i++) if (row[n + i] != 0) changed |= 1L << i;
            if (2 * Long.bitCount(changed) < m) dense = n;
            else changed = 0;
        }
        long price = (dense + 2L * Long.bitCount(changed) + 3) / 4;
        for (int r = 0; r <= m; r++) if (r != leave) {
            double[] target = r == m ? cost : tableau[r];
            double a = target[enter];
            if (a == 0) { budget.wordOperations(0, 1); continue; }
            budget.charge(price);
            for (int i = 0; i < dense; i++) target[i] -= a * row[i];
            for (long bits = changed; bits != 0; bits &= bits - 1) {
                int i = n + Long.numberOfTrailingZeros(bits);
                target[i] -= a * row[i];
            }
        }
        pivots++;
        basic[outgoing] = false; basic[enter] = true; basis[leave] = enter;
        return true;
    }
}
