// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.List;

/** Structural proofs and verified candidate proposals before generic enumeration. */
final class CountStructureSearch implements AutoCloseable {
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private CountCardinalitySearch cardinality;
    private CountBinPackingSearch packing;
    private CountCoverSearch cover;
    private CountResidualFit fit;
    private final AnytimeQueue structural;
    private int stage;
    private boolean complete, infeasible;
    private final boolean withRepairs;
    private BigInteger[] counts;

    CountStructureSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                         PlanningBudget budget) {
        this(rows, lower, upper, budget, false);
    }

    private CountStructureSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                                 PlanningBudget budget, boolean withRepairs) {
        this.withRepairs = withRepairs;
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        structural = new AnytimeQueue(budget);
        structural.add(CountCardinalitySearch.class);
        structural.add(CountBinPackingSearch.class);
    }

    /** The outer model may also use repairs which themselves solve submodels. */
    static CountStructureSearch full(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                     BigInteger[] upper, PlanningBudget budget) {
        return new CountStructureSearch(rows, lower, upper, budget, true);
    }

    void trim(long request, PlanningBudget.Pressure level) {
        if (packing != null) packing.trim(request, level);
    }

    boolean step() {
        if (complete) return true;
        budget.check();
        if (stage == 0) {
            var ticket = structural.select();
            if (ticket == null) {
                if (!withRepairs) return complete = true;
                stage++;
            } else {
                try (var turn = ticket.begin()) {
                    if (ticket.key() == CountCardinalitySearch.class) {
                        if (cardinality == null) cardinality = new CountCardinalitySearch(rows, lower, upper, budget);
                        if (!cardinality.step()) return false;
                        counts = cardinality.counts();
                        infeasible = cardinality.infeasible();
                        cardinality.close();
                        cardinality = null;
                    } else {
                        if (packing == null) packing = new CountBinPackingSearch(rows, lower, upper, budget);
                        if (!packing.step()) return false;
                        counts = packing.counts();
                        infeasible = packing.infeasible();
                        packing.close();
                        packing = null;
                    }
                }
                ticket.finish();
                return complete = counts != null || infeasible;
            }
        }
        if (stage == 1) {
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
        return false;
    }

    BigInteger[] counts() {
        return counts;
    }

    boolean infeasible() {
        return infeasible;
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
