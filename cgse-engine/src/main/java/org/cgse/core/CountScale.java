// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;

/** Optional divisible-count witness. Failure never restricts the original integer domain. */
final class CountScale implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final boolean factor;
    private CountQuickSolve search;
    private final Deque<BigInteger> factors = new ArrayDeque<>();
    private BigInteger scale;
    private BigInteger[] counts;
    private long work;
    private boolean prepared;

    CountScale(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this(rows, lower, upper, budget, true);
    }

    CountScale(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget, boolean factor) {
        this.budget = budget;
        this.factor = factor;
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
    }

    private void prepare() {
        prepared = true;
        if (lower.length == 0) return;
        BigInteger divisor = BigInteger.ZERO, negative = BigInteger.ZERO, positive = BigInteger.ZERO;
        BigInteger coupledNegative = BigInteger.ZERO, coupledPositive = BigInteger.ZERO;
        for (var row : rows) {
            budget.check();
            if (row.terms().isEmpty()) continue;
            divisor = divisor.gcd(row.upper());
            if (row.upper().signum() < 0) negative = negative.gcd(row.upper());
            else if (row.upper().signum() > 0) positive = positive.gcd(row.upper());
            if (row.terms().size() > 1) {
                if (row.upper().signum() < 0) coupledNegative = coupledNegative.gcd(row.upper());
                else if (row.upper().signum() > 0) coupledPositive = coupledPositive.gcd(row.upper());
            }
        }
        var candidates = new LinkedHashSet<BigInteger>();
        addFactors(candidates, divisor);
        // Extra stock or a slightly smaller order can break the common GCD.
        // A divisible witness is still useful: round each scaled inequality
        // inward and allow surplus to remain unused. Neither its failure nor
        // any conflict learned in this restricted domain leaves this strategy.
        addFactors(candidates, negative);
        // Propagated singleton bounds may have arbitrary rounding remainders.
        // Use coupled material rows to propose factors too, while still keeping
        // every singleton bound in the candidate problem and final verification.
        addFactors(candidates, coupledNegative);
        addFactors(candidates, positive);
        addFactors(candidates, coupledPositive);
        // Small factors are useful too when they expose a small-domain model.
        // Admission depends on that reduction, not the requested quantity alone.
        factors.addAll(candidates);
    }

    private void addFactors(LinkedHashSet<BigInteger> candidates, BigInteger divisor) {
        if (divisor.equals(BigInteger.ONE)) return;
        BigInteger bounded = divisor;
        for (int i = 0; i < lower.length; i++) {
            budget.check();
            bounded = bounded.gcd(lower[i]);
            if (upper[i] != null) bounded = bounded.gcd(upper[i]);
        }
        if (usefulFactor(bounded)) divisor = bounded;
        if (!usefulFactor(divisor)) return;
        candidates.add(divisor);
        // The largest common factor may force every source group to choose one
        // source exclusively. Smaller factors retain mixed allocations such as
        // one third from A and two thirds from B.
        for (int part = 2; part <= 16; part++) {
            BigInteger[] divided = divisor.divideAndRemainder(BigInteger.valueOf(part));
            if (divided[1].signum() == 0 && !candidates.contains(divided[0]) && usefulFactor(divided[0])) candidates.add(divided[0]);
        }
    }

    private boolean usefulFactor(BigInteger divisor) {
        if (divisor.compareTo(BigInteger.ONE) <= 0) return false;
        if (divisor.bitLength() >= 16) return true;
        int free = 0, narrowed = 0;
        for (int i = 0; i < lower.length; i++) {
            budget.check();
            if (upper[i] == null) { free++; continue; }
            BigInteger width = upper[i].subtract(lower[i]);
            if (width.signum() == 0) continue;
            free++;
            BigInteger low = IntegerBounds.floor(lower[i].negate(), divisor).negate();
            BigInteger high = IntegerBounds.floor(upper[i], divisor);
            if (low.compareTo(high) > 0) return false;
            if (width.compareTo(BigInteger.ONE) > 0 && high.subtract(low).compareTo(BigInteger.valueOf(3)) <= 0) narrowed++;
        }
        // A majority of the live domains must become at most four-valued.
        // Failure of this restricted lattice still proves nothing about the
        // unscaled model; it remains available to all the other strategies.
        return narrowed > 0 && narrowed * 2 >= free;
    }

    private boolean beginNext() {
        while (!factors.isEmpty()) {
            scale = factors.removeFirst();
            if (begin()) return true;
        }
        return false;
    }

    private boolean begin() {
        var reduced = new ArrayList<ExactLinearProgram.Constraint>();
        for (var row : rows) {
            budget.check();
            if (row.terms().isEmpty()) {
                if (row.upper().signum() < 0) return false;
            } else reduced.add(new ExactLinearProgram.Constraint(row.terms(), IntegerBounds.floor(row.upper(), scale)));
        }
        BigInteger[] lo = new BigInteger[lower.length], hi = new BigInteger[upper.length];
        for (int i = 0; i < lo.length; i++) {
            budget.check();
            lo[i] = IntegerBounds.floor(lower[i].negate(), scale).negate();
            if (upper[i] != null) hi[i] = IntegerBounds.floor(upper[i], scale);
            if (hi[i] != null && lo[i].compareTo(hi[i]) > 0) return false;
        }
        search = new CountQuickSolve(reduced, lo, hi, budget, false, factor);
        budget.note("count_scale", "candidate_factor=" + scale + "; variables=" + lo.length);
        return true;
    }

    boolean step() {
        long before = budget.threadTicks();
        try {
            return advance();
        } finally {
            work += charges.add(budget, before);
        }
    }

    private boolean advance() {
        if (!prepared) prepare();
        if (search == null && !beginNext()) return true;
        BigInteger[] value = null;
        try {
            if (!search.step()) return false;
            value = search.counts();
        } catch (ExactRational.PrecisionLimit ignored) {
            // A candidate relaxation's precision limit proves nothing.
        }
        if (value != null) {
            for (int i = 0; i < value.length; i++) value[i] = value[i].multiply(scale);
            boolean valid = true;
            for (int i = 0; i < value.length; i++) {
                budget.check();
                if (value[i].compareTo(lower[i]) < 0 || upper[i] != null && value[i].compareTo(upper[i]) > 0) valid = false;
            }
            for (var row : rows) {
                BigInteger total = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    total = total.add(value[term.getKey()].multiply(term.getValue()));
                }
                if (total.compareTo(row.upper()) > 0) valid = false;
            }
            if (valid) counts = value;
        }
        budget.note("count_scale", "witness=" + (counts != null) + "; work=" + work + "; original_domain_retained");
        search.close();
        search = null;
        if (counts == null && !factors.isEmpty()) return false;
        close();
        return true;
    }

    BigInteger[] counts() {
        return counts;
    }

    boolean finiteProbing() {
        return search != null && search.finiteProbing();
    }

    @Override
    public void close() {
        if (search != null) search.close();
        search = null;
        factors.clear();
    }
}
