// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.List;

/** A scoped local portfolio: retain the proving frontier while repairing its integer kernel. */
final class CountConditionalSearch implements AutoCloseable {
    private final List<ExactLinearProgram.Constraint> rows;
    private final PlanningBudget budget;
    private boolean triedRepair;
    private AnytimeQueue competition;
    private CountLcg lcg;
    private CountAffineLattice lattice;
    private BigInteger[] counts;
    private boolean complete, infeasible;
    private long inspected;

    CountConditionalSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                           PlanningBudget budget) {
        this.rows = rows;
        this.budget = budget;
        lcg = new CountLcg(rows, lower, upper, budget);
    }

    private void repair() {
        triedRepair = true;
        var box = lcg.rootBox();
        var low = box.lower();
        var high = box.upper();
        boolean wide = false;
        for (int i = 0; i < low.length; i++) {
            budget.check();
            if (high[i] == null) return;
            wide |= high[i].subtract(low[i]).compareTo(BigInteger.ONE) > 0;
        }
        if (!wide) return;
        // Root propagation may have closed an initially unbounded box.
        // The immutable root snapshot is only a proposal, never a proof.
        lattice = new CountAffineLattice(rows, low, high, budget, true);
        competition = new AnytimeQueue(budget);
        competition.add(lcg, 0, inspected);
        competition.add(lattice);
    }

    boolean offerAnotherTuple() {
        return triedRepair && lattice == null && lcg != null;
    }

    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        if (lcg == null) return advance(false);
        if (!triedRepair) {
            if (!lcg.exploredBox()) {
                long before = budget.serviceTicks();
                try {
                    return advance(true);
                } finally {
                    inspected += budget.serviceTicks() - before;
                }
            }
            repair();
        }
        if (lattice == null) return advance(true);
        var task = competition.select();
        try (var turn = task.begin()) {
            return advance(task.key() == lcg);
        }
    }

    private boolean advance(boolean proving) {
        if (proving) {
            if (!lcg.step()) return false;
            counts = lcg.counts();
            infeasible = lcg.infeasible();
            lcg.close();
            lcg = null;
        } else {
            if (!lattice.step()) return false;
            counts = lattice.counts();
            if (counts != null && lcg != null) lcg.publishPartial();
            lattice.close();
            lattice = null;
        }
        competition = null;
        return complete = counts != null || infeasible || lcg == null && lattice == null;
    }

    boolean infeasible() { return infeasible; }
    BigInteger[] counts() { return counts; }

    @Override public void close() {
        complete = true;
        if (lcg != null) lcg.close();
        if (lattice != null) lattice.close();
        lcg = null;
        lattice = null;
        competition = null;
    }
}
