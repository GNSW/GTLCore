// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.BitSet;
import java.util.List;

/**
 * Eliminate a chain of active signed bound causes. A timestamp only selects
 * candidate rows. Rebuild every inequality using the current domain before
 * making a jump or reporting a contradiction. In particular a proposal's
 * feedback must never be learned as a restriction on the original model.
 */
final class CountLowerCycle {
    record Reasons(List<BitSet> rows, BitSet[] lower, BitSet[] upper) {}

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final Runnable charge;
    private final Reasons reasons;
    private final long[] changed, origin;
    private final int[] row, via;
    private BitSet conflict;

    static long bytes(int variables) { return 512L + 48L * variables; }

    CountLowerCycle(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                    PlanningBudget budget, Runnable charge, Reasons reasons) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        this.charge = charge;
        this.reasons = reasons;
        changed = new long[2 * lower.length];
        origin = new long[changed.length];
        row = new int[2 * lower.length];
        via = new int[2 * lower.length];
    }

    // Use z[2*v] = x[v] and z[2*v+1] = -x[v], so both endpoint
    // improvements are increases. Candidates come from the minimizing
    // corner of a row. Keep two to exclude the pivot's own coordinate.
    private int first = -1, second = -1;
    private boolean jumped;

    void beginRow() { first = second = -1; }

    void observe(int v, boolean negated) {
        int key = 2 * v + (negated ? 1 : 0);
        if (changed[key] == 0) return;
        if (first < 0 || changed[first] < changed[key]) {
            second = first;
            first = key;
        } else if (second < 0 || changed[second] < changed[key]) second = key;
    }

    boolean jumped() { return jumped; }

    BigInteger preferred(int v) {
        return changed[2 * v + 1] > changed[2 * v] ? upper[v] : lower[v];
    }

    /** Returns true only for a contradiction in these rows and bounds. */
    boolean update(int key, boolean high, int id, long sequence) {
        int variable = 2 * key + (high ? 1 : 0);
        int pivot = (first >> 1) == key ? second : first;
        long last = changed[variable];
        row[variable] = id;
        via[variable] = pivot;
        changed[variable] = sequence;
        // The last visit must be in this causal chain. A fresh bound
        // from a completed projection begins a new chain, so its first
        // propagation wave need not walk and re-eliminate the same ring
        // from every successive pivot.
        origin[variable] = pivot < 0 ? sequence : origin[pivot];
        if (pivot < 0 || last == 0 || last < origin[variable]) return false;
        long before = sequence;
        for (int v = pivot; v != variable; v = via[v]) {
            charge.run();
            if (v < 0 || changed[v] <= last || changed[v] >= before) return false;
            before = changed[v];
        }
        return project(variable);
    }

    BitSet conflict() { return conflict; }

    private static void union(BitSet into, BitSet from) {
        if (from != null) into.or(from);
    }

    private boolean project(int start) {
        // left*z_start >= right*z_v + constant, initially equality.
        BigInteger left = BigInteger.ONE, right = BigInteger.ONE, constant = BigInteger.ZERO;
        BitSet premises = reasons != null ? new BitSet() : null;
        int v = start;
        do {
            charge.run();
            var constraint = rows.get(row[v]);
            int prev = via[v];
            if (premises != null) union(premises, reasons.rows.get(row[v]));
            BigInteger a = constraint.terms().get(v >> 1).abs();
            BigInteger b = constraint.terms().get(prev >> 1).abs();
            BigInteger c = constraint.upper().negate();
            for (var term : constraint.terms().entrySet()) {
                charge.run();
                int k = term.getKey();
                if (k == (v >> 1) || k == (prev >> 1)) continue;
                BigInteger cost = term.getValue();
                c = CountBounds.addProduct(c, cost, cost.signum() < 0 ? upper[k] : lower[k]);
                if (premises != null) union(premises, cost.signum() < 0 ? reasons.upper[k] : reasons.lower[k]);
            }
            // a*z_v >= b*z_prev + c. All multipliers are positive.
            BigInteger g = a.gcd(right), scale = a.divide(g), weight = right.divide(g);
            constant = constant.multiply(scale).add(c.multiply(weight));
            left = left.multiply(scale);
            right = b.multiply(weight);
            BigInteger common = left.gcd(right);
            if (!common.equals(BigInteger.ONE)) {
                // The left side is a multiple of common for every integer assignment.
                left = left.divide(common);
                right = right.divide(common);
                constant = constant.signum() > 0 ? CheckedAmounts.ceilDiv(constant, common) : constant.divide(common);
            }
            if (left.bitLength() > 2048 || right.bitLength() > 2048 || constant.bitLength() > 2048) return false;
            v = prev;
        } while (v != start);
        BigInteger margin = left.subtract(right);
        int key = start >> 1;
        boolean high = (start & 1) != 0;
        BigInteger current = high ? upper[key].negate() : lower[key];
        if (margin.multiply(current).compareTo(constant) >= 0) return false;
        if (margin.signum() <= 0) {
            if (premises != null && margin.signum() < 0)
                union(premises, high ? reasons.upper[key] : reasons.lower[key]);
            return contradiction(premises);
        }
        BigInteger next = constant.signum() > 0 ? CheckedAmounts.ceilDiv(constant, margin) : constant.divide(margin);
        if (high) next = next.negate();
        if (high ? next.compareTo(lower[key]) < 0 : upper[key] != null && next.compareTo(upper[key]) > 0) {
            if (premises != null) union(premises, high ? reasons.lower[key] : reasons.upper[key]);
            return contradiction(premises);
        }
        if (high) {
            if (reasons != null) reasons.upper[key] = premises;
            upper[key] = next;
        } else {
            if (reasons != null) reasons.lower[key] = premises;
            lower[key] = next;
        }
        origin[start] = changed[start];
        via[start] = -1;
        jumped = true;
        budget.note("count_cycle_bound", high ? "upper_jump" : "lower_jump");
        return false;
    }

    private boolean contradiction(BitSet premises) {
        conflict = premises == null ? new BitSet() : premises;
        budget.note("count_cycle_bound", "contradiction");
        return true;
    }
}
