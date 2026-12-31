// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.lang.ref.Cleaner;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One mailbox per suffix. Each slice owns an immutable plan view and private
 * scratch, never the scheduler, the ledger or a host callback. Only the owner
 * publishes a certificate into a live occurrence.
 */
final class JitOptimizer<K> {
    private static final AtomicLong GENERATIONS = new AtomicLong();
    static final long SLICE_NANOS = 2_000_000L;

    static final class Slot<K> {
        final PlanStep.Sequence body;
        final boolean wide;
        final long turns;
        private Work<K> work;
        private boolean live = true;
        private long waitingBytes;
        JitTemplateProgram<K> program;
        JitWideAnalysis.Proof<K> proof;
        PlanStep.Sequence unit;

        Slot(PlanStep.Sequence body, long turns) {
            this.body = body;
            this.turns = turns;
            this.wide = turns > 0;
        }

        private boolean funded() {
            if (waitingBytes == 0) return true;
            if (!Budget.available(waitingBytes)) return false;
            waitingBytes = 0;
            return true;
        }
    }

    // The shared estimate covers installed, queued and resumable work together.
    // A dead owner releases even if its host drops it without an unload event.
    static final class Budget implements Runnable {
        private static final long LIMIT = 64L << 20;
        private static final AtomicLong TOTAL = new AtomicLong();
        static final Cleaner CLEANER = Cleaner.create();
        private final AtomicLong charged = new AtomicLong();

        static boolean available(long n) { return n <= LIMIT - TOTAL.get(); }

        boolean reserve(long n) { return reserve(n, n) == n; }

        private long reserve(long minimum, long requested) {
            for (;;) {
                long total = TOTAL.get();
                long n = Math.min(requested, LIMIT - total);
                if (n < minimum) return 0;
                if (TOTAL.compareAndSet(total, total + n)) {
                    charged.addAndGet(n);
                    return n;
                }
            }
        }

        void release(long n) {
            charged.addAndGet(-n);
            TOTAL.addAndGet(-n);
        }

        @Override public void run() { TOTAL.addAndGet(-charged.getAndSet(0)); }
    }

    // Only identical, immutable plan objects can reuse a certificate. Neither a
    // recipe id nor a hash can identify NBT, binding, tool and return semantics.
    // Weak entries cannot keep the world, plan or resident proof alive.
    private record Entry(WeakReference<?> body, WeakReference<?> bindings, boolean advanced,
                         boolean wide, WeakReference<?> result, long bytes) {}
    private static final java.util.concurrent.atomic.AtomicReferenceArray<Entry> CACHE =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(64);

    private static final class Work<K> {
        final PlanStep.Sequence body;
        final Map<String, GraphRecipe<K>> bindings;
        final boolean advanced, wide;
        final long turns;
        final Map<K, JitWideAnalysis.Funding> funding;
        final Budget budget = new Budget();
        final int cacheKey;
        volatile boolean cancelled;
        boolean complete, failed, cacheHit;
        long peakBytes, waitingBytes;
        JitWideAnalysis<K> analysis;
        JitWidePeriod factor;
        PlanStep.Sequence unit;
        JitWideAnalysis.Proof<K> proof;
        JitTemplateProgram<K> program;
        private final Cleaner.Cleanable cleanup;
        private final AtomicBoolean running = new AtomicBoolean();

        Work(Slot<K> slot, Map<String, GraphRecipe<K>> bindings, boolean advanced,
             Map<K, JitWideAnalysis.Funding> funding) {
            this.turns = slot.turns;
            this.funding = funding;
            this.body = slot.body;
            this.bindings = bindings;
            this.advanced = advanced;
            this.wide = slot.wide;
            this.cacheKey = (System.identityHashCode(body) ^ System.identityHashCode(bindings)) & (CACHE.length() - 1);
            cleanup = Budget.CLEANER.register(this, budget);
        }

        void cancel() {
            cancelled = true;
            if (!running.get()) cleanup.clean();
        }

        @SuppressWarnings("unchecked")
        private boolean cached() {
            var hit = CACHE.get(cacheKey);
            if (hit == null || hit.body.get() != body || hit.bindings.get() != bindings ||
                    hit.advanced != advanced || hit.wide != wide) return false;
            var template = hit.result.get();
            if (template == null) return false;
            if (!budget.reserve(hit.bytes)) {
                waitingBytes = hit.bytes;
                return true;
            }
            program = (JitTemplateProgram<K>) template;
            return true;
        }

        private long shortGrant() {
            // At most five compact templates. Each port contributes at most
            // one resource to each (512 bytes), with slack for construction.
            // The short domain was checked by JitPeriodTemplate.supports.
            long ports = 0;
            for (var step : body.children()) {
                var recipe = bindings.get(((PlanStep.Batch) step).recipe());
                ports += (long) recipe.inputs().size() + recipe.outputs().size();
            }
            return Math.min(2L << 20, (ports + 2) << 12);
        }

        void step(long deadline) {
            if (!running.compareAndSet(false, true)) return;
            try {
                if (cancelled || complete) return;
                if (!wide && cached()) {
                    complete = true;
                    cacheHit = program != null;
                    peakBytes = budget.charged.get();
                    return;
                }
                // A wide slice adds at most three 4 KiB link pages. The
                // analysis phase instead needs the column growth allowance
                // plus 16 KiB for its header, one port and 128 final guards.
                long minimum = wide ? 32L << 10 : shortGrant();
                long grant = budget.reserve(minimum, wide ? 512L << 10 : minimum);
                if (grant == 0) {
                    waitingBytes = minimum;
                    complete = true;
                    return;
                }
                long retained;
                if (wide) {
                    if (analysis == null) {
                        if (factor == null) factor = new JitWidePeriod(body);
                        if (!factor.advance(deadline, () -> cancelled)) {
                            peakBytes = Math.max(peakBytes, factor.bytes());
                            budget.release(budget.charged.get() - factor.bytes());
                            return;
                        }
                        unit = factor.unit();
                        factor = null;
                        int multiplier = body.children().size() / unit.children().size();
                        // A lower bound on the number of original turns is
                        // sufficient for the gross funding inequalities.
                        long repetitions = turns > Long.MAX_VALUE / multiplier ? Long.MAX_VALUE : turns * multiplier;
                        analysis = new JitWideAnalysis<>(unit, bindings, repetitions, funding);
                    }
                    complete = analysis.advance(deadline, () -> cancelled, grant - (16L << 10));
                    peakBytes = Math.max(peakBytes, analysis.bytes());
                    if (complete) {
                        proof = analysis.result();
                        analysis = null;
                        retained = proof == null ? 0 : 1024 + proof.bytes(); // includes installed owner and unit view
                    } else retained = analysis.bytes();
                } else {
                    program = JitTemplateProgram.compile(body, bindings, advanced);
                    complete = true;
                    retained = 1024 + 512L * program.original().resources().size();
                    for (var option : program.alternatives()) retained += 1024 + 512L * option.guard().resources().size();
                }
                peakBytes = Math.max(peakBytes, retained);
                budget.release(budget.charged.get() - retained);
                if (!cancelled && program != null) {
                    CACHE.set(cacheKey, new Entry(new WeakReference<>(body),
                            new WeakReference<>(bindings), advanced, wide, new WeakReference<>(program), retained));
                }
            } catch (RuntimeException error) {
                failed = complete = true;
                PlanRetention.checkSignal(error);
            } finally {
                running.set(false);
                if (cancelled) cleanup.clean();
            }
        }
    }

    // Exactly one worker owns a partial analysis. Publishing the next task
    // transfers ownership to that worker. Only done publishes to the owner.
    private static final class Slice<K> implements JitSubmission.Worker {
        final Work<K> work;
        final long submitted = System.nanoTime();
        final java.util.function.Predicate<Runnable> continuation;
        long queuedNanos, computeNanos, pieces;
        volatile boolean done;

        Slice(Work<K> work, java.util.function.Predicate<Runnable> continuation) {
            this.work = work;
            this.continuation = continuation;
        }

        @Override
        public void runSlice(long queuedAt) {
            long start = System.nanoTime();
            queuedNanos += start - queuedAt;
            pieces++;
            try {
                work.step(start + SLICE_NANOS);
                computeNanos += System.nanoTime() - start;
            } catch (Error | java.util.concurrent.CancellationException error) {
                abort();
                throw error;
            }
            if (!work.complete && !work.cancelled && continuation != null &&
                    new JitSubmission(this).forward(continuation, this::abort)) return;
            done = true;
        }

        private void abort() {
            work.failed = work.complete = true;
            done = true;
        }
    }

    final long generation = GENERATIONS.incrementAndGet();
    private final Map<String, GraphRecipe<K>> recipes;
    Map<K, JitWideAnalysis.Funding> funding = Map.of();
    private ArrayDeque<Slot<K>> narrow = new ArrayDeque<>(), wide = new ArrayDeque<>();
    private int liveNarrow, liveWide;
    private final Map<Slot<K>, Work<K>> resident = new IdentityHashMap<>();
    // Bound owner mailbox scans and unfinished continuations. An installed
    // certificate still pays for its bytes but needs no mailbox polling.
    private static final int PREFETCH = 8;
    private final Map<Slot<K>, Slice<K>> pending = new java.util.LinkedHashMap<>();
    private final ArrayDeque<Slot<K>> resume = new ArrayDeque<>();
    private boolean advanced, shortTurn, installOnPoll, preferResume;
    private long retryAfter, firstSubmit, installedBytes;
    private long submitted, continuations, installed, discarded, rejected, failed;
    long applied, regrouped, queueNanos, computeNanos, firstResultNanos, installNanos, guardMisses;
    long serialDispatches, batchedDispatches;
    private long peakBytes, pressure, cacheHits;
    final Map<String, Integer> reasons = new java.util.LinkedHashMap<>();
    int regions, conservative, wideCount;

    JitOptimizer(Map<String, GraphRecipe<K>> recipes) { this.recipes = recipes; }

    Slot<K> register(PlanStep.Sequence body, long turns) {
        boolean isWide = turns != 0;
        var slot = new Slot<K>(body, turns);
        (isWide ? wide : narrow).addLast(slot);
        if (isWide) {
            wideCount++;
            liveWide++;
        } else liveNarrow++;
        return slot;
    }

    GraphJobRuntime.JitTemplateMetrics metrics() {
        return new GraphJobRuntime.JitTemplateMetrics(submitted, installed, applied, regrouped, discarded, rejected, failed);
    }

    GraphJobRuntime.JitOptimizationMetrics diagnostics() {
        long bytes = installedBytes;
        for (var slice : pending.values()) bytes += slice.work.budget.charged.get();
        for (var slot : resume) bytes += slot.work.budget.charged.get();
        return new GraphJobRuntime.JitOptimizationMetrics(generation, regions, conservative, wideCount,
                submitted + continuations, queueNanos, computeNanos, firstResultNanos, installNanos, bytes, guardMisses,
                serialDispatches, batchedDispatches, peakBytes, pressure, cacheHits, Map.copyOf(reasons));
    }

    void retire(Slot<K> slot) {
        if (slot == null || !slot.live) return;
        slot.live = false;
        release(slot);
        // Retired slots may never have reached the worker. Drop an exhausted
        // queue in O(1) without scanning siblings or waiting for another pump.
        if (slot.wide) {
            if (--liveWide == 0) {
                funding = Map.of();
                if (!wide.isEmpty()) wide = new ArrayDeque<>();
            }
        } else if (--liveNarrow == 0 && !narrow.isEmpty()) narrow = new ArrayDeque<>();
    }

    private void release(Slot<K> slot) {
        if (pending.remove(slot) != null) discarded++;
        resume.remove(slot);
        var work = resident.remove(slot);
        if (slot.program != null || slot.proof != null) installedBytes -= work.budget.charged.get();
        if (work != null) work.cancel();
        slot.program = null;
        slot.proof = null;
        slot.work = null;
    }

    void invalidate() {
        for (var slot : new ArrayDeque<>(resident.keySet())) {
            release(slot);
            if (slot.live) (slot.wide ? wide : narrow).addFirst(slot);
        }
        retryAfter = 0;
    }

    void onPoll() {
        if (installOnPoll) harvest();
    }

    boolean idle() {
        return pending.isEmpty() && resume.isEmpty() && narrow.isEmpty() && wide.isEmpty();
    }

    private void harvest() {
        if (pending.isEmpty()) return;
        long start = System.nanoTime();
        Slot<K> target = null;
        for (var entry : pending.entrySet()) {
            if (entry.getValue().done) {
                target = entry.getKey();
                break;
            }
        }
        if (target == null) return;
        var slice = pending.remove(target);
        var work = slice.work;
        queueNanos += slice.queuedNanos;
        computeNanos += slice.computeNanos;
        continuations += slice.pieces - 1;
        peakBytes = Math.max(peakBytes, work.peakBytes);
        if (work.cacheHit) cacheHits++;
        if (target.work != work || !target.live || work.cancelled) discarded++;
        else if (work.waitingBytes != 0) {
            // Only this occurrence waits. Keep a resumable prefix unless
            // even an otherwise empty pool could not fund its next step.
            pressure++;
            long held = work.budget.charged.get();
            target.waitingBytes = work.waitingBytes;
            if (held > 0 && held + work.waitingBytes <= Budget.LIMIT) {
                work.waitingBytes = 0;
                work.complete = false;
                resume.addLast(target);
            } else if (held == 0) {
                release(target);
                (target.wide ? wide : narrow).addLast(target);
            } else release(target);
        } else if (work.failed) {
            failed++;
            release(target);
        } else if (!work.complete) {
            resume.addLast(target);
        } else if (work.program == null && work.proof == null) {
            guardMisses++;
            release(target);
        } else {
            target.program = work.program;
            target.proof = work.proof;
            target.unit = work.unit;
            installedBytes += work.budget.charged.get();
            installed++;
            if (installed == 1) firstResultNanos = start - firstSubmit;
        }
        installNanos += System.nanoTime() - start;
    }

    boolean request(Executor executor, long tick, boolean complex, boolean legacyPoll,
                    java.util.function.Predicate<Runnable> continuation) {
        if (complex != advanced) {
            invalidate();
            advanced = complex;
        }
        installOnPoll = legacyPoll;
        harvest();
        if (tick < retryAfter || pending.size() >= PREFETCH) return false;
        for (int tries = 0; tries < 2 * PREFETCH; tries++) {
            boolean fresh = pending.size() + resume.size() < PREFETCH &&
                    (!narrow.isEmpty() || advanced && !wide.isEmpty());
            Slot<K> slot;
            if (!resume.isEmpty() && (preferResume || !fresh)) {
                slot = resume.removeFirst();
                preferResume = false;
                if (!slot.funded()) {
                    resume.addLast(slot);
                    continue;
                }
            } else if (fresh) {
                var queue = (advanced && !wide.isEmpty() && (!shortTurn || narrow.isEmpty())) ? wide : narrow;
                shortTurn = queue == wide;
                slot = queue.removeFirst();
                if (!slot.live) continue;
                preferResume = true;
                if (!slot.funded()) {
                    queue.addLast(slot);
                    continue;
                }
                slot.work = new Work<>(slot, recipes, advanced, slot.wide ? funding : null);
                resident.put(slot, slot.work);
            } else return false;
            var slice = new Slice<>(slot.work, continuation);
            // Submission can run inline or reenter the owner. Publish
            // first and only roll back the exact slice that was rejected.
            var attempt = new JitSubmission(slice);
            pending.put(slot, slice);
            if (submitted++ == 0) firstSubmit = slice.submitted;
            try {
                executor.execute(attempt);
                return true;
            } catch (RuntimeException | Error unavailable) {
                if (attempt.started(unavailable)) return true;
                submitted--;
                if (unavailable instanceof RejectedExecutionException) {
                    rejected++;
                    if (pending.remove(slot, slice)) {
                        retryAfter = tick + 4;
                        resume.addLast(slot);
                    }
                } else {
                    failed++;
                    if (pending.remove(slot, slice)) release(slot);
                    PlanRetention.checkSignal(unavailable);
                }
                return false;
            }
        }
        return false;
    }
}
