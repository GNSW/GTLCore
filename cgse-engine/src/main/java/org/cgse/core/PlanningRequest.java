// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.function.LongSupplier;

/** Keeps progress and cancellation attached to the future owned by the requester. */
public class PlanningRequest<K, P> extends CompletableFuture<P> {

    private final PlanningBudget budget;
    private final LongSupplier clock;
    private long lastNotice;
    private boolean notified;
    private volatile Set<K> dependencies = Set.of();

    public PlanningRequest(PlanningBudget budget) {
        this(budget, System::nanoTime);
    }

    public PlanningRequest(PlanningBudget budget, LongSupplier clock) {
        this.budget = budget;
        this.clock = clock;
        // thenApply/copy report cancellation through a CompletionException.
        // Keep the JDK's original terminal exception on the public stage.
        super.whenComplete((result, failure) -> {
            if (PlanRetention.cause(failure) instanceof CancellationException) budget.cancel();
        });
    }

    public PlanningBudget budget() {
        return budget;
    }

    public void dependencies(Set<K> keys) {
        dependencies = Set.copyOf(keys);
    }

    public Set<K> dependencies() {
        return dependencies;
    }

    public void attach(CompletableFuture<?> worker) {
        java.util.Objects.requireNonNull(worker);
        // Stages may overlap. Installing a successor must not detach the
        // cancellation of a worker that has not exited yet.
        whenComplete((result, failure) -> {
            if (PlanRetention.cause(failure) instanceof CancellationException) worker.cancel(false);
        });
    }

    public boolean noticeDue(long thresholdMilliseconds) {
        return noticeDue(thresholdMilliseconds, 1000);
    }

    public synchronized boolean noticeDue(long thresholdMilliseconds, long intervalMilliseconds) {
        if (isDone() || budget.elapsedNanos() < java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(thresholdMilliseconds)) return false;
        long now = clock.getAsLong();
        if (notified && now - lastNotice < java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(intervalMilliseconds)) return false;
        notified = true;
        lastNotice = now;
        return true;
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        boolean changed = super.cancel(mayInterruptIfRunning);
        if (changed) budget.cancel();
        return changed;
    }
}
