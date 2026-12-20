// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;

/** Exact same-input batch counts, used inside the common backward refill expansion. */
final class RefillBatchCounts<K> {
    private static final int SCAN_PER_STEP = 32, LEGACY_MAX_PERIOD = 128;
    private final PlanningBudget budget;
    private BigInteger need, ao, bo, ai, bi, best, x, y;
    private int at, limit;
    private boolean swapped, done;
    private FloorMinimum minimum;

    RefillBatchCounts(RefillPairCounts.Choice<K> choice, BigInteger need, PlanningBudget budget) {
        this.budget = budget; this.need = need;
        var a = choice.first(); var b = choice.second(); K key = choice.key();
        if (!ordinary(a, key) || !ordinary(b, key) || !a.inputs().keySet().equals(b.inputs().keySet())) { done = true; return; }
        K input = a.inputs().keySet().iterator().next();
        ao = BigInteger.valueOf(a.outputs().get(key)); bo = BigInteger.valueOf(b.outputs().get(key));
        ai = BigInteger.valueOf(a.inputs().get(input)); bi = BigInteger.valueOf(b.inputs().get(input));
        initialize(a.id().compareTo(b.id()));
    }

    RefillBatchCounts(BigInteger ao, BigInteger ai, BigInteger bo, BigInteger bi,
                      BigInteger need, PlanningBudget budget) {
        this.budget = budget;
        this.need = need;
        this.ao = ao;
        this.ai = ai;
        this.bo = bo;
        this.bi = bi;
        initialize(0);
    }

    private void initialize(int order) {
        int ratio = ai.multiply(bo).compareTo(bi.multiply(ao));
        if (ratio > 0 || ratio == 0 && (ao.compareTo(bo) > 0 || ao.equals(bo) && order > 0)) {
            var n = ao; ao = bo; bo = n; n = ai; ai = bi; bi = n; swapped = true;
        }
        // Replace a full exchange period of the more expensive producer with
        // equal output from the cheaper producer. Only residues need inspection.
        BigInteger trials = ao.divide(ao.gcd(bo)).min(CheckedAmounts.ceilDiv(need, bo).add(BigInteger.ONE));
        // Keep a single slice of cheap residue trials on the direct path.
        if (budget.nextEnabled() && trials.compareTo(BigInteger.valueOf(SCAN_PER_STEP)) > 0) {
            minimum = new FloorMinimum(trials.subtract(BigInteger.ONE));
            return;
        }
        if (trials.compareTo(BigInteger.valueOf(LEGACY_MAX_PERIOD)) > 0) { done = true; return; }
        limit = trials.intValueExact();
    }

    static boolean ordinary(GraphRecipe<?> recipe, Object key) {
        return recipe.configurationInputs().isEmpty() && recipe.inputs().size() == 1 && recipe.outputs().size() == 1 &&
                recipe.outputs().containsKey(key) && !recipe.inputs().containsKey(key);
    }

    boolean step() {
        if (done) return true;
        int cost = stepCost();
        for (int i = 0; i < SCAN_PER_STEP; i += cost) {
            budget.charge(cost);
            if (advance()) return true;
        }
        return false;
    }

    // The caller pays per endpoint. A Euclidean reduction needs up to
    // three additional divisions. BatchCoverSearch owns its own slice.
    int stepCost() { return minimum == null ? 1 : 4; }

    boolean advance() {
        if (done) return true;
        if (minimum != null) return done = minimum.reduce();
        if (at == limit) return done = true;
        consider(BigInteger.valueOf(at++));
        return false;
    }

    private void consider(BigInteger second) {
        BigInteger first = CheckedAmounts.ceilDiv(need.subtract(bo.multiply(second)), ao);
        BigInteger cost = ai.multiply(first).add(bi.multiply(second));
        if (best == null || cost.compareTo(best) < 0 || cost.equals(best) && second.compareTo(y) < 0) {
            best = cost; x = first; y = second;
        }
    }

    /**
     * Minimize p*t + q*z up to an additive constant, z=floor((r*t+h)/m),
     * 0 <= t <= n and 0 <= r,h < m. Track the original expensive count
     * as origin + slope*t + weight*z so reductions need no backtracking.
     */
    private final class FloorMinimum {
        private BigInteger n, m, r, h, p, q;
        private BigInteger origin = BigInteger.ZERO, slope = BigInteger.ONE, weight = BigInteger.ZERO;

        FloorMinimum(BigInteger last) { n = last; }

        private void initialize() {
            // Only the all-second endpoint can overshoot by a full first
            // batch and make the unclamped first count negative.
            if (bo.multiply(n).compareTo(need) >= 0) {
                consider(n);
                n = n.subtract(BigInteger.ONE);
            }
            // ceil((need - bo*t)/ao) = ceil(need/ao) - floor((bo*t+h)/ao).
            m = ao;
            h = CheckedAmounts.ceilDiv(need, ao).multiply(ao).subtract(need);
            var split = bo.divideAndRemainder(ao);
            r = split[1]; p = bi.subtract(ai.multiply(split[0])); q = ai.negate();
        }

        boolean reduce() {
            if (m == null) { initialize(); return false; }
            // The two possible increments are p and p+q. On a plateau
            // keep the earliest index, as in ascending residue enumeration.
            if (p.signum() >= 0 && p.add(q).signum() >= 0) { consider(origin); return true; }
            BigInteger top = r.multiply(n).add(h).divide(m);
            if (p.signum() < 0) consider(origin.add(slope.multiply(n)).add(weight.multiply(top)));
            else consider(origin);
            if (top.signum() == 0) return true;

            // A constant-z run is linear. For p<0 keep its last point,
            // otherwise its first. After the endpoint above, the remaining
            // points have z=j+e, t=floor((m*j+m-h-1)/r)+e, 0<=j<top,
            // with e=0 for last points and 1 for first points.
            var divisor = m.divideAndRemainder(r);
            var offset = m.subtract(h).subtract(BigInteger.ONE).divideAndRemainder(r);
            origin = origin.add(slope.multiply(offset[0]));
            if (p.signum() >= 0) origin = origin.add(slope).add(weight);
            BigInteger nextSlope = slope.multiply(divisor[0]).add(weight);
            BigInteger nextP = p.multiply(divisor[0]).add(q);
            weight = slope; slope = nextSlope;
            q = p; p = nextP;
            n = top.subtract(BigInteger.ONE);
            m = r; r = divisor[1]; h = offset[1];
            return false;
        }
    }
    BigInteger firstCount() { return swapped ? y : x; }
    BigInteger secondCount() { return swapped ? x : y; }
}
