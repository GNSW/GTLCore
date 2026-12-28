// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Recompute downstream pipeline costs off the owner thread. A job transfers
 * just the observations that changed. No recipe keys, inventory, callbacks
 * or machine handles enter the numeric model. A score is never a grant.
 */
final class JitShadowPlanner {
    // Built in reverse topological order. A channel represents one material,
    // regardless of how many producers and consumers share it.
    record Route(int[] inputs, int read, int[] outputs, int written, long runs, boolean feedsJoin) {}
    record Network(Route[] routes, int channels, boolean uniformLines, int[] starts, int[] next) {
        Network(Route[] routes, int channels, boolean uniformLines) {
            this(routes, channels, uniformLines, new int[]{0}, null);
        }
    }

    /**
     * Record only touched pages on the owner thread. A pass reads every
     * route exactly once, so its workers can consume the detached pages
     * in place. A positive wave count distinguishes an update from a hole.
     */
    private static final class Changes {
        private static final int SHIFT = 6;
        private static final int PAGE = 1 << SHIFT;
        private final long[][] pages;
        private final int size;

        Changes(int size) {
            this.size = size;
            pages = new long[((size - 1) >>> SHIFT) + 1][];
        }

        void set(int index, long latency, long waves) {
            int page = index >>> SHIFT;
            long[] data = pages[page];
            if (data == null) pages[page] = data = new long[2 * Math.min(PAGE, size - page * PAGE)];
            int slot = 2 * (index & (PAGE - 1));
            data[slot] = latency;
            data[slot + 1] = waves;
        }

        void apply(State state, int index) {
            long[] data = pages[index >>> SHIFT];
            int slot = 2 * (index & (PAGE - 1));
            if (data != null && data[slot + 1] != 0) {
                state.latency[index] = data[slot];
                state.waves[index] = data[slot + 1];
                data[slot + 1] = 0;
            }
        }
    }

    static long plus(long a, long b) {
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    static long times(long ticks, long waves) {
        return waves > Long.MAX_VALUE / ticks ? Long.MAX_VALUE : ticks * waves;
    }

    /** Only the owner reads the published buffer. Workers write disjoint
     * regions of the other buffer and never wait for another region's result. */
    private static final class State {
        final Network network;
        final JitOptimizer.Budget budget = new JitOptimizer.Budget();
        final java.lang.ref.Cleaner.Cleanable cleanup;
        final AtomicInteger running = new AtomicInteger();
        volatile boolean cancelled;
        long[] latency, waves;
        long[] first, last, output, stamp;
        long epoch;

        State(Network network) {
            this.network = network;
            cleanup = JitOptimizer.Budget.CLEANER.register(this, budget);
        }

        void cancel() {
            cancelled = true;
            if (running.get() == 0) cleanup.clean();
        }

        synchronized void initialize() {
            int n = network.routes.length;
            if (output == null) output = new long[n];
            if (latency != null) return;
            latency = new long[n];
            waves = new long[n];
            first = new long[network.channels];
            last = new long[network.channels];
            stamp = new long[network.channels];
        }
    }

    /** Owner supplies one task per admission. Each task claims a component
     * before submission and can steal unclaimed components as it finishes. */
    private static final class Pass {
        final State state;
        final Changes changes;
        final AtomicInteger cursor = new AtomicInteger();
        // Keep submitted work alive until its weak worker callback returns.
        // The owner harvests only completions, not every in-flight region.
        final HashSet<Work> active = new HashSet<>();
        final ConcurrentLinkedQueue<Work> returned = new ConcurrentLinkedQueue<>();
        final ArrayDeque<Work> resume = new ArrayDeque<>();
        final long epoch;

        Pass(State state, Changes changes) {
            this.state = state;
            this.changes = changes;
            this.epoch = ++state.epoch;
        }

        int claim() {
            int i = cursor.getAndIncrement();
            return i < state.network.starts.length ? state.network.starts[i] : -1;
        }
    }

    private static final class Work implements JitSubmission.Worker {
        private Predicate<Runnable> continuation;
        final State state;
        final Pass pass;
        private int index, port;
        private long first, last;
        private boolean writing;
        boolean complete, failed;
        long pieces, nanos, queued;

        Work(Pass pass, int index) {
            this.pass = pass;
            this.state = pass.state;
            this.index = index;
        }

        // If A releases B, the first item needs A then B. The final item
        // cannot beat either A's last wave plus B's first, or the converse.
        // This is a ranking estimate, not a feasibility test for mixed lots.
        private void advance(long deadline) {
            state.initialize();
            int work = 0;
            while (index >= 0) {
                var route = state.network.routes[index];
                if (!writing) {
                    while (port < route.written) {
                        int channel = route.outputs[port++];
                        first = Math.max(first, state.first[channel]);
                        last = Math.max(last, state.last[channel]);
                        if ((++work & 255) == 0 && (state.cancelled || System.nanoTime() >= deadline)) return;
                    }
                    pass.changes.apply(state, index);
                    long waves = state.waves[index];
                    long delay = waves == 0 ? 1 : state.latency[index];
                    if (waves == 0) waves = route.runs;
                    last = Math.max(plus(first, times(delay, waves)), plus(last, delay));
                    first = plus(first, delay);
                    // A join needs the next item from every arm. Prioritizing all
                    // waves of one arm can leave its siblings and the join idle.
                    state.output[index] = route.feedsJoin ? first : last;
                    port = 0;
                    writing = true;
                }
                while (port < route.read) {
                    int channel = route.inputs[port++];
                    if (state.stamp[channel] != pass.epoch) {
                        state.stamp[channel] = pass.epoch;
                        state.first[channel] = state.last[channel] = 0;
                    }
                    state.first[channel] = Math.max(first, state.first[channel]);
                    state.last[channel] = Math.max(last, state.last[channel]);
                    if ((++work & 255) == 0 && (state.cancelled || System.nanoTime() >= deadline)) return;
                }
                if (state.network.next != null) index = state.network.next[index];
                else if (++index == state.network.routes.length) index = -1;
                if (index < 0) index = pass.claim();
                port = 0;
                first = last = 0;
                writing = false;
                if ((++work & 255) == 0 && (state.cancelled || System.nanoTime() >= deadline)) return;
            }
            complete = true;
        }

        @Override
        public void runSlice(long enqueued) {
            state.running.incrementAndGet();
            long start = System.nanoTime();
            try {
                if (state.cancelled) return;
                pieces++;
                queued += start - enqueued;
                advance(start + JitOptimizer.SLICE_NANOS);
            } catch (RuntimeException | Error error) {
                rethrowSignal(error);
                failed = true;
            } finally {
                nanos += System.nanoTime() - start;
                if (state.running.decrementAndGet() == 0 && state.cancelled) state.cleanup.clean();
            }
            if (!complete && !failed && !state.cancelled && continuation != null &&
                    new JitSubmission(this).forward(continuation, this::abort)) return;
            continuation = null;
            pass.returned.add(this);
        }

        private void abort() {
            continuation = null;
            failed = true;
            pass.returned.add(this);
        }

        private void rethrowSignal(Throwable failure) {
            try {
                PlanRetention.checkSignal(failure);
            } catch (Error | java.util.concurrent.CancellationException signal) {
                abort();
                throw signal;
            }
        }
    }

    private final Network network;
    private State state;
    private Pass pending;
    private Changes changes, spare;
    private long[] priority;
    private long retryAt, seen, interval = 1, longest, firstSubmit;
    private long generation, commonTicks, commonGrant, waitingBytes;
    private boolean enabled;
    long installed, applied, submitted, discarded, rejected, failures, pieces, nanos, queued, bytes, backoffs;
    long firstResult, installNanos;

    JitShadowPlanner(Network network) {
        this.network = network;
    }

    boolean idle() { return pending == null && (changes == null || seen < interval); }

    long residentBytes() { return state == null ? 0 : bytes; }

    long generation() { return generation; }

    Route route(int ordinal) { return network.routes[ordinal]; }

    // Equal lines with identical service keep the precomputed ranking.
    // Start the worker on the first deviation in speed or grant size.
    boolean needsSample(long latency, long grant) {
        if (!enabled) return false;
        if (!network.uniformLines || state != null) return true;
        if (commonTicks == 0) {
            commonTicks = latency;
            commonGrant = grant;
        }
        return latency != commonTicks || grant != commonGrant;
    }

    boolean observe(int ordinal, long ticks, long waves, long previousLatency, long previousBand) {
        if (!enabled || ordinal < 0 || ordinal >= network.routes.length || ticks < 1 || waves < 1) return false;
        if (state == null) {
            // Reserve both detached and incoming batches before collecting
            // observations. A denied reservation leaves local ranking live.
            long charge = 1024L + 288L * network.routes.length + 24L * network.channels;
            if (!JitOptimizer.Budget.available(charge)) {
                waitingBytes = charge;
                backoffs++;
                enabled = false;
                return false;
            }
            var next = new State(network);
            if (!next.budget.reserve(charge)) {
                next.cancel();
                waitingBytes = charge;
                backoffs++;
                enabled = false;
                return false;
            }
            state = next;
            bytes = charge;
        }
        // Amortize a whole-network pass over a wave of service observations.
        // Start as soon as we learn a slower bottleneck, then double the
        // interval as more machines report. Unchanged pools add no samples.
        if (ticks > longest) {
            longest = ticks;
            seen = interval;
        } else if (seen < interval) seen++;
        if (ticks != previousLatency || Long.highestOneBit(waves) != previousBand || priority == null && pending == null) {
            if (changes == null) {
                changes = spare != null ? spare : new Changes(network.routes.length);
                spare = null;
            }
            changes.set(ordinal, ticks, waves);
        }
        return true;
    }

    boolean ranked(JitExecutionGraph.Stage stage) {
        return priority != null && stage.ordinal() >= 0;
    }

    long priority(JitExecutionGraph.Stage stage) {
        if (!ranked(stage)) return stage.priority();
        long value = priority[stage.ordinal()];
        if (value != stage.priority()) applied++;
        return value;
    }

    void disable() {
        generation++;
        enabled = false;
        if (state != null) state.cancel();
        if (pending != null) discarded++;
        state = null;
        priority = null;
        pending = null;
        changes = spare = null;
        retryAt = waitingBytes = 0;
        seen = longest = commonTicks = commonGrant = 0;
        interval = 1;
    }

    boolean pump(Executor executor, Predicate<Runnable> continuation, long tick, boolean submit) {
        if (waitingBytes != 0) {
            if (!JitOptimizer.Budget.available(waitingBytes)) return false;
            waitingBytes = 0;
        }
        enabled = true;
        if (pending != null) {
            Work work;
            while ((work = pending.returned.poll()) != null) {
                if (work.failed) {
                    failures++;
                    disable();
                    return false;
                }
                if (!work.complete) {
                    pending.resume.addLast(work);
                    continue;
                }
                pieces += work.pieces;
                nanos += work.nanos;
                queued += work.queued;
                pending.active.remove(work);
            }
            if (pending.active.isEmpty() && pending.cursor.get() >= network.starts.length) {
                long start = System.nanoTime();
                long[] previous = priority;
                priority = state.output;
                state.output = previous;
                installed++;
                if (installed == 1) firstResult = start - firstSubmit;
                // The return queue publishes the workers' writes. Recycle only
                // after every claimed component has returned and finished.
                spare = pending.changes;
                pending = null;
                installNanos += System.nanoTime() - start;
            }
        }
        if (!submit || tick < retryAt || idle()) return false;
        if (pending == null) {
            pending = new Pass(state, changes);
            changes = null;
            interval = Math.min(interval * 2, network.routes.length);
            seen = 0;
        }
        Work task = pending.resume.pollFirst();
        if (task == null) {
            if (pending.cursor.get() >= network.starts.length) return false;
            int next = pending.claim();
            if (next < 0) return false;
            task = new Work(pending, next);
            pending.active.add(task);
        }
        var pass = pending;
        task.continuation = continuation;
        var attempt = new JitSubmission(task);
        if (submitted++ == 0) firstSubmit = System.nanoTime();
        try {
            executor.execute(attempt);
            return true;
        } catch (RuntimeException | Error stopped) {
            if (attempt.started(stopped)) return true;
            submitted--;
            task.continuation = null;
            if (stopped instanceof RejectedExecutionException) {
                rejected++;
                if (pending == pass) {
                    pass.resume.addFirst(task);
                    retryAt = plus(tick, GraphJobRuntime.PROVIDER_RETRY_TICKS);
                }
            } else {
                failures++;
                if (pending == pass) disable();
                PlanRetention.checkSignal(stopped);
            }
        }
        return false;
    }
}
