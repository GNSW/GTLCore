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
        final boolean optional, allowSurplus;
        // Common firing divisor and common consumption quantum at the
        // boundary. They propose a repeatable mix, never a restriction.
        BigInteger rhs, period, quantum;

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

    private final BitSet solveFor;
    private final PlanningBudget budget;
    private final TreeSet<Row> pending = new TreeSet<>(Comparator
            .comparingInt((Row r) -> !r.optional ? 0 : r.allowSurplus ? 2 : 1)
            .thenComparingInt(r -> r.terms.size()).thenComparingInt(r -> r.id));
    private final List<Set<Row>> columns;
    private final List<List<Row>> incidence;
    private final Deque<Row> history = new ArrayDeque<>();
    private final List<Integer> free = new ArrayList<>();
    private final List<Integer> suppliers = new ArrayList<>();
    private final BigInteger[] point;
    private enum Phase { BUILD, SELECT, PIVOT, NEXT, ADD, NORMALIZE, BACK, READ, SPLIT, COVER, PAY, DONE }
    private Phase phase = Phase.BUILD;
    private int rows, column, cursor;
    private long bytes;
    private boolean success;
    private Row pivot, row;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private BigInteger scale, multiplier, gcd, residual;
    private BatchCoverSearch cover;
    private BigInteger turn, unpaid, capacity, available;
    private boolean unit;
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
        if (!reserve(448)) return false;
        row = new Row(rows++, optional, rhs, allowSurplus);
        return true;
    }

    boolean add(int id, BigInteger coefficient) {
        if (coefficient.signum() == 0) return true;
        if (!reserve(320L + (coefficient.bitLength() >>> 3))) return false;
        if (columns.get(id) == null) columns.set(id, new LinkedHashSet<>());
        columns.get(id).add(row);
        if (row.terms.put(id, coefficient) != null) throw new IllegalArgumentException("duplicate term");
        return true;
    }

    private void enqueue() {
        if (!row.terms.isEmpty()) pending.add(row);
        // A dependent balance can leave excess output. All row
        // scalings are positive and all the pivots used to remove its
        // terms remain equalities. A positive residual still needs stock.
        else if (!row.optional && row.rhs.signum() != 0 &&
                (!row.allowSurplus || row.rhs.signum() > 0)) phase = Phase.DONE;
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
                    history.push(pivot);
                    terms = pivot.terms.entrySet().iterator();
                    column = -1;
                    phase = Phase.PIVOT;
                }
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

    private void select() {
        if (terms.hasNext()) {
            int id = terms.next().getKey();
            var index = columns.get(id);
            index.remove(pivot);
            if (solveFor != null && !solveFor.get(id)) return;
            if (solveFor == null && !pivot.optional && pivot.terms.size() > 1) {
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
        if (pivot.terms.size() == 1) {
            var qr = pivot.rhs.divideAndRemainder(pivot.terms.get(column));
            if (qr[0].signum() < 0 || qr[1].signum() != 0) {
                // A one-sided row with nonpositive RHS permits zero.
                // Leave the column to another pivot. Its eventual value
                // must still pass the caller's full material inequalities.
                if (!pivot.optional && (!pivot.allowSurplus || pivot.rhs.signum() > 0)) {
                    phase = Phase.DONE;
                    return;
                }
                history.pop();
                phase = Phase.SELECT;
                return;
            }
            // A fixed direction must already constrain other free
            // suppliers, even if it was eliminated before their pivot.
            point[column] = qr[0];
            history.pop();
            pivot.terms.put(column, ONE);
            pivot.rhs = qr[0];
        }
        phase = Phase.NEXT;
    }

    private void next() {
        var affected = columns.get(column);
        if (affected.isEmpty()) { phase = Phase.SELECT; return; }
        row = affected.iterator().next();
        pending.remove(row);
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
            var qr = residual.divideAndRemainder(row.terms.get(id));
            if (qr[0].signum() < 0 || qr[1].signum() != 0) { phase = Phase.DONE; return; }
            point[id] = qr[0];
            phase = Phase.BACK;
            return;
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
            phase = residual.signum() == 0 ? Phase.BACK : Phase.DONE;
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
                if (cover == null) cover = new BatchCoverSearch(capacity, budget, budget.availableBytes());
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

    private void finishCover() {
        if (cover != null) cover.close();
        cover = null;
        if (residual.signum() != 0 && !turn.equals(ONE)) {
            turn = ONE;
            residual = unpaid;
            startCover();
        } else phase = residual.signum() == 0 ? Phase.BACK : Phase.DONE;
    }

    @Override public void close() {
        if (cover != null) cover.close();
        cover = null;
        budget.release(bytes);
        bytes = 0;
    }
}
