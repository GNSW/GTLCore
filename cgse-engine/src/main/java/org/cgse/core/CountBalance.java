// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Sparse candidate construction on the zero-surplus face. Material equalities
 * precede optional stock targets, so a stock target can only select a free
 * direction. Inconsistent targets are ignored. Neither the face nor the
 * chosen direction is necessary for a feasible integer solution.
 *
 * Each pivot removes a column from every remaining row using integer row
 * operations. Recover the counts backwards. Several still-free suppliers
 * can pay the same row by an exact mixture of their batch sizes. Never use a
 * failed reconstruction to prune any other search.
 */
final class CountBalance implements AutoCloseable {
    private static final class Row {
        final Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        final int id;
        int subject = -1;
        boolean upper, widening;
        // A demand was fixed at its lower bound in this substitution
        // chain. A hint for retrying the stock face, never a model cut.
        boolean fromDemand;
        final boolean optional, allowSurplus;
        // Common firing divisor and common consumption quantum at the
        // boundary. They propose a repeatable mix, never a restriction.
        BigInteger rhs, period, quantum;
        // Optional working-stock row. Try equality first. If it leaves a
        // fractional singleton, the other boundary spends this inventory.
        BigInteger reserve;

        boolean unfunded(BigInteger coefficient, BigInteger debt) {
            return optional && !allowSurplus && coefficient.signum() < 0 && debt.signum() > 0;
        }

        Row(int id, boolean optional, BigInteger rhs, boolean allowSurplus) {
            this.id = id;
            this.optional = optional;
            this.allowSurplus = allowSurplus;
            this.rhs = rhs;
            period = quantum = rhs.abs();
        }
    }

    /**
     * An affine elimination retains the triangular system. Columns outside
     * solveFor are parameters, including variables solved in earlier blocks.
     * Regular balance recovery instead chooses free suppliers and returns
     * a nonnegative integer point.
     */
    record Equation(int subject, BigInteger rhs, Map<Integer, BigInteger> terms) {}

    private boolean usedReserve, preferFloors, demandConflict;
    private boolean unspent, deferWidening;
    private final BitSet solveFor;
    private final PlanningBudget budget;
    // Among optional stock rows, eliminate the sparsest first. At
    // equal width let a raw bound spend stock before a transfer does.
    private final TreeSet<Row> pending = new TreeSet<>(Comparator
            .comparingInt((Row r) -> r.optional ? 2 : r.widening ? 1 : 0)
            .thenComparingInt(r -> r.terms.size())
            .thenComparingInt(r -> r.upper || (r.optional && r.allowSurplus) ? 1 : 0)
            .thenComparingInt(r -> r.id));
    private final List<Set<Row>> columns;
    private final List<List<Row>> incidence;
    private final Deque<Row> history = new ArrayDeque<>();
    private final List<Integer> free = new ArrayList<>();
    private final List<Integer> suppliers = new ArrayList<>();
    private final BigInteger[] point;
    private enum Phase { BUILD, SELECT, STOCK, PIVOT, NEXT, ADD, NORMALIZE, BACK, READ, SPLIT, COVER, PAY, DONE }
    private Phase phase = Phase.BUILD;
    private int rows, column, cursor;
    private long bytes;
    private boolean success;
    private Row pivot, row;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private BigInteger scale, multiplier, gcd, residual;
    private BatchCoverSearch cover;
    private long coverStarted = -1;
    private BigInteger turn, unpaid, capacity, available;
    private boolean unit, freeSupply;
    private Iterator<Row> sharing;
    private Row side;

    CountBalance(int size, PlanningBudget budget) {
        this(size, budget, null);
    }

    CountBalance(int size, PlanningBudget budget, BitSet solveFor) {
        this.budget = budget;
        this.solveFor = solveFor;
        if (reserve(1024L + size * (solveFor == null ? 384L : 192L))) {
            point = solveFor == null ? new BigInteger[size] : null;
            columns = new ArrayList<>(Collections.nCopies(size, null));
            incidence = solveFor == null ? new ArrayList<>(Collections.nCopies(size, null)) : null;
        } else {
            point = null;
            columns = null;
            incidence = null;
        }
    }

    private boolean reserve(long n) {
        if (phase == Phase.DONE || !budget.tryReserve(n)) {
            phase = Phase.DONE;
            return false;
        }
        bytes += n;
        return true;
    }

    // Caller charges the construction work one incidence at a time.
    boolean begin(boolean optional, BigInteger rhs) {
        return begin(optional, rhs, false);
    }

    boolean begin(boolean optional, BigInteger rhs, boolean allowSurplus) {
        return begin(optional, rhs, allowSurplus, null);
    }

    boolean begin(boolean optional, BigInteger rhs, boolean allowSurplus, BigInteger stock) {
        if (!reserve(stock == null ? 448 : 512)) return false;
        row = new Row(rows++, optional, rhs, allowSurplus);
        row.reserve = stock;
        return true;
    }

    void preferFloors(boolean unspentStock) {
        preferFloors = true;
        deferWidening = unspentStock;
    }

    boolean unspentStock() { return unspent; }

    boolean demandConflict() { return demandConflict; }

    boolean usedReserve() { return usedReserve; }

    boolean add(int id, BigInteger coefficient) {
        if (coefficient.signum() == 0) return true;
        if (!reserve(320L + (coefficient.bitLength() >>> 3))) return false;
        if (columns.get(id) == null) columns.set(id, new LinkedHashSet<>());
        columns.get(id).add(row);
        if (row.terms.put(id, coefficient) != null) throw new IllegalArgumentException("duplicate term");
        return true;
    }

    private void enqueue() {
        if (!row.terms.isEmpty()) {
            // After elimination, a sole negative coefficient places an
            // upper bound on this count. Try satisfying actual demands
            // before committing to consuming all available headroom.
            row.upper = preferFloors && row.allowSurplus && !row.optional && row.terms.size() == 1
                    && row.terms.values().iterator().next().signum() < 0;
            if (deferWidening) row.widening = widening();
            pending.add(row);
            return;
        }
        // A dependent balance can leave excess output. All row
        // scalings are positive and all the pivots used to remove its
        // terms remain equalities. A positive residual still needs stock.
        if (!row.optional && row.rhs.signum() != 0 && (!row.allowSurplus || row.rhs.signum() > 0)) {
            // Retry only if a nonzero substitution closed a balance
            // carrying a demand choice. Dropping a zero term alone
            // did not change the amount due.
            demandConflict = row.allowSurplus && row.fromDemand && pivot.rhs.signum() != 0;
            phase = Phase.DONE;
        }
    }

    // A homogeneous two-column material balance with positive net
    // output at equal counts need not be tight. Try the other pivots
    // first, leaving this row in the column index for substitution.
    private boolean widening() {
        if (!row.allowSurplus || row.optional || row.rhs.signum() != 0 || row.terms.size() != 2) return false;
        var pair = row.terms.values().iterator();
        return pair.next().add(pair.next()).signum() > 0;
    }

    void end() {
        if (phase != Phase.DONE) enqueue();
    }

    BigInteger[] point() { return success ? point : null; }

    /** Back substitution must consume the equations in reverse pivot order. */
    Equation takeEquation() {
        if (!success || solveFor == null || history.isEmpty()) return null;
        var next = history.pop();
        return new Equation(next.subject, next.rhs, next.terms);
    }

    // A residue graph pays just one row of the triangular system. When
    // that row alone has cost as much as all preceding work, offer a turn
    // to the joint model. Keep small covers and their traceback together.
    // The enclosing flow's local clock excludes work on other frontiers.
    boolean preferCounts(long service) {
        if (phase != Phase.COVER || !cover.enumerating()) return false;
        if (coverStarted < 0) coverStarted = service;
        return service - coverStarted >= coverStarted;
    }

    /** The owner supplies an existing, shared allowance for the proposal. */
    boolean step() { return step(32); }

    boolean step(int operations) {
        for (int i = 0; i < operations && phase != Phase.DONE; i++) {
            budget.check();
            switch (phase) {
                case BUILD, SELECT -> {
                    pivot = pending.pollFirst();
                    if (pivot == null) {
                        if (solveFor == null) phase = Phase.BACK;
                        else {
                            success = history.size() == solveFor.cardinality();
                            phase = Phase.DONE;
                        }
                        continue;
                    }
                    if (solveFor == null && pivot.terms.size() == 1) {
                        single();
                        continue;
                    }
                    choose();
                }
                case STOCK -> checkStock();
                case PIVOT -> select();
                case NEXT -> next();
                case ADD -> eliminate();
                case NORMALIZE -> normalize();
                case BACK -> {
                    if (history.isEmpty()) {
                        success = true;
                        phase = Phase.DONE;
                        continue;
                    }
                    row = history.pop();
                    residual = row.rhs;
                    terms = row.terms.entrySet().iterator();
                    unit = true;
                    freeSupply = false;
                    free.clear();
                    phase = Phase.READ;
                }
                case READ -> read();
                case SPLIT -> split();
                case COVER -> {
                    if (!cover.step()) continue;
                    if (!cover.complete()) { phase = Phase.DONE; continue; }
                    phase = Phase.PAY;
                    cursor = free.size();
                }
                case PAY -> pay();
                default -> throw new IllegalStateException();
            }
        }
        return phase == Phase.DONE;
    }

    private void choose() {
        history.push(pivot);
        terms = pivot.terms.entrySet().iterator();
        column = -1;
        phase = Phase.PIVOT;
    }

    // Retaining all intermediate stock would set x = capacity. Before
    // fixing it, check adjacent raw debits c*x + d*y = B. If no integer
    // y >= 0 could spend a positive balance, pivot the pair first. Both targets
    // are optional. Never infer infeasibility from a failed division.
    private void checkStock() {
        if (!sharing.hasNext()) {
            sharing = null;
            commitSingle(capacity);
            return;
        }
        var raw = sharing.next();
        if (!raw.optional || raw.allowSurplus || raw.terms.size() != 2) return;
        var pair = raw.terms.entrySet().iterator();
        var first = pair.next();
        var second = pair.next();
        if (first.getValue().signum() >= 0 || second.getValue().signum() >= 0) return;
        if (raw.rhs.signum() >= 0) {
            // Other consumers already used the whole opening. Spending
            // the buffer permits zero on this column, so take it now.
            sharing = null;
            usedReserve = true;
            commitSingle(ZERO);
            return;
        }
        var other = first.getKey() == column ? second : first;
        var rest = raw.rhs.subtract(raw.terms.get(column).multiply(capacity));
        if (rest.signum() <= 0 && rest.remainder(other.getValue()).signum() == 0) return;
        if (!pending.remove(raw)) return;
        pending.add(pivot);
        pivot = raw;
        sharing = null;
        choose();
    }

    private void select() {
        if (terms.hasNext()) {
            int id = terms.next().getKey();
            var index = columns.get(id);
            index.remove(pivot);
            if (solveFor != null && !solveFor.get(id)) return;
            if (solveFor == null && !pivot.optional) {
                if (incidence.get(id) == null) incidence.set(id, new ArrayList<>());
                incidence.get(id).add(pivot);
            }
            if (column < 0 || index.size() < columns.get(column).size() ||
                    index.size() == columns.get(column).size() &&
                            pivot.terms.get(id).abs().compareTo(pivot.terms.get(column).abs()) < 0) column = id;
            return;
        }
        if (solveFor != null) {
            pivot.subject = column;
            phase = column < 0 ? Phase.DONE : Phase.NEXT;
            return;
        }
        phase = Phase.NEXT;
    }

    // A singleton has no column choice, no history to unwind and no
    // free suppliers. Handle it without detaching a deferred bound.
    private void single() {
        var entry = pivot.terms.entrySet().iterator().next();
        column = entry.getKey();
        var a = entry.getValue();
        // This bound is already paid by every nonnegative count.
        // Fixing x = 0 here can starve a later share of the stock.
        if (deferWidening && pivot.allowSurplus && !pivot.optional && a.signum() > 0 && pivot.rhs.signum() == 0) {
            columns.get(column).remove(pivot);
            phase = Phase.SELECT;
            return;
        }
        // A preceding substitution may have already overdrawn a raw
        // port. Paying again cannot satisfy this row. Prefer a zero debit
        // just as at exact exhaustion. Mandatory rows and the credit proof
        // still decide whether the reconstructed proposal can be used.
        if (pivot.unfunded(a, pivot.rhs)) {
            commitSingle(ZERO);
            return;
        }
        var qr = pivot.rhs.divideAndRemainder(a);
        if (pivot.reserve != null && (qr[0].signum() < 0 || qr[1].signum() != 0)) {
            qr = pivot.rhs.subtract(pivot.reserve).divideAndRemainder(a);
            if (qr[0].signum() > 0 && qr[1].signum() == 0) usedReserve = true;
        }
        if (qr[0].signum() < 0 || qr[1].signum() != 0) {
            phase = Phase.SELECT;
            if (!pivot.optional) {
                if (!pivot.allowSurplus || pivot.rhs.signum() > 0 && a.signum() < 0) {
                    phase = Phase.DONE;
                    return;
                }
                // In a*x >= b with a,b positive, a fractional b/a
                // only rules out equality. Keep the row incident so
                // a later pivot is substituted into it. Requeue only
                // after a substitution, never poll it again unchanged.
                if (pivot.rhs.signum() > 0) return;
            }
            columns.get(column).remove(pivot);
            return;
        }
        // A fixed direction must already constrain other free
        // suppliers, even if it was eliminated before their pivot.
        if (pivot.reserve != null && pivot.reserve.equals(pivot.rhs) && qr[0].signum() > 0) {
            capacity = qr[0];
            sharing = columns.get(column).iterator();
            phase = Phase.STOCK;
            return;
        }
        if (preferFloors && pivot.allowSurplus && !pivot.optional && a.signum() > 0 && qr[0].signum() > 0)
            pivot.fromDemand = true;
        commitSingle(qr[0]);
    }

    private void commitSingle(BigInteger count) {
        columns.get(column).remove(pivot);
        point[column] = count;
        pivot.terms.put(column, ONE);
        pivot.rhs = count;
        phase = Phase.NEXT;
    }

    private void next() {
        var affected = columns.get(column);
        if (affected.isEmpty()) { phase = Phase.SELECT; return; }
        row = affected.iterator().next();
        pending.remove(row);
        row.fromDemand |= pivot.fromDemand;
        if (solveFor == null && pivot.terms.size() == 1) {
            var a = row.terms.remove(column);
            if (pivot.rhs.signum() != 0) {
                row.period = row.period.gcd(pivot.rhs);
                row.quantum = row.quantum.gcd(a);
                row.rhs = row.rhs.subtract(a.multiply(pivot.rhs));
            }
            affected.remove(row);
            enqueue();
            return;
        }
        BigInteger a = pivot.terms.get(column), b = row.terms.get(column);
        var common = a.gcd(b);
        scale = a.divide(common);
        multiplier = b.divide(common);
        if (scale.signum() < 0) {
            scale = scale.negate();
            multiplier = multiplier.negate();
        }
        row.rhs = row.rhs.multiply(scale).subtract(pivot.rhs.multiply(multiplier));
        if (row.reserve != null && !scale.equals(ONE)) {
            row.reserve = row.reserve.multiply(scale);
            if (row.reserve.bitLength() > 256 && !reserve(row.reserve.bitLength() >>> 3)) return;
        }
        if (solveFor == null) row.period = row.period.gcd(pivot.period);
        else if (row.rhs.bitLength() > 256 && !reserve(row.rhs.bitLength() >>> 3)) return;
        gcd = row.quantum = row.rhs.abs();
        terms = pivot.terms.entrySet().iterator();
        phase = Phase.ADD;
    }

    // Fuse scaling and subtraction on the pivot support. Only the
    // untouched terms can still need scaling. With a unit pivot and
    // primitive partial row, all their coefficients are already final.
    private void eliminate() {
        if (!terms.hasNext()) {
            if (row.terms.isEmpty() || gcd.equals(ONE) && scale.equals(ONE)) {
                phase = Phase.NEXT;
                enqueue();
            } else {
                terms = row.terms.entrySet().iterator();
                phase = Phase.NORMALIZE;
            }
            return;
        }
        var term = terms.next();
        int id = term.getKey();
        var old = row.terms.get(id);
        var base = old == null ? ZERO : scale.equals(ONE) ? old : old.multiply(scale);
        var x = base.subtract(term.getValue().multiply(multiplier));
        if (x.signum() == 0) {
            row.terms.remove(id);
            columns.get(id).remove(row);
        } else {
            if (!gcd.equals(ONE)) gcd = gcd.gcd(x);
            if (old == null) add(id, x);
            else {
                row.terms.put(id, x);
                if (x.bitLength() > 256) reserve(x.bitLength() >>> 3);
            }
        }
    }

    private void normalize() {
        if (terms.hasNext()) {
            var t = terms.next();
            if (scale != null) {
                if (pivot.terms.containsKey(t.getKey())) return;
                var v = t.getValue();
                if (!scale.equals(ONE)) {
                    v = v.multiply(scale);
                    if (v.bitLength() > 256) reserve(v.bitLength() >>> 3);
                    t.setValue(v);
                }
                if (!gcd.equals(ONE)) gcd = gcd.gcd(v);
            } else t.setValue(t.getValue().divide(gcd));
        } else if (scale != null && gcd.compareTo(ONE) > 0) {
            row.rhs = row.rhs.divide(gcd);
            // At an integral point g*y >= g*b - r iff y >= b - floor(r/g).
            if (row.reserve != null) row.reserve = CheckedAmounts.quotient(row.reserve, gcd);
            row.quantum = row.rhs.abs();
            scale = null;
            terms = row.terms.entrySet().iterator();
        } else {
            phase = Phase.NEXT;
            enqueue();
        }
    }

    private void read() {
        if (terms.hasNext()) {
            var t = terms.next();
            var x = point[t.getKey()];
            if (x == null) {
                free.add(t.getKey());
                freeSupply |= t.getValue().signum() > 0;
                unit &= t.getValue().abs().equals(ONE);
            } else if (x.signum() > 0) {
                row.quantum = row.quantum.gcd(t.getValue());
                row.period = row.period.gcd(x);
                residual = residual.subtract(t.getValue().multiply(x));
            }
            return;
        }
        if (free.size() == 1) {
            int id = free.get(0);
            var a = row.terms.get(id);
            if (row.unfunded(a, residual)) {
                point[id] = ZERO;
                phase = Phase.BACK;
                return;
            }
            var qr = residual.divideAndRemainder(a);
            if (qr[0].signum() < 0 || qr[1].signum() != 0) { phase = Phase.DONE; return; }
            point[id] = qr[0];
            phase = Phase.BACK;
            return;
        }
        // With only negative free terms a positive residual cannot
        // be produced. Try the other endpoint of the stock interval:
        // sum of the free debits = reserve - residual. Full material
        // checking still follows this optional choice of face.
        if (!freeSupply && row.reserve != null && residual.signum() > 0 &&
                row.reserve.compareTo(residual) >= 0) {
            residual = residual.subtract(row.reserve);
            usedReserve = true;
        }
        if (unit) {
            cursor = 0;
            phase = Phase.SPLIT;
            return;
        }
        // A single pooled cover can be impossible to partition into
        // physical turns. Prefer a small exact cover for one turn. If
        // the local branch has a different rate from the final product,
        // infer its multiplicity from the known contributions to this row.
        turn = row.period.signum() == 0 ? ONE : residual.gcd(row.period).max(ONE);
        if (turn.equals(ONE) && row.quantum.signum() > 0 && residual.signum() != 0)
            turn = residual.abs().divide(row.quantum);
        unpaid = residual;
        startCover();
    }

    /**
     * Bound each unit share by the still unpaid incident rows. If a row
     * has any unassigned term of the opposite sign the row gives no cap.
     * A fully paid supplier may expose a new bound on the next one.
     * Each call advances at most one incidence or coefficient.
     */
    private void split() {
        if (cursor == free.size()) {
            // A failed split can leave a raw stock target unspent when
            // incident rows cap the consumers. Reuse the existing retry.
            unspent = row.optional && !row.allowSurplus && !freeSupply && residual.signum() < 0;
            finishRow();
            return;
        }
        int id = free.get(cursor);
        var coefficient = row.terms.get(id);
        if (sharing == null) {
            if (coefficient.signum() != residual.signum()) {
                point[id] = ZERO;
                cursor++;
                return;
            }
            capacity = residual.abs();
            var adjacent = incidence.get(id);
            sharing = adjacent == null ? Collections.emptyIterator() : adjacent.iterator();
        } else if (side != null) {
            var a = side.terms.get(id);
            if (terms.hasNext()) {
                var t = terms.next();
                if (t.getKey() == id) return;
                var x = point[t.getKey()];
                if (x != null) available = available.subtract(x.multiply(t.getValue()));
                else if (t.getValue().signum() != a.signum()) side = null;
            } else {
                capacity = capacity.min(available.divide(a)).max(ZERO);
                side = null;
            }
        } else if (sharing.hasNext() && capacity.signum() > 0) {
            var other = sharing.next();
            if (other == row) return;
            side = other;
            available = side.rhs;
            terms = side.terms.entrySet().iterator();
        } else {
            point[id] = capacity;
            residual = residual.subtract(capacity.multiply(coefficient));
            sharing = null;
            cursor++;
        }
    }

    private void startCover() {
        coverStarted = -1;
        suppliers.clear();
        capacity = residual.abs().divide(turn);
        gcd = ZERO;
        cursor = 0;
        phase = Phase.PAY;
    }

    private void pay() {
        if (cursor < free.size()) {
            int id = free.get(cursor++);
            point[id] = ZERO;
            var a = row.terms.get(id);
            // This proposal pays the entire row from suppliers of the
            // required sign. Oversized lots cannot participate in an exact
            // payment. Test divisibility after removing them, and retry
            // the unscaled demand if a per-period payment is impossible.
            if (a.signum() == residual.signum() && a.abs().compareTo(capacity) <= 0) {
                gcd = gcd.gcd(a);
                if (cover == null) cover = new BatchCoverSearch(capacity, budget);
                cover.add(a.abs(), a.abs());
                suppliers.add(id);
            }
        } else if (cover == null || !cover.complete() && capacity.remainder(gcd).signum() != 0) {
            finishCover();
        } else if (!cover.complete()) {
            phase = Phase.COVER;
        } else if (cursor < free.size() + suppliers.size()) {
            int i = cursor++ - free.size(), id = suppliers.get(i);
            point[id] = cover.count(i).multiply(turn);
            residual = residual.subtract(point[id].multiply(row.terms.get(id)));
        } else finishCover();
    }

    private void finishRow() {
        // All remaining raw terms would add to a debit. The original
        // unprojected row will be priced with the exact opening stock.
        boolean shortage = row.optional && !row.allowSurplus && residual.signum() > 0 && !freeSupply;
        phase = residual.signum() == 0 || shortage ? Phase.BACK : Phase.DONE;
    }

    private void finishCover() {
        if (cover != null) cover.close();
        cover = null;
        if (residual.signum() != 0 && !turn.equals(ONE)) {
            turn = ONE;
            residual = unpaid;
            startCover();
        } else finishRow();
    }

    @Override public void close() {
        if (cover != null) cover.close();
        cover = null;
        budget.release(bytes);
        bytes = 0;
    }
}
