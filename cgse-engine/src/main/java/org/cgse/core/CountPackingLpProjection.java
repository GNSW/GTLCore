// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Arrays;

/**
 * One Boolean projection. The scaled parent basis and the integer price
 * products belong to this exact matrix and objective. Only the products
 * can be reused between fixed boxes, never the inferred literals.
 */
final class CountPackingLpProjection implements AutoCloseable {
    /** Borrowed only during construction. Identity binds the basis proposal to
     * its paid projection and request; it is never a shared cut or proof. */
    record Root(long[][] rows, long[] bounds, PlanningBudget budget,
                double[][] tableau, double[] point, double[] cost, int[] basis,
                double[] scales, double objectiveScale, int[] free, boolean[] seed) {}

    record Box(long fixed, long ones) {}

    // The shared packing representation leaves sign and carry
    // headroom for differences of activities across siblings.
    private static final long MAGNITUDE_LIMIT = 1L << 60;
    private static final BigInteger PRICE_SCALE = BigInteger.valueOf(65536);
    private final long[][] rows, capacity;
    private final long[] bounds, rhs, profit;
    private final long target, objectiveMagnitude;
    final PlanningBudget budget;
    final int n, m, total;
    final double[] scales;
    final double objectiveScale;
    private final Frame[] frames;
    private final long[] priceWeights, reducedCosts, rowMagnitudes;
    private final BigInteger[] weights, exactReducedCosts;
    private long weightedRhs;
    long priceBuilds, priceReuses;
    private BigInteger exactWeightedRhs;
    private int certificate;
    private long memory;
    final boolean empty;
    long narrowBounds, wideBounds;

    static final class Frame extends CountPackingTableau {
        long fixed, ones;
        int branch = -1, turn;
        boolean first;

        Frame(int n, int m, PlanningBudget budget) { super(n, m, budget); }

        static long bytes(int n, int m) {
            // Tableau rows, primitive work arrays, ordered basis and cycle anchor.
            long width = n + (long) m, overhead = 512 + 24 * width + 48L * m;
            return m > (Long.MAX_VALUE - overhead) / (8 * width)
                ? Long.MAX_VALUE : overhead + 8 * width * m;
        }
    }

    static CountPackingLpProjection create(long[][] rows, long[] bounds, PlanningBudget budget) {
        if (rows.length == 0 || rows.length != bounds.length) return null;
        int n = rows[0].length;
        if (n < 1 || n > 64) return null;
        int demand = -1, capacities = 0;
        for (int r = 0; r < rows.length; r++) {
            if (rows[r].length != n || bounds[r] <= -MAGNITUDE_LIMIT || bounds[r] >= MAGNITUDE_LIMIT) return null;
            long magnitude = Math.abs(bounds[r]);
            boolean positive = false, negative = false;
            for (long value : rows[r]) {
                budget.check();
                if (value <= -MAGNITUDE_LIMIT || value >= MAGNITUDE_LIMIT) return null;
                long absolute = Math.abs(value);
                if (absolute >= MAGNITUDE_LIMIT - magnitude) return null;
                magnitude += absolute;
                positive |= value > 0; negative |= value < 0;
            }
            if (negative && !positive && demand < 0) demand = r;
            else if (positive && !negative) capacities++;
        }
        if (demand < 0 || capacities == 0) return null;
        // Retain only the root, exact products and the frame index. Every
        // deeper basis must earn its own space when the first child arrives.
        if (capacities > Integer.MAX_VALUE - n - 8) return null;
        long products = 2048L + 160L * (n + capacities);
        long root = Frame.bytes(n, capacities);
        if (root > Long.MAX_VALUE - products) return null;
        long bytes = products + root;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var result = new CountPackingLpProjection(rows, bounds, demand, capacities, budget, bytes);
            bytes = 0;
            return result;
        } finally { budget.release(bytes); }
    }

    private CountPackingLpProjection(long[][] rows, long[] bounds, int demand, int capacities,
                                     PlanningBudget budget, long memory) {
        this.rows = rows; this.bounds = bounds; this.budget = budget; this.memory = memory;
        n = rows[0].length; m = capacities; total = n + m;
        capacity = new long[m][]; rhs = new long[m]; profit = new long[n];
        scales = new double[m]; frames = new Frame[n + 1]; weights = new BigInteger[m];
        priceWeights = new long[m]; reducedCosts = new long[n]; rowMagnitudes = new long[m];
        exactReducedCosts = new BigInteger[n];
        long largest = 1, magnitude = Math.abs(bounds[demand]);
        for (int i = 0; i < n; i++) {
            profit[i] = -rows[demand][i]; largest = Math.max(largest, profit[i]); magnitude += profit[i];
        }
        objectiveMagnitude = magnitude <= Long.MAX_VALUE / 65536 ? magnitude * 65536 : -1;
        objectiveScale = largest; target = -bounds[demand];
        var root = frames[0] = new Frame(n, m, budget);
        for (int i = 0; i < n; i++) root.cost[i] = profit[i] / objectiveScale;
        int at = 0;
        for (int r = 0; r < rows.length; r++) {
            boolean positive = false, negative = false;
            for (long value : rows[r]) { budget.check(); positive |= value > 0; negative |= value < 0; }
            if (!positive || negative) continue;
            capacity[at] = rows[r]; rhs[at] = bounds[r];
            if (bounds[r] < 0) { empty = true; return; }
            long scale = 1; rowMagnitudes[at] = bounds[r];
            for (long value : rows[r]) { scale = Math.max(scale, value); rowMagnitudes[at] += value; }
            scales[at] = scale;
            budget.charge((total + 3L) / 4);
            for (int i = 0; i < n; i++) root.tableau[at][i] = rows[r][i] / scales[at];
            root.tableau[at][n + at] = 1; root.point[n + at] = bounds[r] / scales[at];
            root.basic[n + at] = true; root.basis[at] = n + at;
            at++;
        }
        empty = false;
    }

    boolean warm(Root source) {
        if (source == null || source.rows() != rows ||
                source.bounds() != bounds || source.budget() != budget ||
                source.free().length != n || source.basis().length != m ||
                source.tableau().length != m || source.scales().length != m) return false;
        int width = source.seed().length;
        if (width < n || width > Integer.MAX_VALUE - m || source.point().length != width + m || source.cost().length != width + m ||
                !Double.isFinite(source.objectiveScale()) || source.objectiveScale() <= 0) return false;
        long bytes = 256L + 4L * width + 16L * total;
        if (!budget.tryReserveSpare(bytes)) return false;
        try {
            var mapping = new int[width];
            budget.charge(width);
            Arrays.fill(mapping, -1);
            var factors = new double[total];
            Arrays.fill(factors, 1);
            for (int j = 0; j < n; j++) {
                budget.check();
                int column = source.free()[j];
                if (column < 0 || column >= width || mapping[column] >= 0) return false;
                mapping[column] = j;
            }
            for (int r = 0; r < m; r++) {
                budget.check();
                // The parent capacities are the projection's leading rows.
                // Equal row counts alone also admit a dropped empty row plus
                // an added aggregate, which is a different relaxation.
                if (capacity[r] != rows[r] || source.tableau()[r].length != width + m ||
                        !Double.isFinite(source.scales()[r]) || source.scales()[r] <= 0) return false;
                factors[n + r] = scales[r] / source.scales()[r];
                if (!Double.isFinite(factors[n + r]) || factors[n + r] <= 0) return false;
                int column = source.basis()[r];
                // Removing a basic column requires another factorization.
                // Keep the cold entry for that structure, without guessing.
                if (column < 0 || column >= width + m || column < width && mapping[column] < 0) return false;
            }
            // Never mutate the cold root until the complete projection has
            // been validated. The extra frame can later serve both children.
            var next = acquire(1);
            if (next == null) return false;
            Arrays.fill(next.basic, false);
            for (int j = 0; j < total; j++) {
                budget.check();
                int from = j < n ? source.free()[j] : width + j - n;
                double point = source.point()[from] / factors[j];
                double cost = source.cost()[from] * factors[j] * source.objectiveScale() / objectiveScale;
                if (!Double.isFinite(point) || !Double.isFinite(cost)) return false;
                next.point[j] = point; next.cost[j] = cost;
            }
            for (int r = 0; r < m; r++) {
                int from = source.basis()[r], id = from < width ? mapping[from] : n + from - width;
                if (next.basic[id]) return false;
                next.basis[r] = id; next.basic[id] = true;
                double point = source.point()[from];
                // Exterior substitutions use the actual proposed seed, including
                // small numerical departures from a nonbasic bound.
                for (int j = 0; j < width; j++) {
                    budget.check();
                    if (mapping[j] < 0)
                        point -= source.tableau()[r][j] * ((source.seed()[j] ? 1 : 0) - source.point()[j]);
                }
                point /= factors[id];
                if (!Double.isFinite(point)) return false;
                next.point[id] = point;
                for (int j = 0; j < total; j++) {
                    budget.check();
                    int column = j < n ? source.free()[j] : width + j - n;
                    // Full and projected slacks may have different row scales.
                    double value = source.tableau()[r][column] * factors[j] / factors[id];
                    if (!Double.isFinite(value)) return false;
                    next.tableau[r][j] = value;
                }
            }
            next.fixed = next.ones = 0;
            next.newBox();
            frames[1] = frames[0]; frames[0] = next;
            return true;
        } finally { budget.release(bytes); }
    }

    private Frame acquire(int index) {
        var frame = frames[index];
        if (frame != null) return frame;
        long bytes = Frame.bytes(n, m);
        if (!budget.tryReserveSpare(bytes)) return null;
        memory += bytes;
        return frames[index] = new Frame(n, m, budget);
    }

    Frame frame(int depth) { return frames[depth]; }

    Frame child(int depth, int column, boolean value) {
        var source = frames[depth];
        var target = acquire(depth + 1);
        if (target == null) return null;
        for (int r = 0; r < m; r++) {
            budget.charge((total + 3L) / 4);
            System.arraycopy(source.tableau[r], 0, target.tableau[r], 0, total);
        }
        budget.charge((long) total + m);
        System.arraycopy(source.point, 0, target.point, 0, total);
        System.arraycopy(source.cost, 0, target.cost, 0, total);
        System.arraycopy(source.basis, 0, target.basis, 0, m);
        System.arraycopy(source.basic, 0, target.basic, 0, total);
        target.fixed = source.fixed; target.ones = source.ones;
        target.branch = -1; target.turn = 0; target.first = false; target.newBox();
        chargeFix(target, column, value);
        fix(target, column, value);
        return target;
    }

    Box tighten(double[] cost, long fixed, long ones) {
        // Any nonnegative prices give a valid upper bound over this fixed
        // Boolean box. Round only the prices; build the certificate with integers.
        // No floating LP status, tableau value or reduced-cost tolerance proves it.
        budget.charge(m);
        for (int r = 0; r < m; r++) {
            double price = -cost[n + r] * objectiveScale / scales[r];
            long weight = Double.isFinite(price) && price > 0 ? Math.min(1_000_000_000_000L, Math.round(price * 65536)) : 0;
            if (priceWeights[r] != weight) { certificate = 0; priceWeights[r] = weight; }
        }
        // These products depend only on the immutable projection and the
        // complete integer price vector, not on this node's fixed box. Keep
        // them through implications/sibling handoffs; never keep the box gap
        // or its inferred literals. Publish only after every product completes.
        if (certificate == 0) {
            if (narrowCertificate()) buildNarrowCertificate();
            if (certificate == 0) buildExactCertificate();
            priceBuilds++;
        } else priceReuses++;
        if (certificate == 2) return tightenExact(fixed, ones);
        long upper = weightedRhs;
        for (int j = 0; j < n; j++) {
            budget.operation(PlanningBudget.Operation.SCAN, 64);
            long reduced = reducedCosts[j];
            if ((fixed & (1L << j)) == 0 ? reduced > 0 : (ones & (1L << j)) != 0)
                upper = Math.addExact(upper, reduced);
        }
        long gap = Math.subtractExact(upper, Math.multiplyExact(target, 65536));
        narrowBounds++;
        if (gap < 0) return null;
        for (int j = 0; j < n; j++) {
            budget.operation(PlanningBudget.Operation.SCAN, 64);
            if ((fixed & (1L << j)) != 0) continue;
            if (reducedCosts[j] > gap) { fixed |= 1L << j; ones |= 1L << j; }
            else if (reducedCosts[j] < -gap) fixed |= 1L << j;
        }
        return new Box(fixed, ones);
    }

    private void buildNarrowCertificate() {
        try {
            long upper = 0;
            for (int r = 0; r < m; r++) {
                budget.operation(PlanningBudget.Operation.INTEGER, 64);
                upper = Math.addExact(upper, Math.multiplyExact(priceWeights[r], rhs[r]));
            }
            for (int j = 0; j < n; j++) {
                long reduced = Math.multiplyExact(profit[j], 65536);
                for (int r = 0; r < m; r++) {
                    budget.operation(PlanningBudget.Operation.INTEGER, 64);
                    reduced = Math.subtractExact(reduced, Math.multiplyExact(priceWeights[r], capacity[r][j]));
                }
                reducedCosts[j] = reduced;
            }
            weightedRhs = upper; certificate = 1;
        } catch (ArithmeticException overflow) {
            // No domain changes or reusable state have been published.
            // Retry at wider precision, never with saturated/partial products.
            certificate = 0;
        }
    }

    private boolean narrowCertificate() {
        // A cheap absolute envelope covers every product, partial sum and gap.
        // Large rows skip the narrow attempt instead of throwing at each node.
        if (objectiveMagnitude < 0) return false;
        long remaining = Long.MAX_VALUE - objectiveMagnitude;
        for (int r = 0; r < m; r++) {
            budget.operation(PlanningBudget.Operation.SCAN, 64);
            long weight = priceWeights[r];
            if (weight == 0) continue;
            if (rowMagnitudes[r] > remaining / weight) return false;
            remaining -= weight * rowMagnitudes[r];
        }
        return true;
    }

    private void buildExactCertificate() {
        var upper = BigInteger.ZERO;
        for (int r = 0; r < m; r++) {
            budget.operation(PlanningBudget.Operation.INTEGER, 128);
            weights[r] = BigInteger.valueOf(priceWeights[r]);
            upper = upper.add(weights[r].multiply(BigInteger.valueOf(rhs[r])));
        }
        for (int j = 0; j < n; j++) {
            var reduced = BigInteger.valueOf(profit[j]).multiply(PRICE_SCALE);
            for (int r = 0; r < m; r++) {
                budget.operation(PlanningBudget.Operation.INTEGER, 128);
                reduced = reduced.subtract(weights[r].multiply(BigInteger.valueOf(capacity[r][j])));
            }
            exactReducedCosts[j] = reduced;
        }
        exactWeightedRhs = upper; certificate = 2;
    }

    private Box tightenExact(long fixed, long ones) {
        wideBounds++;
        var upper = exactWeightedRhs;
        for (int j = 0; j < n; j++) {
            budget.operation(PlanningBudget.Operation.INTEGER, 128);
            var reduced = exactReducedCosts[j];
            if ((fixed & (1L << j)) == 0 ? reduced.signum() > 0 : (ones & (1L << j)) != 0)
                upper = upper.add(reduced);
        }
        var gap = upper.subtract(BigInteger.valueOf(target).multiply(PRICE_SCALE));
        if (gap.signum() < 0) return null;
        var negativeGap = gap.negate();
        for (int j = 0; j < n; j++) {
            budget.operation(PlanningBudget.Operation.INTEGER, 128);
            if ((fixed & (1L << j)) != 0) continue;
            var reduced = exactReducedCosts[j];
            if (reduced.compareTo(gap) > 0) { fixed |= 1L << j; ones |= 1L << j; }
            else if (reduced.compareTo(negativeGap) < 0) fixed |= 1L << j;
        }
        return new Box(fixed, ones);
    }

    void apply(Frame frame, Box box) {
        // Pay for every dependent slack before mutating a live basis.
        // If stopped midway, all inherited bound statuses remain intact.
        long changed = box.fixed & ~frame.fixed;
        budget.wordOperations(Long.bitCount(changed), 0);
        for (long bits = changed; bits != 0; bits &= bits - 1)
            chargeFix(frame, Long.numberOfTrailingZeros(bits), (box.ones & Long.lowestOneBit(bits)) != 0);
        for (long bits = changed; bits != 0; bits &= bits - 1) {
            int column = Long.numberOfTrailingZeros(bits);
            fix(frame, column, (box.ones & (1L << column)) != 0);
        }
    }

    private void chargeFix(Frame frame, int column, boolean value) {
        if (frame.basic[column]) return;
        budget.charge(1);
        if (frame.point[column] != (value ? 1 : 0)) budget.charge(m);
    }

    private void fix(Frame frame, int column, boolean value) {
        frame.fixed |= 1L << column;
        if (value) frame.ones |= 1L << column; else frame.ones &= ~(1L << column);
        if (!frame.basic[column]) {
            double delta = (value ? 1 : 0) - frame.point[column];
            if (delta == 0) return;
            for (int r = 0; r < m; r++) frame.point[frame.basis[r]] -= frame.tableau[r][column] * delta;
            frame.point[column] = value ? 1 : 0;
        }
    }

    boolean valid(long mask) {
        // Admission bounds the absolute row activity, so primitive sums are exact.
        for (int r = 0; r < rows.length; r++) {
            long sum = 0; budget.charge(n);
            for (int i = 0; i < n; i++) if ((mask & (1L << i)) != 0) sum += rows[r][i];
            if (sum > bounds[r]) return false;
        }
        return true;
    }

    @Override public void close() {
        Arrays.fill(frames, null); Arrays.fill(weights, null); Arrays.fill(exactReducedCosts, null);
        certificate = 0; exactWeightedRhs = null;
        budget.release(memory); memory = 0;
    }
}
