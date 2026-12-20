// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;

import static org.cgse.core.PlanningBudget.Operation.INTEGER;

/**
 * Try a tight integral conversion first. Insert rows into a triangular
 * basis over the integers, eliminating with cross products. Completed
 * columns never change. The residual row must be zero. A fractional value
 * during back substitution can either abort the attempt or suggest a nearby
 * nonnegative count. In the second mode callers recheck ALL inequalities
 * independently. No failed equation or overflow yields a negative proof.
 */
final class CountLotBasis implements AutoCloseable {
    private final PlanningBudget budget;
    private final int size;
    private final long[][] pivots;
    private final long[] answer;
    private long[] row;
    private int column, offset, rank;
    private long factor, multiple, rhs;
    private long bytes;
    private boolean failed, nearest;
    private boolean reducing, dividing;
    private long content;
    private CountLotLine line;
    private double[] estimate;
    private int exactStart;
    private double residual;

    // Only use dense storage if it costs no more than a sparse copy.
    static CountLotBasis create(int size, long entries, PlanningBudget budget) {
        if (size <= 0 || ((long) size * size + 7) / 8 > entries ||
                (Long.MAX_VALUE - 512L - 56L * size) / size < 8L * size) return null;
        long bytes = 512L + 56L * size + 8L * size * size;
        return budget.tryReserve(bytes) ? new CountLotBasis(size, budget, bytes) : null;
    }

    private CountLotBasis(int size, PlanningBudget budget, long bytes) {
        this.budget = budget;
        this.size = size;
        this.bytes = bytes;
        pivots = new long[size][];
        answer = new long[size];
    }

    void begin(BigInteger rhs) {
        if (rhs.bitLength() > 63) { failed = true; return; }
        if (row == null) row = new long[size + 1];
        row[size] = rhs.longValue();
        offset = column = 0;
    }

    void term(int j, BigInteger coefficient) {
        if (coefficient.bitLength() > 63) failed = true;
        else if (!failed) row[j] = coefficient.longValue();
    }

    boolean failed() { return failed; }

    private static long gcd(long a, long b) {
        while (b != 0) {
            long r = a % b;
            a = b;
            b = r;
        }
        return a;
    }

    boolean insert() {
        if (failed) return true;
        try {
            for (int moves = 0; moves < 32; moves++) {
                // Normalize a newly chosen pivot once. Without dividing out
                // the unit scale, successive cross products grow very fast.
                if (reducing) {
                    budget.operation(INTEGER, 64);
                    if (dividing) row[offset] /= content;
                    else content = gcd(content, row[offset]);
                    offset++;
                    if (!dividing && (content == 1 || content == -1)) offset = size + 1;
                    if (offset <= size) continue;
                    if (!dividing && content != 1 && content != -1) {
                        dividing = true;
                        offset = column;
                        continue;
                    }
                    reducing = dividing = false;
                    pivots[column] = row;
                    rank++;
                    row = null;
                    return true;
                }
                if (offset == 0) {
                    if (column == size) { failed = row[size] != 0; return true; }
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    if (row[column] == 0) { column++; continue; }
                    var pivot = pivots[column];
                    if (pivot == null) {
                        content = row[column];
                        reducing = true;
                        offset = column + 1;
                        continue;
                    }
                    multiple = row[column];
                    factor = pivot[column];
                    budget.operation(INTEGER, 64);
                    long common = gcd(factor, multiple);
                    if (common != 1 && common != -1) {
                        factor /= common;
                        multiple /= common;
                    }
                    row[column] = 0;
                    offset = column + 1;
                }
                var pivot = pivots[column];
                int end = offset + Math.min(32 - moves, size + 1 - offset);
                budget.operations(INTEGER, 64, end - offset);
                for (; offset < end; offset++, moves++)
                    row[offset] = Math.subtractExact(Math.multiplyExact(row[offset], factor),
                            Math.multiplyExact(multiple, pivot[offset]));
                if (offset > size) { column++; offset = 0; }
            }
            return false;
        } catch (ArithmeticException overflow) {
            failed = true;
            return true;
        }
    }

    void solve(boolean nearest) {
        this.nearest = nearest;
        column = size - 1;
        offset = 0;
        if (rank == size - 1 && !failed && budget.tryReserve(2048L + 8L * size)) {
            bytes += 2048L + 8L * size;
            line = new CountLotLine(pivots, answer, budget);
        }
    }

    boolean step() {
        if (failed) return true;
        if (line != null) {
            if (!line.advance()) return false;
            failed = line.failed();
            return true;
        }
        try {
            for (int moves = 0; moves < 32 && column >= 0; moves++) {
                var pivot = pivots[column];
                if (offset == 0) {
                    budget.operation(INTEGER, 64);
                    if (pivot == null) { column--; continue; }
                    offset = column + 1;
                    rhs = pivot[size];
                    residual = rhs;
                }
                int end = offset + Math.min(32 - moves, size - offset);
                if (end > offset) budget.operations(INTEGER, 64, end - offset);
                for (; offset < end; offset++, moves++) {
                    if (estimate == null)
                        rhs = Math.subtractExact(rhs, Math.multiplyExact(pivot[offset], answer[offset]));
                    else residual -= pivot[offset] * (offset >= exactStart ? answer[offset] : estimate[offset]);
                }
                if (offset == size) {
                    long coefficient = pivot[column];
                    if (nearest && (estimate != null || rhs % coefficient != 0 ||
                            (rhs != 0 && (rhs ^ coefficient) < 0))) {
                        // Feeding rounded coordinates back into the next
                        // equation can amplify the error. Keep fractions for
                        // the proposal only. Projection.check replays all rows
                        // in exact arithmetic before accepting any lot.
                        if (estimate == null) {
                            long extra = 24L + 8L * size;
                            if (!budget.tryReserve(extra)) { failed = true; return true; }
                            bytes += extra;
                            estimate = new double[size];
                            exactStart = column + 1;
                            residual = rhs;
                        }
                        double value = residual / coefficient;
                        if (!Double.isFinite(value)) { failed = true; return true; }
                        estimate[column] = value;
                        answer[column] = Math.max(0L, Math.round(value));
                    } else {
                        long count = rhs / coefficient;
                        if (count < 0 || rhs % coefficient != 0) { failed = true; return true; }
                        answer[column] = count;
                    }
                    column--;
                    offset = 0;
                }
            }
            return column < 0;
        } catch (ArithmeticException overflow) {
            failed = true;
            return true;
        }
    }

    BigInteger count(int j) { return BigInteger.valueOf(answer[j]); }

    @Override public void close() {
        budget.release(bytes);
        bytes = 0;
    }
}
