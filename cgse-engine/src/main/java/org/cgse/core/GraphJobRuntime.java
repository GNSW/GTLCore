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
import java.util.function.LongSupplier;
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

        /** Optional identity token for the single direct provider just probed.
         * Return the same opaque token for bindings sharing its slots, only on
         * a positive grant or explicit machine busy. Change tokens on rebind.
         * Null for energy, offline, ambiguous or unsupported providers.
         * This token stays on the owner thread and never grants capacity. */
        default Object providerPool() { return null; }

        /** Immutable mandatory return alternatives for this exact batch; no callback may sample randomness. */
        default List<OutputObligations.ReturnChoice<K>> returnChoices(GraphRecipe<K> recipe, long runs) { return List.of(); }

        /** Inputs are in escrow. Return a non-null outcome; rejection must mean no input-transfer side effects. */
        Outcome push(GraphRecipe<K> recipe, long runs, Map<K, Long> inputs);

        long deliver(K key, long amount);

        long refund(K key, long amount);
    }

    private GraphPlan<K> plan;
    private final ResourceLedger<K> owned;
    private final ToLongFunction<K> heldAmount = this::held;
    private final ToLongFunction<K> forecastAmount = this::forecast;
    private final Backend backend;
    private JitGraphScheduler<K> jit;
    private JitStateChain<K> stateChain;
    private boolean inJitTick;
    private DagScheduler<K> dag;
    private DependencyScheduler<K> pipeline;
    private final AdaptiveScheduling<K> adaptive = new AdaptiveScheduling<>();
    private final OutputObligations.ReturnObserver<K> returnObserver = new OutputObligations.ReturnObserver<>() {
        public void returned(long owner, K key, long amount) {
            if (adaptive.observing()) adaptive.returned(owner, key, amount);
        }

        public void completed(long owner, Object pool) {
            if (jit != null && preparedInputs == null && state == State.RUNNING && !suspended &&
                    !replanning && !needsStateReplan && intelligentScheduling()) jit.poolReturned(owner, pool);
        }
    };
    private final Map<K, Long> expected = new LinkedHashMap<>();
    private final Map<K, BigInteger> deferredExternal = new LinkedHashMap<>();
    private final OutputObligations<K> obligations;
    private final String recoveryOwner;
    private long recoveryStage;
    private final ExecutionCounts<String> acceptedRuns = new ExecutionCounts<>();
    private final Map<String, BigInteger> committedHistory = new LinkedHashMap<>();
    private boolean replanning;
    private boolean needsStateReplan;
    private long replanEpoch;
    private final ExecutionCounts<String> pendingRuns = new ExecutionCounts<>();
    private final ExecutionCounts<K> pendingOutputs = new ExecutionCounts<>();
    private final ExecutionCounts<K> pendingInputs = new ExecutionCounts<>();
    private final Deque<K> streamingOutputs = new ArrayDeque<>();
    private Set<K> changedKeys = new LinkedHashSet<>();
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
        PlanVerifier.verify(plan);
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
        initializePending();
    }

    public GraphJobRuntime(Snapshot<K> saved) {
        this.backend = java.util.Objects.requireNonNull(saved.backend());
        this.plan = saved.plan();
        PlanVerifier.verify(plan);
        this.owned = new ResourceLedger<>(saved.owned());
        expected.putAll(GraphRecipe.amounts(saved.expected()));
        obligations = new OutputObligations<>(saved.obligations());
        deferredExternal.putAll(ExactAmounts.copy(saved.deferredExternal()));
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
        Map<String, BigInteger> remainingCounts = new LinkedHashMap<>(plannedRuns);
        acceptedRuns.forEach((id, count) -> remainingCounts.compute(id, (key, amount) -> amount.subtract(count)));
        remainingCounts.values().removeIf(value -> value.signum() == 0);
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
        initializePending();
    }

    private void initializePending() {
        if (state == State.CANCELLING || finished()) return;
        var consumed = new ExecutionCounts<K>();
        var funding = jit != null && jit.hasWideRegions()
                ? new java.util.HashMap<K, JitWideAnalysis.Funding>() : null;
        plan.patternTimesExact().forEach((id, count) -> {
            BigInteger remaining = count.subtract(acceptedRuns.exact(id));
            if (remaining.signum() == 0) return;
            pendingRuns.put(id, remaining);
            var recipe = plan.recipes().get(id);
            recipe.executionOutputs().forEach((key, amount) -> pendingOutputs.add(key, remaining, amount));
            // Reserve gross turnover, including reusable catalysts, but charge
            // only per-run consumption when proving the output ceiling.
            recipe.inputs().forEach((key, amount) -> {
                pendingInputs.add(key, remaining, amount);
                consumed.add(key, remaining, amount - recipe.configurationInputs().getOrDefault(key, 0L));
            });
        });
        Set<K> supplies = new LinkedHashSet<>(pendingOutputs.keySet());
        supplies.addAll(deferredExternal.keySet());
        supplies.forEach(key -> {
            // Intermediate material is drained by its consumers. Only a possible
            // final surplus needs early settlement; do not stream a repeatedly
            // returned catalyst just because its gross turnover exceeds long.
            var made = pendingOutputs.exact(key);
            var held = BigInteger.valueOf(owned.get(key)).add(BigInteger.valueOf(expected.getOrDefault(key, 0L)));
            var upper = held.add(made);
            boolean streams = upper.subtract(consumed.exact(key))
                    .add(deferredExternal.getOrDefault(key, BigInteger.ZERO)).compareTo(ExactAmounts.LONG_MAX) > 0;
            if (streams) streamingOutputs.add(key);
            if (funding != null) {
                jit.includeOutputCeiling(upper);
                // The existing exact-count pass already visits each output.
                // Only bidirectional keys can constrain an unchanged-order wave.
                // Gross billing also covers configurations consumed per push.
                var used = pendingInputs.exact(key);
                if (used.signum() > 0) funding.put(key, streams ? new JitWideAnalysis.Funding(null, null) :
                        new JitWideAnalysis.Funding(held.subtract(used), upper));
            }
        });
        if (funding != null) jit.funding(java.util.Collections.unmodifiableMap(funding));
        if (jit != null) jit.seedWindows(pendingInputs::exact, pendingOutputs::exact, expected, owned::get);
        changedKeys.addAll(owned.snapshot().keySet());
        changedKeys.addAll(expected.keySet());
    }

    public Backend backend() { return backend; }

    private void retry(long tick) {
        if (jit != null) jit.retry(tick);
        else if (dag != null) dag.retry(tick);
        else pipeline.retry(tick);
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
        if (!enabled && jit != null) jit.disableShadow();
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
        return jit != null && !inJitTick && state == State.RUNNING && !suspended && !replanning &&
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
        if (jit != null && !inJitTick) jit.disableTemplates();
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
        if (preparedInputs != null || settlementEscrow != null || inJitTick) return 0;
        if (jit == null) return dispatch(adapter, tick, workBudget, clock);
        // A provider may synchronously deliver or save, but cannot start a second dispatch.
        inJitTick = true;
        try {
            return dispatch(adapter, tick, workBudget, clock);
        } finally {
            inJitTick = false;
        }
    }

    /**
     * Advance an uninterrupted span of positive-budget owner ticks in the event simulator.
     * The caller stops before any receipt, provider event, reload or policy change.
     * A real host must call tick normally, including after ticks lost to chunk unload.
     */
    long skipIdleTicks(long tick, long limitExclusive) {
        if (tick < 0 || limitExclusive <= tick || limitExclusive - tick <= 1 ||
                state != State.RUNNING || inJitTick || preparedInputs != null || settlementEscrow != null ||
                suspended || replanning || needsStateReplan || expected.isEmpty() && pendingRuns.isEmpty() ||
                !deferredExternal.isEmpty() || !streamingOutputs.isEmpty()) return 0;
        long limit = limitExclusive - tick - 1;
        long skipped = jit != null ? jit.skipIdleTicks(tick, limit) : dag != null ? dag.idleTicks(tick, limit) : 0;
        if (skipped > 0) {
            adaptive.advanceIdle(tick + skipped, skipped);
            checks += skipped; // one empty scheduler poll per owner tick
        }
        return skipped;
    }

    private int dispatch(Adapter<K> adapter, long tick, int workBudget, LongSupplier clock) {
        adaptive.tick(tick, state == State.RUNNING && !suspended && !replanning && !needsStateReplan);
        if (state == State.SETTLING || state == State.CANCELLING) {
            settle(adapter, workBudget);
            return 0;
        }
        if (state != State.RUNNING || suspended || replanning || needsStateReplan) return 0;
        replenishExternal();
        if (jit != null) jit.timing.tick(tick, intelligentScheduling());
        drainSurplus(adapter, workBudget);
        if (state != State.RUNNING) return 0;
        int pushed = 0;
        long deadline = clock.getAsLong() + 2_000_000L;
        int checkBudget = (int) Math.min(4096L, Math.max(0L, workBudget) +
                (jit == null ? PipelineScheduler.WINDOW : 64L));
        for (int work = 0; pushed < workBudget && work < checkBudget && state == State.RUNNING && !needsStateReplan; work++) {
            if (work > 0 && clock.getAsLong() - deadline >= 0) break;
            checks++;
            PlanStep.Batch step = jit != null ? jit.poll(tick, heldAmount, forecastAmount) :
                    dag == null ? pipeline.poll(tick, this::forecast, owned::get) : dag.poll(tick);
            if (step == null) {
                if (expected.isEmpty() && deferredExternal.isEmpty() && (jit != null ? jit.finished() : dag == null ? pipeline.finished() : dag.finished())) {
                    if (!seedsHeld()) {
                        state = State.NEEDS_ATTENTION;
                        reason = "RECOVERY_UNFUNDED";
                        changed();
                        break;
                    }
                    if (jit != null) jit.invalidateTemplate();
                    state = State.SETTLING;
                    changed();
                    settle(adapter, workBudget - pushed);
                }
                break;
            }
            GraphRecipe<K> recipe = plan.recipes().get(step.recipe());
            if (!obligations.capacityAvailable()) {
                reason = "WAIT_IN_FLIGHT_LIMIT";
                retry(tick + 5);
                break;
            }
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
            for (int i = 0; i < ports.outputs().size(); i++) {
                var output = ports.outputs().get(i);
                batch = Math.min(batch, output.maxRuns());
                long net = output.net();
                if (net > 0) {
                    // Only physical debits free room. External supply can wait.
                    long future = CheckedAmounts.add(owned.get(output.key()), inFlight(output.key()));
                    long debit = output.withdrawn();
                    if (future > debit) batch = Math.min(batch, (Long.MAX_VALUE - (future - debit)) / net);
                    if (batch == 0) fullOutput = output.key();
                }
            }
            if (batch == 0) {
                reason = "WAIT_INVENTORY_CAPACITY";
                if (jit != null) jit.capacityBlocked(fullOutput);
                else retry(tick + 5);
                continue;
            }
            if (jit != null) {
                if (batch < step.runs() && jit.gather(recipe, batch, forecastAmount)) {
                    reason = "WAIT_INPUT";
                    jit.retry(tick + 1);
                    continue;
                }
                batch = jit.limit(batch, forecastAmount);
                if (batch == 0) {
                    reason = "WAIT_JIT_PREFIX";
                    jit.retry(tick + 1);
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
            long requestedCapacity = batch;
            try {
                batch = Math.min(batch, Math.max(0, adapter.capacity(recipe, batch)));
            } catch (RuntimeException e) {
                state = State.NEEDS_ATTENTION;
                reason = "PREFLIGHT_FAILED: " + e.getClass().getSimpleName();
                changed();
                break;
            }
            if (selection != null && staleGrant(selection, grantVersion, tick)) break;
            Object providerPool = null;
            boolean probe = true;
            if (selection != null && intelligentScheduling()) {
                try {
                    providerPool = adapter.providerPool();
                    if (providerPool != null && batch == 0) probe = adapter.retryOnOutput();
                } catch (RuntimeException unavailable) {
                    providerPool = null;
                    probe = false;
                }
                if (staleGrant(selection, grantVersion, tick)) break;
                if (providerPool != null) selection.providerQueue(ports);
            }
            if (batch == 0) {
                reason = "WAIT_PROVIDER_OR_ENERGY";
                adaptive.blocked(recipe.id());
                long due = tick + PROVIDER_RETRY_TICKS;
                if (selection == null) retry(due);
                else if (!probe) selection.providerBlocked(due, 0);
                else if (providerPool != null) selection.retryPool(due, providerPool, requestedCapacity);
                else {
                    long ticket = retryTicket(recipe, adapter);
                    if (staleGrant(selection, grantVersion, tick)) break;
                    selection.providerBlocked(due, ticket);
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
                if (selection != null && staleGrant(selection, grantVersion, tick)) break;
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
            } catch (RuntimeException e) {
                state = State.NEEDS_ATTENTION;
                reason = "RETURN_CONTRACT_FAILED: " + e.getClass().getSimpleName();
                changed();
                break;
            }
            if (selection != null && selection.limit(batch, forecastAmount) != batch) {
                reason = "WAIT_JIT_PREFIX";
                selection.retry(tick + 1);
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
                    changedKeys.add(key);
                    changed();
                    outstanding = left;
                }
                preparedOutputs.put(key, CheckedAmounts.add(outstanding, credit));
            }
            owned.takeDispatch(escrow);
            escrow.forEach((key, amount) -> changedKeys.add(key));
            for (int i = 0; i < ports.outputs().size(); i++) changedKeys.add(ports.outputs().get(i).key());
            // Host adapters may subscribe every alternative during push, before
            // publish observes this owner. Include even unused third/fourth keys
            // so a rejection or entirely synchronous return removes them too.
            for (int i = 0; i < returns.size(); i++) changedKeys.addAll(returns.get(i).allowed());
            preparedInputs = escrow;
            // Install an ambiguous owner before calling the provider: synchronous
            // receipts and synchronous saves must already have a real owner.
            Long owner = obligations.prepare(recipe, batch, outputs, returns);
            preparingOwner = owner;
            // Variable state returns trigger replanning; do not train an ordinary
            // cycle timer on a prediction whose actual material can differ.
            if (returns.isEmpty()) adaptive.begin(preparingOwner, recipe.id(), batch, outputs, batch < requestedCapacity);
            preparingReturned = false;
            Outcome outcome;
            try {
                outcome = adapter.push(recipe, batch, escrow);
            } catch (RuntimeException e) {
                outcome = Outcome.IN_DOUBT;
                reason = "DISPATCH_IN_DOUBT: " + e.getClass().getSimpleName();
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
                if (selection != null) selection.accepted(batch,
                        key -> CheckedAmounts.add(owned.get(key), synchronousReturns.getOrDefault(key, 0L)),
                        preparedOutputs::positive);
                else if (dag == null) pipeline.accepted(batch);
                else dag.accepted(batch);
                acceptedRuns.add(recipe.id(), batch);
                for (int i = 0; i < ports.inputs().size(); i++) {
                    var input = ports.inputs().get(i);
                    pendingInputs.take(input.key(), batch, input.amount());
                }
                pendingRuns.take(recipe.id(), batch, 1);
                if (lastBatch != null && batch == step.runs() && pendingRuns.capped(recipe.id()) == 0)
                    lastBatch.remove(recipe);
                outputs.forEach((key, amount) -> pendingOutputs.take(key, amount, 1));
                preparedOutputs.apply(expected);
                owned.restore(synchronousReturns);
                if (selection != null && returns.isEmpty()) selection.confirmed(outputs, expected, batch);
                if (selection != null && selection.waitingForSpace())
                    selection.freeSpace(escrow.keySet(), this::allOutputsFit, heldAmount);
                dispatches++;
                pushed++;
                reason = needsStateReplan ? "STATE_RETURN_CHANGED" : "";
            } else if (outcome == Outcome.IN_DOUBT) {
                adaptive.reject(preparingOwner);
                uncertainInputs = escrow; // evidence of a possible transfer, NOT held inventory
                preparedOutputs.apply(expected);
                owned.restore(synchronousReturns);
                state = State.NEEDS_ATTENTION;
                reason = "DISPATCH_IN_DOUBT";
            } else {
                obligations.reject(preparingOwner);
                adaptive.reject(preparingOwner);
                synchronousExpectedReturns.forEach((key, amount) -> expected.compute(key, (ignored, value) -> value.longValue() == amount ? null : value - amount));
                owned.restore(synchronousReturns);
                owned.restore(escrow);
                rejections++;
                reason = needsStateReplan ? "STATE_RETURN_CHANGED" : outcome.name();
                retry(tick + 5);
            }
            // Older flights may complete during an unrelated push, including
            // a rejected one. Close their timing interval after committing
            // (or restoring) the ledger, without promoting speculative retries.
            if (selection != null && !synchronousExpectedReturns.isEmpty()) {
                for (var key : synchronousExpectedReturns.keySet())
                    if (!expected.containsKey(key)) selection.timing.drained(key);
            }
            preparedOutputs.clear();
            preparedInputs = null;
            synchronousReturns.clear();
            synchronousExpectedReturns.clear();
            preparingOwner = 0;
            preparingReturned = false;
            changed();
            if (cancelRequested) cancel();
        }
        if (state == State.RUNNING && !replanning && !needsStateReplan) replenishExternal();
        return pushed;
    }

    // Called only after the adapter has accepted the debit and both ledgers
    // have been updated. Include every outstanding and deferred receipt.
    private boolean allOutputsFit(K key) {
        if (obligations.variableKey(key)) return false;
        return pendingOutputs.exact(key).add(deferredExternal.getOrDefault(key, BigInteger.ZERO))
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

    private long retryTicket(GraphRecipe<K> recipe, Adapter<K> adapter) {
        if (!intelligentScheduling() || recipe.executionOutputs().isEmpty()) return 0;
        long ticket;
        if (recipe.executionOutputs().size() > 1) {
            ticket = obligations.multiOutputProbeTicket(recipe, plan.executionGraph());
        } else {
            K key = recipe.dispatch().outputs().get(0).key();
            ticket = obligations.outputProbeTicket(key, recipe.id(), Long.MAX_VALUE, plan.executionGraph().singleSource(key));
            if (ticket == 0) {
                K sibling = jit.peerReturn(recipe);
                if (sibling != null) ticket = obligations.outputProbeTicket(sibling, null, Long.MAX_VALUE, true);
            }
        }
        if (ticket == 0) return 0;
        try {
            return adapter.retryOnOutput() ? ticket : 0;
        } catch (RuntimeException unavailable) {
            // A missing optional hint leaves the normal timer in force.
            return 0;
        }
    }

    private boolean staleGrant(JitGraphScheduler<K> selection, long epoch, long tick) {
        if (selection == jit && version == epoch && state == State.RUNNING && !replanning &&
                !suspended && !needsStateReplan) return false;
        if (selection == jit) selection.retry(tick + 1);
        return true;
    }

    // Absolute overrides in first-change order. A callback can change
    // an unrelated binding while this provider is handing off a batch.
    private static final class StagedOutputs<K> {
        private K first;
        private Long amount;
        private Map<K, Long> rest;

        void put(K key, long value) {
            if (first == null || first.equals(key)) {
                if (first == null) first = key;
                amount = value;
            } else {
                if (rest == null) rest = new LinkedHashMap<>();
                rest.put(key, value);
            }
        }

        Long get(K key) {
            if (first != null && first.equals(key)) return amount;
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
            if (rest != null) rest.forEach((key, count) -> {
                if (count == 0) target.remove(key);
                else target.put(key, count);
            });
        }

        void clear() {
            first = null;
            amount = null;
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
            changedKeys.add(key);
            changed();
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
                intelligentScheduling() ? obligations.outputProbeTicket(key, null, accepted, plan.executionGraph().singleSource(key)) : 0;
        var receipt = obligations.receive(key, accepted, preparingOwner,
                adaptive.observing() || jit != null && jit.watchingPools() ? returnObserver : null);
        K predicted = receipt.predicted();
        long left = waiting(predicted) - accepted;
        if (preparedInputs != null) preparedOutputs.put(predicted, left);
        else if (left == 0) expected.remove(predicted);
        else expected.put(predicted, left);
        if (preparedInputs == null) {
            owned.add(key, accepted);
        } else {
            synchronousReturns.merge(key, accepted, CheckedAmounts::add);
            synchronousExpectedReturns.merge(predicted, accepted, CheckedAmounts::add);
            preparingReturned |= receipt.preparingAmount() > 0;
        }
        if (jit != null && preparedInputs == null) {
            if (left == 0) jit.timing.drained(predicted);
            if (ticket != 0 && !receipt.changed()) jit.providerReturned(ticket);
        }
        if (receipt.changed()) {
            needsStateReplan = true;
            reason = "STATE_RETURN_CHANGED";
        }
        changedKeys.add(key);
        changedKeys.add(predicted);
        resourceChanged(key);
        changed();
        return accepted;
    }

    /**
     * Named-book orders use their target as a completion marker. Retire only
     * that marker after all work and all other physical returns are settled;
     * never fabricate a book, waive missing inputs, or discard real byproducts.
     */
    public boolean completePlaceholder() {
        if (state != State.RUNNING || suspended || replanning || needsStateReplan || preparedInputs != null ||
                settlementEscrow != null || !pendingRuns.isEmpty() || !uncertainInputs.isEmpty() ||
                obligations.ambiguous() || obligations.hasChoices() || !obligations.external().isEmpty() || !deferredExternal.isEmpty() || !seedsHeld())
            return false;
        if (expected.keySet().stream().anyMatch(key -> !key.equals(plan.target()))) return false;
        expected.clear();
        obligations.clear();
        remainingDelivery = 0;
        state = State.SETTLING;
        reason = "PLACEHOLDER_COMPLETION";
        changedKeys.add(plan.target());
        changed();
        return true;
    }

    private void settle(Adapter<K> adapter, int budget) {
        if (budget <= 0) return;
        if (state == State.SETTLING && remainingDelivery > 0) {
            long available = owned.get(plan.target());
            if (available < remainingDelivery) {
                state = State.NEEDS_ATTENTION;
                reason = "UNFUNDED_DELIVERY";
                changed();
                return;
            }
            long delivered = transfer(adapter, plan.target(), remainingDelivery, true);
            if (delivered < 0) return;
            changedKeys.add(plan.target());
            remainingDelivery -= delivered;
            if (delivered > 0) changed();
            if (cancelRequested) {
                cancel();
                return;
            }
            if (remainingDelivery != 0) return;
        }
        if (refundQueue == null) refundQueue = new ArrayDeque<>(owned.snapshot().keySet());
        int attempts = Math.min(budget, refundQueue.size());
        for (int i = 0; i < attempts; i++) {
            K key = refundQueue.removeFirst();
            long amount = owned.get(key);
            if (amount == 0) continue;
            long refunded = transfer(adapter, key, amount, false);
            if (refunded < 0) return;
            if (owned.get(key) > 0) refundQueue.addLast(key);
            changedKeys.add(key);
            if (refunded > 0) changed();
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
        int visits = Math.min(limit, streamingOutputs.size());
        for (int i = 0; i < visits && transfers < limit && state == State.RUNNING; i++) {
            // A full destination must not starve other keys of their headroom.
            K key = streamingOutputs.removeFirst();
            streamingOutputs.addLast(key);
            BigInteger reserved = pendingInputs.exact(key)
                    .add(BigInteger.valueOf(plan.seeds().getOrDefault(key, 0L)));
            BigInteger spare = BigInteger.valueOf(owned.get(key)).subtract(reserved);
            if (spare.signum() <= 0) continue;
            long available = spare.longValueExact();
            if (key.equals(plan.target()) && remainingDelivery > 0) {
                long sent = transfer(adapter, key, Math.min(available, remainingDelivery), true);
                if (sent < 0) return;
                remainingDelivery -= sent;
                available -= sent;
                transfers++;
                if (sent > 0) changed();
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
                transfers++;
                if (sent > 0) changed();
                if (cancelRequested) {
                    cancel();
                    return;
                }
            }
            changedKeys.add(key);
            resourceChanged(key);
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
            owned.add(key, offered - accepted);
            return accepted;
        } catch (RuntimeException e) {
            // The requester/storage might already have accepted material before
            // throwing. The handoff is not a rollback-capable transaction.
            uncertainInputs = settlementEscrow;
            state = State.NEEDS_ATTENTION;
            reason = "SETTLEMENT_IN_DOUBT: " + e.getClass().getSimpleName();
            changed();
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
        changedKeys.addAll(expected.keySet());
        changedKeys.addAll(pendingOutputs.keySet());
        expected.clear();
        obligations.clear();
        pendingOutputs.clear();
        deferredExternal.clear();
        pendingRuns.clear();
        pendingInputs.clear();
        streamingOutputs.clear();
        state = State.CANCELLING;
        reason = "CANCELLED";
        changed();
    }

    public void suspend(boolean value) {
        if (suspended != value) {
            if (value && jit != null) jit.disableShadow();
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
        if (jit != null) jit.invalidateTemplate();
        replanning = true;
        reason = "REPLANNING";
        changed();
        return new ReplanCheckpoint<>(++replanEpoch, plan.target(), remainingDelivery, plan.seeds(), forecastInventory());
    }

    public Map<K, Long> forecastInventory() {
        if (obligations.hasChoices()) throw new IllegalStateException("Unresolved state returns have no exact forecast");
        Map<K, Long> forecast = new LinkedHashMap<>(owned.snapshot());
        expected.forEach((key, count) -> forecast.merge(key, count, CheckedAmounts::add));
        return GraphRecipe.amounts(forecast);
    }

    public boolean replanCurrent(long epoch) {
        return replanning && epoch == replanEpoch && state == State.RUNNING;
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
        if (!replanCurrent(epoch)) return false;
        if (!replacement.target().equals(plan.target()) || replacement.amount() != remainingDelivery)
            throw new IllegalArgumentException("Replan changed the order target");
        // The order's policy also covers startup materials inferred by planning,
        // even when no explicit recovery seed was needed in its original word.
        if (plan.preserveSeeds() && !replacement.preserveSeeds())
            throw new IllegalArgumentException("Replan dropped seed preservation");
        for (var seed : plan.seeds().entrySet())
            if (replacement.seeds().getOrDefault(seed.getKey(), 0L) < seed.getValue()) throw new IllegalArgumentException("Replan dropped recovery ownership");
        PlanVerifier.verifyRuntimeInventory(replacement);
        Map<K, Long> projected = new LinkedHashMap<>(forecastInventory());
        extraHeld.forEach((key, count) -> projected.merge(key, CheckedAmounts.nonNegative(count), CheckedAmounts::add));
        extraExternal.forEach((key, count) -> projected.merge(key, CheckedAmounts.nonNegative(count), CheckedAmounts::add));
        for (var required : replacement.initial().entrySet())
            if (projected.getOrDefault(required.getKey(), 0L) < required.getValue()) throw new IllegalArgumentException("Unfunded replacement suffix");
        // Surplus from the old prefix remains owned until an actual refund.
        // Verify the whole initial reservation before replacing the suffix.
        PlanVerifier.verifyRuntimeInventory(new GraphPlan<>(replacement.target(), replacement.amount(), replacement.preserveSeeds(), replacement.steps(),
                replacement.recipes(), projected, replacement.seeds(), Map.of(), GraphPlan.Result.FEASIBLE, 0, 0));
        Map<String, BigInteger> history = new LinkedHashMap<>(committedHistory);
        acceptedRuns.forEach((id, count) -> history.merge(id, count, BigInteger::add));
        var newDag = jit == null ? DagScheduler.create(replacement, Map.of()) : null;
        var newPipeline = jit == null && newDag == null ? new DependencyScheduler<>(replacement, replacement.steps(), adaptive) : null;
        var newJit = jit == null ? null : new JitGraphScheduler<>(replacement, replacement.steps(),
                replacement.patternTimesExact(), key -> projected.getOrDefault(key, 0L));
        owned.restore(extraHeld);
        obligations.addExternal(extraExternal);
        // These were unreceived requests for the old suffix, not held items or
        // accepted production. The replacement has just proved its own funding.
        deferredExternal.clear();
        extraExternal.forEach((key, count) -> expected.merge(key, count, CheckedAmounts::add));
        committedHistory.clear();
        committedHistory.putAll(history);
        acceptedRuns.clear();
        changedKeys.addAll(pendingOutputs.keySet());
        pendingRuns.clear();
        pendingOutputs.clear();
        pendingInputs.clear();
        streamingOutputs.clear();
        plan = replacement;
        lastBatch = null;
        dag = newDag;
        pipeline = newPipeline;
        jit = newJit;
        stateChain = null;
        adaptive.reset();
        initializePending();
        replanning = false;
        needsStateReplan = false;
        reason = "";
        changed();
        return true;
    }

    /**
     * Reuse only a proved single-binding chain, after all variable returns have
     * settled. The host checks the next live binding; ordinary dispatch still
     * requires a fresh grant and exact physical payment for every firing.
     */
    public boolean resumeStateChain(java.util.function.Predicate<GraphRecipe<K>> live) {
        if (jit == null || suspended || inJitTick || !stateReplanReady() || obligations.ambiguous() ||
                !deferredExternal.isEmpty() || !obligations.external().isEmpty() ||
                remainingDelivery != plan.amount() || !plan.seeds().isEmpty() ||
                !expected.isEmpty() && (expected.size() != 1 || !expected.containsKey(plan.target()))) return false;
        // No operation can consume the changed key after the last firing.
        // Keep actual ownership, including any undelivered fixed target.
        if (pendingRuns.isEmpty()) {
            if (forecast(plan.target()) < remainingDelivery) return false;
            needsStateReplan = false;
            reason = "";
            changed();
            return true;
        }
        if (stateChain == null) stateChain = JitStateChain.capture(plan);
        if (stateChain == null) return false;
        var replacement = stateChain.resume(plan, forecastInventory(), pendingOutputs.exact(plan.target()));
        // The immutable candidate includes the full forecast. Independently
        // replay every concrete batch before touching any live account.
        if (replacement == null || !PlanVerifier.fundedBatches(replacement)) return false;
        var steps = ((PlanStep.Sequence) replacement.steps()).children();
        long epoch = version;
        if (steps.isEmpty() || !live.test(plan.recipes().get(((PlanStep.Batch) steps.get(0)).recipe()))) return false;
        if (version != epoch || !stateReplanReady() || suspended) return false;
        var next = new JitGraphScheduler<>(replacement, replacement.steps(), replacement.patternTimesExact(), this::forecast);
        jit.invalidateTemplate();
        acceptedRuns.forEach((id, count) -> committedHistory.merge(id, count, BigInteger::add));
        acceptedRuns.clear();
        stateChain.reconcile(plan.target(), steps, pendingRuns, pendingInputs, pendingOutputs, changedKeys);
        plan = replacement;
        lastBatch = null;
        jit = next;
        next.seedWindows(pendingInputs::exact, pendingOutputs::exact, expected, owned::get);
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

    public record ReplanCheckpoint<K>(long epoch, K target, long remaining, Map<K, Long> recoverySeeds, Map<K, Long> forecast) {}

    public State state() {
        return state;
    }

    public String reason() {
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
        return pendingOutputs.capped(key);
    }

    public Set<K> pendingKeys() {
        return Set.copyOf(pendingOutputs.keySet());
    }

    public Set<K> drainChangedKeys() {
        int size = changedKeys.size();
        if (size == 0) return Set.of();
        if (size == 1) {
            K key = changedKeys.iterator().next();
            changedKeys.clear();
            return Set.of(key);
        }
        // Transfer the batch without copying or retaining its peak capacity.
        var keys = changedKeys;
        changedKeys = new LinkedHashSet<>();
        return java.util.Collections.unmodifiableSet(keys);
    }

    public boolean finished() {
        return state == State.COMPLETED || state == State.CANCELLED;
    }

    /** Explicit ownership transfer to AE's destruction/drop inventory after cancellation. */
    public Map<K, Long> detachCancelledInventory() {
        if (state != State.CANCELLING && state != State.CANCELLED) throw new IllegalStateException("Task still active");
        Map<K, Long> detached = owned.snapshot();
        detached.forEach(owned::remove);
        state = State.CANCELLED;
        changed();
        return detached;
    }

    public Map<String, Long> pendingRuns() {
        if (state == State.CANCELLING || finished()) return Map.of();
        return pendingRuns.longView();
    }

    private void changed() {
        version++;
    }

    public Snapshot<K> snapshot() {
        if (settlementEscrow != null) {
            return new Snapshot<>(plan, owned.snapshot(), GraphRecipe.amounts(expected), settlementEscrow,
                    acceptedRuns.snapshot(), List.of(), List.of(), remainingDelivery,
                    State.NEEDS_ATTENTION, suspended, "SETTLEMENT_IN_DOUBT_SAVED_DURING_HANDOFF", obligations.snapshot(), recovery(), Map.copyOf(committedHistory), ExactAmounts.copy(deferredExternal),
                    pendingSteps(), needsStateReplan, backend);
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
                    pendingSteps(), needsStateReplan, backend);
        }
        return new Snapshot<>(plan, owned.snapshot(), GraphRecipe.amounts(expected), uncertainInputs,
                acceptedRuns.snapshot(), List.of(), List.of(), remainingDelivery, state, suspended, reason,
                obligations.snapshot(), recovery(), Map.copyOf(committedHistory), ExactAmounts.copy(deferredExternal), pendingSteps(), needsStateReplan, backend);
    }

    public record Snapshot<K>(GraphPlan<K> plan, Map<K, Long> owned, Map<K, Long> expected,
                              Map<K, Long> uncertainInputs, Map<String, BigInteger> acceptedRuns,
                              List<PlanCursor.Position> cursor, List<PlanStep.Batch> pipeline, long remainingDelivery, State state,
                              boolean suspended, String reason, OutputObligations.Snapshot<K> obligations,
                              RecoveryObligation<K> recovery, Map<String, BigInteger> committedHistory, Map<K, BigInteger> deferredExternal, PlanStep pendingSteps,
                              boolean needsStateReplan, Backend backend) {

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
