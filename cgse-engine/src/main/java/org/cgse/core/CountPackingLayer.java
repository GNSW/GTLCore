// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/**
 * Shared arithmetic for restricted Boolean decision diagrams. All floating point
 * values are ranks only. In particular discarding a prefix never proves a cut.
 */
final class CountPackingLayer {
    static final int WIDTH = 512, BLOCK = 6;

    // Store H w and w' H w before adding the undecided column to the covariance.
    static double project(double[][] inverse, double[] w, double[] direction) {
        double level = 0;
        for (int r = 0; r < w.length; r++) {
            double sum = 0;
            for (int l = 0; l < w.length; l++) sum += w[l] * inverse[r][l];
            direction[r] = sum;
            level += sum * w[r];
        }
        return level;
    }

    // (H^-1 + v w w')^-1 = H - v/(1 + v w'Hw) (Hw) (Hw)'.
    static double include(double[][] inverse, double[] direction, double variance, double level) {
        double weight = variance / (1 + level * variance);
        for (int r = 0; r < inverse.length; r++) {
            double gain = direction[r] * weight;
            for (int l = 0; l <= r; l++) {
                double entry = inverse[r][l] - gain * direction[l];
                inverse[l][r] = inverse[r][l] = entry;
            }
        }
        return weight;
    }

    // One partition per atom. The complete state is local to the diagram.
    private int start, end;
    int comparisons, scans;

    void reset(int children) { start = 0; end = children - 1; }
    int span() { return end - start + 1; }

    boolean select(double[] score, int[] position, int width) {
        int l = start, r = end;
        double pivot = score[position[(start + end) >>> 1]];
        scans = 0;
        while (l <= r) {
            while (score[position[l]] < pivot) l++;
            while (score[position[r]] > pivot) r--;
            if (l <= r) {
                int id = position[l];
                position[l++] = position[r];
                position[r--] = id;
                scans += 4;
            }
        }
        comparisons = l - start + end - r + 1;
        scans += 2 * comparisons;
        if (width <= r) end = r;
        else if (width >= l) start = l;
        else return true;
        return start >= end;
    }
}
