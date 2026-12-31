// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Request-local neighborhood coverage and capacity coupling. These observations
 * choose service order only; they neither remove values nor certify a conflict. */
final class CountPackingSchedule {
    // A projection can propose at most one edit per column, and has
    // at most 2^ceil(f/2) distinct assignments per half. This is only
    // a service weight. It never rules out integer assignments.
    static int coverage(int columns, int fractional) {
        int bits = (fractional + 1) / 2;
        return bits >= Integer.SIZE - 1 ? columns : Math.min(columns, 1 << bits);
    }

    // Can one bit set represent all fractional assignments of a half?
    // Larger faces stay eligible. This only affects service and index shape.
    static boolean compact(int fractional) {
        return coverage(Integer.MAX_VALUE, fractional) <= Long.SIZE;
    }

    static boolean canRank(int columns, int fractional) {
        int free = (fractional + 1) / 2;
        return columns >= Long.SIZE && free > 0 && free < Long.SIZE / 2;
    }

    /** Ordinal-distance exchange on a full mask. A four-flip window can
     * spend every edit on LP rounding alone. Keep those choices free;
     * charge other changes by their one-based position in each price list.
     * This restriction guides discovery only. It cannot justify a cut. */
    enum Radius { LOCAL, SINGLE, COMPANION, WIDE }

    record Ranked(int radius, int points, int free, boolean interlaced, boolean fold) {
        Ranked interlace() { return new Ranked(radius, points, free, true, false); }
        // Each side pays the same ordinal ranks. Thue-Morse parity swaps
        // members of adjacent pairs at alternating dyadic scales: neither
        // parity nor any low bit can consistently monopolize one table.
        // The same free prefix appears on both sides.
        int left(int rank) {
            boolean swap = rank >= free && (fold ? (Integer.bitCount(rank) & 1) != 0 : interlaced && (rank & 2) != 0);
            return 2 * rank + (swap ? 0 : 1);
        }

        // A coarser second grid admits pairs separated by more slack
        // on one axis. Collisions still have to pass every row test.
        int splits() { return interlaced ? (free + 1) / 2 : free; }
    }

    static Ranked ranked(int columns, int fractional, PlanningBudget budget) {
        return ranked(columns, fractional, budget, Radius.WIDE);
    }

    static Ranked ranked(int columns, int fractional, PlanningBudget budget, Radius scan) {
        final int half = Long.SIZE / 2;
        int free = (fractional + 1) / 2;
        if (!canRank(columns, fractional)) return null;
        // Size the first index against the competing four-edit table.
        // Broader exchanges retain their own incremental cursors. No
        // unvisited assignments are excluded from the original model.
        long limit = switch (scan) {
            case LOCAL, SINGLE -> {
                long points = CountPackingExchange.combinations(half, 4, 0, budget);
                // On compact faces include the extra ranks that fit the
                // same power-of-two index. Storage is still paged on demand.
                yield scan == Radius.LOCAL && compact(fractional)
                        ? Long.highestOneBit(points - 1) << 1 : points;
            }
            default -> CountPackingCells.POINT_LIMIT;
        };
        // First include each singleton, then a companion at the lowest
        // paid rank, then any pair. Higher-order low ranks participate in
        // every pass. Only legal witnesses, never bounds, leave this scan.
        int maximum = switch (scan) {
            case SINGLE -> half;
            case COMPANION -> half + free + 1;
            case WIDE, LOCAL -> 2 * half - 1;
        };
        if ((1L << free) > limit) return null;
        long bytes = 64L + 8L * (maximum + 1);
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            // Coefficients of 2^free * product(1 + t^rank). At most
            // 2^32 assignments, even with an all-zero resource matrix.
            long[] byCost = new long[maximum + 1];
            byCost[0] = 1L << free;
            int end = 0;
            for (int rank = free + 1; rank <= half; rank++) {
                int last = Math.min(end, maximum - rank);
                budget.operations(PlanningBudget.Operation.INTEGER, 64, last + 1);
                for (int j = last; j >= 0; j--) byCost[j + rank] += byCost[j];
                end = Math.min(maximum, end + rank);
            }
            int radius = 0, points = (int) byCost[0];
            while (radius < end && points + byCost[radius + 1] <= limit)
                points += (int) byCost[++radius];
            budget.operations(PlanningBudget.Operation.SCAN, 0, radius + 1);
            boolean fold = scan == Radius.SINGLE && radius == half || scan == Radius.COMPANION;
            return radius > free ? new Ranked(radius, points, free, false, fold) : null;
        } finally {
            budget.release(bytes);
        }
    }

    record Expansion(boolean rotate, int leftPoints, int rightPoints) {}

    /** One extra ordinary change, concentrated on the streamed half. The
     * smaller combinatorial orientation is advice, never a restriction on
     * another frontier or an original-model proof. */
    static Expansion expansion(int size, long flexible, PlanningBudget budget) {
        if (size < 2 || size > Long.SIZE || flexible == 0 || size < Long.SIZE && (flexible >>> size) != 0) return null;
        int split = size / 2;
        long mask = -1L >>> (Long.SIZE - size), left = (1L << split) - 1;
        long rotated = ((flexible >>> split) | (flexible << (size - split))) & mask;
        int lf = Long.bitCount(flexible & left), rf = Long.bitCount(flexible >>> split);
        int rlf = Long.bitCount(rotated & left), rrf = Long.bitCount(rotated >>> split);
        int a = CountPackingExchange.combinations(split, 1, lf, budget);
        int b = CountPackingExchange.combinations(size - split, 4, rf, budget);
        int c = CountPackingExchange.combinations(split, 1, rlf, budget);
        int d = CountPackingExchange.combinations(size - split, 4, rrf, budget);
        boolean rotate = (long) c + d < (long) a + b;
        return rotate ? new Expansion(true, c, d) : new Expansion(false, a, b);
    }
}
