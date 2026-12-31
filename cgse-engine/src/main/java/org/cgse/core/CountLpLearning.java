// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;

/** Exact, globally valid row explanations suggested by a bounded numerical relaxation. */
final class CountLpLearning {
    record Cut(ExactLinearProgram.Constraint row, Map<Integer, BigInteger> parents, BigInteger divisor) {
        Cut {
            // Parent order affects bounded template reconstruction and its
            // charged intermediate arithmetic. It must not depend on a JVM's
            // Map.copyOf iteration salt or a caller mutating the proposal.
            parents = Collections.unmodifiableMap(new TreeMap<>(parents));
        }
    }

    /** Retain numerical state and original-row structure; cuts still cite original global rows. */
    static final class Session implements AutoCloseable {

        private CountNumericRelaxation.Session numerical;
        private CountNumericRelaxation.Projection sparse;
        private CountLpStructure structure;
        private PlanningBudget budget;
        private long prepared, structureHits;
        private final boolean integerDomains;
        private Projection projection;
        private long projectionMemory, liftMemory;
        private CountNumericRelaxation.Result ready;

        Session(boolean integerDomains) {
            this.integerDomains = integerDomains;
            numerical = new CountNumericRelaxation.Session();
        }

        Result solve(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                     PlanningBudget budget) {
            if (this.budget != budget) {
                numerical.close();
                clearProjection();
                clearStructure();
                numerical = new CountNumericRelaxation.Session();
                this.budget = budget;
            }
            try {
                budget.checkpoint();
                if (lower.length < 2 || upper.length != lower.length) {
                    numerical.close();
                    clearProjection();
                    return null;
                }
                var helper = new CountLpLearning(budget, integerDomains);
                if (projection != null) {
                    if (projection.matches(rows, lower, upper, helper)) return resume();
                    // Even if preparation of the new model fails, no old cold
                    // state may keep its owner waiting for a different scope.
                    numerical.close();
                    clearProjection();
                }
                if (!integerDomains) {
                    if (structure != null && structure.matches(rows, lower.length, helper::check)) structureHits++;
                    else {
                        clearStructure();
                        structure = CountLpStructure.create(rows, lower.length, budget, helper::check);
                        if (structure != null) prepared++;
                    }
                } else clearStructure();
                var result = helper.prepare(rows, lower, upper, structure, this);
                if (!pending()) clearProjection();
                return result;
            } catch (RuntimeException | Error failure) {
                numerical.close();
                clearProjection();
                clearStructure();
                throw failure;
            }
        }

        /** Continue the immutable projected problem, without rescanning caller-owned arrays.
         * Clients with mutable inputs must use solve() to check for a changed problem. */
        Result resume() {
            if (projection == null || !pending()) throw new IllegalStateException("No suspended LP");
            try {
                budget.checkpoint();
                return new CountLpLearning(budget, integerDomains).solveProjected(projection, this);
            } catch (RuntimeException | Error failure) {
                numerical.close();
                clearProjection();
                clearStructure();
                throw failure;
            } finally {
                if (!pending()) clearProjection();
            }
        }

        boolean pending() { return numerical.pending() || sparse != null || ready != null; }

        private CountNumericRelaxation.Result advance(CountLpProjection p) {
            var rows = p.reduced();
            var cost = p.cost();
            if (sparse == null && !numerical.pending() &&
                    CountNumericRelaxation.preferSparse(cost.length, rows.size(), p.entries(), budget)) {
                numerical.close();
                sparse = new CountNumericRelaxation.Projection(budget, false);
            }
            if (sparse == null) return numerical.solve(cost.length, rows, cost, budget);
            var result = sparse.solve(rows, cost, p.entries());
            if (!sparse.pending()) {
                sparse.close();
                sparse = null;
            }
            return result;
        }

        private boolean grow(long bytes) {
            if (bytes <= projectionMemory) return true;
            if (!budget.tryReserveAfterCache(bytes - projectionMemory)) return false;
            projectionMemory = bytes;
            return true;
        }

        private void retainProjection(Projection next, CountNumericRelaxation.Result proposal) {
            if (projection == null) {
                // A dense session prices its immutable rows. A sparse continuation
                // borrows this owner's matrix, so it keeps the original reservation.
                // Keep the inverse, references to each source row and both
                // endpoint arrays. A paused solve never needs to reserve more
                // space for lifting than an uninterrupted solve.
                long bytes = 4096L + 192L * next.low().length + 128L * next.rows().size();
                liftMemory = Math.min(projectionMemory, 4096L + 1024L * next.low().length + 640L * next.rows().size());
                projection = next.snapshot(proposal == null);
                if (sparse == null && projectionMemory > bytes) {
                    budget.release(projectionMemory - bytes);
                    projectionMemory = bytes;
                }
            } else if (proposal != null && ready == null) {
                projection = projection.withoutMatrix();
            }
            ready = proposal;
        }

        private void clearProjection() {
            if (sparse != null) sparse.close();
            sparse = null;
            projection = null;
            ready = null;
            if (budget != null) budget.release(projectionMemory);
            projectionMemory = liftMemory = 0;
        }

        private void clearStructure() {
            if (structure != null) structure.close();
            structure = null;
        }

        long reused() {
            return numerical.reused();
        }

        long rebuilt() {
            return numerical.rebuilt();
        }

        long invalidated() {
            return numerical.invalidated();
        }

        long fallbacks() {
            return numerical.fallbacks();
        }

        @Override
        public void close() {
            numerical.close();
            clearProjection();
            clearStructure();
            if (budget != null) budget.note("count_lp_basis", "reused=" + reused() + "; rebuilt=" + rebuilt() +
                    "; invalidated=" + invalidated() + "; restored=" + numerical.restored() + "; fallbacks=" + fallbacks() +
                    "; cold_resumes=" + numerical.resumed() + "; warm_resumes=" + numerical.warmResumed());
            if (budget != null) budget.note("count_lp_structure", "prepared=" + prepared + "; hits=" + structureHits);
            budget = null;
        }
    }

    private record Projection(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                              CountLpProjection matrix) {
        Projection snapshot(boolean keepRows) {
            return new Projection(List.copyOf(rows), low.clone(), high.clone(),
                    keepRows ? matrix : matrix.withoutMatrix());
        }

        Projection withoutMatrix() {
            return new Projection(rows, low, high, matrix.withoutMatrix());
        }

        boolean matches(List<ExactLinearProgram.Constraint> next, BigInteger[] lower, BigInteger[] upper,
                        CountLpLearning helper) {
            if (next.size() != rows.size() || lower.length != low.length || upper.length != high.length) return false;
            for (int r = 0; r < rows.size(); r++) {
                helper.check();
                if (rows.get(r) != next.get(r)) return false;
            }
            for (int i = 0; i < low.length; i++) {
                helper.check();
                if (!low[i].equals(lower[i]) || !high[i].equals(upper[i])) return false;
            }
            return true;
        }
    }

    static final class Result implements AutoCloseable {

        final double[] point;
        final Cut cut;
        final boolean numericalInfeasible;
        final long numericalWork;
        final BigInteger[] integerPoint;
        private final PlanningBudget budget;
        private long memory;

        Result(double[] point, Cut cut, boolean numericalInfeasible, long numericalWork, PlanningBudget budget, long memory) {
            this(point, cut, numericalInfeasible, numericalWork, budget, memory, null);
        }

        Result(double[] point, Cut cut, boolean numericalInfeasible, long numericalWork, PlanningBudget budget, long memory,
               BigInteger[] integerPoint) {
            this.point = point;
            this.cut = cut;
            this.numericalInfeasible = numericalInfeasible;
            this.numericalWork = numericalWork;
            this.budget = budget;
            this.memory = memory;
            this.integerPoint = integerPoint;
        }

        @Override
        public void close() {
            budget.release(memory);
            memory = 0;
        }
    }

    private final PlanningBudget budget;
    private final boolean integerDomains;

    private CountLpLearning(PlanningBudget budget, boolean integerDomains) {
        this.budget = budget;
        this.integerDomains = integerDomains;
    }

    private Result prepare(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                           CountLpStructure structure, Session owner) {
        long requested = CountLpProjection.bytes(rows, lower.length, structure, budget);
        if (requested == Long.MAX_VALUE) return null;
        if (!owner.grow(requested)) {
            if (structure == null) return null;
            // Evict optional structure before constructing any numerical state.
            owner.clearStructure();
            structure = null;
            if (!owner.grow(requested)) return null;
        }
        var matrix = CountLpProjection.create(rows, lower, upper, integerDomains, structure, budget);
        if (matrix == null) return null;
        return solveProjected(new Projection(rows, lower, upper, matrix), owner);
    }

    /** Projection, suspended tableau and exact lifting are successive uses of
     * the same paid workspace. A pause never requires a second full admission. */
    private Result solveProjected(Projection projection, Session owner) {
        var numerical = owner.ready;
        if (numerical == null) {
            numerical = owner.advance(projection.matrix());
            if (numerical == null) {
                if (owner.pending()) owner.retainProjection(projection, null);
                return null;
            }
            if (budget.yieldRequested()) {
                owner.retainProjection(projection, numerical);
                return null;
            }
        }
        owner.ready = null;
        if (owner.projection != null && !owner.grow(owner.liftMemory)) return null;
        var result = lift(projection.rows(), projection.low(), projection.high(), owner.projectionMemory,
                projection.matrix(), numerical);
        owner.projectionMemory = 0;
        return result;
    }

    private Result lift(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high, long bytes,
                        CountLpProjection projection, CountNumericRelaxation.Result numerical) {
        int variables = low.length, originals = projection.source().size(), objective = projection.objective();
        int[] map = projection.map();
        var source = projection.source();
        double[] point = null;
        BigInteger[] integerPoint = null;
        if (numerical.point() != null) {
            point = new double[variables];
            if (integerDomains) integerPoint = new BigInteger[variables];
            for (int i = 0; i < variables; i++) {
                check();
                point[i] = map[i] < 0 ? low[i].doubleValue() : low[i].doubleValue() + numerical.point()[map[i]];
                if (integerPoint != null) {
                    if (map[i] < 0) integerPoint[i] = low[i];
                    else if (!Double.isFinite(numerical.point()[map[i]])) integerPoint = null;
                    else {
                        // Round z before adding the exact offset. Converting l+z
                        // through double loses whole units above 2^53.
                        var rounded = BigDecimal.valueOf(numerical.point()[map[i]]).setScale(0, RoundingMode.HALF_EVEN).toBigIntegerExact();
                        integerPoint[i] = add(low[i], rounded);
                    }
                }
            }
        }
        double maximumDual = numerical.phaseOneInfeasible() ? 0 : 1, minimumDual = Double.POSITIVE_INFINITY;
        for (int i = 0; i < originals; i++) {
            check();
            double value = numerical.dual()[i];
            if (value > 0 && Double.isFinite(value)) {
                maximumDual = Math.max(maximumDual, value);
                minimumDual = Math.min(minimumDual, value);
            }
        }
        if (!numerical.phaseOneInfeasible() && objective >= 0) minimumDual = Math.min(minimumDual, 1);
        Cut cut = null;
        var rational = rationalWeights(numerical.dual(), source,
                numerical.phaseOneInfeasible() ? -1 : objective);
        if (rational != null) cut = combine(rows, rational, low, high);
        if (cut == null && maximumDual > 0 && Double.isFinite(maximumDual)) {
            int span = Double.isFinite(minimumDual) ? Math.max(0, Math.getExponent(maximumDual) - Math.getExponent(minimumDual)) : 0;
            // Coarse proposals are cheap. A bounded extra precision adapts to
            // mixed row scales instead of silently losing every small weight.
            int last = Math.min(512, 30 + span);
            int[] precisions = last > 30 ? new int[] { 10, 20, 30, last } : new int[] { 10, 20, 30 };
            for (int precision : precisions) {
                Map<Integer, BigInteger> weights = new TreeMap<>();
                for (int i = 0; i < originals; i++) {
                    check();
                    BigInteger weight = weight(numerical.dual()[i], maximumDual, precision);
                    if (weight.signum() > 0) weights.merge(source.get(i), weight, this::add);
                }
                if (!numerical.phaseOneInfeasible() && objective >= 0) {
                    BigInteger weight = weight(1, maximumDual, precision);
                    if (weight.signum() > 0) weights.merge(objective, weight, this::add);
                }
                cut = combine(rows, weights, low, high);
                if (cut != null) break;
            }
        }
        return new Result(point, cut, numerical.phaseOneInfeasible(), numerical.work(), budget, bytes, integerPoint);
    }

    /** Small rational multipliers are proposals; only the exact row sum below can prove anything. */
    private Map<Integer, BigInteger> rationalWeights(double[] dual, List<Integer> source, int objective) {
        Map<Integer, long[]> fractions = new TreeMap<>();
        BigInteger denominator = BigInteger.ONE;
        for (int i = 0; i < source.size(); i++) {
            check();
            double value = dual[i];
            if (!(value > 0) || !Double.isFinite(value)) continue;
            long[] fraction = approximate(value);
            if (fraction == null) return null;
            if (fraction[0] == 0) continue;
            fractions.put(source.get(i), fraction);
            var next = BigInteger.valueOf(fraction[1]);
            integer(Math.max(denominator.bitLength(), next.bitLength()));
            denominator = multiply(denominator.divide(denominator.gcd(next)), next);
            if (denominator.bitLength() > 256) return null;
        }
        Map<Integer, BigInteger> weights = new TreeMap<>();
        for (var entry : fractions.entrySet()) {
            check();
            var fraction = entry.getValue();
            integer(denominator.bitLength());
            weights.put(entry.getKey(), multiply(BigInteger.valueOf(fraction[0]), denominator.divide(BigInteger.valueOf(fraction[1]))));
        }
        if (objective >= 0) weights.merge(objective, denominator, this::add);
        return weights;
    }

    private long[] approximate(double value) {
        if (value > 1e9) return null;
        double remainder = value;
        long p0 = 0, p1 = 1, q0 = 1, q1 = 0;
        for (int step = 0; step < 32; step++) {
            check();
            double whole = Math.floor(remainder);
            if (!Double.isFinite(whole) || whole > 1e9) return null;
            long part = (long) whole;
            if (q1 != 0 && part > (65536 - q0) / q1) return null;
            long q = part * q1 + q0;
            if (part != 0 && p1 > (Long.MAX_VALUE - p0) / part) return null;
            long p = part * p1 + p0;
            if (Math.abs(value - (double) p / q) <= 1e-8 * Math.max(1, value)) return new long[] { p, q };
            p0 = p1; p1 = p; q0 = q1; q1 = q;
            remainder = 1 / (remainder - whole);
        }
        return null;
    }

    private BigInteger weight(double value, double maximum, int precision) {
        if (!(value > 0) || !Double.isFinite(value)) return BigInteger.ZERO;
        if (precision <= 30) return BigInteger.valueOf(Math.round(value / maximum * (1L << precision)));
        // Divide as decimals before scaling: value/maximum as a double could
        // underflow even though a bounded integer multiplier is representable.
        BigDecimal ratio = BigDecimal.valueOf(value).divide(BigDecimal.valueOf(maximum), new MathContext(80, RoundingMode.HALF_EVEN));
        integer(precision);
        return ratio.multiply(new BigDecimal(BigInteger.ONE.shiftLeft(precision))).setScale(0, RoundingMode.HALF_UP).toBigIntegerExact();
    }

    private Cut combine(List<ExactLinearProgram.Constraint> rows, Map<Integer, BigInteger> weights, BigInteger[] low, BigInteger[] high) {
        if (weights.isEmpty()) return null;
        Map<Integer, BigInteger> terms = new TreeMap<>();
        BigInteger bound = BigInteger.ZERO;
        for (var weight : weights.entrySet()) {
            var row = rows.get(weight.getKey());
            bound = add(bound, multiply(row.upper(), weight.getValue()));
            for (var term : row.terms().entrySet()) {
                check();
                terms.merge(term.getKey(), multiply(term.getValue(), weight.getValue()), this::add);
            }
        }
        terms.values().removeIf(value -> value.signum() == 0);
        BigInteger divisor = BigInteger.ZERO;
        for (var coefficient : terms.values()) {
            integer(Math.max(divisor.bitLength(), coefficient.bitLength()));
            divisor = divisor.gcd(coefficient);
        }
        if (divisor.signum() == 0) divisor = BigInteger.ONE;
        final BigInteger common = divisor;
        terms.replaceAll((id, value) -> {
            integer(Math.max(value.bitLength(), common.bitLength()));
            return value.divide(common);
        });
        integer(Math.max(bound.bitLength(), divisor.bitLength()));
        bound = IntegerBounds.floor(bound, divisor);
        var consequence = new ExactLinearProgram.Constraint(terms, bound);
        BigInteger minimum = BigInteger.ZERO;
        for (var term : terms.entrySet()) {
            check();
            var endpoint = term.getValue().signum() > 0 ? low[term.getKey()] : high[term.getKey()];
            if (endpoint.signum() != 0)
                minimum = add(minimum, integerDomains ? multiply(term.getValue(), endpoint) : term.getValue());
        }
        BigInteger slack = subtract(bound, minimum);
        boolean useful = slack.signum() < 0;
        if (!useful) for (var term : terms.entrySet()) {
            check();
            int id = term.getKey();
            if (!low[id].equals(high[id]) && (integerDomains ? multiply(term.getValue().abs(), subtract(high[id], low[id])) :
                    term.getValue().abs()).compareTo(slack) > 0) useful = true;
        }
        if (!useful || rows.contains(consequence)) return null;
        // This is the certificate construction itself: every weight is an
        // explicit nonnegative integer and the only division is exact on all
        // coefficients, with the right-hand side rounded down. Current branch
        // bounds affected proposal selection only, never the consequence.
        return new Cut(consequence, weights, divisor);
    }

    private BigInteger multiply(BigInteger a, BigInteger b) {
        // These products belong to the exact parent combination, even when
        // their magnitudes exceed those of any input converted to a double.
        integer(Math.max(a.bitLength(), b.bitLength()));
        return a.multiply(b);
    }

    private BigInteger add(BigInteger a, BigInteger b) {
        integer(Math.max(a.bitLength(), b.bitLength()));
        return a.add(b);
    }

    private BigInteger subtract(BigInteger a, BigInteger b) {
        integer(Math.max(a.bitLength(), b.bitLength()));
        return a.subtract(b);
    }

    private void integer(int bits) {
        budget.operation(PlanningBudget.Operation.INTEGER, bits);
    }

    private void check() {
        budget.check();
    }

}
