// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

import org.cgse.core.CountMessageSearch.Factor;

/** Convolves one factor at a time, retaining its prefix and adjoint through
 * yields. A nonnegative return is one complete normalized edge message.
 * Damping and cursor advancement form a single checkpoint. */
final class CountMessagePass {
    enum Damping { PROBABILITY, LOGARITHMIC, SEQUENTIAL }
    private enum Stage { IDLE, CAVITY, FORWARD, SOURCE, REVERSE }
    private static final double SEQUENTIAL_WEIGHT = .95;
    private Stage stage = Stage.IDLE;
    private final PlanningBudget budget;
    private final int[] widths;
    private final double[][] prefix;
    final double[][] incoming;
    final double[] message;
    private double[] adjoint, nextAdjoint;
    private int term, value;

    CountMessagePass(int[] widths, int[] spans, int maxValues, PlanningBudget budget) {
        this.budget = budget;
        this.widths = widths;
        int arity = spans.length - 1;
        incoming = new double[arity][maxValues];
        prefix = new double[arity + 1][];
        for (int i = 0; i <= arity; ++i) prefix[i] = new double[spans[i]];
        adjoint = new double[spans[0]];
        nextAdjoint = new double[adjoint.length];
        message = new double[maxValues];
    }

    void collect(Factor f, double[][] logs, boolean logarithmic) {
        for (int k = 0; k < f.ids.length; k++) {
            budget.charge(f.messages[k].length);
            for (int v = 0; v < f.messages[k].length; v++) {
                if (!logarithmic)
                    f.logMessages[k][v] = StrictMath.log(Math.max(1e-100, f.messages[k][v]));
                logs[f.ids[k]][v] += f.logMessages[k][v];
            }
        }
    }

    boolean idle() { return stage == Stage.IDLE; }

    int step(Factor f, int[] masks, double[][] logs, double correction, Damping damping) {
        if (idle()) {
            term = value = 0;
            prefix[0][0] = 1;
            stage = Stage.CAVITY;
        }
        if (stage == Stage.CAVITY) {
            if (term == f.ids.length) {
                budget.charge(f.rhs - f.minimum + 1L);
                Arrays.fill(adjoint, f.minimum, f.rhs + 1, 1);
                term--; value = 0; stage = Stage.SOURCE; return -1;
            }
            int i = f.ids[term]; double maximum = -1e100;
            budget.charge(4L * (widths[i] + 1)); Arrays.fill(incoming[term], 0);
            for (int v = 0; v <= widths[i]; v++) if ((masks[i] & (1 << v)) != 0)
                maximum = Math.max(maximum, (1 + correction) * logs[i][v] - f.logMessages[term][v]);
            for (int v = 0; v <= widths[i]; v++) if ((masks[i] & (1 << v)) != 0)
                incoming[term][v] = StrictMath.exp(Math.max(-700, (1 + correction) * logs[i][v] -
                        f.logMessages[term][v] - maximum));
            normalize(incoming[term], widths[i] + 1);
            if (term != 0 && term + 1 < f.ids.length) f.paths.clear(term + 1, prefix[term + 1], budget);
            value = 0; stage = Stage.FORWARD; return -1;
        }
        if (stage == Stage.FORWARD) {
            int i = f.ids[term];
            // The reverse pass consumes the last input distribution and the
            // terminal interval directly. It never reads the final prefix.
            if (term + 1 == f.ids.length || value > widths[i]) { term++; stage = Stage.CAVITY; return -1; }
            if (term == 0) {
                // Only sum zero enters the first layer. Each supported value
                // writes its unique live cell. No other cells will be read.
                budget.charge(2L * Integer.bitCount(masks[i]));
                for (int bits = masks[i]; bits != 0; bits &= bits - 1) {
                    int v = Integer.numberOfTrailingZeros(bits);
                    prefix[1][f.paths.shift(0, v)] = incoming[0][v];
                }
                term++; stage = Stage.CAVITY; return -1;
            }
            value = f.paths.advance(term, value, incoming[term], prefix[term], prefix[term + 1], null, null, budget);
            return -1;
        }
        if (stage == Stage.SOURCE) {
            budget.charge(message.length);
            Arrays.fill(message, 0);
            // At either singleton boundary a term value determines both
            // endpoints. An interval has more than one terminal sum and
            // still needs the ordinary reverse pass on its last term.
            if (term == 0 || term + 1 == f.ids.length && f.rhs == f.minimum) {
                int mask = masks[f.ids[term]];
                budget.charge((term == 0 ? 1L : 3L) * Integer.bitCount(mask));
                for (int bits = mask; bits != 0; bits &= bits - 1) {
                    int v = Integer.numberOfTrailingZeros(bits);
                    int d = f.paths.shift(term, v);
                    if (term == 0) message[v] = adjoint[d];
                    else {
                        message[v] = prefix[term][f.rhs - d];
                        nextAdjoint[f.rhs - d] = incoming[term][v];
                    }
                }
                value = message.length; stage = Stage.REVERSE; return -1;
            }
            f.paths.clear(term, nextAdjoint, budget);
            value = 0; stage = Stage.REVERSE; return -1;
        }
        int i = f.ids[term];
        if (value <= widths[i]) {
            value = f.paths.advance(term, value, incoming[term], prefix[term], nextAdjoint, adjoint, message, budget);
            return -1;
        }
        normalize(message, widths[i] + 1); budget.charge(widths[i] + 1L);
        send(f, logs, damping);
        double[] swap = adjoint; adjoint = nextAdjoint; nextAdjoint = swap;
        stage = term == 0 ? Stage.IDLE : Stage.SOURCE;
        return term--;
    }

    private void send(Factor f, double[][] logs, Damping damping) {
        int i = f.ids[term];
        if (damping != Damping.PROBABILITY) {
            boolean sequential = damping == Damping.SEQUENTIAL;
            // Geometric damping in log coordinates. Per-edge normalizers
            // cancel in both cavity and marginal normalization.
            budget.charge(widths[i] + 1L);
            double[] log = f.logMessages[term];
            // One edge changes the log marginal by exactly its message
            // difference. Later factors in this sweep see the change and
            // no second pass over all edges is necessary.
            if (sequential) budget.charge(widths[i] + 1L);
            for (int v = 0; v <= widths[i]; v++) {
                double old = log[v], fresh = StrictMath.log(Math.max(1e-100, message[v]));
                if (sequential) {
                    log[v] = (1 - SEQUENTIAL_WEIGHT) * old + SEQUENTIAL_WEIGHT * fresh;
                    logs[i][v] += log[v] - old;
                } else log[v] = .35 * old + .65 * fresh;
            }
        } else {
            for (int v = 0; v <= widths[i]; v++) f.messages[term][v] = .35 * f.messages[term][v] + .65 * message[v];
        }
    }

    void normalize(double[] data, int length) {
        budget.charge(2L * length); double sum = 0;
        for (int v = 0; v < length; v++) sum += data[v];
        if (sum == 0 || !Double.isFinite(sum)) { Arrays.fill(data, 0, length, 1.0 / length); return; }
        for (int v = 0; v < length; v++) data[v] /= sum;
    }
}
