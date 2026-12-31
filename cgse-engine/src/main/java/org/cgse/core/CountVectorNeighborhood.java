// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Finite LP/interior-guided repairs of a wide allocation bin; failure proves nothing. */
final class CountVectorNeighborhood implements CountContinuation {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final boolean centered;
    private final CountLpHint.Session relaxation = new CountLpHint.Session();
    private record Repair(BigInteger[] seed, int[] free, CountAffineLattice search) {}
    private final List<Repair> repairs = new ArrayList<>();
    private AnytimeQueue queue;
    private long deniedAt = -1;
    private boolean offer = true;
    private double[] point, previous;
    private BigInteger[] counts;
    private long memory, work, completedProgress;
    private int attempt, centerRow;
    private double movement = Double.POSITIVE_INFINITY;
    private record Plane(int[] column, double[] weight, double rhs, double norm) {}
    private Plane[] planes;
    private boolean centerReady;
    private boolean complete;

    static CountVectorNeighborhood create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                          BigInteger[] upper, PlanningBudget budget) {
        return create(rows, lower, upper, budget, false);
    }

    static CountVectorNeighborhood centered(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                            BigInteger[] upper, PlanningBudget budget) {
        return create(rows, lower, upper, budget, true);
    }

    private static CountVectorNeighborhood create(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                                  BigInteger[] upper, PlanningBudget budget, boolean centered) {
        if (upper.length != lower.length || rows.isEmpty()) return null;
        long terms = 0;
        for (var row : rows) { budget.check(); terms += row.terms().size(); }
        int free = 0;
        for (int i = 0; i < lower.length; i++) {
            budget.check();
            if (upper[i] == null || lower[i].compareTo(upper[i]) > 0 ||
                    !Double.isFinite(lower[i].doubleValue()) || !Double.isFinite(upper[i].doubleValue())) return null;
            if (!lower[i].equals(upper[i])) free++;
        }
        // A strict neighborhood needs both a frozen and an adjustable coordinate.
        long bytes = 8192L + 384L * lower.length + 128L * rows.size();
        if (free < 2 || terms > (Long.MAX_VALUE - bytes) / 384) return null;
        bytes += 384L * terms;
        if (!budget.tryReserve(bytes)) return null;
        try { return new CountVectorNeighborhood(rows, lower, upper, budget, bytes, centered); }
        catch (RuntimeException | Error failure) { budget.release(bytes); throw failure; }
    }

    // Usual proposal widths are priors for the first trial, never hard
    // ceilings. Wide fractional supports remain available to the repair.
    private static int preferredWidth(boolean interior, int attempt) {
        return interior ? (attempt == 0 ? 32 : 28) : attempt == 2 ? 28 : 24;
    }

    static boolean savesBasisSpace(int active, long projectionEntries) {
        long width = Math.min(active - 1, preferredWidth(false, 0));
        // An affine column has one slot per free coordinate. If the
        // reduction saves less than one sparse projection, try the
        // original basis first and open repairs on actual recovery.
        return ((long) active - width) * (active + width) > projectionEntries;
    }

    private CountVectorNeighborhood(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                                    BigInteger[] upper, PlanningBudget budget, long bytes, boolean centered) {
        this.rows = rows; this.lower = lower; this.upper = upper; this.budget = budget;
        this.centered = centered;
        memory = bytes;
        queue = new AnytimeQueue(budget);
    }

    @Override public boolean step() {
        if (complete) return true;
        budget.checkpoint();
        long before = budget.threadTicks();
        try {
            if (!relaxation.pending()) budget.check();
            if (centered && !centerReady) return center();
            if (point == null) {
                try (var result = relaxation.pending() ? relaxation.resume() :
                        relaxation.start(rows, lower, upper, budget)) {
                    if (result == null) {
                        if (!relaxation.pending()) return finish("no_relaxation");
                        return false;
                    }
                    point = result.point.clone();
                    var seed = new BigInteger[point.length];
                    for (int i = 0; i < point.length; i++) {
                        budget.check();
                        if (!Double.isFinite(point[i]) || point[i] < lower[i].doubleValue() - 1e-5 ||
                                point[i] > upper[i].doubleValue() + 1e-5) return finish("invalid_hint");
                        seed[i] = BigInteger.valueOf(Math.round(point[i])).max(lower[i]).min(upper[i]);
                    }
                    completedProgress++;
                    if (valid(seed)) { counts = seed.clone(); return finish("rounded_candidate"); }
                    return false;
                }
            }
            if (offer && attempt < (centered ? 2 : 3) &&
                    (repairs.isEmpty() || deniedAt < 0 || budget.availableBytes() > deniedAt)) {
                offer = false;
                if (repairs.isEmpty() || budget.tryReserveSpare(memory)) {
                    deniedAt = -1;
                    int previous = repairs.size();
                    try { beginRepair(); }
                    finally {
                        if (previous > 0 && previous == repairs.size()) budget.release(memory);
                    }
                    attempt++;
                    if (counts != null) return finish("rounded_candidate");
                    if (previous == repairs.size()) offer = true;
                    return false;
                }
                deniedAt = budget.availableBytes();
            }
            var ticket = queue.select();
            if (ticket == null) return finish("cores_unresolved");
            var repair = (Repair) ticket.key();
            try (var turn = ticket.begin()) {
                if (!repair.search.step()) {
                    // The retained basis is now in a secondary search. Admit
                    // the next independent projection without dropping it.
                    if (repair.search.recovering()) offer = true;
                    return false;
                }
                var local = repair.search.counts();
                if (local != null) {
                    for (int i = 0; i < repair.free.length; i++) {
                        budget.check();
                        repair.seed[repair.free[i]] = local[i];
                    }
                    if (valid(repair.seed)) { counts = repair.seed.clone(); return finish("verified_candidate"); }
                }
                ticket.finish();
                completedProgress += repair.search.progress();
                repair.search.close();
                repairs.remove(repair);
                if (!repairs.isEmpty()) budget.release(memory);
                offer = true;
            }
            return false;
        } finally { work += charges.add(budget, before); }
    }

    private boolean center() {
        // Alternating half-space projections from the box midpoint provide a
        // different candidate geometry from the LP vertex. Clipping, finite
        // sweeps and floating-point error make this only a hint; acceptance
        // still requires exact original-row and bound checks below.
        if (point == null) {
            planes = new Plane[rows.size()];
            point = new double[lower.length];
            for (int i = 0; i < point.length; i++) {
                budget.check(); point[i] = lower[i].doubleValue() / 2 + upper[i].doubleValue() / 2;
            }
        }
        if (centerRow == 0 && stableProposals()) {
            previous = null;
            planes = null;
            centerReady = true; completedProgress++;
            return false;
        }
        if (centerRow == 0) {
            if (previous == null) previous = new double[point.length];
            for (int i = 0; i < point.length; i++) { budget.check(); previous[i] = point[i]; }
        }
        var plane = planes[centerRow];
        double activity = 0;
        if (plane == null) {
            var row = rows.get(centerRow);
            int size = row.terms().size();
            int[] column = new int[size];
            double[] weight = new double[size];
            int at = 0;
            double norm = 0;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int i = term.getKey();
                if (i < 0 || i >= point.length) return finish("invalid_center");
                double a = term.getValue().doubleValue();
                column[at] = i; weight[at++] = a;
                activity += a * point[i]; norm += a * a;
            }
            plane = planes[centerRow] = new Plane(column, weight, row.upper().doubleValue(), norm);
        } else {
            for (int j = 0; j < plane.column.length; j++) {
                budget.check();
                activity += plane.weight[j] * point[plane.column[j]];
            }
        }
        if (!Double.isFinite(activity) || !Double.isFinite(plane.norm) || !Double.isFinite(plane.rhs)) return finish("invalid_center");
        if (activity > plane.rhs && plane.norm > 0) {
            double delta = (plane.rhs - activity) / plane.norm;
            if (!Double.isFinite(delta)) return finish("invalid_center");
            for (int j = 0; j < plane.column.length; j++) {
                budget.check();
                int i = plane.column[j];
                point[i] = Math.max(lower[i].doubleValue(), Math.min(upper[i].doubleValue(), point[i] + delta * plane.weight[j]));
            }
        }
        if (++centerRow == rows.size()) centerRow = 0;
        return false;
    }

    // The exact repair can still move multiple coordinates. Once the
    // last sweep moves at most one coordinate's worth of box width in
    // aggregate, try that repair instead of refining a floating hint.
    // Also stop when both rounding proposals stabilize or progress stalls.
    private boolean stableProposals() {
        if (previous == null) return false;
        var rounding = new Random(172937L);
        boolean same = true;
        double delta = 0;
        for (int i = 0; i < point.length; i++) {
            budget.check();
            double width = upper[i].doubleValue() - lower[i].doubleValue();
            if (width > 0) delta += Math.abs(point[i] - previous[i]) / width;
            double offset = rounding.nextDouble();
            if (Math.round(point[i]) != Math.round(previous[i]) ||
                    Math.floor(point[i] + offset) != Math.floor(previous[i] + offset)) same = false;
        }
        if (same || !Double.isFinite(delta) || delta <= 1 || delta >= movement) return true;
        movement = delta;
        return false;
    }

    private void beginRepair() {
        var ranked = new ArrayList<Integer>();
        var seed = new BigInteger[lower.length];
        var rounding = centered ? new Random(172937L) : null;
        for (int i = 0; i < lower.length; i++) {
            budget.check();
            long rounded = centered && attempt == 0 ? (long) Math.floor(point[i] + rounding.nextDouble()) : Math.round(point[i]);
            seed[i] = BigInteger.valueOf(rounded).max(lower[i]).min(upper[i]);
            if (!lower[i].equals(upper[i])) ranked.add(i);
        }
        if (centered && valid(seed)) { counts = seed.clone(); return; }
        // LP repairs keep fractional coordinates free. Interior points are
        // usually fractional throughout: first try unbiased rounding, then a
        // smaller nearest-rounding core. Every fixing is a candidate restriction,
        // never a change to the original domain.
        var random = new Random(731243L + (centered ? 1 - attempt : attempt == 2 ? 0 : attempt));
        for (int i = ranked.size(); i > 1; i--) { budget.check(); Collections.swap(ranked, i - 1, random.nextInt(i)); }
        // Leave larger stock ranges available to repair spill between production lines.
        // The first LP trial orders fractionals before all other coordinates.
        if (centered || attempt > 0) ranked.sort((i, j) -> {
            budget.check();
            return upper[j].subtract(lower[j]).compareTo(upper[i].subtract(lower[i]));
        });
        if (!centered) ranked.sort(Comparator.comparingInt(i -> { budget.check(); return fractional(i) ? 0 : 1; }));
        int fractional = 0;
        for (int i : ranked) { budget.check(); if (!centered && fractional(i)) fractional++; }
        int width = preferredWidth(centered, attempt);
        // A wide fractional support may exceed the usual neighborhood.
        // Keep it intact whenever this still leaves a strict projection.
        width = Math.min(Math.max(width, fractional), ranked.size() - 1);
        var free = ranked.stream().limit(width).sorted().mapToInt(Integer::intValue).toArray();
        int[] map = new int[lower.length]; Arrays.fill(map, -1);
        var lo = new BigInteger[free.length]; var hi = new BigInteger[free.length];
        for (int i = 0; i < free.length; i++) {
            budget.check(); int id = free[i]; map[id] = i; lo[i] = lower[id]; hi[i] = upper[id];
        }
        var projected = new ArrayList<ExactLinearProgram.Constraint>();
        for (var row : rows) {
            var rhs = row.upper(); var terms = new TreeMap<Integer, BigInteger>();
            for (var term : row.terms().entrySet()) {
                budget.check(); int id = term.getKey(); var a = term.getValue();
                if (map[id] >= 0) terms.put(map[id], a);
                else {
                    budget.operation(PlanningBudget.Operation.INTEGER, Math.max(rhs.bitLength(), a.bitLength() + seed[id].bitLength()));
                    rhs = rhs.subtract(a.multiply(seed[id]));
                }
            }
            projected.add(new ExactLinearProgram.Constraint(terms, rhs));
        }
        var repair = new Repair(seed, free, new CountAffineLattice(projected, lo, hi, budget).enumerateBox());
        repairs.add(repair);
        queue.add(repair);
        budget.note("count_vector_neighborhood", "attempt=" + attempt + "; variables=" + lower.length + "; free=" + free.length + "; centered=" + centered);
    }

    private boolean fractional(int i) { return Math.abs(point[i] - Math.rint(point[i])) > 1e-6; }
    private boolean valid(BigInteger[] value) {
        for (int i = 0; i < value.length; i++) {
            budget.check(); if (value[i].compareTo(lower[i]) < 0 || value[i].compareTo(upper[i]) > 0) return false;
        }
        for (var row : rows) {
            var sum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check(); var a = term.getValue(); var x = value[term.getKey()];
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(sum.bitLength(), a.bitLength() + x.bitLength()));
                sum = sum.add(a.multiply(x));
            }
            if (sum.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }
    private boolean finish(String reason) {
        planes = null;
        complete = true;
        budget.note("count_vector_neighborhood", reason + "; work=" + work + "; attempts=" +
                attempt + "; centered=" + centered);
        return true;
    }
    @Override public BigInteger[] counts() { return counts == null ? null : counts.clone(); }
    @Override public long work() { return work; }
    @Override public long progress() {
        long total = completedProgress;
        for (var repair : repairs) total += repair.search.progress();
        return total;
    }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> other, BigInteger[] low, BigInteger[] high) {
        return rows.equals(other) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override public void close() {
        planes = null;
        relaxation.close();
        for (var repair : repairs) {
            completedProgress += repair.search.progress();
            repair.search.close();
        }
        budget.release(memory * Math.max(1, repairs.size()));
        repairs.clear();
        queue = null;
        point = previous = null;
        memory = 0;
        complete = true;
    }
}
