// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * A one-level reversible rounding dive. Each step fixes a fractional
 * coordinate. If its child cannot continue, try the other neighboring
 * integer. The owning branch still covers all other values and deeper
 * reversals. A dive exports witnesses only, never negative evidence.
 */
final class CountDiving implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private record Node(BigInteger[] lower, BigInteger[] upper, ExactRational[] point, int depth) {}

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] originalLower, originalUpper;
    private final PlanningBudget budget;
    private final Deque<Node> pending = new ArrayDeque<>();
    private final long nodeBytes;
    private int[] downLocks, upLocks;
    private Node active;
    private List<ExactLinearProgram.Constraint> problem;
    private CountBounds propagating;
    private ExactLinearProgram linear;
    private ExactLinearProgram.Basis basis;
    private BigInteger[] lower, upper, counts;
    private ExactRational[] point;
    private int visited, relaxations, reversals;
    private long work, memory, boundBytes;
    private boolean complete;

    CountDiving(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                ExactRational[] point, PlanningBudget budget) {
        this.rows = rows;
        originalLower = lower;
        originalUpper = upper;
        this.budget = budget;
        nodeBytes = 256L + 192L * lower.length;
        if (point == null || lower.length == 0) {
            complete = true;
            return;
        }
        long bytes = 1024L + 32L * rows.size() + 32L * lower.length;
        if (!budget.tryReserveSpare(bytes)) {
            complete = true;
            return;
        }
        memory = bytes;
        long before = budget.threadTicks();
        try {
            downLocks = new int[lower.length];
            upLocks = new int[lower.length];
            for (var row : rows) for (var term : row.terms().entrySet()) {
                budget.check();
                if (term.getValue().signum() < 0) downLocks[term.getKey()]++;
                else if (term.getValue().signum() > 0) upLocks[term.getKey()]++;
            }
            if (budget.tryReserveSpare(nodeBytes)) {
                memory += nodeBytes;
                pending.push(new Node(lower.clone(), upper.clone(), point, 0));
            } else complete = true;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        } finally {
            work += charges.add(budget, before);
        }
    }

    boolean step() {
        if (complete) return true;
        long before = budget.threadTicks();
        try {
            budget.check();
            if (active == null) {
                if (pending.isEmpty()) return finish("unresolved");
                active = pending.pop();
                visited++;
                lower = active.lower();
                upper = active.upper();
                point = active.point();
                propagating = CountBounds.propagateInto(lower, upper, rows, budget);
                return false;
            }
            if (propagating != null) {
                if (!propagating.step()) return false;
                boolean blocked = propagating.blocked();
                propagating.close();
                propagating = null;
                if (blocked) {
                    reversals++;
                    discard();
                    return false;
                }
                // Even incomplete propagation yields sound bounds. Check the
                // rounded proposal against every original row before accepting.
                if (acceptRounded(point)) return finish("verified_rounding");
                if (active.depth() == 0 && rationalValid(point)) return branch();
                // Only the LP needs explicit rows for the live box. Use the
                // tightened bounds, not the parent box before propagation.
                long bytes = 256L + 16L * rows.size() + 512L * lower.length;
                if (!budget.tryReserveSpare(bytes)) {
                    discard();
                    return false;
                }
                boundBytes = bytes;
                problem = new ArrayList<>(rows);
                for (int i = 0; i < lower.length; i++) {
                    budget.check();
                    if (lower[i].signum() != 0) problem.add(bound(i, lower[i], true));
                    if (upper[i] != null) problem.add(bound(i, upper[i], false));
                }
                BigInteger[] objective = new BigInteger[lower.length];
                Arrays.fill(objective, BigInteger.ZERO);
                // A completed feasibility basis can seed a deeper dive. The
                // LP independently checks that this branch retains every
                // ancestor assumption, so reversal to a sibling is safe too.
                linear = new ExactLinearProgram(lower.length, problem, objective, budget, basis, true);
                if (basis != null) basis.close();
                basis = null;
                relaxations++;
                return false;
            }
            if (linear != null) {
                if (!linear.step()) return false;
                var status = linear.result();
                point = linear.point();
                basis = linear.takeBasis();
                linear.close();
                linear = null;
                if (status != ExactLinearProgram.Result.OPTIMAL || point == null) {
                    reversals++;
                    discard();
                    return false;
                }
                if (acceptRounded(point)) return finish("verified_relaxation");
                return branch();
            }
            discard();
            return false;
        } catch (ExactRational.PrecisionLimit ignored) {
            return finish("precision_limit");
        } finally {
            work += charges.add(budget, before);
        }
    }

    private boolean branch() {
        int chosen = -1, bestLocks = Integer.MAX_VALUE;
        ExactRational bestDistance = null;
        boolean preferredUp = false;
        for (int i = 0; i < point.length; i++) {
            budget.check();
            if (point[i].integral() || lower[i].equals(upper[i])) continue;
            var fraction = point[i].subtract(ExactRational.of(point[i].floor()));
            boolean up = upLocks[i] < downLocks[i] || upLocks[i] == downLocks[i] &&
                    fraction.compareTo(new ExactRational(BigInteger.ONE, BigInteger.TWO)) > 0;
            int locks = up ? upLocks[i] : downLocks[i];
            var distance = up ? ExactRational.ONE.subtract(fraction) : fraction;
            if (chosen < 0 || locks < bestLocks || locks == bestLocks && distance.compareTo(bestDistance) < 0) {
                chosen = i;
                bestLocks = locks;
                bestDistance = distance;
                preferredUp = up;
            }
        }
        if (chosen >= 0) {
            // Advancing the dive commits its previous choice. The opposite
            // rounding of this column remains available until the next step.
            while (!pending.isEmpty()) {
                pending.pop();
                memory -= nodeBytes;
                budget.release(nodeBytes);
            }
            child(chosen, !preferredUp);
            // No later stage reads the parent after a fixing. Transfer its
            // owned box to the preferred child without a third simultaneous
            // allocation or mutation of either caller's array.
            var value = preferredUp ? point[chosen].ceil() : point[chosen].floor();
            lower[chosen] = upper[chosen] = value;
            pending.addFirst(new Node(lower, upper, point, active.depth() + 1));
            active = null;
        }
        discard();
        return false;
    }

    private void child(int id, boolean up) {
        var value = up ? point[id].ceil() : point[id].floor();
        if (value.compareTo(lower[id]) < 0 || upper[id] != null && value.compareTo(upper[id]) > 0) return;
        if (!budget.tryReserveSpare(nodeBytes)) return;
        memory += nodeBytes;
        BigInteger[] low = lower.clone(), high = upper.clone();
        low[id] = high[id] = value;
        pending.addLast(new Node(low, high, point, active.depth() + 1));
    }

    private boolean acceptRounded(ExactRational[] value) {
        BigInteger[] candidate = new BigInteger[lower.length];
        for (int i = 0; i < candidate.length; i++) {
            budget.check();
            var fraction = value[i].subtract(ExactRational.of(value[i].floor()));
            candidate[i] = (fraction.compareTo(new ExactRational(BigInteger.ONE, BigInteger.TWO)) > 0 ? value[i].ceil() : value[i].floor()).max(lower[i]);
            if (upper[i] != null) candidate[i] = candidate[i].min(upper[i]);
            if (candidate[i].compareTo(lower[i]) < 0 || candidate[i].compareTo(originalLower[i]) < 0 ||
                    originalUpper[i] != null && candidate[i].compareTo(originalUpper[i]) > 0)
                return false;
        }
        for (var row : rows) if (!CountBounds.holds(row, candidate, budget)) return false;
        counts = candidate;
        return true;
    }

    private boolean rationalValid(ExactRational[] value) {
        for (int i = 0; i < value.length; i++) {
            budget.check();
            if (value[i].compareTo(ExactRational.of(lower[i])) < 0 ||
                    upper[i] != null && value[i].compareTo(ExactRational.of(upper[i])) > 0)
                return false;
        }
        for (var row : rows) {
            ExactRational sum = ExactRational.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                sum = sum.add(value[term.getKey()].multiply(ExactRational.of(term.getValue())));
            }
            if (sum.compareTo(ExactRational.of(row.upper())) > 0) return false;
        }
        return true;
    }

    private static ExactLinearProgram.Constraint bound(int id, BigInteger value, boolean lower) {
        return new ExactLinearProgram.Constraint(Map.of(id, lower ? BigInteger.ONE.negate() : BigInteger.ONE), lower ? value.negate() : value);
    }

    private void discard() {
        if (propagating != null) propagating.close();
        if (linear != null) linear.close();
        propagating = null;
        linear = null;
        if (active != null) {
            budget.release(nodeBytes);
            memory -= nodeBytes;
        }
        active = null;
        problem = null;
        budget.release(boundBytes);
        boundBytes = 0;
    }

    private boolean finish(String detail) {
        complete = true;
        budget.note("count_diving", detail + "; nodes=" + visited + "; relaxations=" + relaxations + "; reversals=" + reversals + "; work=" + work);
        return true;
    }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public void close() {
        discard();
        if (basis != null) basis.close();
        basis = null;
        pending.clear();
        budget.release(memory);
        memory = 0;
    }
}
