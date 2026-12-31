// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Positive elimination on rows implicated by repeated bound changes.
 * The trail determines pivot order only. A proposal is always a combination
 * of the caller's original inequalities with an explicit integer divisor.
 */
final class CountCycleElimination implements AutoCloseable {
    private record Row(Map<Integer, BigInteger> terms, BigInteger upper,
                       Map<Integer, BigInteger> parents, long bytes) {}
    private final PlanningBudget budget;
    private final List<Integer> pivots = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private final Set<Integer> seen = new HashSet<>();
    private Row path;
    private CountLpLearning.Cut proposal;
    private int pivot = 1, index;
    private long memory;
    private boolean matrix, declined;

    CountCycleElimination(PlanningBudget budget) { this.budget = budget; }

    /** Feed the latest explanation first, keeping the most recent pivot per bound direction. */
    boolean add(int variable, int id, ExactLinearProgram.Constraint row) {
        int bound = 2 * variable + (row.terms().get(variable).signum() < 0 ? 1 : 0);
        if (seen.contains(bound)) return true;
        if (!reserve(384)) return false;
        seen.add(bound);
        pivots.add(variable);
        rows.add(new Row(row.terms(), row.upper(), Map.of(id, BigInteger.ONE), 0));
        return true;
    }

    CountLpLearning.Cut proposal() { return proposal; }
    boolean declined() { return declined; }

    boolean step() {
        proposal = null;
        if (declined || rows.size() < 2 || pivot == rows.size()) return true;
        budget.check();
        // A single return path often closes the loop. Follow it before
        // visiting the other incidences in the elimination matrix.
        if (!matrix) {
            if (path == null) path = rows.get(0);
            Row next = eliminate(path, rows.get(pivot), pivots.get(pivot));
            if (next != null) {
                release(path.bytes);
                path = next;
            }
            if (++pivot == rows.size()) {
                matrix = true;
                pivot = 0;
                if (path.bytes != 0) proposal = normalize(path);
            }
            return false;
        }
        if (path != null) { release(path.bytes); path = null; }
        if (index != pivot) {
            Row old = rows.get(index);
            Row next = eliminate(old, rows.get(pivot), pivots.get(pivot));
            if (next != null) {
                release(old.bytes);
                rows.set(index, next);
                proposal = normalize(next);
            }
        }
        if (++index == rows.size()) { pivot++; index = 0; }
        return pivot == rows.size() || declined;
    }

    private Row eliminate(Row left, Row right, int variable) {
        var a = left.terms.get(variable);
        var b = right.terms.get(variable);
        if (a == null || b == null || a.signum() * b.signum() >= 0) return null;
        // Size the work maps and the independent proposal before multiplying.
        long entries = 4L + left.terms.size() + right.terms.size() + left.parents.size() + right.parents.size();
        long factor = (Math.max(a.bitLength(), b.bitLength()) + 8L) / 8;
        long bytes = 512L + entries * (256L + factor) + magnitude(left) + magnitude(right);
        if (!reserve(bytes)) return null;
        var common = a.gcd(b);
        var lm = b.abs().divide(common);
        var rm = a.abs().divide(common);
        var terms = sum(left.terms, right.terms, lm, rm);
        var parents = sum(left.parents, right.parents, lm, rm);
        var upper = multiply(left.upper, lm).add(multiply(right.upper, rm));
        // Only a common factor of the entire derivation may be removed
        // here. Rounding belongs at the final, exported inequality.
        var divisor = upper.abs();
        divisor = gcd(divisor, terms);
        divisor = gcd(divisor, parents);
        if (divisor.compareTo(BigInteger.ONE) > 0) {
            divide(terms, divisor);
            divide(parents, divisor);
            upper = upper.divide(divisor);
        }
        return new Row(terms, upper, parents, bytes);
    }

    private long magnitude(Row row) {
        long bytes = (row.upper.bitLength() + 7L) / 8;
        for (var a : row.terms.values()) { budget.check(); bytes += (a.bitLength() + 7L) / 8; }
        for (var a : row.parents.values()) { budget.check(); bytes += (a.bitLength() + 7L) / 8; }
        return bytes;
    }

    private BigInteger multiply(BigInteger a, BigInteger b) {
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(a.bitLength(), b.bitLength()));
        return a.multiply(b);
    }

    private Map<Integer, BigInteger> sum(Map<Integer, BigInteger> x, Map<Integer, BigInteger> y,
                                         BigInteger lm, BigInteger rm) {
        var terms = new TreeMap<Integer, BigInteger>();
        for (var e : x.entrySet()) {
            BigInteger v = multiply(e.getValue(), lm);
            if (v.signum() != 0) terms.put(e.getKey(), v);
        }
        for (var e : y.entrySet()) {
            BigInteger v = terms.merge(e.getKey(), multiply(e.getValue(), rm), BigInteger::add);
            if (v.signum() == 0) terms.remove(e.getKey());
        }
        return terms;
    }

    private BigInteger gcd(BigInteger start, Map<Integer, BigInteger> values) {
        for (var value : values.values()) {
            if (start.equals(BigInteger.ONE)) break;
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(start.bitLength(), value.bitLength()));
            start = start.gcd(value);
        }
        return start;
    }

    private void divide(Map<Integer, BigInteger> values, BigInteger divisor) {
        values.replaceAll((key, value) -> {
            budget.operation(PlanningBudget.Operation.INTEGER, value.bitLength());
            return value.divide(divisor);
        });
    }

    private CountLpLearning.Cut normalize(Row row) {
        var divisor = gcd(BigInteger.ZERO, row.terms).max(BigInteger.ONE);
        var terms = new ExactLinearProgram.RowBuilder();
        for (var e : row.terms.entrySet()) {
            budget.operation(PlanningBudget.Operation.INTEGER, e.getValue().bitLength());
            terms.add(e.getKey(), e.getValue().divide(divisor));
        }
        var upper = IntegerBounds.floor(row.upper, divisor);
        return new CountLpLearning.Cut(terms.build(upper), row.parents, divisor);
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) { declined = true; return false; }
        memory += bytes;
        return true;
    }

    private void release(long bytes) { budget.release(bytes); memory -= bytes; }

    @Override public void close() {
        release(memory);
        rows.clear();
        pivots.clear();
        seen.clear();
        path = null;
        proposal = null;
    }
}
