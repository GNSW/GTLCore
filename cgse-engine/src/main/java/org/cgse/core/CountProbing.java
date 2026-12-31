// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Failed-bound probing, as used by SCIP's prop_probing.c: temporarily split an
 * integer domain, propagate, and retain only proved consequences. The ancestor
 * propagation state is immutable. A cutoff yields no exclusion; every exported
 * exclusion is replayed by the independent integer certificate checker.
 */
final class CountProbing implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> base;
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final List<CountConflict> learned = new ArrayList<>();
    private final BigInteger[] lower, upper;
    private final List<Integer> choices = new ArrayList<>();
    private CountBounds propagating;
    private CountBounds.Seed seed;
    private CountProof.Sweep replay;
    private int replayRow;
    private ExactLinearProgram.Constraint assumption;
    private BigInteger pivot;
    private int index, side, probes;
    private long memory, replayBytes, work;
    private boolean initialized, complete, infeasible;

    CountProbing(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this.budget = budget;
        this.lower = lower.clone();
        this.upper = upper.clone();
        base = new ArrayList<>(rows);
        long bytes = 1024L + 832L * lower.length + 32L * rows.size();
        if (!CountBounds.supports(lower)) {
            complete = true;
            return;
        }
        if (!budget.tryReserve(bytes)) {
            complete = true;
            return;
        }
        memory = bytes;
        try {
            prepare(base, choices, lower, upper, null, -1, false, budget);
            complete = choices.isEmpty();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    /** Both types of probe start from the same explicit integer box. */
    static void prepare(List<ExactLinearProgram.Constraint> rows, List<Integer> choices,
                        BigInteger[] lower, BigInteger[] upper, ExactRational[] point, int fallback,
                        boolean feedback, PlanningBudget budget) {
        int[] degree = new int[lower.length];
        for (var row : rows) {
            // A row already true throughout the box cannot make a split
            // useful. In particular, explicit domain rows should not
            // cause two full propagation passes for every isolated column.
            BigInteger maximum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int id = term.getKey();
                BigInteger end = term.getValue().signum() > 0 ? upper[id] : lower[id];
                if (end == null) {
                    maximum = null;
                    break;
                }
                maximum = CountBounds.addProduct(maximum, term.getValue(), end);
            }
            if (maximum != null && maximum.compareTo(row.upper()) <= 0) continue;
            for (int id : row.terms().keySet()) degree[id]++;
        }
        for (int i = 0; i < lower.length; i++) {
            budget.check();
            rows.add(bound(i, lower[i], true));
            if (upper[i] != null) rows.add(bound(i, upper[i], false));
            if (lower[i].equals(upper[i]) || degree[i] == 0 && i != fallback) continue;
            if (point == null || !point[i].integral()) choices.add(i);
        }
        // Binary decisions come first in allocation domains. In feedback
        // regions the degree also reflects wider startup decisions.
        choices.sort(Comparator.<Integer>comparingInt(i -> {
            budget.check();
            if (i == fallback) return -1;
            return feedback || IntegerBounds.consecutive(lower[i], upper[i]) ? 0 : 1;
        }).thenComparingInt(i -> -degree[i]).thenComparingInt(i -> i));
    }

    static ExactLinearProgram.Constraint bound(int id, BigInteger value, boolean minimum) {
        return new ExactLinearProgram.Constraint(Map.of(id, minimum ? BigInteger.ONE.negate() : BigInteger.ONE),
                minimum ? value.negate() : value);
    }

    boolean step() {
        if (complete) return true;
        if (index == choices.size()) return finish("complete");
        long before = budget.threadTicks();
        try {
            if (replay != null) return replayBound();
            budget.check();
            if (!initialized) {
                if (propagating == null) propagating = new CountBounds(lower.length, base, budget, base.size());
                if (!propagating.step()) return false;
                // Even an already blocked model goes through the checker below.
                if (!propagating.blocked()) seed = propagating.snapshot();
                propagating.close();
                propagating = null;
                initialized = true;
                return false;
            }
            if (propagating != null) {
                if (!propagating.step()) return false;
                boolean blocked = propagating.blocked();
                propagating.close();
                propagating = null;
                probes++;
                if (!blocked) return conclude(false);
                // The live checker owns two endpoints and two signed
                // displacement vectors only while a split needs verification.
                long bytes = 256L + 320L * lower.length;
                if (!budget.tryReserve(bytes)) return conclude(false);
                replayBytes = bytes;
                budget.charge(1L + lower.length);
                replay = new CountProof.Sweep(lower.length, budget::charge);
                replayRow = 0;
                return false;
            }
            int id = choices.get(index);
            if (side == 0) {
                if (lower[id].equals(upper[id])) {
                    index++;
                    return false;
                }
                pivot = upper[id] == null ? lower[id] : lower[id].add(upper[id]).shiftRight(1);
            }
            assumption = bound(id, side == 0 ? pivot : pivot.add(BigInteger.ONE), side != 0);
            var input = new ArrayList<>(base);
            input.addAll(cuts);
            int start = input.size();
            input.add(assumption);
            propagating = new CountBounds(lower.length, input, budget, start, seed);
            return false;
        } finally {
            work += charges.add(budget, before);
        }
    }

    /** Independent row replay against this immutable box and the already
     * verified prefix only. Trial bounds and propagation state are not premises. */
    private boolean replayBound() {
        int i = replayRow++;
        var row = i < base.size() ? base.get(i)
                : i - base.size() < cuts.size() ? cuts.get(i - base.size()) : assumption;
        if (replay.rejects(row.terms(), row.upper())) return conclude(true);
        if (i - base.size() < cuts.size()) return false;
        if (replay.inductive()) return conclude(true);
        if (!replay.advance()) return conclude(false);
        replayRow = 0;
        return false;
    }

    private boolean conclude(boolean verified) {
        replay = null;
        budget.release(replayBytes);
        replayBytes = 0;
        if (verified) {
            learned.add(new CountConflict(List.of(assumption)));
            budget.exportProof(sink -> sink.addCertificate("bound_probe", lower.length, base, learned, null, false));
            int id = choices.get(index);
            if (side == 0) lower[id] = lower[id].max(pivot.add(BigInteger.ONE));
            else upper[id] = upper[id] == null ? pivot : upper[id].min(pivot);
            cuts.add(bound(id, side == 0 ? lower[id] : upper[id], side == 0));
            if (upper[id] != null && lower[id].compareTo(upper[id]) > 0) {
                infeasible = true;
                return finish("proven_infeasible");
            }
        }
        if (++side == 2) {
            side = 0;
            index++;
        }
        return false;
    }

    private boolean finish(String detail) {
        complete = true;
        budget.note("count_probing", detail + "; probes=" + probes + "; verified_bounds=" + cuts.size() + "; work=" + work);
        return true;
    }

    List<ExactLinearProgram.Constraint> cuts() {
        return List.copyOf(cuts);
    }

    List<CountConflict> learnedConflicts() {
        return List.copyOf(learned);
    }

    boolean infeasible() {
        return infeasible;
    }

    @Override
    public void close() {
        if (propagating != null) propagating.close();
        propagating = null;
        replay = null;
        if (seed != null) seed.close();
        seed = null;
        budget.release(memory + replayBytes);
        memory = replayBytes = 0;
    }
}
