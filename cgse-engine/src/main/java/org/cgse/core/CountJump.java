// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Bounded feasibility-jump search over exact integer counts. This is a local
 * implementation of the weighted-violation and incremental-jump approach used
 * by OR-Tools' feasibility_jump.cc, not an infeasibility prover. Floating point
 * only orders candidate moves; domains, activities and the accepted witness are
 * checked with mathematical integers. No learned constraint escapes this search.
 */
final class CountJump implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    // Earn the optional probe after sixteen times its grant in ordinary work.
    // A short successful walk should finish before this additional search.
    private static final long TRANSFER_SCOUT_WORK = 16384;
    private static final long TRANSFER_AFTER = 16 * TRANSFER_SCOUT_WORK;

    private record Breakpoint(BigInteger numerator, BigInteger denominator, double slope) {}

    private static final class Term {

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

        int row() {
            return row;
        }

        BigInteger coefficient() {
            return coefficient;
        }
    }

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper, values, residual, scales, jumps;
    private final double[] weights, scores;
    private final boolean[] binaryDomains, cacheGains;
    private final List<List<Term>> neighbors = new ArrayList<>();
    private final BitSet movable = new BitSet();
    private final BitSet relevant = new BitSet();
    private final int[] violatedIncidences;
    private boolean wideDomains;
    private long cachedGainBytes;
    private final List<List<Term>> affected = new ArrayList<>();
    private final BitSet dirty = new BitSet(), violated = new BitSet();
    private BinaryFrontier frontier;
    private int widest = -1;
    private final PlanningBudget budget;
    private final long pairAfter;
    private long allowance;
    private final SplittableRandom random = new SplittableRandom(0x49f6b58dL);
    private BigInteger[] counts;
    private long memory, work, improvements;
    private double violation, bestViolation = Double.POSITIVE_INFINITY;
    private int initialized, moves, bumps, restarts, stale, pairs, last = -1;
    private boolean complete, pairMode, retained, paused, compoundEligible;
    private CountJumpTransfers transfers;
    private boolean transfersAttempted, transferring;
    private int transferCursor, transferBest = -1, transferDirection, transferMoves;
    private double transferScore;
    private final int[] transferSeeds = new int[4];
    private final double[] transferSeedScores = new double[4];
    private int transferSeedCount, compoundSeed, compoundCursor, compoundTransfers;
    private boolean compoundingTransfers;
    private final boolean transferScout;
    private boolean scoutAttempted;
    private CountJump scout;

    CountJump(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
              PlanningBudget budget, long allowance) {
        this(rows, lower, upper, budget, allowance, null);
    }

    CountJump(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
              PlanningBudget budget, long allowance, BigInteger[] initial) {
        this(rows, lower, upper, budget, allowance, initial, false);
    }

    static boolean supportsSize(int variables, int rows, long entries) {
        return variables <= 1024 && rows <= 4096 && entries <= 65536;
    }

    private CountJump(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                      PlanningBudget budget, long allowance, BigInteger[] initial, boolean transferScout) {
        if (initial != null && initial.length != lower.length) throw new IllegalArgumentException("Initial point dimensions");
        this.rows = rows;
        this.budget = budget;
        this.transferScout = transferScout;
        this.allowance = CountContinuation.firstGrant(budget.remainingWork() / 8, allowance, 1024);
        pairAfter = this.allowance * 3 / 4;
        long entries = rows.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 2048 + 260L * lower.length + 288L * rows.size() + 112L * entries;
        boolean admitted = supportsSize(lower.length, rows.size(), entries) &&
                this.allowance > 0 && CountModelViews.admissible(lower.length, rows.size(), entries, budget) &&
                budget.tryReserve(bytes);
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
            if (!admitted) {
                complete = true;
                return;
            }
            compoundEligible = lower.length <= 128 && entries <= 8192;
            for (int i = 0; i < lower.length; i++) {
                charge();
                if (initial != null) {
                    values[i] = initial[i].max(lower[i]);
                    if (upper[i] != null) values[i] = values[i].min(upper[i]);
                }
                binaryDomains[i] = IntegerBounds.consecutive(lower[i], upper[i]);
                if (!binaryDomains[i] && !lower[i].equals(upper[i])) {
                    compoundEligible = false;
                    wideDomains = true;
                }
                affected.add(new ArrayList<>());
            }
            for (int i = 0; i < residual.length; i++) neighbors.add(new ArrayList<>());
            Arrays.fill(weights, 1.0);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    CountJump retained() {
        retained = true;
        return this;
    }

    boolean paused() {
        return paused;
    }

    void resume(long quantum) {
        if (!paused || quantum <= 0) throw new IllegalStateException("Jump search is not paused");
        allowance = CountContinuation.deadline(work, quantum, budget);
        paused = false;
        complete = false;
    }

    /**
     * Sum of positive row violations in units of the largest coefficient in
     * each row, at the best point visited. Only compare binary walks with a
     * dense resource row. This is a priority hint, never a feasibility test.
     */
    double binaryShortfall() {
        return frontier == null || frontier.deferred < 0 ? Double.POSITIVE_INFINITY : bestViolation;
    }

    /** Repeated visits to the same best point earn no new reward. */
    long progress() {
        return improvements;
    }

    boolean step() {
        if (complete) return true;
        if (work >= allowance) {
            paused = retained;
            return finish(retained ? "local_pause" : "work_limit");
        }
        charge();
        // A move at a phase boundary may have satisfied the last row. Leave
        // that point intact for the exact domain and original-row check below.
        // A retained arm's trajectory must not depend on its first scheduling
        // quantum. The original one-shot arm keeps its old quota split.
        if (!pairMode && values.length <= 128 && (!retained || compoundEligible) &&
                initialized == rows.size() && !violated.isEmpty() && work >= (retained ? 32_768 : pairAfter)) {
            // A second heuristic starts from the same domains. Its failures
            // have no bearing on any unvisited count or execution ordering.
            pairMode = true;
            System.arraycopy(lower, 0, values, 0, lower.length);
            Arrays.fill(weights, 1.0);
            affected.forEach(List::clear);
            neighbors.forEach(List::clear);
            budget.release(cachedGainBytes);
            memory -= cachedGainBytes;
            cachedGainBytes = 0;
            Arrays.fill(cacheGains, false);
            movable.clear();
            relevant.clear();
            Arrays.fill(violatedIncidences, 0);
            dirty.clear();
            violated.clear();
            initialized = 0;
            violation = 0;
            stale = 0;
            last = -1;
            return false;
        }
        if (initialized < rows.size()) {
            int r = initialized++;
            var row = rows.get(r);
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
                long cacheBytes = 0;
                for (var term : row.terms().entrySet()) {
                    charge();
                    int id = term.getKey();
                    if (lower[id].equals(upper[id]) || term.getValue().signum() == 0) continue;
                    Term edge = new Term(r, id, term.getValue());
                    affected.get(id).add(edge);
                    neighbors.get(r).add(edge);
                    movable.set(id);
                    // For a binary flip, the hinge gain is bounded by |coefficient|.
                    if (binary(id)) cacheBytes += 64L + (term.getValue().bitLength() + 7L) / 8;
                }
                // Small gains are cheaper to recompute than to retain.
                if (scale.bitLength() > 52 && budget.tryReserve(cacheBytes)) {
                    // Refusing this optional cache keeps the same arithmetic
                    // and candidate order, without retaining gain objects.
                    cacheGains[r] = true;
                    memory += cacheBytes;
                    cachedGainBytes += cacheBytes;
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
                if (retained && !wideDomains && !compoundEligible) {
                    long bytes = 320L + 8L * values.length + 24L * ((values.length + 63L) >>> 6);
                    if (budget.tryReserve(bytes)) {
                        memory += bytes;
                        frontier = new BinaryFrontier();
                    }
                }
            }
            return false;
        }
        if (scout != null) return scoutStep();
        if (transferring) { transferStep(); return false; }
        if (violation < bestViolation - 1e-12 * Math.max(1, Math.abs(violation))) {
            bestViolation = violation;
            improvements++;
        }
        if (violated.isEmpty()) {
            // Re-evaluate the original rows instead of trusting cached deltas.
            for (int i = 0; i < values.length; i++) {
                charge();
                if (values[i].compareTo(lower[i]) < 0 || upper[i] != null && values[i].compareTo(upper[i]) > 0)
                    throw new IllegalStateException("Jump count outside domain");
            }
            for (var row : rows) {
                BigInteger sum = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    charge();
                    sum = sum.add(term.getValue().multiply(values[term.getKey()]));
                }
                if (sum.compareTo(row.upper()) > 0) throw new IllegalStateException("Jump count violates original row");
            }
            counts = values.clone();
            return finish("verified_witness");
        }
        int next = dirty.nextSetBit(0);
        if (next >= 0) {
            dirty.clear(next);
            // A coordinate outside every violated row cannot improve the
            // weighted violation. Keep its expensive integer hinge sweep lazy;
            // touching an affected row makes the coordinate dirty again.
            if (!retained || !wideDomains || relevant.get(next)) {
                recompute(next);
                if (frontier != null) frontier.scoreChanged(next);
            }
            else {
                // A later binary delta update must not reuse a score that was
                // left stale while this coordinate was outside the frontier.
                jumps[next] = null;
                scores[next] = Double.POSITIVE_INFINITY;
            }
            return false;
        }
        int best = -1;
        // Compound moves can need both endpoints, including an initially
        // unfavourable one. Keep their original scores and complete scan.
        double bestScore = Double.POSITIVE_INFINITY;
        BitSet scan = frontier != null ? frontier.candidates() : retained && wideDomains ? relevant : movable;
        for (int i = scan.nextSetBit(0); i >= 0; i = scan.nextSetBit(i + 1)) {
            charge();
            if (jumps[i] == null) continue;
            double score = frontier == null ? scores[i] : frontier.combinedScore(i);
            if (best < 0 || score < bestScore || score == bestScore && i != last && best == last) {
                best = i;
                bestScore = score;
            }
        }
        if (best >= 0 && bestScore < -1e-12) {
            move(best, jumps[best]);
            stale = 0;
        } else if (best >= 0 && pairMode && pair()) {
            stale = 0;
        } else if (transferScout ? beginTransfers() : beginTransferScout()) {
            return false;
        } else {
            stagnate();
        }
        return false;
    }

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
        if (!sweep(variable, candidates)) for (Term term : affected.get(variable)) {
            charge();
            BigInteger at = floorDivide(residual[term.row()].negate(), term.coefficient());
            candidate(variable, candidates, at);
        }
        candidates.remove(values[variable]);
        for (BigInteger value : candidates) {
            double score = score(variable, value);
            if (score < scores[variable] || score == scores[variable] && jumps[variable] != null &&
                    compareMoves(variable, value, jumps[variable]) < 0) {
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
            int r = term.row();
            BigInteger leftViolation = residual[r].add(term.coefficient().multiply(leftDelta)).max(BigInteger.ZERO);
            BigInteger rightViolation = residual[r].add(term.coefficient().multiply(rightDelta)).max(BigInteger.ZERO);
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
            bytes += 32L + (residual[term.row()].bitLength() + 7L) / 8;
        }
        if (!budget.tryReserve(bytes)) return false;
        try {
            var points = new ArrayList<Breakpoint>(incident.size());
            double slope = 0;
            for (Term term : incident) {
                charge();
                boolean positive = term.coefficient().signum() > 0;
                double change = weights[term.row()] * ratio(term.coefficient().abs(), scales[term.row()]);
                if (!positive) slope -= change;
                points.add(new Breakpoint(positive ? residual[term.row()].negate() : residual[term.row()],
                        term.coefficient().abs(), change));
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
                    candidate(variable, candidates, floorDivide(point.numerator(), point.denominator()));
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
            int r = term.row();
            if (frontier != null && frontier.deferred == r) continue;
            if (binary(variable) && scales[r].bitLength() <= 52) {
                score += weights[r] * smallGain(term);
                continue;
            }
            BigInteger changed = residual[r].add(term.coefficient().multiply(delta));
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

    private void move(int variable, BigInteger value) {
        BigInteger delta = value.subtract(values[variable]);
        values[variable] = value;
        last = variable;
        moves++;
        dirty.set(variable);
        for (Term term : affected.get(variable)) {
            charge();
            int r = term.row();
            BigInteger old = residual[r];
            residual[r] = old.add(term.coefficient().multiply(delta));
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

    private void bump() {
        bumps++;
        for (int r = violated.nextSetBit(0); r >= 0; r = violated.nextSetBit(r + 1)) {
            charge();
            weights[r] += 1.0;
            if (frontier != null && r == frontier.deferred) continue;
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
    }

    private boolean binary(int id) {
        return binaryDomains[id];
    }

    private void stagnate() {
        bump();
        if (++stale >= 4 || bumps % 32 == 0) { perturb(); stale = 0; }
    }

    /** Preserve the ordinary walk when an exchange follows a different basin.
     * The scout owns its point, weights and caches; a failed probe resumes the
     * untouched parent. One fixed grant bounds interference with old searches. */
    private boolean beginTransferScout() {
        if (scoutAttempted || !retained || !wideDomains || work < TRANSFER_AFTER || budget.remainingWork() < 65536) return false;
        scoutAttempted = true;
        long before = budget.threadTicks();
        CountJumpTransfers directions = null;
        try {
            directions = CountJumpTransfers.create(rows, lower, upper, budget);
            if (directions == null) return false;
            scout = new CountJump(rows, lower, upper, budget, TRANSFER_SCOUT_WORK, values, true).retained();
            scout.transfers = directions;
            scout.transfersAttempted = true;
            directions = null;
            if (scout.complete) {
                scout.close(); scout = null;
                return false;
            }
            for (int r = 0; r < weights.length; r++) {
                budget.check(); scout.weights[r] = weights[r];
            }
            budget.note("count_jump_transfer", "admitted; pairs=" + scout.transfers.size() + "; scout_work=" + TRANSFER_SCOUT_WORK);
            return true;
        } finally {
            if (directions != null) directions.close();
            work += charges.add(budget, before);
        }
    }

    private boolean scoutStep() {
        long before = budget.threadTicks();
        boolean done;
        try { done = scout.step(); }
        finally { work += charges.add(budget, before); }
        if (!done) return false;
        counts = scout.counts();
        transferMoves += scout.transferMoves;
        compoundTransfers += scout.compoundTransfers;
        scout.close(); scout = null;
        if (counts != null) return finish("verified_transfer_witness");
        budget.note("count_jump_transfer", "scout_finished; original_frontier_retained");
        stagnate();
        return false;
    }

    /** A whole exchange can improve while either individual prefix cannot.
     * Keep the point and weights fixed while scoring pairs across handoffs. */
    private boolean beginTransfers() {
        if (!transferScout || !retained || !wideDomains) return false;
        if (!transfersAttempted) {
            transfersAttempted = true;
            long before = budget.threadTicks();
            try { transfers = CountJumpTransfers.create(rows, lower, upper, budget); }
            finally { work += charges.add(budget, before); }
        }
        if (transfers == null) return false;
        transferCursor = 0; transferBest = -1; transferScore = -1e-12;
        transferSeedCount = 0; compoundingTransfers = false;
        return transferring = true;
    }

    private void transferStep() {
        if (compoundingTransfers) { compoundTransferStep(); return; }
        if (transferCursor < transfers.size()) {
            int first = transfers.first(transferCursor), second = transfers.second(transferCursor);
            for (int sign = 1; sign >= -1; sign -= 2) {
                charge();
                if (sign > 0 ? values[first].compareTo(upper[first]) >= 0 || values[second].compareTo(lower[second]) <= 0 :
                        values[first].compareTo(lower[first]) <= 0 || values[second].compareTo(upper[second]) >= 0) continue;
                double score = transferScore(first, second, sign);
                if (score < transferScore) { transferScore = score; transferBest = transferCursor; transferDirection = sign; }
                if (Double.isFinite(score)) {
                    int at = 0;
                    while (at < transferSeedCount && transferSeedScores[at] <= score) at++;
                    if (at < transferSeeds.length) {
                        for (int k = Math.min(transferSeedCount, transferSeeds.length - 1); k > at; k--) {
                            transferSeedScores[k] = transferSeedScores[k - 1]; transferSeeds[k] = transferSeeds[k - 1];
                        }
                        transferSeeds[at] = 2 * transferCursor + (sign < 0 ? 1 : 0); transferSeedScores[at] = score;
                        transferSeedCount = Math.min(transferSeedCount + 1, transferSeeds.length);
                    }
                }
            }
            transferCursor++;
            return;
        }
        if (transferBest < 0 && transferSeedCount > 0) {
            compoundingTransfers = true; compoundSeed = 0; compoundCursor = 0; return;
        }
        transferring = false;
        if (transferBest < 0) { stagnate(); return; }
        int first = transfers.first(transferBest), second = transfers.second(transferBest);
        BigInteger delta = BigInteger.valueOf(transferDirection);
        move(first, values[first].add(delta)); move(second, values[second].subtract(delta));
        transferMoves++; stale = 0;
    }

    private void compoundTransferStep() {
        if (compoundSeed >= transferSeedCount) { transferring = false; stagnate(); return; }
        int seed = transferSeeds[compoundSeed], candidate = compoundCursor++;
        if (compoundCursor == 2 * transfers.size()) { compoundCursor = 0; compoundSeed++; }
        int a = transfers.first(seed / 2), b = transfers.second(seed / 2);
        int c = transfers.first(candidate / 2), d = transfers.second(candidate / 2);
        charge();
        if (a == c || a == d || b == c || b == d) return;
        int sign = (candidate & 1) == 0 ? 1 : -1;
        if (sign > 0 ? values[c].compareTo(upper[c]) >= 0 || values[d].compareTo(lower[d]) <= 0 :
                values[c].compareTo(lower[c]) <= 0 || values[d].compareTo(upper[d]) >= 0) return;
        int firstSign = (seed & 1) == 0 ? 1 : -1;
        if (!(compoundTransferScore(a, b, firstSign, c, d, sign) < -1e-12)) return;
        BigInteger firstDelta = BigInteger.valueOf(firstSign), secondDelta = BigInteger.valueOf(sign);
        move(a, values[a].add(firstDelta)); move(b, values[b].subtract(firstDelta));
        move(c, values[c].add(secondDelta)); move(d, values[d].subtract(secondDelta));
        compoundTransfers++; stale = 0; transferring = false;
    }

    private double compoundTransferScore(int a, int b, int sign, int c, int d, int otherSign) {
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

    private double transferScore(int first, int second, int sign) {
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

    /** Cross a one-coordinate barrier without committing an expensive prefix. */
    private boolean pair() {
        if (values.length > 128 || retained && !compoundEligible) return false;
        // Stop only after a complete candidate evaluation and restore the
        // tentative first move. This private quota is independent of portfolio
        // slices; dense or multi-value walks keep ordinary jumps instead.
        long until = retained ? work + 32_768 : allowance;
        List<Integer> choices = new ArrayList<>();
        for (int i = 0; i < values.length; i++) if (jumps[i] != null) choices.add(i);
        choices.sort(Comparator.comparingDouble((Integer i) -> scores[i]).thenComparingInt(i -> i));
        BigInteger[] proposed = jumps.clone();
        double[] firstScores = scores.clone();
        int previous = last;
        for (int k = 0; k < Math.min(6, choices.size()) && work < until; k++) {
            int first = choices.get(k);
            BigInteger original = values[first];
            move(first, proposed[first]);
            for (int second = 0; second < values.length && work < until; second++) {
                charge();
                if (second == first || affected.get(second).isEmpty()) continue;
                recompute(second);
                if (jumps[second] != null && firstScores[first] + scores[second] < -1e-12) {
                    move(second, jumps[second]);
                    pairs++;
                    return true;
                }
            }
            move(first, original);
            last = previous;
        }
        return false;
    }

    private void perturb() {
        restarts++;
        int selected = random.nextInt(violated.cardinality());
        int row = violated.nextSetBit(0);
        while (selected-- > 0) row = violated.nextSetBit(row + 1);
        List<Integer> variables = new ArrayList<>();
        for (int id : rows.get(row).terms().keySet()) {
            charge();
            if (!lower[id].equals(upper[id]) && rows.get(row).terms().get(id).signum() != 0) variables.add(id);
        }
        if (variables.isEmpty()) return;
        int id = variables.get(random.nextInt(variables.size()));
        BigInteger a = rows.get(row).terms().get(id);
        BigInteger delta = floorDivide(residual[row].negate(), a);
        if (a.signum() < 0 && delta.multiply(a).compareTo(residual[row].negate()) > 0) delta = delta.add(BigInteger.ONE);
        BigInteger value = clamp(id, values[id].add(delta));
        if (value.equals(values[id])) {
            value = clamp(id, values[id].add(BigInteger.valueOf(random.nextBoolean() ? 1 : -1)));
        }
        if (!value.equals(values[id])) move(id, value);
    }

    private BigInteger clamp(int id, BigInteger value) {
        value = value.max(lower[id]);
        return upper[id] == null ? value : value.min(upper[id]);
    }

    private static BigInteger floorDivide(BigInteger a, BigInteger b) {
        BigInteger[] qr = a.divideAndRemainder(b);
        return qr[1].signum() != 0 && a.signum() != b.signum() ? qr[0].subtract(BigInteger.ONE) : qr[0];
    }

    private static double ratio(BigInteger a, BigInteger b) {
        if (a.signum() == 0) return 0;
        int left = Math.max(0, a.abs().bitLength() - 52), right = Math.max(0, b.bitLength() - 52);
        double value = a.shiftRight(left).doubleValue() / b.shiftRight(right).doubleValue();
        return Math.copySign(Math.max(1e-100, Math.min(1e100, Math.abs(Math.scalb(value, left - right)))), value);
    }

    private void charge() {
        budget.check();
        work++;
    }

    private boolean finish(String detail) {
        complete = true;
        budget.note("count_jump", detail + "; variables=" + values.length + "; rows=" + rows.size() +
                "; moves=" + moves + "; pairs=" + pairs + "; transfers=" + transferMoves + "; compound_transfers=" + compoundTransfers + "; bumps=" + bumps + "; perturbations=" + restarts + "; work=" + work);
        return true;
    }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public void close() {
        if (scout != null) scout.close();
        scout = null;
        if (transfers != null) transfers.close();
        transfers = null;
        budget.release(memory);
        memory = 0;
    }
}
