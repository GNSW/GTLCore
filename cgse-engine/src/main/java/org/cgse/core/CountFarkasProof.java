// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;
import static org.cgse.core.CheckedAmounts.*;

/**
 * Sparse certificate for a shortage that spans multiple interchangeable
 * sources. Each original row A x <= b may first be divided by the gcd of A,
 * rounding b down because all firing counts are integers. Solve the resulting
 * relaxation over the rationals. A stuck pivot only proposes multipliers.
 *
 * Before reporting a conflict, verify independently on that input that
 * y >= 0, y A >= 0 and y b < 0. This excludes every nonnegative integral x.
 * A feasible relaxation, failed pivot check or stop supplies no conclusion.
 */
final class CountFarkasProof implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private enum Phase { SCALE, INSERT, SOLVE, VERIFY, DONE }

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> rows;
    private final long allowance;
    private long work, memory;
    private CountDualTableau tableau;
    private BigInteger[] scales, sums;
    private BigInteger scale, weight, upper = ZERO;
    private Iterator<Map.Entry<Integer, BigInteger>> entries;
    private int index, negativeSums;
    private boolean blocked;
    private Phase phase = Phase.SCALE;

    CountFarkasProof(int variables, List<ExactLinearProgram.Constraint> rows, PlanningBudget budget, long allowance) {
        this.rows = rows;
        this.budget = budget;
        this.allowance = Math.min(allowance, budget.remainingWork());
        long bytes = 1024L + 112L * rows.size() + 160L * variables;
        if (this.allowance <= 0 || !budget.tryReserve(bytes)) { phase = Phase.DONE; return; }
        memory = bytes;
        scales = new BigInteger[rows.size()];
        sums = new BigInteger[variables];
        tableau = CountDualTableau.prices(variables, budget);
    }

    boolean step() {
        if (phase == Phase.DONE) return true;
        long before = budget.threadTicks();
        try {
            budget.checkpoint();
            if (work >= allowance) return finish();
            if (phase == Phase.SOLVE) {
                if (!tableau.step()) return false;
                if (!tableau.hasSeparator()) return finish();
                index = 0;
                phase = Phase.VERIFY;
                return false;
            }
            for (int i = 0; i < 64 && index < rows.size(); i++) {
                budget.check();
                var row = rows.get(index);
                if (phase == Phase.SCALE) {
                    if (entries == null) {
                        scale = ZERO;
                        entries = row.terms().entrySet().iterator();
                    }
                    if (!scale.equals(ONE) && entries.hasNext()) {
                        scale = gcd(scale, entries.next().getValue());
                        continue;
                    }
                    if (scale.signum() == 0) scale = ONE;
                    scales[index] = scale;
                    if (!tableau.begin(floor(row.upper()))) return finish();
                    entries = row.terms().entrySet().iterator();
                    phase = Phase.INSERT;
                } else if (phase == Phase.INSERT) {
                    if (entries.hasNext()) {
                        var e = entries.next();
                        if (!tableau.term(e.getKey(), quotient(e.getValue(), scale).negate())) return finish();
                    } else {
                        tableau.end();
                        entries = null;
                        index++;
                        phase = Phase.SCALE;
                    }
                } else if (entries == null) {
                    weight = tableau.separatorWeight(index);
                    if (weight.signum() < 0) return finish();
                    if (weight.signum() == 0) { index++; continue; }
                    scale = scales[index];
                    upper = upper.add(weight.multiply(floor(row.upper())));
                    entries = row.terms().entrySet().iterator();
                } else if (entries.hasNext()) {
                    var e = entries.next();
                    int j = e.getKey();
                    var old = sums[j] == null ? ZERO : sums[j];
                    var value = old.add(weight.multiply(quotient(e.getValue(), scale)));
                    if (value.bitLength() > Math.max(512, old.bitLength())) {
                        long extra = (value.bitLength() + 7L) / 8;
                        if (!budget.tryReserve(extra)) return finish();
                        memory += extra;
                    }
                    if (old.signum() < 0) negativeSums--;
                    if (value.signum() < 0) negativeSums++;
                    sums[j] = value;
                } else {
                    entries = null;
                    index++;
                }
            }
            if (index < rows.size()) return false;
            // All original rows are now accounted for. Publish in this
            // turn, including when the last row closed exactly at the cut.
            if (phase == Phase.VERIFY) {
                blocked = upper.signum() < 0 && negativeSums == 0;
                return finish();
            }
            phase = Phase.SOLVE;
            return false;
        } finally {
            work += charges.add(budget, before);
        }
    }

    private BigInteger floor(BigInteger rhs) {
        if (scale.equals(ONE)) return rhs;
        return quotient(rhs.subtract(rhs.mod(scale)), scale);
    }

    private boolean finish() {
        phase = Phase.DONE;
        return true;
    }

    boolean blocked() { return blocked; }

    /** Sensitivity of an already verified cut to adding stock on one
     * material row. Rounding precedes weighting. This ranks two physical
     * repairs on the same cut without adding unlike units together. */
    record Price(BigInteger weight, BigInteger scale, BigInteger remainder) {
        BigInteger credit(BigInteger purchase) {
            return weight.multiply(purchase.add(remainder).divide(scale));
        }
    }

    Price price(int row) {
        if (!blocked) throw new IllegalStateException("No verified separator");
        var lambda = tableau.separatorWeight(row);
        if (lambda.signum() == 0) return null;
        return new Price(lambda, scales[row], rows.get(row).upper().mod(scales[row]));
    }

    @Override public void close() {
        if (tableau != null) { tableau.close(); tableau = null; }
        budget.release(memory);
        memory = 0;
    }
}
