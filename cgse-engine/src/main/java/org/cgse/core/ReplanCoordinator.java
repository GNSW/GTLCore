// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Polls suffix planning on the caller's thread. Host callbacks retain provider
 * resolution, event subscriptions and physical storage transactions on that thread.
 */
public final class ReplanCoordinator<K, P> {

    public enum Update {
        IDLE,
        WAITING,
        INSTALLED,
        FAILED,
        STALE,
        RETRY
    }

    public record Failure(int attempts, int delay, boolean shouldLog) {}

    public interface Host<K, P> {

        /** Return null only after the replacement has been installed. */
        String install(P plan);

        /** Replace any prior watch and invoke changed when a relevant dependency changes. */
        void watch(Set<K> dependencies, Runnable changed);

        default void failed(String diagnostic, Failure failure) {}
    }

    private final ReplanRetry retry = new ReplanRetry();
    // Epochs are local to a runtime. A restored job can have the same
    // numeric epoch. All callbacks belong to exactly one attempt.
    private static final class Attempt<K, P> {
        final GraphJobRuntime<K> owner;
        final GraphJobRuntime.ReplanCheckpoint<K> checkpoint;
        final AtomicBoolean changed = new AtomicBoolean();
        PlanningRequest<K, P> request;
        boolean watching;

        Attempt(GraphJobRuntime<K> runtime) {
            owner = runtime;
            checkpoint = runtime.beginReplan();
        }

        boolean current() {
            return owner.replanCurrent(checkpoint.epoch());
        }
    }

    private volatile Attempt<K, P> active;

    public GraphJobRuntime.ReplanCheckpoint<K> checkpoint() {
        var attempt = active;
        return attempt == null ? null : attempt.checkpoint;
    }

    public boolean hasRequest() {
        var attempt = active;
        return attempt != null && attempt.request != null;
    }

    public boolean waitingForDependency() {
        var attempt = active;
        return attempt != null && attempt.watching;
    }

    public void dependencyChanged() {
        var attempt = active;
        if (attempt != null) attempt.changed.set(true);
    }

    public boolean begin(GraphJobRuntime<K> runtime,
                         Function<GraphJobRuntime.ReplanCheckpoint<K>, ? extends PlanningRequest<K, P>> planner) {
        if (runtime.remainingDelivery() <= 0) return false;
        if (active != null) throw new IllegalStateException("Replan already active");
        var attempt = new Attempt<K, P>(runtime);
        active = attempt;
        try {
            var created = Objects.requireNonNull(planner.apply(attempt.checkpoint));
            if (active != attempt || !attempt.current()) {
                var successor = active;
                if (successor == attempt) active = null;
                if (successor == null || successor.request != created) created.cancel(false);
                return false;
            }
            attempt.request = created;
            return true;
        } catch (RuntimeException | Error failure) {
            if (active == attempt) {
                active = null;
                runtime.abortReplan(attempt.checkpoint.epoch(), "REPLAN_START_FAILED");
            }
            throw failure;
        }
    }

    public void clear(boolean resetFailures) {
        var attempt = active;
        active = null;
        if (resetFailures) retry.reset();
        if (attempt == null) return;
        attempt.owner.abortReplan(attempt.checkpoint.epoch(), "");
        // cancel() can synchronously start a new attempt.
        if (attempt.request != null) attempt.request.cancel(false);
    }

    /** The host clears its watch after INSTALLED/STALE/RETRY and starts a new request after RETRY. */
    public Update update(GraphJobRuntime<K> runtime, long tick, Host<K, P> host) {
        if (runtime.state() != GraphJobRuntime.State.RUNNING) return Update.STALE;
        var attempt = active;
        if (attempt == null) return Update.IDLE;
        if (runtime != attempt.owner) return Update.STALE;
        if (attempt.watching) {
            // The original suffix may have resumed while the watch remains
            // live. Backoff still applies, even after a missed notification.
            if (runtime.suspended() || !retry.ready(tick, attempt.changed.get())) return Update.WAITING;
            clear(false);
            return Update.RETRY;
        }
        var completed = attempt.request;
        if (completed == null) return Update.WAITING; // inside a host callback
        if (!attempt.current()) return Update.STALE;
        if (!completed.isDone()) return Update.WAITING;
        // Disarm before entering host code, including on reentrant updates.
        attempt.request = null;
        try {
            return complete(attempt, completed, tick, host);
        } catch (RuntimeException | Error failure) {
            // A hard signal must propagate. Leave no orphaned freeze if the
            // host survives it. Never detach a successor created by a callback.
            if (active == attempt && !attempt.watching) {
                active = null;
                runtime.abortReplan(attempt.checkpoint.epoch(), "REPLAN_INTERRUPTED");
            }
            throw failure;
        }
    }

    private Update complete(Attempt<K, P> attempt, PlanningRequest<K, P> completed,
                            long tick, Host<K, P> host) {
        var runtime = attempt.owner;
        String diagnostic;
        try {
            var plan = completed.join();
            if (active != attempt) return Update.IDLE;
            if (!attempt.current()) return Update.STALE;
            diagnostic = host.install(plan);
        } catch (RuntimeException failure) {
            Throwable cause = PlanRetention.cause(failure);
            if (cause instanceof Error error) throw error;
            if (active != attempt) return Update.IDLE;
            if (runtime.installed(attempt.checkpoint.epoch())) return Update.INSTALLED;
            diagnostic = "REPLAN_" + cause.getClass().getSimpleName();
            try { diagnostic += ": " + cause.getMessage(); }
            catch (RuntimeException formatting) { PlanRetention.checkSignal(formatting); }
        }
        if (active != attempt) return Update.IDLE;
        if (diagnostic == null || runtime.installed(attempt.checkpoint.epoch())) return Update.INSTALLED;
        if (!attempt.current()) return Update.STALE;

        // A dependency snapshot, a key lookup and the watch subscription
        // can each fail. In all three cases arm the same bounded retry.
        try {
            var keys = dependencies(attempt, completed);
            if (active != attempt) return Update.IDLE;
            if (!attempt.current()) return Update.STALE;
            var signal = attempt.changed;
            host.watch(keys, () -> signal.set(true));
        } catch (RuntimeException unavailable) {
            PlanRetention.checkSignal(unavailable);
            diagnostic += " WATCH_FAILED: " + unavailable.getClass().getSimpleName();
        }
        if (active != attempt) return Update.IDLE;
        if (!attempt.current()) return Update.STALE;
        runtime.waitForReplanDependency(attempt.checkpoint.epoch(), diagnostic);
        attempt.watching = true;
        int delay = retry.failed(tick);
        try {
            host.failed(diagnostic, new Failure(retry.failures(), delay, retry.shouldLog(tick, diagnostic)));
        } catch (RuntimeException logging) {
            PlanRetention.checkSignal(logging);
        }
        return active == attempt ? Update.FAILED : Update.IDLE;
    }

    private static <K, P> Set<K> dependencies(Attempt<K, P> attempt, PlanningRequest<K, P> completed) {
        var runtime = attempt.owner;
        Set<K> dependencies = new LinkedHashSet<>(completed.dependencies());
        // A missing provider can cut its entire branch out of a nonempty
        // snapshot. Watch its product so registration can reconnect it.
        boolean incomplete = dependencies.isEmpty();
        for (String id : runtime.pendingRuns().keySet()) {
            var recipe = runtime.plan().recipes().get(id);
            if (incomplete) dependencies.addAll(recipe.inputs().keySet());
            dependencies.addAll(recipe.outputs().keySet());
        }
        dependencies.add(runtime.plan().target());
        dependencies.addAll(attempt.checkpoint.recoverySeeds().keySet());
        // An obsolete listener retains only its own signal, never the job.
        return dependencies;
    }
}
