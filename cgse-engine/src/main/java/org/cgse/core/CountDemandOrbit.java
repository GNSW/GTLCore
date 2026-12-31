// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.BitSet;

/**
 * Detect recurrent proposals before another traversal of a deficit cycle.
 * Match the active row and pending order, and all prices actually consulted.
 * Unused coproducts may accumulate indefinitely. Extra slack on those rows
 * is ignored, but consuming slack or changing a scored debt always counts
 * as progress. This retires a greedy proposal only. It never proves a bound.
 */
final class CountDemandOrbit implements AutoCloseable {
    private final PlanningBudget budget;
    private BigInteger[] point;
    private int[] order;
    private BitSet touched, ready;
    private int pivot, width;
    private long visits, checkpoint, probe, memory;

    CountDemandOrbit(PlanningBudget budget) { this.budget = budget; }

    void read(int row) {
        if (point != null) touched.set(row);
    }

    boolean repeats(int row, BigInteger[] debts, ArrayDeque<Integer> pending, BitSet queued) {
        int n = debts.length;
        if (++visits <= n) return false;
        if (point == null) {
            // Includes the retained immutable values in a full-width count repair.
            long bytes = 256L + 384L * n;
            if (!budget.tryReserveSpare(bytes)) { visits = 0; return false; }
            memory = bytes;
            point = new BigInteger[n];
            order = new int[n];
            touched = new BitSet(n);
            ready = new BitSet(n);
        } else if (visits >= probe && row == pivot) {
            probe = visits + n;
            if (matches(debts, pending, queued)) return true;
        }
        if (visits >= checkpoint) {
            // Checkpoints double in spacing. Each O(n) comparison requires
            // another n activations, even when the pivot is visited often.
            checkpoint = visits <= Long.MAX_VALUE / 2 ? 2 * visits : Long.MAX_VALUE;
            probe = visits + n;
            pivot = row;
            touched.clear();
            budget.charge(n);
            System.arraycopy(debts, 0, point, 0, n);
            width = 0;
            ready.clear();
            ready.or(queued);
            for (int i : pending) { budget.check(); order[width++] = i; }
        }
        touched.set(row);
        return false;
    }

    private boolean matches(BigInteger[] debts, ArrayDeque<Integer> pending, BitSet queued) {
        for (int i = 0; i < debts.length; i++) {
            budget.check();
            int cmp = debts[i].compareTo(point[i]);
            if (cmp > 0 || cmp < 0 && (touched.get(i) || point[i].signum() > 0)) return false;
        }
        if (pending.size() != width || !ready.equals(queued)) return false;
        int at = 0;
        for (int i : pending) { budget.check(); if (order[at++] != i) return false; }
        return true;
    }

    @Override public void close() {
        point = null; order = null; touched = ready = null;
        if (memory != 0) budget.release(memory);
        memory = visits = checkpoint = probe = 0;
    }
}
