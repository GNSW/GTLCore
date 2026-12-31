// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/** Single owner of a graph task. All methods are called on the server thread. */
public final class GraphJobRuntime<K> {

    /** Fixed when accepting the order. Configuration changes never take a job from its owner. */
    public enum Backend { GRAPH, JIT_GRAPH }

    public enum State {
        RUNNING,
        PAUSED,
        SETTLING,
        COMPLETED,
        CANCELLING,
        CANCELLED,
        NEEDS_ATTENTION
    }

    public enum Outcome {
        ACCEPTED,
        REJECTED,
        BLOCKED,
        IN_DOUBT
    }

    static final int PROVIDER_RETRY_TICKS = 5;

    public interface Adapter<K> {

        /** Zero means blocked; must not transfer inputs. */
        long capacity(GraphRecipe<K> recipe, long requested);

        /** After a zero capacity, may a completed physical batch trigger a fresh probe?
         * Hosts that can distinguish energy, offline or ambiguous providers should veto it. */
        default boolean retryOnOutput() { return true; }

        /** Optional identity token for the exact pool of direct providers just probed.
         * Use the same token only for identical sets of interchangeable slots;
         * partial overlap cannot identify which capacity was released. Report it on
         * a positive grant or explicit machine busy. Change tokens on rebind.
         * Null for energy, offline, ambiguous or unsupported providers.
         * This token stays on the owner thread and never grants capacity. */
        default Object providerPool() { return null; }

        /** Smallest energy quote that failed the last capacity probe, or zero.
         * Positive values may request an early recheck, never a grant. */
        default double retryPower() { return 0; }

        /** Simulate only. Capacity and payment are always checked again. */
        default boolean canSupplyPower(double demand) { return false; }

        /** Immutable mandatory return alternatives for this exact batch; no callback may sample randomness. */
        default List<OutputObligations.ReturnChoice<K>> returnChoices(GraphRecipe<K> recipe, long runs) { return List.of(); }

        /** Inputs are in escrow. Return a non-null outcome; rejection must mean no input-transfer side effects. */
        Outcome push(GraphRecipe<K> recipe, long runs, Map<K, Long> inputs);

        long deliver(K key, long amount);

        long refund(K key, long amount);
    }

    private GraphPlan<K> plan;
    private ResourceLedger<K> owned;
    private final ToLongFunction<K> heldAmount = this::held;
    private final ToLongFunction<K> forecastAmount = this::forecast;
    private final Backend backend;
    private JitGraphScheduler<K> jit;
    // After the first state repair the active suffix may use only a subset.
    // Keep the submitted binding ids with the program, including across saves.
    private List<String> stateBindings = List.of();
    private boolean inTick, disableAfterTick;
    private DagScheduler<K> dag;
    private DependencyScheduler<K> pipeline;
    private final AdaptiveScheduling<K> adaptive = new AdaptiveScheduling<>();
    private final OutputObligations.Notices<K> returnNotices = new OutputObligations.Notices<>();
    private final OutputObligations.ReturnObserver<K> returnObserver = new OutputObligations.ReturnObserver<>() {
        public void returned(long owner, K key, long amount) {
            if (adaptive.observing()) {
                try { adaptive.returned(owner, key, amount); }
                catch (RuntimeException sample) { PlanRetention.checkSignal(sample); }
            }
        }

        @Override public void completed(long owner, Object pool) { release(owner, pool, false); }
        @Override public void possible(long owner, Object pool) { release(owner, pool, true); }

        private void release(long owner, Object pool, boolean tentative) {
            if (jit != null && preparedInputs == null && state == State.RUNNING && !suspended &&
                    !replanning && !needsStateReplan && intelligentScheduling()) {
                try { jit.poolReturned(owner, pool, tentative); }
                catch (RuntimeException sample) { PlanRetention.checkSignal(sample); }
            }
        }
    };
    private Map<K, Long> expected = new LinkedHashMap<>();
    private Map<K, BigInteger> deferredExternal = new LinkedHashMap<>();
    private Map<K, BigInteger> supplyConsent;
    private final Object replanOwner = new Object();
    private final OutputObligations<K> obligations;
    private final String recoveryOwner;
    private long recoveryStage;
    private final ExecutionCounts<String> acceptedRuns = new ExecutionCounts<>();
    private Map<String, BigInteger> committedHistory = new LinkedHashMap<>();
    private boolean replanning;
    private boolean needsStateReplan;
    private long replanEpoch;
    private boolean suffixInstalled;
    private static final class Pending<K> {
        final ExecutionCounts<String> runs = new ExecutionCounts<>();
        final ExecutionCounts<K> outputs = new ExecutionCounts<>();
        final ExecutionCounts<K> inputs = new ExecutionCounts<>();
        final Deque<K> streaming = new ArrayDeque<>();
        IdentityHashMap<GraphRecipe<K>, Long> deniedSince;
        long deniedAt = Long.MIN_VALUE;
        long lastObservation = Long.MIN_VALUE, elapsed;
        long lastTurn = Long.MIN_VALUE;
        int previousStep = 1, quantum = 1;

        void observe(long tick) {
            long gap = tick - lastTurn;
            if (gap == 0) return;
            // Advance a rare retry by one owner update. With a four-tick
            // service cadence both five and six round to the same wakeup.
            // One delayed call need not mean that the service clock changed.
            int step = gap > 0 && gap < PROVIDER_RETRY_TICKS ? (int) gap : 1;
            quantum = step == previousStep ? step : 1;
            previousStep = step;
            lastTurn = tick;
        }
    }

    private Pending<K> pendingWork = new Pending<>();
    private K firstChange;
    private Set<K> changedKeys;
    // Retry only the failed notification on drain, never a physical transfer.
    private Set<K> deferredChanges;
    private Map<K, Long> uncertainInputs = Map.of();
    // Absolute overrides of expected during a provider handoff. Zero is a
    // tombstone; unrelated outstanding batches stay in the base map.
    // The owner can't dispatch again during a push. Reuse only the private
    // scratch maps; snapshots copy them and the provider keeps immutable escrow.
    private final StagedOutputs<K> preparedOutputs = new StagedOutputs<>();

    private Map<K, Long> preparedInputs;

    // A provider often alternates a full lot and a shorter remainder.
    // Memoize only their immutable arithmetic, never a grant, capacity or
    // return contract. Keep the entries private to one outstanding job.
    private IdentityHashMap<GraphRecipe<K>, BatchAmounts<K>> lastBatch;

    private final Map<K, Long> synchronousReturns = new LinkedHashMap<>();
    private final Map<K, Long> synchronousExpectedReturns = new LinkedHashMap<>();
    private final ToLongFunction<K> availableAfterPush = this::heldAfterReturn;
    private final Predicate<K> pendingCredit = preparedOutputs::positive;
    private final BiConsumer<K, Long> markSpent = (key, amount) -> markChanged(key);
    private final BiConsumer<K, Long> consumeOutput = (key, amount) -> pendingWork.outputs.take(key, amount, 1);
    private long preparingOwner;
    private boolean preparingReturned;
    private Map<K, Long> settlementEscrow;
    private Deque<K> refundQueue;
    private State state = State.RUNNING;
    private boolean suspended;
    private boolean cancelRequested;
    private String reason = "";
    private long remainingDelivery;
    private long dispatches, rejections, checks;
    private long version;

    public GraphJobRuntime(GraphPlan<K> plan, Map<K, Long> initial, Map<K, Long> emitted) {
        this(plan, initial, emitted, Map.of());
    }

    public GraphJobRuntime(GraphPlan<K> plan, Map<K, Long> initial, Map<K, Long> emitted,
                           Map<K, BigInteger> deferred) {
        this(plan, initial, emitted, deferred, Backend.GRAPH);
    }

    public GraphJobRuntime(GraphPlan<K> plan, Map<K, Long> initial, Map<K, Long> emitted,
                           Map<K, BigInteger> deferred, Backend backend) {
        this(plan, initial, emitted, deferred, backend, null);
    }

    /** Legacy orders identify only the existing external debt. New hosts
     * distinguish the part the requester explicitly agreed to supply. */
    public GraphJobRuntime(GraphPlan<K> plan, Map<K, Long> initial, Map<K, Long> emitted,
                           Map<K, BigInteger> deferred, Backend backend, Map<K, BigInteger> consent) {
        plan.verifyFunding(true);
        this.backend = java.util.Objects.requireNonNull(backend);
        this.plan = plan;
        this.owned = new ResourceLedger<>(initial);
        if (backend == Backend.JIT_GRAPH) {
            jit = new JitGraphScheduler<>(plan, plan.steps(), plan.patternTimesExact(),
                    key -> plan.initial().getOrDefault(key, 0L));
        } else {
            dag = DagScheduler.create(plan, Map.of());
            pipeline = dag == null ? new DependencyScheduler<>(plan, plan.steps(), adaptive) : null;
        }
        this.expected.putAll(GraphRecipe.amounts(emitted));
        this.obligations = new OutputObligations<>(emitted);
        deferredExternal.putAll(ExactAmounts.copy(deferred));
        supplyConsent = validateConsent(consent);
        recoveryOwner = UUID.randomUUID().toString();
        Set<K> supplied = new LinkedHashSet<>(plan.initialExact().keySet());
        supplied.addAll(initial.keySet());
        supplied.addAll(emitted.keySet());
        supplied.addAll(deferred.keySet());
        supplied.forEach(key -> {
            long window = CheckedAmounts.add(initial.getOrDefault(key, 0L), emitted.getOrDefault(key, 0L));
            if (!BigInteger.valueOf(window).add(deferredExternal.getOrDefault(key, BigInteger.ZERO))
                    .equals(plan.initialExact().getOrDefault(key, BigInteger.ZERO)))
                throw new IllegalArgumentException("Initial material ownership mismatch");
        });
        remainingDelivery = plan.amount();
        initializePending(plan.patternTimesExact());
    }

    public GraphJobRuntime(Snapshot<K> saved) {
        this.backend = java.util.Objects.requireNonNull(saved.backend());
        this.plan = saved.plan();
        plan.verifyFunding(true);
        // The extension is optional. If normalization changed its shape,
        // retain only the independently verified current program.
        if (backend == Backend.JIT_GRAPH && !saved.stateBindings().isEmpty() &&
                IncrementalPlanning.validStateBindings(plan, saved.stateBindings()))
            stateBindings = saved.stateBindings();
        this.owned = new ResourceLedger<>(saved.owned());
        expected.putAll(GraphRecipe.amounts(saved.expected()));
        obligations = new OutputObligations<>(saved.obligations());
        deferredExternal.putAll(ExactAmounts.copy(saved.deferredExternal()));
        supplyConsent = validateConsent(saved.supplyConsent());
        deferredExternal.forEach((key, count) -> {
            if (count.compareTo(plan.initialExact().getOrDefault(key, BigInteger.ZERO)) > 0)
                throw new IllegalArgumentException("Invalid deferred supply");
        });
        expected.forEach((key, count) -> CheckedAmounts.add(owned.get(key), count));
        if (!obligations.all().equals(GraphRecipe.amounts(expected))) throw new IllegalArgumentException("Output accounts disagree");
        recoveryOwner = saved.recovery().owner();
        recoveryStage = saved.recovery().stage();
        committedHistory.putAll(saved.committedHistory());
        if (!saved.recovery().seeds().equals(plan.seeds())) throw new IllegalArgumentException("Recovery contract changed");
        uncertainInputs = GraphRecipe.amounts(saved.uncertainInputs());
        Map<String, BigInteger> plannedRuns = plan.patternTimesExact();
        saved.acceptedRuns().forEach((id, count) -> {
            if (count.signum() < 0 || count.compareTo(plannedRuns.getOrDefault(id, BigInteger.ZERO)) > 0) throw new IllegalArgumentException("Invalid accepted count");
            acceptedRuns.put(id, count);
        });
        // Validate the saved cursor in its own encounter order, but keep
        // plan order for the ledgers on either backend.
        var remainingCounts = plannedRuns;
        if (!acceptedRuns.isEmpty()) {
            var suffix = new LinkedHashMap<>(plannedRuns);
            acceptedRuns.forEach((id, count) -> suffix.compute(id, (key, amount) -> amount.subtract(count)));
            suffix.values().removeIf(value -> value.signum() == 0);
            remainingCounts = suffix;
        }
        if (backend == Backend.GRAPH) this.dag = DagScheduler.create(plan, acceptedRuns.snapshot());
        PlanStep pending = saved.pendingSteps();
        if (backend == Backend.JIT_GRAPH && pending == null)
            throw new IllegalArgumentException("Missing JIT execution cursor");
        if (pending != null && (!saved.cursor().isEmpty() || !saved.pipeline().isEmpty()))
            throw new IllegalArgumentException("Conflicting execution cursors");
        if (pending == null && (dag == null || !saved.cursor().isEmpty() || !saved.pipeline().isEmpty())) {
            // Preserve the exact unaccepted suffix of old single-window saves,
            // including prefetched work. Machine returns retain their owners.
            var previous = new PipelineScheduler<>(new PlanCursor(plan.steps(), saved.cursor()), plan.recipes(), saved.pipeline());
            pending = previous.remainingSteps();
        }
        var pendingCounts = pending == null ? null : PlanCountComputation.of(pending);
        if (pendingCounts != null && !remainingCounts.equals(pendingCounts))
            throw new IllegalArgumentException("Cursor and accepted batch counts disagree");
        if (backend == Backend.JIT_GRAPH) {
            // The saved suffix can have a different encounter order than
            // the original plan. Use the map we just checked against it.
            jit = new JitGraphScheduler<>(plan, pending, pendingCounts, this::forecast);
        } else if (dag == null) pipeline = new DependencyScheduler<>(plan, pending, adaptive);
        remainingDelivery = CheckedAmounts.nonNegative(saved.remainingDelivery());
        if (remainingDelivery > plan.amount()) throw new IllegalArgumentException("Invalid delivery remainder");
        state = saved.state();
        needsStateReplan = saved.needsStateReplan();
        suspended = saved.suspended();
        reason = saved.reason();
        if ((!uncertainInputs.isEmpty() || obligations.ambiguous()) && state != State.CANCELLING && state != State.CANCELLED && state != State.COMPLETED) {
            state = State.NEEDS_ATTENTION;
            if (reason.isEmpty()) reason = "RECOVERED_IN_DOUBT";
        }
        initializePending(remainingCounts);
    }

    private void initializePending(Map<String, BigInteger> remainingCounts) {
        if (state == State.CANCELLING || finished()) return;
        initializePending(pendingWork, remainingCounts, plan, jit, owned, expected, deferredExternal);
        owned.copyKeysTo(changes());
        changes().addAll(expected.keySet());
    }

    private static <K> void initializePending(Pending<K> pendingWork, Map<String, BigInteger> remainingCounts,
                                              GraphPlan<K> plan, JitGraphScheduler<K> jit, ResourceLedger<K> owned,
                                              Map<K, Long> expected, Map<K, BigInteger> deferredExternal) {
        var configured = new ExecutionCounts<K>();
        var funding = jit != null && jit.hasWideRegions()
                ? new java.util.HashMap<K, JitWideAnalysis.Funding>() : null;
        remainingCounts.forEach((id, remaining) -> {
            if (remaining.signum() == 0) return;
            pendingWork.runs.put(id, remaining);
            var recipe = plan.recipes().get(id);
            recipe.executionOutputs().forEach((key, amount) -> pendingWork.outputs.add(key, remaining, amount));
            // Reserve gross turnover, including reusable catalysts, but charge
            // only per-run consumption when proving the output ceiling.
            recipe.inputs().forEach((key, amount) -> pendingWork.inputs.add(key, remaining, amount));
            recipe.configurationInputs().forEach((key, amount) -> configured.add(key, remaining, amount));
        });
        Consumer<K> inspect = key -> {
            // Intermediate material is drained by its consumers. Only a possible
            // final surplus needs early settlement; do not stream a repeatedly
            // returned catalyst just because its gross turnover exceeds long.
            long heldNow = CheckedAmounts.add(owned.get(key), expected.getOrDefault(key, 0L));
            // A capped production count strictly below the space left
            // proves the entire output fits, even before consumption.
            if (funding == null && !deferredExternal.containsKey(key) &&
                    pendingWork.outputs.capped(key) < Long.MAX_VALUE - heldNow) return;
            var held = BigInteger.valueOf(heldNow);
            var upper = held.add(pendingWork.outputs.exact(key));
            var possible = upper.add(deferredExternal.getOrDefault(key, BigInteger.ZERO));
            var used = pendingWork.inputs.exact(key);
            // Per-run consumption is the gross input less configuration.
            // Deducting it can only reduce the final surplus.
            boolean streams = possible.compareTo(ExactAmounts.LONG_MAX) > 0 &&
                    possible.subtract(used).add(configured.exact(key)).compareTo(ExactAmounts.LONG_MAX) > 0;
            if (streams) pendingWork.streaming.add(key);
            if (funding != null) {
                jit.includeOutputCeiling(upper);
                // The existing exact-count pass already visits each output.
                // Only bidirectional keys can constrain an unchanged-order wave.
                // Gross billing also covers configurations consumed per push.
                if (used.signum() > 0) funding.put(key, streams ? new JitWideAnalysis.Funding(null, null) :
                        new JitWideAnalysis.Funding(held.subtract(used), upper));
            }
        };
        var produced = pendingWork.outputs.keySet();
        produced.forEach(inspect);
        for (K key : deferredExternal.keySet()) if (!produced.contains(key)) inspect.accept(key);
        if (funding != null) jit.funding(java.util.Collections.unmodifiableMap(funding));
        if (jit != null) jit.seedWindows(pendingWork.inputs::exact, pendingWork.outputs::exact, expected, owned::get);
    }

    public Backend backend() { return backend; }

    // Preserve the owner's retry rhythm during contention. Start a new
    // binding with a fresh clock and let other handoffs move its origin
    // by at most one grid of stride x stride ordinary retry intervals.
    // Thereafter the binding drifts through all residues independently,
    // even while another branch keeps the CPU busy. A shared provider
    // can only apply one of these clocks per alarm (see JitRetryQueue).
    private long providerRetry(GraphRecipe<K> recipe, long tick) {
        int stride = PROVIDER_RETRY_TICKS;
        var work = pendingWork;
        // A pause or missing controller ticks cannot stand for thousands
        // of unsuccessful probes. Count at most one normal retry interval.
        if (work.lastObservation != Long.MIN_VALUE && tick >= work.lastObservation) {
            work.elapsed += Math.min(stride + 1L, tick - work.lastObservation);
        } else {
            work.elapsed = 0;
            work.deniedAt = Long.MIN_VALUE;
            work.deniedSince = null;
        }
        work.lastObservation = tick;
        long now = work.elapsed;
        if (work.deniedAt == Long.MIN_VALUE) work.deniedAt = now;
        if (work.deniedSince == null) work.deniedSince = new IdentityHashMap<>();
        var since = work.deniedSince.get(recipe);
        if (since == null) {
            work.deniedSince.put(recipe, now);
            return tick + stride;
        }
        long phase = (now - since) / stride;
        if (work.deniedAt > since)
            phase = Math.max(phase - stride * stride, (now - work.deniedAt) / stride);
        return providerDeadline(tick, phase, work.quantum);
    }

    static long providerDeadline(long tick, long phase, int quantum) {
        if (phase <= PROVIDER_RETRY_TICKS) return tick + PROVIDER_RETRY_TICKS;
        long root = (long) Math.sqrt(phase);
        return tick + PROVIDER_RETRY_TICKS + (root * root == phase ? quantum : 0);
    }

    private void retry(long tick) {
        if (jit != null) jit.retry(tick);
        else if (dag != null) dag.retry(tick);
        else pipeline.retry(tick);
    }

    private record ReturnEvent<K>(K actual, K predicted) {}
    private Deque<ReturnEvent<K>> pendingReturns;

    private void announceReturn(K key, K predicted) {
        markChanged(key);
        if (predicted != key) markChanged(predicted);
        resourceChanged(key);
    }

    private void resourceChanged(K key) {
        if (jit != null) jit.resourceChanged(key);
        else if (dag != null) dag.resourceChanged(key);
        else pipeline.resourceChanged(key);
    }

    private long forecast(K key) {
        return CheckedAmounts.add(owned.get(key), expected.getOrDefault(key, 0L));
    }

    private PlanStep pendingSteps() {
        if (jit != null) return jit.snapshot();
        return pipeline == null ? null : pipeline.snapshot();
    }

    public int tick(Adapter<K> adapter, long tick, int workBudget) {
        return tick(adapter, tick, workBudget, System::nanoTime);
    }

    /** Live host policy; disabling drops only optional timing observations, never owned work. */
    public void intelligentScheduling(boolean enabled) {
        adaptive.enabled(enabled);
        if (!enabled && jit != null) jit.disableTiming();
    }

    public boolean intelligentScheduling() { return adaptive.enabled(); }

    /** Optional, one bounded structural job on a caller-supplied non-blocking background executor.
     * No physical grants or inventory cross threads. The owner never waits for a result. */
    public boolean requestJitTemplate(java.util.concurrent.Executor background) {
        return jitAvailable() && jit.requestTemplate(java.util.Objects.requireNonNull(background));
    }

    /** Host-budgeted pump. Both installation and submission are charged to this call. */
    public boolean requestJitTemplate(java.util.concurrent.Executor background, boolean advanced) {
        return requestJitTemplate(background, advanced, null);
    }

    /**
     * Workers can enqueue the next slice without waiting for the next CPU tick.
     * The continuation runs on a worker and must enqueue asynchronously and return
     * true, or return false without scheduling to yield to the next owner pump.
     * It must never access the runtime, inventory or live host objects.
     */
    public boolean requestJitTemplate(java.util.concurrent.Executor background, boolean advanced,
                                      java.util.function.Predicate<Runnable> continuation) {
        return jitAvailable() && jit.requestTemplate(java.util.Objects.requireNonNull(background), advanced, continuation);
    }

    private boolean jitAvailable() {
        return jit != null && !inTick && state == State.RUNNING && !suspended && !replanning &&
                !needsStateReplan;
    }

    public record JitOptimizationMetrics(long generation, int regions, int conservative, int wide, long slices,
                                         long queuedNanos, long computeNanos, long firstResultNanos, long installNanos,
                                         long residentBytes, long guardMisses, long sequentialDispatches,
                                         long batchedDispatches, long peakTaskBytes, long memoryBackoffs,
                                         long cacheHits, Map<String, Integer> regionReasons) {}

    public JitOptimizationMetrics jitOptimizationMetrics() {
        return jit == null ? new JitOptimizationMetrics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, Map.of())
                : jit.diagnostics();
    }

    /** Owner-thread policy change. An accepted tail remains part of the witness. */
    public void disableJitTemplates() {
        if (jit == null) return;
        // A paid wave must finish its current handoff with the proof it used.
        // Retire optional work at the owner boundary, even on failed dispatch.
        if (inTick) disableAfterTick = true;
        else jit.disableTemplates();
    }

    /** Counters belong to the current suffix. They are not part of the physical save. */
    public record JitTemplateMetrics(long submitted, long installed, long applied, long regrouped,
                                     long discarded, long rejected, long failed) {}

    public record JitPeriodMetrics(String reason, int groups, int firstWidth, long firstPeriods, long dispatches) {}

    public JitPeriodMetrics jitPeriodMetrics() {
        return jit == null ? new JitPeriodMetrics("DISABLED", 0, 0, 0, 0) : jit.periodMetrics();
    }

    public record JitRetryMetrics(long early, long misses) {}

    public JitRetryMetrics jitRetryMetrics() {
        return jit == null ? new JitRetryMetrics(0, 0) : jit.retryMetrics();
    }

    public JitTemplateMetrics jitTemplateMetrics() {
        return jit == null ? new JitTemplateMetrics(0, 0, 0, 0, 0, 0, 0) : jit.metrics();
    }

    int tick(Adapter<K> adapter, long tick, int workBudget, LongSupplier clock) {
        if (preparedInputs != null || settlementEscrow != null || inTick) return 0;
        // A provider may synchronously deliver or save, but cannot start a second dispatch.
        inTick = true;
        try {
            return dispatch(adapter, tick, workBudget, clock);
        } finally {
            inTick = false;
            if (disableAfterTick) {
                disableAfterTick = false;
                disableJitTemplates();
            }
        }
    }

    /**
     * Advance an uninterrupted span of positive-budget owner ticks in the event simulator.
     * The caller stops before any receipt, provider event, reload or policy change.
     * A real host must call tick normally, including after ticks lost to chunk unload.
     */
    long skipIdleTicks(long tick, long limitExclusive) {
        if (tick < 0 || limitExclusive <= tick || limitExclusive - tick <= 1 ||
                state != State.RUNNING || inTick || preparedInputs != null || settlementEscrow != null ||
                suspended || replanning || needsStateReplan || expected.isEmpty() && pendingWork.runs.isEmpty() ||
                !deferredExternal.isEmpty() || !pendingWork.streaming.isEmpty()) return 0;
        long limit = limitExclusive - tick - 1;
        long skipped = jit != null ? jit.skipIdleTicks(tick, limit) : dag != null ? dag.idleTicks(tick, limit) : 0;
        if (skipped > 0) {
            adaptive.advanceIdle(tick + skipped, skipped);
            // Replay the last gap of this run of consecutive eligible ticks.
            if (skipped > 1) pendingWork.lastTurn = tick + skipped - 1;
            pendingWork.observe(tick + skipped);
            checks += skipped; // one empty scheduler poll per owner tick
        }
        return skipped;
    }

    private long heldAfterReturn(K key) {
        return CheckedAmounts.add(owned.get(key), synchronousReturns.getOrDefault(key, 0L));
    }

    private int dispatch(Adapter<K> adapter, long tick, int workBudget, LongSupplier clock) {
        adaptive.tick(tick, canDispatch());
        if (state == State.SETTLING || state == State.CANCELLING) {
            settle(adapter, workBudget);
            return 0;
        }
        if (!canDispatch()) return 0;
        while (pendingReturns != null) {
            var event = pendingReturns.getFirst();
            announceReturn(event.actual(), event.predicted());
            pendingReturns.removeFirst();
            if (pendingReturns.isEmpty()) pendingReturns = null;
        }
        replenishExternal();
        if (jit != null) jit.timing.tick(tick, intelligentScheduling());
        drainSurplus(adapter, workBudget);
        if (!canDispatch()) return 0;
        // An owner tick with no dispatch credit can still receive the final output.
        // Never poll a producer on this path. Permit one bounded settlement pass.
        if (workBudget == 0) {
            settleIfReady(adapter, 1);
            return 0;
        }
        // A paused or zero-credit heartbeat cannot poll a provider.
        pendingWork.observe(tick);
        long deadline = clock.getAsLong() + 2_000_000L;
        if (jit != null && intelligentScheduling()) {
            double demand = jit.retryPower(tick);
            if (demand > 0) {
                var owner = jit;
                long stamp = version;
                boolean powered = false;
                try {
                    powered = adapter.canSupplyPower(demand);
                } catch (RuntimeException unavailable) {
                    PlanRetention.checkSignal(unavailable);
                }
                if (!canDispatch()) return 0;
                if (powered && owner == jit && stamp == version && intelligentScheduling()) owner.powerAvailable(tick);
            }
        }
        int pushed = 0;
        int checkBudget = (int) Math.min(4096L, Math.max(0L, workBudget) +
                (jit == null ? PipelineScheduler.WINDOW : 64L));
        for (int work = 0; pushed < workBudget && work < checkBudget && canDispatch(); work++) {
            if (work > 0 && clock.getAsLong() - deadline >= 0) break;
            checks++;
            // This limit covers the entire job. Leave every ready node in
            // place until a receipt retires a ticket, without imposing the
            // provider's retry delay on an unrelated machine.
            if (!obligations.capacityAvailable() && !pendingWork.runs.isEmpty()) {
                reason = "WAIT_IN_FLIGHT_LIMIT";
                break;
            }
            PlanStep.Batch step = jit != null ? jit.poll(tick, heldAmount, forecastAmount) :
                    dag == null ? pipeline.poll(tick, this::forecast, owned::get) : dag.poll(tick);
            if (step == null) {
                settleIfReady(adapter, workBudget - pushed);
                break;
            }
            GraphRecipe<K> recipe = plan.recipes().get(step.recipe());
            long batch = step.runs();
            var ports = recipe.dispatch();
            K missing = null, fullOutput = null;
            for (int i = 0; i < ports.inputs().size(); i++) {
                var input = ports.inputs().get(i);
                long available = owned.get(input.key());
                if (available < input.amount()) {
                    missing = input.key();
                    break;
                }
                long variable = input.amount() - input.fixed();
                if (variable > 0) batch = Math.min(batch, (available - input.fixed()) / variable);
            }
            if (missing != null) {
                reason = "WAIT_INPUT";
                // A single actual shortfall suffices to subscribe for a wake.
                if (jit != null) jit.blocked(missing);
                continue;
            }
            long inputLimit = batch;
            for (int i = 0; i < ports.outputs().size(); i++) {
                var output = ports.outputs().get(i);
                batch = Math.min(batch, output.maxRuns());
                long net = output.net();
                if (net > 0) {
                    // Only physical debits free room. External supply can wait.
                    long future = CheckedAmounts.add(owned.get(output.key()), inFlight(output.key()));
                    long debit = output.withdrawn();
                    if (future > debit) batch = Math.min(batch, (Long.MAX_VALUE - (future - debit)) / net);
                    if (batch == 0) {
                        // Subscribe to the port that actually blocked this run.
                        // Later outputs may have room and never release any.
                        fullOutput = output.key();
                        break;
                    }
                }
            }
            if (batch == 0) {
                reason = "WAIT_INVENTORY_CAPACITY";
                if (jit != null) jit.capacityBlocked(fullOutput);
                else retry(tick + 5);
                continue;
            }
            if (jit != null) {
                if (batch < step.runs() && batch == inputLimit && jit.gather(recipe, batch, forecastAmount)) {
                    reason = "WAIT_INPUT";
                    jit.defer(tick + 1);
                    continue;
                }
                batch = jit.limit(batch, forecastAmount);
                if (batch == 0) {
                    reason = "WAIT_JIT_PREFIX";
                    jit.defer(tick + 1);
                    continue;
                }
            } else if (pipeline != null) {
                batch = pipeline.limit(batch, key -> CheckedAmounts.add(owned.get(key), expected.getOrDefault(key, 0L)));
                if (batch == 0) {
                    reason = "WAIT_PREFIX_RESERVATION";
                    continue;
                }
                batch = pipeline.growthLimit(batch, key -> CheckedAmounts.add(owned.get(key), expected.getOrDefault(key, 0L)));
                if (batch == 0) {
                    reason = "WAIT_GROWTH_WINDOW";
                    pipeline.retry(tick + 1);
                    continue;
                }
            }
            // Authorization lasts only for this selection and ledger version.
            // The host can shrink the proposed batch or deliver during preflight.
            long grantVersion = version;
            var selection = jit;
            Object ownerAtPoll = scheduler();
            long requestedCapacity = batch;
            try {
                batch = Math.min(batch, Math.max(0, adapter.capacity(recipe, batch)));
            } catch (RuntimeException | Error e) {
                preflightSignal(ownerAtPoll, tick, e);
                if (staleGrant(ownerAtPoll, grantVersion, tick)) break;
                attention();
                reason = "PREFLIGHT_FAILED: " + e.getClass().getSimpleName();
                changed();
                break;
            }
            if (staleGrant(ownerAtPoll, grantVersion, tick)) break;
            Object providerPool = null;
            boolean probe = true;
            boolean inline = false;
            double unpowered = 0;
            if (selection != null && intelligentScheduling()) {
                try {
                    providerPool = adapter.providerPool();
                    if (staleGrant(ownerAtPoll, grantVersion, tick)) break;
                    inline = selection.takeInline(recipe.id(), providerPool);
                    if (batch == 0 && (providerPool != null || inline)) probe = adapter.retryOnOutput();
                    if (batch == 0 && providerPool == null) unpowered = adapter.retryPower();
                } catch (RuntimeException | Error unavailable) {
                    preflightSignal(ownerAtPoll, tick, unavailable);
                    providerPool = null;
                    probe = false;
                }
                if (staleGrant(ownerAtPoll, grantVersion, tick)) break;
                if (providerPool != null) selection.providerQueue(ports, providerPool, batch == 0 && probe);
            }
            if (batch == 0) {
                reason = "WAIT_PROVIDER_OR_ENERGY";
                adaptive.blocked(recipe.id());
                long due = providerRetry(recipe, tick);
                if (selection == null) retry(due);
                else if (unpowered > 0 && Double.isFinite(unpowered)) selection.waitPower(due, unpowered);
                else if (!probe) selection.providerBlocked(due, 0, false);
                else if (providerPool != null)
                    selection.retryPool(due, providerPool, requestedCapacity, inline, pendingWork.quantum);
                else {
                    // A recorded peer may still produce an earlier release.
                    long ticket = retryTicket(recipe, adapter, inline, ownerAtPoll, tick);
                    if (staleGrant(ownerAtPoll, grantVersion, tick)) break;
                    selection.providerBlocked(due, ticket, inline && ticket == 0);
                }
                continue;
            }
            boolean scale = selection != null && (batch != 1 || !recipe.reusableInputs().isEmpty());
            var cached = scale && lastBatch != null ? lastBatch.get(recipe) : null;
            var escrow = cached == null ? null : cached.inputs(batch);
            var outputs = escrow == null ? recipe.dispatchOutputs(batch) : cached.outputs(batch);
            List<OutputObligations.ReturnChoice<K>> returns;
            try {
                returns = List.copyOf(adapter.returnChoices(recipe, batch));
                if (staleGrant(ownerAtPoll, grantVersion, tick)) break;
                // Variable returns are guarded by their actual domains and space
                // below. Only a received change invalidates the remaining witness.
                for (int i = 0; i < returns.size(); i++) {
                    var choice = returns.get(i);
                    boolean found = false;
                    for (int slot = 0; slot < recipe.slots().size(); slot++) {
                        int inputSlot = recipe.slots().get(slot).inputSlot();
                        if ((inputSlot < 0 ? slot : inputSlot) == choice.inputSlot()) found = true;
                    }
                    if (!found) throw new IllegalArgumentException("Unknown return input slot");
                }
                if (!obligations.compatible(outputs, returns)) {
                    reason = "WAIT_RETURN_DOMAIN";
                    retry(tick + 5);
                    continue;
                }
            } catch (RuntimeException | Error e) {
                preflightSignal(ownerAtPoll, tick, e);
                if (staleGrant(ownerAtPoll, grantVersion, tick)) break;
                attention();
                reason = "RETURN_CONTRACT_FAILED: " + e.getClass().getSimpleName();
                changed();
                break;
            }
            if (selection != null && selection.needsGrantCheck() && selection.limit(batch, forecastAmount) != batch) {
                reason = "WAIT_JIT_PREFIX";
                selection.defer(tick + 1);
                continue;
            }
            if (escrow == null) {
                escrow = recipe.dispatchInputs(batch);
                if (scale && batch < step.runs()) {
                    if (lastBatch == null) lastBatch = new IdentityHashMap<>();
                    lastBatch.computeIfAbsent(recipe, ignored -> new BatchAmounts<>()).remember(batch, escrow, outputs);
                }
            }
            if (!returns.isEmpty() && !returnCapacity(returns, escrow)) {
                reason = "WAIT_RETURN_CAPACITY";
                retry(tick + 5);
                continue;
            }
            // Observers must still see the pre-dispatch ledger. A save,
            // cancellation or replacement can run while collecting dirty keys.
            AdaptiveScheduling.Sample<K> observation = null;
            try {
                escrow.forEach(markSpent);
                for (int i = 0; i < ports.outputs().size(); i++) markChanged(ports.outputs().get(i).key());
                // Host adapters may subscribe every alternative during push, before
                // publish observes this owner. Include even unused third/fourth keys
                // so a rejection or entirely synchronous return removes them too.
                for (int i = 0; i < returns.size(); i++)
                    for (K key : returns.get(i).allowed()) markChanged(key);
                // Variable returns can differ from the prediction.
                if (returns.isEmpty()) {
                    try {
                        observation = adaptive.sample(recipe.id(), batch, outputs, batch < requestedCapacity);
                    } catch (RuntimeException unavailable) {
                        PlanRetention.checkSignal(unavailable);
                    }
                }
            } catch (RuntimeException | Error signal) {
                // The ready queue has already yielded this item. No provider
                // has seen the grant, so it is safe to offer it again.
                deferGrant(ownerAtPoll, tick);
                throw signal;
            }
            if (staleGrant(ownerAtPoll, grantVersion, tick)) break;
            for (int i = 0; i < ports.outputs().size(); i++) {
                K key = ports.outputs().get(i).key();
                long credit = outputs.get(key);
                // Physical output fits after the debit by the earlier bound.
                // The only remaining pressure can be deferrable external stock.
                long room = Long.MAX_VALUE - (owned.get(key) - escrow.getOrDefault(key, 0L));
                long outstanding = expected.getOrDefault(key, 0L);
                if (outstanding > room - credit) {
                    long postponed = Math.subtractExact(outstanding, room - credit);
                    obligations.deferExternal(key, postponed);
                    long left = expected.get(key) - postponed;
                    if (left == 0) expected.remove(key);
                    else expected.put(key, left);
                    deferredExternal.merge(key, BigInteger.valueOf(postponed), BigInteger::add);
                    changed();
                    outstanding = left;
                }
                preparedOutputs.put(key, CheckedAmounts.add(outstanding, credit));
            }
            owned.takeDispatch(escrow);
            preparedInputs = escrow;
            // Install an ambiguous owner before calling the provider: synchronous
            // receipts and synchronous saves must already have a real owner.
            long owner = obligations.prepare(recipe, batch, outputs, returns);
            preparingOwner = owner;
            adaptive.begin(owner, observation);
            preparingReturned = false;
            Outcome outcome;
            Throwable handoffFailure = null;
            try {
                outcome = adapter.push(recipe, batch, escrow);
            } catch (RuntimeException | Error failure) {
                outcome = Outcome.IN_DOUBT;
                handoffFailure = failure;
            }
            // A malformed host response does not prove that escrow was never
            // transferred. Keep uncertain ownership and finish handoff cleanup
            // through the same path as a provider exception.
            if (outcome == null) outcome = Outcome.IN_DOUBT;
            if (outcome == Outcome.REJECTED || outcome == Outcome.BLOCKED) {
                // Returns owed by an older in-flight DAG batch can arrive during
                // an unrelated rejected push. Only excess callbacks are ambiguous.
                if (preparingReturned) outcome = Outcome.IN_DOUBT;
            }
            if (outcome == Outcome.ACCEPTED) {
                obligations.confirm(owner, returns.isEmpty() ? providerPool : null);
                adaptive.confirm(preparingOwner);
                recoveryStage = CheckedAmounts.add(recoveryStage, 1);
                if (selection != null) selection.accepted(batch, availableAfterPush, pendingCredit,
                        batch < inputLimit && recipe.configurationInputs().isEmpty());
                else if (dag == null) pipeline.accepted(batch);
                else dag.accepted(batch);
                acceptedRuns.add(recipe.id(), batch);
                for (int i = 0; i < ports.inputs().size(); i++) {
                    var input = ports.inputs().get(i);
                    pendingWork.inputs.take(input.key(), batch, input.amount());
                }
                pendingWork.runs.take(recipe.id(), batch, 1);
                if (lastBatch != null && batch == step.runs() && pendingWork.runs.capped(recipe.id()) == 0)
                    lastBatch.remove(recipe);
                outputs.forEach(consumeOutput);
                preparedOutputs.apply(expected);
                owned.restore(synchronousReturns);
                dispatches++;
                pendingWork.deniedAt = Long.MIN_VALUE;
                if (pendingWork.deniedSince != null) pendingWork.deniedSince.remove(recipe);
                pushed++;
                reason = needsStateReplan ? "STATE_RETURN_CHANGED" : "";
            } else if (outcome == Outcome.IN_DOUBT) {
                adaptive.reject(preparingOwner);
                uncertainInputs = escrow; // evidence of a possible transfer, NOT held inventory
                preparedOutputs.apply(expected);
                owned.restore(synchronousReturns);
                attention();
                reason = "DISPATCH_IN_DOUBT";
            } else {
                obligations.reject(preparingOwner);
                adaptive.reject(preparingOwner);
                synchronousExpectedReturns.forEach((key, amount) -> expected.compute(key, (ignored, value) -> value.longValue() == amount ? null : value - amount));
                owned.restore(synchronousReturns);
                owned.restore(escrow);
                rejections++;
                reason = needsStateReplan ? "STATE_RETURN_CHANGED" : outcome.name();
                long due = providerRetry(recipe, tick);
                // A clean refusal of this grant need not block the other
                // bindings on the pool. Let a real outstanding receipt
                // advance this node alone, with the original alarm intact.
                if (outcome == Outcome.REJECTED && providerPool != null && !expected.isEmpty() &&
                        selection != null && selection == jit && canDispatch())
                    selection.providerBlocked(due, outputTicket(recipe), false);
                else retry(due);
            }
            // The provider has returned. Publish the entire ledger before
            // any observer can save it. Buffered receipts now belong only to
            // owned, and accepted inputs are no longer in escrow.
            preparedOutputs.clear();
            preparedInputs = null;
            synchronousReturns.clear();
            preparingOwner = 0;
            boolean receivedHere = preparingReturned;
            preparingReturned = false;
            changed();
            try {
                // Raise a stop only after recording ambiguous ownership and
                // synchronous returns. No part of this transfer can be retried.
                if (handoffFailure != null) PlanRetention.checkSignal(handoffFailure);
                if (cancelRequested) {
                    cancel();
                    break;
                }
                if (selection != null) {
                    if (outcome == Outcome.ACCEPTED && selection.waitingForSpace())
                        selection.freeSpace(escrow.keySet(), this::allOutputsFit, heldAmount);
                    try {
                        if (outcome == Outcome.ACCEPTED && returns.isEmpty())
                            selection.confirmed(recipe, expected, batch, receivedHere, providerPool);
                        // Older flights can finish even during a rejected push.
                        for (var key : synchronousExpectedReturns.keySet())
                            if (!expected.containsKey(key)) selection.timing.drained(key);
                    } catch (RuntimeException sample) {
                        PlanRetention.checkSignal(sample);
                    }
                }
            } finally {
                synchronousExpectedReturns.clear();
            }
        }
        if (state == State.RUNNING && !replanning && !needsStateReplan) replenishExternal();
        return pushed;
    }

    // Called only after the adapter has accepted the debit and both ledgers
    // have been updated. Include every outstanding and deferred receipt.
    private boolean allOutputsFit(K key) {
        if (obligations.variableKey(key)) return false;
        return pendingWork.outputs.exact(key).add(deferredExternal.getOrDefault(key, BigInteger.ZERO))
                .compareTo(BigInteger.valueOf(Long.MAX_VALUE - forecast(key))) <= 0;
    }

    private boolean returnCapacity(List<OutputObligations.ReturnChoice<K>> returns, Map<K, Long> escrow) {
        // Equivalent parallel owners may all return the same legal key.
        // Reserve their aggregate headroom before anything leaves the CPU.
        Map<K, BigInteger> demand = new LinkedHashMap<>();
        for (var choice : returns) for (K key : choice.allowed())
            demand.merge(key, BigInteger.valueOf(choice.amount()), BigInteger::add);
        for (var entry : demand.entrySet()) {
            K key = entry.getKey();
            long after = owned.get(key) - escrow.getOrDefault(key, 0L);
            if (entry.getValue().compareTo(BigInteger.valueOf(Long.MAX_VALUE - after - obligations.receivable(key))) > 0)
                return false;
        }
        return true;
    }

    private long outputTicket(GraphRecipe<K> recipe) {
        if (!intelligentScheduling() || recipe.executionOutputs().isEmpty()) return 0;
        if (recipe.executionOutputs().size() > 1)
            return obligations.multiOutputProbeTicket(recipe, plan.executionGraph(), jit.probingProvider(),
                    pendingWork.runs, pendingWork.outputs);
        K key = recipe.dispatch().outputs().get(0).key();
        long ticket = obligations.outputProbeTicket(key, recipe, plan.executionGraph(), pendingWork.runs, pendingWork.outputs);
        if (ticket != 0) return ticket;
        K sibling = jit.peerReturn(recipe);
        return sibling == null ? 0 : obligations.outputProbeTicket(sibling, null, Long.MAX_VALUE, true);
    }

    private long retryTicket(GraphRecipe<K> recipe, Adapter<K> adapter, boolean probeApproved, Object owner, long tick) {
        long ticket = outputTicket(recipe);
        if (ticket == 0 || probeApproved) return ticket;
        try {
            return adapter.retryOnOutput() ? ticket : 0;
        } catch (RuntimeException | Error unavailable) {
            preflightSignal(owner, tick, unavailable);
            // A missing optional hint leaves the normal timer in force.
            return 0;
        }
    }

    private void attention() {
        state = State.NEEDS_ATTENTION;
        if (jit != null) jit.invalidateTemplate();
    }

    private boolean canDispatch() {
        return state == State.RUNNING && !suspended && !replanning && !needsStateReplan;
    }

    private Object scheduler() {
        return jit != null ? jit : dag != null ? dag : pipeline;
    }

    // A failed probe has not taken custody of inputs. Release only the
    // selection that made the call, even if the host changed the job in it.
    private void preflightSignal(Object owner, long tick, Throwable failure) {
        try {
            PlanRetention.checkSignal(failure);
        } catch (RuntimeException | Error signal) {
            deferGrant(owner, tick);
            throw signal;
        }
    }

    private boolean staleGrant(Object owner, long epoch, long tick) {
        // A provider may synchronously suspend, cancel, return inventory or
        // install a replacement. Only the scheduler that polled owns a ticket.
        if (owner != scheduler() || state != State.RUNNING) return true;
        if (version == epoch && canDispatch()) return false;
        deferGrant(owner, tick);
        return true;
    }

    private void deferGrant(Object owner, long tick) {
        if (owner != scheduler() || state != State.RUNNING) return;
        if (jit != null) jit.defer(tick + 1);
        else retry(tick + 1);
    }

    // Absolute overrides in first-change order. A callback can change
    // an unrelated binding while this provider is handing off a batch.
    private static final class StagedOutputs<K> {
        private K first, second;
        private Long amount, secondAmount;
        private Map<K, Long> rest;

        void put(K key, long value) {
            if (first == null || first.equals(key)) {
                if (first == null) first = key;
                amount = value;
            } else if (second == null || second.equals(key)) {
                if (second == null) second = key;
                secondAmount = value;
            } else {
                if (rest == null) rest = new LinkedHashMap<>();
                rest.put(key, value);
            }
        }

        Long get(K key) {
            if (first != null && first.equals(key)) return amount;
            if (second != null && second.equals(key)) return secondAmount;
            return rest == null ? null : rest.get(key);
        }

        boolean positive(K key) {
            var value = get(key);
            return value != null && value > 0;
        }

        void apply(Map<K, Long> target) {
            if (first == null) return;
            if (amount == 0) target.remove(first);
            else target.put(first, amount);
            if (second == null) return;
            if (secondAmount == 0) target.remove(second);
            else target.put(second, secondAmount);
            if (rest != null) rest.forEach((key, count) -> {
                if (count == 0) target.remove(key);
                else target.put(key, count);
            });
        }

        void clear() {
            first = second = null;
            amount = secondAmount = null;
            if (rest != null) rest.clear();
        }
    }

    private static final class BatchAmounts<K> {
        private long runs, previous;
        private Map<K, Long> inputs, outputs, previousInputs, previousOutputs;

        Map<K, Long> inputs(long size) {
            return size == runs ? inputs : size == previous ? previousInputs : null;
        }

        Map<K, Long> outputs(long size) {
            return size == runs ? outputs : size == previous ? previousOutputs : null;
        }

        void remember(long size, Map<K, Long> escrow, Map<K, Long> production) {
            previous = runs;
            previousInputs = inputs;
            previousOutputs = outputs;
            runs = size;
            inputs = escrow;
            outputs = production;
        }
    }

    private void replenishExternal() {
        if (deferredExternal.isEmpty()) return;
        var iterator = deferredExternal.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            K key = entry.getKey();
            if (obligations.variableKey(key)) continue;
            long space = Long.MAX_VALUE - owned.get(key) - expected.getOrDefault(key, 0L);
            long count = Math.min(space, ExactAmounts.capped(entry.getValue()));
            if (count <= 0) continue;
            obligations.addExternal(Map.of(key, count));
            expected.merge(key, count, CheckedAmounts::add);
            BigInteger remaining = entry.getValue().subtract(BigInteger.valueOf(count));
            if (remaining.signum() == 0) iterator.remove();
            else entry.setValue(remaining);
            changed();
            markChanged(key);
        }
    }

    public long accept(K key, long amount, boolean simulate) {
        if (amount <= 0 || state == State.CANCELLED || state == State.COMPLETED || state == State.CANCELLING) return 0;
        long requested = receivable(key);
        long alreadyBuffered = preparedInputs == null ? 0 : synchronousReturns.getOrDefault(key, 0L);
        long accepted = Math.min(Math.min(amount, requested), Long.MAX_VALUE - owned.get(key) - alreadyBuffered);
        if (accepted <= 0 || simulate) return Math.max(0, accepted);
        // Capture the id before receive retires it. Simulations, partial
        // results and callbacks during a provider handoff cannot wake a retry.
        long ticket = jit != null && preparedInputs == null && jit.watchingProvider() &&
                state == State.RUNNING && !suspended && !replanning && !needsStateReplan &&
                intelligentScheduling() ? obligations.completingOwner(key, accepted) : 0;
        var notices = adaptive.observing() || jit != null && jit.watchingPools() ? returnNotices : null;
        K predicted = obligations.hasChoices() ? obligations.prediction(key) : key;
        boolean substituted = predicted != key && !predicted.equals(key);
        long waiting = predicted == key && !obligations.hasChoices() ? requested : waiting(predicted);
        long left = waiting - accepted;
        if (left < 0) throw new IllegalStateException("Return exceeds predicted demand");

        if (preparedInputs == null) {
            owned.add(key, accepted);
            boolean adjusted = false;
            try {
                if (left == 0) expected.remove(predicted);
                else expected.put(predicted, left);
                adjusted = true;
                obligations.credit(key, predicted, accepted, 0, notices);
            } catch (RuntimeException | Error failure) {
                if (adjusted) expected.put(predicted, waiting);
                owned.remove(key, accepted);
                throw failure;
            }
        } else {
            // A provider may call accept while a dispatch is still in escrow.
            // Keep the actual return separate from its predicted obligation.
            long posted = synchronousExpectedReturns.getOrDefault(predicted, 0L);
            synchronousReturns.put(key, alreadyBuffered + accepted);
            try {
                synchronousExpectedReturns.put(predicted, CheckedAmounts.add(posted, accepted));
                preparedOutputs.put(predicted, left);
                preparingReturned |= obligations.credit(key, predicted, accepted, preparingOwner, notices) > 0;
            } catch (RuntimeException | Error failure) {
                if (alreadyBuffered == 0) synchronousReturns.remove(key);
                else synchronousReturns.put(key, alreadyBuffered);
                if (posted == 0) synchronousExpectedReturns.remove(predicted);
                else synchronousExpectedReturns.put(predicted, posted);
                preparedOutputs.put(predicted, waiting);
                throw failure;
            }
        }
        if (substituted) {
            needsStateReplan = true;
            reason = "STATE_RETURN_CHANGED";
        }
        changed();
        // This receipt can release a provider but cannot restart the
        // individual clock of a different blocked binding.
        pendingWork.deniedAt = Long.MIN_VALUE;
        if (notices != null) {
            Object pool = notices.publish(returnObserver, key);
            // No owner identified. Keep exact ticket wakeups first and use only
            // the queue's bounded speculative checks, never a capacity credit.
            if (pool != null && ticket == 0) returnObserver.possible(0, pool);
        }
        if (jit != null && preparedInputs == null) {
            try {
                if (left == 0) jit.timing.drained(predicted);
                if (ticket != 0 && !substituted) jit.providerReturned(ticket);
            } catch (RuntimeException sample) {
                PlanRetention.checkSignal(sample);
            }
        }
        // Pool timing and the retired owner must be visible before waking
        // consumers. A failed notification cannot revoke this receipt.
        try {
            announceReturn(key, predicted);
        } catch (RuntimeException notification) {
            if (pendingReturns == null) pendingReturns = new ArrayDeque<>();
            pendingReturns.addLast(new ReturnEvent<>(key, predicted));
            PlanRetention.checkSignal(notification);
        }
        return accepted;
    }

    /**
     * Named-book orders use their target as a completion marker. Retire only
     * that marker after all work and all other physical returns are settled;
     * never fabricate a book, waive missing inputs, or discard real byproducts.
     */
    public boolean completePlaceholder() {
        if (state != State.RUNNING || suspended || replanning || needsStateReplan || preparedInputs != null ||
                settlementEscrow != null || !pendingWork.runs.isEmpty() || !uncertainInputs.isEmpty() ||
                obligations.ambiguous() || obligations.hasChoices() || !obligations.external().isEmpty() || !deferredExternal.isEmpty() || !seedsHeld())
            return false;
        if (expected.keySet().stream().anyMatch(key -> !key.equals(plan.target()))) return false;
        expected.clear();
        obligations.clear();
        remainingDelivery = 0;
        state = State.SETTLING;
        if (jit != null) jit.invalidateTemplate();
        reason = "PLACEHOLDER_COMPLETION";
        changed();
        markChanged(plan.target());
        return true;
    }

    private void settleIfReady(Adapter<K> adapter, int budget) {
        if (!pendingWork.runs.isEmpty() || !expected.isEmpty() || !deferredExternal.isEmpty()) return;
        if (!(jit != null ? jit.finished() : dag == null ? pipeline.finished() : dag.finished())) return;
        if (!seedsHeld()) {
            attention();
            reason = "RECOVERY_UNFUNDED";
            changed();
            return;
        }
        if (jit != null) jit.invalidateTemplate();
        state = State.SETTLING;
        changed();
        settle(adapter, budget);
    }
    private void settle(Adapter<K> adapter, int budget) {
        if (budget <= 0) return;
        if (state == State.SETTLING && remainingDelivery > 0) {
            long available = owned.get(plan.target());
            if (available < remainingDelivery) {
                attention();
                reason = "UNFUNDED_DELIVERY";
                changed();
                return;
            }
            long delivered = transfer(adapter, plan.target(), remainingDelivery, true);
            if (delivered < 0) return;
            markChanged(plan.target());
            if (cancelRequested) {
                cancel();
                return;
            }
            if (remainingDelivery != 0) return;
        }
        if (refundQueue == null) {
            refundQueue = new ArrayDeque<>();
            owned.copyKeysTo(refundQueue);
        }
        int attempts = Math.min(budget, refundQueue.size());
        for (int i = 0; i < attempts; i++) {
            K key = refundQueue.getFirst();
            long amount = owned.get(key);
            if (amount == 0) {
                refundQueue.removeFirst();
                continue;
            }
            long refunded = transfer(adapter, key, amount, false);
            if (refunded < 0) return;
            refundQueue.removeFirst();
            if (refunded < amount) refundQueue.addLast(key);
            markChanged(key);
            if (cancelRequested) {
                cancel();
                return;
            }
        }
        if (owned.isEmpty()) {
            state = state == State.CANCELLING ? State.CANCELLED : State.COMPLETED;
            changed();
        }
    }

    private void drainSurplus(Adapter<K> adapter, int budget) {
        int limit = Math.min(32, Math.max(0, budget));
        int transfers = 0;
        int visits = Math.min(limit, pendingWork.streaming.size());
        for (int i = 0; i < visits && transfers < limit && state == State.RUNNING; i++) {
            // A full destination must not starve other keys of their headroom.
            K key = pendingWork.streaming.removeFirst();
            pendingWork.streaming.addLast(key);
            BigInteger reserved = pendingWork.inputs.exact(key)
                    .add(BigInteger.valueOf(plan.seeds().getOrDefault(key, 0L)));
            BigInteger spare = BigInteger.valueOf(owned.get(key)).subtract(reserved);
            if (spare.signum() <= 0) continue;
            long available = spare.longValueExact();
            boolean freed = false;
            if (key.equals(plan.target()) && remainingDelivery > 0) {
                long sent = transfer(adapter, key, Math.min(available, remainingDelivery), true);
                if (sent < 0) return;
                freed = sent > 0;
                available -= sent;
                transfers++;
                if (cancelRequested) {
                    cancel();
                    return;
                }
                // Undelivered target stock is still reserved for this order.
                available = Math.max(0, available - remainingDelivery);
            }
            if (available > 0 && transfers < limit) {
                long sent = transfer(adapter, key, available, false);
                if (sent < 0) return;
                freed |= sent > 0;
                transfers++;
                if (cancelRequested) {
                    cancel();
                    return;
                }
            }
            if (freed) {
                markChanged(key);
                // An early delivery or refund frees output room just like a
                // consumer debit. It cannot make an input subscriber payable.
                if (jit != null) jit.roomReleased(key, this::allOutputsFit, heldAmount);
                else resourceChanged(key);
            }
        }
    }

    private static long validTransfer(long accepted, long offered) {
        if (accepted < 0 || accepted > offered) throw new IllegalStateException("Invalid external transfer result");
        return accepted;
    }

    private long transfer(Adapter<K> adapter, K key, long offered, boolean delivery) {
        owned.remove(key, offered);
        settlementEscrow = Map.of(key, offered);
        try {
            long accepted = validTransfer(delivery ? adapter.deliver(key, offered) : adapter.refund(key, offered), offered);
            // A successful external debit is irrevocable. Commit it before
            // key notifications, deferred cancellation or a reentrant save.
            if (delivery) remainingDelivery -= accepted;
            if (accepted > 0) changed();
            long residual = offered - accepted;
            if (residual > 0) {
                if (accepted > 0) settlementEscrow = Map.of(key, residual);
                owned.add(key, residual);
            }
            return accepted;
        } catch (RuntimeException | Error e) {
            // The requester/storage might already have accepted material before
            // throwing. The handoff is not a rollback-capable transaction.
            uncertainInputs = settlementEscrow;
            attention();
            reason = "SETTLEMENT_IN_DOUBT: " + e.getClass().getSimpleName();
            changed();
            PlanRetention.checkSignal(e);
            return -1;
        } finally {
            settlementEscrow = null;
        }
    }

    public void cancel() {
        if (preparedInputs != null || settlementEscrow != null) {
            cancelRequested = true;
            return;
        }
        if (jit != null) jit.invalidateTemplate();
        cancelRequested = false;
        replanning = false;
        needsStateReplan = false;
        replanEpoch++;
        if (state == State.COMPLETED || state == State.CANCELLED || state == State.CANCELLING) return;
        refundQueue = null;
        // Late machine outputs now bypass this task and enter the network normally.
        changes().addAll(expected.keySet());
        changes().addAll(pendingWork.outputs.keySet());
        expected.clear();
        obligations.clear();
        pendingWork.outputs.clear();
        deferredExternal.clear();
        pendingWork.runs.clear();
        pendingWork.inputs.clear();
        pendingWork.streaming.clear();
        pendingWork.deniedSince = null;
        pendingWork.deniedAt = Long.MIN_VALUE;
        state = State.CANCELLING;
        reason = "CANCELLED";
        changed();
    }

    public void suspend(boolean value) {
        if (suspended != value) {
            if (value) disableJitTemplates();
            suspended = value;
            changed();
        }
    }

    public boolean suspended() {
        return suspended;
    }

    /** Freeze only future dispatch; existing physical returns remain receivable. */
    public ReplanCheckpoint<K> beginReplan() {
        if (state != State.RUNNING || replanning || preparedInputs != null || settlementEscrow != null || !uncertainInputs.isEmpty())
            throw new IllegalStateException("Task cannot be replanned during an ambiguous handoff");
        if (obligations.hasChoices()) throw new IllegalStateException("Unresolved state returns cannot fund a replacement");
        long revision = version;
        var inventory = replanInventory();
        var checkpoint = new ReplanCheckpoint<>(replanEpoch + 1, plan.target(), remainingDelivery, plan.seeds(),
                forecastInventory(), inventory, new RemainingPlan<>(plan, pendingSteps(), pendingWork.runs.snapshot(),
                pendingWork.outputs.exact(plan.target()).signum() > 0));
        if (version != revision) throw new IllegalStateException("Task changed during replan capture");
        if (jit != null) jit.invalidateTemplate();
        replanEpoch = checkpoint.epoch();
        suffixInstalled = false;
        replanning = true;
        reason = "REPLANNING";
        changed();
        return checkpoint;
    }

    public Map<K, Long> forecastInventory() {
        if (obligations.hasChoices()) throw new IllegalStateException("Unresolved state returns have no exact forecast");
        Map<K, Long> forecast = new LinkedHashMap<>(owned.snapshot());
        expected.forEach((key, count) -> forecast.merge(key, count, CheckedAmounts::add));
        return GraphRecipe.amounts(forecast);
    }

    private Map<K, BigInteger> validateConsent(Map<K, BigInteger> consent) {
        if (consent != null && consent.isEmpty()) return Map.of();
        var waiting = externalWaitingExact();
        if (consent == null) return waiting;
        var granted = ExactAmounts.copy(consent);
        for (var entry : granted.entrySet())
            if (entry.getValue().compareTo(waiting.getOrDefault(entry.getKey(), BigInteger.ZERO)) > 0)
                throw new IllegalArgumentException("Supply consent exceeds unreceived inputs");
        return granted;
    }

    private Map<K, BigInteger> remainingConsent() {
        if (supplyConsent.isEmpty()) return Map.of();
        Map<K, BigInteger> active = new LinkedHashMap<>();
        supplyConsent.forEach((key, cap) -> {
            var due = deferredExternal.getOrDefault(key, BigInteger.ZERO).add(BigInteger.valueOf(obligations.external(key)));
            if (due.signum() > 0) active.put(key, due.min(cap));
        });
        return ExactAmounts.copy(active);
    }

    private ReplanInventory<K> replanInventory() {
        return new ReplanInventory<>(owned.snapshot(), inFlight(), externalWaitingExact(), remainingConsent());
    }

    /** Call after resolving current emitters and before extracting any stock. */
    public ReplanInventory.Quote<K> quoteSuffix(long epoch, GraphPlan<K> replacement, Map<K, BigInteger> emissions) {
        if (!replanCurrent(epoch)) throw new IllegalStateException("Stale replacement");
        long revision = version;
        return replanInventory().quote(replanOwner, epoch, revision, replacement, emissions);
    }

    public boolean replanCurrent(long epoch) {
        return replanning && epoch == replanEpoch && state == State.RUNNING;
    }

    /** The runtime, not an optional host callback, commits the suffix. */
    boolean installed(long epoch) {
        return suffixInstalled && replanEpoch == epoch;
    }

    public void abortReplan(long epoch, String reason) {
        if (!replanCurrent(epoch)) return;
        replanning = false;
        this.reason = reason;
        changed();
    }

    public void waitForReplanDependency(long epoch, String diagnostic) {
        if (!replanCurrent(epoch)) return;
        reason = diagnostic;
        changed();
    }

    /** Replace the uncommitted program while keeping actual inventory and every accepted output owner. */
    public boolean replaceSuffix(long epoch, GraphPlan<K> replacement, Map<K, Long> extraHeld, Map<K, Long> extraExternal) {
        return installSuffix(epoch, version, replacement, extraHeld, extraExternal, null);
    }

    public boolean replaceSuffix(ReplanInventory.Quote<K> quote, Map<K, Long> taken) {
        if (quote.owner != replanOwner || quote.revision != version || !replanCurrent(quote.epoch) ||
                !quote.accepts(taken)) return false;
        return installSuffix(quote.epoch, quote.revision, quote.replacement, taken, Map.of(), quote);
    }

    private boolean installSuffix(long epoch, long revision, GraphPlan<K> replacement, Map<K, Long> extraHeld,
                                  Map<K, Long> extraExternal, ReplanInventory.Quote<K> quote) {
        if (revision != version || !replanCurrent(epoch)) return false;
        if (!replacement.target().equals(plan.target()) || replacement.amount() != remainingDelivery)
            throw new IllegalArgumentException("Replan changed the order target");
        // The order's policy also covers startup materials inferred by planning,
        // even when no explicit recovery seed was needed in its original word.
        if (plan.preserveSeeds() && !replacement.preserveSeeds())
            throw new IllegalArgumentException("Replan dropped seed preservation");
        for (var seed : plan.seeds().entrySet())
            if (replacement.seeds().getOrDefault(seed.getKey(), 0L) < seed.getValue()) throw new IllegalArgumentException("Replan dropped recovery ownership");
        replacement.verifyFunding(true);
        extraHeld = GraphRecipe.amounts(extraHeld);
        extraExternal = GraphRecipe.amounts(extraExternal);
        // Rebuild the request window, never the physical tickets. Old
        // external requests can be reduced or retired, even when the new
        // suffix also produces that key. Only real surplus is refundable.
        var previous = obligations.external();
        var required = replacement.initialExact();
        Map<K, Long> due = new LinkedHashMap<>(expected);
        previous.forEach((key, n) -> due.compute(key, (k, total) -> total.equals(n) ? null : total - n));
        Map<K, Long> projected = new LinkedHashMap<>(owned.snapshot());
        extraHeld.forEach((key, count) -> projected.merge(key, count, CheckedAmounts::add));
        // In-flight returns belong in the forecast but never in held stock.
        var nextOwned = new ResourceLedger<>(projected);
        due.forEach((key, count) -> projected.merge(key, count, CheckedAmounts::add));
        // Rebuild the exact unpaid side independently of the long-sized
        // receiving window. A quoted replacement renews only the new
        // demand. The legacy overload also accepts explicit transfers
        // unrelated to the work being retired.
        Map<K, BigInteger> outstanding;
        Map<K, BigInteger> permission;
        if (quote != null) {
            outstanding = quote.waiting(extraHeld);
            permission = quote.consent(extraHeld);
        } else {
            outstanding = new LinkedHashMap<>(ExactAmounts.copy(extraExternal));
            externalWaitingExact().forEach((key, count) -> {
                var charged = BigInteger.valueOf(projected.getOrDefault(key, 0L))
                        .add(outstanding.getOrDefault(key, BigInteger.ZERO));
                var unmet = required.getOrDefault(key, BigInteger.ZERO).subtract(charged);
                var retain = count.subtract(pendingWork.inputs.exact(key)).max(count.min(unmet));
                if (retain.signum() > 0) outstanding.merge(key, retain, BigInteger::add);
            });
            permission = new LinkedHashMap<>();
            remainingConsent().forEach((key, cap) -> {
                var left = cap.min(outstanding.getOrDefault(key, BigInteger.ZERO));
                if (left.signum() > 0) permission.put(key, left);
            });
        }
        Map<K, Long> window = new LinkedHashMap<>();
        Map<K, BigInteger> later = new LinkedHashMap<>();
        outstanding.forEach((key, count) -> {
            long space = Long.MAX_VALUE - projected.getOrDefault(key, 0L);
            long receive = Math.min(space, ExactAmounts.capped(count));
            if (receive > 0) {
                window.put(key, receive);
                projected.merge(key, receive, CheckedAmounts::add);
                due.merge(key, receive, CheckedAmounts::add);
            }
            var rest = count.subtract(BigInteger.valueOf(receive));
            if (rest.signum() > 0) later.put(key, rest);
        });
        Map<K, BigInteger> opening = new LinkedHashMap<>(ExactAmounts.copy(projected));
        later.forEach((key, count) -> opening.merge(key, count, BigInteger::add));
        for (var entry : required.entrySet())
            if (opening.getOrDefault(entry.getKey(), BigInteger.ZERO).compareTo(entry.getValue()) < 0)
                throw new IllegalArgumentException("Unfunded replacement suffix");
        // The replacement has already passed physical verification. A
        // larger opening cannot invalidate that lower bound. Include a
        // retained surplus transfer in the saved ownership certificate.
        for (var supply : outstanding.entrySet()) {
            if (supply.getValue().compareTo(required.getOrDefault(supply.getKey(), BigInteger.ZERO)) > 0) {
                replacement = GraphPlan.ownedRefill(replacement, replacement.steps(), replacement.recipes(),
                        ExactAmounts.copy(opening), Map.of(), replacement.result(), replacement.searchNodes());
                replacement.verifyFunding(false);
                break;
            }
        }
        var history = nextHistory();
        var newDag = jit == null ? DagScheduler.create(replacement, Map.of()) : null;
        var newPipeline = jit == null && newDag == null ? new DependencyScheduler<>(replacement, replacement.steps(), adaptive) : null;
        var newJit = jit == null ? null : new JitGraphScheduler<>(replacement, replacement.steps(),
                replacement.patternTimesExact(), key -> projected.getOrDefault(key, 0L));
        var pending = new Pending<K>();
        initializePending(pending, replacement.patternTimesExact(), replacement, newJit, nextOwned, due, later);
        var notifications = copyChanges();
        notifications.addAll(previous.keySet());
        notifications.addAll(deferredExternal.keySet());
        notifications.addAll(pendingWork.outputs.keySet());
        nextOwned.copyKeysTo(notifications);
        notifications.addAll(due.keySet());
        var publishWindow = obligations.prepareWindow(window);

        // The caller returns extraHeld on *any* unsuccessful handoff. Do
        // all work that can invoke a key callback before transferring it.
        if (version != revision || !replanCurrent(epoch)) return false;
        publishWindow.run();
        owned = nextOwned;
        deferredExternal = later;
        supplyConsent = permission;
        expected = due;
        committedHistory = history;
        acceptedRuns.clear();
        firstChange = null;
        changedKeys = notifications;
        pendingWork = pending;
        plan = replacement;
        lastBatch = null;
        dag = newDag;
        pipeline = newPipeline;
        jit = newJit;
        stateBindings = List.of();
        adaptive.reset();
        suffixInstalled = true;
        replanning = false;
        needsStateReplan = false;
        reason = "";
        changed();
        return true;
    }

    private Map<String, BigInteger> nextHistory() {
        var history = new LinkedHashMap<>(committedHistory);
        acceptedRuns.forEach((id, count) -> history.merge(id, count, BigInteger::add));
        return history;
    }

    private Set<K> copyChanges() {
        var copy = new LinkedHashSet<K>();
        if (firstChange != null) copy.add(firstChange);
        if (changedKeys != null) copy.addAll(changedKeys);
        return copy;
    }

    /**
     * Submit settled state changes to incremental planning. A declined or
     * stale repair leaves the order paused for the normal replan owner.
     * Dispatch still requires a fresh grant and actual physical payment.
     */
    public boolean resumeStateChain(java.util.function.Predicate<GraphRecipe<K>> live) {
        if (jit == null || suspended || inTick || !stateReplanReady() || obligations.ambiguous() ||
                !deferredExternal.isEmpty() || !obligations.external().isEmpty() ||
                remainingDelivery != plan.amount() || !plan.seeds().isEmpty() ||
                !expected.isEmpty() && (expected.size() != 1 || !expected.containsKey(plan.target()))) return false;
        // No operation can consume the changed key after the last firing.
        // Keep actual ownership, including any undelivered fixed target.
        if (pendingWork.runs.isEmpty()) {
            if (forecast(plan.target()) < remainingDelivery) return false;
            needsStateReplan = false;
            reason = "";
            changed();
            return true;
        }
        long epoch = version;
        var selected = stateBindings.isEmpty() ? IncrementalPlanning.selectedStates(plan) : stateBindings;
        if (selected.isEmpty()) return false;
        var replacement = IncrementalPlanning.repairStates(plan, selected, pendingWork.runs.snapshot(),
                forecastInventory(), pendingWork.outputs.exact(plan.target()));
        if (replacement == null || version != epoch) return false;
        for (String id : replacement.patternTimesExact().keySet()) {
            if (!live.test(replacement.recipes().get(id)) || version != epoch || !stateReplanReady() || suspended)
                return false;
        }
        var next = new JitGraphScheduler<>(replacement, replacement.steps(), replacement.patternTimesExact(), this::forecast);
        var history = nextHistory();
        var pending = new Pending<K>();
        initializePending(pending, replacement.patternTimesExact(), replacement, next, owned, expected, Map.of());
        var notifications = copyChanges();
        // A substituted state can disappear from both sides of the word.
        // Notify removed keys as well as newly selectable ones.
        notifications.addAll(pendingWork.inputs.keySet());
        notifications.addAll(pending.inputs.keySet());
        notifications.addAll(pendingWork.outputs.keySet());
        notifications.addAll(pending.outputs.keySet());
        if (version != epoch || !stateReplanReady() || suspended) return false;
        jit.invalidateTemplate();
        committedHistory = history;
        acceptedRuns.clear();
        firstChange = null;
        changedKeys = notifications;
        pendingWork = pending;
        plan = replacement;
        lastBatch = null;
        jit = next;
        stateBindings = selected;
        needsStateReplan = false;
        reason = "";
        changed();
        return true;
    }

    public Map<String, Long> committedRuns() {
        if (committedHistory.isEmpty()) return acceptedRuns.longView();
        Map<String, BigInteger> all = new LinkedHashMap<>(committedHistory);
        acceptedRuns.forEach((id, count) -> all.merge(id, count, BigInteger::add));
        return ExactAmounts.longView(all);
    }

    /** Hints only. Current bindings, physical prefix and seed floors must be checked again. */
    public record RemainingPlan<K>(GraphPlan<K> source, PlanStep steps, Map<String, BigInteger> counts,
                                   boolean producingTarget) {}

    public record ReplanCheckpoint<K>(long epoch, K target, long remaining, Map<K, Long> recoverySeeds,
                                      Map<K, Long> forecast, ReplanInventory<K> inventory, RemainingPlan<K> previous) {
        public ReplanCheckpoint(long epoch, K target, long remaining, Map<K, Long> recoverySeeds, Map<K, Long> forecast) {
            this(epoch, target, remaining, recoverySeeds, forecast, null, null);
        }
    }

    public State state() {
        return state;
    }

    public String reason() {
        // An idle flow may recheck and renew its input subscription
        // inside poll() without offering a batch to the runtime.
        if ("".equals(reason) && jit != null && canDispatch() && jit.waitingOnlyForInput()) return "WAIT_INPUT";
        return reason;
    }

    public GraphPlan<K> plan() {
        return plan;
    }

    public Map<K, Long> owned() {
        return owned.snapshot();
    }

    public long held(K key) {
        return owned.get(key);
    }

    public Map<K, Long> expected() {
        return GraphRecipe.amounts(expected);
    }

    /** Includes legal receipt alternatives without adding them to the material forecast. */
    public Set<K> receivableKeys() { return obligations.receivableKeys(); }

    public long receivable(K key) { return obligations.variableKey(key) ? obligations.receivable(key) : waiting(key); }

    public boolean pendingStateReturns() { return obligations.hasChoices(); }

    public boolean needsStateReplan() { return needsStateReplan; }

    public boolean stateReplanReady() {
        return needsStateReplan && !obligations.hasChoices() && state == State.RUNNING &&
                !replanning && preparedInputs == null && settlementEscrow == null && uncertainInputs.isEmpty();
    }

    public Map<K, Long> externalWaiting() {
        return obligations.external();
    }

    public long externalWaiting(K key) {
        return obligations.external(key);
    }

    /** Hosts may poll existing stock for these inputs. The current external
     * window remains authoritative for how much can actually be received. */
    public Set<K> supplyKeys() { return remainingConsent().keySet(); }

    public Map<K, BigInteger> externalWaitingExact() {
        Map<K, BigInteger> total = new LinkedHashMap<>(deferredExternal);
        obligations.external().forEach((key, count) -> total.merge(key, BigInteger.valueOf(count), BigInteger::add));
        return ExactAmounts.copy(total);
    }

    public Map<K, Long> inFlight() {
        return obligations.inFlight();
    }

    public long inFlight(K key) {
        // The committed waiting account already aggregates every physical
        // batch. Reuse it for status queries instead of walking all owners.
        return expected.getOrDefault(key, 0L) - obligations.external(key);
    }

    private boolean seedsHeld() {
        return plan.seeds().entrySet().stream().allMatch(seed -> owned.get(seed.getKey()) >= seed.getValue());
    }

    public RecoveryObligation<K> recovery() {
        RecoveryObligation.Status status;
        if (state == State.CANCELLING || state == State.CANCELLED) status = RecoveryObligation.Status.ABANDONED;
        else if (state == State.SETTLING || state == State.COMPLETED) status = RecoveryObligation.Status.RESTORED;
        else if (seedsHeld()) status = RecoveryObligation.Status.READY;
        else status = obligations.hasFlights() ? RecoveryObligation.Status.IN_FLIGHT : RecoveryObligation.Status.INTERMEDIATE;
        return new RecoveryObligation<>(recoveryOwner, "order", plan.seeds(), recoveryStage, status);
    }

    public long waiting(K key) {
        Long prepared = preparedInputs == null ? null : preparedOutputs.get(key);
        return prepared == null ? expected.getOrDefault(key, 0L) : prepared;
    }

    private Map<K, Long> preparedExpected() {
        // A synchronous save needs the complete view. Ordinary dispatch only
        // reads or commits keys changed by this handoff, including older returns.
        Map<K, Long> result = new LinkedHashMap<>(expected);
        preparedOutputs.apply(result);
        return GraphRecipe.amounts(result);
    }

    public long remainingDelivery() {
        return remainingDelivery;
    }

    public long version() {
        return version;
    }

    public long dispatches() {
        return dispatches;
    }

    public long rejections() {
        return rejections;
    }

    public long checks() {
        return checks;
    }

    public long pendingOutput(K key) {
        return pendingWork.outputs.capped(key);
    }

    public Set<K> pendingKeys() {
        return Set.copyOf(pendingWork.outputs.keySet());
    }

    // An ordinary receipt dirties one key between host drains. Materialize
    // the ordered set only on a second distinct key or a bulk inventory change.
    private void markChanged(K key) {
        try {
            if (changedKeys != null) changedKeys.add(key);
            else if (firstChange == null) firstChange = key;
            else if (!firstChange.equals(key)) changes().add(key);
        } catch (RuntimeException notification) {
            if (deferredChanges == null) deferredChanges = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            deferredChanges.add(key);
            PlanRetention.checkSignal(notification);
        }
    }

    private Set<K> changes() {
        if (changedKeys == null) {
            var keys = new LinkedHashSet<K>();
            if (firstChange != null) keys.add(firstChange);
            firstChange = null;
            changedKeys = keys;
        }
        return changedKeys;
    }

    public Set<K> drainChangedKeys() {
        if (deferredChanges != null) {
            changes().addAll(deferredChanges);
            deferredChanges = null;
        }
        if (firstChange != null) {
            K key = firstChange;
            firstChange = null;
            return Set.of(key);
        }
        if (changedKeys == null) return Set.of();
        var keys = changedKeys;
        changedKeys = null;
        return keys.isEmpty() ? Set.of() : java.util.Collections.unmodifiableSet(keys);
    }

    public boolean finished() {
        return state == State.COMPLETED || state == State.CANCELLED;
    }

    /** Explicit ownership transfer to AE's destruction/drop inventory after cancellation. */
    public Map<K, Long> detachCancelledInventory() {
        if (state != State.CANCELLING && state != State.CANCELLED) throw new IllegalStateException("Task still active");
        if (settlementEscrow != null) throw new IllegalStateException("Refund in progress");
        Map<K, Long> detached = owned.snapshot();
        detached.forEach(owned::remove);
        state = State.CANCELLED;
        changed();
        return detached;
    }

    public Map<String, Long> pendingRuns() {
        if (state == State.CANCELLING || finished()) return Map.of();
        return pendingWork.runs.longView();
    }

    private void changed() {
        version++;
    }

    public Snapshot<K> snapshot() {
        if (settlementEscrow != null) {
            return new Snapshot<>(plan, owned.snapshot(), GraphRecipe.amounts(expected), settlementEscrow,
                    acceptedRuns.snapshot(), List.of(), List.of(), remainingDelivery,
                    State.NEEDS_ATTENTION, suspended, "SETTLEMENT_IN_DOUBT_SAVED_DURING_HANDOFF", obligations.snapshot(), recovery(), Map.copyOf(committedHistory), ExactAmounts.copy(deferredExternal),
                    pendingSteps(), needsStateReplan, backend, stateBindings, remainingConsent());
        }
        if (preparedInputs != null) {
            Map<K, Long> held = new LinkedHashMap<>(owned.snapshot());
            synchronousReturns.forEach((key, amount) -> held.merge(key, amount, CheckedAmounts::add));
            // A provider may cause a synchronous save. Its handoff has not
            // returned, so persist an ambiguous ticket rather than a retryable
            // pre-dispatch state or a duplicate copy of escrow as held material.
            return new Snapshot<>(plan, GraphRecipe.amounts(held), preparedExpected(), preparedInputs,
                    acceptedRuns.snapshot(), List.of(), List.of(), remainingDelivery,
                    State.NEEDS_ATTENTION, suspended, "DISPATCH_IN_DOUBT_SAVED_DURING_HANDOFF", obligations.snapshot(), recovery(), Map.copyOf(committedHistory), ExactAmounts.copy(deferredExternal),
                    pendingSteps(), needsStateReplan, backend, stateBindings, remainingConsent());
        }
        return new Snapshot<>(plan, owned.snapshot(), GraphRecipe.amounts(expected), uncertainInputs,
                acceptedRuns.snapshot(), List.of(), List.of(), remainingDelivery, state, suspended, reason,
                obligations.snapshot(), recovery(), Map.copyOf(committedHistory), ExactAmounts.copy(deferredExternal), pendingSteps(), needsStateReplan, backend, stateBindings, remainingConsent());
    }

    public record Snapshot<K>(GraphPlan<K> plan, Map<K, Long> owned, Map<K, Long> expected,
                              Map<K, Long> uncertainInputs, Map<String, BigInteger> acceptedRuns,
                              List<PlanCursor.Position> cursor, List<PlanStep.Batch> pipeline, long remainingDelivery, State state,
                              boolean suspended, String reason, OutputObligations.Snapshot<K> obligations,
                              RecoveryObligation<K> recovery, Map<String, BigInteger> committedHistory, Map<K, BigInteger> deferredExternal, PlanStep pendingSteps,
                              boolean needsStateReplan, Backend backend, List<String> stateBindings, Map<K, BigInteger> supplyConsent) {

        public Snapshot {
            stateBindings = List.copyOf(stateBindings);
            if (supplyConsent != null) supplyConsent = ExactAmounts.copy(supplyConsent);
        }

        public Snapshot(GraphPlan<K> plan, Map<K, Long> owned, Map<K, Long> expected,
                        Map<K, Long> uncertainInputs, Map<String, BigInteger> acceptedRuns,
                        List<PlanCursor.Position> cursor, List<PlanStep.Batch> pipeline, long remainingDelivery, State state,
                        boolean suspended, String reason, OutputObligations.Snapshot<K> obligations,
                        RecoveryObligation<K> recovery, Map<String, BigInteger> committedHistory, Map<K, BigInteger> deferredExternal,
                        PlanStep pendingSteps, boolean needsStateReplan, Backend backend, List<String> stateBindings) {
            this(plan, owned, expected, uncertainInputs, acceptedRuns, cursor, pipeline, remainingDelivery, state,
                    suspended, reason, obligations, recovery, committedHistory, deferredExternal, pendingSteps, needsStateReplan,
                    backend, stateBindings, null);
        }

        /** Previous JIT saves carry no proof of earlier selected bindings.
         * Only positive occurrences of the current word may be reused. */
        public Snapshot(GraphPlan<K> plan, Map<K, Long> owned, Map<K, Long> expected,
                        Map<K, Long> uncertainInputs, Map<String, BigInteger> acceptedRuns,
                        List<PlanCursor.Position> cursor, List<PlanStep.Batch> pipeline, long remainingDelivery, State state,
                        boolean suspended, String reason, OutputObligations.Snapshot<K> obligations,
                        RecoveryObligation<K> recovery, Map<String, BigInteger> committedHistory, Map<K, BigInteger> deferredExternal,
                        PlanStep pendingSteps, boolean needsStateReplan, Backend backend) {
            this(plan, owned, expected, uncertainInputs, acceptedRuns, cursor, pipeline, remainingDelivery, state,
                    suspended, reason, obligations, recovery, committedHistory, deferredExternal, pendingSteps, needsStateReplan,
                    backend, List.of());
        }

        /** Saves written before JIT-Graph always belong to the original scheduler. */
        public Snapshot(GraphPlan<K> plan, Map<K, Long> owned, Map<K, Long> expected,
                        Map<K, Long> uncertainInputs, Map<String, BigInteger> acceptedRuns,
                        List<PlanCursor.Position> cursor, List<PlanStep.Batch> pipeline, long remainingDelivery, State state,
                        boolean suspended, String reason, OutputObligations.Snapshot<K> obligations,
                        RecoveryObligation<K> recovery, Map<String, BigInteger> committedHistory, Map<K, BigInteger> deferredExternal,
                        PlanStep pendingSteps, boolean needsStateReplan) {
            this(plan, owned, expected, uncertainInputs, acceptedRuns, cursor, pipeline, remainingDelivery, state,
                    suspended, reason, obligations, recovery, committedHistory, deferredExternal, pendingSteps, needsStateReplan, Backend.GRAPH);
        }

        public Snapshot(GraphPlan<K> plan, Map<K, Long> owned, Map<K, Long> expected,
                        Map<K, Long> uncertainInputs, Map<String, BigInteger> acceptedRuns,
                        List<PlanCursor.Position> cursor, List<PlanStep.Batch> pipeline, long remainingDelivery, State state,
                        boolean suspended, String reason, OutputObligations.Snapshot<K> obligations,
                        RecoveryObligation<K> recovery, Map<String, BigInteger> committedHistory, Map<K, BigInteger> deferredExternal, PlanStep pendingSteps) {
            this(plan, owned, expected, uncertainInputs, acceptedRuns, cursor, pipeline, remainingDelivery, state,
                    suspended, reason, obligations, recovery, committedHistory, deferredExternal, pendingSteps, false);
        }

        public Snapshot(GraphPlan<K> plan, Map<K, Long> owned, Map<K, Long> expected,
                        Map<K, Long> uncertainInputs, Map<String, BigInteger> acceptedRuns,
                        List<PlanCursor.Position> cursor, List<PlanStep.Batch> pipeline, long remainingDelivery, State state,
                        boolean suspended, String reason, OutputObligations.Snapshot<K> obligations,
                        RecoveryObligation<K> recovery, Map<String, BigInteger> committedHistory, Map<K, BigInteger> deferredExternal) {
            this(plan, owned, expected, uncertainInputs, acceptedRuns, cursor, pipeline, remainingDelivery, state,
                    suspended, reason, obligations, recovery, committedHistory, deferredExternal, null);
        }

        public Snapshot(GraphPlan<K> plan, Map<K, Long> owned, Map<K, Long> expected,
                        Map<K, Long> uncertainInputs, Map<String, BigInteger> acceptedRuns,
                        List<PlanCursor.Position> cursor, List<PlanStep.Batch> pipeline, long remainingDelivery, State state,
                        boolean suspended, String reason, OutputObligations.Snapshot<K> obligations,
                        RecoveryObligation<K> recovery, Map<String, BigInteger> committedHistory) {
            this(plan, owned, expected, uncertainInputs, acceptedRuns, cursor, pipeline, remainingDelivery, state,
                    suspended, reason, obligations, recovery, committedHistory, Map.of());
        }
    }
}
