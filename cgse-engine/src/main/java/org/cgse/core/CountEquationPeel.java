// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

/**
 * Construct a point in an underdetermined box of integer equations. Remove
 * rows with private pivots, project a real centre, then repair the rounded
 * point in reverse order. Only the exact, original rows authorize a result.
 * The Diophantine owner reserves the per-variable arrays and drives each
 * bounded step. Variable-size row storage is reserved here.
 */
final class CountEquationPeel implements AutoCloseable {
    private record Equation(int[] ids, BigInteger[] weights, BigInteger rhs, double norm) {}
    private record Pivot(Equation equation, int[] free) {}
    record Move(int x, int y, BigInteger dx, BigInteger dy, BigInteger cost) {}

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] low, width;
    private final double[] center;
    private final int[] degree;
    private final List<Equation> equations = new ArrayList<>();
    private final List<Pivot> order = new ArrayList<>();
    private final Map<Map<Integer, BigInteger>, BigInteger> pending = new LinkedHashMap<>();
    private final int precision;
    private int at, sweeps, nextTrial = 1;
    private int scan, chosen = -1, bestScore = Integer.MAX_VALUE, first, second;
    private BigInteger residual;
    private Move best;
    private long memory;
    private BigInteger[] trial, counts;
    private enum Phase { INDEX, PEEL, CENTER, REPAIR, CHECK, DONE }
    private Phase phase = Phase.INDEX;

    CountEquationPeel(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high,
                      PlanningBudget budget) {
        this.budget = budget;
        this.rows = rows;
        this.low = low;
        width = new BigInteger[low.length];
        degree = new int[low.length];
        center = new double[low.length];
        int bits = 0;
        for (int i = 0; i < low.length; i++) {
            budget.check();
            width[i] = high[i].subtract(low[i]);
            // A column absent from every equation may still have an exact
            // domain too wide for the floating center. Keep its lower end.
            double size = width[i].doubleValue();
            center[i] = Double.isFinite(size) ? size / 2 : 0;
            bits = Math.max(bits, width[i].bitLength());
        }
        precision = bits;
    }

    boolean step() {
        switch (phase) {
            case INDEX -> {
                if (at < rows.size()) {
                    var row = rows.get(at++);
                    if (row.terms().size() > 1 && !index(row)) return finish(false);
                } else if (!pending.isEmpty() || equations.isEmpty() || 2 * equations.size() > low.length) {
                    return finish(false);
                } else phase = Phase.PEEL;
            }
            case PEEL -> {
                if (scan < equations.size()) {
                    score(scan++);
                    return false;
                }
                if (chosen < 0) return finish(false);
                peel();
                if (order.size() == equations.size()) {
                    phase = Phase.CENTER;
                    at = 0;
                }
            }
            case CENTER -> {
                if (!project(equations.get(at++))) return finish(false);
                if (at == equations.size()) {
                    at = 0;
                    if (++sweeps == nextTrial) {
                        trial = new BigInteger[low.length];
                        for (int i = 0; i < trial.length; i++) {
                            budget.check();
                            trial[i] = BigDecimal.valueOf(Math.rint(center[i])).toBigInteger()
                                    .max(BigInteger.ZERO).min(width[i]);
                        }
                        phase = Phase.REPAIR;
                        at = order.size();
                    }
                }
            }
            case REPAIR -> {
                if (!scanPair(order.get(at - 1))) return false;
                boolean repaired = residual.signum() == 0 || best != null;
                residual = null;
                if (best != null) {
                    trial[best.x] = trial[best.x].add(best.dx);
                    trial[best.y] = trial[best.y].add(best.dy);
                }
                if (!repaired) {
                    if (sweeps >= precision) return finish(false);
                    nextTrial = Math.min(2 * sweeps, precision);
                    at = 0;
                    phase = Phase.CENTER;
                } else if (--at == 0) {
                    for (int i = 0; i < trial.length; i++) {
                        budget.check();
                        if (trial[i].signum() < 0 || trial[i].compareTo(width[i]) > 0) return finish(false);
                        trial[i] = trial[i].add(low[i]);
                    }
                    phase = Phase.CHECK;
                }
            }
            case CHECK -> {
                var row = rows.get(at++);
                BigInteger slack = row.upper();
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    slack = slack.subtract(term.getValue().multiply(trial[term.getKey()]));
                }
                if (slack.signum() < 0) return finish(false);
                if (at == rows.size()) return finish(true);
            }
            case DONE -> { return true; }
        }
        return false;
    }

    private boolean index(ExactLinearProgram.Constraint row) {
        int size = row.terms().size();
        long bytes = 320L + 240L * size;
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        var opposite = new LinkedHashMap<Integer, BigInteger>();
        for (var term : row.terms().entrySet()) {
            budget.check();
            if (term.getValue().signum() == 0) return false;
            opposite.put(term.getKey(), term.getValue().negate());
        }
        BigInteger other = pending.remove(opposite);
        if (other == null) return pending.putIfAbsent(row.terms(), row.upper()) == null;
        if (!other.equals(row.upper().negate())) return false;
        int[] ids = new int[size];
        BigInteger[] weights = new BigInteger[size];
        BigInteger rhs = row.upper();
        double norm = 0;
        int i = 0;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            BigInteger a = term.getValue();
            ids[i] = id;
            weights[i++] = a;
            rhs = rhs.subtract(a.multiply(low[id]));
            degree[id]++;
            norm += a.doubleValue() * a.doubleValue();
        }
        if (!Double.isFinite(norm)) return false;
        equations.add(new Equation(ids, weights, rhs, norm));
        return true;
    }

    // Prefer rows whose private coefficients have gcd 1, then the
    // row with least choice. Score one row per scheduler turn.
    private void score(int i) {
        var row = equations.get(i);
        BigInteger divisor = BigInteger.ZERO;
        int free = 0;
        for (int j = 0; j < row.ids.length; j++) {
            budget.check();
            if (degree[row.ids[j]] != 1) continue;
            free++;
            divisor = divisor.gcd(row.weights[j]);
        }
        if (free < 2) return;
        int score = free + (divisor.equals(BigInteger.ONE) ? 0 : low.length);
        if (score < bestScore) {
            chosen = i;
            bestScore = score;
        }
    }

    // Each private column is absent from all rows repaired before this one.
    private void peel() {
        var row = equations.get(chosen);
        Collections.swap(equations, chosen, order.size());
        int[] free = new int[row.ids.length];
        int size = 0;
        for (int j = 0; j < row.ids.length; j++) {
            budget.check();
            if (--degree[row.ids[j]] == 0) free[size++] = j;
        }
        order.add(new Pivot(row, Arrays.copyOf(free, size)));
        scan = order.size();
        chosen = -1;
        bestScore = Integer.MAX_VALUE;
    }

    // A box projection after each Kaczmarz update only suggests a centre.
    private boolean project(Equation row) {
        double error = row.rhs.doubleValue();
        for (int j = 0; j < row.ids.length; j++) {
            budget.check();
            error -= row.weights[j].doubleValue() * center[row.ids[j]];
        }
        if (!Double.isFinite(error)) return false;
        double step = error / row.norm;
        for (int j = 0; j < row.ids.length; j++) {
            budget.check();
            int id = row.ids[j];
            center[id] = Math.min(width[id].doubleValue(), Math.max(0, center[id] + step * row.weights[j].doubleValue()));
            if (!Double.isFinite(center[id])) return false;
        }
        return true;
    }

    // A wide row may have quadratically many pairs. Retain the best
    // displacement across turns without materializing the pair list.
    private boolean scanPair(Pivot pivot) {
        if (residual == null) {
            Equation row = pivot.equation;
            residual = row.rhs;
            for (int i = 0; i < row.ids.length; i++) {
                budget.check();
                residual = residual.subtract(row.weights[i].multiply(trial[row.ids[i]]));
            }
            first = 1;
            second = 0;
            best = null;
        }
        if (residual.signum() == 0) return true;
        budget.charge(24);
        Move move = closest(pivot.equation, pivot.free[first], pivot.free[second], residual);
        if (move != null && (best == null || move.cost.compareTo(best.cost) < 0)) best = move;
        if (++second == first) {
            second = 0;
            first++;
        }
        return first == pivot.free.length;
    }

    // Intersect the one-dimensional lattice a*dx+b*dy=error with both
    // variable intervals. Minimize squared displacement on that interval.
    private Move closest(Equation row, int i, int j, BigInteger error) {
        int x = row.ids[i], y = row.ids[j];
        return closest(x, y, row.weights[i], row.weights[j], trial[x], trial[y], width[x], width[y], error);
    }

    static Move closest(int x, int y, BigInteger a, BigInteger b, BigInteger initialX, BigInteger initialY,
                        BigInteger maximumX, BigInteger maximumY, BigInteger error) {
        BigInteger g = a.gcd(b);
        if (error.mod(g).signum() != 0) return null;
        BigInteger sx = b.abs().divide(g), sy = a.divide(g).multiply(BigInteger.valueOf(-b.signum()));
        BigInteger dx = sx.equals(BigInteger.ONE) ? BigInteger.ZERO :
                error.divide(g).multiply(a.divide(g).mod(sx).modInverse(sx)).mod(sx);
        BigInteger dy = error.subtract(a.multiply(dx)).divide(b);
        BigInteger left = IntegerBounds.ceil(initialX.negate().subtract(dx), sx);
        BigInteger right = IntegerBounds.floor(maximumX.subtract(initialX).subtract(dx), sx);
        BigInteger bottom = initialY.negate().subtract(dy), top = bottom.add(maximumY);
        left = left.max(IntegerBounds.ceil(sy.signum() > 0 ? bottom : top, sy));
        right = right.min(IntegerBounds.floor(sy.signum() > 0 ? top : bottom, sy));
        if (left.compareTo(right) > 0) return null;
        BigInteger norm = sx.multiply(sx).add(sy.multiply(sy));
        BigInteger dot = sx.multiply(dx).add(sy.multiply(dy));
        BigInteger t = IntegerBounds.floor(norm.shiftRight(1).subtract(dot), norm).max(left).min(right);
        dx = dx.add(sx.multiply(t));
        dy = dy.add(sy.multiply(t));
        return new Move(x, y, dx, dy, dx.multiply(dx).add(dy.multiply(dy)));
    }

    BigInteger[] counts() { return counts; }

    private boolean finish(boolean found) {
        if (found) counts = trial;
        phase = Phase.DONE;
        budget.note("count_equation_peel", "rows=" + equations.size() + "; pivots=" + order.size() +
                "; sweeps=" + sweeps + "; witness=" + found);
        return true;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
