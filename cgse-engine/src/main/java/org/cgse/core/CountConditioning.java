// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** A row subset relaxes the model only until we guess the first variable fixing. */
final class CountConditioning implements AutoCloseable {

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private CountQuickSolve solving;
    private int[] selected;
    private BigInteger[] counts;
    private boolean complete, guessed, infeasible;
    private long memory;
    private int stages, cursor;
    private BitSet live;
    private List<ExactLinearProgram.Constraint> rows, local;
    private CountSupportIndex index;
    private BitSet chosen;
    private Map<Integer, Integer> ids;
    private BigInteger[] low, high;

    CountConditioning(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, BigInteger[] partial, PlanningBudget budget) {
        original = rows;
        this.budget = budget;
        // Projection can close on the first row. Grow its reusable sparse
        // storage as the original rows are visited, without a discovery pass.
        long bytes = 2048L + 384L * lower.length;
        budget.wordOperations(0, lower.length);
        if (!budget.tryReserveSpare(bytes)) {
            this.lower = this.upper = null;
            complete = true;
            return;
        }
        memory = bytes;
        this.lower = lower.clone();
        this.upper = upper.clone();
        // Mandatory counts at their lower boundary are merely a candidate.
        // The caller keeps the original domains and all alternative counts.
        for (int i = 0; i < lower.length; i++) {
            var value = partial != null && i < partial.length ? partial[i] : null;
            if (value == null && lower[i].signum() > 0) value = lower[i];
            if (value == null) continue;
            if (value.compareTo(lower[i]) < 0 || upper[i] != null && value.compareTo(upper[i]) > 0) {
                complete = true;
                return;
            }
            guessed |= !lower[i].equals(upper[i]);
            this.lower[i] = this.upper[i] = value;
        }
    }

    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        if (solving != null) {
            if (!solving.step()) return false;
            var values = solving.counts();
            // QuickSolve excludes any contradiction that uses its own
            // saturation guesses. Account for ours independently.
            infeasible = !guessed && solving.infeasible();
            solving.close();
            solving = null;
            if (values == null) {
                complete = true;
                return true;
            }
            for (int i = 0; i < selected.length; i++) lower[selected[i]] = upper[selected[i]] = values[i];
            guessed = true;
            stages++;
        }
        if (local != null) {
            if (cursor < rows.size()) {
                var row = rows.get(cursor++);
                budget.wordOperations(0, row.terms().size());
                if (row.terms().keySet().stream().allMatch(chosen::get)) {
                    Map<Integer, BigInteger> terms = new LinkedHashMap<>();
                    row.terms().forEach((id, value) -> terms.put(ids.get(id), value));
                    local.add(new ExactLinearProgram.Constraint(terms, row.upper()));
                }
                return false;
            }
            budget.note("count_conditioning", "stage=" + stages + "; variables=" + selected.length +
                    "/" + live.cardinality() + "; rows=" + local.size());
            solving = new CountQuickSolve(local, low, high, budget, true);
            clearProjection();
            return false;
        }
        if (rows == null) {
            budget.wordOperations(0, lower.length);
            live = new BitSet(lower.length);
            for (int i = 0; i < lower.length; i++) if (!lower[i].equals(upper[i])) live.set(i);
            rows = new ArrayList<>();
            cursor = 0;
            index = new CountSupportIndex(lower.length, live.cardinality(), rows, budget);
        }
        if (cursor < original.size()) {
            budget.check();
            var row = original.get(cursor++);
            if (stages == 0) {
                long bytes = 256L * (1L + row.terms().size());
                if (!budget.tryReserveSpare(bytes)) {
                    complete = true;
                    return true;
                }
                memory += bytes;
            }
            project(row);
            return complete;
        }
        if (live.isEmpty()) {
            counts = lower.clone();
            complete = true;
            budget.note("count_conditioning", "witness; stages=" + stages);
            return true;
        }
        if (!index.step()) return false;
        BitSet subset = index.subset();
        index = null;
        if (subset == null && stages == 0) {
            complete = true;
            return true;
        }
        chosen = subset == null ? live : subset;
        budget.wordOperations(0, chosen.cardinality());
        selected = chosen.stream().toArray();
        ids = new HashMap<>();
        low = new BigInteger[selected.length];
        high = new BigInteger[selected.length];
        for (int i = 0; i < selected.length; i++) {
            ids.put(selected[i], i);
            low[i] = lower[selected[i]];
            high[i] = upper[selected[i]];
        }
        local = new ArrayList<>();
        cursor = 0;
        return false;
    }

    private void clearProjection() {
        rows = local = null;
        live = chosen = null;
        ids = null;
        index = null;
        low = high = null;
    }

    private void project(ExactLinearProgram.Constraint row) {
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        BigInteger bound = row.upper(), maximum = BigInteger.ZERO;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            BigInteger a = term.getValue();
            if (!live.get(id)) bound = bound.subtract(a.multiply(lower[id]));
            else {
                terms.put(id, a);
                BigInteger endpoint = a.signum() > 0 ? upper[id] : lower[id];
                maximum = maximum == null || endpoint == null ? null : maximum.add(a.multiply(endpoint));
            }
        }
        if (maximum != null && maximum.compareTo(bound) <= 0) return;
        if (terms.isEmpty()) {
            infeasible = !guessed;
            complete = true;
            return;
        }
        var reduced = CountReduction.normalize(new ExactLinearProgram.Constraint(terms, bound));
        rows.add(reduced);
        if (CountQuickSolve.unitCapacity(reduced, lower, upper)) index.connect(reduced.terms().keySet());
    }

    boolean infeasible() { return infeasible; }

    BigInteger[] counts() {
        return counts;
    }

    @Override
    public void close() {
        complete = true;
        clearProjection();
        if (solving != null) solving.close();
        solving = null;
        budget.release(memory);
        memory = 0;
    }
}
