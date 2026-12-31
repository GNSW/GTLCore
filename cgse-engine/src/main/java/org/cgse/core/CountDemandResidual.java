// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** A small two-sided integer neighborhood of a rejected numerical proposal.
 * Box bounds restrict this positive candidate only; they are never UNSAT evidence. */
final class CountDemandResidual implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> original;
    private CountDemandAllocation allocation;
    private BigInteger[] candidate, result;
    private long work, memory;
    private int validation;
    private boolean done;

    CountDemandResidual(List<ExactLinearProgram.Constraint> rows, BigInteger[] center,
                        PlanningBudget budget) {
        this.budget = budget; original = rows;
        if (center == null || center.length == 0 || (long) rows.size() + 2L * center.length > Integer.MAX_VALUE - 8) {
            done = true; return;
        }
        long start = budget.threadTicks();
        try {
            long terms = 0;
            for (var row : rows) { budget.check(); terms += row.terms().size(); }
            long base = 4096L + 768L * center.length + 64L * rows.size();
            if (terms > (Long.MAX_VALUE - base) / 64L) { done = true; return; }
            long bytes = base + 64L * terms;
            if (!budget.tryReserve(bytes)) { done = true; return; }
            memory = bytes;
            var box = new ArrayList<>(rows);
            for (int v = 0; v < center.length; v++) {
                budget.check();
                if (center[v] == null || center[v].signum() < 0 || center[v].bitLength() > 1024) { done = true; return; }
                box.add(new ExactLinearProgram.Constraint(Map.of(v, BigInteger.ONE), center[v].add(BigInteger.TWO)));
                box.add(new ExactLinearProgram.Constraint(Map.of(v, BigInteger.ONE.negate()),
                        center[v].subtract(BigInteger.TWO).max(BigInteger.ZERO).negate()));
            }
            var producers = new ArrayList<int[]>();
            for (var row : box) {
                var ids = new ArrayList<Integer>();
                for (var term : row.terms().entrySet()) { budget.check(); if (term.getValue().signum() < 0) ids.add(term.getKey()); }
                producers.add(ids.stream().mapToInt(Integer::intValue).toArray());
            }
            allocation = new CountDemandAllocation(center.length, box, producers, budget);
            budget.note("count_demand_residual", "bounded_neighborhood; variables=" + center.length + "; radius=2");
        } catch (RuntimeException | Error error) { close(); throw error; }
        finally { work += charges.add(budget, start); }
    }

    boolean step() {
        if (done) return true;
        long start = budget.threadTicks();
        try {
            budget.checkpoint();
            if (candidate == null) {
                if (!allocation.step()) return false;
                candidate = allocation.result();
                if (candidate == null) return done = true;
                if (!original.isEmpty()) return false;
            }
            if (validation < original.size()) {
                if (!CountBounds.holds(original.get(validation), candidate, budget)) return done = true;
                if (++validation < original.size()) return false;
            }
            result = candidate; done = true;
            budget.note("count_demand_residual", "verified; variables=" + result.length + "; work=" + work);
            return true;
        } finally { work += charges.add(budget, start); }
    }

    BigInteger[] result() { return result; }

    @Override public void close() {
        if (allocation != null) allocation.close(); allocation = null;
        budget.release(memory); memory = 0; candidate = null; done = true;
    }
}
