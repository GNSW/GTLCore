// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * A particular point and a sparse integer basis for its homogeneous directions.
 * The owner mutates this frame only between projections. A reduction step updates
 * the column order, supports and exact Gram factors together; the projected
 * basis can then serve several targets without repeating the factorization.
 */
final class CountLatticeBasis implements AutoCloseable {
    private static final ExactRational LOVASZ = new ExactRational(BigInteger.valueOf(3), BigInteger.valueOf(4));
    private final PlanningBudget budget;
    final List<BigInteger[]> columns = new ArrayList<>();
    final List<long[]> supports = new ArrayList<>();
    BigInteger[] point;
    ExactRational[][] mu;
    ExactRational[] norms;

    private CountGramSchmidt gram;
    private long factorBytes;
    private int factorRows;
    private int pivot, reductionColumn;
    private CountLatticePotential potential;
    private CountLatticePotential.Workspace potentialWorkspace;
    private int insertionFrom = -1, insertionTo;
    private boolean deep;
    private long progress;

    enum Status { REDUCING, READY, DECLINED }
    private Status status;

    CountLatticeBasis(PlanningBudget budget) { this.budget = budget; }

    void reset(BigInteger[] lower, BigInteger[] upper) {
        close();
        point = lower.clone();
        for (int i = 0; i < lower.length; i++) if (!lower[i].equals(upper[i])) {
            var column = new BigInteger[lower.length];
            Arrays.fill(column, BigInteger.ZERO);
            column[i] = BigInteger.ONE;
            var support = new long[(int) ((lower.length + 63L) / 64)];
            support[i >>> 6] = 1L << (i & 63);
            append(column, support);
        }
    }

    void append(BigInteger[] column, long[] support) {
        columns.add(column);
        supports.add(support);
    }

    void fixFirst(BigInteger q) {
        addMultiple(point, columns.remove(0), supports.remove(0), q);
    }

    // [a b] U = [g 0] for a unimodular integer matrix U.
    boolean transform(int j, BigInteger[] bezout, BigInteger reducedA, BigInteger reducedB) {
        boolean expanded = false;
        var u = columns.get(0);
        var v = columns.get(j);
        var us = supports.get(0);
        var vs = supports.get(j);
        for (int word = 0; word < us.length; word++) {
            charge();
            long union = us[word] | vs[word], leftBits = 0, rightBits = 0;
            while (union != 0) {
                charge();
                int bit = Long.numberOfTrailingZeros(union), i = (word << 6) + bit;
                union &= union - 1;
                // Read both old coordinates before overwriting either row.
                var left = bounded(u[i].multiply(bezout[1]).add(v[i].multiply(bezout[2])));
                var right = bounded(v[i].multiply(reducedA).subtract(u[i].multiply(reducedB)));
                u[i] = left;
                v[i] = right;
                if (left.signum() != 0) leftBits |= 1L << bit;
                if (right.signum() != 0) rightBits |= 1L << bit;
                expanded |= right.bitLength() > 128;
            }
            us[word] = leftBits;
            vs[word] = rightBits;
        }
        return expanded;
    }

    private void retainFactors(long bytes) {
        if (!budget.tryReserve(bytes)) throw new LocalLimit();
        factorBytes += bytes;
    }

    void releaseFactors() {
        status = null;
        gram = null;
        mu = null;
        norms = null;
        budget.release(factorBytes);
        factorBytes = 0;
        factorRows = 0;
    }

    void begin() {
        if (status != null) throw new IllegalStateException("Projection already active");
        status = Status.REDUCING;
        pivot = 1;
        reductionColumn = -1;
        int rank = columns.size();
        // Array references and support bitsets are allocated together. The
        // projected rational payload only grows with the completed prefix.
        retainFactors(128L * rank + 10L * rank * rank);
        gram = new CountGramSchmidt(columns, supports, this::charge);
        mu = gram.mu();
        norms = gram.norms();
    }

    void strengthen() {
        if (status != Status.READY) throw new IllegalStateException("Missing reduced basis");
        status = Status.REDUCING;
        deep = true;
        pivot = 1;
        reductionColumn = -1;
    }

    Status step() {
        if (status == null) throw new IllegalStateException("Missing projection");
        if (status != Status.REDUCING) return status;
        budget.checkpoint();
        if (gram != null) gramStep();
        else if (potential != null || insertionFrom >= 0) {
            if (!potentialStep()) return status = Status.DECLINED;
        } else if (pivot < columns.size()) reduce();
        else {
            closePotential();
            return status = Status.READY;
        }
        return Status.REDUCING;
    }

    long progress() { return progress; }

    /** One complete projection is a checkpoint: the next turn never repeats it. */
    private void gramStep() {
        int before = gram.completedRows();
        // The Lovasz test and size reduction at k depend only on rows
        // 0..k. Project the suffix onto the already reduced basis instead
        // of rewriting every future projection on each adjacent swap.
        if (pivot < before) {
            reduce();
            return;
        }
        if (before == factorRows) {
            // A 2048-bit numerator and denominator plus object headers.
            retainFactors(768L * (before + 1));
            factorRows++;
        }
        boolean done = gram.step();
        if (gram.dependent()) throw new LocalLimit();
        progress += gram.completedRows() - before;
        if (done) gram = null;
    }

    private void reduce() {
        int k = pivot;
        if (reductionColumn == -1) reductionColumn = k - 1;
        while (reductionColumn >= 0) {
            int j = reductionColumn--;
            charge();
            BigInteger q = nearestInteger(mu[k][j]);
            if (q.signum() != 0) {
                subtractBasis(k, j, q);
                ExactRational multiple = ExactRational.of(q);
                for (int i = 0; i < j; i++) {
                    charge();
                    mu[k][i] = mu[k][i].subtract(multiple.multiply(mu[j][i]));
                }
                mu[k][j] = mu[k][j].subtract(multiple);
                if (gram != null) gram.changedFrom(k);
                progress++;
            }
            // Reductions by columns before k-1 leave both the orthogonal
            // norms and mu[k][k-1] unchanged. Decide the swap now. If the
            // vector moves left, the next pivot reduces its shorter prefix.
            if (j == k - 1 && swapIfNeeded(k)) return;
            if (reductionColumn < 0) reductionColumn = -2;
            // Scan an already reduced prefix in one pass. Each coefficient
            // is still charged and at most one basis update happens per step.
            if (q.signum() != 0) return;
        }
        reductionColumn = -1;
        if (deep) {
            if (potentialWorkspace == null) potentialWorkspace = new CountLatticePotential.Workspace(norms, budget);
            potential = new CountLatticePotential(mu, norms, k, budget, potentialWorkspace);
        } else pivot++;
    }

    private boolean swapIfNeeded(int k) {
        ExactRational m = mu[k][k - 1];
        ExactRational square = m.multiply(m);
        if (norms[k].compareTo(LOVASZ.subtract(square).multiply(norms[k - 1])) >= 0) return false;
        swap(k, m, square);
        // Only a strict decrease in potential earns portfolio progress.
        progress++;
        reductionColumn = -1;
        pivot = Math.max(1, k - 1);
        return true;
    }

    private void swap(int k) {
        ExactRational m = mu[k][k - 1];
        ExactRational square = m.multiply(m);
        swap(k, m, square);
    }

    private void swap(int k, ExactRational m, ExactRational square) {
        ExactRational combined = norms[k].add(square.multiply(norms[k - 1]));
        ExactRational next = m.multiply(norms[k - 1]).divide(combined);
        norms[k] = norms[k].multiply(norms[k - 1]).divide(combined);
        norms[k - 1] = combined;
        // The strict lower triangle is the only populated part. Exchange
        // its common prefixes in O(1) and clear the old coefficient that
        // would otherwise land on the diagonal.
        charge();
        ExactRational[] previous = mu[k - 1];
        mu[k - 1] = mu[k];
        mu[k] = previous;
        mu[k - 1][k - 1] = ExactRational.ZERO;
        mu[k][k - 1] = next;
        if (gram != null) gram.changedFrom(k - 1);
        int projected = gram == null ? columns.size() : gram.completedRows();
        for (int i = k + 1; i < projected; i++) {
            charge();
            var value = mu[i][k];
            mu[i][k] = mu[i][k - 1].subtract(m.multiply(value));
            mu[i][k - 1] = value.add(next.multiply(mu[i][k]));
        }
        swapBasis(k, k - 1);
    }

    void swapBasis(int a, int b) {
        Collections.swap(columns, a, b);
        Collections.swap(supports, a, b);
    }

    void subtractBasis(int target, int source, BigInteger q) {
        var u = columns.get(target);
        var v = columns.get(source);
        var us = supports.get(target);
        var vs = supports.get(source);
        for (int word = 0; word < vs.length; word++) {
            charge();
            long remaining = vs[word];
            // Outside the source support the target is unchanged. In
            // particular, cancellation must clear the target's support bit.
            while (remaining != 0) {
                charge();
                int bit = Long.numberOfTrailingZeros(remaining), i = (word << 6) + bit;
                remaining &= remaining - 1;
                u[i] = bounded(u[i].subtract(q.multiply(v[i])));
                if (u[i].signum() == 0) us[word] &= ~(1L << bit);
                else us[word] |= 1L << bit;
            }
        }
    }

    // Only a workspace or precision refusal can end the stronger pass
    // early. In that case the current exact factors are still reusable.
    private boolean potentialStep() {
        if (insertionFrom >= 0) {
            // Adjacent factor updates are atomic, but a deep insertion can
            // yield between them. No scan sees its partially permuted columns.
            swap(insertionFrom--);
            if (insertionFrom == insertionTo) {
                insertionFrom = -1;
                pivot = Math.max(1, insertionTo);
                // Only the complete insertion has the certified potential
                // decrease; individual adjacent swaps need not improve it.
                progress++;
            }
            return true;
        }
        if (!potential.step()) return true;
        boolean declined = potential.declined();
        int target = potential.insertion();
        potential.close();
        potential = null;
        if (declined) {
            deep = false;
            closePotential();
            return false;
        }
        if (target < 0) pivot++;
        else {
            insertionFrom = pivot;
            insertionTo = target;
        }
        return true;
    }

    private void closePotential() {
        if (potential != null) potential.close();
        potential = null;
        if (potentialWorkspace != null) potentialWorkspace.close();
        potentialWorkspace = null;
    }

    private void addMultiple(BigInteger[] target, BigInteger[] source, long[] support, BigInteger q) {
        if (q.signum() == 0) return;
        for (int w = 0; w < support.length; w++) {
            charge();
            for (long bits = support[w]; bits != 0; bits &= bits - 1) {
                charge();
                int i = (w << 6) + Long.numberOfTrailingZeros(bits);
                target[i] = bounded(target[i].add(source[i].multiply(q)));
            }
        }
    }

    boolean projected() {
        return status == Status.READY || status == Status.DECLINED;
    }

    BigInteger[] nearest(ExactRational[] residual) {
        if (!projected()) throw new IllegalStateException("Unfinished lattice projection");
        var candidate = point.clone();
        // LLL keeps mu and squared norms exact as columns are changed. Compute
        // projections from this factorization, avoiding another Gram-Schmidt
        // pass merely to reconstruct stale orthogonal vectors for rounding.
        var projection = new ExactRational[columns.size()];
        for (int j = 0; j < columns.size(); j++) {
            ExactRational value = ExactRational.ZERO;
            var support = supports.get(j);
            for (int word = 0; word < support.length; word++) {
                charge();
                long remaining = support[word];
                while (remaining != 0) {
                    charge();
                    int i = (word << 6) + Long.numberOfTrailingZeros(remaining);
                    remaining &= remaining - 1;
                    value = value.add(residual[i].multiply(ExactRational.of(columns.get(j)[i])));
                }
            }
            for (int i = 0; i < j; i++) {
                charge();
                value = value.subtract(mu[j][i].multiply(projection[i]));
            }
            projection[j] = value;
        }
        for (int j = columns.size() - 1; j >= 0; j--) {
            var q = nearestInteger(projection[j].divide(norms[j]));
            if (q.signum() == 0) continue;
            addMultiple(candidate, columns.get(j), supports.get(j), q);
            ExactRational multiple = null;
            for (int i = 0; i < j; i++) {
                charge();
                if (multiple == null) multiple = ExactRational.of(q);
                projection[i] = projection[i].subtract(multiple.multiply(mu[j][i]).multiply(norms[i]));
            }
        }
        return candidate;
    }

    static BigInteger nearestInteger(ExactRational value) {
        // floor(n/d + 1/2), including negative ties. Most LLL projections
        // are already reduced, so avoid constructing a second rational.
        BigInteger n = value.numerator(), d = value.denominator();
        if (n.signum() == 0 || d.equals(BigInteger.ONE)) return n;
        int half = n.abs().shiftLeft(1).compareTo(d);
        if (half < 0 || half == 0 && n.signum() < 0) return BigInteger.ZERO;
        BigInteger[] qr = n.divideAndRemainder(d);
        int cmp = qr[1].abs().shiftLeft(1).compareTo(d);
        if (n.signum() > 0) return cmp >= 0 ? qr[0].add(BigInteger.ONE) : qr[0];
        return cmp > 0 ? qr[0].subtract(BigInteger.ONE) : qr[0];
    }

    static BigInteger bounded(BigInteger value) {
        if (value.bitLength() > 512) throw new LocalLimit();
        return value;
    }

    private void charge() {
        budget.check();
    }

    @Override public void close() {
        closePotential();
        releaseFactors();
        columns.clear();
        supports.clear();
        point = null;
        insertionFrom = -1;
        deep = false;
    }

    static final class LocalLimit extends RuntimeException {}
}
