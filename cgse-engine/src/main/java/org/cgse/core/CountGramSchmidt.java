// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;

/** Exact Gram factors from integer inner products, one prefix at a time. */
final class CountGramSchmidt {
    private final List<BigInteger[]> basis;
    private final Runnable charge;
    private final ExactRational[][] mu;
    private final ExactRational[] norms;
    private final long[][] support, factorSupport;
    private int row, column, indexed, refresh;
    private final List<long[]> knownSupport;
    private boolean dependent;

    CountGramSchmidt(List<BigInteger[]> basis, Runnable charge) {
        this(basis, null, charge);
    }

    CountGramSchmidt(List<BigInteger[]> basis, List<long[]> knownSupport, Runnable charge) {
        this.basis = basis;
        this.charge = charge;
        mu = new ExactRational[basis.size()][basis.size()];
        norms = new ExactRational[basis.size()];
        // The owner may reduce a completed prefix between projections.
        // Refresh only its changed rows before projecting the next vector.
        this.knownSupport = knownSupport;
        refresh = basis.size();
        if (knownSupport == null) support = new long[basis.size()][];
        else {
            support = knownSupport.toArray(long[][]::new);
            indexed = basis.size();
        }
        factorSupport = new long[basis.size()][(basis.size() + 63) >>> 6];
    }

    /** Each completed projection is retained; local scheduling cannot restart a row. */
    boolean step() {
        if (dependent || row == basis.size()) return true;
        // Charge and retain one support scan at a time. Sparse exact bases can
        // contain many untouched unit columns between dense eliminated ones.
        if (indexed < basis.size()) {
            BigInteger[] vector = basis.get(indexed);
            long[] indices = new long[(vector.length + 63) >>> 6];
            for (int i = 0; i < vector.length; i++) {
                charge.run();
                if (vector[i].signum() != 0) indices[i >>> 6] |= 1L << (i & 63);
            }
            support[indexed++] = indices;
            return false;
        }
        if (refresh < row) {
            int i = refresh++;
            support[i] = knownSupport.get(i);
            Arrays.fill(factorSupport[i], 0);
            for (int j = 0; j < i; j++) {
                charge.run();
                if (mu[i][j].signum() != 0) factorSupport[i][j >>> 6] |= 1L << (j & 63);
            }
            if (refresh == row) refresh = basis.size();
            return false;
        }
        if (column == 0) Arrays.fill(mu[row], ExactRational.ZERO);
        BigInteger product = BigInteger.ZERO;
        BigInteger[] left = basis.get(row), right = basis.get(column);
        for (int w = 0; w < support[row].length; w++) {
            charge.run();
            for (long bits = support[row][w] & support[column][w]; bits != 0; bits &= bits - 1) {
                charge.run();
                int i = (w << 6) + Long.numberOfTrailingZeros(bits);
                product = product.add(left[i].multiply(right[i]));
            }
        }
        ExactRational value = ExactRational.of(product);
        // G = L D L^T. Only common nonzero factors contribute. An exact
        // cancellation must never introduce a support bit for later rows.
        for (int w = 0; (w << 6) < column; w++) {
            charge.run();
            for (long bits = factorSupport[row][w] & factorSupport[column][w]; bits != 0; bits &= bits - 1) {
                charge.run();
                int i = (w << 6) + Long.numberOfTrailingZeros(bits);
                value = value.subtract(mu[row][i].multiply(mu[column][i]).multiply(norms[i]));
            }
        }
        if (column < row) {
            mu[row][column] = value.divide(norms[column]);
            if (mu[row][column].signum() != 0) factorSupport[row][column >>> 6] |= 1L << (column & 63);
            column++;
        } else {
            if (value.signum() <= 0) return dependent = true;
            norms[row++] = value;
            column = 0;
        }
        return row == basis.size();
    }

    /** The caller updates mu and norms exactly while reducing the prefix. */
    void changedFrom(int first) {
        if (column != 0 || knownSupport == null || first < 0 || first >= row)
            throw new IllegalStateException("Gram projection in progress or missing prefix");
        refresh = Math.min(first, refresh);
    }

    boolean dependent() { return dependent; }
    int completedRows() { return row; }
    ExactRational[][] mu() { return mu; }
    ExactRational[] norms() { return norms; }
}
