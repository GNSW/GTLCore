// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * One order's solve, craft-less probes, retained feasible result and bounded
 * FULL/ACYCLIC primary solves. Catalog capture and host-specific plan assembly stay outside.
 */
public final class RequestPlanningWork<K> implements PlanningScheduler.Work<GraphPlan<K>> {

    /** Caller-owned, immutable handoff for one completed request, not a global cache. */
    public static final class ReuseCandidate<K> {
        private final GraphPlan<K> plan;
        private final ReuseScope<K> scope;

        private ReuseCandidate(GraphPlan<K> plan, ReuseScope<K> scope) {
            this.plan = plan;
            this.scope = scope;
        }
    }

    private record ReuseScope<K>(K target, long amount, boolean preserve, boolean craftLess, String strategy,
                                 CatalystPolicy catalysts, boolean forceCraft, boolean replanning,
                                 boolean fallbackEnabled, boolean boundedAlternatives, GraphMode firstMode,
                                 Set<K> external, Map<K, Long> requiredSeeds) {}

    public record FallbackReport<K>(K target, long amount, GraphPlan.Result trigger,
                                    GraphPlan.Result result, long nodes, long elapsedNanos) {}

    /** Legacy host API. Both graph modes now use the primary budget configuration. */
    @Deprecated
    public record FallbackLimits(long milliseconds, long maxWork, long maxBytes) {
        // Retain the old public constant for binary/source compatibility only.
        // These values do not configure either of the two primary solves.
        public static final FallbackLimits DEFAULT = new FallbackLimits(0, 131_072, 16L << 20);

        public FallbackLimits {
            if (milliseconds < 0 || milliseconds > Long.MAX_VALUE / 1_000_000L || maxWork <= 0 || maxBytes <= 0)
                throw new IllegalArgumentException("Invalid fallback limits");
        }
    }

    /** Both solve accounts remain explicit; legacy field names preserve the host API. */
    public record CostReport(PlanningBudget.Metrics primary, PlanningCostTrace.Snapshot primaryPipeline,
                             PlanningBudget.Metrics fallback, PlanningCostTrace.Snapshot fallbackPipeline) {
        public long totalSearchWork() { return primary.searchWork() + (fallback == null ? 0 : fallback.searchWork()); }
        public long totalCompilationWork() { return primary.compilationWork() + (fallback == null ? 0 : fallback.compilationWork()); }
    }

    /** A refill witness alone never establishes that all funded routes were impossible.
     * A stopped optimization can coexist with a completed proof or an accepted preview. */
    public record AttemptReport(GraphMode mode, GraphPlan.Result result, boolean fullInfeasibilityProven,
                                GraphPlan.Result refill, PlanningBudget.Limit stoppedBy,
                                PlanningBudget.Limit lastObservedLimit, long elapsedNanos,
                                long cachePreparationWork, long peakReservedBytes) {}

    /** Null fields are attempts which have not ended, or were never started. */
    public record Attempts(AttemptReport primary, AttemptReport fallback) {
        public long totalElapsedNanos() {
            long a = primary == null ? 0 : primary.elapsedNanos();
            long b = fallback == null ? 0 : fallback.elapsedNanos();
            return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
        }
    }

    private final GraphCompiler<K> compiler;
    private final K target;
    private final PlanChannel<K> outcomes;

    /** Read the last admitted evidence without driving or finishing the search. */
    public PlanningSnapshot<K> latest() { return outcomes.latest(); }

    /** Observe this channel without retaining the mutable search or its resources. */
    public PlanningSnapshot.Source<K> updates() { return outcomes; }

    private final long amount;
    private final boolean craftLess;
    private final String strategy;
    private final PlanningBudget budget;
    private final GraphJobRuntime.ReplanCheckpoint<K> checkpoint;
    private final boolean preserve;
    private final boolean fallbackEnabled;
    private final boolean boundedAlternatives;
    private final BooleanSupplier cancelled;
    private final Consumer<FallbackReport<K>> fallbackReporter;
    private final Set<K> emitable;
    private Map<K, Long> available;
    private final CatalystPolicy catalysts;
    private boolean directEmission;
    private boolean unavailableTarget;
    private final java.math.BigInteger capturedTargetStock;
    private final Map<K, Long> recoverySeeds;
    private ReuseScope<K> requestScope;
    private CapturedCatalog<K> capturedCatalog;
    private PlanningScheduler.Work<GraphPlan<K>> current;
    private boolean originalInventoryProof;
    private GraphPlan<K> selected;
    private boolean currentIncomplete, selectedIncomplete;
    private GraphPlan<K> reuseCandidate;
    private ReuseScope<K> candidateScope;
    private boolean reuseAttempted, preparedSuffix, localRebind;
    private ReplanProposal<K> suffix;
    private final boolean productionOrder;
    private volatile boolean completed;
    private boolean partialSearch, tryEstimate, tryNeighbor;
    private boolean fallbackAttempted, fallbackMode;
    private PlanningScheduler.Work<GraphPlan<K>> fallbackWork;
    private BooleanSupplier fallbackStep;
    private PlanningBudget fallbackBudget;
    private GraphMode firstMode = GraphMode.FULL;
    private AttemptReport firstReport, secondReport;
    private PlanningBudget.Limit firstLimit, secondLimit;
    private GraphPlan.Result secondResult;
    private GraphPlan.Result fallbackTrigger;
    // An active ACYCLIC attempt can still supply a witness. Otherwise the
    // original failure outlives the child, including after close().
    private RuntimeException primaryFailure;
    private boolean advancing, started, closed, expandAllocations;

    /** Also explore mixed lots across sources within the selected domain.
     * Continues under the ordinary request budget. Neither a completed
     * attempt nor a proof on one word establishes frontier completeness. */
    public RequestPlanningWork<K> exploreRefillAllocations() {
        requireConfigurable();
        expandAllocations = true;
        return this;
    }

    private void requireConfigurable() {
        if (started || closed || primaryFailure != null) throw new IllegalStateException("Planning already started");
    }

    private void enter() {
        started = true;
        checkRequestCancellation();
        // Terminal failure replay, like result(), survives retirement.
        if (primaryFailure != null && fallbackWork == null) throw primaryFailure;
        if (closed) throw new IllegalStateException("Closed planning request");
    }
    private long low, high, middle, estimatedAmount;

    public RequestPlanningWork(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                               Set<K> emitable, GraphJobRuntime.ReplanCheckpoint<K> checkpoint,
                               boolean preserve, boolean craftLess, String strategy, CatalystPolicy catalysts,
                               boolean fallbackEnabled, boolean boundedAlternatives, PlanningBudget budget,
                               BooleanSupplier cancelled, Consumer<FallbackReport<K>> fallbackReporter) {
        this(compiler, null, target, amount, stock, emitable, checkpoint, preserve, craftLess, strategy, catalysts,
                fallbackEnabled, boundedAlternatives, budget, cancelled, fallbackReporter);
    }

    /** A symbolic request can start without a Cartesian compiler or a temporary target-stock policy. */
    public RequestPlanningWork(GraphCompiler<K> compiler, CapturedCatalog<K> catalog, K target, long amount, Map<K, Long> stock,
                               Set<K> emitable, GraphJobRuntime.ReplanCheckpoint<K> checkpoint,
                               boolean preserve, boolean craftLess, String strategy, CatalystPolicy catalysts,
                               boolean fallbackEnabled, boolean boundedAlternatives, PlanningBudget budget,
                               BooleanSupplier cancelled, Consumer<FallbackReport<K>> fallbackReporter) {
        if (compiler == null && catalog == null) throw new IllegalArgumentException("Missing recipe catalog");
        this.compiler = compiler;
        this.capturedCatalog = catalog;
        if (catalog == null) firstMode = compiler.mode();
        this.target = target;
        this.amount = amount;
        this.outcomes = new PlanChannel<>(amount);
        productionOrder = checkpoint != null && checkpoint.previous() != null && checkpoint.previous().producingTarget();
        if (productionOrder && emitable.contains(target)) {
            emitable = new java.util.LinkedHashSet<>(emitable);
            emitable.remove(target);
        }
        this.emitable = PlanningInventory.externalSnapshot(emitable, target);
        this.checkpoint = checkpoint;
        this.preserve = preserve;
        this.craftLess = craftLess;
        this.strategy = strategy;
        this.catalysts = catalysts;
        this.fallbackEnabled = fallbackEnabled;
        this.boundedAlternatives = boundedAlternatives;
        currentIncomplete = selectedIncomplete = boundedAlternatives || firstMode == GraphMode.ACYCLIC;
        this.budget = budget;
        this.cancelled = cancelled;
        this.fallbackReporter = fallbackReporter;
        boolean produced = catalog != null ? catalog.hasPotentialProducer(target) : compiler.hasRegisteredProducer(target);
        directEmission = this.emitable.contains(target) && !produced;
        unavailableTarget = checkpoint == null && !this.emitable.contains(target) && !produced;
        // Reattaching a catalog can change whether the target is emitted
        // directly. Preserve it from the very same capture as all inputs.
        var network = checkpoint == null ? PlanningInventory.snapshot(stock) : stock;
        capturedTargetStock = checkpoint == null ? PlanningInventory.exactAmount(network, target) : java.math.BigInteger.ZERO;
        // An already dispatched target can satisfy the outstanding delivery.
        // The network's own target must not replace the customer's order.
        available = checkpoint != null && checkpoint.inventory() != null
                ? checkpoint.inventory().availability(network, productionOrder ? target : null)
                : PlanningInventory.availability(network, checkpoint == null ? Map.of() : checkpoint.forecast(),
                directEmission && checkpoint == null ? target : null);
        recoverySeeds = PlanningInventory.snapshot(checkpoint == null ? Map.of() : checkpoint.recoverySeeds());
        updateReuseScope();
    }

    private void updateReuseScope() {
        outcomes.capture(capturedCatalog != null ? null : CapturedProof.Subject.fixed(compiler,
                new CapturedBounds.Order<>(target, amount, available, emitable, recoverySeeds, checkpoint == null && !directEmission),
                preserve, firstMode, !boundedAlternatives));
        requestScope = new ReuseScope<>(target, amount, preserve, craftLess, strategy, catalysts,
                checkpoint == null && !directEmission, checkpoint != null, fallbackEnabled, boundedAlternatives, firstMode,
                this.emitable, recoverySeeds);
        // A later catalog can change direct emission into a forced order.
        if (candidateScope != null && !candidateScope.equals(requestScope)) {
            reuseCandidate = null;
            candidateScope = null;
            budget.note("plan_reuse", "declined; reason=request_configuration");
        }
    }

    /** Compatibility with existing adapters. Separate fallback caps no longer apply. */
    @Deprecated
    public RequestPlanningWork<K> fallbackLimits(FallbackLimits limits) {
        requireConfigurable();
        java.util.Objects.requireNonNull(limits);
        return this;
    }

    /**
     * Retain the whole captured candidate domain, not only the compiler's first
     * concrete window. Configure before submitting this request. The compiler
     * is not substituted for the captured catalog during the ACYCLIC attempt.
     */
    public RequestPlanningWork<K> capturedCatalog(CapturedCatalog<K> catalog) {
        requireConfigurable();
        capturedCatalog = java.util.Objects.requireNonNull(catalog);
        boolean produced = catalog.hasPotentialProducer(target);
        boolean emittedBefore = directEmission;
        directEmission = emitable.contains(target) && !produced;
        unavailableTarget = checkpoint == null && !emitable.contains(target) && !produced;
        if (checkpoint == null && emittedBefore != directEmission) {
            var updated = new java.util.LinkedHashMap<>(PlanningInventory.exactAmounts(available));
            if (directEmission || capturedTargetStock.signum() <= 0) updated.remove(target);
            else updated.put(target, capturedTargetStock);
            available = PlanningInventory.exactSnapshot(updated);
        }
        updateReuseScope();
        return this;
    }

    /** Immutable captured availability used for extraction accounting after planning. */
    public Map<K, Long> availability() {
        return available;
    }

    /** An explicit witness for this refresh; every current obligation is revalidated. */
    public RequestPlanningWork<K> reuseCandidate(GraphPlan<K> previous) {
        requireConfigurable();
        candidateScope = null;
        reuseCandidate = previous;
        return this;
    }

    /** Use a prior request only when all captured request policies still match. */
    public RequestPlanningWork<K> reuseCandidate(ReuseCandidate<K> previous) {
        requireConfigurable();
        reuseCandidate = previous != null && previous.scope.equals(reuseScope()) ? previous.plan : null;
        candidateScope = reuseCandidate == null ? null : requestScope;
        if (previous != null && reuseCandidate == null) budget.note("plan_reuse", "declined; reason=request_configuration");
        return this;
    }

    /** No handle is exported for failed, incomplete or reduced-amount requests. */
    public ReuseCandidate<K> reuseCandidate() {
        return completed && selected != null && selected.feasible() && selected.amount() == amount ?
                new ReuseCandidate<>(selected, reuseScope()) : null;
    }

    /**
     * Optional retry after the caller observed new stock from the same sources.
     * Only the new request can fund and verify this proposal. The old preview
     * and its receipts remain attached to their original inventory.
     */
    public ReuseCandidate<K> retryCandidate(Map<K, Long> freshStock) {
        if (!completed || firstMode != GraphMode.FULL || fallbackAttempted || partialSearch ||
                selected == null || selected.feasible() || selected.amount() != amount ||
                !verifiedRefill(selected, selectedIncomplete) || selected.missingExact().isEmpty()) return null;
        // This prefilter runs outside search. Bound the number of lookups and
        // never scan the network or credit a prior checkpoint's forecast.
        if (selected.initialExact().size() > 1024) return null;
        for (var input : selected.initialExact().entrySet()) {
            K key = input.getKey();
            if (!emitable.contains(key) && input.getValue().compareTo(PlanningInventory.exactAmount(freshStock, key)) > 0)
                return null;
        }
        return new ReuseCandidate<>(selected.fundedForVerification(), reuseScope());
    }

    private ReuseScope<K> reuseScope() {
        return requestScope;
    }

    /** Select the initial domain before submitting. Explicit ACYCLIC never starts another attempt. */
    public RequestPlanningWork<K> graphMode(GraphMode mode) {
        requireConfigurable();
        if (mode == GraphMode.FULL && capturedCatalog == null && compiler.mode() != mode)
            throw new IllegalArgumentException("A restricted compiler cannot recover the FULL search model");
        firstMode = java.util.Objects.requireNonNull(mode);
        currentIncomplete = selectedIncomplete = boundedAlternatives || mode == GraphMode.ACYCLIC;
        if (mode == GraphMode.ACYCLIC) reuseCandidate = null;
        updateReuseScope();
        return this;
    }

    public GraphMode graphMode() { return firstMode; }

    public Attempts attempts() { return new Attempts(firstReport, secondReport); }

    // A child may return a terminal limit as data instead of throwing it.
    // Do not promote a transient, recovered lastObservedLimit to an attempt stop.
    private static PlanningBudget.Limit stoppedBy(PlanningBudget.Limit owner, GraphPlan.Result outcome) {
        if (owner != null || outcome == null) return owner;
        return switch (outcome) {
            case TIMEOUT, SEARCH_LIMIT, MEMORY_LIMIT, GRAPH_LIMIT, QUEUE_LIMIT ->
                    PlanningBudget.Limit.valueOf(outcome.name());
            default -> null;
        };
    }

    void reject(PlanningBudget.Exhausted refusal) {
        if (!completed && primaryFailure == null) primaryFailure = refusal;
    }

    private void recordFirst(GraphPlan.Result outcome) {
        if (firstReport != null) return;
        boolean proof = firstMode == GraphMode.FULL && (latest().originalInfeasible() || originalInventoryProof ||
                !selectedIncomplete && !partialSearch && outcome == GraphPlan.Result.INFEASIBLE);
        if (proof) outcomes.proveOriginal();
        var refill = selected != null && verifiedRefill(selected, selectedIncomplete) ? selected.result() : null;
        firstReport = new AttemptReport(firstMode, outcome, proof, refill, stoppedBy(firstLimit, outcome),
                budget.lastObservedLimit(), PlanRetention.reportedElapsed(budget, budget),
                budget.cachePreparationWork(), budget.peakBytes());
    }

    private void checkRequestCancellation() {
        if (fallbackBudget != null && fallbackBudget.explicitlyCancelled() ||
                budget.requestCancelled(cancelled))
            throw new java.util.concurrent.CancellationException("Graph planning cancelled");
    }

    public boolean fallbackMode() {
        return fallbackMode;
    }

    /** Fallback fields are null until an attempted fallback finishes (including a budget exit). */
    public CostReport costs() {
        // The owner may review sources on the winning account after search ends.
        var reviewed = secondReport == null ? null : fallbackBudget;
        return new CostReport(budget.metrics(), budget.pipelineMetrics(),
                reviewed == null ? null : reviewed.metrics(), reviewed == null ? null : reviewed.pipelineMetrics());
    }

    @Override
    public boolean advance(PlanningScheduler.Slice slice) {
        if (completed) return true;
        enter();
        if (fallbackWork != null) return advanceFallback(slice);
        advancing = true;
        try {
            return advancePrimary(slice);
        } catch (RuntimeException failure) {
            var limit = PlanRetention.exhaustion(failure);
            if (limit == null) return interruptedProbe(failure, budget);
            limited(limit);
            return completed;
        } finally {
            advancing = false;
        }
    }

    private boolean advancePrimary(PlanningScheduler.Slice slice) {
        if (!preparedSuffix) {
            if (checkpoint != null && checkpoint.previous() != null && reuseCandidate == null && firstMode == GraphMode.FULL) {
                if (suffix == null) suffix = new ReplanProposal<>(checkpoint, capturedCatalog == null ? compiler : null,
                        available, emitable, catalysts, budget);
                do {
                    if (suffix.step()) {
                        reuseCandidate = suffix.result();
                        localRebind = reuseCandidate != null;
                        suffix.close();
                        suffix = null;
                        break;
                    }
                } while (slice != null && slice.nextUncharged());
                if (suffix != null) return false;
            }
            preparedSuffix = true;
        }
        if (current == null) current = calculation(amount);
        if (!current.advance(slice)) return false;
        GraphPlan<K> candidate = scopedPreview(current.result(), currentIncomplete);
        recordOrdinaryProof();
        if (consumeProbe(candidate, currentIncomplete, budget)) return finish();
        var previous = current;
        current = null;
        previous.close();
        current = calculation(middle);
        return false;
    }

    private void recordOrdinaryProof() {
        if (!partialSearch && current instanceof GraphPlanningWork<?> work)
            recordAcyclicStop(budget, work.domainStop());
        if (!partialSearch && firstMode == GraphMode.FULL && current instanceof CatalystPlanningWork<?> work) {
            if (!currentIncomplete) originalInventoryProof |= work.originalProofComplete();
            if (firstLimit == null) firstLimit = work.requestStop();
        }
    }

    /** Shared quantity probes stay within their mode and keep its cumulative allowance. */
    private boolean consumeProbe(GraphPlan<K> candidate, boolean incomplete, PlanningBudget account) {
        if (!partialSearch) {
            selected = candidate;
            selectedIncomplete = incomplete;
            if (selected.feasible() || unavailableTarget || !craftLess || selected.missingExact().isEmpty() || account.workRejected()) return true;
            partialSearch = true;
            low = 1;
            high = amount - 1;
            estimatedAmount = estimateAmount(candidate);
            tryEstimate = estimatedAmount > 1;
            middle = 1;
        } else {
            if (candidate.feasible()) {
                selected = candidate;
                selectedIncomplete = incomplete;
                low = middle + 1;
            } else if (candidate.missingExact().isEmpty() || candidate.conditionalPreview()) {
                account.note("craft_less", "undecided_probe=" + middle + "; retained_amount=" + selected.amount());
                markReduced(account);
                return true;
            } else high = middle - 1;
            if (tryEstimate && estimatedAmount >= low && estimatedAmount <= high) {
                middle = estimatedAmount;
                tryNeighbor = true;
            } else if (tryNeighbor && candidate.feasible()) {
                middle = low;
                tryNeighbor = false;
            } else {
                middle = low + (high - low) / 2;
                tryNeighbor = false;
            }
            tryEstimate = false;
        }
        if (low <= high && !account.workRejected()) return false;
        // A probe proves that its quantity can be made. Exhausting the
        // binary search interval does not certify a globally maximal order
        // across alternatives, integer batches and startup requirements.
        markReduced(account);
        return true;
    }

    private PlanningScheduler.Work<GraphPlan<K>> calculation(long count) {
        budget.note("request", "target=" + target + "; amount=" + count + "; strategy=" + strategy + "; preserve_seeds=" + preserve);
        currentIncomplete = boundedAlternatives || firstMode == GraphMode.ACYCLIC;
        if (firstMode == GraphMode.ACYCLIC) return acyclicCalculation(count, budget);
        CatalystPolicy policy = craftLess ? CatalystPolicy.MINIMAL : catalysts;
        if (capturedCatalog != null) {
            var captured = capturedCatalog.begin(target, count, available, emitable, recoverySeeds,
                    preserve, checkpoint == null && !directEmission, budget).catalysts(policy).conditionalPreviews(true);
            if (expandAllocations) captured.exploreRefillAllocations();
            if (!reuseAttempted) {
                reuseAttempted = true;
                captured.reuseCandidate(reuseCandidate, localRebind);
                reuseCandidate = null;
            }
            // This owner decides the completeness of the captured domain.
            captured.forward(outcomes, PlanChannel.Scope.EXACT);
            return new PlanningScheduler.Work<>() {
                @Override public boolean advance(PlanningScheduler.Slice slice) { return captured.advance(slice); }
                @Override public GraphPlan<K> result() { return consume(captured.result()); }
                @Override public GraphPlan<K> limited(PlanningBudget.Exhausted limit) { return consume(captured.limited(limit)); }
                @Override public CompletableFuture<?> waitingFor() { return captured.waitingFor(); }
                @Override public void close() { captured.close(); }
                private GraphPlan<K> consume(CapturedCatalog.Result<K> result) {
                    // The capture owner already restricted any local positive claim.
                    // Missing physical bindings do not invalidate independent
                    // full-catalog evidence for the delivered quantity.
                    currentIncomplete = !result.plan().feasible() && !result.coverage().complete()
                            && !captured.originalProofComplete();
                    if (count == amount) {
                        if (!currentIncomplete) originalInventoryProof |= captured.originalProofComplete();
                        if (firstLimit == null) firstLimit = captured.requestStop();
                    }
                    return result.plan();
                }
            };
        }
        // Feasibility probes share the order budget and must not each repeat
        // the optional catalyst acceleration search.
        var trials = new CatalystPlanningWork<K>(policy, budget,
                selectedPolicy -> {
                    var work = new GraphPlanningWork<>(compiler, target, count, available, emitable,
                            recoverySeeds, preserve,
                            checkpoint == null && !directEmission, budget).requestTrial(selectedPolicy);
                    if (expandAllocations) work.exploreRefillAllocations();
                    // A rejection consumes the proposal only, never an ordinary
                    // search attempt or the remainder of craft-less probes.
                    if (!reuseAttempted) {
                        reuseAttempted = true;
                        work.reuseCandidate(reuseCandidate);
                        reuseCandidate = null;
                    }
                    return work;
                });
        trials.forward(outcomes, boundedAlternatives ? PlanChannel.Scope.SUBSET : PlanChannel.Scope.EXACT);
        return trials;
    }

    private long estimateAmount(GraphPlan<K> full) {
        java.math.BigInteger guess = java.math.BigInteger.valueOf(amount);
        for (var entry : full.initialExact().entrySet()) {
            if (emitable.contains(entry.getKey()) || entry.getValue().signum() == 0) continue;
            java.math.BigInteger scaled = java.math.BigInteger.valueOf(amount)
                    .multiply(PlanningInventory.exactAmount(available, entry.getKey()))
                    .divide(entry.getValue());
            guess = guess.min(scaled);
        }
        // A probe hint, never an upper-bound proof: batches, alternative
        // sources and startup costs need not scale with order quantity.
        return guess.max(java.math.BigInteger.ONE).longValueExact();
    }

    private void markReduced(PlanningBudget account) {
        if (!selected.feasible() || selected.amount() == amount) return;
        // We have not proved this quantity maximal. The seed certificate for
        // the returned quantity is independent of the quantity bound.
        selected = selected.reportedInDomain(GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, account.nodes(), selected.planningNanos());
    }

    private boolean interruptedProbe(RuntimeException failure, PlanningBudget account) {
        if (completed || primaryFailure == failure || PlanRetention.inFlight(waitingFor())) throw failure;
        recover(failure, account);
        if (partialSearch) markReduced(account);
        return account == fallbackBudget ? acceptFallback(selected) : finish();
    }

    private GraphPlan<K> recover(RuntimeException failure, PlanningBudget account) {
        PlanRetention.checkSignal(failure);
        checkRequestCancellation();
        var paid = outcomes.retain(selected);
        if (!PlanRetention.usable(paid)) {
            if (latest().originalInfeasible()) throw provedFailure();
            throw failure;
        }
        PlanRetention.secondaryFailure(account, "result_transfer", failure);
        return selected = paid;
    }

    private RuntimeException provedFailure() {
        recordFirst(GraphPlan.Result.INFEASIBLE);
        return primaryFailure = limitOrUnknown(GraphPlan.Result.INFEASIBLE);
    }

    private RuntimeException limitOrUnknown(GraphPlan.Result reason) {
        return switch (reason) {
            case TIMEOUT, SEARCH_LIMIT, MEMORY_LIMIT, GRAPH_LIMIT, QUEUE_LIMIT -> new PlanningBudget.Exhausted(PlanningBudget.Limit.valueOf(reason.name()), budget.failureDetail());
            default -> new PlanningFailure(reason, budget.failureDetail());
        };
    }

    private GraphPlan.Result failureReason() {
        GraphPlan.Result reason = selected.result();
        if (selectedIncomplete && switch (reason) {
            case INFEASIBLE, MISSING_INPUT, MISSING_SEED, UNKNOWN -> true;
            default -> false;
        }) {
            budget.failureDetail("input_alternatives_bounded; captured_result=" + reason +
                    "; omitted alternatives have not been disproved");
            return GraphPlan.Result.INCOMPLETE_MODEL;
        }
        return reason;
    }

    private boolean finish() {
        checkRequestCancellation();
        selected = outcomes.retain(scopedPreview(selected, selectedIncomplete));
        if (latest().originalInfeasible() && !PlanRetention.usable(selected)) throw provedFailure();
        if (!selected.feasible() && !selected.conditionalPreview() && (selected.missingExact().isEmpty() || selectedIncomplete && !fallbackMode)) {
            // Coverage applies before every negative exit, including a completed
            // child proof without a refill preview. Exhausted search and omitted
            // alternatives are separate reasons, not interchangeable budgets.
            GraphPlan.Result reason = failureReason();
            recordFirst(reason);
            if (!fallback(reason)) {
                primaryFailure = limitOrUnknown(reason);
                throw primaryFailure;
            }
            if (fallbackWork != null) return false;
        }
        if (selected.feasible() && selectedIncomplete) {
            // A restricted positive witness is valid, but its seed/material
            // optimality cannot cover routes absent from the captured model.
                selected = selected.restrictedArchive();
        }
        selected = outcomes.settle(selected);
        if ((fallbackBudget == null ? firstLimit : secondLimit) == null) {
            try {
                selected.prepareExecutionGraph(activeBudget());
            } catch (RuntimeException fault) {
                // The JIT index is a rebuildable cache over an accepted word.
                PlanRetention.secondaryFailure(budget, "execution_index", fault);
            }
        }
        recordFirst(selected.result());
        if (fallbackWork != null) releaseFallbackWork();
        // Reporting and closing an attempt may themselves observe cancellation.
        // Historical evidence stays readable but is not permission to submit.
        checkRequestCancellation();
        completed = true;
        return true;
    }

    /** The same primary algorithms receive a fresh, globally acyclic recipe domain. */
    private boolean fallback(GraphPlan.Result reason) {
        checkRequestCancellation();
        if (firstMode != GraphMode.FULL || !fallbackEnabled || fallbackAttempted) return false;
        if (!switch (reason) {
            case UNKNOWN, INCOMPLETE_MODEL, TIMEOUT, SEARCH_LIMIT, MEMORY_LIMIT, GRAPH_LIMIT -> true;
            default -> false;
        }) return false;
        fallbackAttempted = true;
        // Stop siblings, release the old frontier, and restart only the model.
        // No spent work, timeout or internal cancellation is inherited.
        budget.stopAttempt();
        if (current != null) {
            current.close();
            current = null;
        }
        fallbackTrigger = reason;
        if (primaryFailure == null) primaryFailure = limitOrUnknown(reason);
        checkRequestCancellation();
        fallbackBudget = budget.reviewAttempt(cancelled);
        fallbackWork = acyclicCalculation(amount, fallbackBudget);
        budget.note("fallback", "mode=ACYCLIC; same_primary_limits; trigger=" + reason);
        // Public limited() remains synchronous for callers outside the
        // scheduler. Scheduled requests resume the identical state in advance.
        if (!advancing) while (!advanceFallback(null)) {}
        return true;
    }

    private void recordAcyclicStop(PlanningBudget account, PlanningBudget.Limit stop) {
        if (account == fallbackBudget) {
            if (secondLimit == null) secondLimit = stop;
        } else if (firstLimit == null) firstLimit = stop;
    }

    private PlanningScheduler.Work<GraphPlan<K>> acyclicCalculation(long count, PlanningBudget account) {
        if (capturedCatalog != null) {
            var work = capturedCatalog.begin(target, count, available, emitable, recoverySeeds,
                    preserve, checkpoint == null && !directEmission, account)
                    .graphMode(GraphMode.ACYCLIC).catalysts(CatalystPolicy.MINIMAL).conditionalPreviews(true);
            if (expandAllocations) work.exploreRefillAllocations();
            work.forward(outcomes, PlanChannel.Scope.SUBSET);
            if (account == fallbackBudget) fallbackStep = work::step;
            return new PlanningScheduler.Work<>() {
                public boolean advance(PlanningScheduler.Slice slice) { return work.advance(slice); }
                public GraphPlan<K> result() {
                    var plan = work.result().plan();
                    if (count == amount) recordAcyclicStop(account, work.requestStop());
                    return plan;
                }
                public GraphPlan<K> limited(PlanningBudget.Exhausted limit) { return work.limited(limit).plan(); }
                public CompletableFuture<?> waitingFor() { return work.waitingFor(); }
                public void close() { work.close(); }
            };
        }
        // The restricted domain has no cyclic catalysts to optimize. Keep
        // explicit final inventory requirements, without a seed-policy search.
        var work = new GraphPlanningWork<>(compiler, target, count, available, emitable, recoverySeeds,
                preserve, checkpoint == null && !directEmission, account, GraphMode.ACYCLIC);
        if (expandAllocations) work.exploreRefillAllocations();
        work.forward(outcomes, PlanChannel.Scope.SUBSET);
        if (account == fallbackBudget) fallbackStep = work::step;
        return work;
    }

    private boolean advanceFallback(PlanningScheduler.Slice slice) {
        try {
            GraphPlan<K> candidate;
            try (var timing = slice == null ? fallbackBudget.work(fallbackBudget.phase()) : null;
                 var costs = fallbackBudget.trace(PlanningCostTrace.Origin.FALLBACK, PlanningCostTrace.Stage.SEARCH)) {
                // The queue/admission owner stays the same, but both local
                // slicing and parallel children must charge the NEW account.
                boolean done = slice == null ? fallbackStep.getAsBoolean() : fallbackWork.advance(slice.withBudget(fallbackBudget));
                if (!done) return false;
                candidate = fallbackWork.result();
                if (!partialSearch && fallbackWork instanceof GraphPlanningWork<?> work)
                    recordAcyclicStop(fallbackBudget, work.domainStop());
            }
            candidate = scopedPreview(candidate, true);
            if (partialSearch || candidate.feasible() || verifiedRefill(candidate, true)) {
                if (!consumeProbe(candidate, true, fallbackBudget)) {
                    var previous = fallbackWork;
                    fallbackWork = null;
                    fallbackStep = null;
                    previous.close();
                    fallbackWork = acyclicCalculation(middle, fallbackBudget);
                    return false;
                }
                candidate = selected;
            }
            return acceptFallback(candidate);
        } catch (RuntimeException failure) {
            try {
                var limit = PlanRetention.exhaustion(failure);
                if (limit != null && fallbackWork != null) return fallbackLimited(limit);
                return interruptedProbe(failure, fallbackBudget);
            } finally {
                if (!completed && fallbackWork != null) closeFallback();
            }
        } catch (Error error) {
            closeFallback();
            throw error;
        } finally {
            // Existing hosts observe the request's original account for UI
            // progress; publish the active phase without transferring its work.
            if (fallbackBudget != null) budget.phase(completed ? PlanningBudget.Phase.COMPLETE : fallbackBudget.phase());
        }
    }

    private boolean fallbackLimited(PlanningBudget.Exhausted limit) {
        secondLimit = limit.limit();
        budget.note("fallback", "mode=ACYCLIC; trigger=" + fallbackTrigger + "; stopped=" + limit.limit() + "; work=" + fallbackBudget.nodes());
        try {
            var retained = retainedProbe(fallbackWork, limit, true);
            return acceptFallback(partialSearch ? PlanRetention.interrupted(selected, retained) : retained);
        } finally {
            // Harvesting an incumbent at the limit uses the same publication
            // lifetime as normal completion. Only abort an unsuccessful handoff.
            if (!completed) closeFallback();
        }
    }

    private boolean acceptFallback(GraphPlan<K> candidate) {
        checkRequestCancellation();
        candidate = outcomes.retain(candidate);
        secondResult = candidate == null ? GraphPlan.Result.UNKNOWN : candidate.result();
        if (candidate != null && (candidate.feasible() || verifiedRefill(candidate, true))) {
            // A completed primary incumbent always wins over a failed second
            // attempt. Normally it already ended the request before this phase.
            if (selected == candidate || partialSearch || selected == null || !selected.feasible() && !verifiedRefill(selected, selectedIncomplete)) {
                selected = candidate;
                selectedIncomplete = true;
                fallbackMode = true;
            }
            budget.note("fallback", "mode=ACYCLIC; cycle_solving=false; work=" + fallbackBudget.nodes() + "; result=" + selected.result());
            try {
                fallbackReporter.accept(new FallbackReport<>(target, amount, fallbackTrigger, selected.result(),
                        fallbackBudget.nodes(), PlanRetention.reportedElapsed(fallbackBudget, budget)));
            } catch (RuntimeException fault) {
                PlanRetention.secondaryFailure(budget, "fallback_report", fault);
            }
            try { return finish(); }
            finally { releaseFallbackWork(); }
        }
        budget.note("fallback", "mode=ACYCLIC; restricted_failure=" + (candidate == null ? "UNKNOWN" : candidate.result()));
        if (selected != null && (selected.feasible() || verifiedRefill(selected, selectedIncomplete))) {
            try { return finish(); }
            finally { releaseFallbackWork(); }
        }
        closeFallback();
        // A failed subset proves nothing about the original domain. Preserve
        // the full attempt's resource/unknown classification and diagnostic.
        throw primaryFailure;
    }

    private void closeFallback() {
        if (fallbackBudget != null) fallbackBudget.stopAttempt();
        releaseFallbackWork();
    }

    // A host may still need to validate a preview on its owner thread. Release
    // the frontier immediately, but retain the winning account until close().
    private void releaseFallbackWork() {
        var retiring = fallbackWork;
        fallbackWork = null;
        fallbackStep = null;
        if (retiring != null) closeAttempt(retiring);
        if (fallbackBudget != null && secondReport == null) {
            var refill = fallbackMode && !selected.feasible() ? selected.result() : null;
            secondReport = new AttemptReport(GraphMode.ACYCLIC, secondResult, false, refill, stoppedBy(secondLimit, secondResult),
                    fallbackBudget.lastObservedLimit(), PlanRetention.reportedElapsed(fallbackBudget, budget),
                    fallbackBudget.cachePreparationWork(), fallbackBudget.peakBytes());
        }
    }

    private void closeAttempt(PlanningScheduler.Work<?> retiring) {
        try {
            retiring.close();
        } catch (RuntimeException fault) {
            if (!(selected != null && latest().plan() == selected) &&
                    !(latest().originalInfeasible() && PlanningFailure.result(primaryFailure) == GraphPlan.Result.INFEASIBLE))
                throw fault;
            PlanRetention.secondaryFailure(budget, "cleanup", fault);
        }
    }

    @Override
    public void close() {
        outcomes.retire();
        closed = true;
        if (suffix != null) { suffix.close(); suffix = null; }
        var retiring = current;
        current = null;
        try {
            if (retiring != null) closeAttempt(retiring);
        } finally {
            if (firstReport == null) recordFirst(PlanningFailure.result(primaryFailure));
            closeFallback();
        }
    }

    @Override
    public CompletableFuture<?> waitingFor() {
        if (fallbackWork != null) return fallbackWork.waitingFor();
        return current == null ? null : current.waitingFor();
    }

    @Override
    public PlanningBudget activeBudget() {
        return fallbackBudget == null ? budget : fallbackBudget;
    }

    @Override
    public GraphPlan<K> result() {
        // selected also holds unpublished probes, including negative results
        // of restricted models. Only finish() can expose a scoped answer.
        return completed ? selected : null;
    }

    @Override
    public GraphPlan<K> limited(PlanningBudget.Exhausted limit) {
        if (completed) return selected;
        enter();
        if (fallbackWork != null) {
            fallbackLimited(limit);
            return selected;
        }
        firstLimit = limit.limit();
        selected = scopedPreview(selected, selectedIncomplete);
        if (current != null) {
            GraphPlan<K> retained = retainedProbe(current, limit, false);
            recordOrdinaryProof();
            if (partialSearch) {
                if (PlanRetention.interrupted(selected, retained) != selected) {
                    selected = retained;
                    selectedIncomplete = currentIncomplete;
                }
            } else if (retained.feasible() && (selected == null || !selected.feasible() || retained.amount() >= selected.amount())) {
                selected = retained;
                selectedIncomplete = currentIncomplete;
            } else if (verifiedRefill(retained, currentIncomplete) &&
                    (selected == null || !selected.feasible() && selected.missingExact().isEmpty())) {
                selected = retained;
                selectedIncomplete = currentIncomplete;
            } else if ((retained.result() == GraphPlan.Result.UNSUPPORTED_PATTERN_SEMANTICS ||
                    retained.result() == GraphPlan.Result.QUEUE_LIMIT ||
                    retained.result() == GraphPlan.Result.INFEASIBLE && !currentIncomplete) &&
                    (selected == null || !selected.feasible() && selected.missingExact().isEmpty())) {
                // Switching domains cannot repair admission or unsupported physical semantics,
                // and restricted proofs cannot establish a full-domain failure.
                selected = retained;
                selectedIncomplete = false;
                finish();
                return selected;
            } else if (retained.result() == GraphPlan.Result.INFEASIBLE && currentIncomplete &&
                    budget.failureDetail().startsWith("PROVEN_INFEASIBLE:")) {
                budget.failureDetail("RESTRICTED_PROOF_NOT_TRANSFERRED: preview stopped by " + limit.limit());
            }
        }
        selected = outcomes.retain(selected);
        if (selected == null || !selected.feasible() && !verifiedRefill(selected, selectedIncomplete) &&
                (!partialSearch || selected.missingExact().isEmpty())) {
            if (latest().originalInfeasible()) throw provedFailure();
            primaryFailure = limit;
            var reason = GraphPlan.Result.valueOf(limit.limit().name());
            recordFirst(reason);
            if (!fallback(reason)) throw limit;
            return selected;
        }
        if (partialSearch) {
            budget.note("craft_less", "limit=" + limit.limit() + "; retained_amount=" + selected.amount() + "; result=" + selected.result());
            markReduced(budget);
        }
        finish();
        return selected;
    }

    private boolean verifiedRefill(GraphPlan<K> plan, boolean incomplete) {
        return plan.conditionalPreview() || !incomplete && !plan.missingExact().isEmpty() &&
                (plan.result() == GraphPlan.Result.MISSING_INPUT || plan.result() == GraphPlan.Result.MISSING_SEED);
    }

    /** A verified word from incomplete capture is still a valid conditional
     * bill. Missing producer alternatives remove necessity/optimality claims,
     * not its physical witness, and do not trigger a second solve. */
    private GraphPlan<K> retainedProbe(PlanningScheduler.Work<GraphPlan<K>> probe,
                                        PlanningBudget.Exhausted limit, boolean fallback) {
        try {
            // A lazy catalog establishes its coverage inside limited().
            var saved = probe.limited(limit);
            return scopedPreview(saved, fallback || currentIncomplete);
        } catch (RuntimeException stopped) {
            if (PlanRetention.inFlight(probe.waitingFor())) throw stopped;
            return recover(stopped, fallback ? fallbackBudget : budget);
        }
    }

    private GraphPlan<K> scopedPreview(GraphPlan<K> plan, boolean incomplete) {
        if (plan == null || !incomplete || plan.missingExact().isEmpty() ||
                !plan.conditionalPreview() && plan.result() != GraphPlan.Result.MISSING_INPUT &&
                        plan.result() != GraphPlan.Result.MISSING_SEED) return plan;
        if (budget.failureDetail().startsWith("PROVEN_INFEASIBLE:"))
            budget.failureDetail("RESTRICTED_PROOF_NOT_TRANSFERRED: bounded input alternatives");
        return plan.restrictedArchive();
    }
}
