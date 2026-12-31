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
    private long entries;
    private int preferActive;
    private boolean proposing, retry;
    private CountSlotSupply supply;
    private BitSet avoid;
    private double[] hint;
    private final AnytimeQueue queue;
    private final AnytimeQueue.Ticket suggestion, exact;
    private CountLcg search;
    private BigInteger[] point;
    private long bytes;

    static CountLotMix create(int columns, int rows, long entries, PlanningBudget budget) {
        if (!CountModelViews.representable(columns, rows, entries)) return null;
        long fixed = 640L + 96L * columns + 280L * rows;
        if (entries > (Long.MAX_VALUE - fixed) / 192L) return null;
        long bytes = fixed + 192L * entries;
        if (!budget.tryReserveSpare(bytes)) return null;
        return new CountLotMix(columns, budget, bytes);
    }

    private CountLotMix(int columns, PlanningBudget budget, long bytes) {
        this.columns = columns;
        this.budget = budget;
        this.bytes = bytes;
        queue = new AnytimeQueue(budget);
        suggestion = queue.add("lot proposal");
        exact = queue.add("integer lots");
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
        if (!CountModelViews.representable(columns, rows.size() + 1, entries + terms.size() + 1)
                || !budget.tryReserveSpare(extra)) return false;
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
        if (conversions != 0) suggestion.finish();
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
        if (point != null) return true;
        var choice = queue.select();
        if (choice == null) return true;
        try (var turn = choice.begin()) {
            if (choice == suggestion) {
                if (!suggest()) return false;
                suggestion.finish();
                exact.ready(true);
                retry = point != null;
            } else {
                if (!integer()) return false;
                exact.finish();
            }
            return point != null;
        }
    }

    private boolean suggest() {
        if (proposing) {
            if (supply == null) supply = CountSlotSupply.create(rows, columns, null, budget);
            if (supply == null) return true;
            if (!supply.step()) return false;
            point = supply.counts();
            supply.close();
            supply = null;
        } else {
            if (entries > Integer.MAX_VALUE) return true;
            if (fit == null) fit = CountLotFit.create(rows, columns, (int) entries, budget);
            if (fit == null) return true;
            if (!fit.step()) return false;
            hint = fit.hint();
            if (search != null && hint != null) search.guide(hint);
            point = fit.proposal();
            fit.close();
            fit = null;
        }
        return true;
    }

    private boolean integer() {
        if (search == null) {
            // If these workspaces cannot coexist, wake the integer proposal
            // when the fit releases its arrays. Never expire a parked search.
            if ((fit != null || supply != null) &&
                    budget.availableBytes() < CountLcg.workspaceBytes(columns, rows.size(), entries)) {
                exact.ready(false);
                return false;
            }
            var low = new BigInteger[columns];
            Arrays.fill(low, BigInteger.ZERO);
            // Keep learned rows local to the box that licensed them.
            if (preferActive > 0) Arrays.fill(low, 0, preferActive, BigInteger.ONE);
            var high = new BigInteger[columns];
            if (avoid != null) for (int i = avoid.nextSetBit(0); i >= 0; i = avoid.nextSetBit(i + 1))
                high[i] = BigInteger.ZERO;
            // Learning mutates the integer row set. Keep the sparse proposal
            // on the original matrix, including during a restricted retry.
            search = CountLcg.proposal(new ArrayList<>(rows), low, high, budget, false);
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
        if (!retry) return false;
        retry = false;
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
