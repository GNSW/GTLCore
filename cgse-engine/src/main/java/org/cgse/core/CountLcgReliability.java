// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Per-request propagation pseudocosts. Observations affect ordering only. */
final class CountLcgReliability implements AutoCloseable {

    private final PlanningBudget budget;
    private final Runnable charge;
    private final double[][] mean, deviation;
    private final int[][] samples;
    private long memory, observations, reliableChoices;

    CountLcgReliability(int n, PlanningBudget budget, Runnable charge) {
        this.budget = budget;
        this.charge = charge;
        long bytes = 256L + 192L * n;
        if (!budget.tryReserve(bytes)) {
            mean = deviation = null;
            samples = null;
            return;
        }
        memory = bytes;
        try {
            mean = new double[n][2];
            deviation = new double[n][2];
            samples = new int[n][2];
        } catch (RuntimeException | Error failed) {
            budget.release(memory);
            memory = 0;
            throw failed;
        }
    }

    void observe(int id, boolean up, double point, int implications, boolean conflict) {
        if (mean == null) return;
        charge.run();
        int side = up ? 1 : 0;
        double distance = distance(point, up);
        // A conflict earns one closed branch, not an invented objective bound.
        double value = (1 + Math.max(0, implications) + (conflict ? Math.sqrt(mean.length) : 0)) / distance;
        int count = Math.min(31, samples[id][side]);
        double old = mean[id][side];
        mean[id][side] = old + (value - old) / (count + 1);
        deviation[id][side] += ((value - old) * (value - mean[id][side]) - deviation[id][side]) / (count + 1);
        samples[id][side] = count + 1;
        observations++;
    }

    private boolean reliable(int id) {
        if (mean == null) return false;
        for (int side = 0; side < 2; side++) {
            int n = samples[id][side];
            if (n < 3 || n < 8 && Math.sqrt(Math.max(0, deviation[id][side]) / n) > mean[id][side]) return false;
        }
        return true;
    }

    double factor(int id, int baseline, double[] point) {
        if (!reliable(id) || !reliable(baseline)) return 1;
        charge.run();
        double a = score(id, point[id], -3), b = score(baseline, point[baseline], 3);
        // Promote only when the estimated gain intervals separate. The old
        // ordering wins noisy or tied estimates, even after many observations.
        return Math.max(1, Math.min(1.25, Math.sqrt(a / Math.max(1e-9, b))));
    }

    private double score(int id, double point, int errors) {
        double down = Math.max(0, mean[id][0] + errors * Math.sqrt(Math.max(0, deviation[id][0]) / samples[id][0])) * distance(point, false);
        double up = Math.max(0, mean[id][1] + errors * Math.sqrt(Math.max(0, deviation[id][1]) / samples[id][1])) * distance(point, true);
        return Math.min(down, up) + 0.125 * Math.max(down, up);
    }

    void chosen(int chosen, int baseline) {
        if (chosen != baseline) reliableChoices++;
    }

    private static double distance(double point, boolean up) {
        if (!Double.isFinite(point)) return 0.5;
        return Math.max(0.05, Math.min(1, up ? 1 - point : point));
    }

    String diagnostic() {
        return "observations=" + observations + "; choices=" + reliableChoices;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
