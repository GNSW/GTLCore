// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.List;

/** Structural proofs and verified candidate proposals before generic enumeration. */
final class CountStructureSearch implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private long allowance;
    private CountCardinalitySearch cardinality;
    private CountBinPackingSearch packing;
    private CountCoverSearch cover;
    private CountResidualFit fit;
    private long work;
    private int stage;
    private boolean complete, infeasible;
    private boolean retaining, paused;
    private BigInteger[] counts;

    CountStructureSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                         PlanningBudget budget, long maximumWork) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        allowance = Math.min(maximumWork, budget.remainingWork() / 3);
        complete = allowance < 1024;
    }

    boolean step() {
        if (complete || paused) return true;
        long before = budget.threadTicks();
        try {
            budget.check();
            if (work >= allowance) {
                if (retaining) return paused = true;
                return complete = true;
            }
            if (stage == 0) {
                if (cardinality == null) {
                    cardinality = new CountCardinalitySearch(rows, lower, upper, budget, allowance - work);
                    if (retaining) cardinality.retained();
                }
                if (!cardinality.step()) return false;
                if (cardinality.paused()) return paused = true;
                counts = cardinality.counts();
                infeasible = cardinality.infeasible();
                cardinality.close();
                cardinality = null;
                stage++;
            } else if (stage == 1) {
                if (packing == null) {
                    packing = new CountBinPackingSearch(rows, lower, upper, budget, allowance - work);
                    if (retaining) packing.retained();
                }
                if (!packing.step()) return false;
                if (packing.paused()) return paused = true;
                counts = packing.counts();
                infeasible = packing.infeasible();
                packing.close();
                packing = null;
                stage++;
            } else if (stage == 2) {
                if (cover == null) cover = CountCoverSearch.create(rows, lower, upper, budget);
                if (cover != null) {
                    if (!cover.step()) return false;
                    counts = cover.counts();
                    infeasible = cover.infeasible();
                    cover.close();
                    cover = null;
                    return complete = true;
                }
                stage++;
            } else {
                if (fit == null) fit = CountResidualFit.create(rows, lower, upper, budget);
                if (fit == null) return complete = true;
                if (!fit.step()) return false;
                counts = fit.counts();
                fit.close();
                fit = null;
                return complete = true;
            }
            return complete = counts != null || infeasible || stage == 2 && !retaining;
        } finally {
            work += charges.add(budget, before);
        }
    }

    BigInteger[] counts() {
        return counts;
    }

    boolean infeasible() {
        return infeasible;
    }

    CountStructureSearch retained() {
        retaining = true;
        return this;
    }

    boolean paused() {
        return paused;
    }

    void resume(long quantum) {
        if (!paused || quantum <= 0) throw new IllegalStateException("Structural search is not paused");
        long next = Math.min(quantum, budget.requireSearchRoom());
        if (cardinality != null) cardinality.resume(next);
        if (packing != null) packing.resume(next);
        allowance = work + next;
        paused = false;
    }

    @Override
    public void close() {
        if (cover != null) cover.close();
        cover = null;
        if (fit != null) fit.close();
        fit = null;
        if (cardinality != null) cardinality.close();
        if (packing != null) packing.close();
        cardinality = null;
        packing = null;
    }
}
