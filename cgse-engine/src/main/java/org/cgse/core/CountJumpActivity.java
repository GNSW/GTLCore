// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Mutable row activities and weighted hinge scores of one integer point.
 * A probe shares the incidence layout but owns its point, gains and work.
 * Score queries never certify feasibility. */
final class CountJumpActivity implements AutoCloseable {

    private record Breakpoint(BigInteger numerator, BigInteger denominator, double slope) {}

    static final class Term {

        final int row, variable;
        final BigInteger coefficient;
        // For a clean binary variable, this is the exact hinge difference for
        // its current proposed flip. Dirty variables never consume this cache.
        BigInteger gain;

        Term(int row, int variable, BigInteger coefficient) {
            this.row = row;
            this.variable = variable;
            this.coefficient = coefficient;
        }
    }

    final List<ExactLinearProgram.Constraint> rows;
    final BigInteger[] lower, upper, values;
    final BitSet movable, transferRows;
    final BitSet violated = new BitSet();
    final List<List<Term>> neighbors, affected;
    final PlanningBudget budget;
    final boolean probe;
    boolean wideDomains, inlinePairs, transferable;
    int moves, bumps, last = -1;
    long work;
    double violation;

    private final BigInteger[] residual, scales, jumps;
    private final double[] weights, scores;
    private final boolean[] binaryDomains, cacheGains;
    private final int[] violatedIncidences;
    private final BitSet dirty = new BitSet(), relevant = new BitSet();
    private int widest = -1, initialized;
    private BinaryFrontier frontier;
    private long memory, pairsToScan, incidenceCount;

    CountJumpActivity(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                      PlanningBudget budget, BigInteger[] initial) {
        if (initial != null && initial.length != lower.length) throw new IllegalArgumentException("Initial point dimensions");
        this.rows = rows;
        this.budget = budget;
        probe = false;
        movable = new BitSet();
        transferRows = new BitSet();
        neighbors = new ArrayList<>();
        affected = new ArrayList<>();
        long entries = 0;
        for (var row : rows) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            entries += row.terms().size();
        }
        long base = 2048L + 260L * lower.length + 288L * rows.size();
        long bytes = entries > (Long.MAX_VALUE - base) / 112 ? -1 : base + 112L * entries;
        boolean admitted = bytes >= 0 && CountModelViews.representable(lower.length, rows.size(), entries) &&
                budget.tryReserveSpare(bytes);
        memory = admitted ? bytes : 0;
        try {
            this.lower = admitted ? lower.clone() : new BigInteger[0];
            this.upper = admitted ? upper.clone() : new BigInteger[0];
            values = this.lower.clone();
            violatedIncidences = new int[this.lower.length];
            residual = new BigInteger[admitted ? rows.size() : 0];
            scales = new BigInteger[residual.length];
            weights = new double[residual.length];
            jumps = new BigInteger[this.lower.length];
            scores = new double[this.lower.length];
            binaryDomains = new boolean[this.lower.length];
            cacheGains = new boolean[residual.length];
            if (!admitted) return;
            for (int i = 0; i < lower.length; i++) {
                charge();
                if (initial != null) {
                    values[i] = initial[i].max(lower[i]);
                    if (upper[i] != null) values[i] = values[i].min(upper[i]);
                }
                binaryDomains[i] = IntegerBounds.consecutive(lower[i], upper[i]);
                if (!binaryDomains[i] && !lower[i].equals(upper[i])) {
                    wideDomains = true;
                }
                affected.add(new ArrayList<>());
            }
            Arrays.fill(weights, 1.0);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    /** A probe shares only incidence data and invariant bounds. The ordinary
     * walk owns all cached gains, and the probe never reads or updates them. */
    CountJumpActivity(CountJumpActivity root, long bytes) {
        probe = true;
        rows = root.rows;
        budget = root.budget;
        memory = bytes;
        lower = root.lower;
        upper = root.upper;
        binaryDomains = root.binaryDomains;
        wideDomains = root.wideDomains;
        neighbors = root.neighbors;
        affected = root.affected;
        movable = root.movable;
        transferRows = root.transferRows;
        scales = root.scales;
        initialized = rows.size();
        values = root.values.clone();
        residual = root.residual.clone();
        violation = root.violation;
        violated.or(root.violated);
        violatedIncidences = root.violatedIncidences.clone();
        relevant.or(root.relevant);
        weights = root.weights.clone();
        cacheGains = new boolean[initialized];
        jumps = new BigInteger[values.length];
        scores = new double[values.length];
        dirty.or(movable);
    }

    boolean admitted() { return memory != 0; }

    boolean indexing() { return initialized < rows.size(); }

    void indexRow() {
        int r = initialized++;
        var row = rows.get(r);
        var incident = new ArrayList<Term>();
        neighbors.add(incident);
        BigInteger value = row.upper().negate(), scale = BigInteger.ONE, maximum = BigInteger.ZERO;
        for (var term : row.terms().entrySet()) {
            charge();
            value = value.add(term.getValue().multiply(values[term.getKey()]));
            scale = scale.max(term.getValue().abs());
            if (term.getValue().signum() != 0 && maximum != null) {
                BigInteger endpoint = term.getValue().signum() > 0 ? upper[term.getKey()] : lower[term.getKey()];
                maximum = endpoint == null ? null : maximum.add(term.getValue().multiply(endpoint));
            }
        }
        // A root-domain tautology contributes no violation at any future
        // point. Keep it in the final exact witness check, but omit its
        // constant-zero score and neighbor updates during the walk.
        if (maximum != null && maximum.compareTo(row.upper()) <= 0) value = BigInteger.ZERO;
        else {
            BigInteger common = null;
            boolean equal = wideDomains, general = false;
            long cacheBytes = 0;
            for (var term : row.terms().entrySet()) {
                charge();
                int id = term.getKey();
                if (lower[id].equals(upper[id]) || term.getValue().signum() == 0) continue;
                Term edge = new Term(r, id, term.getValue());
                affected.get(id).add(edge);
                incident.add(edge);
                if (equal) {
                    if (common == null) common = edge.coefficient;
                    equal = upper[id] != null && common.signum() > 0 && common.equals(edge.coefficient);
                    general |= !binary(id);
                }
                movable.set(id);
                // For a binary flip, the hinge gain is bounded by |coefficient|.
                if (binary(id)) cacheBytes += 64L + (term.getValue().bitLength() + 7L) / 8;
            }
            int n = incident.size();
            if (equal && n > 1) {
                transferRows.set(r);
                transferable |= general;
            }
            if (!wideDomains) {
                incidenceCount += n;
                long pairs = (long) n * (n - 1) / 2;
                pairsToScan += Math.min(pairs, Long.MAX_VALUE - pairsToScan);
            }
            // Small gains are cheaper to recompute than to retain.
            if (cacheBytes > 0 && scale.bitLength() > 52 && budget.tryReserveSpare(cacheBytes)) {
                // Refusing this optional cache keeps the same arithmetic
                // and candidate order, without retaining gain objects.
                cacheGains[r] = true;
                memory += cacheBytes;
            }
        }
        residual[r] = value;
        scales[r] = scale;
        if (widest < 0 || neighbors.get(r).size() > neighbors.get(widest).size()) widest = r;
        violation += ratio(value.max(BigInteger.ZERO), scale);
        violated.set(r, value.signum() > 0);
        if (wideDomains && value.signum() > 0) for (Term term : neighbors.get(r)) {
            charge();
            if (violatedIncidences[term.variable]++ == 0) relevant.set(term.variable);
        }
        if (initialized == rows.size()) {
            dirty.or(movable);
            // Inline a Boolean pair pass only if enumerating its directions
            // costs at most another sweep of the active incidences.
            inlinePairs = !wideDomains && pairsToScan <= incidenceCount;
            if (!wideDomains && !inlinePairs) {
                long bytes = 320L + 8L * values.length + 24L * ((values.length + 63L) >>> 6);
                if (budget.tryReserveSpare(bytes)) {
                    memory += bytes;
                    frontier = new BinaryFrontier();
                }
            }
        }
    }

    boolean pendingScores() { return !dirty.isEmpty(); }

    void refresh() {
        int next = dirty.nextSetBit(0);
        dirty.clear(next);
        // A coordinate outside every violated row cannot improve the
        // weighted violation. Touching an affected row wakes it again.
        if (!wideDomains || relevant.get(next)) {
            recompute(next);
            if (frontier != null) frontier.scoreChanged(next);
        } else {
            jumps[next] = null;
            scores[next] = Double.POSITIVE_INFINITY;
        }
    }

    BitSet candidates() {
        return frontier != null ? frontier.candidates() : wideDomains ? relevant : movable;
    }

    boolean deferred() { return frontier != null && frontier.deferred >= 0; }

    BigInteger target(int i) { return dirty.get(i) ? null : jumps[i]; }

    double gain(int i) { return frontier == null ? scores[i] : frontier.combinedScore(i); }

    private void recompute(int variable) {
        jumps[variable] = null;
        scores[variable] = Double.POSITIVE_INFINITY;
        if (affected.get(variable).isEmpty()) return;
        if (binary(variable)) {
            jumps[variable] = values[variable].equals(lower[variable]) ? upper[variable] : lower[variable];
            scores[variable] = score(variable, jumps[variable]);
            return;
        }
        Set<BigInteger> candidates = new TreeSet<>();
        candidates.add(lower[variable]);
        if (upper[variable] != null) candidates.add(upper[variable]);
        candidates.add(clamp(variable, values[variable].subtract(BigInteger.ONE)));
        candidates.add(clamp(variable, values[variable].add(BigInteger.ONE)));
        if (sweep(variable, candidates)) {
            rank(variable, candidates);
            return;
        }
        // Low scratch memory must not allocate a new tree node for every
        // breakpoint. Process a constant-size window and retain its best move.
        for (Term term : affected.get(variable)) {
            charge();
            BigInteger at = IntegerBounds.floor(residual[term.row].negate(), term.coefficient);
            candidate(variable, candidates, at);
            if (candidates.size() >= Long.SIZE) {
                rank(variable, candidates);
                candidates.clear();
            }
        }
        rank(variable, candidates);
    }

    private void rank(int variable, Set<BigInteger> candidates) {
        candidates.remove(values[variable]);
        for (BigInteger value : candidates) {
            double score = score(variable, value);
            int tie = score == scores[variable] && jumps[variable] != null
                    ? Double.compare(compareMoves(variable, value, jumps[variable]), 0) : 0;
            if (score < scores[variable] || score == scores[variable] && jumps[variable] != null &&
                    (tie < 0 || tie == 0 && value.compareTo(jumps[variable]) < 0)) {
                scores[variable] = score;
                jumps[variable] = value;
            }
        }
    }

    private double compareMoves(int variable, BigInteger left, BigInteger right) {
        BigInteger leftDelta = left.subtract(values[variable]);
        BigInteger rightDelta = right.subtract(values[variable]);
        double difference = 0;
        for (Term term : affected.get(variable)) {
            charge();
            int r = term.row;
            BigInteger leftViolation = residual[r].add(term.coefficient.multiply(leftDelta)).max(BigInteger.ZERO);
            BigInteger rightViolation = residual[r].add(term.coefficient.multiply(rightDelta)).max(BigInteger.ZERO);
            // Subtract before converting to double: gains measured from the
            // current point can both round to -1e30 even though only one move
            // reaches the feasible side of an integer breakpoint.
            difference += weights[r] * ratio(leftViolation.subtract(rightViolation), scales[r]);
        }
        return difference;
    }

    /** Weighted hinges form a convex function along one integer coordinate. */
    private boolean sweep(int variable, Set<BigInteger> candidates) {
        var incident = affected.get(variable);
        if (incident.size() < 8) return false;
        long bytes = 1024L + 192L * incident.size();
        for (Term term : incident) {
            charge();
            bytes += 32L + (residual[term.row].bitLength() + 7L) / 8;
        }
        if (!budget.tryReserveSpare(bytes)) return false;
        try {
            var points = new ArrayList<Breakpoint>(incident.size());
            double slope = 0;
            for (Term term : incident) {
                charge();
                boolean positive = term.coefficient.signum() > 0;
                double change = weights[term.row] * ratio(term.coefficient.abs(), scales[term.row]);
                if (!positive) slope -= change;
                points.add(new Breakpoint(positive ? residual[term.row].negate() : residual[term.row],
                        term.coefficient.abs(), change));
            }
            points.sort((left, right) -> {
                charge();
                return left.numerator().multiply(right.denominator()).compareTo(right.numerator().multiply(left.denominator()));
            });
            // Keep both ends of a flat minimum. Exact rational ordering avoids
            // merging nearby breakpoints at large recipe counts. Floating
            // weights choose candidates only; score and witness checks below
            // still use exact integer activities and original domains.
            for (int i = 0; i < points.size(); i++) {
                charge();
                Breakpoint point = points.get(i);
                slope += point.slope();
                // Cancellation can leave the terminal zero slope slightly
                // negative. Keep its endpoint even in an unbounded domain.
                if (slope >= 0 || i == points.size() - 1) {
                    candidate(variable, candidates, IntegerBounds.floor(point.numerator(), point.denominator()));
                    if (slope > 0) break;
                }
            }
            return true;
        } finally {
            budget.release(bytes);
        }
    }

    private void candidate(int variable, Set<BigInteger> candidates, BigInteger delta) {
        candidates.add(clamp(variable, values[variable].add(delta)));
        candidates.add(clamp(variable, values[variable].add(delta).add(BigInteger.ONE)));
    }

    private double score(int variable, BigInteger value) {
        BigInteger delta = value.subtract(values[variable]);
        double score = 0.0;
        for (Term term : affected.get(variable)) {
            charge();
            int r = term.row;
            if (frontier != null && frontier.deferred == r) continue;
            if (binary(variable) && scales[r].bitLength() <= 52) {
                score += weights[r] * smallGain(term);
                continue;
            }
            BigInteger changed = residual[r].add(term.coefficient.multiply(delta));
            BigInteger difference = changed.max(BigInteger.ZERO).subtract(residual[r].max(BigInteger.ZERO));
            if (binary(variable) && cacheGains[r]) term.gain = difference;
            score += weights[r] * ratio(difference, scales[r]);
        }
        return score;
    }

    // With a one-unit move and a 52-bit scale, the hinge difference
    // is exactly representable as a double. A very large residual cannot
    // cross zero. In that case only its sign is needed, even for a
    // multi-precision stock row. Residuals and verification stay exact.
    private static long hinge(long delta, BigInteger residual) {
        if (residual.bitLength() > 53) return residual.signum() > 0 ? delta : 0;
        long n = residual.longValue();
        return Math.max(0L, n + delta) - Math.max(0L, n);
    }

    private long flip(Term edge) {
        long a = edge.coefficient.longValueExact();
        return values[edge.variable].equals(lower[edge.variable]) ? a : -a;
    }

    private double smallGain(Term edge) {
        return hinge(flip(edge), residual[edge.row]) / (double) scales[edge.row].longValueExact();
    }

    /**
     * Keep improving single flips indexed. One dense capacity row would
     * otherwise invalidate almost the entire index on every move. Leave
     * its hinge out of the cached scores and evaluate it only on demand.
     * A negative full score needs either a negative partial score or a
     * decrease of the violated capacity. The latter flips change direction
     * one at a time, even when the row's activity crosses zero.
     */
    private final class BinaryFrontier {
        private final BitSet improving = new BitSet(values.length);
        private final BitSet decreasing = new BitSet(values.length);
        private final BitSet union = new BitSet(values.length);
        private final int deferred;
        private final Term[] dense;

        BinaryFrontier() {
            // A row wider than sqrt(n) can cause more than a full scan
            // worth of updates in one sweep of its own coordinates.
            int width = neighbors.get(widest).size();
            deferred = (long) width * width > values.length ? widest : -1;
            if (deferred < 0) { dense = null; return; }
            dense = new Term[values.length];
            for (Term t : neighbors.get(deferred)) {
                charge();
                int i = t.variable;
                dense[i] = t;
                decreasing.set(i, values[i].equals(lower[i]) == (t.coefficient.signum() < 0));
            }
        }

        void scoreChanged(int i) { improving.set(i, scores[i] < -1e-12); }

        BitSet candidates() {
            if (deferred < 0 || !violated.get(deferred)) return improving;
            for (int word = 0; word < values.length; word += Long.SIZE) charge();
            union.clear();
            union.or(improving);
            union.or(decreasing);
            return union;
        }

        double combinedScore(int i) {
            if (dense == null || dense[i] == null) return scores[i];
            var t = dense[i];
            double gain;
            if (scales[deferred].bitLength() <= 52) gain = smallGain(t);
            else {
                var old = residual[deferred];
                var next = values[i].equals(lower[i]) ? old.add(t.coefficient) : old.subtract(t.coefficient);
                gain = ratio(next.max(BigInteger.ZERO).subtract(old.max(BigInteger.ZERO)), scales[deferred]);
            }
            return scores[i] + weights[deferred] * gain;
        }
    }

    void move(int variable, BigInteger value) {
        BigInteger delta = value.subtract(values[variable]);
        values[variable] = value;
        last = variable;
        moves++;
        dirty.set(variable);
        for (Term term : affected.get(variable)) {
            charge();
            int r = term.row;
            BigInteger old = residual[r];
            residual[r] = old.add(term.coefficient.multiply(delta));
            violation += ratio(residual[r].max(BigInteger.ZERO).subtract(old.max(BigInteger.ZERO)), scales[r]);
            violated.set(r, residual[r].signum() > 0);
            if (frontier != null && r == frontier.deferred) {
                frontier.decreasing.flip(variable);
                continue;
            }
            // All possible flips stayed on the same linear piece.
            if (!wideDomains && old.signum() == residual[r].signum() &&
                    old.abs().compareTo(scales[r]) >= 0 && residual[r].abs().compareTo(scales[r]) >= 0) continue;
            for (Term entry : neighbors.get(r)) {
                charge();
                int id = entry.variable;
                if (wideDomains && (old.signum() > 0) != (residual[r].signum() > 0)) {
                    violatedIncidences[id] += residual[r].signum() > 0 ? 1 : -1;
                    relevant.set(id, violatedIncidences[id] > 0);
                }
                if (dirty.get(id)) continue;
                if (binary(id) && jumps[id] != null) {
                    if (scales[r].bitLength() <= 52) {
                        long change = flip(entry);
                        long diff = hinge(change, residual[r]) - hinge(change, old);
                        if (diff != 0) {
                            scores[id] += weights[r] * (diff / (double) scales[r].longValueExact());
                            if (frontier != null) frontier.scoreChanged(id);
                        }
                        continue;
                    }
                    BigInteger change = entry.coefficient.multiply(jumps[id].subtract(values[id]));
                    BigInteger previous = cacheGains[r] && entry.gain != null ? entry.gain :
                            old.add(change).max(BigInteger.ZERO).subtract(old.max(BigInteger.ZERO));
                    BigInteger next = residual[r].add(change).max(BigInteger.ZERO).subtract(residual[r].max(BigInteger.ZERO));
                    scores[id] += weights[r] * ratio(next.subtract(previous), scales[r]);
                    if (frontier != null) frontier.scoreChanged(id);
                    if (cacheGains[r]) entry.gain = next;
                } else dirty.set(id);
            }
        }
        if (moves % 128 == 0) dirty.or(movable);
    }

    void bump() {
        bumps++;
        for (int r = violated.nextSetBit(0); r >= 0; r = violated.nextSetBit(r + 1)) penalize(r);
    }

    void penalize(int r) {
        charge();
        weights[r] += 1.0;
        if (frontier != null && r == frontier.deferred) return;
        for (Term entry : neighbors.get(r)) {
            charge();
            int id = entry.variable;
            if (dirty.get(id)) continue;
            if (binary(id) && jumps[id] != null) {
                if (scales[r].bitLength() <= 52) {
                    scores[id] += smallGain(entry);
                    if (frontier != null) frontier.scoreChanged(id);
                    continue;
                }
                BigInteger gain = cacheGains[r] ? entry.gain : null;
                if (gain == null) {
                    BigInteger next = residual[r].add(entry.coefficient.multiply(jumps[id].subtract(values[id])));
                    gain = next.max(BigInteger.ZERO).subtract(residual[r].max(BigInteger.ZERO));
                }
                scores[id] += ratio(gain, scales[r]);
                if (frontier != null) frontier.scoreChanged(id);
            } else dirty.set(id);
        }
    }

    private boolean binary(int id) {
        return binaryDomains[id];
    }

    double compoundTransferScore(int a, int b, int sign, int c, int d, int otherSign) {
        var first = affected.get(a); var second = affected.get(b);
        var third = affected.get(c); var fourth = affected.get(d);
        int i = 0, j = 0, k = 0, l = 0; double score = 0;
        while (i < first.size() || j < second.size() || k < third.size() || l < fourth.size()) {
            charge();
            int row = Math.min(Math.min(i < first.size() ? first.get(i).row : Integer.MAX_VALUE,
                    j < second.size() ? second.get(j).row : Integer.MAX_VALUE),
                    Math.min(k < third.size() ? third.get(k).row : Integer.MAX_VALUE,
                    l < fourth.size() ? fourth.get(l).row : Integer.MAX_VALUE));
            BigInteger delta = BigInteger.ZERO, other = BigInteger.ZERO;
            if (i < first.size() && first.get(i).row == row) delta = first.get(i++).coefficient;
            if (j < second.size() && second.get(j).row == row) delta = delta.subtract(second.get(j++).coefficient);
            if (k < third.size() && third.get(k).row == row) other = third.get(k++).coefficient;
            if (l < fourth.size() && fourth.get(l).row == row) other = other.subtract(fourth.get(l++).coefficient);
            delta = (sign < 0 ? delta.negate() : delta).add(otherSign < 0 ? other.negate() : other);
            BigInteger difference = residual[row].add(delta).max(BigInteger.ZERO).subtract(residual[row].max(BigInteger.ZERO));
            score += weights[row] * ratio(difference, scales[row]);
        }
        return score;
    }

    double transferScore(int first, int second, int sign) {
        var a = affected.get(first); var b = affected.get(second);
        int i = 0, j = 0; double score = 0;
        // Incident lists were built in original row order. Merge them so a
        // shared resource is evaluated once with the combined exact delta.
        while (i < a.size() || j < b.size()) {
            charge();
            int row = Math.min(i < a.size() ? a.get(i).row : Integer.MAX_VALUE,
                    j < b.size() ? b.get(j).row : Integer.MAX_VALUE);
            BigInteger coefficient = BigInteger.ZERO;
            if (i < a.size() && a.get(i).row == row) coefficient = a.get(i++).coefficient;
            if (j < b.size() && b.get(j).row == row) coefficient = coefficient.subtract(b.get(j++).coefficient);
            if (coefficient.signum() == 0) continue;
            if (sign < 0) coefficient = coefficient.negate();
            BigInteger difference = residual[row].add(coefficient).max(BigInteger.ZERO).subtract(residual[row].max(BigInteger.ZERO));
            score += weights[row] * ratio(difference, scales[row]);
        }
        return score;
    }

    /** At a single-flip minimum, two disjoint moves have additive scores.
     * Only pairs sharing a row can improve. Scan one adjacency list at a
     * time and never apply a tentative first flip to the live walk. */
    boolean improvingPair(int a, int b) {
        if (jumps[a] == null || jumps[b] == null) return false;
        var left = affected.get(a);
        var right = affected.get(b);
        double score = scores[a] + scores[b];
        // Correct the two isolated hinge gains on shared rows.
        int i = 0, j = 0;
        while (i < left.size() && j < right.size()) {
            charge();
            Term x = left.get(i), y = right.get(j);
            if (x.row < y.row) { i++; continue; }
            if (y.row < x.row) { j++; continue; }
            i++;
            j++;
            int r = x.row;
            var dx = x.coefficient.multiply(jumps[a].subtract(values[a]));
            var dy = y.coefficient.multiply(jumps[b].subtract(values[b]));
            var z = residual[r];
            var correction = z.add(dx).add(dy).max(BigInteger.ZERO).add(z.max(BigInteger.ZERO))
                    .subtract(z.add(dx).max(BigInteger.ZERO)).subtract(z.add(dy).max(BigInteger.ZERO));
            score += weights[r] * ratio(correction, scales[r]);
        }
        return score < -1e-12;
    }

    BigInteger repair(int id, int row) {
        BigInteger a = rows.get(row).terms().get(id);
        BigInteger rhs = residual[row].negate();
        BigInteger delta = a.signum() < 0 ? IntegerBounds.ceil(rhs, a) : IntegerBounds.floor(rhs, a);
        return clamp(id, values[id].add(delta));
    }

    BigInteger clamp(int id, BigInteger value) {
        value = value.max(lower[id]);
        return upper[id] == null ? value : value.min(upper[id]);
    }

    private static double ratio(BigInteger a, BigInteger b) {
        if (a.signum() == 0) return 0;
        int left = Math.max(0, a.abs().bitLength() - 52), right = Math.max(0, b.bitLength() - 52);
        double value = a.shiftRight(left).doubleValue() / b.shiftRight(right).doubleValue();
        return Math.copySign(Math.max(1e-100, Math.min(1e100, Math.abs(Math.scalb(value, left - right)))), value);
    }

    void charge() {
        budget.check();
        work++;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
