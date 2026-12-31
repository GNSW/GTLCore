// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Request-scoped, exclusively leased fixed-multiset work; never a negative result cache. */
final class CountScheduleContinuations<K> implements AutoCloseable, PlanningBudget.Reclaimable {

    private final RecipeCountModel<K> model;
    private final PlanningBudget budget;
    private final Deque<CountSchedule<K>> paused = new ArrayDeque<>();
    private final LinkedHashMap<List<BigInteger>, Witness> witnesses = new LinkedHashMap<>();
    final CountProgramSummaries<K> programs;

    private record Witness(PlanStep program, long bytes) {}

    CountScheduleContinuations(RecipeCountModel<K> model, PlanningBudget budget) {
        this.model = model;
        this.budget = budget;
        programs = new CountProgramSummaries<>(budget);
    }

    CountSchedule<K> acquire(BigInteger[] counts) {
        synchronized (this) {
            for (var iterator = paused.iterator(); iterator.hasNext();) {
                CountSchedule<K> result = iterator.next();
                if (!result.sameCounts(counts)) continue;
                iterator.remove();
                budget.note("count_schedule_reuse", "resumed; exact_original_counts; same_request_model");
                return result;
            }
        }
        // Allocation can ask a parent scope to reclaim memory. Never hold
        // the shared lease lock across that callback.
        return new CountSchedule<>(model, counts, budget).retainWitnessForAssembly();
    }

    synchronized boolean retain(CountSchedule<K> schedule) {
        budget.checkpoint();
        if (!schedule.resumableIn(model, budget)) return false;
        if (paused.contains(schedule)) return true;
        // Leases are removed on acquisition, so parallel workers never mutate
        // one continuation concurrently. Reservations remain with the owner.
        paused.add(schedule);
        budget.note("count_schedule_reuse", "paused; same_request_continuation");
        return true;
    }

    synchronized boolean hasPending() {
        return !paused.isEmpty();
    }

    /** Exclusive FIFO lease, even when no second strategy repeats these counts. */
    synchronized CountSchedule<K> takePending() {
        if (paused.isEmpty()) return null;
        budget.checkpoint();
        budget.note("count_schedule_reuse", "resumed_without_duplicate; same_request_model");
        return paused.removeFirst();
    }

    @Override
    public void trim(long request, PlanningBudget.Pressure level) {
        if (level == PlanningBudget.Pressure.CACHE) {
            programs.trim(request);
            return;
        }
        // There is no lossless compact representation of a physical search.
        // Only a required reservation may retire it. Drop optional copies of
        // already published programs first, then only unleased FIFO entries.
        if (level != PlanningBudget.Pressure.RETIRE) return;
        synchronized (this) {
            var it = witnesses.values().iterator();
            while (it.hasNext() && budget.shortage(request) > 0) {
                budget.release(it.next().bytes);
                it.remove();
            }
            while (!paused.isEmpty() && budget.shortage(request) > 0) paused.removeFirst().close();
        }
    }

    @Override
    public synchronized void close() {
        paused.forEach(CountSchedule::close);
        paused.clear();
        witnesses.values().forEach(w -> budget.release(w.bytes));
        witnesses.clear();
        programs.close();
    }

    synchronized PlanStep witness(BigInteger[] counts) {
        if (witnesses.isEmpty()) return null;
        Witness result = witnesses.get(Arrays.asList(counts));
        if (result == null) return null;
        budget.note("count_schedule_reuse", "positive_program; same_request_model; assembly_and_verification_required");
        return result.program;
    }

    synchronized void remember(BigInteger[] counts, PlanStep program) {
        // Call only after the complete candidate passes seed/force assembly
        // and final verification. A schedulable prefix alone is insufficient.
        try {
            rememberWithinBudget(counts, program);
        } catch (PlanningBudget.Exhausted exhausted) {
            // Optional reuse cannot discard an already verified witness. The
            // shared budget stays exhausted, stopping any later mandatory work.
            budget.note("count_schedule_reuse", "verified_witness_cache_declined; " + exhausted.limit());
        } catch (RuntimeException fault) {
            PlanRetention.secondaryFailure(budget, "count_schedule_reuse", fault);
        }
    }

    private void rememberWithinBudget(BigInteger[] counts, PlanStep program) {
        if (!budget.tryCacheCharge(counts.length)) return;
        // A supplied macro bypasses this pool. A per-push debit matters only
        // if this verified count vector actually uses the binding.
        if (model.batchSensitive(counts)) return;
        if (witnesses.containsKey(Arrays.asList(counts))) return;
        long bytes = 256 + counts.length * 64L;
        for (var count : counts) {
            bytes += (count.bitLength() + 7L) / 8;
        }
        // Traverse by child cursor. A single long sequence must not enqueue
        // all its children or evict a funded program for an unrelated key.
        Deque<Iterator<PlanStep>> pending = new ArrayDeque<>();
        pending.push(Collections.singletonList(program).iterator());
        while (!pending.isEmpty()) {
            var cursor = pending.peek();
            if (!cursor.hasNext()) { pending.pop(); continue; }
            if (!budget.tryCacheCharge(1)) return;
            PlanStep next = cursor.next();
            bytes += 128;
            if (next instanceof PlanStep.Sequence s) pending.push(s.children().iterator());
            else if (next instanceof PlanStep.Repeat r) pending.push(Collections.singletonList(r.body()).iterator());
        }
        if (!budget.tryReserveSpare(bytes)) return;
        boolean owned = false;
        try {
            witnesses.put(List.copyOf(Arrays.asList(counts)), new Witness(program, bytes));
            owned = true;
        } finally {
            if (!owned) budget.release(bytes);
        }
    }
}
