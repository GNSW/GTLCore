// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static org.cgse.core.CountLpProjection.finite;
import static org.cgse.core.CountLpProjection.bounded;

/** Bounded integer LP proposals on complete sparse row supports, never a numerical proof. */
final class CountIntegerLpLearning implements AutoCloseable {

    private final CountLpLearning.Session numerical = new CountLpLearning.Session(true);
    private PlanningBudget budget;
    private List<ExactLinearProgram.Constraint> sources = List.of(), projected = List.of();
    private int[] columns = new int[0], rowIds = new int[0];
    private BitSet blocked;
    private int variables;
    private long memory, builds, hits;

    /** The numerical kernel needs a complete bounded row, not finite
     * bounds on unrelated variables. Return the row we actually inspected;
     * a missed or interrupted scan has no proof meaning. */
    static int support(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                       PlanningBudget budget) {
        if (low.length != high.length || low.length < 2) return -1;
        for (int r = 0; r < rows.size(); r++) {
            budget.check();
            var row = rows.get(r);
            if (row.terms().size() > 1 && support(row, low, high, budget, null) == Support.INTEGER) return r;
        }
        return -1;
    }

    private enum Support { NONE, BOUNDED, WEIGHTED, INTEGER }

    private static Support support(ExactLinearProgram.Constraint row, BigInteger[] low, BigInteger[] high,
                                   PlanningBudget budget, BitSet blocked) {
        if (row.terms().isEmpty() || !finite(row.upper())) return Support.NONE;
        boolean integer = false, weighted = false;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            if (id < 0 || id >= low.length || !finite(term.getValue())) return Support.NONE;
            if (!bounded(low[id], high[id])) {
                // One missing endpoint keeps the entire row out of the projection.
                if (blocked != null) blocked.set(id);
                return Support.NONE;
            }
            if (!low[id].equals(high[id])) {
                integer |= !IntegerBounds.binary(low[id], high[id]);
                weighted |= term.getValue().abs().compareTo(BigInteger.ONE) > 0;
            }
        }
        return !weighted ? Support.BOUNDED : integer ? Support.INTEGER : Support.WEIGHTED;
    }

    CountLpLearning.Result solve(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                                 int focus, PlanningBudget budget) {
        if (this.budget != budget) {
            close();
            this.budget = budget;
        }
        if (low.length != high.length) { clearKernel(); return null; }
        try {
            if (!matches(rows, low, high, focus)) {
                clearKernel();
                if (!prepare(rows, low, high, focus)) return null;
            } else hits++;
            var lower = new BigInteger[columns.length];
            var upper = new BigInteger[columns.length];
            for (int i = 0; i < columns.length; i++) {
                budget.check();
                lower[i] = low[columns[i]];
                upper[i] = high[columns[i]];
            }
            return lift(numerical.solve(projected, lower, upper, budget));
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    boolean pending() { return numerical.pending(); }

    /** This continuation owns both the projection and its inverse. */
    CountLpLearning.Result resume() {
        try {
            return lift(numerical.resume());
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private CountLpLearning.Result lift(CountLpLearning.Result result) {
        try (result) {
            if (result == null) return null;
            long bytes = 256L + 16L * variables + 192L * columns.length + (result.cut == null ? 0 :
                    512L * result.cut.row().terms().size() + 256L * result.cut.parents().size());
            if (!budget.tryReserveAfterCache(bytes)) return null;
            try {
                double[] point = null;
                BigInteger[] integerPoint = result.integerPoint == null ? null : new BigInteger[variables];
                if (result.point != null) {
                    point = new double[variables];
                    // Unrepresented columns have no LP suggestion. They are not zero.
                    Arrays.fill(point, Double.NaN);
                    for (int i = 0; i < columns.length; i++) {
                        budget.check();
                        point[columns[i]] = result.point[i];
                        if (integerPoint != null) integerPoint[columns[i]] = result.integerPoint[i];
                    }
                }
                CountLpLearning.Cut cut = null;
                if (result.cut != null) {
                    Map<Integer, BigInteger> terms = new TreeMap<>(), parents = new TreeMap<>();
                    for (var term : result.cut.row().terms().entrySet()) {
                        budget.check();
                        terms.put(columns[term.getKey()], term.getValue());
                    }
                    for (var parent : result.cut.parents().entrySet()) {
                        budget.check();
                        parents.put(rowIds[parent.getKey()], parent.getValue());
                    }
                    cut = new CountLpLearning.Cut(new ExactLinearProgram.Constraint(terms, result.cut.row().upper()),
                            parents, result.cut.divisor());
                }
                var lifted = new CountLpLearning.Result(point, cut, result.numericalInfeasible, result.numericalWork, budget, bytes, integerPoint);
                bytes = 0;
                return lifted;
            } finally { budget.release(bytes); }
        }
    }

    private boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high, int focus) {
        if (projected.isEmpty() || variables != low.length || sources.size() != rows.size()) return false;
        // A replaced row or a new finite bound can connect a previously
        // separate component, even when every retained row is unchanged.
        if (sources != rows) for (int i = 0; i < sources.size(); i++) {
            budget.check();
            if (sources.get(i) != rows.get(i)) return false;
        }
        for (int id = blocked.nextSetBit(0); id >= 0; id = blocked.nextSetBit(id + 1)) {
            budget.check();
            if (bounded(low[id], high[id])) return false;
        }
        boolean focused = focus < 0 || focus >= rows.size();
        if (!focused) for (int id : rowIds) {
            budget.check();
            if (id == focus) { focused = true; break; }
        }
        for (int id : columns) {
            budget.check();
            if (!bounded(low[id], high[id])) return false;
        }
        return focused;
    }

    /** Retain the full finite component of the triggering row. A reverse-ordered
     * chain can connect arbitrarily late rows. Never omit a term inside a row. */
    private boolean prepare(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high, int focus) {
        long scratch = 4096L + 4L * low.length + 4L * rows.size() + (low.length + 7L) / 8;
        if (!budget.tryReserveAfterCache(scratch)) return false;
        try {
            int[] parent = new int[low.length], first = new int[rows.size()];
            Arrays.fill(parent, -1);
            Arrays.fill(first, -1);
            var missing = new BitSet(low.length);
            int anchor = -1;
            for (int r = 0; r < rows.size(); r++) {
                budget.check();
                var row = rows.get(r);
                var kind = support(row, low, high, budget, missing);
                if (kind == Support.NONE) continue;
                if (row.terms().size() > 1 && (r == focus || anchor < 0 && kind != Support.BOUNDED)) anchor = r;
                for (int id : row.terms().keySet()) {
                    budget.check();
                    if (first[r] < 0) first[r] = id;
                    else connect(parent, first[r], id);
                }
            }
            if (anchor < 0) return false;
            int root = find(parent, first[anchor]);
            int width = -parent[root], count = 0;
            if (width < 2) return false;
            long terms = 0;
            for (int r = 0; r < rows.size(); r++) {
                budget.check();
                if (first[r] >= 0 && find(parent, first[r]) == root) {
                    count++;
                    terms += rows.get(r).terms().size();
                } else first[r] = -1;
            }
            long base = 4096L + 256L * width + 192L * count + 16L * rows.size() + (low.length + 7L) / 8;
            if (terms > (Long.MAX_VALUE - base) / 256L) return false;
            long bytes = base + 256L * terms;
            if (!budget.tryReserveAfterCache(bytes)) return false;
            memory = bytes;
            variables = low.length;
            columns = new int[width];
            rowIds = new int[count];
            // Component membership is now frozen. Reuse the parent array as
            // the inverse map, with the triggering row first in both orders.
            int[] indices = parent;
            Arrays.fill(indices, -1);
            int next = 0, mapped = 0;
            var reduced = new ArrayList<ExactLinearProgram.Constraint>(count);
            for (int r = anchor; next < count; r = r + 1 == rows.size() ? 0 : r + 1) {
                budget.check();
                if (first[r] < 0) continue;
                rowIds[next++] = r;
                var row = rows.get(r);
                var remapped = new ExactLinearProgram.RowBuilder();
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    int id = term.getKey();
                    if (indices[id] < 0) {
                        columns[mapped] = id;
                        indices[id] = mapped++;
                    }
                    remapped.add(indices[id], term.getValue());
                }
                reduced.add(remapped.build(row.upper()));
            }
            blocked = missing;
            sources = List.copyOf(rows);
            projected = List.copyOf(reduced);
            builds++;
            budget.note("count_integer_lp_support", "variables=" + columns.length + "/" + low.length +
                    "; rows=" + rowIds.length + "/" + rows.size() + "; complete_row_support");
            return true;
        } finally { budget.release(scratch); }
    }

    private static int find(int[] parent, int id) {
        while (parent[id] >= 0) {
            int next = parent[id];
            if (parent[next] >= 0) parent[id] = parent[next];
            id = next;
        }
        return id;
    }

    private static void connect(int[] parent, int i, int j) {
        int a = find(parent, i), b = find(parent, j);
        if (a == b) return;
        if (parent[a] > parent[b]) {
            int tmp = a;
            a = b;
            b = tmp;
        }
        parent[a] += parent[b];
        parent[b] = a;
    }

    private void clearKernel() {
        // A partial numeric tableau belongs to this exact lifted support.
        // Failed preparation of a replacement must not leave a stale pending
        // flag that prevents the LCG owner from continuing its search.
        if (numerical.pending()) numerical.close();
        if (budget != null) budget.release(memory);
        memory = 0;
        sources = projected = List.of();
        blocked = null;
        columns = rowIds = new int[0];
    }

    @Override public void close() {
        numerical.close();
        clearKernel();
        if (budget != null && builds > 0) budget.note("count_integer_lp_support", "builds=" + builds + "; reused=" + hits);
        budget = null;
    }
}
