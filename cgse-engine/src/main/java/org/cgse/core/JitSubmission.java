// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.lang.ref.WeakReference;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * Exactly one party can take an analysis slice. An executor may start it
 * inline or on another thread before reporting a submission failure.
 * A retained task must not pin a retired graph or host continuation.
 */
final class JitSubmission implements Runnable {
    interface Worker {
        void runSlice(long enqueued);
    }

    private final long enqueued = System.nanoTime();
    private final AtomicReference<WeakReference<Worker>> ticket;

    JitSubmission(Worker worker) {
        ticket = new AtomicReference<>(new WeakReference<>(worker));
    }

    @Override
    public void run() {
        var ref = ticket.getAndSet(null);
        var worker = ref == null ? null : ref.get();
        if (worker != null) worker.runSlice(enqueued);
    }

    /** Withdraw if unstarted. An already started worker owns the result. */
    boolean started(Throwable failure) {
        if (ticket.getAndSet(null) != null) return false;
        PlanRetention.checkSignal(failure);
        return true;
    }

    boolean forward(Predicate<Runnable> queue, Runnable aborted) {
        try {
            return queue.test(this) || ticket.getAndSet(null) == null;
        } catch (RuntimeException | Error failure) {
            if (started(failure)) return true;
            try {
                PlanRetention.checkSignal(failure);
            } catch (CancellationException | Error signal) {
                aborted.run();
                throw signal;
            }
            return false;
        }
    }
}
