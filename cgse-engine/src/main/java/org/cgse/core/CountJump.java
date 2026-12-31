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

    private final CountJumpActivity point;
    private final SplittableRandom random = new SplittableRandom(0x49f6b58dL);
    private BigInteger[] counts;
    private long improvements;
    private double bestViolation = Double.POSITIVE_INFINITY;
    private int restarts, stale, pairs;
    private boolean complete, paused, stalled;
    private long restartProgress = -1;
    private int first = -1, nextEdge, nextTerm, partner;
    private final BitSet partners = new BitSet();
    private record Transfer(int first, int second, int sign) {}
    // A few ranked starts seed a second exchange, with no cap on the
    // directions inspected in either pass. This cannot establish a bound.
    private final Transfer[] transferSeeds = new Transfer[4];
    private final double[] transferSeedScores = new double[transferSeeds.length];
    private int transferSeedCount, compoundSeed = -1, compoundTransfers, transferMoves;
    private AnytimeQueue services;
    private boolean scoutAttempted;
    private CountJump scout;

    CountJump(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
              PlanningBudget budget, BigInteger[] initial) {
        this(new CountJumpActivity(rows, lower, upper, budget, initial));
    }

    /** Take ownership of a live incidence index. */
    CountJump(CountJumpActivity point) {
        this.point = point;
        complete = !point.admitted();
    }

    boolean paused() {
        return paused;
    }

    void resume() {
        if (!paused) throw new IllegalStateException("Jump search is not paused");
        paused = false;
        complete = false;
    }

    /**
     * Sum of positive row violations in units of the largest coefficient in
     * each row, at the best point visited. Only compare binary walks with a
     * dense resource row. This is a priority hint, never a feasibility test.
     */
    double binaryShortfall() {
        return !point.deferred() ? Double.POSITIVE_INFINITY : bestViolation;
    }

    /** Repeated visits to the same best point earn no new reward. */
    long progress() {
        return improvements;
    }

    boolean step() {
        if (complete) return true;
        // Validate a complete point before an unrelated walk can use the remaining work.
        if (scout == null || point.violated.isEmpty()) return advance();
        if (scout.point.violated.isEmpty()) return scoutResult();
        var ticket = services.select();
        try (var turn = ticket.begin()) {
            return ticket.key() == this ? advance() : scoutResult();
        }
    }

    private boolean scoutResult() {
        long before = scout.point.work;
        boolean done;
        try { done = scout.advance(); }
        finally { point.work += scout.point.work - before; }
        if (!done) return false;
        counts = scout.counts();
        transferMoves += scout.transferMoves;
        compoundTransfers += scout.compoundTransfers;
        pairs += scout.pairs;
        scout.close();
        scout = null;
        services = null;
        return counts != null && finish("verified_exchange_witness");
    }

    private boolean advance() {
        if (stalled) return finish("stationary_neighborhood");
        if (paused) return finish("perturbation_pause");
        point.charge();
        if (point.indexing()) {
            point.indexRow();
            return false;
        }
        if (first >= 0) { pairStep(); return false; }
        if (point.violation < bestViolation - 1e-12 * Math.max(1, Math.abs(point.violation))) {
            bestViolation = point.violation;
            improvements++;
        }
        if (point.violated.isEmpty()) {
            // Re-evaluate the original rows instead of trusting cached deltas.
            for (int i = 0; i < point.values.length; i++) {
                point.charge();
                if (point.values[i].compareTo(point.lower[i]) < 0 || point.upper[i] != null && point.values[i].compareTo(point.upper[i]) > 0)
                    throw new IllegalStateException("Jump count outside domain");
            }
            for (var row : point.rows) {
                BigInteger sum = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    point.charge();
                    sum = sum.add(term.getValue().multiply(point.values[term.getKey()]));
                }
                if (sum.compareTo(row.upper()) > 0) throw new IllegalStateException("Jump count violates original row");
            }
            counts = point.values.clone();
            return finish("verified_witness");
        }
        if (point.pendingScores()) {
            point.refresh();
            return false;
        }
        int best = -1;
        // Compound moves can need both endpoints, including an initially
        // unfavourable one. Keep their original scores and complete scan.
        double bestScore = Double.POSITIVE_INFINITY;
        BitSet scan = point.candidates();
        for (int i = scan.nextSetBit(0); i >= 0; i = scan.nextSetBit(i + 1)) {
            point.charge();
            if (point.target(i) == null) continue;
            double score = point.gain(i);
            if (best < 0 || score < bestScore || score == bestScore && i != point.last && best == point.last) {
                best = i;
                bestScore = score;
            }
        }
        if (best >= 0 && bestScore < -1e-12) {
            point.move(best, point.target(best));
            stale = 0;
        } else if ((point.probe || point.inlinePairs && stale == 0) && !point.movable.isEmpty()) {
            transferSeedCount = 0;
            compoundSeed = -1;
            nextSource();
        } else if (beginScout()) {
            return false;
        } else {
            stagnate();
        }
        return false;
    }

    private void stagnate() {
        // Close only the improving neighborhood, never the ordinary walk.
        if (point.probe) {
            stalled = true;
            return;
        }
        point.bump();
        if (++stale >= 4 || point.bumps % 32 == 0) {
            // A complete perturbation epoch without an improved residual
            // lets another strategy run. Commit the perturbation before
            // parking, so a resumed walk preserves the same random stream
            // and verifies any solution immediately.
            boolean unchanged = restartProgress == improvements;
            restartProgress = improvements;
            perturb();
            stale = 0;
            paused = scout == null && unchanged && !point.violated.isEmpty();
        }
    }

    /** A dense exchange can take quadratic time. Preserve the ordinary
     * trajectory as a separate competitor while a stalled point is probed. */
    private boolean beginScout() {
        if (point.probe || scoutAttempted || (point.wideDomains ? !point.transferable : point.inlinePairs)) return false;
        scoutAttempted = true;
        long bytes = 2048L + 192L * point.values.length + 112L * point.rows.size();
        if (!point.budget.tryReserveSpare(bytes)) return false;
        try {
            point.budget.operation(PlanningBudget.Operation.SCAN, point.values.length);
            point.budget.operation(PlanningBudget.Operation.SCAN, point.rows.size());
            services = new AnytimeQueue(point.budget);
            scout = new CountJump(new CountJumpActivity(point, bytes));
            services.add(scout);
            services.add(this);
        } finally {
            if (scout == null) point.budget.release(bytes);
        }
        return true;
    }

    /** Iterate shared-row neighbors once per source. The point and its
     * weights are immutable during a scan, including across handoffs.
     * Rewalk the incidence lists for the best compound starts instead
     * of retaining a quadratic set of directions. */
    private void nextSource() {
        first = point.movable.nextSetBit(first + 1);
        nextEdge = nextTerm = 0;
        partner = first;
        partners.clear();
    }

    private void pairStep() {
        var edges = point.affected.get(first);
        if (nextEdge < edges.size()) {
            int r = edges.get(nextEdge).row;
            if (!point.wideDomains || point.transferRows.get(r)) {
                var group = point.neighbors.get(r);
                do {
                    point.charge();
                    int other = group.get(nextTerm++).variable;
                    if (other > first) partners.set(other);
                } while (nextTerm < group.size() && nextTerm % Long.SIZE != 0);
                if (nextTerm < group.size()) return;
            }
            nextTerm = 0;
            nextEdge++;
            return;
        }
        int other = partners.nextSetBit(partner + 1);
        if (other >= 0) {
            partner = other;
            if (point.wideDomains) transfer(first, other);
            else binaryPair(first, other);
            return;
        }
        nextSource();
        if (first >= 0) return;
        if (point.wideDomains && transferSeedCount > 0) {
            if (transferSeedScores[0] < -1e-12) {
                apply(transferSeeds[0]);
                transferMoves++;
                return;
            }
            if (++compoundSeed < transferSeedCount) {
                nextSource();
                return;
            }
        }
        stagnate();
    }

    private void apply(Transfer t) {
        var delta = BigInteger.valueOf(t.sign);
        point.move(t.first, point.values[t.first].add(delta));
        point.move(t.second, point.values[t.second].subtract(delta));
    }

    private void transfer(int a, int b) {
        var seed = compoundSeed < 0 ? null : transferSeeds[compoundSeed];
        if (seed != null && (seed.first == a || seed.first == b || seed.second == a || seed.second == b)) return;
        for (int sign = 1; sign >= -1; sign -= 2) {
            point.charge();
            if (sign > 0 ? point.values[a].compareTo(point.upper[a]) >= 0 || point.values[b].compareTo(point.lower[b]) <= 0 :
                    point.values[a].compareTo(point.lower[a]) <= 0 || point.values[b].compareTo(point.upper[b]) >= 0) continue;
            if (seed == null) {
                double score = point.transferScore(a, b, sign);
                if (!Double.isFinite(score)) continue;
                int at = 0;
                while (at < transferSeedCount && transferSeedScores[at] <= score) at++;
                if (at < transferSeeds.length) {
                    for (int k = Math.min(transferSeedCount, transferSeeds.length - 1); k > at; k--) {
                        transferSeedScores[k] = transferSeedScores[k - 1];
                        transferSeeds[k] = transferSeeds[k - 1];
                    }
                    transferSeeds[at] = new Transfer(a, b, sign);
                    transferSeedScores[at] = score;
                    transferSeedCount = Math.min(transferSeedCount + 1, transferSeeds.length);
                }
            } else if (point.compoundTransferScore(seed.first, seed.second, seed.sign, a, b, sign) < -1e-12) {
                apply(seed);
                apply(new Transfer(a, b, sign));
                compoundTransfers++;
                first = -1;
                return;
            }
        }
    }

    private void binaryPair(int a, int b) {
        if (!point.improvingPair(a, b)) return;
        BigInteger second = point.target(b);
        point.move(a, point.target(a));
        point.move(b, second);
        pairs++;
        first = -1;
    }

    private void perturb() {
        restarts++;
        int selected = random.nextInt(point.violated.cardinality());
        int row = point.violated.nextSetBit(0);
        while (selected-- > 0) row = point.violated.nextSetBit(row + 1);
        List<Integer> variables = new ArrayList<>();
        for (int id : point.rows.get(row).terms().keySet()) {
            point.charge();
            if (!point.lower[id].equals(point.upper[id]) && point.rows.get(row).terms().get(id).signum() != 0) variables.add(id);
        }
        if (variables.isEmpty()) return;
        int id = variables.get(random.nextInt(variables.size()));
        BigInteger value = point.repair(id, row);
        if (value.equals(point.values[id])) {
            value = point.clamp(id, point.values[id].add(BigInteger.valueOf(random.nextBoolean() ? 1 : -1)));
        }
        if (!value.equals(point.values[id])) point.move(id, value);
    }

    private boolean finish(String detail) {
        complete = true;
        point.budget.note("count_jump", detail + "; variables=" + point.values.length + "; rows=" + point.rows.size() +
                "; moves=" + point.moves + "; pairs=" + pairs + "; transfers=" + transferMoves + "; compound_transfers=" + compoundTransfers + "; bumps=" + point.bumps + "; perturbations=" + restarts + "; work=" + point.work);
        return true;
    }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public void close() {
        if (scout != null) scout.close();
        scout = null;
        services = null;
        point.close();
    }
}
