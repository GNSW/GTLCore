// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.BitSet;
import java.util.List;

/**
 * Potential-guided completion of a restricted repair neighborhood. Following
 * the idea in SCIP's repair heuristic, keep enough row activity available to
 * repair a violation. This only releases speculative fixings: neither a
 * cutoff nor a contradictory restricted row is a proof about the original.
 */
final class CountRepairDomains implements AutoCloseable {
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] originalLower, originalUpper;
    final BigInteger[] lower, upper;
    private final BitSet fixed;
    private final PlanningBudget budget;
    private BigInteger[] probeLower, probeUpper;
    private int[] lowerReasons, upperReasons;
    private final BitSet lowUpdated = new BitSet(), highUpdated = new BitSet();
    private long memory, passes, endpoints;
    private int rowIndex;
    private boolean changed, done;

    CountRepairDomains(List<ExactLinearProgram.Constraint> rows, BigInteger[] originalLower, BigInteger[] originalUpper,
                       BigInteger[] lower, BigInteger[] upper, BitSet fixed, PlanningBudget budget) {
        this.rows = rows;
        this.originalLower = originalLower;
        this.originalUpper = originalUpper;
        this.lower = lower;
        this.upper = upper;
        this.fixed = fixed;
        this.budget = budget;
    }

    /** One row per call. Probes are private and only the widening of fixed
     * entries survives a restart. A stalled probe conveys no proof. */
    boolean step() {
        if (done || fixed.isEmpty() || rows.isEmpty()) return true;
        budget.check();
        if (memory == 0) {
            long bytes = 1024L + 256L * lower.length;
            if (!budget.tryReserve(bytes)) return true;
            memory = bytes;
            probeLower = new BigInteger[lower.length];
            probeUpper = new BigInteger[upper.length];
            lowerReasons = new int[lower.length];
            upperReasons = new int[upper.length];
            restart();
            return false;
        }
        propagate(rows.get(rowIndex++));
        if (!done && rowIndex == rows.size()) {
            // Every simple implication path visits each changed endpoint at
            // most once. Beyond that, e.g. x >= y+1, y >= x, a restricted
            // probe can chase the same cycle forever. Leave any further
            // reasoning to the real search, with no probe bounds exported.
            done = !changed || ++passes > endpoints;
            rowIndex = 0;
            changed = false;
        }
        return done || fixed.isEmpty();
    }

    private void restart() {
        budget.charge(lower.length);
        System.arraycopy(lower, 0, probeLower, 0, lower.length);
        System.arraycopy(upper, 0, probeUpper, 0, upper.length);
        for (int i = 0; i < lower.length; i++)
            lowerReasons[i] = upperReasons[i] = fixed.get(i) ? i : -1;
        lowUpdated.clear();
        highUpdated.clear();
        rowIndex = 0;
        passes = endpoints = 0;
        changed = false;
    }

    private void propagate(ExactLinearProgram.Constraint row) {
        BigInteger minimum = BigInteger.ZERO;
        int unknown = 0;
        for (var term : row.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            if (term.getValue().signum() == 0) continue;
            BigInteger value = term.getValue().signum() > 0 ? probeLower[term.getKey()] : probeUpper[term.getKey()];
            if (value == null) {
                unknown++;
                continue;
            }
            budget.operation(PlanningBudget.Operation.INTEGER, term.getValue().bitLength() + value.bitLength());
            minimum = minimum.add(term.getValue().multiply(value));
        }
        if (unknown == 0 && minimum.compareTo(row.upper()) > 0) {
            int selected = -1;
            BigInteger potential = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 1);
                int id = term.getKey();
                if (!fixed.get(id)) continue;
                BigInteger coefficient = term.getValue();
                if (coefficient.signum() == 0) continue;
                BigInteger bound = coefficient.signum() > 0 ? originalLower[id] : originalUpper[id];
                if (bound == null) {
                    selected = id;
                    break;
                }
                budget.operation(PlanningBudget.Operation.INTEGER,
                        coefficient.bitLength() + Math.max(bound.bitLength(), lower[id].bitLength()) + 1);
                BigInteger gain = coefficient.multiply(lower[id].subtract(bound));
                if (gain.compareTo(potential) > 0) {
                    selected = id;
                    potential = gain;
                }
            }
            if (selected < 0) selected = reason(row, -1);
            if (selected < 0) {
                done = true;
                return;
            }
            lower[selected] = originalLower[selected];
            upper[selected] = originalUpper[selected];
            fixed.clear(selected);
            if (!fixed.isEmpty()) restart();
            return;
        }
        for (var term : row.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            int id = term.getKey();
            BigInteger coefficient = term.getValue();
            if (coefficient.signum() == 0) continue;
            BigInteger bound = coefficient.signum() > 0 ? probeLower[id] : probeUpper[id];
            if (unknown - (bound == null ? 1 : 0) != 0) continue;
            budget.operation(PlanningBudget.Operation.INTEGER,
                    coefficient.bitLength() + minimum.bitLength() + row.upper().bitLength() +
                            (bound == null ? 0 : bound.bitLength()));
            BigInteger limit = row.upper().subtract(minimum);
            if (bound != null) limit = limit.add(coefficient.multiply(bound));
            BigInteger[] division = limit.divideAndRemainder(coefficient);
            BigInteger next = division[0];
            if (division[1].signum() < 0) next = next.add(BigInteger.valueOf(coefficient.signum() > 0 ? -1 : 1));
            if (coefficient.signum() > 0) {
                if (probeUpper[id] == null || next.compareTo(probeUpper[id]) < 0) {
                    probeUpper[id] = next;
                    if (!highUpdated.get(id)) {
                        highUpdated.set(id);
                        endpoints++;
                    }
                    upperReasons[id] = reason(row, id);
                    changed = true;
                }
            } else if (next.compareTo(probeLower[id]) > 0) {
                probeLower[id] = next;
                if (!lowUpdated.get(id)) {
                    lowUpdated.set(id);
                    endpoints++;
                }
                lowerReasons[id] = reason(row, id);
                changed = true;
            }
        }
    }

    // Only one fixing is released at a time and every release restarts the
    // probe. The minimum fixed id in a union is the minimum of the individual
    // ids, so no quadratic reason matrix is needed, even on transitive paths.
    private int reason(ExactLinearProgram.Constraint row, int excluded) {
        int selected = -1;
        for (var term : row.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            int id = term.getKey();
            if (id == excluded || term.getValue().signum() == 0) continue;
            int cause = term.getValue().signum() > 0 ? lowerReasons[id] : upperReasons[id];
            if (cause >= 0 && (selected < 0 || cause < selected)) selected = cause;
        }
        return selected;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
        done = true;
    }
}
