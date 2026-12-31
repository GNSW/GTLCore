// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

/**
 * Bounded two-phase rational simplex for sparse Ax <= b, x >= 0. Bland's
 * ordering avoids cycling; each continuation updates at most 256 tableau cells.
 * Both primal points and negative Farkas certificates are independently checked.
 */
final class ExactLinearProgram implements AutoCloseable {

    enum Result {
        OPTIMAL,
        INFEASIBLE,
        UNBOUNDED,
        UNKNOWN
    }

    /** Exact key for a borrowed, unmodified sparse vector. Map.hashCode sums
     * column ^ value, so adjacent +1/-1 network rows can all share the same
     * bucket. Mix each pair before summing to preserve order independence.
     * Equality still compares every coefficient, including on collisions. */
    record RowKey(Map<Integer, BigInteger> terms) {
        @Override public int hashCode() { return rowHash(terms); }

        private static int rowHash(Map<Integer, BigInteger> terms) {
            return terms instanceof Coefficients values ? values.rowHash() : mix(terms);
        }

        private static int mix(Map<Integer, BigInteger> terms) {
            int hash = 0;
            for (var term : terms.entrySet()) {
                int pair = term.getKey() * 0x9e3779b9 + term.getValue().hashCode();
                pair = (pair ^ pair >>> 16) * 0x85ebca6b;
                hash += pair ^ pair >>> 13;
            }
            return hash;
        }
    }

    record Constraint(Map<Integer, BigInteger> terms, BigInteger upper) {

        RowKey key() { return new RowKey(terms); }
        @Override public int hashCode() { return 31 * RowKey.rowHash(terms) + Objects.hashCode(upper); }


        Constraint {
            // Propagation and bounded candidate search must not depend on the
            // per-JVM iteration salt of Map.copyOf. Keep coordinate order stable
            // across launches, while retaining immutable constant-time lookup.
            if (terms instanceof Coefficients) {
                // This private representation has already copied, ordered and
                // frozen its keys and values. RHS overlays can borrow it.
            } else if (terms.size() < 2) terms = Map.copyOf(terms);
            else {
                int[] keys = new int[terms.size()];
                int count = 0;
                boolean ascending = true;
                for (int key : terms.keySet()) {
                    if (count > 0 && keys[count - 1] > key) ascending = false;
                    keys[count++] = key;
                }
                Map<Integer, BigInteger> ordered = new LinkedHashMap<>();
                if (ascending) {
                    for (var entry : terms.entrySet())
                        ordered.put(entry.getKey(), Objects.requireNonNull(entry.getValue()));
                } else {
                    Arrays.sort(keys);
                    for (int key : keys) ordered.put(key, Objects.requireNonNull(terms.get(key)));
                }
                terms = new Coefficients(ordered);
            }
        }

        boolean hasZeroCoefficient() {
            return terms instanceof Coefficients values ? values.hasZero() : terms.containsValue(BigInteger.ZERO);
        }

        BigInteger coefficientGcd() {
            return terms instanceof Coefficients values ? values.gcd() : gcd(terms);
        }

        private static BigInteger gcd(Map<Integer, BigInteger> terms) {
            var result = BigInteger.ZERO;
            for (var value : terms.values()) {
                result = result.gcd(value);
                if (result.equals(BigInteger.ONE)) break;
            }
            return result;
        }
    }

    /** A sparse row with a single ownership transfer; ordered rows need no second copy. */
    static final class RowBuilder {
        private Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        private int previous = -1;
        private boolean ordered = true;

        void add(int column, BigInteger coefficient) {
            if (terms == null) throw new IllegalStateException("Row already frozen");
            if (column < 0) throw new IllegalArgumentException("Negative row coordinate");
            terms.put(column, Objects.requireNonNull(coefficient));
            ordered &= column > previous;
            previous = column;
        }

        Constraint build(BigInteger upper) {
            if (terms == null) throw new IllegalStateException("Row already frozen");
            // The map never escapes this builder before freezing. The same
            // immutable representation supports cached coefficient analysis.
            var owned = terms;
            terms = null;
            return new Constraint(owned.size() < 2 || !ordered ? owned : new Coefficients(owned), upper);
        }
    }

    /** Only the enclosing row factories can construct this immutable coefficient value. */
    private static final class Coefficients extends AbstractMap<Integer, BigInteger> {
        private final Map<Integer, BigInteger> values;
        private volatile byte zeros; // 0 unknown, 1 absent, 2 present
        private volatile BigInteger gcd;
        private int hash, vectorHash;
        private volatile boolean hashed, vectorHashed;

        int rowHash() {
            if (!vectorHashed) { vectorHash = RowKey.mix(values); vectorHashed = true; }
            return vectorHash;
        }

        Coefficients(Map<Integer, BigInteger> owned) {
            values = Collections.unmodifiableMap(owned);
        }

        // Compiler-owned rows and request RHS overlays share this immutable
        // analysis. It contains no stock, domains, learned bounds or row proofs.
        // Concurrent first readers may calculate twice, then publish the same value.
        BigInteger gcd() {
            var result = gcd;
            if (result == null) gcd = result = Constraint.gcd(values);
            return result;
        }

        boolean hasZero() {
            byte result = zeros;
            if (result == 0) zeros = result = (byte) (values.containsValue(BigInteger.ZERO) ? 2 : 1);
            return result == 2;
        }

        @Override public Set<Entry<Integer, BigInteger>> entrySet() { return values.entrySet(); }
        @Override public Set<Integer> keySet() { return values.keySet(); }
        @Override public Collection<BigInteger> values() { return values.values(); }
        @Override public void forEach(BiConsumer<? super Integer, ? super BigInteger> action) { values.forEach(action); }
        @Override public BigInteger get(Object key) { return values.get(key); }
        @Override public boolean containsKey(Object key) { return values.containsKey(key); }
        @Override public int size() { return values.size(); }
        @Override public int hashCode() {
            if (!hashed) { hash = values.hashCode(); hashed = true; }
            return hash;
        }
    }

    private final List<Constraint> constraints;
    private final List<Constraint> inputRows;
    private final BigInteger[] objective;
    private final PlanningBudget budget;
    private final int rows, variables;
    private ExactRational[][] table;
    private int[] basic, nonbasic;
    private int phase, pivotRow = -1, pivotColumn;
    private long entries, cell;
    private ExactRational divisor;
    private ExactRational.ProductQuotient rowFactor;
    private int factorRow = -1;
    private long factorMemory;
    private boolean factorAttempted;
    private long memory;
    private Result result;
    private ExactRational[] point, certificate;
    private ExactRational[] optimumDual;
    private final boolean keepBasis;
    private boolean feasibilityOnly;
    private boolean hot;
    private Basis savedBasis;
    private ExactRevisedProgram sparse;
    private ExactColumnProgram priced;
    private final boolean allowPricing;
    private boolean pricingTried;
    private boolean numericalTried, coldProposal;
    private CountNumericRelaxation.Projection proposal;
    private CountSparseRelaxation probe;
    private CountSparseRelaxation.Snapshot savedHint;
    private CountNumericRelaxation.Result hint;
    private boolean reconstructed;
    private ExactBasisCheck exact;

    /** Numerical discovery and exact replay have separate retained cursors.
     * Bound rows cost work to replay but do not couple variables. Estimate
     * the alternative using the dimensions of the coupled tableau only. */
    static ExactLinearProgram probe(List<Constraint> rows, BigInteger[] cost, PlanningBudget budget,
                                    CountSparseRelaxation.Snapshot ancestor) {
        int n = cost.length, m = rows.size();
        if (n == 0 || m == 0 || (long) n + m >= Integer.MAX_VALUE) return null;
        long entries = 0;
        int coupled = 0;
        for (var row : rows) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int degree = row.terms().size();
            if (degree > 1) coupled++;
            entries += degree;
            if (row.upper() == null) return null;
        }
        if (!numericalCandidate(n, m, entries, coupled)) return null;
        long bytes = 2048L + 768L * ((long) n + m);
        long available = budget.availableBytes() - bytes;
        if (ancestor != null && !ancestor.fitsProjection(n, m, entries, available, budget)) ancestor = null;
        if (ancestor == null && !CountSparseRelaxation.canStart(n, m, entries, available)) return null;
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new ExactLinearProgram(rows, cost, budget, bytes, ancestor);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private ExactLinearProgram(List<Constraint> rows, BigInteger[] cost, PlanningBudget budget,
                               long bytes, CountSparseRelaxation.Snapshot ancestor) {
        this.budget = budget;
        this.constraints = rows;
        this.objective = cost;
        this.variables = cost.length;
        this.rows = rows.size();
        this.memory = bytes;
        inputRows = null;
        keepBasis = allowPricing = false;
        probe = new CountSparseRelaxation(ancestor, true);
    }

    private boolean probeStep() {
        try {
            if (hint == null) {
                hint = probe.solve(variables, constraints, objective, budget);
                if (probe.pending() || hint != null) return false;
                result = Result.UNKNOWN;
                return true;
            }
            if (exact == null) {
                exact = reconstructed ? ExactBasisCheck.checking(variables, constraints, objective,
                        probe.basic(), probe.leaving(), budget)
                        : ExactBasisCheck.replaying(constraints, objective, hint, budget);
            }
            var replay = exact == null ? ExactBasisCheck.UNKNOWN : exact.advance();
            if (replay == null) return false;
            exact = null;
            if (!reconstructed) {
                reconstructed = true;
                if (replay.status() == Result.UNKNOWN) return false;
            }
            point = replay.point();
            result = replay.status();
            if (result == Result.INFEASIBLE) {
                certificate = replay.dual();
                budget.exportProof(sink -> sink.addCertificate("sparse_basis_check", variables,
                        constraints, List.of(), certificate, true));
            } else if (result == Result.OPTIMAL) {
                optimumDual = replay.dual();
                // A fractional optimum can be tightened or split. The
                // numerical history is never an exact tableau for cuts.
                if (Arrays.stream(point).anyMatch(x -> !x.integral()))
                    PlanRetention.optional(budget, "lp_hint", () -> savedHint = probe.snapshot());
            }
            return true;
        } finally {
            if (result != null) {
                probe.close();
                hint = null;
            }
        }
    }

    boolean probing() { return probe != null; }

    CountSparseRelaxation.Snapshot takeHint() {
        var result = savedHint;
        savedHint = null;
        return result;
    }

    /** Completed tableau owned by a reference-counted immutable ancestor. */
    static final class Basis implements AutoCloseable {

        final List<Constraint> constraints;
        final BigInteger[] objective;
        final ExactRational[][] table;
        final int[] basic, nonbasic;
        final int[] revised;
        final int variables;
        private final PlanningBudget budget;
        private final long memory;
        private final AtomicInteger owners = new AtomicInteger(1);

        Basis(ExactLinearProgram source) {
            constraints = source.constraints;
            objective = source.objective;
            table = source.table;
            basic = source.basic;
            nonbasic = source.nonbasic;
            revised = null;
            variables = source.variables;
            budget = source.budget;
            memory = source.memory;
        }

        Basis(int variables, List<Constraint> constraints, BigInteger[] objective, int[] revised, PlanningBudget budget, long memory) {
            this.variables = variables;
            this.constraints = constraints;
            this.objective = objective.clone();
            this.revised = revised.clone();
            table = null;
            basic = nonbasic = null;
            this.budget = budget;
            this.memory = memory;
        }

        Basis retain() {
            owners.incrementAndGet();
            return this;
        }

        @Override
        public void close() {
            if (owners.decrementAndGet() == 0) budget.release(memory);
        }
    }

    ExactLinearProgram(int variables, List<Constraint> constraints, BigInteger[] objective, PlanningBudget budget) {
        this(variables, constraints, objective, budget, null, false);
    }

    ExactLinearProgram(int variables, List<Constraint> constraints, BigInteger[] objective, PlanningBudget budget, Basis ancestor, boolean keepBasis) {
        this(variables, constraints, objective, budget, ancestor, keepBasis, true);
    }

    ExactLinearProgram(int variables, List<Constraint> constraints, BigInteger[] objective, PlanningBudget budget, Basis ancestor, boolean keepBasis, boolean allowPricing) {
        this.allowPricing = allowPricing;
        this.variables = variables;
        this.budget = budget;
        this.keepBasis = keepBasis;
        this.objective = objective.clone();
        if (ancestor != null && (ancestor.variables != variables || !Arrays.equals(ancestor.objective, objective))) ancestor = null;
        // Only a revised index vector can survive a change to the RHS.
        // Keep the current b, including a loosening in a sibling.
        var match = ExactRevisedProgram.match(ancestor, constraints, budget);
        Matrix model = null;
        if (match != null) {
            model = matrix(match.rows, budget, false);
            budget.note("count_revised_matrix", "reuse_indices_only; rows=" + model.rows.size());
        } else if (ancestor != null) {
            model = extension(ancestor, constraints, budget);
            if (model == null) ancestor = null;
        }
        if (model == null) model = matrix(constraints, budget, true);
        this.constraints = List.copyOf(model.rows);
        rows = this.constraints.size();
        entries = model.entries;
        inputRows = this.constraints.equals(constraints) ? null : List.copyOf(constraints);
        long revised = ExactRevisedProgram.workspace(variables, rows, entries);
        if (ancestor == null && revised <= budget.availableBytes() &&
                numericalCandidate(variables, rows, entries, model.coupled) &&
                !CountSparseRelaxation.economical(variables, rows, entries) &&
                CountNumericRelaxation.workspaceBytes(variables, rows) <= budget.availableBytes()) {
            propose(true);
            return;
        }
        startTable(ancestor, match);
    }

    private static boolean numericalCandidate(int n, int m, long entries, int coupled) {
        if (coupled == 0 || n <= 0 || entries >= Integer.MAX_VALUE) return false;
        long replay = 2L * n + m + entries;
        return replay + CountSparseRelaxation.setupWork(n, m, entries) < (coupled + 2L) * (n + 2L);
    }

    private static Matrix extension(Basis ancestor, List<Constraint> rows, PlanningBudget budget) {
        long count = rows.size() + (long) ancestor.constraints.size();
        long scratch = 256L + 192L * count;
        if (count > Integer.MAX_VALUE - 8L || !budget.tryReserveSpare(scratch)) return null;
        try {
            if (!retainsConstraints(rows, ancestor.constraints, budget)) return null;
            var union = new ArrayList<>(ancestor.constraints);
            var known = new HashSet<>(ancestor.constraints);
            for (var row : rows) {
                budget.wordOperations(0, row.terms().size());
                if (known.add(row)) union.add(row);
            }
            var model = matrix(union, budget, false);
            long bytes = ancestor.revised == null ? denseBytes(ancestor.variables, model.rows.size()) :
                    ExactRevisedProgram.workspace(ancestor.variables, model.rows.size(), model.entries);
            return bytes != Long.MAX_VALUE && bytes - scratch <= budget.availableBytes() ? model : null;
        } finally {
            budget.release(scratch);
        }
    }

    private void propose(boolean cold) {
        numericalTried = true;
        coldProposal = cold;
        proposal = new CountNumericRelaxation.Projection(budget, false);
    }

    private boolean proposeStep() {
        var hint = proposal.solveDense(constraints, objective);
        if (proposal.pending()) return false;
        int[] basis = hint == null || hint.phaseOneInfeasible() ? null : proposal.basis();
        proposal.close();
        proposal = null;
        budget.note("count_numeric_proposal", "basis=" + (basis != null) + "; exact_reconstruction_required");
        if (basis != null) {
            sparse = new ExactRevisedProgram(variables, constraints, objective, budget, null, null, entries);
            if (sparse.reconstruct(basis)) return false;
            sparse.close();
            sparse = null;
        }
        if (!coldProposal) return finish(Result.UNKNOWN);
        startTable(null, null);
        return result != null;
    }

    static long denseBytes(int variables, int rows) {
        // Basis and nonbasis identifiers share one signed int namespace.
        if (variables < 0 || rows < 0 || (long) variables + rows + 2 > Integer.MAX_VALUE - 8L)
            return Long.MAX_VALUE;
        long cells = (variables + 2L) * (rows + 2L);
        long index = 64L * (variables + rows + 2L);
        return cells > (Long.MAX_VALUE - index) / 768L ? Long.MAX_VALUE : cells * 768L + index;
    }

    private boolean startRevised(Basis ancestor, ExactRevisedProgram.Match match) {
        sparse = new ExactRevisedProgram(variables, constraints, objective, budget, ancestor, match, entries);
        if (sparse.result() == null) return true;
        sparse.close();
        sparse = null;
        return false;
    }

    private void startTable(Basis ancestor, ExactRevisedProgram.Match match) {
        long bytes = denseBytes(variables, rows);
        long revised = ExactRevisedProgram.workspace(variables, rows, entries);
        boolean sparseFirst = ancestor != null ? ancestor.revised != null :
                revised < bytes && CountSparseRelaxation.economical(variables, rows, entries);
        if (sparseFirst) {
            if (startRevised(ancestor, match)) return;
            ancestor = null;
        }
        if (bytes == Long.MAX_VALUE || !budget.tryReserve(bytes)) {
            if (!sparseFirst && revised != Long.MAX_VALUE && startRevised(null, null)) return;
            if (!startPricing()) result = Result.UNKNOWN;
            budget.note("count_lp_admission", "dense_bytes=" + bytes + "; revised_bytes=" + revised + "; pricing=" + (priced != null));
            return;
        }
        memory = bytes;
        try {
            table = new ExactRational[rows + 2][variables + 2];
            for (ExactRational[] row : table) {
                budget.wordOperations(0, row.length);
                Arrays.fill(row, ExactRational.ZERO);
            }
            basic = new int[rows];
            nonbasic = new int[variables + 1];
            if (ancestor != null) {
                warm(ancestor);
                return;
            }
            for (int i = 0; i < rows; i++) {
                basic[i] = variables + i;
                for (var term : this.constraints.get(i).terms().entrySet()) {
                    budget.check();
                    table[i][term.getKey()] = ExactRational.of(term.getValue());
                }
                table[i][variables] = ExactRational.ONE.negate();
                table[i][variables + 1] = ExactRational.of(this.constraints.get(i).upper());
            }
            feasibilityOnly = !keepBasis;
            for (int j = 0; j < variables; j++) {
                feasibilityOnly &= objective[j].signum() == 0;
                nonbasic[j] = j;
                table[rows][j] = ExactRational.of(objective[j]).negate();
            }
            nonbasic[variables] = -1;
            table[rows + 1][variables] = ExactRational.ONE;
        } catch (ExactRational.PrecisionLimit limit) {
            finish(Result.UNKNOWN);
        } catch (RuntimeException | Error failure) {
            // Cancellation/limits can interrupt construction before the caller
            // owns this workspace. Release it here, just as after a work slice.
            close();
            throw failure;
        }
    }

    record Matrix(List<Constraint> rows, long entries, int coupled) {}

    // One scan prices all representations. A cold start may fold repeated
    // propagation rows. Keep the caller's order for restoring dual weights.
    static Matrix matrix(List<Constraint> rows, PlanningBudget budget, boolean distinct) {
        long bytes = 128L + 96L * rows.size();
        boolean index = distinct && rows.size() > 1 && budget.tryReserveSpare(bytes);
        try {
            Set<Constraint> unique = index ? new LinkedHashSet<>() : null;
            long terms = 0;
            int coupled = 0;
            for (var row : rows) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int degree = row.terms().size();
                if (unique != null) {
                    budget.wordOperations(0, degree);
                    if (!unique.add(row)) continue;
                }
                if (degree > 1) coupled++;
                terms += degree;
            }
            return new Matrix(unique == null || unique.size() == rows.size() ? rows : List.copyOf(unique), terms, coupled);
        } finally {
            if (index) budget.release(bytes);
        }
    }

    private static boolean retainsConstraints(List<Constraint> rows, List<Constraint> ancestor, PlanningBudget budget) {
        Map<RowKey, BigInteger> limits = new HashMap<>();
        for (var row : rows) {
            budget.check();
            limits.merge(row.key(), row.upper(), BigInteger::min);
        }
        for (var row : ancestor) {
            budget.check();
            if (row.terms().isEmpty() && row.upper().signum() >= 0) continue;
            BigInteger limit = limits.get(row.key());
            if (limit == null || limit.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }

    private void warm(Basis ancestor) {
        int oldRows = ancestor.constraints.size();
        System.arraycopy(ancestor.nonbasic, 0, nonbasic, 0, nonbasic.length);
        System.arraycopy(ancestor.basic, 0, basic, 0, ancestor.basic.length);
        for (int i = 0; i < oldRows; i++) {
            charge();
            System.arraycopy(ancestor.table[i], 0, table[i], 0, variables + 2);
        }
        System.arraycopy(ancestor.table[oldRows], 0, table[rows], 0, variables + 2);
        int[] basicRow = new int[variables], nonbasicColumn = new int[variables];
        Arrays.fill(basicRow, -1);
        Arrays.fill(nonbasicColumn, -1);
        for (int i = 0; i < oldRows; i++) if (basic[i] >= 0 && basic[i] < variables) basicRow[basic[i]] = i;
        for (int j = 0; j <= variables; j++) if (nonbasic[j] >= 0 && nonbasic[j] < variables) nonbasicColumn[nonbasic[j]] = j;
        for (int i = oldRows; i < rows; i++) {
            basic[i] = variables + i;
            table[i][variables + 1] = ExactRational.of(constraints.get(i).upper());
            for (var term : constraints.get(i).terms().entrySet()) {
                ExactRational value = ExactRational.of(term.getValue());
                int r = basicRow[term.getKey()];
                if (r >= 0) for (int j = 0; j < variables + 2; j++) {
                    charge();
                    table[i][j] = table[i][j].subtract(value.multiply(table[r][j]));
                }
                else table[i][nonbasicColumn[term.getKey()]] = table[i][nonbasicColumn[term.getKey()]].add(value);
            }
        }
        hot = true;
        phase = 4;
        budget.note("count_lp_reuse", "ancestor_rows=" + oldRows + "; added_rows=" + (rows - oldRows));
    }

    boolean step() {
        if (result != null) { budget.checkCancellation(); return true; }
        if (probe != null) return probeStep();
        if (proposal != null) return proposeStep();
        if (sparse == null) budget.check();
        if (priced != null) {
            if (!priced.step()) return false;
            result = priced.result();
            point = priced.point();
            certificate = priced.certificate();
            optimumDual = priced.dual();
            priced.close();
            priced = null;
            return true;
        }
        if (sparse != null) {
            if (!sparse.step()) return false;
            if (sparse.proposalRejected()) {
                sparse.close();
                sparse = null;
                if (!coldProposal) return finish(Result.UNKNOWN);
                startTable(null, null);
                return result != null;
            }
            result = sparse.result();
            point = sparse.point();
            certificate = sparse.certificate();
            optimumDual = sparse.optimumDual();
            if (keepBasis && result == Result.OPTIMAL)
                PlanRetention.optional(budget, "lp_basis", () -> savedBasis = sparse.snapshot());
            hot = sparse.hot();
            sparse.close();
            sparse = null;
            if (result == Result.UNKNOWN && startPricing()) return false;
            return true;
        }
        try {
            if (pivotRow >= 0) {
                updatePivot();
                // Zero phase-I residual gives a candidate *now*, before
                // a handoff or a degenerate cleanup pivot.
                if (pivotRow < 0 && feasibilityOnly && phase == 1 &&
                        table[rows + 1][variables + 1].signum() == 0) return certifyFeasibility();
                return false;
            }
            if (phase == 4) return dualStep();
            if (phase == 0) {
                int worst = -1;
                for (int i = 0; i < rows; i++) if (worst < 0 || table[i][variables + 1].compareTo(table[worst][variables + 1]) < 0) worst = i;
                phase = 1;
                if (worst >= 0 && table[worst][variables + 1].signum() < 0) pivot(worst, variables);
                else if (feasibilityOnly) return certifyFeasibility();
                else phase = 3;
                return false;
            }
            if (phase == 2) {
                for (int i = 0; i < rows; i++) if (basic[i] == -1) {
                    int entering = -1;
                    for (int j = 0; j <= variables; j++) if (nonbasic[j] != -1 && table[i][j].signum() != 0 &&
                            (entering < 0 || nonbasic[j] < nonbasic[entering]))
                        entering = j;
                    if (entering >= 0) {
                        pivot(i, entering);
                        return false;
                    }
                }
                phase = 3;
                return false;
            }
            int objectiveRow = phase == 1 ? rows + 1 : rows;
            int entering = -1;
            for (int j = 0; j <= variables; j++) {
                charge();
                if (nonbasic[j] != -1 && table[objectiveRow][j].signum() < 0 &&
                        (entering < 0 || nonbasic[j] < nonbasic[entering]))
                    entering = j;
            }
            if (entering < 0) {
                if (phase == 1) {
                    if (table[rows + 1][variables + 1].signum() < 0) {
                        certificate = dual(rows + 1);
                        return finish(validCertificate() ? Result.INFEASIBLE : Result.UNKNOWN);
                    }
                    phase = 2;
                    return false;
                }
                point = primal();
                return finish(validPoint() && validOptimum() ? Result.OPTIMAL : Result.UNKNOWN);
            }
            int leaving = -1;
            ExactRational ratio = null;
            for (int i = 0; i < rows; i++) {
                charge();
                if (table[i][entering].signum() <= 0) continue;
                ExactRational next = table[i][variables + 1].divide(table[i][entering]);
                if (leaving < 0 || next.compareTo(ratio) < 0 || next.compareTo(ratio) == 0 && basic[i] < basic[leaving]) {
                    leaving = i;
                    ratio = next;
                }
            }
            if (leaving < 0) return finish(phase == 1 ? Result.UNKNOWN : Result.UNBOUNDED);
            pivot(leaving, entering);
            return false;
        } catch (ExactRational.PrecisionLimit limit) {
            return finish(Result.UNKNOWN);
        }
    }

    // A feasible point for a zero objective attains the exact bound
    // certified by zero dual weights. No artificial column is exported.
    private boolean certifyFeasibility() {
        point = primal();
        if (!validPoint()) {
            point = null;
            return finish(Result.UNKNOWN);
        }
        optimumDual = new ExactRational[rows];
        Arrays.fill(optimumDual, ExactRational.ZERO);
        return finish(Result.OPTIMAL);
    }

    private boolean dualStep() {
        int leaving = -1;
        for (int i = 0; i < rows; i++) {
            charge();
            if (table[i][variables + 1].signum() < 0 && (leaving < 0 || basic[i] < basic[leaving])) leaving = i;
        }
        if (leaving < 0) {
            point = primal();
            return finish(validPoint() && validOptimum() ? Result.OPTIMAL : Result.UNKNOWN);
        }
        int entering = -1;
        ExactRational ratio = null;
        for (int j = 0; j <= variables; j++) {
            charge();
            if (nonbasic[j] == -1 || table[leaving][j].signum() >= 0) continue;
            ExactRational next = table[rows][j].divide(table[leaving][j].negate());
            if (entering < 0 || next.compareTo(ratio) < 0 || next.compareTo(ratio) == 0 && nonbasic[j] < nonbasic[entering]) {
                entering = j;
                ratio = next;
            }
        }
        if (entering < 0) {
            certificate = dual(leaving);
            if (basic[leaving] >= variables) certificate[basic[leaving] - variables] = ExactRational.ONE;
            return finish(validCertificate() ? Result.INFEASIBLE : Result.UNKNOWN);
        }
        pivot(leaving, entering);
        return false;
    }

    private void pivot(int row, int column) {
        pivotRow = row;
        pivotColumn = column;
        divisor = table[row][column];
        cell = 0;
        rowFactor = null;
        factorRow = -1;
    }

    private void updatePivot() {
        if (!factorAttempted) {
            factorAttempted = true;
            // One reduced 2048-bit fraction, retained only by this tableau.
            // Declining optional scratch must not change LP admission.
            if (budget.tryReserve(768)) factorMemory = 768;
        }
        int columns = variables + 2;
        long end = (rows + 2L) * columns;
        long until = Math.min(end, cell + 256);
        budget.wordOperations(0, (int) (until - cell));
        for (; cell < until; cell++) {
            int i = (int) (cell / columns), j = (int) (cell % columns);
            if (i == pivotRow || j == pivotColumn || table[i][pivotColumn].signum() == 0 || table[pivotRow][j].signum() == 0) continue;
            chargePivot(table[i][j], table[pivotRow][j], table[i][pivotColumn], divisor);
            if (factorMemory != 0 && factorRow != i) {
                factorRow = i;
                rowFactor = new ExactRational.ProductQuotient(table[i][pivotColumn], divisor);
            }
            // The factor is unchanged across this row, including 256-cell
            // handoffs. Reordering must not bypass the old product's precision
            // limit or reject a factor that only fits after multiplication.
            ExactRational change = rowFactor != null ? rowFactor.apply(table[pivotRow][j]) :
                    table[pivotRow][j].multiply(table[i][pivotColumn]).divide(divisor);
            table[i][j] = table[i][j].subtract(change);
        }
        if (cell < end) return;
        // The column entries are about to be replaced; do not retain an old
        // multiplier alongside the next pivot's optional fraction.
        rowFactor = null;
        factorRow = -1;
        for (int j = 0; j < columns; j++) if (j != pivotColumn) {
            charge();
            table[pivotRow][j] = table[pivotRow][j].divide(divisor);
        }
        for (int i = 0; i < rows + 2; i++) if (i != pivotRow) {
            charge();
            table[i][pivotColumn] = table[i][pivotColumn].divide(divisor).negate();
        }
        table[pivotRow][pivotColumn] = ExactRational.ONE.divide(divisor);
        int previous = basic[pivotRow];
        basic[pivotRow] = nonbasic[pivotColumn];
        nonbasic[pivotColumn] = previous;
        pivotRow = -1;
    }

    private ExactRational[] primal() {
        ExactRational[] values = new ExactRational[variables];
        Arrays.fill(values, ExactRational.ZERO);
        for (int i = 0; i < rows; i++) if (basic[i] >= 0 && basic[i] < variables) values[basic[i]] = table[i][variables + 1];
        return values;
    }

    private ExactRational[] dual(int row) {
        ExactRational[] weights = new ExactRational[rows];
        Arrays.fill(weights, ExactRational.ZERO);
        for (int j = 0; j <= variables; j++) if (nonbasic[j] >= variables) weights[nonbasic[j] - variables] = table[row][j];
        return weights;
    }

    private boolean validPoint() {
        for (ExactRational value : point) if (value.signum() < 0) return false;
        for (Constraint constraint : constraints) {
            ExactRational value = ExactRational.ZERO;
            for (var term : constraint.terms().entrySet()) {
                charge();
                value = value.add(point[term.getKey()].multiply(ExactRational.of(term.getValue())));
            }
            if (value.compareTo(ExactRational.of(constraint.upper())) > 0) return false;
        }
        return true;
    }

    private boolean startPricing() {
        // Restricted masters cannot start another generator. No column
        // can improve an empty catalog.
        if (!allowPricing || pricingTried || variables == 0) return false;
        pricingTried = true;
        releaseTable();
        point = certificate = optimumDual = null;
        result = null;
        priced = new ExactColumnProgram(constraints, objective, entries, budget);
        return true;
    }

    private boolean validCertificate() {
        ExactRational[] columns = new ExactRational[variables];
        Arrays.fill(columns, ExactRational.ZERO);
        ExactRational upper = ExactRational.ZERO;
        for (int i = 0; i < rows; i++) {
            if (certificate[i].signum() < 0) return false;
            upper = upper.add(certificate[i].multiply(ExactRational.of(constraints.get(i).upper())));
            for (var term : constraints.get(i).terms().entrySet()) {
                charge();
                columns[term.getKey()] = columns[term.getKey()].add(certificate[i].multiply(ExactRational.of(term.getValue())));
            }
        }
        return upper.signum() < 0 && Arrays.stream(columns).allMatch(value -> value.signum() >= 0);
    }

    private boolean validOptimum() {
        ExactRational[] weights = dual(rows), columns = new ExactRational[variables];
        Arrays.fill(columns, ExactRational.ZERO);
        ExactRational upper = ExactRational.ZERO, attained = ExactRational.ZERO;
        for (int i = 0; i < rows; i++) {
            if (weights[i].signum() < 0) return false;
            upper = upper.add(weights[i].multiply(ExactRational.of(constraints.get(i).upper())));
            for (var term : constraints.get(i).terms().entrySet()) {
                charge();
                columns[term.getKey()] = columns[term.getKey()].add(weights[i].multiply(ExactRational.of(term.getValue())));
            }
        }
        for (int j = 0; j < variables; j++) {
            if (columns[j].compareTo(ExactRational.of(objective[j])) < 0) return false;
            attained = attained.add(point[j].multiply(ExactRational.of(objective[j])));
        }
        if (!upper.equals(attained)) return false;
        optimumDual = weights;
        return true;
    }

    private void charge() {
        budget.check();
    }

    private void chargePivot(ExactRational a, ExactRational b, ExactRational c, ExactRational d) {
        int bits = Math.max(Math.max(bits(a), bits(b)), Math.max(bits(c), bits(d)));
        budget.operation(PlanningBudget.Operation.RATIONAL, bits);
    }

    private static int bits(ExactRational value) {
        return Math.max(value.numerator().bitLength(), value.denominator().bitLength());
    }

    private boolean finish(Result value) {
        if (value == Result.UNKNOWN && !numericalTried && variables > 0 && table != null &&
                ExactRevisedProgram.workspace(variables, rows, entries) - memory <= budget.availableBytes()) {
            releaseTable();
            propose(false);
            return false;
        }
        if (value == Result.UNKNOWN && startPricing()) return false;
        if (value == Result.INFEASIBLE && certificate != null)
            budget.exportProof(sink -> sink.addCertificate("rational_relaxation", variables, constraints, List.of(), certificate, true));
        result = value;
        if (keepBasis && value == Result.OPTIMAL && Arrays.stream(basic).noneMatch(id -> id == -1)) {
            releaseFactor();
            savedBasis = new Basis(this);
            table = null;
            memory = 0;
        } else releaseTable();
        return true;
    }

    Basis takeBasis() {
        Basis result = savedBasis;
        savedBasis = null;
        return result;
    }

    boolean hot() {
        return hot;
    }

    Result result() {
        return result;
    }

    // An exact primal point already satisfies the submitted rows. Read
    // its integer coordinates before yielding or starting optional scoring.
    // The caller still owns lifting, scheduling and physical validation.
    static BigInteger[] integralPoint(ExactRational[] point) {
        for (var value : point) if (!value.integral()) return null;
        BigInteger[] integral = new BigInteger[point.length];
        for (int i = 0; i < integral.length; i++) integral[i] = point[i].numerator();
        return integral;
    }

    ExactRational[] point() {
        return point == null ? null : point.clone();
    }

    ExactRational[] certificate() {
        return inputWeights(certificate);
    }

    ExactRational[] optimumDual() {
        return inputWeights(optimumDual);
    }

    private ExactRational[] inputWeights(ExactRational[] weights) {
        if (weights == null) return null;
        if (inputRows == null) return weights.clone();
        long bytes = 128L + 96L * inputRows.size();
        budget.reserve(bytes);
        try {
            Map<Constraint, Integer> positions = new HashMap<>();
            for (int i = 0; i < inputRows.size(); i++) {
                budget.check();
                positions.putIfAbsent(inputRows.get(i), i);
            }
            ExactRational[] restored = new ExactRational[inputRows.size()];
            Arrays.fill(restored, ExactRational.ZERO);
            for (int i = 0; i < weights.length; i++) {
                budget.check();
                if (weights[i].signum() == 0) continue;
                Integer position = positions.get(constraints.get(i));
                // A hot ancestor can retain a weaker row absent from the new
                // input. Its internal proof remains valid, but does not expose
                // positional multipliers for a different caller row list.
                if (position == null) return null;
                restored[position] = restored[position].add(weights[i]);
            }
            return restored;
        } finally {
            budget.release(bytes);
        }
    }

    @Override
    public void close() {
        if (proposal != null) {
            proposal.close();
            proposal = null;
        }
        if (exact != null) {
            exact.close();
            exact = null;
        }
        if (probe != null) {
            probe.close();
            probe = null;
            hint = null;
        }
        if (savedHint != null) {
            savedHint.close();
            savedHint = null;
        }
        if (priced != null) {
            priced.close();
            priced = null;
        }
        if (sparse != null) {
            sparse.close();
            sparse = null;
        }
        if (savedBasis != null) {
            savedBasis.close();
            savedBasis = null;
        }
        releaseTable();
    }

    private void releaseTable() {
        releaseFactor();
        table = null;
        budget.release(memory);
        memory = 0;
    }

    private void releaseFactor() {
        rowFactor = null;
        factorRow = -1;
        budget.release(factorMemory);
        factorMemory = 0;
    }
}
