// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.cgse.core.ExactLinearProgram.Constraint;
import org.cgse.core.CountNumericRelaxation.Result;

/**
 * Sparse revised simplex for maximising c'x over Ax <= b, x >= 0.
 * Initial slacks admit dual simplex when c <= 0. Otherwise use zero
 * costs until primal feasibility, then switch to the actual objective.
 * An unchanged matrix admits RHS reoptimisation and new inequalities
 * admit a bordered basis. No state crosses a request or budget owner.
 *
 * Floating points, prices and separating directions are hints only.
 * A caller must recheck in the original model before publishing.
 * The per-call quantum yields between pivots. The hard grant, including
 * all matrix/factor work, can interrupt a pivot and discards that state.
 */
final class CountSparseRelaxation implements AutoCloseable {
    private static final double EPS = 1e-9;
    private static final class Stop extends RuntimeException {
        Stop() { super(null, null, false, false); }
    }

    // Same scalar kernel units as CountNumericRelaxation.
    private static final int OPS = 16;
    private final boolean borrowed;

    CountSparseRelaxation() { this(false); }
    /** A prepared owner may lend immutable row and cost arrays until close. */
    CountSparseRelaxation(boolean borrowed) { this.borrowed = borrowed; }

    // Only a completed, non-ray basis can be exported. Arrays changed by
    // pivots/RHS updates are frozen; the matrix, scales and completed etas
    // are never mutated. An actor and its children can now run concurrently.
    private static final class Frozen {
        final PlanningBudget owner;
        final long bytes, factorBytes;
        final int nnz;
        final List<Constraint> rows;
        final BigInteger[] costs;
        final Matrix base, border;
        final int[] basic, position, firstRead;
        final double[] scale, rhs, x, price;
        final double costScale;
        final long[] latest;
        final Eta[] factors;
        final AtomicInteger owners = new AtomicInteger(1);

        Frozen(CountSparseRelaxation s, long bytes) {
            owner = s.budget;
            this.bytes = bytes;
            factorBytes = s.factorBytes;
            nnz = s.nnz;
            rows = List.copyOf(s.rows);
            costs = s.costs.clone();
            base = s.base;
            border = s.border;
            scale = s.scale;
            costScale = s.costScale;
            basic = s.basic.clone();
            position = s.position.clone();
            x = s.x.clone();
            price = s.price.clone();
            rhs = s.rhs.clone();
            latest = s.latest.clone();
            firstRead = s.firstRead.clone();
            factors = s.factors.toArray(Eta[]::new);
        }
    }

    static final class Snapshot implements AutoCloseable {
        private static final long HANDLE_BYTES = 40;
        private volatile Frozen data;
        private Snapshot(Frozen data) { this.data = data; }

        // A live lease already funds the frozen matrix. An extension rebuilds
        // the entire border, including rows added before the last snapshot.
        // Compatibility and all actual reservations still belong to solve().
        boolean fitsProjection(int n, int m, long entries, long grant, long available, PlanningBudget account,
                               boolean zeroFeasible) {
            var saved = data;
            if (saved == null || saved.owner != account || saved.costs.length != n || saved.rows.size() > m ||
                    entries < saved.nnz || entries >= Integer.MAX_VALUE) return false;
            int old = saved.rows.size();
            boolean grows = m > old;
            if (!grows && entries != saved.nnz) return false;
            long border = grows ? entries - saved.base.index.length : 0;
            // Check objective, copy basis, scan old RHS. Only the rebuilt
            // border pays a matrix setup. A ray may skip the optimality scans.
            long ticks = 3L * n + 7L * old + saved.factors.length;
            if (grows) ticks += n + 2L * border + (m - saved.base.start.length + 1L)
                    + (m - old) + (entries - saved.nnz);
            if (zeroFeasible) ticks += n + 3L * m + entries;
            return (ticks + OPS - 1) / OPS <= grant &&
                    HANDLE_BYTES + 32L * saved.factors.length + workspace(n, m, border) <= available;
        }

        // tryReserve can invoke arbitrary cancellation hooks. Never hold a
        // handle lock across that call or resurrect a concurrently closed lease.
        Snapshot retain() {
            var state = data;
            if (state == null || !state.owner.tryReserve(HANDLE_BYTES)) return null;
            boolean kept = false;
            try {
                synchronized (this) {
                    if (state != data) return null;
                    var lease = new Snapshot(state);
                    state.owners.incrementAndGet();
                    kept = true;
                    return lease;
                }
            } finally {
                if (!kept) state.owner.release(HANDLE_BYTES);
            }
        }

        @Override
        public synchronized void close() {
            if (data == null) return;
            var state = data;
            data = null;
            state.owner.release(HANDLE_BYTES + (state.owners.decrementAndGet() == 0 ? state.bytes : 0));
        }
    }

    private Snapshot inherited;
    private long factorBytes;
    private double[] sums;

    CountSparseRelaxation(Snapshot ancestor) { this(ancestor, false); }
    /** Borrowing skips repeated same-projection checks only after the first
     * exact comparison against the ancestor, never across ownership. */
    CountSparseRelaxation(Snapshot ancestor, boolean borrowed) {
        this(borrowed);
        inherited = ancestor == null ? null : ancestor.retain();
        if (inherited != null) budget = inherited.data.owner;
    }

    Snapshot snapshot() {
        if (rows == null || pending || artificial || leavingId >= 0 || violationCount != 0) return null;
        long copy = 3L * n + 8L * m + factors.size();
        long bytes = 4096L + 96L * total + 32L * nnz + 256L * ((long) total + nnz) + factorBytes;
        // On the first freeze transfer immutable storage from the actor,
        // rather than charging the matrix and factors twice. Further
        // snapshots have independent accounts and never pin ancestor chains.
        boolean first = inherited == null;
        long matrix = 32L * nnz + (borrowed ? 0 : 256L * ((long) n + nnz));
        long transfer = first ? matrix + factorBytes - 32L * factors.size() : 0;
        long extra = bytes - transfer + (first ? 2 : 1) * Snapshot.HANDLE_BYTES;
        if (!budget.tryCacheCharge((copy + OPS - 1) / OPS) || !budget.tryReserve(extra)) return null;
        try {
            var frozen = new Frozen(this, bytes);
            var result = new Snapshot(frozen);
            budget.checkpoint();
            if (first) {
                inherited = new Snapshot(frozen);
                frozen.owners.incrementAndGet();
                held -= transfer;
                layout -= matrix;
            }
            return result;
        } catch (RuntimeException | Error failure) {
            budget.release(extra);
            throw failure;
        }
    }

    private void restore(Frozen saved, List<Constraint> model) {
        int old = m;
        total = n + model.size();
        nnz = saved.nnz;
        base = saved.base;
        border = saved.border;
        scale = saved.scale;
        costScale = saved.costScale;
        // Allocate branch-local state exactly once, at the final dimensions.
        // Existing coefficients and factors are funded by the inherited lease.
        reserve(32L * saved.factors.length);
        boolean grows = model.size() > old;
        if (grows) layout = reserveMatrix(model);
        else {
            layout = 4096L + 192L * total + (borrowed ? 0 : 256L * m);
            reserve(layout);
        }
        if (2L * n + 6L * old + saved.factors.length > maximumTicks - ticks) throw new Stop();
        if (grows) {
            if (borrowed) rows = model;
        } else {
            rows = retainRows(model);
            latest = new long[m];
            firstRead = new int[m];
            rhs = new double[m];
            vectors();
        }
        basic = new int[model.size()];
        position = new int[total];
        x = new double[model.size()];
        price = new double[total];
        factors.ensureCapacity(saved.factors.length);
        factorBytes = saved.factorBytes;
        sums = new double[saved.factors.length];
        violations = new int[model.size()];
        heapIndex = new int[model.size()];
        budget.checkpoint();
    }

    private Rebase rebasing;

    private PlanningBudget budget;
    private long held, ticks, charged, maximumTicks;
    private int prepaid;
    private int pivots, leavingId = -1;
    int[] basic() { return basic; }
    int leaving() { return leavingId; }
    private boolean pending, warm;
    private int n, m, total;
    private List<Constraint> rows;
    private BigInteger[] costs;
    // At most two immutable strips: the original matrix and all rows
    // added since it was frozen. Rebuild only the strip containing new
    // constraints. No per-ancestor traversal on a column lookup.
    private record Matrix(int[] start, int[] colStart, int[] index, int[] rowIndex,
                          double[] value, double[] colValue) {}
    private Matrix base, border;
    private double[] scale, rhs;
    private double costScale;
    private int[] basic, position;
    private double[] x, price;
    private Vector d, w, alpha;
    private final ArrayList<Eta> factors = new ArrayList<>();
    // Row IDs do not change when their basic variable pivots. Maintain
    // the most violated basic over the changed rows only.
    private int[] violations, heapIndex;
    private int violationCount;
    private boolean artificial;

    boolean warm() { return warm; }
    boolean pending() { return pending; }

    Result solve(int variables, List<Constraint> model, BigInteger[] c, PlanningBudget account,
                 long limit, long quantum) {
        if (budget != account) {
            close();
            budget = account;
        }
        if (leavingId >= 0) close();
        ticks = charged = pivots = 0;
        long allowance = Math.min(limit, account.remainingWork());
        maximumTicks = Math.max(0, Math.min((Long.MAX_VALUE - OPS) / OPS, allowance)) * OPS;
        try {
            try {
                budget.checkpoint();
                if (variables < 1 || variables != c.length || quantum <= 0 || allowance <= 0 ||
                        (long) variables + model.size() >= Integer.MAX_VALUE)
                    throw new Stop();
                if (comparing != null && (model != comparing || c != comparingCost)) close();
                boolean importing = rows == null && inherited != null || comparing != null;
                if (importing) {
                    rows = inherited.data.rows;
                    costs = inherited.data.costs;
                    n = costs.length;
                    m = rows.size();
                }
                Boolean same;
                if (installing != null) same = variables == n && model == installing.model && c == installing.c;
                else if (rows == null) same = false;
                else same = compatible(variables, model, c, borrowed ? quantum : Long.MAX_VALUE);
                if (same == null) {
                    comparing = model;
                    comparingCost = c;
                    pending = true;
                    return null;
                }
                if (importing) pending = false;
                resetComparison();
                boolean continuation = pending && same;
                // A borrowed continuation compares identities without scans.
                // Spend the last billed unit before rounding the next batch.
                if (continuation && borrowed) ticks = -prepaid;
                if (!continuation) {
                    if (!same) {
                        close();
                        n = variables;
                        installing = new Installation(model, c);
                    } else {
                        warm = true;
                        if (importing && borrowed) costs = c;
                        rebasing = new Rebase(importing ? inherited.data : null, model);
                    }
                    pending = true;
                }
                if (installing != null) {
                    if (!installing.advance(borrowed ? quantum : Long.MAX_VALUE)) return null;
                    installing = null;
                    continuation = false;
                }
                if (rebasing != null) {
                    if (!rebasing.advance(borrowed ? quantum : Long.MAX_VALUE)) return null;
                    rebasing = null;
                    continuation = false;
                }
                if (checking != null) return checking.advance(quantum);
                while (true) {
                    // A partly used final work unit is already paid. Finish
                    // its remaining scalar operations before retiring the visit.
                    if (ticks >= maximumTicks) throw new Stop();
                    // Rechecking an unowned model can cost a whole visit.
                    // On resume make one step before yielding again. The
                    // cumulative cap remains active inside every operation.
                    if (units() >= quantum && units() < allowance && !continuation) return null;
                    continuation = false;
                    int leaving = choose();
                    if (leaving >= 0) {
                        int r = position[leaving];
                        productRow(r);
                        int entering = select();
                        if (entering < 0) {
                            checking = new Completion(leaving);
                            return checking.advance(borrowed ? quantum : Long.MAX_VALUE);
                        }
                        column(entering);
                        pivot(r, entering, -1);
                        continue;
                    }
                    if (artificial) {
                        artificial = false;
                        recomputePrices();
                    }
                    if (!improving(borrowed ? quantum : Long.MAX_VALUE)) return null;
                    int entering = bestPrice;
                    priceCursor = 0;
                    bestPrice = -1;
                    if (entering < 0) {
                        checking = new Completion(-1);
                        return checking.advance(borrowed ? quantum : Long.MAX_VALUE);
                    }
                    column(entering);
                    int r = ratioTest();
                    if (r < 0) throw new Stop();
                    productRow(r);
                    pivot(r, entering, 1);
                }
            } finally {
                flush();
                prepaid = pending && borrowed ? (int) (charged * OPS - ticks) : 0;
            }
        } catch (Stop stopped) {
            close();
            return null;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private List<Constraint> comparing;
    private BigInteger[] comparingCost;
    private int costIndex, rowIndex;
    private Iterator<Map.Entry<Integer, BigInteger>> termCursor;

    private void resetComparison() {
        comparing = null;
        comparingCost = null;
        costIndex = rowIndex = 0;
        termCursor = null;
    }

    /** A borrowed projection can suspend its first comparison against the
     * immutable ancestor. Pending comparisons have not adopted an RHS yet. */
    private Boolean compatible(int variables, List<Constraint> model, BigInteger[] c, long quantum) {
        if (borrowed && basic != null) return variables == n && rows == model && c == costs;
        boolean resume = pending && comparing == null;
        if (variables != n || model.size() < m || resume && model.size() != m) return false;
        while (costIndex < n) {
            if (yieldAt(quantum)) return null;
            op();
            if (!costs[costIndex].equals(c[costIndex])) return false;
            costIndex++;
        }
        if (model == rows) return true;
        while (rowIndex < m) {
            var a = rows.get(rowIndex);
            var b = model.get(rowIndex);
            if (termCursor == null) {
                if (yieldAt(quantum)) return null;
                op();
                if (resume && !a.upper().equals(b.upper())) return false;
                if (a.terms() == b.terms()) { rowIndex++; continue; }
                if (a.terms().size() != b.terms().size()) return false;
                termCursor = a.terms().entrySet().iterator();
            }
            while (termCursor.hasNext()) {
                if (yieldAt(quantum)) return null;
                op();
                var e = termCursor.next();
                if (!e.getValue().equals(b.terms().get(e.getKey()))) return false;
            }
            termCursor = null;
            rowIndex++;
        }
        return true;
    }

    private long layout;
    private Installation installing;
    private Completion checking;

    // Never lose fractional operation ticks when pausing a long scan.
    private boolean yieldAt(long quantum) {
        return ticks < maximumTicks && ticks % OPS == 0 && ticks / OPS >= quantum;
    }

    // A composite operation can cross a work boundary without landing on it.
    // Immutable state retains the prepaid tail. Never pause in the final unit.
    private boolean afterBlock(long quantum) {
        return ticks <= maximumTicks - OPS && units() >= quantum;
    }

    private int nnz;

    private static long workspace(int columns, int rows, long entries) {
        return 4096L + 192L * ((long) columns + rows) + 32L * entries;
    }

    private static long setupTicks(int n, int m, long entries) {
        return 2L * (entries + n) + m;
    }

    static long setupWork(int n, int m, long entries) {
        return (setupTicks(n, m, entries) + OPS - 1) / OPS;
    }

    /** Mandatory cold work only. Count rows before installation. A feasible
     * zero starts with prices, and an optimum requires one improving scan,
     * basic extraction and residual replay. A ray can skip these passes. */
    static long coldProposalWork(int n, int m, long entries, boolean zeroFeasible) {
        long ticks = m + setupTicks(n, m, entries);
        if (zeroFeasible) ticks += n + ((long) n + m) + 2L * m + entries;
        return (ticks + OPS - 1) / OPS;
    }

    static boolean canStart(int n, int m, long entries, long grant, long available) {
        return grant > 0 && fits(n, m, entries, Math.min(Long.MAX_VALUE / OPS, grant) * OPS, available);
    }

    private static boolean fits(int n, int m, long entries, long remainingTicks, long available) {
        // The row count scan may have spent a fraction of an operation bundle.
        return n > 0 && m >= 0 && entries >= 0 && entries < Integer.MAX_VALUE &&
                (long) n + m < Integer.MAX_VALUE && setupTicks(n, m, entries) <= remainingTicks &&
                workspace(n, m, entries) <= available;
    }

    static boolean economical(int n, int m, long entries) {
        // A pivot of row degree r and column degree c can couple
        // (r - 1)(c - 1) entries. Estimate the first wave of fill
        // from the two mean degrees. This chooses a representation
        // only. Account for actual factor storage as it grows.
        double row = entries / (double) Math.max(1, m);
        double column = entries / (double) Math.max(1, n);
        long k = Math.min(m, n);
        double width = 1 + Math.max(0, row - 1) * Math.max(0, column - 1);
        double basis = 160L * k + 20 * Math.max(entries, k * Math.min(m, width));
        return workspace(n, m, entries) + basis < CountNumericRelaxation.workspaceBytes(n, m);
    }

    private long reserveMatrix(List<Constraint> model) {
        int first = inherited == null ? 0 : base.start.length - 1;
        long count = 0;
        for (int i = first; i < model.size(); i++) {
            op();
            count += model.get(i).terms().size();
        }
        return reserveMatrix(model.size(), first, count);
    }

    private long reserveMatrix(int size, int first, long count) {
        long entries = count + (first == 0 ? 0 : base.index.length);
        if (entries >= Integer.MAX_VALUE ||
                !fits(n, size, count, maximumTicks - ticks, budget.availableBytes())) throw new Stop();
        nnz = (int) entries;
        long bytes = workspace(n, size, count);
        if (!borrowed) bytes += 256L * ((first == 0 ? n : 0L) + size + count);
        reserve(bytes);
        return bytes;
    }

    private List<Constraint> retainRows(List<Constraint> model) {
        if (borrowed) return model;
        if (inherited == null) return List.copyOf(model);
        // Equal models may have separate coefficient objects. Keep paid
        // coefficients and the current exact RHS for pending resumes.
        var next = new ArrayList<Constraint>(model.size());
        for (int i = 0; i < model.size(); i++) {
            op();
            var b = model.get(i);
            next.add(i >= m || rows.get(i).terms() == b.terms() ? b
                    : new Constraint(rows.get(i).terms(), b.upper()));
        }
        return List.copyOf(next);
    }

    private void vectors() {
        w = new Vector(m);
        d = new Vector(m);
        alpha = new Vector(total);
    }

    private void installMatrix(List<Constraint> model) {
        // An RHS/border change still owns its whole update transaction.
        new Installation(model, null).advance(Long.MAX_VALUE);
    }

    /** Build each orientation once. Only an immutable borrowed cold request
     * can retain a partly written matrix between visits. */
    private final class Installation {
        final List<Constraint> model;
        final BigInteger[] c;
        final int first;
        private boolean needsPhase;
        private long count;
        private int at, column = 1, k, row, q, seed, priceId;
        private final double[] previousScale = scale;
        private Matrix matrix;
        private int[] write;
        private double norm = 1;
        private Iterator<Map.Entry<Integer, BigInteger>> input;

        Installation(List<Constraint> model, BigInteger[] c) {
            this.model = model;
            this.c = c;
            first = inherited == null ? 0 : base.start.length - 1;
            row = first;
        }

        private void allocate() {
            rows = retainRows(model);
            m = model.size();
            total = m + n;
            latest = latest == null ? new long[m] : Arrays.copyOf(latest, m);
            int old = firstRead == null ? 0 : firstRead.length;
            firstRead = old == 0 ? new int[m] : Arrays.copyOf(firstRead, m);
            Arrays.fill(firstRead, old, m, Integer.MAX_VALUE);
            int entries = nnz - (first == 0 ? 0 : base.index.length);
            matrix = new Matrix(new int[m + 1], new int[n + 1], new int[entries],
                    new int[entries], new double[entries], new double[entries]);
            rhs = new double[m];
            scale = first == 0 ? new double[m] : Arrays.copyOf(scale, m);
            vectors();
        }

        boolean advance(long quantum) {
            if (matrix == null) {
                if (c != null) {
                    if (costs == null) {
                        while (at < model.size()) {
                            if (yieldAt(quantum)) return false;
                            op();
                            count += model.get(at++).terms().size();
                        }
                        layout = reserveMatrix(model.size(), first, count);
                        costs = borrowed ? c : c.clone();
                        costScale = 1;
                        at = 0;
                    }
                    while (at < n) {
                        if (yieldAt(quantum)) return false;
                        op();
                        BigInteger v = costs[at++];
                        needsPhase |= v.signum() > 0;
                        costScale = Math.max(costScale, Math.abs(finite(v.doubleValue())));
                    }
                }
                allocate();
            }
            if (write == null) {
                while (row < m) {
                    var r = rows.get(row);
                    if (input == null) input = r.terms().entrySet().iterator();
                    while (input.hasNext()) {
                        if (yieldAt(quantum)) return false;
                        op();
                        var term = input.next();
                        int j = term.getKey();
                        if (j < 0 || j >= n) throw new Stop();
                        matrix.index[k] = j;
                        matrix.colStart[j + 1]++;
                        matrix.value[k] = finite(term.getValue().doubleValue());
                        norm = Math.max(norm, Math.abs(matrix.value[k++]));
                    }
                    // Preserve small obligations and the scaling of existing etas.
                    double bound = Math.abs(finite(r.upper().doubleValue()));
                    if (bound != 0 && bound < norm * EPS) norm = bound;
                    if (previousScale != null && row < previousScale.length) norm = previousScale[row];
                    scale[row] = norm;
                    rhs[row] = finite(r.upper().doubleValue() / norm);
                    matrix.start[++row] = k;
                    norm = 1;
                    input = null;
                }
                while (column <= n) {
                    if (yieldAt(quantum)) return false;
                    op();
                    matrix.colStart[column] += matrix.colStart[column - 1];
                    column++;
                }
                write = matrix.colStart.clone();
                row = first;
            }
            while (row < m) {
                while (q < matrix.start[row + 1]) {
                    if (yieldAt(quantum)) return false;
                    op();
                    int offset = write[matrix.index[q]]++;
                    matrix.rowIndex[offset] = row;
                    matrix.colValue[offset] = matrix.value[q] /= scale[row];
                    q++;
                }
                row++;
            }
            if (first == 0) base = matrix;
            else border = matrix;
            if (c == null) return true;
            if (basic == null) {
                basic = new int[m];
                position = new int[total];
                Arrays.fill(position, -1);
                x = rhs.clone();
                price = new double[total];
                violations = new int[m];
                heapIndex = new int[m];
            }
            while (seed < m) {
                if (yieldAt(quantum)) return false;
                op();
                basic[seed] = n + seed;
                position[n + seed] = seed;
                mark(seed++);
            }
            artificial = violationCount > 0 && needsPhase;
            if (!artificial) while (priceId < n) {
                if (yieldAt(quantum)) return false;
                op();
                price[priceId] = -finite(c[priceId].doubleValue() / costScale);
                priceId++;
            }
            return true;
        }
    }

    private void update(List<Constraint> model) {
        if (model.size() > m) {
            long bytes = reserveMatrix(model);
            installMatrix(model);
            basic = Arrays.copyOf(basic, m);
            violations = Arrays.copyOf(violations, m);
            heapIndex = Arrays.copyOf(heapIndex, m);
            position = Arrays.copyOf(position, total);
            price = Arrays.copyOf(price, total);
            x = Arrays.copyOf(x, m);
            release(layout);
            layout = bytes;
        } else rows = retainRows(model);
    }

    /** A pending import owns a lease on the immutable predecessor until
     * close. Partial vectors are never eligible for snapshot or a pivot. */
    private final class Rebase {
        private final Frozen saved;
        private final int old = m;
        private final double[] before;
        private int row, column, factor, slack = old, rhsIndex, delta;
        private boolean seeded, propagated;
        private int visited, nextFactor = Integer.MAX_VALUE;
        private Installation extension;

        Rebase(Frozen saved, List<Constraint> model) {
            this.saved = saved;
            before = saved == null ? rhs : saved.rhs;
            if (saved == null) update(model);
            else {
                restore(saved, model);
                if (model.size() > old) extension = new Installation(model, null);
            }
        }

        // Charge the scalar copies made here, not a reservation for future visits.
        private int block(int left, int width, long quantum) {
            long end = quantum < maximumTicks / OPS ? quantum * OPS : maximumTicks;
            long count = Math.min(left, (end - ticks) / width);
            if (count <= 0) {
                if (end == maximumTicks) throw new Stop();
                return 0;
            }
            ticks += count * width;
            flush();
            return (int) count;
        }

        private boolean copy(long quantum) {
            while (row < old) {
                int k = block(old - row, 6, quantum);
                if (k == 0) return false;
                System.arraycopy(saved.latest, row, latest, row, k);
                System.arraycopy(saved.firstRead, row, firstRead, row, k);
                System.arraycopy(saved.basic, row, basic, row, k);
                System.arraycopy(saved.x, row, x, row, k);
                System.arraycopy(saved.position, n + row, position, n + row, k);
                System.arraycopy(saved.price, n + row, price, n + row, k);
                row += k;
            }
            while (column < n) {
                int k = block(n - column, 2, quantum);
                if (k == 0) return false;
                System.arraycopy(saved.position, column, position, column, k);
                System.arraycopy(saved.price, column, price, column, k);
                column += k;
            }
            while (factor < saved.factors.length) {
                if (yieldAt(quantum)) return false;
                op();
                factors.add(saved.factors[factor++]);
            }
            return true;
        }

        boolean advance(long quantum) {
            if (!seeded) {
                if (extension != null) {
                    if (!extension.advance(quantum)) return false;
                    extension = null;
                }
                if (saved != null && !copy(quantum)) return false;
                while (slack < m) {
                    if (afterBlock(quantum)) return false;
                    addSlack(slack++);
                }
                d.clear();
                seeded = true;
            }
            while (rhsIndex < old) {
                if (yieldAt(quantum)) return false;
                op();
                int i = rhsIndex++;
                double b = finite(rows.get(i).upper().doubleValue() / scale[i]);
                if (b != before[i]) d.set(i, finite(b - before[i]));
                rhs[i] = b;
            }
            if (!propagated) {
                if (yieldAt(quantum)) return false;
                if (d.count != 0 && !forward(d, this, quantum)) return false;
                propagated = true;
            }
            while (delta < d.count) {
                if (afterBlock(quantum)) return false;
                op();
                int r = d.idx[delta++];
                x[r] = finite(x[r] + d.val[r]);
                mark(r);
            }
            return true;
        }
    }

    // A new basic slack gives [B 0; g_B 1]. Its inverse needs
    // one extra row operation, even when the cut is violated.
    private void addSlack(int r) {
        op();
        basic[r] = n + r;
        position[n + r] = r;
        d.clear();
        double slack = rhs[r];
        var a = matrix(r);
        for (int k = a.start[r]; k < a.start[r + 1]; k++) {
            op();
            int i = position[a.index[k]];
            if (i < 0) continue;
            slack -= a.value[k] * x[i];
            d.set(i, a.value[k]);
        }
        x[r] = finite(slack);
        mark(r);
        addFactor(r, d, true);
    }

    private static final class Vector {
        int count;
        final int[] idx;
        final double[] val;
        final boolean[] used;
        Vector(int size) {
            idx = new int[size];
            val = new double[size];
            used = new boolean[size];
        }
        void set(int i, double v) {
            if (v == 0 && !used[i]) return;
            if (!used[i]) {
                idx[count++] = i;
                used[i] = true;
            }
            val[i] = finite(v);
        }
        void clear() {
            while (count > 0) {
                int i = idx[--count];
                used[i] = false;
                val[i] = 0;
            }
        }
    }

    private static final class Eta {
        final int pivot;
        final double divisor;
        final int[] indices;
        final double[] values;
        final boolean row;
        final long[] prior;
        final long previous;

        Eta(int pivot, double divisor, int[] indices, double[] values, boolean row, long previous) {
            this.pivot = pivot;
            this.divisor = divisor;
            this.indices = indices;
            this.values = values;
            this.row = row;
            this.prior = new long[indices.length];
            this.previous = previous;
        }
    }

    // Each coordinate points at its most recent use. A link holds a
    // one-based factor number and an index (-1 for a pivot).
    private long[] latest;
    // Until a factor actually reads a component that is nonzero in
    // the original column, all earlier updates are identities on it.
    private int[] firstRead;
    private BitSet affected = new BitSet();

    private void addFactor(int r, Vector v, boolean border) {
        int size = 0;
        for (int i = 0; i < v.count; i++) {
            op();
            int t = v.idx[i];
            if (t != r && v.val[t] != 0) size++;
        }
        reserve(160L + 20L * size);
        factorBytes += 160L + 20L * size;
        var id = new int[size];
        var coef = new double[size];
        int k = 0;
        for (int i = 0; i < v.count; i++) {
            op();
            int t = v.idx[i];
            if (t != r && v.val[t] != 0) {
                id[k] = t;
                coef[k++] = v.val[t];
            }
        }
        Eta update = new Eta(r, border ? 1 : v.val[r], id, coef, border, latest[r]);
        int ordinal = factors.size();
        if (!border) firstRead[r] = Math.min(firstRead[r], ordinal);
        factors.add(update);
        long link = ((long) factors.size()) << 32;
        for (int i = 0; i < id.length; i++) {
            op();
            update.prior[i] = latest[id[i]];
            if (border) firstRead[id[i]] = Math.min(firstRead[id[i]], ordinal);
            else latest[id[i]] = link | i;
        }
        latest[r] = link | 0xffffffffL;
    }

    // The inverse basis is a product of elementary column updates
    // and row updates (appended slacks). All are in original row IDs.
    private boolean forward(Vector v, Rebase state, long quantum) {
        int begin = state == null ? factors.size() : Math.min(factors.size(), state.nextFactor);
        for (int j = state == null ? 0 : state.visited; j < v.count && begin > 0; j++) {
            if (state != null && afterBlock(quantum)) {
                state.visited = j;
                state.nextFactor = begin;
                return false;
            }
            op();
            begin = Math.min(begin, firstRead[v.idx[j]]);
        }
        for (int k = begin; k < factors.size(); k++) {
            if (state != null && afterBlock(quantum)) {
                // Elementary updates can grow v. Never repeat the first-read scan.
                state.visited = Integer.MAX_VALUE;
                state.nextFactor = k;
                return false;
            }
            op();
            var e = factors.get(k);
            apply(v, e, e.row);
        }
        return true;
    }

    // Reverse substitution on the dependency graph of the updates.
    // Between two pivots of an index its value is constant. Send its
    // contribution only to the elementary operations that read it.
    private void distribute(long link, double value) {
        if (value == 0) return;
        while (link != 0) {
            op();
            int k = (int) (link >>> 32) - 1;
            affected.set(k);
            int i = (int) link;
            if (i < 0) return;
            Eta e = factors.get(k);
            sums[k] = finite(sums[k] + value * e.values[i]);
            link = e.prior[i];
        }
    }

    private void backward(Vector v) {
        // Reverse substitution scratch is private, empty at each pivot
        // boundary, and covered by the per-factor workspace reservation.
        if (sums == null || sums.length < factors.size())
            sums = new double[Math.max(factors.size(), sums == null ? 0 : sums.length + sums.length / 2)];
        for (int i = 0; i < v.count; i++) {
            op();
            int r = v.idx[i];
            distribute(latest[r], v.val[r]);
        }
        // The backwards walk and BitSet.clear on the highest word
        // each scan at most the active word range over the whole pass.
        scanWords(affected.length());
        for (int k = affected.length() - 1; k >= 0; k = affected.previousSetBit(k - 1)) {
            op();
            affected.clear(k);
            var e = factors.get(k);
            double y = v.val[e.pivot];
            if (!e.row) {
                y = finite((y - sums[k]) / e.divisor);
                sums[k] = 0;
                v.set(e.pivot, y);
                distribute(e.previous, y);
            } else if (y != 0) {
                // A border subtracts one sparse row from the new slack.
                // Send only the delta to operations before this border.
                for (int i = 0; i < e.indices.length; i++) {
                    op();
                    int r = e.indices[i];
                    double change = finite(-e.values[i] * y);
                    v.set(r, v.val[r] + change);
                    distribute(e.prior[i], change);
                }
            }
        }
    }

    private void apply(Vector v, Eta e, boolean dot) {
        double y = v.val[e.pivot];
        if (dot) {
            for (int i = 0; i < e.indices.length; i++) {
                op();
                y -= e.values[i] * v.val[e.indices[i]];
            }
            v.set(e.pivot, y / e.divisor);
        } else if (y != 0) {
            y /= e.divisor;
            v.set(e.pivot, y);
            for (int i = 0; i < e.indices.length; i++) {
                op();
                int r = e.indices[i];
                v.set(r, v.val[r] - e.values[i] * y);
            }
        }
    }

    private Matrix matrix(int r) { return r < base.start.length - 1 ? base : border; }

    private void addColumn(Matrix a, int id) {
        for (int k = a.colStart[id]; k < a.colStart[id + 1]; k++) {
            op();
            d.set(a.rowIndex[k], a.colValue[k]);
        }
    }

    private void column(int id) {
        d.clear();
        if (id >= n) d.set(id - n, 1);
        else {
            addColumn(base, id);
            if (border != null) addColumn(border, id);
        }
        forward(d, null, Long.MAX_VALUE);
    }

    private void productRow(int r) {
        w.clear();
        w.set(r, 1);
        backward(w);
        multiply();
    }

    private void multiply() {
        alpha.clear();
        for (int i = 0; i < w.count; i++) {
            op();
            int r = w.idx[i];
            double y = w.val[r];
            if (y == 0) continue;
            if (position[n + r] < 0) alpha.set(n + r, y);
            var a = matrix(r);
            for (int k = a.start[r]; k < a.start[r + 1]; k++) {
                op();
                int j = a.index[k];
                if (position[j] < 0) alpha.set(j, alpha.val[j] + y * a.value[k]);
            }
        }
    }

    private void recomputePrices() {
        w.clear();
        for (int r = 0; r < m; r++) {
            op();
            if (basic[r] < n) w.set(r, costs[basic[r]].doubleValue() / costScale);
        }
        backward(w);
        multiply();
        for (int j = 0; j < total; j++) {
            op();
            if (position[j] < 0)
                price[j] = finite(alpha.val[j] - (j < n ? costs[j].doubleValue() / costScale : 0));
        }
    }

    private int select() {
        int best = -1;
        double ratio = Double.POSITIVE_INFINITY;
        for (int i = 0; i < alpha.count; i++) {
            op();
            int j = alpha.idx[i];
            if (alpha.val[j] >= -EPS) continue;
            double next = finite(Math.max(price[j], 0) / -alpha.val[j]);
            if (next < ratio || next == ratio && (alpha.val[j] < alpha.val[best] || alpha.val[j] == alpha.val[best] && j < best)) {
                best = j;
                ratio = next;
            }
        }
        return best;
    }

    private int bestPrice = -1, priceCursor;

    private boolean improving(long quantum) {
        while (priceCursor < total) {
            if (yieldAt(quantum)) return false;
            op();
            int j = priceCursor++;
            if (price[j] < -EPS && (bestPrice < 0 || price[j] < price[bestPrice])) bestPrice = j;
        }
        return true;
    }

    private int ratioTest() {
        int best = -1;
        double ratio = Double.POSITIVE_INFINITY;
        for (int i = 0; i < d.count; i++) {
            op();
            int r = d.idx[i];
            if (d.val[r] <= EPS) continue;
            double next = finite(Math.max(0, x[r]) / d.val[r]);
            if (next < ratio || next == ratio && basic[r] < basic[best]) {
                best = r;
                ratio = next;
            }
        }
        return best;
    }

    private void pivot(int r, int entering, int sign) {
        int leaving = basic[r];
        double a = d.val[r];
        if (a * sign <= EPS || Math.abs(a - alpha.val[entering]) > 1e-7 * Math.abs(a)) throw new Stop();
        double distance = finite(x[r] / a);
        double theta = finite(-price[entering] / a);
        addFactor(r, d, false);
        for (int k = 0; k < d.count; k++) {
            op();
            int i = d.idx[k];
            if (i == r) continue;
            x[i] = finite(x[i] - d.val[i] * distance);
            mark(i);
        }
        for (int k = 0; k < alpha.count; k++) {
            op();
            int j = alpha.idx[k];
            price[j] = finite(price[j] + theta * alpha.val[j]);
        }
        position[leaving] = -1;
        price[leaving] = theta;
        price[entering] = 0;
        basic[r] = entering;
        position[entering] = r;
        x[r] = distance;
        mark(r);
        pivots++;
    }

    private void scanWords(int bits) {
        for (int i = 0; i < ((bits + 63) >>> 6); i++) op();
    }

    private int choose() {
        return violationCount == 0 ? -1 : basic[violations[0]];
    }

    private boolean before(int r, int t) {
        op();
        return x[r] < x[t] || x[r] == x[t] && basic[r] < basic[t];
    }

    private void put(int i, int r) {
        violations[i] = r;
        heapIndex[r] = i + 1;
    }

    private void mark(int r) {
        int slack = basic[r] - n;
        int i = heapIndex[r] - 1;
        if (x[r] < -EPS / (slack < 0 ? 1 : scale[slack])) {
            if (i < 0) i = violationCount++;
        } else {
            if (i < 0) return;
            heapIndex[r] = 0;
            if (i == --violationCount) return;
            r = violations[violationCount];
        }
        while (i > 0) {
            int up = (i - 1) >>> 1;
            if (!before(r, violations[up])) break;
            put(i, violations[up]);
            i = up;
        }
        while (i < violationCount / 2) {
            int child = i * 2 + 1;
            if (child + 1 < violationCount && before(violations[child + 1], violations[child])) child++;
            if (!before(violations[child], r)) break;
            put(i, violations[child]);
            i = child;
        }
        put(i, r);
    }

    private final class Completion {
        private final int leaving;
        private final double[] point, dual = new double[m];
        private int basicRow, row, offset = -1;
        private double residual, norm;

        Completion(int leaving) {
            this.leaving = leaving;
            point = leaving < 0 ? new double[n] : null;
        }

        Result advance(long quantum) {
            if (leaving >= 0) {
                while (basicRow < w.count) {
                    if (yieldAt(quantum)) return null;
                    op();
                    int r = w.idx[basicRow++];
                    dual[r] = finite(Math.max(0, w.val[r]) / scale[r]);
                }
                leavingId = leaving;
                pending = false;
                checking = null;
                return new Result(null, dual, true, units(), pivots);
            }
            while (basicRow < m) {
                if (yieldAt(quantum)) return null;
                op();
                int r = basicRow++;
                if (basic[r] < n) point[basic[r]] = Math.max(0, x[r]);
                dual[r] = finite(price[n + r] * costScale / scale[r]);
            }
            while (row < m) {
                var a = matrix(row);
                if (offset < 0) {
                    if (yieldAt(quantum)) return null;
                    op();
                    residual = rhs[row];
                    norm = 1 + Math.abs(residual);
                    offset = a.start[row];
                }
                while (offset < a.start[row + 1]) {
                    if (yieldAt(quantum)) return null;
                    op();
                    double t = a.value[offset] * point[a.index[offset]];
                    residual -= t;
                    norm += Math.abs(t);
                    offset++;
                }
                int p = position[n + row];
                if (p >= 0) residual -= x[p];
                if (!(Math.abs(residual) <= 1e-7 * finite(norm))) throw new Stop();
                row++;
                offset = -1;
            }
            pending = false;
            checking = null;
            return new Result(point, dual, false, units(), pivots);
        }
    }

    private static double finite(double v) {
        if (!Double.isFinite(v)) throw new Stop();
        return v;
    }

    private long units() { return (ticks + OPS - 1) / OPS; }

    private void op() {
        if (ticks >= maximumTicks) throw new Stop();
        if ((++ticks & 255) == 0) flush();
    }
    private void flush() {
        long more = units() - charged;
        charged += more;
        if (more > 0) budget.charge(more);
        else budget.checkpoint();
    }
    private void reserve(long bytes) {
        if (!budget.tryReserve(bytes)) throw new Stop();
        held += bytes;
    }
    private void release(long bytes) {
        held -= bytes;
        budget.release(bytes);
    }

    @Override
    public void close() {
        resetComparison();
        rebasing = null;
        installing = null;
        checking = null;
        prepaid = priceCursor = 0;
        bestPrice = -1;
        base = border = null;
        basic = position = null;
        scale = rhs = price = x = null;
        d = w = alpha = null;
        rows = null;
        costs = null;
        violations = heapIndex = null;
        violationCount = 0;
        factors.clear();
        factors.trimToSize();
        latest = null;
        firstRead = null;
        affected = new BitSet();
        if (held > 0) release(held);
        if (inherited != null) inherited.close();
        inherited = null;
        sums = null;
        factorBytes = 0;
        artificial = false;
        leavingId = -1;
        pending = warm = false;
    }
}
