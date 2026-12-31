// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import org.cgse.core.ExactLinearProgram.Constraint;

/**
 * Candidate recovery on a finite box. A conservation price with zero
 * total slack suggests tight material rows. Solve their images in a
 * single word, then substitute into the original integer inequalities.
 * A missing pivot, an exhausted box, or a failure says nothing about
 * stock feasibility.
 */
final class CountTightFace implements CountContinuation {
    // Every residue fits a positive signed int. The difference of a
    // residue and the product of two residues fits a signed long.
    private static final long P = Integer.MAX_VALUE;
    private static final BigInteger MOD = BigInteger.valueOf(P);

    private static final class Row {
        final int index;
        final int[] values;
        final BitSet support;
        int size, rhs, pivot = -1;

        Row(int index, int n) {
            this.index = index;
            values = new int[n];
            support = new BitSet(n);
        }
    }

    private final List<Constraint> rows;
    private final BitSet tight;
    private final BigInteger[] lo, hi;
    private final PlanningBudget budget;
    private final PlanningBudget.Meter meter = new PlanningBudget.Meter();
    private final int n;
    private final TreeSet<Row> pending =
            new TreeSet<>(Comparator.comparingInt((Row r) -> r.size).thenComparingInt(r -> r.index));
    private final List<Row> trail = new ArrayList<>();
    private final Row[] matrix;
    private final Map<Long, Row> mates;
    private final BitSet[] columns;
    private final BitSet free;
    private final BitSet single = new BitSet();
    private final int[] width, degree, offset;
    private final long allowance;
    private long memory, limit, index, volume;
    private int cursor, loaded;
    private Row pivot;
    private BigInteger[] point;
    private boolean solved, paused;

    private enum Stage { LOAD, CHOOSE, ADD, ASSIGN, RESTORE, CHECK, DONE }

    private Stage stage = Stage.LOAD;

    static CountTightFace open(List<Constraint> rows, BitSet price, BigInteger[] lo, BigInteger[] hi,
            PlanningBudget budget, long limit, long first) {
        long before = budget.threadTicks();
        int n = lo.length, m = price.cardinality(), active = 0;
        if (m < 2 || price.length() > rows.size() || limit < n + (long) m) return null;
        // The owner has already screened the row and column dimensions.
        // Its positive prices imply at least one dependent equation.
        budget.wordOperations(n, n);
        long wide = 0;
        for (int i = 0; i < n; i++) {
            if (hi[i] == null || hi[i].compareTo(lo[i]) < 0) return null;
            int bits = Math.max(hi[i].bitLength(), lo[i].bitLength());
            if (bits > Long.SIZE) {
                wide += bits / 8L + 1;
                budget.operations(PlanningBudget.Operation.INTEGER, bits, 2);
            }
            if (hi[i].equals(lo[i])) continue;
            if (hi[i].subtract(lo[i]).compareTo(MOD) >= 0) return null;
            active++;
        }
        // Even two values per independent free interval can already
        // put full restoration outside this visit.
        if (active == 0 || active - m + 1 > 63 - Long.numberOfLeadingZeros(limit)) return null;
        // Matrix, incidence in both directions, queue nodes, index and
        // the restored point. Never allocate the matrix before admission.
        long bytes = 4096L + wide + 256L * n + 384L * m + 5L * n * m;
        if (!budget.tryReserve(bytes)) return null;
        try {
            var out = new CountTightFace(rows, price, lo, hi, budget, limit, bytes, m);
            out.meter.includeSearchTicks(budget.threadTicks() - before);
            out.resume(first);
            return out;
        } catch (RuntimeException | Error e) {
            budget.release(bytes);
            throw e;
        }
    }

    private CountTightFace(List<Constraint> rows, BitSet price, BigInteger[] lo, BigInteger[] hi, PlanningBudget budget,
            long allowance, long bytes, int m) {
        this.rows = rows;
        this.lo = lo;
        this.hi = hi;
        this.allowance = allowance;
        this.budget = budget;
        tight = price;
        n = lo.length;
        memory = bytes;
        offset = new int[n];
        width = new int[n];
        degree = new int[n];
        columns = new BitSet[n];
        matrix = new Row[m];
        // An overdetermined view can encode the same equation twice.
        mates = m > n ? new HashMap<>() : null;
        free = new BitSet(n);
        budget.wordOperations(n, n);
        for (int j = 0; j < n; j++) {
            columns[j] = new BitSet(m);
            width[j] = hi[j].subtract(lo[j]).intValueExact();
            if (width[j] > 0) free.set(j);
        }
    }

    @Override public long work() { return meter.search(); }

    @Override public long progress() { return (long) loaded + trail.size(); }

    @Override public boolean paused() { return paused; }

    @Override public boolean matches(List<Constraint> source, BigInteger[] low, BigInteger[] high) {
        return rows == source && Arrays.equals(lo, low) && Arrays.equals(hi, high);
    }

    @Override public void resume(long quantum) {
        limit = CountContinuation.deadline(work(), quantum, budget);
        paused = false;
    }

    @Override public boolean step() {
        if (stage == Stage.DONE) return true;
        try (var ignored = meter.enter(budget)) {
            budget.checkpoint();
            if (meter.work() >= limit) return paused = true;
            switch (stage) {
                case LOAD -> load();
                case CHOOSE -> choose();
                case ADD -> add();
                case ASSIGN -> assign();
                case RESTORE -> restore();
                case CHECK -> {
                    if (!CountBounds.holds(rows.get(cursor++), point, budget)) {
                        point = null;
                        stage = Stage.ASSIGN;
                    } else if (cursor == rows.size()) {
                        solved = true;
                        return stop();
                    }
                }
            }
            return stage == Stage.DONE;
        }
    }

    private int image(BigInteger a) {
        if (a.bitLength() > Long.SIZE) budget.operations(PlanningBudget.Operation.INTEGER, a.bitLength(), 1);
        return a.bitLength() < 31 ? a.intValue() : a.remainder(MOD).intValue();
    }

    private void load() {
        if (loaded == matrix.length) {
            budget.wordOperations(0, n);
            for (int i = 0; i < n; i++)
                if (degree[i] == 1) single.set(i);
            stage = Stage.CHOOSE;
            return;
        }
        cursor = tight.nextSetBit(cursor);
        var src = rows.get(cursor++);
        int size = src.terms().size();
        budget.wordOperations(3 * size + 2, size);
        int id = loaded++;
        Row row = matrix[id] = new Row(id, n);
        long key = 0;
        long rhs = image(src.upper());
        for (var e : src.terms().entrySet()) {
            int j = e.getKey();
            int c = image(e.getValue());
            rhs = (rhs - (long) c * image(lo[j])) % P;
            if (c == 0 || width[j] == 0) continue;
            row.values[j] = c;
            row.support.set(j);
            row.size++;
            if (mates != null) key += (long) c * (j + 1);
        }
        row.rhs = (int) rhs;
        if (mates != null && row.size != 0) {
            budget.wordOperations(2 * size + 2, 1);
            // A signature collision can only miss an optimization.
            // Compare every coefficient and the translated RHS.
            var other = mates.put(Math.abs(key), row);
            if (other != null && other.size == row.size && other.rhs == -row.rhs && opposite(other, row)) return;
        }
        budget.wordOperations(0, row.size);
        for (int i = row.support.nextSetBit(0); i >= 0; i = row.support.nextSetBit(i + 1)) {
            columns[i].set(id);
            degree[i]++;
        }
        enqueue(row);
    }

    private boolean opposite(Row a, Row b) {
        budget.wordOperations(a.size, a.size);
        for (int i = a.support.nextSetBit(0); i >= 0; i = a.support.nextSetBit(i + 1))
            if (a.values[i] != -b.values[i]) return false;
        return true;
    }

    private void enqueue(Row row) {
        if (row.size != 0)
            pending.add(row);
        else if (row.rhs != 0)
            stop();
    }

    private long inverse(int a) {
        if (a == 1 || a == -1) return a;
        long d = Math.abs(a), v = P, x = 1, y = 0;
        int steps = 0;
        while (d != 0) {
            long q = v / d;
            long r = v - q * d;
            v = d;
            d = r;
            long z = y - q * x;
            y = x;
            x = z;
            steps++;
        }
        budget.wordOperations(5 * steps, 0);
        return a > 0 ? y : -y;
    }

    // The interval's information content rounded up, plus one unit
    // for fixing a coordinate. Minimize incidence cost per unit removed.
    private int gain(int column) { return 1 + Integer.SIZE - Integer.numberOfLeadingZeros(width[column]); }

    // A column used in only one equation can be removed without
    // modifying any other row. Otherwise use the shortest active row.
    private void choose() {
        int forced = single.nextSetBit(0);
        if (forced < 0 || pending.first().size == 1) {
            pivot = pending.pollFirst();
        } else {
            pivot = matrix[columns[forced].nextSetBit(0)];
            pending.remove(pivot);
        }
        if (pivot == null) {
            if (trail.isEmpty()) {
                stop();
                return;
            }
            volume = 1;
            // A cheap factorization must not disqualify a small box.
            // Price the visit against normal portfolio service or the
            // cost of rebuilding the elimination, whichever is larger.
            // No additional work is granted here.
            long service = Math.max(CountPortfolioPolicy.MIN_QUANTUM, meter.work());
            long room = Math.min(allowance, service) / (free.cardinality() + 1L);
            for (int i = free.nextSetBit(0); i >= 0; i = free.nextSetBit(i + 1)) {
                budget.check();
                if (width[i] + 1L > room / volume) {
                    stop();
                    return;
                }
                volume *= width[i] + 1L;
            }
            stage = Stage.ASSIGN;
            return;
        }
        budget.wordOperations(3 * pivot.size, pivot.size);
        int col = -1;
        for (int i = pivot.support.nextSetBit(0); i >= 0; i = pivot.support.nextSetBit(i + 1)) {
            columns[i].clear(pivot.index);
            single.set(i, --degree[i] == 1);
            if (col < 0 || (long) degree[i] * gain(col) < (long) degree[col] * gain(i)) col = i;
        }
        // The solved column is implicit. No other row can introduce
        // a previously eliminated column.
        pivot.pivot = col;
        pivot.support.clear(col);
        pivot.size--;
        free.clear(col);
        long scale = inverse(pivot.values[col]);
        if (scale != 1) {
            budget.wordOperations(2 * pivot.size + 2, 0);
            for (int i = pivot.support.nextSetBit(0); i >= 0; i = pivot.support.nextSetBit(i + 1))
                pivot.values[i] = (int) (pivot.values[i] * scale % P);
            pivot.rhs = (int) (pivot.rhs * scale % P);
        }
        trail.add(pivot);
        stage = Stage.ADD;
        cursor = 0;
    }

    private void add() {
        int j = pivot.pivot;
        int t = columns[j].nextSetBit(cursor);
        if (t < 0) {
            stage = Stage.CHOOSE;
            return;
        }
        cursor = t + 1;
        var row = matrix[t];
        pending.remove(row);
        long a = row.values[j];
        budget.wordOperations(3 * pivot.size + 3, pivot.size + 1);
        row.values[j] = 0;
        row.support.clear(j);
        row.size--;
        columns[j].clear(t);
        single.set(j, --degree[j] == 1);
        for (int i = pivot.support.nextSetBit(0); i >= 0; i = pivot.support.nextSetBit(i + 1)) {
            int old = row.values[i];
            int v = (int) ((old - a * pivot.values[i]) % P);
            row.values[i] = v;
            if (v == 0) {
                columns[i].clear(t);
                single.set(i, --degree[i] == 1);
                row.support.clear(i);
                row.size--;
            } else if (old == 0) {
                columns[i].set(t);
                single.set(i, ++degree[i] == 1);
                row.support.set(i);
                row.size++;
            }
        }
        row.rhs = (int) ((row.rhs - a * pivot.rhs) % P);
        enqueue(row);
    }

    // Mixed radix on the few remaining intervals, nearest the center first.
    private void assign() {
        if (index == volume) {
            stop();
            return;
        }
        long code = index++;
        budget.wordOperations(4 * free.cardinality(), free.cardinality());
        for (int i = free.nextSetBit(0); i >= 0; i = free.nextSetBit(i + 1)) {
            int d = (int) (code % (width[i] + 1L));
            code /= width[i] + 1L;
            offset[i] = width[i] / 2 + ((d & 1) == 0 ? -d / 2 : d / 2 + 1);
        }
        cursor = trail.size();
        stage = Stage.RESTORE;
    }

    // Each interval is shorter than the modulus. A restored residue
    // either gives the only possible offset or rejects this tuple.
    private void restore() {
        var row = trail.get(--cursor);
        long z = row.rhs;
        int j = row.pivot;
        budget.wordOperations(3 * row.size + 1, row.size);
        for (int i = row.support.nextSetBit(0); i >= 0; i = row.support.nextSetBit(i + 1))
            z = (z - (long) row.values[i] * offset[i]) % P;
        if (z < 0) z += P;
        if (z > width[j]) {
            stage = Stage.ASSIGN;
            return;
        }
        offset[j] = (int) z;
        if (cursor == 0) {
            budget.wordOperations(n, n);
            point = new BigInteger[n];
            for (int i = 0; i < n; i++) point[i] = lo[i].add(BigInteger.valueOf(offset[i]));
            stage = Stage.CHECK;
        }
    }

    private boolean stop() {
        stage = Stage.DONE;
        return true;
    }

    @Override public BigInteger[] counts() { return solved ? point : null; }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
