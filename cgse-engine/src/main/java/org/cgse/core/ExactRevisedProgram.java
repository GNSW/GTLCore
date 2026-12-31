// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Sparse revised simplex with product-form basis updates. Columns
 * remain sparse; only basis solves use dense vectors. Exact primal/dual checks
 * own the result. Refactorization yields without publishing a partial basis.
 */
final class ExactRevisedProgram implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private record Eta(int pivot, int[] rows, ExactRational[] values, ExactRational divisor) {}

    private static final class Stop extends RuntimeException {

        Stop() {
            super(null, null, false, false);
        }
    }

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] objective;
    private final PlanningBudget budget;
    private final int n, m;
    private final List<Map<Integer, ExactRational>> columns = new ArrayList<>();
    private final List<Eta> updates = new ArrayList<>();
    private ExactSparseFactor factor;
    private int nextRefactor = 64, refactorizations;
    private long updateMemory;
    private int[] basic, signs;
    private BitSet occupied;
    private ExactRational[] values, dual, point, certificate;
    private int phase, pricing, entering = -1, cleanup;
    private long memory, work;
    private ExactLinearProgram.Result result;
    private boolean hot, feasibility;

    static long workspace(int n, int m, long entries) {
        // Structural, slack and phase-I artificial columns share one index space.
        if (n < 0 || m < 0 || entries < 0 || n + 2L * m > Integer.MAX_VALUE - 8L)
            return Long.MAX_VALUE;
        long base = 4096L + 1024L * (n + 3L * m);
        return entries > (Long.MAX_VALUE - base) / 384L ? Long.MAX_VALUE : base + 384L * entries;
    }

    ExactRevisedProgram(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] objective, PlanningBudget budget) {
        this(variables, rows, objective, budget, null);
    }

    ExactRevisedProgram(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] objective, PlanningBudget budget, ExactLinearProgram.Basis ancestor) {
        this(variables, rows, objective, budget, ancestor, null);
    }

    ExactRevisedProgram(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] objective,
                        PlanningBudget budget, ExactLinearProgram.Basis ancestor, Match match) {
        this(variables, rows, objective, budget, ancestor, match, ExactLinearProgram.matrix(rows, budget, false).entries());
    }

    ExactRevisedProgram(int variables, List<ExactLinearProgram.Constraint> rows, BigInteger[] objective,
                        PlanningBudget budget, ExactLinearProgram.Basis ancestor, Match match, long entries) {
        n = variables;
        m = rows.size();
        this.rows = rows;
        this.objective = objective;
        this.budget = budget;
        long bytes = workspace(n, m, entries);
        if (bytes == Long.MAX_VALUE || !budget.tryReserve(bytes)) {
            result = ExactLinearProgram.Result.UNKNOWN;
            return;
        }
        memory = bytes;
        try {
            // With zero objective the slack basis is dual feasible for any
            // right-hand side. Start dual simplex here as well as on a warm
            // basis. No artificial columns or phase-one cleanup are needed.
            work += charges.addTicks(budget.operations(PlanningBudget.Operation.SCAN, 0, n));
            feasibility = true;
            for (int j = 0; j < n; j++) {
                columns.add(new LinkedHashMap<>());
                if (objective[j].signum() != 0) feasibility = false;
            }
            if (feasibility) phase = 4;
            basic = new int[m];
            signs = new int[m];
            values = new ExactRational[m];
            occupied = new BitSet();
            for (int r = 0; r < m; r++) {
                charge();
                for (var term : rows.get(r).terms().entrySet()) {
                    charge();
                    if (term.getValue().signum() != 0) columns.get(term.getKey()).put(r, ExactRational.of(term.getValue()));
                }
                var upper = rows.get(r).upper();
                boolean negative = !feasibility && upper.signum() < 0;
                signs[r] = negative ? -1 : 1;
                basic[r] = (negative ? n + m : n) + r;
                occupied.set(basic[r]);
                values[r] = ExactRational.of(negative ? upper.negate() : upper);
            }
            if (ancestor != null) warm(ancestor, match);
        } catch (Stop | ExactRational.PrecisionLimit limit) {
            finish(ExactLinearProgram.Result.UNKNOWN);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    boolean step() {
        if (result != null) return true;
        try {
            if (pending != null) return stepFactor();
            charge();
            if (updates.size() >= nextRefactor) {
                nextRefactor += 64;
                pending = new FactorTrial(basic, Purpose.REFACTOR, 0);
                return false;
            }
            if (phase == 4) return dualStep();
            if (phase == 1) return cleanup();
            if (dual == null) {
                dual = dual();
                pricing = 0;
                entering = -1;
            }
            int total = phase == 0 ? n + 2 * m : n + m;
            for (int end = pricing + Math.min(64, total - pricing); pricing < end; pricing++) {
                charge();
                if (occupied.get(pricing)) continue;
                ExactRational reduced = cost(pricing).subtract(dotColumn(pricing, dual));
                if (reduced.signum() > 0) {
                    entering = pricing++;
                    break;
                }
            }
            if (entering < 0 && pricing < total) return false;
            if (entering < 0) {
                if (phase == 0) {
                    boolean artificial = false;
                    for (int r = 0; r < m; r++) if (basic[r] >= n + m && values[r].signum() > 0) artificial = true;
                    if (artificial) return certify("sparse_revised_phase_one", dual);
                    phase = 1;
                    dual = null;
                    return false;
                }
                point = new ExactRational[n];
                Arrays.fill(point, ExactRational.ZERO);
                for (int r = 0; r < m; r++) if (basic[r] < n) point[basic[r]] = values[r];
                return finish(verifyOptimum() ? ExactLinearProgram.Result.OPTIMAL : ExactLinearProgram.Result.UNKNOWN);
            }
            ExactRational[] direction = column(entering);
            solve(direction);
            int leaving = -1;
            ExactRational ratio = null;
            for (int r = 0; r < m; r++) {
                charge();
                if (direction[r].signum() <= 0) continue;
                ExactRational next = values[r].divide(direction[r]);
                if (leaving < 0 || next.compareTo(ratio) < 0 || next.equals(ratio) && basic[r] < basic[leaving]) {
                    leaving = r;
                    ratio = next;
                }
            }
            if (leaving < 0) return finish(phase == 0 ? ExactLinearProgram.Result.UNKNOWN : ExactLinearProgram.Result.UNBOUNDED);
            pivot(leaving, entering, direction, ratio);
            dual = null;
            return false;
        } catch (Stop | ExactRational.PrecisionLimit limit) {
            point = null;
            return finish(ExactLinearProgram.Result.UNKNOWN);
        }
    }

    // The exact constraint lists are immutable. Never accept a match for a
    // different ancestor or projected row set.
    static final class Match {
        private final ExactLinearProgram.Basis ancestor;
        final List<ExactLinearProgram.Constraint> rows;

        private Match(ExactLinearProgram.Basis ancestor, List<ExactLinearProgram.Constraint> rows) {
            this.ancestor = ancestor;
            this.rows = rows;
        }
    }

    static Match match(ExactLinearProgram.Basis ancestor, List<ExactLinearProgram.Constraint> rows, PlanningBudget budget) {
        if (ancestor == null || ancestor.revised == null || ancestor.constraints.size() != rows.size()) return null;
        var current = List.copyOf(rows);
        return sameMatrix(ancestor.constraints, current, budget) ? new Match(ancestor, current) : null;
    }

    private static boolean sameMatrix(List<ExactLinearProgram.Constraint> saved,
                                      List<ExactLinearProgram.Constraint> current, PlanningBudget budget) {
        if (saved.size() != current.size()) return false;
        // A single parameter can move in either direction. A variable's
        // two original bound rows belong to the same parameter.
        Integer moved = null;
        for (int i = 0; i < saved.size(); i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            var old = saved.get(i).terms();
            var next = current.get(i).terms();
            if (!saved.get(i).upper().equals(current.get(i).upper())) {
                int id = old.size() == 1 ? old.keySet().iterator().next() : -1;
                if (moved != null && (id < 0 || id != moved)) return false;
                moved = id;
            }
            if (old == next) continue;
            if (old.size() != next.size()) return false;
            for (var term : old.entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (!term.getValue().equals(next.get(term.getKey()))) return false;
            }
        }
        return true;
    }

    private void warm(ExactLinearProgram.Basis ancestor, Match match) {
        if (ancestor.revised == null || ancestor.variables != n || ancestor.constraints.size() > m ||
                ancestor.revised.length != ancestor.constraints.size() || !Arrays.equals(objective, ancestor.objective)) return;
        if (ancestor.constraints.size() == m) {
            if (ancestor.constraints != rows && (match == null || match.ancestor != ancestor || match.rows != rows)) {
                long before = budget.threadTicks();
                try {
                    if (!sameMatrix(ancestor.constraints, rows, budget)) return;
                } finally {
                    work += charges.add(budget, before);
                }
            }
        } else for (int i = 0; i < ancestor.constraints.size(); i++) if (!rows.get(i).equals(ancestor.constraints.get(i))) return;
        int[] candidate = Arrays.copyOf(ancestor.revised, m);
        for (int r = ancestor.revised.length; r < m; r++) candidate[r] = n + r;
        for (int id : candidate) if (id < 0 || id >= n + m) return;
        pending = new FactorTrial(candidate, Purpose.WARM, ancestor.revised.length);
    }

    boolean reconstruct(int[] proposal) {
        if (result != null || pending != null || proposal == null || proposal.length != m ||
                !updates.isEmpty() || factor != null) return false;
        for (int id : proposal) if (id < 0 || id >= n + m) return false;
        pending = new FactorTrial(proposal.clone(), Purpose.PROPOSAL, 0);
        return true;
    }

    /** Fix primal violations while retaining dual feasibility. */
    private boolean dualStep() {
        if (dual == null) dual = dual();
        work += charges.addTicks(budget.operations(PlanningBudget.Operation.SCAN, 0, m));
        int leaving = -1;
        for (int r = 0; r < m; r++) if (values[r].signum() < 0 && (leaving < 0 || basic[r] < basic[leaving])) leaving = r;
        if (leaving < 0) {
            point = new ExactRational[n];
            Arrays.fill(point, ExactRational.ZERO);
            for (int r = 0; r < m; r++) if (basic[r] < n) point[basic[r]] = values[r];
            return finish(verifyOptimum() ? ExactLinearProgram.Result.OPTIMAL : ExactLinearProgram.Result.UNKNOWN);
        }
        ExactRational[] inverseRow = new ExactRational[m];
        Arrays.fill(inverseRow, ExactRational.ZERO);
        inverseRow[leaving] = ExactRational.ONE;
        transpose(inverseRow);
        int chosen = -1;
        ExactRational ratio = null;
        for (int column = 0; column < n + m; column++) {
            charge();
            if (occupied.get(column)) continue;
            ExactRational coefficient = dotColumn(column, inverseRow);
            if (coefficient.signum() >= 0) continue;
            // All reduced costs stay zero. Every eligible ratio ties, so
            // Bland's rule picks the first nonbasic column in index order.
            if (feasibility) { chosen = column; break; }
            ExactRational reduced = cost(column).subtract(dotColumn(column, dual));
            if (reduced.signum() > 0) return finish(ExactLinearProgram.Result.UNKNOWN);
            ExactRational next = reduced.divide(coefficient);
            if (chosen < 0 || next.compareTo(ratio) < 0) {
                chosen = column;
                ratio = next;
            }
        }
        if (chosen < 0) return certify("sparse_dual_reoptimization", inverseRow);
        ExactRational[] direction = column(chosen);
        solve(direction);
        pivot(leaving, chosen, direction, values[leaving].divide(direction[leaving]));
        if (!feasibility) dual = null;
        return false;
    }

    private boolean cleanup() {
        while (cleanup < m && basic[cleanup] < n + m) cleanup++;
        if (cleanup == m) {
            phase = 2;
            dual = null;
            return false;
        }
        for (int column = 0; column < n + m; column++) {
            charge();
            if (occupied.get(column)) continue;
            ExactRational[] direction = column(column);
            solve(direction);
            if (direction[cleanup].signum() != 0) {
                pivot(cleanup, column, direction, ExactRational.ZERO);
                cleanup++;
                return false;
            }
        }
        // Redundant equality: its artificial basic value stays exactly zero
        // for every original/slack column and cannot acquire positive flow.
        cleanup++;
        return false;
    }

    private ExactRational cost(int column) {
        if (phase == 0) return column >= n + m ? ExactRational.ONE.negate() : ExactRational.ZERO;
        return column < n ? ExactRational.of(objective[column]) : ExactRational.ZERO;
    }

    private ExactRational[] column(int id) {
        ExactRational[] value = new ExactRational[m];
        Arrays.fill(value, ExactRational.ZERO);
        if (id < n) columns.get(id).forEach((r, coefficient) -> value[r] = coefficient);
        else value[(id - n) % m] = id < n + m ? ExactRational.ONE : ExactRational.ONE.negate();
        return value;
    }

    private ExactRational dotColumn(int id, ExactRational[] value) {
        if (id >= n) return id < n + m ? value[id - n] : value[id - n - m].negate();
        ExactRational sum = ExactRational.ZERO;
        for (var entry : columns.get(id).entrySet()) {
            charge();
            sum = sum.add(entry.getValue().multiply(value[entry.getKey()]));
        }
        return sum;
    }

    private void solve(ExactRational[] value) {
        if (factor != null) factor.solve(value, this::charge);
        else for (int i = 0; i < m; i++) if (signs[i] < 0) value[i] = value[i].negate();
        for (Eta eta : updates) {
            charge();
            ExactRational pivot = value[eta.pivot].divide(eta.divisor);
            if (pivot.signum() != 0) for (int i = 0; i < eta.rows.length; i++) {
                charge();
                int row = eta.rows[i];
                if (row != eta.pivot) value[row] = value[row].subtract(eta.values[i].multiply(pivot));
            }
            value[eta.pivot] = pivot;
        }
    }

    private ExactRational[] dual() {
        ExactRational[] value = new ExactRational[m];
        if (feasibility) {
            Arrays.fill(value, ExactRational.ZERO);
            return value;
        }
        for (int i = 0; i < m; i++) value[i] = cost(basic[i]);
        transpose(value);
        return value;
    }

    private void transpose(ExactRational[] value) {
        for (int e = updates.size() - 1; e >= 0; e--) {
            Eta eta = updates.get(e);
            ExactRational pivot = value[eta.pivot];
            for (int i = 0; i < eta.rows.length; i++) {
                charge();
                int row = eta.rows[i];
                if (row != eta.pivot) pivot = pivot.subtract(eta.values[i].multiply(value[row]));
            }
            value[eta.pivot] = pivot.divide(eta.divisor);
        }
        if (factor != null) factor.transpose(value, this::charge);
        else for (int i = 0; i < m; i++) if (signs[i] < 0) value[i] = value[i].negate();
    }

    private enum Purpose { WARM, PROPOSAL, REFACTOR }
    private FactorTrial pending;
    private boolean rejected;

    boolean proposalRejected() { return rejected; }

    // A tentative factor owns its fill and substitution vector. Only a
    // complete solve can replace the live basis, prices and eta chain.
    private final class FactorTrial implements AutoCloseable {
        private final int[] ids;
        private final Purpose purpose;
        private final int inherited;
        private final List<Map<Integer, ExactRational>> basis = new ArrayList<>(m);
        private ExactSparseFactor candidate;
        private ExactSparseFactor.Application apply;
        private ExactRational[] primal;
        private int rhs;
        private boolean advanced;

        FactorTrial(int[] ids, Purpose purpose, int inherited) {
            this.ids = ids;
            this.purpose = purpose;
            this.inherited = inherited;
        }

        private boolean pay() {
            if (advanced && budget.yieldRequested()) return false;
            charge();
            return advanced = true;
        }

        private boolean serve() {
            if (advanced && budget.yieldRequested()) return false;
            budget.dispatch();
            return advanced = true;
        }

        boolean advance() {
            advanced = false;
            while (basis.size() < m) {
                if (!pay()) return false;
                int id = ids[basis.size()];
                basis.add(id < n ? columns.get(id) :
                        Map.of((id - n) % m, id < n + m ? ExactRational.ONE : ExactRational.ONE.negate()));
            }
            if (candidate == null) candidate = new ExactSparseFactor(basis, budget);
            if (!candidate.advance(this::pay)) return false;
            if (!candidate.ready()) return true;
            if (purpose == Purpose.REFACTOR) {
                updates.clear();
                budget.release(updateMemory);
                memory -= updateMemory;
                updateMemory = 0;
                nextRefactor = 64;
                refactorizations++;
            } else {
                if (primal == null) primal = new ExactRational[m];
                while (rhs < m) {
                    if (!pay()) return false;
                    primal[rhs] = ExactRational.of(rows.get(rhs).upper());
                    rhs++;
                }
                if (apply == null) apply = candidate.new Application(primal, false);
                if (!apply.advance(this::pay, this::serve)) return false;
                if (purpose == Purpose.PROPOSAL && Arrays.stream(primal).anyMatch(value -> value.signum() < 0))
                    return true;
                basic = ids;
                values = primal;
                occupied.clear();
                for (int id : basic) occupied.set(id);
                dual = null;
                hot = purpose == Purpose.WARM;
                phase = hot ? 4 : 2;
                if (hot) budget.note("count_sparse_reuse", "ancestor_rows=" + inherited + "; added_rows=" + (m - inherited));
                else budget.note("count_numeric_reconstruction", "exact_primal_basis; rational_optimization_continues");
            }
            if (factor != null) factor.close();
            factor = candidate;
            candidate = null;
            return true;
        }

        @Override public void close() {
            if (candidate != null) candidate.close();
        }
    }

    private boolean stepFactor() {
        try {
            if (!pending.advance()) return false;
        } catch (ExactRational.PrecisionLimit declined) {
            // A rejected update leaves the previous exact dictionary intact.
        }
        rejected = pending.purpose == Purpose.PROPOSAL && factor == null;
        pending.close();
        pending = null;
        return rejected && finish(ExactLinearProgram.Result.UNKNOWN);
    }

    private void pivot(int leaving, int entering, ExactRational[] direction, ExactRational distance) {
        int size = 0;
        for (var value : direction) if (value.signum() != 0) size++;
        long bytes = 256L + 768L * size;
        if (!budget.tryReserve(bytes)) throw new Stop();
        memory += bytes;
        updateMemory += bytes;
        int[] positions = new int[size];
        ExactRational[] coefficients = new ExactRational[size];
        for (int r = 0, at = 0; r < m; r++) {
            charge();
            if (direction[r].signum() != 0) {
                positions[at] = r;
                coefficients[at++] = direction[r];
            }
            values[r] = values[r].subtract(distance.multiply(direction[r]));
            if (phase != 4 && values[r].signum() < 0) throw new IllegalStateException("Negative revised basic value");
        }
        values[leaving] = distance;
        updates.add(new Eta(leaving, positions, coefficients, direction[leaving]));
        occupied.clear(basic[leaving]);
        occupied.set(entering);
        basic[leaving] = entering;
    }

    private boolean verifyOptimum() {
        if (Arrays.stream(point).anyMatch(value -> value.signum() < 0) || Arrays.stream(dual).anyMatch(value -> value.signum() < 0)) return false;
        ExactRational primal = ExactRational.ZERO, bound = ExactRational.ZERO;
        for (int r = 0; r < m; r++) {
            ExactRational sum = ExactRational.ZERO;
            for (var term : rows.get(r).terms().entrySet()) {
                charge();
                sum = sum.add(ExactRational.of(term.getValue()).multiply(point[term.getKey()]));
            }
            if (sum.compareTo(ExactRational.of(rows.get(r).upper())) > 0) return false;
            bound = bound.add(dual[r].multiply(ExactRational.of(rows.get(r).upper())));
        }
        for (int i = 0; i < n; i++) {
            charge();
            if (dotColumn(i, dual).compareTo(ExactRational.of(objective[i])) < 0) return false;
            primal = primal.add(point[i].multiply(ExactRational.of(objective[i])));
        }
        return primal.equals(bound);
    }

    private boolean certify(String scope, ExactRational[] weights) {
        var proof = CountProof.certificate(scope, n, rows, List.of(), weights, true);
        long before = budget.threadTicks();
        CountProof.Verdict verdict;
        try {
            verdict = CountProof.replay(proof, budget, CountProof::verify);
        } finally {
            work += charges.add(budget, before);
        }
        if (verdict != CountProof.Verdict.VERIFIED) return finish(ExactLinearProgram.Result.UNKNOWN);
        certificate = weights.clone();
        budget.exportProof(sink -> sink.add(proof));
        return finish(ExactLinearProgram.Result.INFEASIBLE);
    }

    private void charge() {
        budget.check();
        work++;
    }

    private boolean finish(ExactLinearProgram.Result outcome) {
        result = outcome;
        budget.note("count_sparse_lp", outcome + "; variables=" + n + "; rows=" + m + "; basis_updates=" + updates.size() + "; refactors=" + refactorizations + "; work=" + work + "; bytes=" + (memory + (factor == null ? 0 : factor.bytes())));
        return true;
    }

    ExactLinearProgram.Result result() {
        return result;
    }

    ExactRational[] point() {
        return result == ExactLinearProgram.Result.OPTIMAL ? point.clone() : null;
    }

    ExactRational[] certificate() {
        return result == ExactLinearProgram.Result.INFEASIBLE ? certificate.clone() : null;
    }

    ExactRational[] optimumDual() {
        return result == ExactLinearProgram.Result.OPTIMAL ? dual.clone() : null;
    }

    boolean hot() {
        return hot;
    }

    ExactLinearProgram.Basis snapshot() {
        if (result != ExactLinearProgram.Result.OPTIMAL || Arrays.stream(basic).anyMatch(id -> id >= n + m)) return null;
        long bytes = 256L + 64L * n + 32L * m;
        if (!budget.tryReserve(bytes)) return null;
        return new ExactLinearProgram.Basis(n, List.copyOf(rows), objective, basic, budget, bytes);
    }

    @Override
    public void close() {
        if (pending != null) pending.close();
        pending = null;
        if (factor != null) factor.close();
        factor = null;
        budget.release(memory);
        memory = 0;
    }
}
