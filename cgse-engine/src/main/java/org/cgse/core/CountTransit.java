// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.ExactLinearProgram.Constraint;

/**
 * A feasible transport flow fixes one net balance at each end. A directed
 * residual cycle changes no balance. Only side rows touched by that cycle
 * affect the exact sum of positive violations. A local minimum says nothing
 * about the original constraints, so this frontier exports witnesses only.
 */
final class CountTransit implements CountContinuation {
    private record Effect(int row, BigInteger coefficient) {}

    private final List<Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final PlanningBudget.Meter meter = new PlanningBudget.Meter();
    private final List<Constraint> pure = new ArrayList<>(), side = new ArrayList<>();
    private final List<List<Integer>> adjacency = new ArrayList<>();
    private final List<Constraint> core = new ArrayList<>();
    private final Map<Map<Integer, BigInteger>, Integer> sideIndex = new HashMap<>();
    private final List<List<Effect>> effects = new ArrayList<>();
    private final List<Integer> violations = new ArrayList<>();
    private CountCarrierPrices.Cover cover;
    private CountNetwork seed;
    private BigInteger[] low, high, point, gap, slope, result;
    private int[] compact, source, destination, slot, queue, cycle;
    private Integer[] touched;
    private int current, selected, initialized, length, affected, row;
    private Iterator<Map.Entry<Integer, BigInteger>> anchors;
    private long bytes, limit, progress;
    private boolean paused, done, safe;

    CountTransit(List<Constraint> rows, BigInteger[] low, BigInteger[] high, long terms,
                 PlanningBudget budget, long grant) {
        this.rows = rows;
        this.lower = low;
        this.upper = high;
        this.budget = budget;
        resume(grant);
        long memory = 4096 + 512L * low.length + 640L * rows.size() + 192L * terms;
        if (!budget.tryReserve(memory)) done = true;
        else bytes = memory;
    }

    @Override public long work() { return meter.search(); }
    @Override public long progress() { return progress + (seed == null ? 0 : seed.progress()); }
    @Override public boolean paused() { return paused; }
    @Override public BigInteger[] counts() { return result == null ? null : result.clone(); }
    @Override public boolean matches(List<Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return rows == this.rows && Arrays.equals(low, this.lower) && Arrays.equals(high, this.upper);
    }
    @Override public void resume(long grant) {
        limit = CountContinuation.deadline(work(), grant, budget);
        paused = false;
    }
    @Override public void close() {
        if (seed != null) seed.close();
        seed = null;
        budget.release(bytes);
        bytes = 0;
    }

    @Override public boolean step() {
        if (done) return true;
        if (work() >= limit) return paused = true;
        try (var ignored = meter.enter(budget)) {
            if (point == null) {
                if (seed == null) return done = !prepare();
                if (!seed.step()) return false;
                point = seed.counts();
                progress += seed.progress();
                seed.close();
                seed = null;
                if (point == null) return done = true;
                initialize();
                if (side.isEmpty()) return restart();
                return false;
            }
            if (initialized < side.size()) {
                index(initialized++);
                return initialized == side.size() && restart();
            }
            while (anchors == null || !anchors.hasNext()) {
                if (row == violations.size()) {
                    if (!safe) return done = true;
                    safe = false;
                    row = 0;
                }
                anchors = side.get(violations.get(row++)).terms().entrySet().iterator();
            }
            var entry = anchors.next();
            budget.check();
            int start = entry.getValue().signum() < 0 ? entry.getKey() : ~entry.getKey();
            if (slack(start).signum() > 0 && path(start) && descend()) {
                progress++;
                return restart();
            }
            return false;
        }
    }

    private boolean prepare() {
        if (compact == null) {
            int n = 0;
            compact = new int[lower.length];
            for (int j = 0; j < lower.length; j++) {
                budget.check();
                if (upper[j] == null) return false;
                compact[j] = lower[j].equals(upper[j]) ? -1 : n++;
            }
            if (n == 0) return false;
            source = new int[n];
            destination = new int[n];
            low = new BigInteger[n];
            high = new BigInteger[n];
            Arrays.fill(source, -1);
            Arrays.fill(destination, -1);
            for (int j = 0; j < compact.length; j++) if (compact[j] >= 0) {
                low[compact[j]] = lower[j];
                high[compact[j]] = upper[j];
                effects.add(new ArrayList<>());
            }
            return true;
        }
        if (current < rows.size()) return project(rows.get(current++));
        // Overlapping pure rows can be extra constraints. Resolve only
        // ambiguous endpoints and put all displaced rows in the side index.
        if (source == null || destination == null) {
            if (cover == null) cover = new CountCarrierPrices.Cover(pure, low.length, source == null ? -1 : 1, null);
            if (!cover.step(budget)) return true;
            if (cover.result() == null) return false;
            if (source == null) source = cover.result();
            else destination = cover.result();
            cover = null;
            return true;
        }
        if (selected < pure.size()) {
            int i = selected++;
            var row = pure.get(i);
            var e = row.terms().entrySet().iterator().next();
            boolean increment = e.getValue().signum() < 0;
            var ends = increment ? source : destination;
            if (ends[e.getKey()] != i) return addSide(row);
            var arcs = new ArrayList<Integer>();
            adjacency.add(arcs);
            budget.wordOperations(0, row.terms().size());
            for (int j : row.terms().keySet()) {
                ends[j] = core.size();
                arcs.add(increment ? j : ~j);
            }
            core.add(row);
            return true;
        }
        for (int j = 0; j < low.length; j++) if (source[j] < 0 || destination[j] < 0) return false;
        seed = CountNetwork.seed(core, low, high, budget, source, destination);
        return true;
    }

    // Projection may reveal a pair of disjoint bounds hidden by a fixed
    // coordinate. Stop this trial and leave the proof to the exact owner.
    private boolean addSide(Constraint row) {
        budget.wordOperations(row.terms().size(), row.terms().size());
        var opposite = new HashMap<Integer, BigInteger>();
        row.terms().forEach((i, a) -> opposite.put(i, a.negate()));
        var other = sideIndex.get(opposite);
        if (other != null && row.upper().add(side.get(other).upper()).signum() < 0) return false;
        // Coalesce equal left sides before building the residual incidence.
        // Otherwise a fixed coordinate can turn a single move into thousands
        // of identical slope updates and distort the local violation metric.
        var prior = sideIndex.putIfAbsent(row.terms(), side.size());
        if (prior == null) side.add(row);
        else if (row.upper().compareTo(side.get(prior).upper()) < 0) side.set(prior, row);
        return true;
    }

    private boolean project(Constraint row) {
        var terms = new LinkedHashMap<Integer, BigInteger>();
        var bound = row.upper();
        int signs = 0;
        budget.check();
        for (var e : row.terms().entrySet()) {
            int j = e.getKey();
            var a = e.getValue();
            budget.check();
            if (a.signum() == 0) continue;
            if (compact[j] < 0) bound = bound.subtract(a.multiply(lower[j]));
            else {
                terms.put(compact[j], a);
                signs |= a.abs().equals(BigInteger.ONE) ? a.signum() > 0 ? 1 : 2 : 3;
            }
        }
        if (terms.isEmpty()) return bound.signum() >= 0;
        if (terms.size() == 1) {
            var e = terms.entrySet().iterator().next();
            var a = e.getValue();
            if (a.multiply((a.signum() > 0 ? high : low)[e.getKey()]).compareTo(bound) <= 0) return true;
        }
        var reduced = new Constraint(terms, bound);
        if (terms.size() < 2 || signs == 3) return addSide(reduced);
        int[] ends = signs == 2 ? source : destination;
        if (ends != null) for (int j : terms.keySet()) {
            if (ends[j] >= 0) {
                if (signs == 2) source = null;
                else destination = null;
                break;
            }
            ends[j] = pure.size();
        }
        pure.add(reduced);
        return true;
    }

    private void initialize() {
        int m = adjacency.size();
        slot = new int[m];
        queue = new int[m];
        cycle = new int[m];
        touched = new Integer[side.size()];
        slope = new BigInteger[side.size()];
        gap = new BigInteger[side.size()];
    }

    private void index(int i) {
        var row = side.get(i);
        var v = row.upper().negate();
        for (var e : row.terms().entrySet()) {
            budget.check();
            effects.get(e.getKey()).add(new Effect(i, e.getValue()));
            v = v.add(point[e.getKey()].multiply(e.getValue()));
        }
        gap[i] = v;
    }

    private boolean restart() {
        row = 0;
        anchors = null;
        safe = true;
        violations.clear();
        for (int i = 0; i < gap.length; i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (gap[i].signum() > 0) violations.add(i);
        }
        if (violations.isEmpty()) {
            budget.wordOperations(0, lower.length);
            result = lower.clone();
            for (int i = 0; i < compact.length; i++) if (compact[i] >= 0) result[i] = point[compact[i]];
            return done = true;
        }
        violations.sort((i, j) -> {
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(gap[i].bitLength(), gap[j].bitLength()));
            return gap[j].compareTo(gap[i]);
        });
        return false;
    }

    // j is a forward arc and ~j its reverse. The start arc improves a violated
    // row. Prefer paths whose individual arcs do no damage at a unit step.
    private int target(int e) { return e < 0 ? source[~e] : destination[e]; }
    private BigInteger slack(int e) {
        return e < 0 ? point[~e].subtract(low[~e]) : high[e].subtract(point[e]);
    }
    private boolean open(int e) {
        int j = e < 0 ? ~e : e;
        budget.operation(PlanningBudget.Operation.INTEGER, point[j].bitLength());
        return e < 0 ? point[j].compareTo(low[j]) > 0 : point[j].compareTo(high[j]) < 0;
    }
    private boolean protects(int e) {
        for (var effect : effects.get(e < 0 ? ~e : e)) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (e < 0 ? effect.coefficient.signum() >= 0 : effect.coefficient.signum() <= 0) continue;
            var g = gap[effect.row];
            if (g.signum() >= 0) return false;
            budget.operation(PlanningBudget.Operation.INTEGER, g.bitLength());
            if (e < 0 ? g.compareTo(effect.coefficient) > 0 : g.negate().compareTo(effect.coefficient) < 0) return false;
        }
        return true;
    }
    // A sparse set of reached vertices. Each queue entry is its incoming
    // edge, so we also have the predecessor for free. Slots from an older
    // path are valid only if the current queue maps them back to the vertex.
    private boolean path(int start) {
        int root = target(start), goal = target(~start), end = 1;
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        slot[root] = 0;
        queue[0] = start;
        for (int head = 0; head < end; head++) {
            for (int e : adjacency.get(target(queue[head]))) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int v = target(e), at = slot[v];
                if (e == ~start || (at < end && target(queue[at]) == v) ||
                        !open(e) || safe && !protects(e)) continue;
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                slot[v] = end;
                queue[end++] = e;
                if (v == goal) {
                    length = 0;
                    cycle[length++] = start;
                    while (v != root) {
                        int previous = queue[slot[v]];
                        cycle[length++] = previous;
                        v = target(~previous);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    private boolean descend() {
        for (int i = 0; i < affected; i++) slope[touched[i]] = null;
        affected = 0;
        var cap = slack(cycle[0]);
        for (int i = 0; i < length; i++) {
            int e = cycle[i];
            cap = cap.min(slack(e));
            for (var effect : effects.get(e < 0 ? ~e : e)) {
                budget.check();
                int r = effect.row;
                if (slope[r] == null) {
                    touched[affected++] = r;
                    slope[r] = BigInteger.ZERO;
                }
                slope[r] = e < 0 ? slope[r].subtract(effect.coefficient) : slope[r].add(effect.coefficient);
            }
        }
        var step = minimum(cap);
        if (step.signum() <= 0) return false;
        for (int i = 0; i < length; i++) {
            budget.check();
            int e = cycle[i];
            if (e < 0) point[~e] = point[~e].subtract(step);
            else point[e] = point[e].add(step);
        }
        for (int i = 0; i < affected; i++) {
            budget.check();
            int r = touched[i];
            gap[r] = gap[r].add(slope[r].multiply(step));
        }
        return true;
    }

    // Along the cycle g_i+d_i*t each nonconstant row has at most one
    // positive breakpoint. The right derivative jumps there by |d_i|.
    // An integer minimum is either the floor or the ceiling of the first
    // minimizer of this convex function, clipped to the residual capacity.
    private BigInteger minimum(BigInteger cap) {
        int n = 0;
        BigInteger derivative = BigInteger.ZERO;
        for (int i = 0; i < affected; i++) {
            budget.check();
            int r = touched[i];
            var a = slope[r];
            if (gap[r].signum() > 0 || gap[r].signum() == 0 && a.signum() > 0) derivative = derivative.add(a);
            if (gap[r].signum() * a.signum() < 0) {
                touched[i] = touched[n];
                touched[n++] = r;
            }
        }
        if (derivative.signum() >= 0) return BigInteger.ZERO;
        Arrays.sort(touched, 0, n, (i, j) -> {
            int bits = Math.max(gap[i].bitLength() + slope[j].bitLength(), gap[j].bitLength() + slope[i].bitLength());
            budget.operations(PlanningBudget.Operation.INTEGER, bits, 3);
            return gap[i].multiply(slope[j]).abs().compareTo(gap[j].multiply(slope[i]).abs());
        });
        for (int i = 0; i < n; i++) {
            int r = touched[i];
            budget.check();
            derivative = derivative.add(slope[r].abs());
            if (derivative.signum() < 0) continue;
            var qr = gap[r].abs().divideAndRemainder(slope[r].abs());
            if (qr[0].compareTo(cap) >= 0) break;
            if (qr[1].signum() == 0) return qr[0];
            var ceil = qr[0].add(BigInteger.ONE);
            return falling(ceil) ? ceil : qr[0];
        }
        return cap;
    }

    private boolean falling(BigInteger k) {
        var diff = BigInteger.ZERO;
        for (int i = 0; i < affected; i++) {
            int r = touched[i];
            budget.operations(PlanningBudget.Operation.INTEGER, k.bitLength() + slope[r].bitLength(), 4);
            var next = gap[r].add(slope[r].multiply(k));
            diff = diff.add(next.max(BigInteger.ZERO)).subtract(next.subtract(slope[r]).max(BigInteger.ZERO));
        }
        return diff.signum() < 0;
    }
}
