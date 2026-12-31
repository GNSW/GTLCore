// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;

/** Exact integer coordinates. Signed endpoints are never clipped to material quantities. */
final class IntegerBounds {
    private IntegerBounds() {}

    static BigInteger floor(BigInteger n, BigInteger d) {
        if (d.signum() < 0) return CheckedAmounts.floorDiv(n.negate(), d.negate());
        if (d.signum() == 0) throw new ArithmeticException("Division by zero");
        return CheckedAmounts.floorDiv(n, d);
    }

    static BigInteger ceil(BigInteger n, BigInteger d) {
        if (d.signum() < 0) {
            n = n.negate();
            d = d.negate();
        }
        if (d.signum() == 0) throw new ArithmeticException("Division by zero");
        return n.signum() <= 0 ? CheckedAmounts.quotient(n, d) : CheckedAmounts.ceilDiv(n, d);
    }

    /** A Boolean coordinate may be fixed. An offset pair x in {k,k+1}
     * instead needs an explicit shift to use Boolean arithmetic. */
    static boolean binary(BigInteger low, BigInteger high) {
        return high != null && low.signum() >= 0 && high.compareTo(BigInteger.ONE) <= 0
                && low.compareTo(high) <= 0;
    }

    static boolean consecutive(BigInteger low, BigInteger high) {
        return high != null && high.subtract(low).equals(BigInteger.ONE);
    }

    /** In x = a*y + b, pull one endpoint of x back to y. The caller
     * chooses the desired side of y, including any sign reversal. */
    static BigInteger preimage(BigInteger value, BigInteger a, BigInteger b, boolean minimum, PlanningBudget budget) {
        if (value == null) return null;
        if (b.signum() != 0) {
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(value.bitLength(), b.bitLength()));
            value = value.subtract(b);
        }
        if (a.equals(BigInteger.ONE)) return value;
        if (a.signum() < 0) {
            a = a.negate();
            value = value.negate();
            if (a.equals(BigInteger.ONE)) return value;
        }
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(value.bitLength(), a.bitLength()));
        return minimum ? ceil(value, a) : floor(value, a);
    }

    /** Constants do not narrow a free coordinate. Their consistency is
     * checked in the original model. A crossed interval stays crossed. */
    static void intersect(BigInteger[] low, BigInteger[] high, int id, BigInteger scale, BigInteger offset,
                          BigInteger sourceLow, BigInteger sourceHigh, PlanningBudget budget) {
        if (scale.signum() == 0) return;
        boolean increasing = scale.signum() > 0;
        var l = preimage(increasing ? sourceLow : sourceHigh, scale, offset, true, budget);
        var h = preimage(increasing ? sourceHigh : sourceLow, scale, offset, false, budget);
        if (l != null) low[id] = low[id].max(l);
        if (h != null && (high[id] == null || h.compareTo(high[id]) < 0)) high[id] = h;
    }
}
