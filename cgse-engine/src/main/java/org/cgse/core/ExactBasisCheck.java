// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.BooleanSupplier;

import static org.cgse.core.ExactRational.*;

/** Independent original-row replay. The visit owns both its exact arithmetic
 * cursors and allowance; a yield neither funds a restart nor publishes a result. */
final class ExactBasisCheck implements AutoCloseable {
    record Result(ExactLinearProgram.Result status, ExactRational[] point, ExactRational[] dual) {}
    static final Result UNKNOWN = new Result(ExactLinearProgram.Result.UNKNOWN, null, null);

    private static final class Stop extends RuntimeException {
        Stop() { super(null, null, false, false); }
    }

    private enum Phase {
        GUESS, INDEX, PRICE, COLUMNS, FACTOR, SOLVE, TRANSPOSE, OBJECTIVE, PRIMAL, DUAL
    }

    private final PlanningBudget budget;
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] cost;
    private final CountNumericRelaxation.Result hint;
    private final int[] basis;
    private final int n, m, leaving;
    private final boolean optimum;
    private final BooleanSupplier pay = this::charge;
    private final BooleanSupplier service = this::serve;
    private long left, visit, memory;
    private Phase phase;
    private Result result;
    private int cursor, basic, row;
    private boolean found;
    private int[] position;
    private boolean[] slack;
    private ExactRational[] primal, prices, x, y, activity;
    private ExactRational attained = ZERO, upper = ZERO, sum;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private List<Map<Integer, ExactRational>> columns;
    private ExactSparseFactor factor;
    private ExactSparseFactor.Application apply;

    private ExactBasisCheck(List<ExactLinearProgram.Constraint> rows, BigInteger[] cost,
                            CountNumericRelaxation.Result hint, int[] basis, int leaving,
                            PlanningBudget budget, long allowance) {
        this.rows = rows;
        this.cost = cost;
        this.hint = hint;
        this.basis = basis;
        this.leaving = leaving;
        this.budget = budget;
        this.left = allowance;
        n = cost.length;
        m = rows.size();
        optimum = hint == null ? leaving == -1 : !hint.phaseOneInfeasible();
        found = optimum;
    }

    /** Minimum extra work before the original-row replay. Both a guessed
     * vector and a reconstructed basis are admissible routes. A Farkas ray
     * requires at least one nonzero price and cannot exclude a feasible zero. */
    static long preparationWork(int n, int m, boolean zeroFeasible) {
        long optimum = Math.min((long) n + m, 3L * m); // GUESS or INDEX + PRICE + COLUMNS
        return zeroFeasible ? optimum : Math.min(optimum, m + 1L);
    }

    /** Columns 0..n-1 are original variables. Slack r has ID n+r.
     * Pass -1 for maximization, otherwise the ID of the leaving BASIC variable. */
    static ExactBasisCheck checking(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] cost,
                                    int[] basis, int leaving, PlanningBudget budget, long maximumWork) {
        budget.checkpoint();
        long allowance = Math.min(maximumWork, budget.remainingWork());
        if (rows == null || basis == null || variables < 0 || basis.length != rows.size() ||
                (long) variables + basis.length > Integer.MAX_VALUE || cost == null || cost.length != variables ||
                leaving < -1 || leaving >= variables + basis.length ||
                allowance <= 0 || allowance < variables + 3L * basis.length) return null;
        return new ExactBasisCheck(rows, cost, null, basis, leaving, budget, allowance);
    }

    static ExactBasisCheck replaying(List<ExactLinearProgram.Constraint> rows, BigInteger[] cost,
                                     CountNumericRelaxation.Result hint, PlanningBudget budget, long maximumWork) {
        budget.checkpoint();
        long allowance = Math.min(maximumWork, budget.remainingWork());
        if (allowance <= 0 || rows == null || cost == null || hint == null ||
                hint.dual() == null || hint.dual().length != rows.size() ||
                !hint.phaseOneInfeasible() && (hint.point() == null || hint.point().length != cost.length) ||
                allowance < 2L * cost.length + rows.size()) return null;
        return new ExactBasisCheck(rows, cost, hint, null, -1, budget, allowance);
    }

    static Result check(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] cost,
                        int[] basis, int leaving, PlanningBudget budget, long maximumWork) {
        try (var test = checking(variables, rows, cost, basis, leaving, budget, maximumWork)) {
            return test == null ? UNKNOWN : test.advance(Long.MAX_VALUE);
        }
    }

    static Result replay(List<ExactLinearProgram.Constraint> rows, BigInteger[] cost,
                         CountNumericRelaxation.Result hint, PlanningBudget budget, long maximumWork) {
        try (var test = replaying(rows, cost, hint, budget, maximumWork)) {
            return test == null ? UNKNOWN : test.advance(Long.MAX_VALUE);
        }
    }

    private void reserve(long bytes) {
        if (!budget.tryReserve(bytes)) throw new Stop();
        memory += bytes;
    }

    // The forward pass funded these rows. Yield to the caller without
    // consuming the same hard allowance a second time.
    private boolean serve() {
        if (visit <= 0) return false;
        budget.dispatch();
        visit--;
        return true;
    }

    private boolean charge() {
        if (left <= 0) throw new Stop();
        if (visit <= 0) return false;
        budget.check();
        visit--;
        left--;
        return true;
    }

    /** Null means suspended. A null point is never itself evidence of infeasibility. */
    Result advance(long quantum) {
        if (result != null) return result;
        try {
            budget.checkpoint();
            left = Math.min(left, budget.remainingWork());
            visit = quantum;
            if (phase == null) {
                reserve(2048L + 24L * n + 16L * m);
                if (hint != null) {
                    x = optimum ? new ExactRational[n] : null;
                    y = new ExactRational[m];
                    phase = Phase.GUESS;
                } else {
                    position = new int[n];
                    slack = new boolean[m];
                    phase = Phase.INDEX;
                }
            }
            result = verify();
        } catch (Stop | ExactRational.PrecisionLimit declined) {
            result = UNKNOWN;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
        if (result != null) close();
        return result;
    }

    // Continued fractions choose proposals only. Both vectors still have to
    // satisfy the exact original rows and the dual conditions below.
    private double remainder, value;
    private long p0, p1, q0, q1;
    private boolean fraction;

    private boolean guess() {
        while (cursor < n + (long) m) {
            boolean variable = cursor < n;
            if (variable && !optimum) { cursor = n; continue; }
            double[] source = variable ? hint.point() : hint.dual();
            var output = variable ? x : y;
            int i = variable ? cursor : cursor - n;
            if (!fraction) {
                if (!charge()) return false;
                value = source[i];
                if (!(value >= -1e-7 && value < 0x1p53)) throw new Stop();
                if (value < 1e-8) {
                    output[i] = ZERO;
                    cursor++;
                    continue;
                }
                reserve(256);
                p0 = q1 = 0;
                p1 = q0 = 1;
                remainder = value;
                fraction = true;
            }
            if (!charge()) return false;
            long whole = (long) remainder;
            if (whole < 0 || whole > 0 && (p1 > (Long.MAX_VALUE - p0) / whole ||
                    q1 > (Long.MAX_VALUE - q0) / whole)) throw new Stop();
            long p = whole * p1 + p0, q = whole * q1 + q0;
            if (q > 1.0 / Math.sqrt(Math.ulp(value))) throw new Stop();
            if (Math.abs(value - (double) p / q) <= 1e-8) {
                output[i] = new ExactRational(BigInteger.valueOf(p), BigInteger.valueOf(q));
                cursor++;
                fraction = false;
                continue;
            }
            remainder = 1 / (remainder - whole);
            p0 = p1;
            p1 = p;
            q0 = q1;
            q1 = q;
        }
        return true;
    }

    private void replayVectors() {
        cursor = 0;
        row = 0;
        activity = new ExactRational[n];
        phase = Phase.OBJECTIVE;
    }

    private Result verify() {
        while (true) switch (phase) {
            case GUESS -> {
                if (!guess()) return null;
                replayVectors();
            }
            case INDEX -> {
                while (cursor < m) {
                    if (!charge()) return null;
                    int id = basis[cursor++];
                    if (id < 0 || id >= n + m) return UNKNOWN;
                    if (id == leaving) found = true;
                    if (id < n) {
                        if (position[id] != 0) return UNKNOWN;
                        position[id] = ++basic;
                    } else {
                        if (slack[id - n]) return UNKNOWN;
                        slack[id - n] = true;
                    }
                }
                if (!found) return UNKNOWN;
                reserve(2304L * basic);
                columns = new ArrayList<>(basic);
                primal = optimum ? new ExactRational[basic] : null;
                prices = new ExactRational[basic];
                for (int j = 0; j < basic; j++) {
                    if ((j & 255) == 255) budget.checkpoint();
                    columns.add(new LinkedHashMap<>());
                }
                Arrays.fill(prices, ZERO);
                if (!optimum && leaving < n) prices[position[leaving] - 1] = ONE;
                cursor = 0;
                phase = optimum ? Phase.PRICE : Phase.COLUMNS;
            }
            case PRICE -> {
                while (cursor < m) {
                    if (!charge()) return null;
                    int id = basis[cursor++];
                    if (id < n) {
                        if (cost[id] == null) return UNKNOWN;
                        prices[position[id] - 1] = of(cost[id]);
                    }
                }
                cursor = 0;
                phase = Phase.COLUMNS;
            }
            case COLUMNS -> {
                // A basic slack forms an identity block. Its row contributes
                // only to the final replay or the leaving slack's price.
                while (row < m) {
                    if (terms == null) {
                        if (!charge()) return null;
                        if (slack[row] && row + n != leaving) { row++; continue; }
                        var r = rows.get(row);
                        if (r == null || r.upper() == null) return UNKNOWN;
                        if (optimum) primal[cursor] = of(r.upper());
                        terms = r.terms().entrySet().iterator();
                    }
                    while (terms.hasNext()) {
                        if (!charge()) return null;
                        var term = terms.next();
                        int id = term.getKey();
                        if (id < 0 || id >= n) return UNKNOWN;
                        int j = position[id] - 1;
                        if (j < 0 || term.getValue().signum() == 0) continue;
                        if (slack[row]) prices[j] = of(term.getValue()).negate();
                        else {
                            reserve(160L);
                            columns.get(j).put(cursor, of(term.getValue()));
                        }
                    }
                    terms = null;
                    if (!slack[row]) cursor++;
                    row++;
                }
                if (cursor != basic) return UNKNOWN;
                if (basic == 0) { expand(); continue; }
                if (left <= 0) return UNKNOWN;
                factor = new ExactSparseFactor(columns, budget);
                columns = null;
                phase = Phase.FACTOR;
            }
            case FACTOR -> {
                if (!factor.advance(pay)) return null;
                if (!factor.ready()) return UNKNOWN;
                if (optimum) {
                    apply = factor.new Application(primal, false);
                    phase = Phase.SOLVE;
                } else beginTranspose();
            }
            case SOLVE -> {
                if (!apply.advance(pay, service)) return null;
                beginTranspose();
            }
            case TRANSPOSE -> {
                if (!apply.advance(pay, service)) return null;
                apply = null;
                factor.close();
                factor = null;
                expand();
            }
            case OBJECTIVE -> {
                while (cursor < n) {
                    if (!charge()) return null;
                    int j = cursor++;
                    if (cost[j] == null) return UNKNOWN;
                    if (optimum) {
                        if (position != null) x[j] = position[j] == 0 ? ZERO : primal[position[j] - 1];
                        if (x[j].signum() < 0) return UNKNOWN;
                        if (x[j].signum() != 0) attained = attained.add(x[j].multiply(of(cost[j])));
                    }
                }
                primal = null;
                cursor = 0;
                phase = Phase.PRIMAL;
            }
            case PRIMAL -> {
                while (row < m) {
                    var r = rows.get(row);
                    if (terms == null) {
                        if (!charge()) return null;
                        if (slack != null)
                            y[row] = slack[row] ? (row + n == leaving ? ONE : ZERO) : prices[cursor++];
                        if (r == null || r.upper() == null || y[row].signum() < 0) return UNKNOWN;
                        sum = ZERO;
                        terms = r.terms().entrySet().iterator();
                    }
                    while (terms.hasNext()) {
                        if (!charge()) return null;
                        var term = terms.next();
                        int j = term.getKey();
                        if (j < 0 || j >= n) return UNKNOWN;
                        if (term.getValue().signum() == 0) continue;
                        if (optimum && x[j].signum() != 0) sum = sum.add(x[j].multiply(of(term.getValue())));
                        if (y[row].signum() != 0) {
                            if (activity[j] == null) {
                                reserve(768L);
                                activity[j] = ZERO;
                            }
                            activity[j] = activity[j].add(y[row].multiply(of(term.getValue())));
                        }
                    }
                    terms = null;
                    var b = of(r.upper());
                    if (optimum && (sum.compareTo(b) > 0 || slack != null && !slack[row] && !sum.equals(b))) return UNKNOWN;
                    if (y[row].signum() != 0) upper = upper.add(y[row].multiply(b));
                    row++;
                }
                prices = null;
                cursor = 0;
                phase = Phase.DUAL;
            }
            case DUAL -> {
                while (cursor < n) {
                    if (!charge()) return null;
                    int j = cursor++;
                    var price = activity[j] == null ? ZERO : activity[j];
                    var target = optimum ? of(cost[j]) : ZERO;
                    if (price.compareTo(target) < 0) return UNKNOWN;
                    if (position != null && position[j] != 0 && !price.equals(j == leaving ? ONE : target)) return UNKNOWN;
                }
                if (optimum) return attained.equals(upper) ?
                        new Result(ExactLinearProgram.Result.OPTIMAL, x, y) : UNKNOWN;
                return upper.signum() < 0 ? new Result(ExactLinearProgram.Result.INFEASIBLE, null, y) : UNKNOWN;
            }
        }
    }

    private void beginTranspose() {
        apply = factor.new Application(prices, true);
        phase = Phase.TRANSPOSE;
    }

    private void expand() {
        x = optimum ? new ExactRational[n] : null;
        y = new ExactRational[m];
        // Fill x and y at the already metered objective and row cursors.
        replayVectors();
    }

    @Override
    public void close() {
        if (result == null) result = UNKNOWN;
        if (factor != null) factor.close();
        factor = null;
        apply = null;
        terms = null;
        columns = null;
        primal = prices = activity = x = y = null;
        position = null;
        slack = null;
        budget.release(memory);
        memory = 0;
    }
}
