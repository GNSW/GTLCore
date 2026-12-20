// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Bounded numerical relaxation used only to suggest integer witnesses and row
 * combinations. A floating point status, objective or multiplier is never a
 * feasibility proof: callers must validate every conclusion with exact integers.
 */
final class CountNumericRelaxation {

    record Result(double[] point, double[] dual, boolean phaseOneInfeasible, long work, int pivots) {}

    /** One order owns a bounded pair of bases; every reuse checks its matrix and objective. */
    static final class Session implements AutoCloseable {

        private record Saved(CountNumericRelaxation solver, List<ExactLinearProgram.Constraint> matrix,
                             BigInteger[] objective, long memory) {}

        private PlanningBudget budget;
        private CountNumericRelaxation solver;
        private List<ExactLinearProgram.Constraint> matrix;
        private BigInteger[] objective;
        private Saved previous;
        private long memory, reused, rebuilt, invalidated, fallbacks, restored;
        private final boolean retainCold, wideProjection;
        private boolean coldPending, warmPending;
        private long resumed, warmResumed;

        Session() { this(false); }

        /** Explicit opt-in: retain primal and dual progress at safe continuation boundaries. */
        Session(boolean retainCold) { this(retainCold, false); }

        /** A separate projected candidate may use a wider, still bounded tableau. */
        Session(boolean retainCold, boolean wideProjection) {
            this.retainCold = retainCold;
            this.wideProjection = wideProjection;
        }

        Result solve(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] costs,
                     PlanningBudget budget, long maximumWork) {
            if (this.budget != budget) {
                clear();
                this.budget = budget;
            }
            long started = budget.threadWork();
            try {
                budget.checkpoint();
                if (!admissible(variables, rows, costs, maximumWork, wideProjection)) {
                    clear();
                    return null;
                }
                boolean matching = solver != null && matches(solver, matrix, objective, variables, rows, costs, started,
                        Math.max(1, maximumWork / 8), pending());
                if (pending()) {
                    // A partial primal OR dual tableau belongs to one exact
                    // RHS. It is not a completed basis for a different branch.
                    if (matching) {
                        boolean wasWarm = warmPending;
                        solver.resetWork(Math.max(1, maximumWork - (budget.threadWork() - started)));
                        Result result = null;
                        try {
                            if (warmPending) {
                                warmResumed++;
                                result = solver.warmRetained(rows);
                                if (result != null) reused++;
                            } else {
                                resumed++;
                                result = solver.solveRetained();
                            }
                            coldPending = warmPending = false;
                        } catch (Pause ignored) {
                            // Every mutation and basis swap of this pivot committed.
                        } catch (Stop ignored) {
                            coldPending = warmPending = false;
                        } finally { solver.flush(); }
                        if (pending() || result != null || !wasWarm) {
                            if (!pending() && (result == null || result.phaseOneInfeasible())) clearActive();
                            return result == null ? null : accounted(result, started);
                        }
                        // Numerical trouble or an unproductive dual run may
                        // still try a cold solve with this visit's remainder.
                        fallbacks++;
                    } else invalidated++;
                    clearActive();
                    matching = false;
                }
                if (!matching && previous != null && matches(previous.solver(), previous.matrix(), previous.objective(),
                        variables, rows, costs, started, Math.max(1, maximumWork / 8), false)) {
                    var saved = previous;
                    previous = solver == null ? null : new Saved(solver, matrix, objective, memory);
                    solver = saved.solver();
                    matrix = saved.matrix();
                    objective = saved.objective();
                    memory = saved.memory();
                    matching = true;
                    restored++;
                }
                if (solver != null) {
                    if (matching) {
                        solver.resetWork(Math.max(1, (maximumWork - (budget.threadWork() - started)) / 2));
                        Result result = null;
                        try {
                            solver.beginWarm();
                            if (retainCold) {
                                matrix = List.copyOf(rows);
                                warmPending = true;
                                result = solver.warmRetained(rows);
                                warmPending = false;
                            } else result = solver.warm(rows);
                        } catch (Pause ignored) {
                            // Keep the RHS transformation and complete dual
                            // pivots under the same request's existing budget.
                        } catch (Stop ignored) {
                            warmPending = false;
                        } finally {
                            solver.flush();
                        }
                        if (warmPending) return null;
                        if (result != null) {
                            reused++;
                            return accounted(result, started);
                        }
                        fallbacks++;
                        // An interrupted warm tableau is not a reusable basis.
                        clearActive();
                    } else {
                        invalidated++;
                        park();
                    }
                }
                long remaining = maximumWork - (budget.threadWork() - started);
                if (remaining <= 0) return null;
                long terms = 0;
                for (var row : rows) terms += row.terms().size();
                // The snapshot can outlive the caller's projected rows. Include
                // their maps and finite-double (at most 1024-bit) integer data,
                // plus the separately retained objective, before copying them.
                long bytes = workspaceBytes(variables, rows.size()) + 256L * (rows.size() + variables + terms);
                boolean reserved = budget.tryReserve(bytes);
                if (!reserved && previous != null) {
                    clearPrevious();
                    reserved = budget.tryReserve(bytes);
                }
                if (!reserved) {
                    // Retaining a matrix is optional; its smaller cold workspace
                    // can still fit under the same request's memory limit.
                    var result = CountNumericRelaxation.solve(variables, rows, costs, budget, remaining, wideProjection);
                    return result == null ? null : accounted(result, started);
                }
                memory = bytes;
                solver = new CountNumericRelaxation(variables, rows.size(), budget, remaining);
                Result result;
                try {
                    solver.initialize(rows, costs, wideProjection);
                    if (retainCold) {
                        matrix = List.copyOf(rows);
                        objective = costs.clone();
                        coldPending = true;
                    }
                    result = retainCold ? solver.solveRetained() : solver.solve();
                    coldPending = false;
                } catch (Pause ignored) {
                    result = null;
                } catch (Stop ignored) {
                    coldPending = false;
                    result = null;
                } finally {
                    solver.flush();
                }
                rebuilt++;
                if (result != null && !result.phaseOneInfeasible()) {
                    matrix = List.copyOf(rows);
                    objective = costs.clone();
                } else if (!coldPending) clearActive();
                return result == null ? null : accounted(result, started);
            } catch (RuntimeException | Error failure) {
                clear();
                throw failure;
            }
        }

        boolean pending() { return coldPending || warmPending; }
        long resumed() { return resumed; }
        long warmResumed() { return warmResumed; }

        private boolean matches(CountNumericRelaxation solver, List<ExactLinearProgram.Constraint> matrix, BigInteger[] objective,
                                int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] costs,
                                long started, long allowance, boolean sameBounds) {
            if (solver.variables != variables || matrix.size() != rows.size() || !Arrays.equals(objective, costs)) return false;
            // matrix is an immutable List.copyOf snapshot of immutable rows.
            // An owned prepared projection can hand that very list back; no
            // repeated row scan is needed to prove an unchanged pending scope.
            if (sameBounds && matrix == rows) return true;
            for (int r = 0; r < rows.size(); r++) {
                if (budget.threadWork() - started >= allowance) return false;
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (sameBounds && !matrix.get(r).upper().equals(rows.get(r).upper())) return false;
                var old = matrix.get(r).terms();
                var next = rows.get(r).terms();
                if (old == next) continue;
                if (old.size() != next.size()) return false;
                for (var term : old.entrySet()) {
                    if (budget.threadWork() - started >= allowance) return false;
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    if (!term.getValue().equals(next.get(term.getKey()))) return false;
                }
            }
            return true;
        }

        private Result accounted(Result result, long started) {
            return new Result(result.point(), result.dual(), result.phaseOneInfeasible(),
                    budget.threadWork() - started, result.pivots());
        }

        long reused() {
            return reused;
        }

        long rebuilt() {
            return rebuilt;
        }

        long invalidated() {
            return invalidated;
        }

        long fallbacks() {
            return fallbacks;
        }

        long restored() {
            return restored;
        }

        private void park() {
            clearPrevious();
            // Keeping an inactive basis is optional and must leave room for
            // other arms. No new budget or unaccounted copy is created here.
            if (matrix != null && memory <= budget.availableBytes() / 8) {
                previous = new Saved(solver, matrix, objective, memory);
                solver = null;
                matrix = null;
                objective = null;
                memory = 0;
            } else clearActive();
        }

        private void clearPrevious() {
            if (previous != null) budget.release(previous.memory());
            previous = null;
        }

        private void clear() {
            clearActive();
            clearPrevious();
        }

        private void clearActive() {
            coldPending = warmPending = false;
            solver = null;
            matrix = null;
            objective = null;
            if (budget != null) budget.release(memory);
            memory = 0;
        }

        @Override
        public void close() {
            clear();
        }
    }

    private static final double EPSILON = 1e-8;
    private static final int OPERATIONS_PER_UNIT = 16;

    private static final class Stop extends RuntimeException {

        Stop() {
            super(null, null, false, false);
        }
    }

    private static final class Pause extends RuntimeException {
        Pause() { super(null, null, false, false); }
    }

    private final int variables, rowCount;
    private final double[][] tableau;
    private final int[] basic, nonbasic, pivotColumns;
    private final double[] rowScales, rightHandSides, transformedBounds;
    private final PlanningBudget budget;
    private long maximumWork;
    private double objectiveScale;
    private long operations, charged;
    private int pivots;
    private int coldPhase, coldRow, coldIterations;
    private int warmPhase, warmRow, warmColumn, warmIterations;
    private double warmObjective;
    private Result warmResult;
    private long coldWork, warmWork;
    private boolean retainedCold, atomicPivot;

    static Result solve(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] objective,
                        PlanningBudget budget, long maximumWork) {
        return solve(variables, rows, objective, budget, maximumWork, false);
    }

    private static Result solve(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] objective,
                                PlanningBudget budget, long maximumWork, boolean wideProjection) {
        if (!admissible(variables, rows, objective, maximumWork, wideProjection)) return null;
        long bytes = workspaceBytes(variables, rows.size());
        if (!budget.tryReserve(bytes)) return null;
        CountNumericRelaxation solver = null;
        try {
            solver = new CountNumericRelaxation(variables, rows.size(), budget, maximumWork);
            // Initialize only after assigning solver so a rejected conversion
            // still charges its last partial batch and releases its workspace.
            solver.initialize(rows, objective, wideProjection);
            return solver.solve();
        } catch (Stop stopped) {
            return null;
        } finally {
            try {
                if (solver != null) solver.flush();
            } finally {
                budget.release(bytes);
            }
        }
    }

    /** Column indices only: callers must reconstruct and check the original exact system. */
    static int[] proposeBasis(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] objective,
                              PlanningBudget budget, long maximumWork) {
        maximumWork = Math.max(0, Math.min(maximumWork, budget.remainingWork() / 4));
        if (!admissible(variables, rows, objective, maximumWork)) return null;
        long bytes = workspaceBytes(variables, rows.size());
        if (!budget.tryReserve(bytes)) return null;
        CountNumericRelaxation solver = null;
        try {
            solver = new CountNumericRelaxation(variables, rows.size(), budget, maximumWork);
            solver.initialize(rows, objective);
            Result result = solver.solve();
            if (result == null || result.phaseOneInfeasible()) return null;
            int[] basis = new int[solver.basic.length];
            var seen = new BitSet(variables + rows.size());
            for (int r = 0; r < basis.length; r++) {
                solver.operation();
                int id = solver.basic[r];
                if (id < 0 || id >= variables + rows.size() || seen.get(id)) return null;
                seen.set(id);
                basis[r] = id;
            }
            solver.flush();
            budget.note("count_scaled_numeric_proposal", "basis=true; work=" + solver.charged + "; exact_reconstruction_required");
            return basis;
        } catch (Stop stopped) {
            return null;
        } finally {
            try {
                if (solver != null) solver.flush();
            } finally {
                budget.release(bytes);
            }
        }
    }

    private static boolean admissible(int variables, List<ExactLinearProgram.Constraint> rows,
                                      BigInteger[] objective, long maximumWork) {
        return admissible(variables, rows, objective, maximumWork, false);
    }

    private static boolean admissible(int variables, List<ExactLinearProgram.Constraint> rows,
                                      BigInteger[] objective, long maximumWork, boolean wideProjection) {
        // Sparse stock-supported requests can leave more free coordinates than
        // larger orders. Bound the actual rectangle as well as each dimension;
        // ordinary branch relaxations retain their previous admission limits.
        return variables >= 1 && variables <= (wideProjection ? 1024 : 512) &&
                objective.length == variables && rows.size() <= 2048 &&
                (rows.size() + 2L) * (variables + 2L) <= (wideProjection ? 2_097_152 : 1_048_576) && maximumWork >= 1;
    }

    private static long workspaceBytes(int variables, int rows) {
        return 4096L + (rows + 2L) * (variables + 2L) * Double.BYTES + 96L * (variables + rows);
    }

    private CountNumericRelaxation(int variables, int rowCount, PlanningBudget budget, long maximumWork) {
        this.variables = variables;
        this.rowCount = rowCount;
        this.budget = budget;
        this.maximumWork = maximumWork;
        tableau = new double[rowCount + 2][variables + 2];
        basic = new int[rowCount];
        nonbasic = new int[variables + 1];
        pivotColumns = new int[variables + 2];
        rowScales = new double[rowCount];
        rightHandSides = new double[rowCount];
        transformedBounds = new double[rowCount];
    }

    private void resetWork(long maximumWork) {
        this.maximumWork = maximumWork;
        operations = charged = 0;
        pivots = 0;
    }

    private void beginWarm() {
        warmPhase = warmRow = warmColumn = warmIterations = 0;
        warmObjective = 0;
        warmResult = null;
        warmWork = 0;
    }

    private Result warmRetained(List<ExactLinearProgram.Constraint> rows) {
        retainedCold = true;
        try { return warm(rows); }
        catch (Pause pause) {
            // A reusable basis can still be badly degenerate for the new RHS.
            // Bound a continued warm attempt by its measured cold construction
            // cost, rather than letting it monopolize every scheduler visit.
            long spent = warmWork + (operations + OPERATIONS_PER_UNIT - 1) / OPERATIONS_PER_UNIT;
            if (spent >= Math.max(2048, 2 * Math.min(Long.MAX_VALUE / 2, coldWork))) throw new Stop();
            throw pause;
        } finally {
            warmWork += (operations + OPERATIONS_PER_UNIT - 1) / OPERATIONS_PER_UNIT;
            retainedCold = false;
        }
    }

    /** Recompute B^-1*b, then dual-simplex. Every cursor commits after its scalar update. */
    private Result warm(List<ExactLinearProgram.Constraint> rows) {
        if (warmPhase == 0) {
            while (warmColumn <= variables) {
                operation();
                if (nonbasic[warmColumn] != -1 && tableau[rowCount][warmColumn] < -EPSILON) throw new Stop();
                warmColumn++;
            }
            warmPhase = 1;
        }
        if (warmPhase == 1) {
            while (warmRow < rowCount) {
                operation();
                if (basic[warmRow] < 0) throw new Stop();
                rightHandSides[warmRow] = finite(rows.get(warmRow).upper().doubleValue() / rowScales[warmRow]);
                warmRow++;
            }
            warmRow = 0;
            warmPhase = 2;
        }
        if (warmPhase == 2) {
            while (warmRow < rowCount) {
                operation();
                transformedBounds[warmRow] = basic[warmRow] >= variables ? rightHandSides[basic[warmRow] - variables] : 0;
                warmRow++;
            }
            warmColumn = 0;
            warmRow = -1;
            warmPhase = 3;
        }
        if (warmPhase == 3) {
            while (warmColumn <= variables) {
                if (nonbasic[warmColumn] >= variables) {
                    double value = rightHandSides[nonbasic[warmColumn] - variables];
                    if (warmRow < 0) {
                        operation();
                        warmObjective = finite(warmObjective + tableau[rowCount][warmColumn] * value);
                        warmRow = 0;
                    }
                    while (warmRow < rowCount) {
                        operation();
                        transformedBounds[warmRow] = finite(transformedBounds[warmRow] + tableau[warmRow][warmColumn] * value);
                        warmRow++;
                    }
                }
                warmColumn++;
                warmRow = -1;
            }
            warmRow = 0;
            warmPhase = 4;
        }
        if (warmPhase == 4) {
            while (warmRow < rowCount) {
                operation();
                tableau[warmRow][variables + 1] = transformedBounds[warmRow];
                warmRow++;
            }
            tableau[rowCount][variables + 1] = warmObjective;
            // The old phase-I objective is invalid after changing the RHS.
            Arrays.fill(tableau[rowCount + 1], 0);
            warmPhase = 5;
        }
        while (warmPhase == 5 && warmIterations < 8192) {
            int leaving = -1;
            for (int row = 0; row < rowCount; row++) {
                operation();
                if (tableau[row][variables + 1] < -EPSILON &&
                        (leaving < 0 || basic[row] < basic[leaving]))
                    leaving = row;
            }
            if (leaving < 0) {
                warmResult = optimum();
                warmPhase = 6;
                warmColumn = warmRow = 0;
                break;
            }
            int entering = -1;
            double ratio = 0;
            for (int column = 0; column <= variables; column++) {
                operation();
                if (nonbasic[column] == -1 || tableau[leaving][column] >= -EPSILON) continue;
                double next = finite(Math.max(0, tableau[rowCount][column]) / -tableau[leaving][column]);
                if (entering < 0 || next < ratio - EPSILON ||
                        Math.abs(next - ratio) <= EPSILON && nonbasic[column] < nonbasic[entering]) {
                    entering = column;
                    ratio = next;
                }
            }
            if (entering < 0) {
                // The leaving basis row is a numerical Farkas suggestion.
                // Exact callers still reconstruct a global integer consequence.
                var ray = new double[rowCount];
                if (basic[leaving] >= variables) ray[basic[leaving] - variables] = 1;
                for (int column = 0; column <= variables; column++) {
                    operation();
                    if (nonbasic[column] >= variables) ray[nonbasic[column] - variables] = Math.max(0, tableau[leaving][column]);
                }
                for (int row = 0; row < rowCount; row++) {
                    operation();
                    ray[row] = finite(ray[row] / rowScales[row]);
                }
                flush();
                return new Result(null, ray, true, charged, pivots);
            }
            warmIterations++;
            if (retainedCold) pivotRetained(leaving, entering);
            else pivot(leaving, entering);
        }
        if (warmPhase == 5) throw new Stop();
        // Validation also resumes. A large sparse matrix must not repeatedly
        // redo its entire scan after the dual solve has already finished.
        while (warmColumn < variables) {
            operation();
            double value = warmResult.point()[warmColumn];
            if (!Double.isFinite(value) || value < -EPSILON) throw new Stop();
            warmColumn++;
        }
        while (warmRow < rowCount) {
            // At most one row (1024 terms for wide projections) completes past a local slice; the
            // request's cancellation, time and total work checks remain active.
            atomicPivot = retainedCold;
            try {
                double sum = 0, magnitude = 1 + Math.abs(rightHandSides[warmRow]);
                for (var term : rows.get(warmRow).terms().entrySet()) {
                    operation();
                    double contribution = finite(term.getValue().doubleValue() / rowScales[warmRow] * warmResult.point()[term.getKey()]);
                    sum = finite(sum + contribution);
                    magnitude = finite(magnitude + Math.abs(contribution));
                }
                if (sum > rightHandSides[warmRow] + EPSILON * magnitude) throw new Stop();
                warmRow++;
            } finally { atomicPivot = false; }
            if (retainedCold && warmRow < rowCount && (operations + OPERATIONS_PER_UNIT - 1) / OPERATIONS_PER_UNIT >= maximumWork) {
                flush();
                throw new Pause();
            }
        }
        flush();
        var result = new Result(warmResult.point(), warmResult.dual(), false, charged, pivots);
        warmResult = null;
        return result;
    }

    private void initialize(List<ExactLinearProgram.Constraint> rows, BigInteger[] objective) {
        initialize(rows, objective, false);
    }

    private void initialize(List<ExactLinearProgram.Constraint> rows, BigInteger[] objective, boolean sparse) {
        for (int row = 0; row < rowCount; row++) {
            double scale = 1;
            for (var coefficient : rows.get(row).terms().values()) {
                operation();
                scale = Math.max(scale, Math.abs(finite(coefficient.doubleValue())));
            }
            rowScales[row] = scale;
            for (var term : rows.get(row).terms().entrySet()) {
                operation();
                if (term.getKey() < 0 || term.getKey() >= variables) throw new Stop();
                tableau[row][term.getKey()] = finite(term.getValue().doubleValue() / scale);
            }
            basic[row] = variables + row;
            // For a wide projection only relax violated or tight rows.
            // At x=0 the other rows already have slack. The worst deficit
            // therefore still supplies a feasible initial artificial basis.
            // At zero artificial value all original inequalities are back.
            // Leaving positive RHS rows untouched avoids phase-I fill.
            if (!sparse || rows.get(row).upper().signum() <= 0) tableau[row][variables] = -1;
            tableau[row][variables + 1] = finite(rows.get(row).upper().doubleValue() / scale);
        }
        double scale = 1;
        for (var coefficient : objective) {
            operation();
            scale = Math.max(scale, Math.abs(finite(coefficient.doubleValue())));
        }
        objectiveScale = scale;
        for (int column = 0; column < variables; column++) {
            operation();
            nonbasic[column] = column;
            tableau[rowCount][column] = -finite(objective[column].doubleValue() / scale);
        }
        nonbasic[variables] = -1;
        tableau[rowCount + 1][variables] = 1;
    }

    private Result solve() {
        int worst = -1;
        for (int row = 0; row < rowCount; row++) {
            operation();
            if (worst < 0 || tableau[row][variables + 1] < tableau[worst][variables + 1]) worst = row;
        }
        if (worst >= 0 && tableau[worst][variables + 1] < -EPSILON) {
            pivot(worst, variables);
            if (!simplex(rowCount + 1)) return null;
            if (tableau[rowCount + 1][variables + 1] < -EPSILON) {
                var dual = dual(rowCount + 1);
                flush();
                return new Result(null, dual, true, charged, pivots);
            }
            if (Math.abs(tableau[rowCount + 1][variables + 1]) > EPSILON) return null;
            for (int row = 0; row < rowCount; row++) if (basic[row] == -1) {
                int chosen = -1;
                for (int column = 0; column <= variables; column++) {
                    operation();
                    if (nonbasic[column] != -1 && Math.abs(tableau[row][column]) > EPSILON &&
                            (chosen < 0 || nonbasic[column] < nonbasic[chosen]))
                        chosen = column;
                }
                if (chosen < 0) return null;
                pivot(row, chosen);
            }
        }
        if (!simplex(rowCount)) return null;
        return optimum();
    }

    /**
     * The cold phase, cleanup cursor and iteration limit survive visits. Local
     * allowance may yield between complete pivots, never halfway through the
     * in-place tableau update. The shared request budget still interrupts every
     * scalar batch; that terminal exception discards the entire workspace.
     */
    private Result solveRetained() {
        retainedCold = true;
        try {
            if (coldPhase == 0) {
                int worst = -1;
                for (int row = 0; row < rowCount; row++) {
                    operation();
                    if (worst < 0 || tableau[row][variables + 1] < tableau[worst][variables + 1]) worst = row;
                }
                if (worst >= 0 && tableau[worst][variables + 1] < -EPSILON) {
                    coldPhase = 1;
                    pivotRetained(worst, variables);
                } else coldPhase = 3;
            }
            if (coldPhase == 1) {
                if (!simplexRetained(rowCount + 1)) return null;
                if (tableau[rowCount + 1][variables + 1] < -EPSILON) {
                    var dual = dual(rowCount + 1);
                    flush();
                    return new Result(null, dual, true, charged, pivots);
                }
                if (Math.abs(tableau[rowCount + 1][variables + 1]) > EPSILON) return null;
                coldPhase = 2;
                coldIterations = 0;
            }
            if (coldPhase == 2) {
                while (coldRow < rowCount) {
                    int row = coldRow;
                    if (basic[row] == -1) {
                        int chosen = -1;
                        for (int column = 0; column <= variables; column++) {
                            operation();
                            if (nonbasic[column] != -1 && Math.abs(tableau[row][column]) > EPSILON &&
                                    (chosen < 0 || nonbasic[column] < nonbasic[chosen])) chosen = column;
                        }
                        if (chosen < 0) return null;
                        coldRow++;
                        pivotRetained(row, chosen);
                    } else coldRow++;
                }
                coldPhase = 3;
            }
            if (!simplexRetained(rowCount)) return null;
            return optimum();
        } finally {
            coldWork += (operations + OPERATIONS_PER_UNIT - 1) / OPERATIONS_PER_UNIT;
            retainedCold = false;
        }
    }

    private boolean simplexRetained(int objectiveRow) {
        while (coldIterations < 8192) {
            int entering = -1;
            for (int column = 0; column <= variables; column++) {
                operation();
                if (nonbasic[column] != -1 && tableau[objectiveRow][column] < -EPSILON &&
                        (entering < 0 || tableau[objectiveRow][column] < tableau[objectiveRow][entering] - EPSILON ||
                                Math.abs(tableau[objectiveRow][column] - tableau[objectiveRow][entering]) <= EPSILON &&
                                        nonbasic[column] < nonbasic[entering])) entering = column;
            }
            if (entering < 0) return true;
            int leaving = -1;
            double ratio = 0;
            for (int row = 0; row < rowCount; row++) {
                operation();
                if (tableau[row][entering] <= EPSILON) continue;
                double next = finite(tableau[row][variables + 1] / tableau[row][entering]);
                if (leaving < 0 || next < ratio - EPSILON ||
                        Math.abs(next - ratio) <= EPSILON && basic[row] < basic[leaving]) {
                    leaving = row;
                    ratio = next;
                }
            }
            if (leaving < 0) return false;
            coldIterations++;
            pivotRetained(leaving, entering);
        }
        return false;
    }

    private void pivotRetained(int row, int column) {
        atomicPivot = true;
        try { pivot(row, column); }
        finally { atomicPivot = false; }
        flush();
        if (charged >= maximumWork) throw new Pause();
    }

    private Result optimum() {
        var point = new double[variables];
        for (int row = 0; row < rowCount; row++) {
            operation();
            if (basic[row] >= 0 && basic[row] < variables) point[basic[row]] = tableau[row][variables + 1];
        }
        var dual = dual(rowCount);
        flush();
        return new Result(point, dual, false, charged, pivots);
    }

    private double[] dual(int objectiveRow) {
        var dual = new double[rowCount];
        for (int column = 0; column <= variables; column++) {
            operation();
            if (nonbasic[column] >= variables) {
                int row = nonbasic[column] - variables;
                // Undo both normalizations before suggesting a combination of
                // the caller's rows. Phase one uses its own unit objective.
                dual[row] = finite(tableau[objectiveRow][column] *
                        (objectiveRow == rowCount ? objectiveScale : 1) / rowScales[row]);
            }
        }
        return dual;
    }

    private boolean simplex(int objectiveRow) {
        for (int iteration = 0; iteration < 8192; iteration++) {
            int entering = -1;
            for (int column = 0; column <= variables; column++) {
                operation();
                if (nonbasic[column] != -1 && tableau[objectiveRow][column] < -EPSILON &&
                        (entering < 0 || tableau[objectiveRow][column] < tableau[objectiveRow][entering] - EPSILON ||
                                Math.abs(tableau[objectiveRow][column] - tableau[objectiveRow][entering]) <= EPSILON &&
                                        nonbasic[column] < nonbasic[entering]))
                    entering = column;
            }
            if (entering < 0) return true;
            int leaving = -1;
            double ratio = 0;
            for (int row = 0; row < rowCount; row++) {
                operation();
                if (tableau[row][entering] <= EPSILON) continue;
                double next = finite(tableau[row][variables + 1] / tableau[row][entering]);
                if (leaving < 0 || next < ratio - EPSILON ||
                        Math.abs(next - ratio) <= EPSILON && basic[row] < basic[leaving]) {
                    leaving = row;
                    ratio = next;
                }
            }
            if (leaving < 0) return false;
            pivot(leaving, entering);
        }
        return false;
    }

    private void pivot(int row, int column) {
        double[] pivotRow = tableau[row];
        double pivot = finite(pivotRow[column]);
        if (Math.abs(pivot) < 1e-15) throw new Stop();
        pivots++;
        int columns = 0;
        // Scan the pivot row once. Sparse pivots do not need a full matrix
        // scan merely to rediscover the same zero columns in every row.
        for (int target = 0; target < variables + 2; target++) {
            operation();
            if (target != column && pivotRow[target] != 0) pivotColumns[columns++] = target;
        }
        for (int other = 0; other < rowCount + 2; other++) {
            operation();
            double[] values = tableau[other];
            if (other == row || values[column] == 0) continue;
            double factor = finite(values[column] / pivot);
            for (int index = 0; index < columns;) {
                // Keep the original check BEFORE each 256th scalar operation.
                // Between those boundaries, count locally so the hot cell loop
                // need not update the solver object or call operation each time.
                int end = index + Math.min(columns - index, 255 - (int) (operations & 255));
                int visited = 0;
                try {
                    while (index < end) {
                        int target = pivotColumns[index++];
                        visited++;
                        values[target] = finite(values[target] - pivotRow[target] * factor);
                    }
                } finally {
                    // A non-finite cell still consumes its scalar operation,
                    // exactly as the original operation(); finite(...) order.
                    operations += visited;
                }
                if (index < columns) {
                    operation();
                    int target = pivotColumns[index++];
                    values[target] = finite(values[target] - pivotRow[target] * factor);
                }
            }
        }
        for (int target = 0; target < variables + 2; target++) if (target != column) {
            operation();
            pivotRow[target] = finite(pivotRow[target] / pivot);
        }
        for (int other = 0; other < rowCount + 2; other++) if (other != row) {
            operation();
            tableau[other][column] = finite(tableau[other][column] / -pivot);
        }
        pivotRow[column] = 1 / pivot;
        int previous = basic[row];
        basic[row] = nonbasic[column];
        nonbasic[column] = previous;
    }

    private static double finite(double value) {
        if (!Double.isFinite(value)) throw new Stop();
        return value;
    }

    private void operation() {
        operations++;
        if ((operations & 255) == 0) {
            flush();
            if (charged >= maximumWork && !atomicPivot) {
                if (retainedCold) throw new Pause();
                throw new Stop();
            }
        }
    }

    private void flush() {
        // Scalar numerical operations are cheaper than exact rational pivots.
        // The shared work budget still checks time/cancellation every batch.
        long next = (operations + OPERATIONS_PER_UNIT - 1) / OPERATIONS_PER_UNIT;
        if (next > charged) {
            long delta = next - charged;
            charged = next;
            budget.charge(delta);
        } else budget.checkpoint();
    }
}
