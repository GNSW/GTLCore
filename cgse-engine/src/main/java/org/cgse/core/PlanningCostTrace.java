// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.Supplier;

/** Optional, bounded, exclusive cost attribution. It never changes a planning allowance. */
public final class PlanningCostTrace {

    public enum Origin {
        UNATTRIBUTED, COORDINATOR, SOURCE_GRAPH, BOOTSTRAP, STOCK_VIEW,
        SUPPORT_NEIGHBORHOOD, ALLOCATION, INTEGER_COUNTS, STOCK_WITNESS, SEED_OPTIMIZATION, FALLBACK, PLAN_REUSE
    }

    public enum Stage { OTHER, PREPARE, SEARCH, RESTORE, SCHEDULE, ASSEMBLE, VERIFY, FORCE_CHECK, CLEANUP, SNAPSHOT }

    public record Context(Origin origin, Stage stage) {}

    /** Work is in exact ticks (sixteen per work unit), so nested fractional charges are not rounded twice. */
    public record Cost(long searchTicks, long compilationTicks, long activeNanos) {}

    /** Active scopes are published when they yield/close; this is not a stop-the-world worker snapshot. */
    public record Snapshot(Map<Context, Cost> costs) {
        public Snapshot { costs = Map.copyOf(costs); }
    }

    private static final Stage[] ALL_STAGES = Stage.values();
    private static final Origin[] ALL_ORIGINS = Origin.values();
    private static final int STAGES = ALL_STAGES.length;
    private static final Context[] CONTEXTS = new Context[ALL_ORIGINS.length * STAGES];
    static {
        for (var origin : ALL_ORIGINS) for (var stage : ALL_STAGES)
            CONTEXTS[origin.ordinal() * STAGES + stage.ordinal()] = new Context(origin, stage);
    }

    private static Context context(Origin origin, Stage stage) {
        return CONTEXTS[origin.ordinal() * STAGES + stage.ordinal()];
    }

    private final AtomicLongArray totals = new AtomicLongArray(CONTEXTS.length * 3);
    // Free frames hold no reference to a request or to the worker.
    static final class Stack {
        Scope active, free;
    }
    private final Supplier<Stack> workers;

    private final Supplier<PlanningBudget.Phase> workerPhase;

    public PlanningCostTrace() { this(null, ThreadLocal.withInitial(Stack::new)::get); }

    PlanningCostTrace(Supplier<PlanningBudget.Phase> workerPhase, Supplier<Stack> workers) {
        this.workers = workers;
        this.workerPhase = workerPhase;
    }

    private static Stage stage(PlanningBudget.Phase phase) {
        return switch (phase) {
            case SNAPSHOT -> Stage.SNAPSHOT;
            case BUILD, ANALYSE -> Stage.PREPARE;
            case SOLVE -> Stage.SEARCH;
            case VERIFY -> Stage.VERIFY;
            default -> Stage.OTHER;
        };
    }

    static Context unscoped(PlanningBudget.Phase phase) {
        return context(Origin.UNATTRIBUTED, stage(phase));
    }

    /** Package-private lexical lease. Keep it inside try-with-resources,
     * and pass immutable Context records to a worker that takes over. */
    Scope enter(Origin origin, Stage stage) {
        Stack stack = workers.get();
        Scope parent = stack.active;
        Context context = context(origin != null ? origin : parent == null ? Origin.UNATTRIBUTED : parent.context.origin(),
                stage != null ? stage : parent == null ? Stage.OTHER : parent.context.stage());
        long now = System.nanoTime();
        if (parent != null) parent.flush(now);
        Scope scope;
        if (stack.free != null) {
            scope = stack.free;
            stack.free = scope.parent;
        } else scope = new Scope();
        scope.trace = this;
        scope.stack = stack;
        scope.parent = parent;
        scope.context = context;
        scope.owner = Thread.currentThread();
        scope.since = now;
        stack.active = scope;
        return scope;
    }

    Context context() {
        Scope scope = workers.get().active;
        return scope == null ? null : scope.context;
    }

    void charge(long ticks, boolean compilation) {
        charge(workers.get(), ticks, compilation);
    }

    void charge(Stack stack, long ticks, boolean compilation) {
        Scope scope = stack.active;
        if (scope == null) {
            Stage stage = workerPhase == null ? Stage.OTHER : stage(workerPhase.get());
            add(index(Origin.UNATTRIBUTED, stage) + (compilation ? 1 : 0), ticks);
        }
        else if (compilation) scope.compilation = sum(scope.compilation, ticks);
        else scope.search = sum(scope.search, ticks);
    }

    public Snapshot snapshot() {
        Map<Context, Cost> costs = new LinkedHashMap<>();
        for (Origin origin : ALL_ORIGINS) for (Stage stage : ALL_STAGES) {
            int i = index(origin, stage);
            long search = totals.get(i), compilation = totals.get(i + 1), nanos = totals.get(i + 2);
            if (search != 0 || compilation != 0 || nanos != 0)
                costs.put(context(origin, stage), new Cost(search, compilation, nanos));
        }
        return new Snapshot(costs);
    }

    private static int index(Origin origin, Stage stage) { return (origin.ordinal() * STAGES + stage.ordinal()) * 3; }
    private static long sum(long a, long b) { return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b; }
    private void add(int index, long value) {
        if (value == 0) return;
        long old;
        do {
            old = totals.get(index);
            if (old == Long.MAX_VALUE) return;
        } while (!totals.compareAndSet(index, old, sum(old, value)));
    }

    static final class Scope implements AutoCloseable {
        private Scope parent;
        private PlanningCostTrace trace;
        private Stack stack;
        private Thread owner;
        private Context context;
        private long since, search, compilation;

        private Scope() {}

        void select(Origin origin, Stage stage) {
            checkOwner();
            flush(System.nanoTime());
            context = context(origin == null ? context.origin() : origin, stage);
        }

        private void checkOwner() {
            if (Thread.currentThread() != owner || stack.active != this)
                throw new IllegalStateException("Cost scope must close/change on its active worker");
        }

        private void flush(long now) {
            int i = index(context.origin(), context.stage());
            trace.add(i, search);
            trace.add(i + 1, compilation);
            trace.add(i + 2, Math.max(0, now - since));
            search = compilation = 0;
            since = now;
        }

        @Override
        public void close() {
            if (owner == null) return;
            checkOwner();
            long now = System.nanoTime();
            flush(now);
            stack.active = parent;
            if (parent != null) parent.since = now;
            trace = null;
            owner = null;
            parent = stack.free;
            stack.free = this;
            stack = null;
        }
    }
}
