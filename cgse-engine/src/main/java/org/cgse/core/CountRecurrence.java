// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Construct repeated subprograms before expanding their trace. Failure is only a heuristic miss. */
final class CountRecurrence<K> implements AutoCloseable {

    private final CountScheduleInput<K> model;
    private final BigInteger[] counts;
    private final List<SequenceSummary<K>> recipes;
    private final PlanningBudget budget;
    // Each insertion nests the old word below at least one Sequence.
    private static final int MAX_DEPTH = 120;
    private int[] active;
    private int cursor, size;
    private final IdentityHashMap<PlanStep, Integer> depths = new IdentityHashMap<>();
    private SequenceSummary<K> summary = SequenceSummary.empty();
    private PlanStep body, witness;
    private BigInteger period;
    private long memory;
    private boolean complete;

    // RegionCounts has no precomputed summaries. Do not materialize
    // every inactive alternative before checking the frequencies.
    CountRecurrence(CountScheduleInput<K> model, BigInteger[] counts, PlanningBudget budget) {
        this(model, counts, null, budget);
    }

    CountRecurrence(CountScheduleInput<K> model, BigInteger[] counts, List<SequenceSummary<K>> recipes, PlanningBudget budget) {
        this.model = model;
        this.counts = counts;
        this.recipes = recipes;
        this.budget = budget;
        complete = model.graphMode != GraphMode.FULL || counts.length < 3 || !prepare();
    }

    private boolean prepare() {
        // Only positive firings contribute to depth or to the physical
        // workspace. Keep registration order within each frequency.
        int capacity = Math.min(counts.length, MAX_DEPTH + 1);
        long index = 64L + 4L * capacity;
        if (!budget.tryReserveSpare(index)) return false;
        try {
            active = new int[capacity];
            int distinct = 0;
            long ports = 0;
            for (int i = 0; i < counts.length; ++i) {
                budget.wordOperations(0, 1);
                BigInteger value = counts[i];
                if (value.signum() == 0) continue;
                if (value.signum() < 0) return false;
                var recipe = model.recipes.get(i);
                if (size == capacity || recipe.batchSensitiveInputs()) return false;
                ports += recipe.inputs().size() + (long) recipe.outputs().size();
                int at = size;
                while (at > 0 && counts[active[at - 1]].compareTo(value) < 0) --at;
                budget.wordOperations(0, 1 + 2 * (size - at));
                if (at == 0 || !counts[active[at - 1]].equals(value)) {
                    // Whole copies of the previous body must fit in the
                    // next layer. A bad pair makes this construction impossible.
                    if (at > 0 && !divides(value, counts[active[at - 1]]) ||
                            at < size && !divides(counts[active[at]], value)) return false;
                    ++distinct;
                }
                System.arraycopy(active, at, active, at + 1, size - at);
                active[at] = i;
                ++size;
            }
            if (distinct < 3) return false;
            // A constant number of summaries coexist. Physical ports
            // include outputs absent from the constrained rows. The exact
            // counters grow by at most the width of the largest frequency
            // plus the input word and a bounded sum over the active set.
            long bits = counts[active[0]].bitLength();
            long nodes = 1024 + 288L * size + 32 * bits;
            long perPort = 1536 + 3 * bits;
            if (ports > (budget.availableBytes() - nodes) / perPort) return false;
            long bytes = nodes + ports * perPort;
            if (!budget.tryReserveSpare(bytes)) return false;
            memory = index + bytes;
            return true;
        } finally {
            if (memory == 0) {
                active = null;
                budget.release(index);
            }
        }
    }

    private boolean divides(BigInteger a, BigInteger b) {
        if (a.equals(BigInteger.ONE)) return true;
        budget.operation(PlanningBudget.Operation.INTEGER, b.bitLength());
        return b.remainder(a).signum() == 0;
    }

    boolean step() {
        if (complete) return true;
        if (cursor == size) {
            if (body != null && funded(scale(summary, period))) {
                PlanStep candidate = repeat(body, period);
                if (depth(candidate) <= MAX_DEPTH) witness = candidate;
            }
            complete = true;
            if (witness != null) budget.note("count_recurrence", "verified_shared_program; recipes=" + size);
            return true;
        }
        BigInteger next = counts[active[cursor]];
        BigInteger ratio = period == null ? BigInteger.ZERO : period.divide(next);
        for (int j = cursor; j < size && counts[active[j]].equals(next); ++j) {
            budget.wordOperations(0, 1);
            int i = active[j];
            var middle = recipes == null ? SequenceSummary.recipe(model.recipes.get(i)) : recipes.get(i);
            Set<BigInteger> cuts = new LinkedHashSet<>(List.of(ratio.divide(BigInteger.TWO), ratio, BigInteger.ZERO));
            BigInteger interior = insertion(middle, ratio);
            if (interior != null) cuts.add(interior);
            for (BigInteger before : cuts) {
                budget.check();
                BigInteger after = ratio.subtract(before);
                SequenceSummary<K> candidate = middle;
                if (before.signum() > 0) candidate = scale(summary, before).then(candidate);
                if (after.signum() > 0) candidate = candidate.then(scale(summary, after));
                if (!funded(candidate)) continue;
                List<PlanStep> children = new ArrayList<>();
                if (before.signum() > 0) children.add(repeat(body, before));
                children.add(new PlanStep.Batch(model.recipes.get(i).id(), 1));
                if (after.signum() > 0) children.add(repeat(body, after));
                body = children.size() == 1 ? children.get(0) : new PlanStep.Sequence(children);
                // Leave headroom for assembly and the persisted program envelope.
                if (depth(body) > MAX_DEPTH) return stop();
                summary = candidate;
                if (j > cursor) {
                    budget.wordOperations(0, j - cursor);
                    System.arraycopy(active, cursor, active, cursor + 1, j - cursor);
                }
                ++cursor;
                period = next;
                return false;
            }
        }
        return stop();
    }

    private boolean funded(SequenceSummary<K> candidate) {
        for (var entry : candidate.required().entrySet()) {
            budget.check();
            if (!model.external.contains(entry.getKey()) && entry.getValue().compareTo(PlanningInventory.exactAmount(model.stock, entry.getKey())) > 0) return false;
        }
        return true;
    }

    /** Exact feasible interval for S^a ; R ; S^(n-a), including shared inputs. */
    private BigInteger insertion(SequenceSummary<K> middle, BigInteger times) {
        if (times.compareTo(BigInteger.TWO) < 0) return null;
        BigInteger[] interval = { BigInteger.ONE, times.subtract(BigInteger.ONE) };
        Set<K> keys = summary.keys();
        keys.addAll(middle.keys());
        for (K key : keys) if (!model.external.contains(key)) {
            budget.check();
            BigInteger stock = PlanningInventory.exactAmount(model.stock, key);
            BigInteger delta = summary.delta(key), loss = delta.negate().max(BigInteger.ZERO);
            // Prefix, insertion, suffix requirements are affine in a whenever
            // both copies of S are nonempty. Endpoints are tried separately.
            if (!constrain(interval, loss, stock.subtract(summary.required(key)).add(loss)) ||
                    !constrain(interval, delta.negate(), stock.subtract(middle.required(key))) ||
                    !constrain(interval, loss.add(delta).negate(), stock.subtract(summary.required(key))
                            .subtract(loss.multiply(times.subtract(BigInteger.ONE))).add(middle.delta(key))))
                return null;
        }
        return interval[0];
    }

    private static boolean constrain(BigInteger[] interval, BigInteger coefficient, BigInteger upper) {
        if (coefficient.signum() == 0) return upper.signum() >= 0;
        if (coefficient.signum() > 0) {
            BigInteger[] qr = upper.divideAndRemainder(coefficient);
            BigInteger floor = qr[0].subtract(qr[1].signum() < 0 ? BigInteger.ONE : BigInteger.ZERO);
            interval[1] = interval[1].min(floor);
        } else {
            BigInteger positive = coefficient.negate(), value = upper.negate();
            BigInteger[] qr = value.divideAndRemainder(positive);
            BigInteger ceil = qr[0].add(qr[1].signum() > 0 ? BigInteger.ONE : BigInteger.ZERO);
            interval[0] = interval[0].max(ceil);
        }
        return interval[0].compareTo(interval[1]) <= 0;
    }

    private SequenceSummary<K> scale(SequenceSummary<K> source, BigInteger times) {
        if (times.signum() == 0) return SequenceSummary.empty();
        if (times.equals(BigInteger.ONE)) return source;
        Map<K, BigInteger> required = new LinkedHashMap<>(), delta = new LinkedHashMap<>(), peak = new LinkedHashMap<>();
        for (K key : source.keys()) {
            budget.check();
            BigInteger change = source.delta(key);
            required.put(key, source.required(key).add(change.negate().max(BigInteger.ZERO).multiply(times.subtract(BigInteger.ONE))));
            delta.put(key, change.multiply(times));
            peak.put(key, source.peak(key).add(change.max(BigInteger.ZERO).multiply(times.subtract(BigInteger.ONE))));
        }
        return SequenceSummary.owned(required, delta, peak);
    }

    private int depth(PlanStep step) {
        Integer known = depths.get(step);
        if (known != null) return known;
        budget.check();
        int result = 0;
        if (step instanceof PlanStep.Repeat repeat) result = 1 + depth(repeat.body());
        else if (step instanceof PlanStep.Sequence sequence)
            for (PlanStep child : sequence.children()) result = Math.max(result, 1 + depth(child));
        depths.put(step, result);
        return result;
    }

    private static PlanStep repeat(PlanStep body, BigInteger times) {
        return times.equals(BigInteger.ONE) ? body : PlanStep.repeat(body, times);
    }

    private boolean stop() {
        complete = true;
        return true;
    }

    PlanStep witness() {
        return witness;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
