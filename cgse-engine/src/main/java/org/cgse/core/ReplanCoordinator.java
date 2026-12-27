// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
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
    private PlanningRequest<K, P> request;
    private GraphJobRuntime.ReplanCheckpoint<K> checkpoint;
    private boolean dependencyChanged;

    public GraphJobRuntime.ReplanCheckpoint<K> checkpoint() {
        return checkpoint;
    }

    public boolean hasRequest() {
        return request != null;
    }

    public boolean waitingForDependency() {
        return checkpoint != null && request == null;
    }

    public void dependencyChanged() {
        dependencyChanged = true;
    }

    public boolean begin(GraphJobRuntime<K> runtime,
                         Function<GraphJobRuntime.ReplanCheckpoint<K>, ? extends PlanningRequest<K, P>> planner) {
        if (runtime.remainingDelivery() <= 0) return false;
        if (checkpoint != null) throw new IllegalStateException("Replan already active");
        dependencyChanged = false;
        checkpoint = runtime.beginReplan();
        try {
            request = Objects.requireNonNull(planner.apply(checkpoint));
            return true;
        } catch (RuntimeException | Error failure) {
            runtime.abortReplan(checkpoint.epoch(), "REPLAN_START_FAILED");
            clear(false);
            throw failure;
        }
    }

    public void clear(boolean resetFailures) {
        if (request != null) request.cancel(false);
        request = null;
        checkpoint = null;
        dependencyChanged = false;
        if (resetFailures) retry.reset();
    }

    /** The host clears its watch after INSTALLED/STALE/RETRY and starts a new request after RETRY. */
    public Update update(GraphJobRuntime<K> runtime, long tick, Host<K, P> host) {
        if (runtime.state() != GraphJobRuntime.State.RUNNING) return Update.STALE;
        if (request != null) {
            if (!request.isDone()) return Update.WAITING;
            PlanningRequest<K, P> completed = request;
            request = null;
            if (!runtime.replanCurrent(checkpoint.epoch())) return Update.STALE;
            String diagnostic;
            try {
                diagnostic = host.install(completed.join());
                if (diagnostic == null) return Update.INSTALLED;
            } catch (RuntimeException e) {
                Throwable cause = e;
                while (cause.getCause() != null) cause = cause.getCause();
                diagnostic = "REPLAN_" + cause.getClass().getSimpleName() + ": " + cause.getMessage();
            }
            Set<K> dependencies = new LinkedHashSet<>(completed.dependencies());
            // A missing provider can cut its entire branch out of a nonempty
            // snapshot. Watch its product so registration can reconnect it.
            // Retired inputs are irrelevant once a suffix was captured.
            boolean incomplete = dependencies.isEmpty();
            for (String id : runtime.pendingRuns().keySet()) {
                var recipe = runtime.plan().recipes().get(id);
                if (incomplete) dependencies.addAll(recipe.inputs().keySet());
                dependencies.addAll(recipe.outputs().keySet());
            }
            dependencies.add(runtime.plan().target());
            dependencies.addAll(checkpoint.recoverySeeds().keySet());
            // Keep events observed during capture. A delayed callback from
            // a closed subscription cannot wake the next request.
            var watched = checkpoint;
            host.watch(dependencies, () -> {
                if (checkpoint == watched) dependencyChanged();
            });
            runtime.waitForReplanDependency(checkpoint.epoch(), diagnostic);
            int delay = retry.failed(tick);
            host.failed(diagnostic, new Failure(retry.failures(), delay, retry.shouldLog(tick, diagnostic)));
            return Update.FAILED;
        }
        if (checkpoint != null) {
            // Events respect the full cooldown. Lost callbacks (e.g. a
            // replaced network) still get a probe at the longest interval.
            if (runtime.suspended() || !retry.ready(tick, dependencyChanged)) return Update.WAITING;
            runtime.abortReplan(checkpoint.epoch(), "");
            clear(false);
            return Update.RETRY;
        }
        return Update.IDLE;
    }
}
