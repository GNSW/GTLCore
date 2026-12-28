// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import org.cgse.core.ExactLinearProgram.Constraint;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Iterator;
import java.util.List;
import java.util.function.LongConsumer;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/** Candidate declarations and their independent check use only original matrix coordinates. */
final class CountCarrierPrices {
    private CountCarrierPrices() {}

    static final class Verified {
        private final BitSet tight;
        private final boolean contradiction;

        private Verified(BitSet tight, boolean contradiction) {
            this.tight = tight;
            this.contradiction = contradiction;
        }

        boolean contradiction() { return contradiction; }
        boolean tight(int row) { return !contradiction && tight.get(row); }
    }

    /*
     * For Ax <= b and p >= 0, let g = A' p and d = b' p.  If the minimum
     * of g over the declared box equals d, then every positively priced
     * row must be tight. A larger minimum is referred to the proof engine.
     * This checker has no access to the producer's incidence graph.
     */
    static final class Check {
        private final List<Constraint> rows;
        private final BigInteger[] lo, hi, prices, g;
        private final BitSet positive;
        private final LongConsumer reserve;
        private int row, column;
        private BigInteger rhs = ZERO, minimum = ZERO;
        private Verified result;

        Check(List<Constraint> rows, BigInteger[] lo, BigInteger[] hi, BigInteger[] prices, LongConsumer reserve) {
            this.rows = rows;
            this.lo = lo;
            this.hi = hi;
            this.prices = prices;
            this.reserve = reserve;
            g = new BigInteger[lo.length];
            Arrays.fill(g, ZERO);
            positive = new BitSet(rows.size());
        }

        Verified result() { return result; }

        boolean step(PlanningBudget b) {
            if (prices == null || prices.length != rows.size() || lo.length != hi.length) return true;
            if (row < rows.size()) {
                b.check();
                int i = row++;
                var p = prices[i];
                if (p == null || p.signum() < 0) return true;
                if (p.signum() == 0) return false;
                var r = rows.get(i);
                positive.set(i);
                int bits = Math.addExact(p.bitLength(), r.upper().bitLength());
                reserve.accept((bits + 8L) / 8);
                b.operations(PlanningBudget.Operation.INTEGER, Math.max(bits, rhs.bitLength()), 2);
                rhs = rhs.add(p.multiply(r.upper()));
                for (var term : r.terms().entrySet()) {
                    int j = term.getKey();
                    if (j < 0 || j >= lo.length) return true;
                    bits = Math.addExact(p.bitLength(), term.getValue().bitLength());
                    reserve.accept((bits + 8L) / 8);
                    b.operations(PlanningBudget.Operation.INTEGER, Math.max(bits, g[j].bitLength()), 2);
                    g[j] = g[j].add(p.multiply(term.getValue()));
                }
                return false;
            }
            if (positive.isEmpty()) return true;
            if (column < g.length) {
                b.check();
                int j = column++;
                if (lo[j] == null || hi[j] != null && lo[j].compareTo(hi[j]) > 0) return true;
                if (g[j].signum() == 0) return false;
                var bound = g[j].signum() > 0 ? lo[j] : hi[j];
                if (bound == null) return true;
                int bits = Math.addExact(g[j].bitLength(), bound.bitLength());
                reserve.accept((bits + 8L) / 8);
                b.operations(PlanningBudget.Operation.INTEGER, Math.max(bits, minimum.bitLength()), 2);
                minimum = minimum.add(g[j].multiply(bound));
                return false;
            }
            int sign = minimum.compareTo(rhs);
            if (sign >= 0) result = new Verified(positive, sign > 0);
            return true;
        }
    }

    /** Unique disjoint signed cover. Ambiguity is an ordinary refusal. */
    static final class Cover {
        private final List<Constraint> rows;
        private final int n, sign;
        private final Verified required;
        private final int[] ids, count, xor, queue;
        private final boolean[] eliminated;
        private final int[][] incident;
        private int row, column, read, size, fill, covered;

        Cover(List<Constraint> rows, int n, int sign, Verified required) {
            this.rows = rows;
            this.n = n;
            this.sign = sign;
            this.required = required;
            ids = new int[n];
            Arrays.fill(ids, -1);
            count = new int[n];
            xor = new int[n];
            queue = new int[n];
            eliminated = new boolean[rows.size()];
            incident = new int[n][];
        }

        int[] result() { return covered == n ? ids : null; }

        boolean step(PlanningBudget b) {
            b.checkpoint();
            if (row < rows.size()) {
                int i = row++;
                var terms = rows.get(i).terms();
                b.check();
                if (required != null && !required.tight(i) || terms.isEmpty()) {
                    eliminated[i] = true;
                    return false;
                }
                for (BigInteger a : terms.values()) {
                    b.operation(PlanningBudget.Operation.SCAN, 0);
                    if (a.signum() != sign) {
                        eliminated[i] = true;
                        return false;
                    }
                }
                b.wordOperations(0, terms.size());
                for (int j : terms.keySet()) count[j]++;
                return false;
            }
            if (column < n) {
                b.operation(PlanningBudget.Operation.SCAN, 0);
                int j = column++;
                if (count[j] == 0) return true;
                if (count[j] == 1) queue[size++] = j;
                incident[j] = new int[count[j]];
                count[j] = 0;
                return false;
            }
            if (fill < rows.size()) {
                int i = fill++;
                if (eliminated[i]) return false;
                var terms = rows.get(i).terms();
                b.wordOperations(terms.size(), terms.size());
                for (int x : terms.keySet()) {
                    incident[x][count[x]++] = i;
                    xor[x] ^= i;
                }
                return false;
            }
            if (read == size) return true;
            int j = queue[read++];
            if (ids[j] >= 0) return false;
            if (count[j] != 1) return true;
            int chosen = xor[j];
            var vars = rows.get(chosen).terms().keySet();
            b.wordOperations(0, vars.size());
            for (int v : vars) {
                if (ids[v] >= 0) return true;
                ids[v] = chosen;
                covered++;
                for (int r : incident[v]) if (r != chosen && !eliminated[r]) {
                    eliminated[r] = true;
                    var terms = rows.get(r).terms().keySet();
                    b.wordOperations(terms.size(), terms.size());
                    for (int x : terms) {
                        xor[x] ^= r;
                        if (--count[x] == 1) queue[size++] = x;
                    }
                }
            }
            return false;
        }
    }

    /**
     * A column linking demand r and supply s gives
     * p[r] |a[r,j]| = p[s] |a[s,j]|. Propagate ratios along a spanning
     * forest, scale each component separately, and let Check audit every
     * original row and column, including all non-tree links.
     */
    static final class Estimate {
        private final List<Constraint> rows;
        private final int n;
        private final LongConsumer reserve;
        private Cover cover;
        private int[] negative, positive;
        private final BigInteger[] num, den, prices;
        private final int[] queue;
        private int read, size, scale, next;
        private int row;
        private Iterator<Integer> edge;
        private BigInteger multiple = ONE;
        private boolean ok;

        Estimate(List<Constraint> rows, int n, LongConsumer reserve) {
            this.rows = rows;
            this.n = n;
            this.reserve = reserve;
            cover = new Cover(rows, n, -1, null);
            queue = new int[rows.size()];
            num = new BigInteger[rows.size()];
            den = new BigInteger[rows.size()];
            prices = new BigInteger[rows.size()];
            Arrays.fill(prices, ZERO);
        }

        BigInteger[] result() { return ok ? prices : null; }
        int[] groups() { return negative; }

        boolean step(PlanningBudget b) {
            if (cover != null) {
                if (!cover.step(b)) return false;
                int[] ids = cover.result();
                if (ids == null) return true;
                if (negative == null) {
                    negative = ids;
                    cover = new Cover(rows, n, 1, null);
                } else {
                    positive = ids;
                    cover = null;
                }
                return false;
            }
            b.check();
            if (edge != null && edge.hasNext()) {
                int j = edge.next();
                int other = negative[j] == row ? positive[j] : negative[j];
                if (num[other] != null) return false;
                var a = rows.get(row).terms().get(j).abs();
                var c = rows.get(other).terms().get(j).abs();
                int bits = Math.max(Math.addExact(num[row].bitLength(), a.bitLength()),
                                    Math.addExact(den[row].bitLength(), c.bitLength()));
                reserve.accept(32L + (bits + 7L) / 4);
                b.operations(PlanningBudget.Operation.INTEGER, bits, 5);
                var top = num[row].multiply(a);
                var bottom = den[row].multiply(c);
                var divisor = top.gcd(bottom);
                num[other] = top.divide(divisor);
                den[other] = bottom.divide(divisor);
                if (!den[other].equals(ONE)) {
                    int width = Math.addExact(multiple.bitLength(), den[other].bitLength());
                    reserve.accept((width + 7L) / 8);
                    b.operations(PlanningBudget.Operation.INTEGER, width, 3);
                    multiple = multiple.divide(multiple.gcd(den[other])).multiply(den[other]);
                }
                queue[size++] = other;
            } else if (read < size) {
                row = queue[read++];
                edge = rows.get(row).terms().keySet().iterator();
            } else if (scale < size) {
                int i = queue[scale++];
                int bits = Math.addExact(multiple.bitLength(), num[i].bitLength());
                reserve.accept((bits + 7L) / 8);
                b.operations(PlanningBudget.Operation.INTEGER, bits, 2);
                prices[i] = num[i].multiply(multiple.divide(den[i]));
            } else if (next < n) {
                int start = positive[next++];
                if (num[start] == null) {
                    num[start] = den[start] = multiple = ONE;
                    queue[size++] = start;
                }
            } else {
                ok = true;
                return true;
            }
            return false;
        }
    }
}
