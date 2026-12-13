// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;

/**
 * Recover a joint integer point from inconsistent marginal modes. All choices
 * live in temporary domains. A failed choice has no bearing on the DFS tree.
 */
final class CountMessageRounding {
    private final CountMessageSearch.Factor[] factors;
    private final int[][] incident;
    private final int[] queue, trial, scored, preferred;
    private final boolean[] queued;
    private final double[] margin;
    private final long[][] layers;
    private final PlanningBudget budget;
    private int head, count;

    CountMessageRounding(CountMessageSearch.Factor[] factors, int variables,
                         int maxTerms, int maxWords, PlanningBudget budget) {
        this.factors = factors;
        this.budget = budget;
        layers = new long[maxTerms + 1][maxWords];
        incident = new int[variables][];
        trial = new int[variables];
        scored = new int[variables];
        preferred = new int[variables];
        margin = new double[variables];
        queue = new int[factors.length];
        queued = new boolean[factors.length];
        budget.charge(variables + factors.length);
        for (var f : factors) {
            budget.charge(2L * f.ids.length);
            for (int i : f.ids) trial[i]++;
        }
        for (int i = 0; i < variables; i++) incident[i] = new int[trial[i]];
        for (int r = 0; r < factors.length; r++)
            for (int i : factors[r].ids) incident[i][--trial[i]] = r;
    }

    void begin(int[] domains) {
        budget.charge(2L * domains.length + queued.length);
        System.arraycopy(domains, 0, trial, 0, domains.length);
        Arrays.fill(scored, 0);
        Arrays.fill(queued, false);
        head = count = 0;
    }

    // The row just filtered already supports every value left on its edges.
    private void enqueue(int i, int except) {
        budget.charge(incident[i].length);
        for (int r : incident[i]) if (r != except && !queued[r]) {
            queue[(head + count++) % queue.length] = r;
            queued[r] = true;
        }
    }

    // Conditional margin between the two most likely remaining values.
    // An underflow or a tie changes only the order of this one proposal.
    private void score(int i, double[] belief) {
        int mask = scored[i] = trial[i];
        budget.charge(3L * Integer.bitCount(mask));
        double best = -1, second = 0, sum = 0;
        for (int bits = mask; bits != 0; bits &= bits - 1) {
            int v = Integer.numberOfTrailingZeros(bits);
            double p = belief[v];
            sum += p;
            if (p > best) {
                second = Math.max(0, best);
                best = p;
                preferred[i] = v;
            } else second = Math.max(second, p);
        }
        margin[i] = sum > 0 ? (best - second) / sum : 0;
    }

    /** One changed row or one decision per slice. A negative result discards this trial only. */
    int step(double[][] belief, long[] scratch) {
        if (count > 0) {
            int r = queue[head];
            head = (head + 1) % queue.length;
            count--;
            queued[r] = false;
            var f = factors[r];
            int change = f.paths.trial(trial, scratch, layers, budget);
            if (change < 0) return -1;
            if (change > 0) {
                budget.charge(f.ids.length);
                for (int i : f.ids) if (scored[i] != trial[i]) {
                    if (Integer.bitCount(trial[i]) > 1) score(i, belief[i]);
                    else scored[i] = trial[i];
                    enqueue(i, r);
                }
            }
            return 0;
        }
        budget.charge(trial.length);
        int at = -1;
        for (int i = 0; i < trial.length; i++) {
            if (Integer.bitCount(trial[i]) == 1) {
                scored[i] = trial[i];
                continue;
            }
            if (scored[i] != trial[i]) score(i, belief[i]);
            if (at < 0 || margin[i] > margin[at]) at = i;
        }
        if (at < 0) return 1;
        scored[at] = trial[at] = 1 << preferred[at];
        enqueue(at, -1);
        return 0;
    }

    int value(int i) { return Integer.numberOfTrailingZeros(trial[i]); }
}
