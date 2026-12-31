// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import org.cgse.core.ExactLinearProgram.Constraint;

/**
 * Candidate-only trial on a finite box. Propagate marked rows in both
 * directions without materializing their opposites or copying the matrix.
 * The mask is a hint. No bound, conflict or negative conclusion escapes.
 */
final class CountTightBox implements CountContinuation {
    private final PlanningBudget.Meter meter = new PlanningBudget.Meter();
    private final PlanningBudget budget;
    private final long cap;
    private final List<Constraint> rows;
    private final BitSet tight;
    private final BigInteger[] lo, hi, low, high;
    private BigInteger[] point;
    private int row, remaining;
    private long limit, memory, edits;
    private boolean paused, done, changed, checking;

    static CountTightBox open(List<Constraint> rows, BitSet tight, BigInteger[] lo, BigInteger[] hi,
                              PlanningBudget budget, long cap, long quantum) {
        if (cap <= 0 || quantum <= 0 || tight.isEmpty() || tight.length() > rows.size()
                || lo.length != hi.length) return null;
        long before = budget.threadTicks();
        budget.wordOperations(lo.length,lo.length);
        long bytes = 1024L + 224L*lo.length + 8L*((rows.size()+63L)>>>6);
        int unfixed = 0;
        for (int j=0; j<lo.length; j++) {
            if (lo[j] == null || hi[j] == null || lo[j].compareTo(hi[j]) > 0) return null;
            if (!lo[j].equals(hi[j])) unfixed++;
            bytes += 2L*((lo[j].bitLength()+7L)/8 + (hi[j].bitLength()+7L)/8);
        }
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var arm = new CountTightBox(rows,tight,lo,hi,budget,cap,bytes,unfixed);
            arm.meter.includeSearchTicks(budget.threadTicks()-before);
            arm.limit = CountContinuation.deadline(arm.work(),quantum,budget);
            return arm;
        } catch (RuntimeException | Error fail) {
            budget.release(bytes);
            throw fail;
        }
    }

    private CountTightBox(List<Constraint> rows, BitSet tight, BigInteger[] lo, BigInteger[] hi,
                          PlanningBudget budget, long cap, long bytes, int free) {
        this.rows = rows;
        this.budget = budget;
        this.cap = cap;
        budget.wordOperations(0,4*lo.length+(tight.length()>>>6));
        this.lo = lo.clone();
        this.hi = hi.clone();
        low = lo.clone();
        high = hi.clone();
        this.tight = (BitSet)tight.clone();
        memory = bytes;
        remaining = free;
        checking = free == 0;
    }

    // Intersecting a row changes only endpoints opposite its minimizing
    // corner. The same exact slack therefore applies to every term.
    private boolean intersect(Constraint r, boolean reverse) {
        var min = BigInteger.ZERO;
        for (var t : r.terms().entrySet()) {
            int j = t.getKey();
            var a = reverse ? t.getValue().negate() : t.getValue();
            var corner = a.signum() < 0 ? high[j] : low[j];
            budget.operations(PlanningBudget.Operation.INTEGER,Math.max(a.bitLength(),corner.bitLength()),1);
            min = CountBounds.addProduct(min,a,corner);
        }
        var room = (reverse ? r.upper().negate() : r.upper()).subtract(min);
        if (room.signum() < 0) return false;
        for (var t : r.terms().entrySet()) {
            int j = t.getKey();
            var a = reverse ? t.getValue().negate() : t.getValue();
            budget.operations(PlanningBudget.Operation.INTEGER,Math.max(room.bitLength(),a.bitLength()),1);
            var x = CountBounds.tightenedEnd(room,a,low[j],high[j]);
            if (x == null) continue;
            if (a.signum() > 0) high[j] = x;
            else low[j] = x;
            if (low[j].equals(high[j])) remaining--;
            changed = true;
            edits++;
        }
        return true;
    }

    @Override public boolean step() {
        if (done || paused) return true;
        try (var ignored = meter.enter(budget)) {
            budget.checkpoint();
            if (work() >= cap) return done = true;
            if (work() >= limit) return paused = true;
            int k = row++;
            budget.wordOperations(0,1);
            var r = rows.get(k);
            if (checking) {
                if (!CountBounds.holds(r,low,budget)) return done = true;
                if (row == rows.size()) {
                    point = low;
                    return done = true;
                }
            } else if (!intersect(r,false) || tight.get(k) && !intersect(r,true)) {
                return done = true;
            } else if (remaining == 0) {
                row = 0;
                checking = true;
            } else if (row == rows.size()) {
                if (!changed) return done = true;
                row = 0;
                changed = false;
            }
            return false;
        } catch (RuntimeException | Error fail) {
            close();
            throw fail;
        }
    }

    @Override public BigInteger[] counts() { return point; }
    @Override public long progress() { return edits; }
    @Override public long work() { return meter.search(); }
    @Override public boolean paused() { return paused; }
    @Override public void resume(long quantum) {
        if (done) return;
        try {
            limit = CountContinuation.deadline(work(),quantum,budget);
            paused = false;
        } catch (RuntimeException | Error fail) {
            close();
            throw fail;
        }
    }
    @Override public boolean matches(List<Constraint> rows, BigInteger[] lower, BigInteger[] upper) {
        return memory != 0 && this.rows == rows && Arrays.equals(lo,lower) && Arrays.equals(hi,upper);
    }
    @Override public void close() {
        budget.release(memory);
        memory = 0;
        paused = false;
        done = true;
    }
}
