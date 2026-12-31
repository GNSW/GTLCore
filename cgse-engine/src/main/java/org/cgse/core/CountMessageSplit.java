// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Factor a wide integer equality into two small sums without introducing a
 * carry variable. Both children keep the original coordinates, including a
 * variable whose coefficient contributes to both sums.
 */
record CountMessageSplit(ExactLinearProgram.Constraint quotient,
                         ExactLinearProgram.Constraint remainder) {
    static CountMessageSplit find(Map<Integer, BigInteger> terms, BigInteger rhs,
                                  BigInteger[] lower, BigInteger[] upper,
                                  int range, PlanningBudget budget) {
        // A common batch unit can survive on only a subset of the columns.
        // Try distinct pair gcds, including each magnitude itself. No scan
        // depends on the size of the coefficients or on the order quantity.
        var magnitudes = new TreeSet<BigInteger>(Comparator.reverseOrder());
        for (var entry : terms.entrySet()) {
            budget.check();
            int i = entry.getKey();
            if (lower[i].equals(upper[i])) rhs = rhs.subtract(entry.getValue().multiply(lower[i]));
            else magnitudes.add(entry.getValue().abs());
        }
        var pending = new TreeSet<BigInteger>(Comparator.reverseOrder());
        long retained = 0;
        try {
            // Once the next magnitude is a, every unseen pair gcd is <= a.
            // Test larger candidates immediately without building the full
            // pair product. The first sparse physical batch often suffices.
            for (var a : magnitudes) {
                if (a.compareTo(BigInteger.ONE) <= 0) break;
                while (!pending.isEmpty() && pending.first().compareTo(a) > 0) {
                    var d = pending.pollFirst();
                    long bytes = bytes(d);
                    retained -= bytes;
                    budget.release(bytes);
                    var result = split(terms, rhs, lower, upper, d, range, budget);
                    if (result != null) return result;
                }
                var direct = split(terms, rhs, lower, upper, a, range, budget);
                if (direct != null) return direct;
                for (var b : magnitudes.headSet(a)) {
                    budget.operation(PlanningBudget.Operation.INTEGER, b.bitLength());
                    var d = a.gcd(b);
                    if (d.equals(BigInteger.ONE) || magnitudes.contains(d) || pending.contains(d)) continue;
                    long bytes = bytes(d);
                    if (!budget.tryReserveSpare(bytes)) return null;
                    retained += bytes;
                    pending.add(d);
                }
            }
            for (var d : pending) {
                var result = split(terms, rhs, lower, upper, d, range, budget);
                if (result != null) return result;
            }
            return null;
        } finally {
            budget.release(retained);
        }
    }

    private static long bytes(BigInteger divisor) {
        return 144L + (divisor.bitLength() + 7L) / 8;
    }

    private static CountMessageSplit split(Map<Integer, BigInteger> terms, BigInteger rhs,
                                           BigInteger[] lower, BigInteger[] upper,
                                           BigInteger d, int range, PlanningBudget budget) {
        var high = new LinkedHashMap<Integer, BigInteger>();
        var low = new LinkedHashMap<Integer, BigInteger>();
        var first = BigInteger.ZERO;
        var span = BigInteger.ZERO;
        var half = d.shiftRight(1);
        var ambiguous = d.shiftLeft(1).subtract(BigInteger.ONE);
        for (var entry : terms.entrySet()) {
            int i = entry.getKey();
            if (lower[i].equals(upper[i])) continue;
            var a = entry.getValue();
            budget.operation(PlanningBudget.Operation.INTEGER, a.bitLength());
            // Choose the nearest multiple. Keep ties symmetric under
            // negating the whole row.
            var r = a.remainder(d);
            if (r.abs().compareTo(half) > 0) r = r.signum() > 0 ? r.subtract(d) : r.add(d);
            var q = a.subtract(r).divide(d);
            if (q.signum() != 0) high.put(i, q);
            if (r.signum() == 0) continue;
            low.put(i, r);
            first = first.add(r.multiply(r.signum() > 0 ? lower[i] : upper[i]));
            span = span.add(r.abs().multiply(upper[i].subtract(lower[i])));
            // The first nonnegative representative is at most d-1. An
            // interval spanning 2d-1 already contains a second one.
            if (span.compareTo(ambiguous) >= 0) return null;
        }
        if (low.isEmpty() || high.isEmpty()) return null;
        // R must equal rhs modulo d. The first such total in the box must
        // fit, and the next must be outside. Otherwise a carry is possible.
        var offset = rhs.subtract(first).mod(d);
        if (offset.compareTo(span) > 0 || offset.add(d).compareTo(span) <= 0) return null;
        var lowTarget = first.add(offset);
        var remainder = reduce(low, lowTarget, lower, upper, range, budget);
        if (remainder == null) return null;
        var quotient = reduce(high, rhs.subtract(lowTarget).divide(d), lower, upper, range, budget);
        return quotient == null ? null : new CountMessageSplit(quotient, remainder);
    }

    private static ExactLinearProgram.Constraint reduce(Map<Integer, BigInteger> terms, BigInteger rhs,
                                                        BigInteger[] lower, BigInteger[] upper,
                                                        int range, PlanningBudget budget) {
        BigInteger gcd = BigInteger.ZERO;
        for (var a : terms.values()) {
            budget.check();
            gcd = gcd.gcd(a);
        }
        if (rhs.remainder(gcd).signum() != 0) return null;
        var room = BigInteger.valueOf(range);
        for (var entry : terms.entrySet()) {
            int i = entry.getKey();
            budget.check();
            var a = entry.getValue().divide(gcd);
            room = room.subtract(a.abs().multiply(upper[i].subtract(lower[i])));
            if (room.signum() < 0) return null;
            entry.setValue(a);
        }
        return new ExactLinearProgram.Constraint(terms, rhs.divide(gcd));
    }
}
