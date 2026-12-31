// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Request-local capacity propagation and reversible source allocation.
 * Only proposes counts: neither failed choices nor a cutoff prove infeasibility. */
final class CountDemandAllocation implements AutoCloseable {
    private record Edge(int row, BigInteger coefficient) {}
    private record Change(int variable, boolean minimum, BigInteger old, int previousDepth) {}
    private record Choice(int mark, int variable, BigInteger value) {}

    private static final long CHANGE_BYTES = 256;
    private final List<ExactLinearProgram.Constraint> rows;
    private final List<int[]> producers;
    private final PlanningBudget budget;
    private final List<List<Edge>> columns = new ArrayList<>();
    private final ArrayDeque<Integer> queue = new ArrayDeque<>();
    private final BitSet queued = new BitSet(), consumed = new BitSet();
    private final ArrayList<Change> trail = new ArrayList<>();
    private final ArrayDeque<Choice> choices = new ArrayDeque<>();
    private BigInteger[] low, high, deficits, result;
    private int[] lowDepth, highDepth;
    private long memory, trailMemory;
    private CountLowerCycle feedback;
    private long sequence;
    private BigInteger[] priorDebts;
    private int checkpointDepth = -1;
    private boolean done;

    CountDemandAllocation(int variables, List<ExactLinearProgram.Constraint> rows, List<int[]> producers,
                          PlanningBudget budget) {
        this.rows = rows; this.producers = producers; this.budget = budget;
        long terms = 0;
        for (var row : rows) { budget.check(); terms += row.terms().size(); }
        if (variables > (Integer.MAX_VALUE - 8) / 2) { done = true; return; }
        long fixed = 4096L + 648L * variables + 512L * rows.size() + CountLowerCycle.bytes(variables);
        if (terms > (Long.MAX_VALUE - fixed) / 64L) { done = true; return; }
        long bytes = fixed + 64L * terms;
        if (!budget.tryReserve(bytes)) { done = true; return; }
        memory = bytes;
        try {
            low = new BigInteger[variables]; high = new BigInteger[variables];
            lowDepth = new int[variables]; highDepth = new int[variables];
            Arrays.fill(low, BigInteger.ZERO);
            feedback = new CountLowerCycle(rows, low, high, budget, budget::check, null);
            deficits = new BigInteger[rows.size()];
            for (int i = 0; i < variables; i++) columns.add(new ArrayList<>());
            for (int r = 0; r < rows.size(); r++) {
                budget.check(); deficits[r] = rows.get(r).upper().negate();
                for (var term : rows.get(r).terms().entrySet()) {
                    budget.check();
                    if (term.getValue().signum() > 0) consumed.set(r);
                    columns.get(term.getKey()).add(new Edge(r, term.getValue()));
                }
            }
            enqueueAll();
        } catch (RuntimeException | Error error) { close(); throw error; }
    }

    boolean step() {
        if (done) return true;
        // One sparse row per slice also bounds cancellation latency on long
        // upstream chains. The owner accounts all work against its scout cap.
        budget.check();
        if (!queue.isEmpty()) {
            int r = queue.removeFirst(); queued.clear(r);
            if (!propagate(r) && !done) backtrack();
            return done;
        }
        int row = -1, width = Integer.MAX_VALUE;
        boolean progress = checkpointDepth < 0;
        for (int r = 0; r < deficits.length; r++) {
            budget.check();
            if (!progress && (consumed.get(r) || priorDebts[r].signum() > 0) &&
                    deficits[r].compareTo(priorDebts[r]) < 0) progress = true;
            if (deficits[r].signum() <= 0) continue;
            int available = 0;
            for (int variable : producers.get(r)) {
                budget.check();
                if (high[variable] == null || high[variable].compareTo(low[variable]) > 0) available++;
            }
            if (available == 0) { backtrack(); return done; }
            if (available < width) { row = r; width = available; }
        }
        if (row < 0) { result = low.clone(); return done = true; }
        // Along this branch lower bounds have only increased. If none of
        // the original inequalities improved, the whole increment has
        // nonnegative net cost. Extra production in an already satisfied
        // row without consumers cannot help. Any completion minus that
        // increment is count-feasible at the ancestor. Only this proposal
        // moves to a sibling, never the physical search.
        if (!progress) { backtrack(); return done; }
        int depth = choices.size();
        if (checkpointDepth < 0 || (depth & (depth + 1)) == 0) {
            if (priorDebts == null) {
                long bytes = 128L + 320L * deficits.length;
                if (!budget.tryReserveSpare(bytes)) return done = true;
                memory += bytes;
                priorDebts = new BigInteger[deficits.length];
            }
            budget.charge(deficits.length);
            System.arraycopy(deficits, 0, priorDebts, 0, deficits.length);
            checkpointDepth = depth;
        }
        return branch(row);
    }

    private boolean propagate(int id) {
        var row = rows.get(id);
        BigInteger minimum = BigInteger.ZERO;
        int unknown = -1;
        feedback.beginRow();
        sequence++;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int v = term.getKey();
            var a = term.getValue();
            if (a.signum() == 0) continue;
            var bound = a.signum() > 0 ? low[v] : high[v];
            if (bound == null) {
                if (unknown >= 0) return true;
                unknown = v;
            } else {
                feedback.observe(v, a.signum() < 0);
                minimum = CountBounds.addProduct(minimum, a, bound);
            }
        }
        BigInteger slack = row.upper().subtract(minimum);
        if (unknown >= 0)
            return slack.signum() >= 0 ||
                    tighten(unknown, true, CountBounds.lowerQuotient(slack, row.terms().get(unknown)), id);
        if (slack.signum() < 0) return false;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int v = term.getKey();
            var a = term.getValue();
            var next = CountBounds.tightenedEnd(slack, a, low[v], high[v]);
            if (next != null && !tighten(v, a.signum() < 0, next, id)) return false;
        }
        return true;
    }

    private boolean branch(int row) {
        int best = -1, coverage = -1;
        BigInteger runs = null;
        for (int variable : producers.get(row)) {
            budget.check();
            BigInteger available = high[variable] == null ? null : high[variable].subtract(low[variable]);
            if (available != null && available.signum() <= 0) continue;
            BigInteger gain = rows.get(row).terms().get(variable).negate();
            BigInteger next = CheckedAmounts.ceilDiv(deficits[row], gain);
            if (available != null) next = next.min(available);
            int covers = 0;
            for (var edge : columns.get(variable)) {
                budget.check();
                if (edge.coefficient.signum() < 0 && deficits[edge.row].signum() > 0 &&
                        edge.coefficient.negate().multiply(next).compareTo(deficits[edge.row]) >= 0) covers++;
            }
            // Joint outputs get credit against all live debts, including ones
            // opened by a different path. Stable source order breaks ties.
            if (covers > coverage) { best = variable; runs = next; coverage = covers; }
        }
        if (best < 0) { backtrack(); return done; }
        if (!budget.tryReserve(CHANGE_BYTES)) return done = true;
        trailMemory += CHANGE_BYTES;
        BigInteger next = low[best].add(runs);
        choices.push(new Choice(trail.size(), best, next));
        if (!tighten(best, true, next, -1) && !done) backtrack();
        return done;
    }

    private boolean tighten(int variable, boolean minimum, BigInteger value, int row) {
        BigInteger old = minimum ? low[variable] : high[variable];
        if (old != null && (minimum ? value.compareTo(old) <= 0 : value.compareTo(old) >= 0)) return true;
        if (!choices.isEmpty()) {
            int[] depth = minimum ? lowDepth : highDepth;
            // Undo needs the value at this decision's entry, not every
            // intermediate bound reached while propagating around feedback.
            // Restoring the previous depth also permits a sibling decision
            // at the same depth to record its own first change.
            if (depth[variable] != choices.size()) {
                if (!budget.tryReserve(CHANGE_BYTES)) { done = true; return false; }
                trailMemory += CHANGE_BYTES;
                trail.add(new Change(variable, minimum, old, depth[variable]));
                depth[variable] = choices.size();
            }
        }
        // CountLowerCycle reconstructs the signed inequality from the
        // current box. A jump and the row's own tightening form one trail
        // change. Even a rejected branch must undo their combined debit.
        (minimum ? low : high)[variable] = value;
        if (row < 0) {
            feedback.beginRow();
            sequence++;
        }
        boolean conflict = feedback.update(variable, !minimum, row, sequence);
        if (minimum) updateDebts(variable, old);
        if (conflict) return false;
        if ((minimum ? low : high)[variable].bitLength() > 1024) { done = true; return false; }
        for (var edge : columns.get(variable)) {
            budget.check();
            // Only lower bounds of consumers and upper bounds of producers
            // participate in a row minimum.
            if (minimum == (edge.coefficient.signum() > 0)) enqueue(edge.row);
        }
        return !done && (high[variable] == null || low[variable].compareTo(high[variable]) <= 0);
    }

    private void updateDebts(int variable, BigInteger previous) {
        BigInteger difference = low[variable].subtract(previous);
        for (var edge : columns.get(variable)) {
            budget.charge(1 + (difference.bitLength() + edge.coefficient.bitLength()) / 64);
            deficits[edge.row] = deficits[edge.row].add(edge.coefficient.multiply(difference));
            if (deficits[edge.row].bitLength() > 2048) done = true;
        }
    }

    private void backtrack() {
        if (choices.isEmpty()) { done = true; return; }
        var choice = choices.pop();
        if (choices.size() <= checkpointDepth) checkpointDepth = -1;
        trailMemory -= CHANGE_BYTES; budget.release(CHANGE_BYTES);
        for (int i = trail.size() - 1; i >= choice.mark; i--) {
            budget.check(); var change = trail.remove(i);
            (change.minimum ? lowDepth : highDepth)[change.variable] = change.previousDepth;
            if (change.minimum) {
                var previous = low[change.variable];
                low[change.variable] = change.old;
                updateDebts(change.variable, previous);
            } else high[change.variable] = change.old;
            trailMemory -= CHANGE_BYTES; budget.release(CHANGE_BYTES);
        }
        feedback.restore(sequence);
        queue.clear(); queued.clear();
        // Reverse the allocation, not the whole recipe. This preserves mixed
        // solutions using fewer runs of this source plus another finite feed.
        if (!tighten(choice.variable, false, choice.value.subtract(BigInteger.ONE), -1)) { done = true; return; }
        enqueueAll();
    }

    private void enqueueAll() {
        // Install finite raw capacities before walking around feedback debts.
        // The second pass retains the original order of all other rows.
        for (int r = 0; r < rows.size(); r++) { budget.check(); if (producers.get(r).length == 0) enqueue(r); }
        for (int r = 0; r < rows.size(); r++) { budget.check(); enqueue(r); }
    }

    /** A rejected physical word may try another allocation, never become UNSAT. */
    boolean reject() {
        if (result == null) return false;
        result = null; done = false; backtrack();
        return !done;
    }

    private void enqueue(int row) {
        if (!queued.get(row)) { queued.set(row); queue.addLast(row); }
    }

    BigInteger[] result() { return result; }

    @Override public void close() {
        budget.release(memory + trailMemory); memory = 0; trailMemory = 0;
        trail.clear(); choices.clear();
    }
}
