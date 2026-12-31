// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Repair two independent faces by solving for a pivot pair. Each side
 * streams edits around the supplied relaxation. Matching residues make
 * both missing counts integral, not necessarily feasible. Only exact
 * checks of the original rows can publish a point.
 */
final class CountLatticeRepair implements AutoCloseable {

    private record Key(BigInteger a, BigInteger b) {}
    private record Entry(long[] edits, BigInteger a, BigInteger b, Entry next) {}

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private BigInteger[] base, a, b, counts;
    private BigInteger determinant, modulus, rhsA, rhsB;
    private int first, second;
    private Side left, right, current;
    private Entry match;
    private long memory;
    private boolean complete;

    CountLatticeRepair(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                       ExactRational[] point, CountLatticeStructure.Face face,
                       PlanningBudget budget, CountLatticeStructure structure) {
        if (!structure.matches(rows, budget)) throw new IllegalArgumentException("Foreign lattice structure");
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        long bytes = structure.workspaceBytes(lower, upper);
        if (!budget.tryReserveSpare(bytes)) {
            complete = true;
            return;
        }
        memory = bytes;
        try {
            initialize(structure.equations(point, face), point);
        } catch (ExactRational.PrecisionLimit declined) {
            close();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void initialize(List<CountLatticeStructure.Equation> equations, ExactRational[] point) {
        int n = lower.length;
        base = new BigInteger[n];
        for (int i = 0; i < n; i++) {
            budget.check();
            base[i] = point[i].floor().max(lower[i]).min(upper[i]);
        }

        // Find a pivot on the first nonconstant row. Against this pivot
        // only columns in the union of the two supports can give rank two.
        // When the next row has no pivot entry its own support suffices.
        CountLatticeStructure.Equation x = null, y = null;
        for (var row : equations) {
            budget.check();
            if (x == null) {
                first = pivot(row, point);
                if (first >= 0) x = row;
            } else if (independent(x, row, point)) {
                y = row;
                break;
            }
        }
        if (y == null) {
            complete = true;
            return;
        }
        a = new BigInteger[n];
        b = new BigInteger[n];
        rhsA = x.upper().multiply(at(y, second)).subtract(y.upper().multiply(at(x, second)));
        rhsB = y.upper().multiply(at(x, first)).subtract(x.upper().multiply(at(y, first)));
        modulus = determinant.abs();
        BigInteger divisorA = modulus, divisorB = modulus;
        var l = new ArrayList<Integer>();
        var r = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            budget.check();
            if (i == first || i == second) continue;
            a[i] = at(x, i).multiply(at(y, second)).subtract(at(y, i).multiply(at(x, second)));
            b[i] = at(y, i).multiply(at(x, first)).subtract(at(x, i).multiply(at(y, first)));
            rhsA = rhsA.subtract(a[i].multiply(base[i]));
            rhsB = rhsB.subtract(b[i].multiply(base[i]));
            if (!lower[i].equals(upper[i])) {
                divisorA = divisorA.gcd(a[i]);
                divisorB = divisorB.gcd(b[i]);
                (l.size() <= r.size() ? l : r).add(i);
            }
        }
        // Fixed coordinates have already been substituted. If the
        // remaining edits cannot repair even one pivot, skip this face.
        if (rhsA.mod(divisorA).signum() != 0 || rhsB.mod(divisorB).signum() != 0) {
            complete = true;
            return;
        }
        left = new Side(l);
        right = new Side(r);
        current = left;
    }

    private int pivot(CountLatticeStructure.Equation row, ExactRational[] point) {
        int best = -1;
        for (int i : row.terms().keySet()) {
            budget.check();
            if (!lower[i].equals(upper[i]) && at(row, i).signum() != 0 &&
                    (best < 0 || point[best].integral() && !point[i].integral())) best = i;
        }
        return best;
    }

    private boolean independent(CountLatticeStructure.Equation x, CountLatticeStructure.Equation y,
                                ExactRational[] point) {
        second = -1;
        BigInteger pivot = at(y, first);
        for (int i : y.terms().keySet()) consider(x, y, point, i);
        if (pivot.signum() != 0 && second < 0)
            for (int i : x.terms().keySet()) if (!y.terms().containsKey(i)) consider(x, y, point, i);
        return second >= 0;
    }

    private void consider(CountLatticeStructure.Equation x, CountLatticeStructure.Equation y,
                          ExactRational[] point, int i) {
        budget.check();
        if (i == first || lower[i].equals(upper[i]) || second >= 0 &&
                (!point[second].integral() || point[i].integral())) return;
        var det = at(x, first).multiply(at(y, i)).subtract(at(x, i).multiply(at(y, first)));
        if (det.signum() != 0) {
            second = i;
            determinant = det;
        }
    }

    private static BigInteger at(CountLatticeStructure.Equation row, int i) {
        return row.terms().getOrDefault(i, BigInteger.ZERO);
    }

    private Key key(BigInteger x, BigInteger y) {
        return new Key(x.mod(modulus), y.mod(modulus));
    }

    // A digit orders legal values by distance from the base, with
    // positive edits first at a tie. Enumerate bounded compositions of
    // each total digit sum. No product of domain sizes is materialized.
    private final class Side {
        final int[] ids;
        final long[] edits, below, above, width;
        Map<Key, Entry> index = new HashMap<>();
        BigInteger sumA, sumB;
        long bytes;
        boolean started, done;

        Side(List<Integer> columns) {
            ids = columns.stream().mapToInt(Integer::intValue).toArray();
            edits = new long[ids.length];
            below = new long[ids.length];
            above = new long[ids.length];
            width = new long[ids.length];
            for (int k = 0; k < ids.length; k++) {
                budget.check();
                int i = ids[k];
                below[k] = distance(base[i], lower[i]);
                above[k] = distance(upper[i], base[i]);
                width[k] = distance(upper[i], lower[i]);
            }
        }

        // Reaching edit d requires at least d paid visits. A larger
        // distance cannot be addressed by a single request's work clock.
        private long distance(BigInteger high, BigInteger low) {
            return high.subtract(low).min(BigInteger.valueOf(Long.MAX_VALUE)).longValueExact();
        }

        private long shift(int k, long digit) {
            long both = Math.min(below[k], above[k]);
            if ((digit >>> 1) + (digit & 1) <= both)
                return (digit & 1) == 0 ? -(digit >>> 1) : (digit >>> 1) + 1;
            return below[k] > above[k] ? -(digit - both) : digit - both;
        }

        boolean advance() {
            if (!started) {
                started = true;
                return true;
            }
            long prefix = 0;
            for (int k = 0; k < ids.length; k++) {
                budget.check();
                if (prefix > 0 && edits[k] < width[k]) {
                    edits[k]++;
                    return fill(k, prefix - 1);
                }
                prefix += edits[k];
            }
            return prefix < Long.MAX_VALUE && fill(ids.length, prefix + 1);
        }

        private boolean fill(int length, long total) {
            for (int k = 0; k < length; k++) {
                budget.check();
                edits[k] = Math.min(width[k], total);
                total -= edits[k];
            }
            return total == 0;
        }

        void emit(Side other) {
            sumA = sumB = BigInteger.ZERO;
            for (int k = 0; k < ids.length; k++) {
                budget.check();
                if (edits[k] == 0) continue;
                var delta = BigInteger.valueOf(shift(k, edits[k]));
                sumA = sumA.add(a[ids[k]].multiply(delta));
                sumB = sumB.add(b[ids[k]].multiply(delta));
            }
            match = other.index.get(key(rhsA.subtract(sumA), rhsB.subtract(sumB)));
            if (other.done) return;
            long cost = 432L + 8L * ids.length + (sumA.bitLength() + (long) sumB.bitLength() + 14) / 8 +
                    (modulus.bitLength() + 7L) / 4;
            if (!budget.tryReserveSpare(cost)) {
                done = true;
                return;
            }
            bytes += cost;
            var residue = key(sumA, sumB);
            index.put(residue, new Entry(edits.clone(), sumA, sumB, index.get(residue)));
        }

        void apply(BigInteger[] values, long[] digits) {
            for (int k = 0; k < ids.length; k++) {
                budget.check();
                int i = ids[k];
                values[i] = base[i].add(BigInteger.valueOf(shift(k, digits[k])));
            }
        }

        void release() {
            if (bytes == 0) return;
            index = new HashMap<>();
            budget.release(bytes);
            bytes = 0;
        }
    }

    boolean step() {
        if (complete) return true;
        budget.check();
        var other = current == left ? right : left;
        if (match != null) {
            Entry next = match;
            match = next.next;
            var u = rhsA.subtract(current.sumA).subtract(next.a).divide(determinant);
            var v = rhsB.subtract(current.sumB).subtract(next.b).divide(determinant);
            if (u.compareTo(lower[first]) < 0 || u.compareTo(upper[first]) > 0 ||
                    v.compareTo(lower[second]) < 0 || v.compareTo(upper[second]) > 0) return false;
            budget.charge(base.length);
            var candidate = base.clone();
            candidate[first] = u;
            candidate[second] = v;
            current.apply(candidate, current.edits);
            other.apply(candidate, next.edits);
            for (var row : rows) if (!CountBounds.holds(row, candidate, budget)) return false;
            counts = candidate;
            return complete = true;
        }
        if (current.done && other.done || current.done && current.index.isEmpty()
                || other.done && other.index.isEmpty()) return complete = true;
        if (!other.done && current.started) {
            current = other;
            other = current == left ? right : left;
        }
        if (current.advance()) current.emit(other);
        else {
            current.done = true;
            // No future probes from this side can need the other index.
            other.release();
        }
        return false;
    }

    BigInteger[] counts() { return counts == null ? null : counts.clone(); }

    long cachedBytes() {
        return complete ? 0 : current.bytes + (match == null ? (current == left ? right : left).bytes : 0);
    }

    void trim(long request) {
        if (complete) return;
        var other = current == left ? right : left;
        if (match == null && other.bytes > current.bytes) other.release();
        if (budget.shortage(request) > 0) current.release();
        if (budget.shortage(request) > 0 && match == null && other.bytes != 0) other.release();
    }

    @Override public void close() {
        if (left != null) left.release();
        if (right != null) right.release();
        budget.release(memory);
        memory = 0;
        complete = true;
    }
}
