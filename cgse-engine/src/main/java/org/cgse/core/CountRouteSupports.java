// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.ExactLinearProgram.Constraint;
import static java.lang.Math.*;

/**
 * Candidate search on small finite recipe domains. Material balances may
 * have been identified by a combination of rows, without explicitly adding
 * reverse inequalities. Only a restored original point leaves this trial.
 */
final class CountRouteSupports implements CountContinuation {
    private final PlanningBudget.Meter meter = new PlanningBudget.Meter();
    private final List<Constraint> source;
    private final BigInteger[] lo, hi;
    private final BitSet tight;
    private final PlanningBudget budget;
    private final long cap;
    private final int n;
    private final Row[] rows;
    private final ArrayDeque<Row> pending = new ArrayDeque<>();
    private final ArrayDeque<Frame> stack = new ArrayDeque<>();
    private final ArrayList<Row>[] adjacent;
    private final int[] mask, width;
    private final double[] score;
    private int[] before;
    private long[] scratch;
    private long[][] layers;
    private int at, reach, arity, useful, remaining;
    private boolean done, closed, paused, conflict, initialized;
    private long memory, limit, depth, conflicts;
    private int certified, count;
    private boolean stale;
    private BigInteger[] result;

    static CountRouteSupports open(List<Constraint> rows, BitSet tight, BigInteger[] low, BigInteger[] high,
            PlanningBudget budget, long cap, long quantum) {
        if (cap <= 0 || quantum <= 0 || tight == null || tight.isEmpty() || tight.length() > rows.size()
                || low.length != high.length)
            return null;
        long start = budget.threadSearchTicks();
        int active = 0;
        long grant = min(cap, budget.remainingWork());
        if (grant < 4L * low.length + rows.size()) return null;
        budget.wordOperations(2 * low.length, low.length);
        long wide = 0;
        for (int j = 0; j < low.length; j++) {
            if (low[j] == null || high[j] == null) return null;
            int bits = max(low[j].bitLength(), high[j].bitLength());
            if (bits > Long.SIZE) {
                budget.operations(PlanningBudget.Operation.INTEGER, bits, 2);
                wide += 2L * ((bits + 7L) / 8);
            }
            BigInteger span = high[j].subtract(low[j]);
            if (span.signum() < 0 || span.bitLength() > 5) return null;
            if (span.signum() > 0) active++;
        }
        // When there are as many tight rows as live columns, keep the
        // existing low-dimensional face traversal first. This arm looks
        // for sparse, jointly constrained choices on the remaining face.
        if (active <= tight.cardinality()) return null;
        long bytes = 2048L + wide + 224L * low.length + 128L * rows.size();
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var s = new CountRouteSupports(rows, tight, low, high, budget, grant, bytes);
            s.meter.includeSearchTicks(budget.threadSearchTicks() - start);
            s.limit = CountContinuation.deadline(0, quantum, budget);
            return s;
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    @SuppressWarnings("unchecked")
    private CountRouteSupports(List<Constraint> rows, BitSet tight, BigInteger[] low, BigInteger[] high,
            PlanningBudget b, long cap, long bytes) {
        this.budget = b;
        memory = bytes;
        this.cap = cap;
        n = low.length;
        budget.wordOperations(2 * n, 6 * n + rows.size());
        this.tight = (BitSet) tight.clone();
        source = List.copyOf(rows);
        lo = low.clone();
        hi = high.clone();
        width = new int[n];
        mask = new int[n];
        score = new double[n];
        adjacent = (ArrayList<Row>[]) new ArrayList<?>[n];
        for (int j = 0; j < n; j++) {
            width[j] = high[j].subtract(low[j]).intValueExact();
            mask[j] = -1 >>> (31 - width[j]);
            adjacent[j] = new ArrayList<>();
            if (width[j] > 0) remaining++;
        }
        this.rows = new Row[rows.size()];
    }

    private boolean claim(long bytes) {
        if (!budget.tryReserveSpare(bytes)) {
            done = true;
            return false;
        }
        memory += bytes;
        return true;
    }

    private static int minVal(int mask) { return Integer.numberOfTrailingZeros(mask); }
    private static int maxVal(int mask) { return 31 - Integer.numberOfLeadingZeros(mask); }
    private static boolean fixed(int mask) { return (mask & (mask - 1)) == 0; }

    private static final class Row {
        int[] ids, amount;
        int rhs, weight = 1, words;
        long quote;
        double delta, variance, price;
        boolean dirty = true, paid;
        boolean exact;
        boolean queued;
    }

    private void enqueue(Row row) {
        if (!row.queued) {
            row.queued = true;
            pending.addLast(row);
        }
    }

    private void compile(int i) {
        Constraint c = source.get(i);
        BigInteger right = c.upper();
        int k = c.terms().size();
        long bytes = 192L + 40L * k;
        if (k > room() || !claim(bytes)) {
            done = true;
            return;
        }
        var row = new Row();
        int[] ids = new int[k], amount = new int[k];
        // Remove the fixed origin first. Only the remaining columns count
        // when choosing the smallest integral unit for this material.
        BigInteger unit = BigInteger.ZERO;
        k = 0;
        for (var t : c.terms().entrySet()) {
            int j = t.getKey();
            var value = t.getValue();
            budget.operations(PlanningBudget.Operation.INTEGER,
                    max(right.bitLength(), addExact(value.bitLength(), lo[j].bitLength())), 2);
            right = right.subtract(value.multiply(lo[j]));
            if (width[j] == 0 || value.signum() == 0) continue;
            ids[k++] = j;
            if (!unit.equals(BigInteger.ONE)) {
                budget.operation(PlanningBudget.Operation.INTEGER, max(unit.bitLength(), value.bitLength()));
                unit = unit.gcd(value);
            }
        }
        budget.wordOperations(4 * k, k + 1);
        if (k == 0) {
            if (right.signum() < 0 || tight.get(i) && right.signum() != 0) done = true;
            release(bytes);
            return;
        }
        boolean divide = !unit.equals(BigInteger.ONE);
        if (divide) {
            budget.operations(PlanningBudget.Operation.INTEGER, max(right.bitLength(), unit.bitLength()), 2);
            if (tight.get(i) && right.remainder(unit).signum() != 0) {
                done = true;
                return;
            }
            right = IntegerBounds.floor(right, unit);
        }
        int tot = 0;
        for (int a = 0; a < k; a++) {
            BigInteger value = c.terms().get(ids[a]);
            if (divide) {
                budget.operation(PlanningBudget.Operation.INTEGER, value.bitLength());
                value = value.divide(unit);
            }
            amount[a] = value.intValueExact();
            tot = addExact(tot, multiplyExact(absExact(amount[a]), width[ids[a]]));
        }
        int target = right.intValueExact();
        for (int a = 0; a < k; a++)
            if (amount[a] < 0) target = subtractExact(target, amount[a] * width[ids[a]]);
        if (target < 0) {
            done = true;
            return;
        }
        if (!tight.get(i) && target >= tot) {
            release(bytes);
            return;
        }
        row.ids = Arrays.copyOf(ids, k);
        row.amount = Arrays.copyOf(amount, k);
        row.rhs = right.intValueExact();
        row.quote = 5L * k;
        rows[count++] = row;
        if (tight.get(i)) {
            if (target > tot) {
                done = true;
                return;
            }
            if (target > tot - target) {
                target = tot - target;
                for (int a = 0; a < k; a++) row.amount[a] = -amount[a];
                row.rhs = negateExact(row.rhs);
            }
            int words = (target >>> 6) + 1;
            long visits = 0;
            for (int j : row.ids) visits += width[j] + 1;
            // Upper estimate per initial projection. A wide load or a
            // crowded row must not take the following strategy's grant.
            row.quote = (2L * visits + 4L * k + 1) * words + 12L * k;
            if (row.quote > room()) {
                done = true;
                return;
            }
            row.exact = true;
            // Narrow contributions first keep intermediate support windows small.
            for (int h = 1; h < k; h++) {
                int a = row.amount[h], j = row.ids[h], z = h;
                int widthHere = abs(a) * width[j];
                while (z > 0 && abs(row.amount[z - 1]) * width[row.ids[z - 1]] > widthHere) {
                    row.amount[z] = row.amount[z - 1];
                    row.ids[z] = row.ids[z - 1];
                    z--;
                }
                budget.wordOperations(2 * (h - z + 1), h - z + 1);
                if (work() >= cap) {
                    done = true;
                    return;
                }
                row.amount[z] = a;
                row.ids[z] = j;
            }
            row.words = words;
            reach = max(reach, words);
            useful++;
        }
        for (int j : row.ids) adjacent[j].add(row);
        arity = max(arity, k);
        enqueue(row);
    }

    private CountBatchBand band;
    private int nextBandRow, bandDecisions;
    private long filtered;

    // Includes transient storage for one decision. The band never
    // retains frames or participates in ordinary backtracking.
    private long bandBytes() { return 1280L + 4L * n; }

    private void enterBand() {
        if (room() < count + 4L * n || !budget.tryReserveSpare(bandBytes())) return;
        memory += bandBytes();
        band = new CountBatchBand(width, budget);
        if (!band.align(lo)) dropBand();
    }

    private void dropBand() {
        band = null;
        release(bandBytes());
    }

    private void rebuild(boolean restricted) {
        if (restricted) filtered = 0;
        remaining = 0;
        budget.wordOperations(7 * n + count, n + count + pending.size());
        for (int j = 0; j < n; j++) {
            int z = -1 >>> (31 - width[j]);
            if (restricted && width[j] != 0) z &= band.restrict(j);
            mask[j] = z;
            if (!fixed(z)) remaining++;
        }
        pending.clear();
        for (int i = 0; i < count; i++) {
            Row row = rows[i];
            row.queued = true;
            row.weight = 1;
            pending.addLast(row);
        }
        stale = true;
        conflict = false;
    }

    private void prepass() {
        if (nextBandRow < count) {
            var row = rows[nextBandRow++];
            band.project(row.ids, row.amount, row.rhs, row.exact);
            return;
        }
        nextBandRow++;
        if (band.choose(false))
            rebuild(true);
        else
            dropBand();
    }

    private void setup() {
        if (useful == 0) {
            done = true;
            return;
        }
        // Long rows and wide sums need not occur in the same balance.
        // Reuse a layer for every row that can still reach that depth.
        if (!claim(192L + 40L * arity + 8L * reach)) return;
        int[] stride = new int[arity + 1];
        budget.wordOperations(2 * arity + count + 1, 2 * arity + count + 1);
        for (int i = 0; i < count; i++) {
            Row r = rows[i];
            stride[r.ids.length] = max(stride[r.ids.length], r.words);
        }
        long cells = 0;
        for (int k = arity; k >= 0; k--) {
            if (k < arity) stride[k] = max(stride[k], stride[k + 1]);
            cells += stride[k];
        }
        if (cells > room() || cells > Integer.MAX_VALUE) {
            done = true;
            return;
        }
        if (!claim(8L * cells)) return;
        budget.operations(PlanningBudget.Operation.SCAN, 0, (int) cells);
        layers = new long[arity + 1][];
        for (int k = 0; k <= arity; k++) layers[k] = new long[stride[k]];
        scratch = new long[reach];
        before = new int[arity];
        initialized = true;
        enterBand();
    }

    // One-sided rows need only the extremal attainable contribution of
    // every other term. Intersecting these endpoints preserves holes.
    private boolean upper(Row row) {
        long slack = row.rhs;
        int[] ids = row.ids;
        budget.wordOperations(6 * ids.length, 3 * ids.length);
        for (int k = 0; k < ids.length; k++) {
            int a = row.amount[k], z = before[k];
            slack -= (long) a * (a > 0 ? minVal(z) : maxVal(z));
        }
        if (slack < 0) return false;
        for (int k = 0; k < ids.length; k++) {
            int j = ids[k], a = row.amount[k], z = before[k], l = minVal(z), h = maxVal(z);
            if ((long) abs(a) * (h - l) <= slack) continue;
            int room = (int) (slack / abs(a));
            mask[j] &= a > 0 ? -1 >>> (31 - l - room) : -1 << (h - room);
        }
        return true;
    }

    // At a late wakeup the original quote can still price a long
    // support table even if only two small terms are unfixed. Pay
    // for a fresh upper estimate only if the original one no longer fits.
    private boolean affordable(Row r) {
        if (r.quote <= room()) return true;
        int n = r.ids.length;
        if (!r.exact || room() < 12L * n) return false;
        budget.wordOperations(5 * n, n);
        long visits = 0;
        int span = 0, terms = 0;
        for (int i = 0; i < n; i++) {
            int bits = mask[r.ids[i]];
            if (fixed(bits)) continue;
            visits += Integer.bitCount(bits);
            terms++;
            span += abs(r.amount[i]) * (maxVal(bits) - minVal(bits));
        }
        // The shorter tail ends no later than half the current span.
        int words = min(r.words, ((span / 2) >>> 6) + 1);
        return (2L * visits + 4L * terms + 1) * words + 12L * n <= room();
    }

    private void propagate(Row row) {
        if (!affordable(row)) {
            done = true;
            return;
        }
        row.queued = false;
        row.dirty = true;
        budget.wordOperations(0, row.ids.length);
        for (int k = 0; k < row.ids.length; k++) before[k] = mask[row.ids[k]];
        if (row.exact ? CountMessagePaths.tight(row.ids, row.amount, row.rhs, mask, layers, scratch, budget) < 0
                      : !upper(row)) {
            row.weight++;
            conflict = true;
            return;
        }
        if (!row.paid) {
            certified++;
            row.paid = true;
        }
        for (int k = 0; k < row.ids.length; k++) {
            int j = row.ids[k];
            if (before[k] != mask[j]) {
                if (band != null && bandDecisions == 0) {
                    budget.wordOperations(3, 0);
                    filtered += Integer.bitCount(before[k]) - Integer.bitCount(mask[j]);
                }
                if (fixed(mask[j])) remaining--;
                budget.wordOperations(0, adjacent[j].size());
                for (Row w : adjacent[j])
                    if (w != row) enqueue(w);
            }
        }
    }

    // A weighted degree discounts rows for which this recipe contributes
    // little of the remaining flexibility. Pressure is a branching hint.
    private static double spread(int z, int a) {
        int range = maxVal(z) - minVal(z);
        return (double) a * a * range * (range + 2) / 12;
    }

    private int select() {
        budget.wordOperations(4 * n, n + count);
        if (stale) Arrays.fill(score, 0);
        for (int i = 0; i < count; i++) {
            Row r = rows[i];
            if (!stale && !r.dirty) continue;
            r.dirty = false;
            double delta = r.rhs, variance = 0;
            budget.wordOperations(10 * r.ids.length + 3, 2 * r.ids.length);
            for (int k = 0; k < r.ids.length; k++) {
                int z = mask[r.ids[k]], a = r.amount[k];
                delta -= .5 * a * (minVal(z) + maxVal(z));
                variance += spread(z, a);
            }
            r.delta = delta;
            r.variance = variance;
            double next =
                    variance == 0 || !r.exact && delta >= 0 ? 0 : r.weight * (1 + delta * delta / variance) / variance;
            double q = stale ? next : next - r.price;
            r.price = next;
            if (q != 0)
                for (int k = 0; k < r.ids.length; k++) score[r.ids[k]] += q * r.amount[k] * r.amount[k];
        }
        stale = false;
        int best = -1;
        double priority = -1;
        for (int j = 0; j < n; j++)
            if (!fixed(mask[j])) {
                double value = max(0, score[j]) * spread(mask[j], 1) / Integer.bitCount(mask[j]);
                if (value > priority) {
                    best = j;
                    priority = value;
                }
            }
        return best;
    }

    private final class Frame {
        final int id;
        final int[] saved, order;
        final int free = remaining;
        int first;
        Frame(int id) {
            this.id = id;
            saved = band == null ? mask.clone() : null;
            int z = mask[id];
            int k = Integer.bitCount(z);
            order = new int[k];
            double[] loss = new double[k];
            budget.wordOperations(k * k + 2 * k, (saved == null ? 0 : n) + k);
            for (int i = 0, rest = z; i < k; i++, rest &= rest - 1) order[i] = minVal(rest);
            for (Row r : adjacent[id]) {
                if (!r.exact && r.delta >= 0) continue;
                budget.wordOperations(6 * k + 4, r.ids.length);
                int p = 0;
                while (r.ids[p] != id) p++;
                int a = r.amount[p];
                double other = r.variance - spread(z, a);
                if (other <= 0) continue;
                for (int i = 0; i < k; i++) {
                    double d = r.delta - a * (order[i] - .5 * (minVal(z) + maxVal(z)));
                    if (r.exact || d < 0) loss[i] += d * d / other;
                }
            }
            for (int i = 1; i < k; i++) {
                int v = order[i], p = i;
                double x = loss[i];
                while (p > 0 && loss[p - 1] > x) {
                    order[p] = order[p - 1];
                    loss[p] = loss[p - 1];
                    p--;
                }
                order[p] = v;
                loss[p] = x;
            }
        }
    }

    private void choose() {
        if (remaining == 0) {
            budget.wordOperations(n, n);
            result = lo.clone();
            for (int j = 0; j < n; j++) result[j] = result[j].add(BigInteger.valueOf(minVal(mask[j])));
            done = true;
            return;
        }
        int id = select();
        if (band != null) {
            // No frame escapes this single path. Its scratch is included
            // in bandBytes; only an unrestricted choice needs a snapshot.
            assign(new Frame(id));
            depth = max(depth, ++bandDecisions);
            return;
        }
        if (!claim(768L + 4L * n)) return;
        var f = new Frame(id);
        stack.push(f);
        depth = max(depth, stack.size());
        assign(f);
    }

    private void assign(Frame f) {
        mask[f.id] = 1 << f.order[f.first++];
        remaining--;
        budget.wordOperations(1, adjacent[f.id].size());
        for (Row row : adjacent[f.id]) enqueue(row);
    }

    private long room() { return min(cap - work(), budget.remainingWork()); }
    private void release(long bytes) {
        memory -= bytes;
        budget.release(bytes);
    }

    private void backtrack() {
        budget.wordOperations(0, pending.size());
        while (!pending.isEmpty()) pending.removeFirst().queued = false;
        var f = stack.peek();
        if (f == null) {
            done = true;
            return;
        }
        if (f.first == f.order.length) {
            stack.pop();
            release(768L + 4L * n);
            return;
        }
        budget.wordOperations(0, n);
        System.arraycopy(f.saved, 0, mask, 0, n);
        remaining = f.free;
        stale = true;
        conflict = false;
        conflicts++;
        assign(f);
    }

    public boolean step() {
        if (paused || closed || done) return true;
        try (var ignored = meter.enter(budget)) {
            budget.checkpoint();
            if (room() <= 0) return done = true;
            if (at < source.size())
                compile(at++);
            else if (!initialized)
                setup();
            else if (band != null && nextBandRow <= count)
                prepass();
            else if (band != null && conflict) {
                // Only a root propagation conflict excludes subintervals.
                // A failed decision drops the guess and restores every
                // domain before the ordinary search begins.
                if (bandDecisions != 0 || !band.choose(true)) dropBand();
                rebuild(band != null);
            } else if (band != null && pending.isEmpty() && bandDecisions == 0 && filtered < remaining) {
                // If even propagation over the whole band removes fewer
                // than one option per open column, resume the full model
                // without paying for a long second descent.
                dropBand();
                rebuild(false);
            } else if (conflict)
                backtrack();
            else if (!pending.isEmpty())
                propagate(pending.removeFirst());
            else
                choose();
            if (!done) paused = work() >= limit;
            return paused || done;
        } catch (ArithmeticException unavailable) {
            return done = true;
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }
    public boolean matches(List<Constraint> rows, BigInteger[] lower, BigInteger[] upper) {
        return source.equals(rows) && Arrays.equals(lo, lower) && Arrays.equals(hi, upper);
    }
    public long work() { return meter.search(); }
    public boolean paused() { return paused; }
    public long progress() { return (long) at + certified + depth + (long) sqrt(conflicts); }
    public BigInteger[] counts() { return result; }
    public void resume(long quantum) {
        if (done || closed || !paused) throw new IllegalStateException();
        try {
            limit = CountContinuation.deadline(work(), quantum, budget);
            paused = false;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }
    public void close() {
        if (closed) return;
        closed = true;
        budget.release(memory);
        memory = 0;
    }
}
