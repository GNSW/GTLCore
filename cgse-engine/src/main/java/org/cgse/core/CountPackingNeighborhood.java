// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Search in one proposed Boolean face. Neither its fixed exterior nor its
 * distance row is an original-model fact; local failures and clauses stay here. */
final class CountPackingNeighborhood implements AutoCloseable {
    enum Mode { PROPAGATION, LEARNING, EXCHANGE, EXCHANGE_FOUR, EXCHANGE_ASYMMETRIC, EXCHANGE_ROUNDING, EXCHANGE_ROUNDING_TAIL, EXCHANGE_ROUNDING_WIDE, EXCHANGE_ROUNDING_TRANSFER, RELAXATION }

    private final PlanningBudget budget;
    private final long[][] sourceRows;
    private final long[] sourceBounds;
    private CountPackingSearch propagation;
    private CountPackingExchange exchange;
    private CountPackingCells cells;
    private CountCdcl learning;
    private CountPackingLpSearch relaxation;
    private long memory, assignment, sampled;
    private boolean complete, feasible;

    CountPackingNeighborhood(long[][] coefficients, long[] bounds, long seed, PlanningBudget budget,
                             long flexible, long[] prices, int radius) {
        this(coefficients, bounds, seed, budget, flexible, prices, radius, null);
    }

    CountPackingNeighborhood(long[][] coefficients, long[] bounds, long seed, PlanningBudget budget,
                             long flexible, long[] prices, int radius, CountPackingSchedule.Ranked ranked) {
        this.budget = budget;
        sourceRows = coefficients; sourceBounds = bounds;
        cells = CountPackingCells.create(coefficients, bounds, seed, flexible, prices, radius, budget, ranked);
        complete = cells == null;
    }

    CountPackingNeighborhood(long[][] coefficients, long[] bounds, long seed,
                             PlanningBudget budget, boolean learned) {
        this(coefficients, bounds, seed, budget, learned ? Mode.LEARNING : Mode.PROPAGATION);
    }
    CountPackingNeighborhood(long[][] coefficients, long[] bounds, long seed, PlanningBudget budget, Mode mode) {
        this(coefficients, bounds, seed, budget, mode, 0);
    }
    CountPackingNeighborhood(long[][] coefficients, long[] bounds, long seed, PlanningBudget budget, Mode mode, long flexible) {
        this.budget = budget;
        sourceRows = coefficients; sourceBounds = bounds;
        if (mode == Mode.RELAXATION) {
            relaxation = CountPackingLpSearch.create(coefficients, bounds, budget);
            complete = relaxation == null;
            return;
        }
        if (mode == Mode.EXCHANGE_ROUNDING_WIDE || mode == Mode.EXCHANGE_ROUNDING_TRANSFER) {
            exchange = new CountPackingExchange(coefficients, bounds, seed, budget, 2, flexible, 2,
                    mode == Mode.EXCHANGE_ROUNDING_TRANSFER);
            return;
        }
        if (mode == Mode.EXCHANGE_ROUNDING || mode == Mode.EXCHANGE_ROUNDING_TAIL) {
            exchange = new CountPackingExchange(coefficients, bounds, seed, budget,
                    mode == Mode.EXCHANGE_ROUNDING ? 3 : 4, flexible,
                    mode == Mode.EXCHANGE_ROUNDING ? 3 : 2);
            return;
        }
        if (mode == Mode.EXCHANGE_ASYMMETRIC) {
            exchange = new CountPackingExchange(coefficients, bounds, seed, budget, 1, flexible, 4);
            return;
        }
        if (mode == Mode.EXCHANGE || mode == Mode.EXCHANGE_FOUR) {
            exchange = new CountPackingExchange(coefficients, bounds, seed, budget, mode == Mode.EXCHANGE_FOUR ? 4 : 3, flexible);
            return;
        }
        if (mode == Mode.PROPAGATION) {
            propagation = new CountPackingSearch(coefficients, bounds, seed, budget);
            return;
        }
        if (coefficients.length == 0) throw new IllegalArgumentException("Empty packing neighborhood");
        int n = coefficients[0].length;
        if (n < 1 || n > Long.SIZE || coefficients.length != bounds.length)
            throw new IllegalArgumentException("Packing neighborhood shape");
        // Reserve the sparse reconstruction before allocating it. The PB
        // solver separately owns its watches, explanations and learned clauses.
        long bytes = 2048L + 128L * n + (256L + 128L * n) * bounds.length;
        if (!budget.tryReserveSpare(bytes)) { complete = true; return; }
        memory = bytes;
        try {
            var rows = new ArrayList<ExactLinearProgram.Constraint>();
            for (int r = 0; r < coefficients.length; r++) {
                if (coefficients[r].length != n) throw new IllegalArgumentException("Packing row width");
                var terms = new TreeMap<Integer, BigInteger>();
                for (int i = 0; i < n; i++) {
                    budget.check();
                    if (coefficients[r][i] != 0) terms.put(i, BigInteger.valueOf(coefficients[r][i]));
                }
                rows.add(new ExactLinearProgram.Constraint(terms, BigInteger.valueOf(bounds[r])));
            }
            var lower = new BigInteger[n]; var upper = new BigInteger[n];
            Arrays.fill(lower, BigInteger.ZERO); Arrays.fill(upper, BigInteger.ONE);
            learning = new CountCdcl(rows, lower, upper, budget);
            learning.preferPhases(seed);
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    void warm(CountPackingLpProjection.Root source) {
        if (relaxation != null) relaxation.warm(source);
    }

    boolean step() {
        if (complete) return true;
        if (cells != null) {
            if (!cells.step()) return false;
            if (cells.feasible()) { feasible = true; assignment = cells.assignment(); }
            return complete = true;
        }
        if (relaxation != null) return complete = relaxation.step();
        if (propagation != null) return complete = propagation.step();
        if (exchange != null) return exchange.step();
        if (!learning.step()) return false;
        var values = learning.counts();
        feasible = values != null;
        if (values != null) {
            budget.operations(PlanningBudget.Operation.SCAN, 0, values.length);
            for (int i = 0; i < values.length; i++) if (values[i].signum() != 0) assignment |= 1L << i;
        }
        complete = true;
        return true;
    }

    // Geometric intervals amortize rescanning failed imports as CDCL learns.
    void sample(CountPackingNeighborhood source) {
        if (source.learning == null) return;
        long progress = source.learning.progress();
        if (progress == 0 || progress < 2 * sampled) return;
        sampled = progress;
        reuse(source);
    }

    /** Identity includes the column order, fixed exterior and any distance row.
     * Even equal dimensions or a different projection of the same model do not
     * authorize sharing the private repair's clauses. */
    void reuse(CountPackingNeighborhood source) {
        if (propagation != null && source.learning != null && budget == source.budget &&
                sourceRows == source.sourceRows && sourceBounds == source.sourceBounds)
            propagation.reuse(source.learning);
    }

    boolean feasible() { return relaxation != null ? relaxation.feasible() : exchange != null ? exchange.feasible() : propagation != null ? propagation.feasible() : feasible; }
    /** Only exhaustion of the full face may retire another search of it.
     * A restricted exchange or refused workspace provides no such conclusion. */
    boolean provedInfeasible() { return complete && !feasible() && (propagation != null || learning != null && learning.infeasible()); }
    long assignment() {
        if (!feasible()) throw new IllegalStateException("No neighborhood witness");
        return relaxation != null ? relaxation.assignment() : exchange != null ? exchange.assignment() : propagation != null ? propagation.assignment() : assignment;
    }
    long forcedValues() { return propagation == null ? 0 : propagation.forcedValues(); }

    @Override public void close() {
        if (cells != null) { cells.close(); cells = null; }
        if (relaxation != null) {
            budget.note("count_packing_lp", relaxation.statistics());
            relaxation.close(); relaxation = null;
        }
        if (propagation != null) propagation.close();
        propagation = null;
        if (exchange != null) exchange.close();
        exchange = null;
        if (learning != null) learning.close();
        learning = null;
        budget.release(memory); memory = 0;
    }
}
