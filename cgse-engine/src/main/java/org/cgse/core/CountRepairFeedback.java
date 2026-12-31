// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.List;

/**
 * Rank interchangeable sources during integer repair. A source can look cheap
 * because it opens only one other debt, yet paying that debt may consume all
 * its output. Follow actual increases through single-supplier rows.
 *
 * For debt D and yield Y of the proposed source, suppose paying the last
 * added debt E requires a recipe yielding g that consumes c of our material.
 * Multiply D by g and add c*E, eliminating that forced recipe. Iterate along
 * the path. When this source also incurs the last debt at a cost at least Y
 * in the new units, a positive combined debt remains positive if we repeat
 * these choices. Stocks enter with negative debt, so a funded conversion
 * may still close the gap. Other actions or coproducts can change the choice:
 * this is an ordering hint only, never an exclusion or a proof of shortage.
 */
final class CountRepairFeedback {
    private final List<ExactLinearProgram.Constraint> rows;
    private final int[] producer, parent;
    private final long[] changed;
    private final BigInteger[] debts;
    private final Runnable charge;

    CountRepairFeedback(List<ExactLinearProgram.Constraint> rows, int[] producer, BigInteger[] debts, Runnable charge) {
        this.rows = rows;
        this.producer = producer;
        this.debts = debts;
        this.charge = charge;
        parent = new int[rows.size()];
        changed = new long[rows.size()];
    }

    void raised(int row, int cause, long step) {
        parent[row] = cause;
        changed[row] = step;
    }

    /** Test a direct return while its incidence is already being scored. */
    boolean directLoss(int row, BigInteger yield, int input, BigInteger use) {
        int v = producer[input];
        if (v < 0) return false;
        var cost = rows.get(row).terms().get(v);
        if (cost == null || cost.signum() <= 0) return false;
        charge.run();
        var output = rows.get(input).terms().get(v).negate();
        return use.multiply(cost).compareTo(output.multiply(yield)) >= 0 &&
                debts[row].multiply(output).add(debts[input].multiply(cost)).signum() > 0;
    }

    boolean pathLoss(int row, int source, BigInteger yield, CountDemandOrbit orbit) {
        int at = row;
        BigInteger price = BigInteger.ONE, debt = debts[row];
        // Strictly decreasing timestamps keep the walk finite, including
        // when the same requirement has been raised more than once.
        for (long stamp = Long.MAX_VALUE; changed[at] != 0 && changed[at] < stamp; ) {
            stamp = changed[at];
            int prior = parent[at];
            int v = producer[prior];
            if (v < 0 || v == source) break;
            charge.run();
            var cost = rows.get(at).terms().get(v);
            if (cost == null || cost.signum() <= 0) break;
            var other = rows.get(row).terms().get(v);
            if (other != null && other.signum() < 0) break;
            var terms = rows.get(prior).terms();
            var delivered = terms.get(v).negate();
            price = price.multiply(cost);
            orbit.read(prior);
            debt = debt.multiply(delivered).add(price.multiply(debts[prior]));
            yield = yield.multiply(delivered);
            var use = terms.get(source);
            if (use != null && use.signum() > 0 && debt.signum() > 0 &&
                    price.multiply(use).compareTo(yield) >= 0) return true;
            // Keep hint arithmetic within the projection's coefficient width.
            if (price.bitLength() > 1024 || yield.bitLength() > 1024) break;
            at = prior;
        }
        return false;
    }
}
