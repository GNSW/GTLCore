// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact L1 projection/rounding pump. Restricted or interrupted attempts export witnesses only. */
final class CountFeasibilityPump implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final Map<List<BigInteger>, ExactRational[]> projections = new HashMap<>();
    private record Perturbation(List<BigInteger> center, int offset, int direction, int changes) {}
    private final Set<Perturbation> attempted = new HashSet<>();
    private List<BigInteger> projecting;
    private ExactRational[] point;
    private ExactLinearProgram projection;
    private BigInteger[] counts;
    private long memory, work;
    private int rounds, perturbed;
    private boolean complete;

    CountFeasibilityPump(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                         ExactRational[] point, PlanningBudget budget) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.point = point;
        this.budget = budget;
        if (point == null || lower.length > Integer.MAX_VALUE / 2) {
            complete = true;
            return;
        }
        long bytes = 2048L + 2048L * lower.length + 96L * rows.size();
        if (!budget.tryReserve(bytes)) {
            complete = true;
            return;
        }
        memory = bytes;
    }

    boolean step() {
        if (complete) return true;
        long started = budget.threadTicks();
        try {
            budget.check();
            if (projection != null) {
                if (!projection.step()) return false;
                if (projection.result() != ExactLinearProgram.Result.OPTIMAL) return finish("projection_unresolved");
                point = Arrays.copyOf(projection.point(), lower.length);
                projection.close();
                projection = null;
                rounds++;
                // Projection includes every original constraint and both
                // endpoints. Drop only the auxiliary distance variables.
                counts = ExactLinearProgram.integralPoint(point);
                if (counts != null) return finish("verified_projection");
                long bytes = 160L + 256L * point.length;
                for (var value : point) bytes += (value.numerator().bitLength() + (long) value.denominator().bitLength()) >>> 3;
                if (!reserve(bytes)) return finish("projection_memory");
                projections.put(projecting, point);
                projecting = null;
                return false;
            }
            BigInteger[] target = new BigInteger[lower.length];
            for (int i = 0; i < target.length; i++) {
                budget.check();
                BigInteger floor = point[i].floor();
                boolean up = point[i].subtract(ExactRational.of(floor)).compareTo(new ExactRational(BigInteger.ONE, BigInteger.TWO)) > 0;
                target[i] = clamp(i, up ? point[i].ceil() : floor);
            }
            if (valid(target)) {
                counts = target;
                return finish("verified_witness");
            }
            if (projections.containsKey(Arrays.asList(target))) {
                if (target.length == 0 || !reserve(128L + 80L * target.length)) return finish("perturbation_memory");
                // The perturbation rule is deterministic. A repeated center
                // alone need not repeat the move, so retain its full phase.
                if (!attempted.add(new Perturbation(List.of(target), rounds % target.length, rounds % 2, rounds % 3)))
                    return finish("repeated_move");
                // A deterministic perturbation only changes the next proposal.
                // It neither fixes variables nor forbids a region of the model.
                for (int at = 0; at < target.length; at++) {
                    int i = (at + rounds) % target.length;
                    BigInteger alternative = clamp(i, target[i].add((at + rounds) % 2 == 0 ? BigInteger.ONE : BigInteger.ONE.negate()));
                    if (alternative.equals(target[i])) continue;
                    target[i] = alternative;
                    perturbed++;
                    if (at >= rounds % 3) break;
                }
                if (valid(target)) {
                    counts = target;
                    return finish("verified_witness");
                }
            }
            // The nearest-point LP depends only on this target and the
            // frozen rows and bounds. Reuse its exact optimum when a move
            // revisits the same target in a different perturbation phase.
            var previous = projections.get(Arrays.asList(target));
            if (previous != null) {
                point = previous;
                rounds++;
                return false;
            }
            projecting = List.of(target);
            List<ExactLinearProgram.Constraint> problem = new ArrayList<>(rows);
            int n = lower.length;
            BigInteger[] objective = new BigInteger[2 * n];
            Arrays.fill(objective, BigInteger.ZERO);
            for (int i = 0; i < n; i++) {
                budget.check();
                problem.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
                if (upper[i] != null) problem.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), upper[i]));
                problem.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE, i + n, BigInteger.ONE.negate()), target[i]));
                problem.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate(), i + n, BigInteger.ONE.negate()), target[i].negate()));
                objective[i + n] = BigInteger.ONE.negate();
            }
            projection = new ExactLinearProgram(2 * n, problem, objective, budget);
            return false;
        } finally {
            work += charges.add(budget, started);
        }
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    private BigInteger clamp(int id, BigInteger value) {
        value = value.max(lower[id]);
        return upper[id] == null ? value : value.min(upper[id]);
    }

    private boolean valid(BigInteger[] value) {
        for (int i = 0; i < value.length; i++) if (value[i].compareTo(lower[i]) < 0 || upper[i] != null && value[i].compareTo(upper[i]) > 0) return false;
        for (var row : rows) if (!CountBounds.holds(row, value, budget)) return false;
        return true;
    }

    private boolean finish(String detail) {
        complete = true;
        budget.note("count_feasibility_pump", detail + "; projections=" + rounds + "; perturbed=" + perturbed + "; work=" + work);
        return true;
    }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public void close() {
        if (projection != null) projection.close();
        projection = null;
        projecting = null;
        attempted.clear();
        projections.clear();
        budget.release(memory);
        memory = 0;
    }
}
