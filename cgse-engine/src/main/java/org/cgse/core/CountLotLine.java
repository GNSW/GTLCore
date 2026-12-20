// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.valueOf;
import static org.cgse.core.PlanningBudget.Operation.INTEGER;

/**
 * Integer back substitution with one free column. The processed suffix has
 * x = point + step*t, 0 <= t <= last (possibly unbounded). Each new pivot
 * restricts t to one residue class and a half-line. Rebase at their first
 * common point. No scan up to the batch size and no floating-point bounds.
 *
 * This supplies a candidate for the selected equations only. Unrepresentable
 * intermediates or an empty intersection leave the inequalities untouched.
 */
final class CountLotLine {
    private final PlanningBudget budget;
    private final long[][] pivots;
    private final long[] point, step;
    private BigInteger last;
    private int i, j;
    private long rhs, slope, shift, period;
    private boolean updating, failed;

    CountLotLine(long[][] pivots, long[] point, PlanningBudget budget) {
        this.pivots = pivots;
        this.point = point;
        this.budget = budget;
        step = new long[point.length];
        i = point.length - 1;
    }

    boolean failed() { return failed; }

    boolean advance() {
        try {
            for (int work = 0; work < 32 && i >= 0; work++) {
                long[] row = pivots[i];
                if (j == 0) {
                    budget.operation(INTEGER, 64);
                    if (row == null) {
                        step[i--] = 1;
                        continue;
                    }
                    rhs = row[point.length];
                    slope = 0;
                    j = i + 1;
                }
                if (j < point.length) {
                    if (updating) {
                        if (step[j] != 0) {
                            budget.operations(INTEGER, 64, 2);
                            point[j] = Math.addExact(point[j], Math.multiplyExact(step[j], shift));
                            step[j] = Math.multiplyExact(step[j], period);
                        }
                    } else {
                        budget.operations(INTEGER, 64, 2);
                        rhs = Math.subtractExact(rhs, Math.multiplyExact(row[j], point[j]));
                        slope = Math.addExact(slope, Math.multiplyExact(row[j], step[j]));
                    }
                    j++;
                    continue;
                }
                if (!updating) {
                    if (!intersect(row[i])) { failed = true; return true; }
                    if (shift != 0 || period != 1) {
                        updating = true;
                        j = i + 1;
                        continue;
                    }
                }
                updating = false;
                j = 0;
                i--;
            }
            return i < 0;
        } catch (ArithmeticException overflow) {
            failed = true;
            return true;
        }
    }

    private boolean intersect(long coefficient) {
        // coefficient * x[i] + slope * t = rhs
        if (slope == 0) {
            if (rhs % coefficient != 0 || rhs / coefficient < 0) return false;
            point[i] = rhs / coefficient;
            shift = 0;
            period = 1;
            return true;
        }
        budget.operations(INTEGER, 128, 12);
        var a = valueOf(coefficient);
        var b = valueOf(slope);
        var c = valueOf(rhs);
        var g = a.gcd(b);
        if (c.remainder(g).signum() != 0) return false;
        var stride = a.divide(g).abs();
        var begin = stride.equals(ONE) ? ZERO :
                c.divide(g).multiply(b.divide(g).modInverse(stride)).mod(stride);
        var start = c.subtract(b.multiply(begin)).divide(a);
        var change = b.negate().multiply(stride).divide(a);
        if (start.signum() < 0) {
            if (change.signum() <= 0) return false;
            var offset = start.negate().subtract(ONE).divide(change).add(ONE);
            begin = begin.add(offset.multiply(stride));
            start = start.add(offset.multiply(change));
        }
        if (last != null) {
            if (begin.compareTo(last) > 0) return false;
            last = last.subtract(begin).divide(stride);
        }
        if (change.signum() < 0) {
            var bound = start.divide(change.negate());
            last = last == null ? bound : last.min(bound);
        }
        shift = begin.longValueExact();
        point[i] = start.longValueExact();
        // We can still return the first feasible point if the next
        // stride would take the free column beyond signed long range.
        boolean fixed = ZERO.equals(last) || stride.bitLength() > 63;
        period = fixed ? 0 : stride.longValueExact();
        step[i] = fixed ? 0 : change.longValueExact();
        return true;
    }
}
