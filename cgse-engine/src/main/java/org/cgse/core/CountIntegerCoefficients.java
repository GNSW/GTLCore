// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Integer-equivalent GCD scaling with one exceptional coefficient. */
final class CountIntegerCoefficients {

    private CountIntegerCoefficients() {}

    static ExactLinearProgram.Constraint simplify(ExactLinearProgram.Constraint row, BigInteger[] lower,
                                                  BigInteger[] upper, PlanningBudget budget) {
        int n = row.terms().size();
        if (n < 2 || n == Integer.MAX_VALUE) return row;
        long bytes = 256L + 160L * n;
        if (!budget.tryReserveSpare(bytes)) return row;
        try {
            var terms = new ArrayList<>(row.terms().entrySet());
            BigInteger[] prefix = new BigInteger[n + 1], suffix = new BigInteger[n + 1];
            prefix[0] = suffix[n] = BigInteger.ZERO;
            for (int i = 0; i < n; i++) {
                budget.check();
                prefix[i + 1] = gcd(prefix[i], terms.get(i).getValue());
                suffix[n - i - 1] = gcd(suffix[n - i], terms.get(n - i - 1).getValue());
            }
            for (int i = 0; i < n; i++) {
                budget.check();
                var term = terms.get(i);
                int id = term.getKey();
                if (upper[id] == null) continue;
                BigInteger span = upper[id].subtract(lower[id]);
                if (span.signum() <= 0) continue;
                BigInteger gcd = gcd(prefix[i], suffix[i + 1]);
                if (gcd.compareTo(BigInteger.ONE) <= 0 || term.getValue().remainder(gcd).signum() == 0) continue;
                var a = term.getValue();
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(a.bitLength(), lower[id].bitLength()));
                var residual = row.upper().subtract(a.multiply(lower[id]));
                var base = IntegerBounds.floor(residual, gcd);
                var coefficient = base.subtract(IntegerBounds.floor(residual.subtract(a), gcd));
                // f(t) = floor((residual - a*t) / gcd) has successive
                // differences in two consecutive integers. Their mean can
                // equal the first difference only when all are equal.
                if (!span.equals(BigInteger.ONE)) {
                    budget.operation(PlanningBudget.Operation.INTEGER, Math.max(a.bitLength(), span.bitLength()));
                    var last = IntegerBounds.floor(residual.subtract(a.multiply(span)), gcd);
                    budget.operation(PlanningBudget.Operation.INTEGER, Math.max(coefficient.bitLength(), span.bitLength()));
                    if (!last.equals(base.subtract(coefficient.multiply(span)))) continue;
                }
                // Every other term is divisible by gcd. The rounded RHS as a
                // function of this variable is exactly affine on its ENTIRE
                // domain, so this transformation preserves every integer point.
                var scaled = new ExactLinearProgram.RowBuilder();
                for (var original : terms) {
                    budget.check();
                    BigInteger value = original.getKey() == id ? coefficient : original.getValue().divide(gcd);
                    if (value.signum() != 0) scaled.add(original.getKey(), value);
                }
                return CountReduction.normalize(scaled.build(base.add(coefficient.multiply(lower[id]))));
            }
            return row;
        } finally {
            budget.release(bytes);
        }
    }

    private static BigInteger gcd(BigInteger a, BigInteger b) {
        return a.equals(BigInteger.ONE) || b.equals(BigInteger.ONE) ? BigInteger.ONE : a.gcd(b);
    }

}
