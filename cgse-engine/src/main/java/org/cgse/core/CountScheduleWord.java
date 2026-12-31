// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Joins already executed scan passes; every extra copy has exact prefix and count bounds. */
final class CountScheduleWord<K> implements AutoCloseable {
    record Jump<K>(SequenceSummary<K> summary, BigInteger[] counts, BigInteger copies, int passes) {
        // Only consecutive, unrepeated passes enter this window. Freeze their
        // suffix after reserving the copy, before appending anything to program.
        PlanStep body(List<PlanStep> program) {
            return new PlanStep.Sequence(program.subList(program.size() - passes, program.size()));
        }
    }

    private final PlanningBudget budget;
    private int passes, window = 2;
    private final BitSet fired, active;
    private BigInteger[] counts;
    private SequenceSummary<K> summary = SequenceSummary.empty();
    private long memory;

    CountScheduleWord(List<SequenceSummary<K>> actions, BigInteger[] original, PlanningBudget budget, BitSet fired) {
        this.budget = budget;
        this.fired = fired;
        active = fired == null ? null : new BitSet();
        // Optional working set, not a domain restriction. The ordinary passes,
        // ordering repairs and exact continuations remain available on refusal.
        if (original.length < 2) return;
        // Count every actual port, including coproducts outside the count rows.
        long ports = actions.stream().mapToLong(a -> a.required().size() + a.delta().size()).sum();
        long bits = 80;
        for (BigInteger count : original) bits = Math.max(bits, count.bitLength() + 80L);
        long bytes = 2048 + 256L * original.length +
                (1024L + 12L * ((bits + 7L) / 8)) * ports;
        if (!budget.tryReserve(bytes)) return;
        memory = bytes;
        try {
            counts = new BigInteger[original.length];
            Arrays.fill(counts, BigInteger.ZERO);
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }

    Jump<K> observe(SequenceSummary<K> next, BigInteger[] used, BigInteger[] remaining,
                    Map<K, BigInteger> held, Set<K> external) {
        if (memory == 0) return null;
        // A deterministic scan may revisit the same resource balance only
        // after more passes than there are actions. Grow an online checkpoint
        // geometrically, discarding the one-off startup prefix without keeping
        // a second history. Every prospective repeat still pays the full proof.
        if (passes == window) {
            int larger = window > Integer.MAX_VALUE / 2 ? Integer.MAX_VALUE : 2 * window;
            // If this pass activates another column, the word is
            // still growing. Keep its prefix so a first complete turn
            // can be shared with the saved repeat. Once exploration
            // stops expanding, shift the checkpoint as usual.
            boolean expanding = false;
            for (int i = fired == null ? 0 : fired.nextSetBit(0);
                 i >= 0 && i < counts.length; i = fired == null ? i + 1 : fired.nextSetBit(i + 1)) {
                budget.check();
                if (counts[i].signum() == 0 && used[i].signum() > 0) { expanding = true; break; }
            }
            if (!expanding) reset();
            window = larger;
        }
        // A startup action or exhausted branch cannot occur in another copy.
        // Keep only the current pass if an older part has become unrepeatable.
        if (active != null) active.or(fired);
        for (int i = nextActive(0); i < counts.length; i = nextActive(i + 1)) {
            budget.check();
            if (counts[i].add(used[i]).compareTo(remaining[i]) > 0) {
                reset();
                if (active != null) active.or(fired);
                break;
            }
        }
        BigInteger copies = null;
        for (int i = nextActive(0); i < counts.length; i = nextActive(i + 1)) {
            budget.check();
            counts[i] = counts[i].add(used[i]);
            if (counts[i].signum() > 0) {
                BigInteger bound = remaining[i].divide(counts[i]);
                copies = copies == null ? bound : copies.min(bound);
            }
        }
        if (copies == null || copies.signum() == 0) { reset(); return null; }
        Map<K, BigInteger> need = new LinkedHashMap<>(), delta = new LinkedHashMap<>(), peak = new LinkedHashMap<>();
        Set<K> keys = summary.keys(); keys.addAll(next.keys());
        for (K key : keys) {
            budget.check();
            need.put(key, summary.required(key).max(next.required(key).subtract(summary.delta(key))));
            delta.put(key, summary.delta(key).add(next.delta(key)));
            peak.put(key, summary.peak(key).max(summary.delta(key).add(next.peak(key))));
        }
        summary = SequenceSummary.owned(need, delta, peak);
        if (++passes < 2) return null;
        for (K key : keys) {
            budget.check();
            if (external.contains(key)) continue;
            BigInteger available = held.getOrDefault(key, BigInteger.ZERO);
            if (available.compareTo(summary.required(key)) < 0) return null;
            BigInteger change = summary.delta(key);
            if (change.signum() < 0)
                copies = copies.min(available.subtract(summary.required(key)).divide(change.negate()).add(BigInteger.ONE));
        }
        return new Jump<>(summary, counts.clone(), copies, passes);
    }

    // Sparse passes must retain earlier-only actions when checking another copy.
    int nextActive(int from) {
        if (active == null) return from;
        int id = active.nextSetBit(from);
        return id < 0 ? counts.length : id;
    }

    void reset() {
        passes = 0; window = 2; summary = SequenceSummary.empty();
        if (counts != null) {
            if (active == null) Arrays.fill(counts, BigInteger.ZERO);
            else {
                for (int i = nextActive(0); i < counts.length; i = nextActive(i + 1)) counts[i] = BigInteger.ZERO;
                active.clear();
            }
        }
    }

    @Override public void close() {
        reset(); counts = null;
        budget.release(memory); memory = 0;
    }
}
