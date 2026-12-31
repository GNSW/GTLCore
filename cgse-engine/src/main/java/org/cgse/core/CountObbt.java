// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optimization-based bound tightening, with exact dual certificates for every exported bound. */
final class CountObbt implements AutoCloseable {

    private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>(), cuts = new ArrayList<>();
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final List<Integer> variables = new ArrayList<>();
    private ExactLinearProgram linear;
    private BigInteger[] counts;
    private int cursor, side;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private long memory;
    private boolean complete, infeasible;

    CountObbt(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, ExactRational[] point, PlanningBudget budget) {
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        budget.wordOperations(0, lower.length);
        if (!CountBounds.supports(lower) || rows.size() + 3L * lower.length > Integer.MAX_VALUE - 8L) {
            complete = true;
            return;
        }
        // The retained rows include both interval endpoints. A certificate
        // can add the nonnegativity axiom and one multiplier per column.
        budget.wordOperations(0, rows.size());
        long bytes = 2048L + 1536L * lower.length + 320L * rows.size();
        if (!budget.tryReserve(bytes)) {
            complete = true;
            return;
        }
        memory = bytes;
        try {
            this.rows.addAll(rows);
            var integral = new ArrayList<Integer>();
            for (int i = 0; i < lower.length; i++) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                this.rows.add(bound(i, lower[i], true));
                if (upper[i] != null) this.rows.add(bound(i, upper[i], false));
                if (!lower[i].equals(upper[i])) {
                    if (point != null && point[i].integral()) integral.add(i);
                    else variables.add(i);
                }
            }
            variables.addAll(integral);
        } catch (RuntimeException | Error failed) {
            close();
            throw failed;
        }
    }

    boolean step() {
        if (complete) return true;
        try (var ignored = service.enter(budget)) {
            if (cursor >= variables.size()) {
                budget.checkpoint();
                return finish();
            }
            budget.check();
            int id = variables.get(cursor);
            if (linear == null) {
                budget.wordOperations(0, lower.length);
                BigInteger[] objective = new BigInteger[lower.length];
                Arrays.fill(objective, BigInteger.ZERO);
                objective[id] = side == 0 ? BigInteger.ONE.negate() : BigInteger.ONE;
                linear = new ExactLinearProgram(lower.length, rows, objective, budget);
            }
            if (!linear.step()) return false;
            if (linear.result() == ExactLinearProgram.Result.INFEASIBLE) {
                infeasible = true;
                return finish();
            }
            if (linear.result() == ExactLinearProgram.Result.OPTIMAL) {
                var point = linear.point();
                // An integral LP point takes precedence over optional cuts.
                // The caller restores and physically checks this vector.
                counts = ExactLinearProgram.integralPoint(point);
                if (counts != null) return finish();
                BigInteger endpoint = side == 0 ? point[id].ceil() : point[id].floor();
                if (side == 0 ? endpoint.compareTo(lower[id]) > 0 : upper[id] == null || endpoint.compareTo(upper[id]) < 0) {
                    var dual = linear.optimumDual();
                    if (dual == null) return finish();
                    var cut = bound(id, endpoint, side == 0);
                    var proof = certificate(id, side == 0, dual, cut);
                    if (proof != null &&
                            CountProof.replay(proof, budget, CountProof::verify) == CountProof.Verdict.VERIFIED) {
                        cuts.add(cut);
                        budget.exportProof(sink -> sink.add(proof));
                    }
                }
            }
            linear.close();
            linear = null;
            if (++side == 2) {
                side = 0;
                cursor++;
                // The next LP should see both bounds just proved. Return
                // them before probing another axis on the stale domain.
                if (!cuts.isEmpty() || cursor == variables.size()) return finish();
            }
            return false;
        }
    }

    private CountProof.Rounding certificate(int variable, boolean minimum, ExactRational[] dual, ExactLinearProgram.Constraint cut) {
        if (dual == null || dual.length != rows.size()) return null;
        BigInteger divisor = BigInteger.ONE;
        for (var value : dual) {
            budget.check();
            if (value.signum() < 0) return null;
            divisor = divisor.multiply(value.denominator().divide(divisor.gcd(value.denominator())));
            if (divisor.bitLength() > 512) return null;
        }
        List<CountProof.Row> axioms = new ArrayList<>(rows.stream().map(CountProof::row).toList());
        List<BigInteger> weights = new ArrayList<>();
        BigInteger[] sum = new BigInteger[lower.length];
        Arrays.fill(sum, BigInteger.ZERO);
        for (int r = 0; r < rows.size(); r++) {
            BigInteger weight = dual[r].numerator().multiply(divisor.divide(dual[r].denominator()));
            weights.add(weight);
            for (var term : rows.get(r).terms().entrySet()) {
                budget.check();
                sum[term.getKey()] = sum[term.getKey()].add(weight.multiply(term.getValue()));
            }
        }
        for (int i = 0; i < sum.length; i++) {
            budget.check();
            BigInteger expected = i == variable ? (minimum ? divisor.negate() : divisor) : BigInteger.ZERO;
            BigInteger surplus = sum[i].subtract(expected);
            if (surplus.signum() < 0) return null;
            axioms.add(new CountProof.Row(Map.of(i, BigInteger.ONE.negate()), BigInteger.ZERO));
            weights.add(surplus);
        }
        return new CountProof.Rounding("obbt_exact_dual", lower.length, axioms, weights, divisor,
                Collections.nCopies(lower.length, BigInteger.ZERO), CountProof.row(cut));
    }

    private static ExactLinearProgram.Constraint bound(int id, BigInteger value, boolean minimum) {
        return new ExactLinearProgram.Constraint(Map.of(id, minimum ? BigInteger.ONE.negate() : BigInteger.ONE), minimum ? value.negate() : value);
    }

    private boolean finish() {
        complete = true;
        budget.note("count_obbt", "bounds=" + cuts.size() + "; witness=" + (counts != null) + "; infeasible=" + infeasible + "; work=" + service.search());
        return true;
    }

    List<ExactLinearProgram.Constraint> cuts() {
        return List.copyOf(cuts);
    }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    boolean infeasible() {
        return infeasible;
    }

    @Override
    public void close() {
        if (linear != null) linear.close();
        linear = null;
        budget.release(memory);
        memory = 0;
    }
}
