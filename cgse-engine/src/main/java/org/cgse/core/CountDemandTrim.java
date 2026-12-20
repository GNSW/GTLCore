// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Coordinate descent inside an already balanced integer proposal.
 * For A x <= b with slack s = b - A x, lowering x[j] by d gives s + d A[j].
 * Only negative entries can bound d. An input released by the move can in
 * turn enable a decrease at one of its producers, even across a feedback arc.
 * Each accepted move preserves every row. Physical ordering is checked later.
 */
final class CountDemandTrim implements AutoCloseable {
    private record Edge(int row, BigInteger value, Edge next) {}
    private record Supplier(int variable, BigInteger unit, Supplier next) {}

    private final List<ExactLinearProgram.Constraint> rows;
    private final PlanningBudget budget;
    private final BigInteger[] original;
    private final long allowance;
    private final ArrayDeque<Integer> ready = new ArrayDeque<>();
    private final BitSet queued = new BitSet();
    private Edge[] columns;
    private Supplier[] producers;
    private BigInteger[] counts, slack;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private Edge edge;
    private Supplier wake;
    private int row, variable = -1;
    private BigInteger reduction, available;
    private boolean changed, applying, done;
    private long memory, work;

    CountDemandTrim(List<ExactLinearProgram.Constraint> rows, BigInteger[] original, PlanningBudget budget, long allowance) {
        this.rows = rows;
        this.original = original;
        this.budget = budget;
        this.allowance = allowance;
        // The owner bounds the incoming counts at 1024 bits and accounts for
        // the returned vector while it schedules and verifies either choice.
        long bytes = 1024L + 448L * rows.size() + 320L * original.length;
        if (allowance <= 0 || !budget.tryReserve(bytes)) { done = true; return; }
        memory = bytes;
        counts = original.clone();
        columns = new Edge[counts.length];
        producers = new Supplier[rows.size()];
        slack = new BigInteger[rows.size()];
    }

    boolean step() {
        if (done) return true;
        long before = budget.threadWork();
        try {
            return advance(before);
        } finally {
            work += budget.threadWork() - before;
        }
    }

    private boolean advance(long before) {
        for (int scan = 0; scan < 64; scan++) {
            // The current decrease was checked on the entire column before
            // updating counts. Its remaining notifications are optional.
            if (work + (budget.threadWork() - before) >= allowance) return done = true;
            budget.check();
            if (row < rows.size()) {
                if (!loadRow()) return done = true;
            } else if (wake != null) {
                if (available.compareTo(wake.unit()) >= 0) enqueue(wake.variable());
                wake = wake.next();
            } else if (variable < 0) {
                if (ready.isEmpty()) return done = true;
                variable = ready.removeFirst();
                queued.clear(variable);
                reduction = counts[variable];
                edge = columns[variable];
            } else if (applying) apply();
            else bound();
        }
        return false;
    }

    private boolean loadRow() {
        if (terms == null) {
            var source = rows.get(row);
            long bytes = 112L * source.terms().size();
            if (!budget.tryReserve(bytes)) return false;
            memory += bytes;
            slack[row] = source.upper();
            terms = source.terms().entrySet().iterator();
        }
        if (terms.hasNext()) {
            var t = terms.next();
            int v = t.getKey();
            if (counts[v].signum() > 0) {
                columns[v] = new Edge(row, t.getValue(), columns[v]);
                if (t.getValue().signum() < 0)
                    producers[row] = new Supplier(v, t.getValue().negate(), producers[row]);
                slack[row] = slack[row].subtract(t.getValue().multiply(counts[v]));
                enqueue(v);
            }
        } else {
            if (slack[row].signum() < 0) return false;
            terms = null;
            row++;
        }
        return true;
    }

    private void enqueue(int v) {
        if (counts[v].signum() > 0 && !queued.get(v)) {
            queued.set(v);
            ready.addLast(v);
        }
    }

    private void bound() {
        if (edge == null) {
            counts[variable] = counts[variable].subtract(reduction);
            applying = changed = true;
            edge = columns[variable];
            return;
        }
        if (edge.value().signum() < 0) {
            var unit = edge.value().negate();
            var room = slack[edge.row()];
            if (room.compareTo(unit) < 0) variable = -1;
            else reduction = reduction.min(room.divide(unit));
        }
        edge = edge.next();
    }

    private void apply() {
        if (edge == null) {
            variable = -1;
            applying = false;
            return;
        }
        int i = edge.row();
        slack[i] = slack[i].add(edge.value().multiply(reduction));
        if (edge.value().signum() > 0) {
            available = slack[i];
            wake = producers[i];
        }
        edge = edge.next();
    }

    BigInteger[] result() { return changed ? counts : original; }

    @Override public void close() { budget.release(memory); memory = 0; }
}
