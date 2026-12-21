// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * An integral proposal for a private network with slack on both sides.
 * Keep the capacity rows and the covering rows as inequalities. A tight
 * basis can miss these solutions even when all quantities are small.
 * Only a positive witness leaves this scope. In particular, conflicts for
 * one turn (or for a normalized opening) say nothing about larger lots.
 */
final class CountLotMix implements AutoCloseable {
    private final PlanningBudget budget;
    private final int columns;
    private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private Map<Integer, BigInteger> terms;
    private BigInteger rhs;
    private CountLotFit fit;
    private int entries;
    private boolean estimated;
    private int preferActive;
    private boolean proposing;
    private CountSlotSupply supply;
    private BitSet avoid;
    private double[] hint;
    private CountLcg search;
    private BigInteger[] point;
    private long bytes;

    static CountLotMix create(int columns, int rows, long entries, PlanningBudget budget) {
        if (!CountModelViews.admissible(columns, rows, entries, budget)) return null;
        long bytes = 640L + 96L * columns + 280L * rows + 192L * entries;
        if (budget.availableBytes() - bytes < CountLcg.workspaceBytes(columns, rows, entries) ||
                !budget.tryReserve(bytes)) return null;
        return new CountLotMix(columns, budget, bytes);
    }

    private CountLotMix(int columns, PlanningBudget budget, long bytes) {
        this.columns = columns;
        this.budget = budget;
        this.bytes = bytes;
    }

    void begin(BigInteger balance) {
        rhs = balance;
        terms = new LinkedHashMap<>();
    }

    void term(int column, BigInteger net) {
        terms.put(column, net.negate());
    }

    boolean project(int column, BigInteger net) {
        long extra = terms.isEmpty() ? 280L + 192L : 192L;
        if (!CountModelViews.admissible(columns, rows.size() + 1, entries + (long) terms.size() + 1, budget)
                || !budget.tryReserve(extra)) return false;
        bytes += extra;
        term(column, net);
        return true;
    }

    void end() { end(rhs); }

    void end(BigInteger balance) {
        entries += terms.size();
        rows.add(new ExactLinearProgram.Constraint(terms, balance));
        terms = null;
    }

    // A flow exchange already supplies the scale and the opening
    // balances. Encourage one lot from every conversion first. A conflict
    // in this smaller box must not exclude a point using fewer routes.
    void preferActive(int conversions) {
        estimated = true;
        preferActive = conversions;
        proposing = conversions == 0;
    }

    // The first box can avoid a shared supplier. A private supplier
    // may not pay the whole slot, so this is never a material equation.
    void avoid(int column) {
        if (avoid == null) avoid = new BitSet(columns);
        avoid.set(column);
    }

    boolean step() {
        if (proposing) {
            proposing = false;
            supply = CountSlotSupply.create(rows, columns, null, budget);
        }
        if (supply != null) {
            if (!supply.step()) return false;
            point = supply.counts();
            supply.close();
            supply = null;
            if (point != null) return true;
        }
        if (!estimated) {
            estimated = true;
            fit = CountLotFit.create(rows, columns, entries, budget);
        }
        if (fit != null) {
            if (!fit.step()) return false;
            hint = fit.hint();
            point = fit.proposal();
            fit.close();
            fit = null;
            if (point != null) return true;
        }
        if (search == null) {
            var low = new BigInteger[columns];
            Arrays.fill(low, BigInteger.ZERO);
            // Keep learned rows local to the box that licensed them.
            if (preferActive > 0) Arrays.fill(low, 0, preferActive, BigInteger.ONE);
            var high = new BigInteger[columns];
            if (avoid != null) for (int i = avoid.nextSetBit(0); i >= 0; i = avoid.nextSetBit(i + 1))
                high[i] = BigInteger.ZERO;
            search = new CountLcg(preferActive > 0 || avoid != null ? new ArrayList<>(rows) : rows,
                    low, high, budget, budget.remainingWork());
            if (hint != null) search.guide(hint);
        }
        if (!search.step()) return false;
        point = search.counts();
        if (point == null && (preferActive > 0 || avoid != null) && search.infeasible()) {
            search.close();
            search = null;
            preferActive = 0;
            avoid = null;
            return false;
        }
        return true;
    }

    boolean solved() { return point != null; }

    boolean retry() {
        if (search != null) return false;
        point = null;
        return true;
    }

    BigInteger count(int column) { return point[column]; }

    @Override public void close() {
        if (supply != null) { supply.close(); supply = null; }
        if (fit != null) { fit.close(); fit = null; }
        if (search != null) { search.close(); search = null; }
        budget.release(bytes);
        bytes = 0;
    }
}
