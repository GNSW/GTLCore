// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** One order's retained search frontier, graph traversal, solve and final verification. */
public final class GraphPlanningWork<K> implements PlanningScheduler.Work<GraphPlan<K>> {

    private GraphCompiler<K> compiler;
    private final GraphCompiler<K> searchOwner;
    private GraphMode graphMode;
    private GraphDomainCompilation<K> domainCompilation;
    private boolean domainPrepared;
    private AllocationSearch.Candidate<K> flowAssembly;
    private RefillWitnessCheck<K> flowReplay;
    private PlanningBudget.CandidateObservation flowObservation;
    private long flowStart, flowAllowance;
    private boolean sharedCountsTried, sharedCountsShared;
    private int sharedCountsResume;
    private long sharedCountsMemory, sharedCountsModelBytes, sharedCountsRemaining;
    private GraphPlan<K> sharedCountsBase, sharedCountsProposal;
    private Iterator<GraphRecipe<K>> sharedCountsRecipes;
    private Iterator<K> sharedCountsPorts, sharedCountsInitial;
    private final Set<K> sharedCountsOutputs = new HashSet<>(), sharedCountsTerminals = new LinkedHashSet<>();
    private RefillTerminalSearch<K> sharedCounts;
    private RefillFrontier.Comparison<K> sharedCountsComparison;
    private final K target;
    private final PlanChannel<K> outcomes;

    /** Read the last admitted evidence without driving or finishing the search. */
    public PlanningSnapshot<K> latest() { return outcomes.latest(); }

    /** Observe this channel without retaining the mutable search or its resources. */
    public PlanningSnapshot.Source<K> updates() { return outcomes; }

    void forward(PlanChannel<K> owner, PlanChannel.Scope scope) {
        outcomes.forward(owner, scope);
    }

    private final long amount, started = System.nanoTime();
    private final Map<K, Long> stock;
    private final Map<K, Long> requiredSeeds;
    private final Set<K> external, suppliedInputs;
    private final boolean preserve, forceCraft;
    private final PlanningBudget budget;
    private final Set<String> excluded;
    private final int nesting;
    private final Deque<Map<K, Integer>> pending = new ArrayDeque<>();
    private final Set<Map<K, Integer>> seen = new HashSet<>();
    private final Set<Map<K, Integer>> queued = new HashSet<>();
    private long frontierMemory;
    private Map<K, Integer> choices;
    private GraphCompilation<K> compiling;
    private GraphCompiler.Compiled<K> graph;
    private long graphMemory;
    private GraphSolve<K> solving;
    private GraphCompiler.Region<K> unresolvedRegion;
    private GraphStockViewPortfolio<K> stockView;
    private GraphOutputView<K> outputView;
    private boolean outputViewTried;
    private GraphPlan<K> stockInterruptedCandidate;
    private PlanningBudget.CandidateOrigin stockInterruptedOrigin;
    private boolean validatingStockProposal;
    private boolean stockViewTried, stockViewDelayed;
    private Boolean cheapCountView;
    private long firstGraphStarted, firstGraphWork, stockDelayStarted, stockDelayAllowance;
    private long stockPausedAt, stockSpareMemory;
    private int stockResumePhase = -1;
    private Bootstrap bootstrap;
    private PlanVerification<K> verifying;
    private PlanningBudget.CandidateObservation candidateObservation;
    private boolean validationPending;
    private CatalystWaves<K> waves;
    private PlanningBudget.CandidateOrigin candidateOrigin = PlanningBudget.CandidateOrigin.SOURCE_GRAPH;
    private ForceCraftProof<K> productionProof;
    private GraphPlan<K> productionVerified, alternativesVerified, published;
    private PlanVerification<K> finalVerification;
    private ForceCraftProof<K> finalProductionProof;
    private GraphPlan<K> finalProductionPlan;
    private boolean finalPrimaryDone;
    private int finalAlternativeIndex;
    private List<GraphPlan<K>> finalApprovedAlternatives;
    private Iterator<Map.Entry<K, Long>> finalMandatorySeeds;
    private boolean finalSeedsChecked;
    private AllocationSearch<K> allocating;
    private IntegerCountSearch<K> countSearch;
    private IntegerCountSearch<K> parkedCounts;
    private boolean packingCompletionAttempted, terminalLots;
    private CountPackingCore packingCompletionOwner;
    private long packingCompletionUntil;
    private long countPausedAt;
    private long stockCountWork, stockCountStarted;
    private boolean stockCountTurn;
    private int countResumePhase = -1;
    private int allocationResumePhase;
    private long allocationScoutStarted, allocationScoutAllowance;
    private OrderProofs<K> proofs;
    private boolean proofAttempted;
    private SourceExplanation<K> explaining;
    private Map<K, Integer> sourceCore;
    private Iterator<Map<K, Integer>> repairs;
    private SeedPortfolio<K> seedOptimization;
    private boolean seedEntryApproved;
    private GraphPlan<K> positiveOptionsApproved;
    private boolean seedAttempted;
    private MissingStockAnalysis<K> missingAnalysis;
    private MissingMaterialExpansion<K> missingExpansion;
    private boolean refillBoundaryPending, missingExpansionRequiresDeficits;
    private MissingMaterialExpansion<K> missingExpansionRetained;
    private boolean deferRefillView;
    private RefillBoundaryDiagnostics.Pending<K> refillView;
    private RefillBoundaryDiagnostics<K> display;
    private RefillDeficitNormalization<K> missingDeficits, positiveRefillDeficits;
    private long refillDeficitMemory;
    private MissingMaterialExpansion<K> positiveRefill, positiveRefillRetained;
    private GraphPlan<K> positiveRefillVerified, refillChoice;
    private GraphPlan.Result positiveRefillKind;
    private GraphPlan<K> displacedSource;
    private RefillPublication<K> refillPublication;
    private boolean positiveRefillTried;
    private long positiveRefillStarted, positiveRefillAllowance;
    private String positiveRefillFailure;
    private QuantityAnalysis<K> quantities;
    private SupplySchedule<K> activation;
    private AllocationSearch.Candidate<K> activationAssembly;
    private boolean quantityDeferred;
    private boolean countBeforeQuantity;
    private long quickSearchStarted, quickSearchAllowance;
    private long pausedSearchTicks;
    private boolean missingPreview = true;
    private int quantityResumePhase = -1;
    private Boolean quantityBlocked;
    private boolean needsMultipleSources;
    private Boolean stockBlocked;
    private boolean allocationAttempted, countAttempted, frontierTruncated;
    private boolean bootstrapTooLarge;
    private boolean triedTargetSeedConsumption;
    private boolean sourceScoutTried, initialSourcesChecked;
    private Iterator<K> alternatives;
    private Set<K> preferredAlternatives = Set.of();
    private long alternativeMemory;
    private GraphPlan<K> candidate, best, verified, result;
    private SeriesBatchAllocation<K> series;
    private GraphPlan<K> mandatoryShipment;
    private boolean balanceBeforeRouting;
    private RefillPublication<K> seriesBills;
    private BalanceTrial<K> balance;
    private CountSupplySearch<K> supplySearch;
    private long balanceStart, supplyBytes;
    private PlanVerification.Fold<K> supplyFold, sourceFold;
    private boolean supplyTried, balancePending, tryStockFirst;
    private TerminalPriceProof<K> prices;
    private FirstSupply<K> firstSupply;
    private RefillWitnessCheck<K> sourceBill;
    private CapturedStockFrontier<K> opening;
    private AllocationSearch.Candidate<K> openingPlan;
    private long openingBytes;
    private boolean openingTried;
    private int openingPhase;
    private FirstProduction<K> activationCheck;
    private RegenerativePeriod<K> periodTrial;
    private GraphPlan<K> terminalMinimum;
    private GraphPlan<K> returnMinimum;
    private RefillFrontier.Comparison<K> seriesComparison;
    private RefillPreviewSelection<K> previewSelection;
    private int phase;
    private int sourceAttempts, allocationAfterSources = 8;
    private CountDemandSearch<K> countDemand;
    private CountCyclicStockSearch<K> cyclicStockCounts;
    private boolean countDemandTried, cyclicStockPending, cyclicStockTried;
    private long allocationTurnStarted, allocationTurnAllowance;
    private CatalystPolicy catalystPolicy = CatalystPolicy.STOCK;
    private boolean requestTrial, independentSupply;
    private PlanReuseVerification<K> reuseVerification;
    private boolean startedWork;

    private void requireConfigurable() {
        if (startedWork || phase != 0 || published != null || !registeredSearch.get())
            throw new IllegalStateException("Planning already started");
    }
    private final java.util.concurrent.atomic.AtomicBoolean registeredSearch = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Recheck one prior complete execution witness before searching. The caller
     * must retain the actual program, not just counts; failed proposals never
     * become cached conclusions. Recipe bindings and current request obligations
     * are checked again, and an accepted plan carries no old optimality claim.
     */
    public GraphPlanningWork<K> reuseCandidate(GraphPlan<K> previous) {
        requireConfigurable();
        if (graphMode == GraphMode.ACYCLIC) return this;
        if (reuseVerification != null) reuseVerification.close();
        reuseVerification = previous == null ? null : new PlanReuseVerification<>(previous, compiler, target, amount,
                stock, external, requiredSeeds, preserve, forceCraft, budget, started, excluded);
        return this;
    }

    public GraphPlanningWork<K> catalysts(CatalystPolicy policy) {
        requireConfigurable();
        catalystPolicy = graphMode == GraphMode.ACYCLIC ? CatalystPolicy.MINIMAL : policy;
        return this;
    }

    /** The request coordinator varies only the catalyst policy between trials.
     * Public custom factories may vary other inputs, so they opt out by default. */
    GraphPlanningWork<K> requestTrial(CatalystPolicy policy) {
        catalysts(policy);
        requestTrial = true;
        return this;
    }

    boolean fixedTrial() { return requestTrial; }

    boolean sameRequest(GraphPlanningWork<K> other) {
        return graphMode == other.graphMode && amount == other.amount && preserve == other.preserve &&
                forceCraft == other.forceCraft && target.equals(other.target) && excluded.equals(other.excluded) &&
                external.equals(other.external) && requiredSeeds.equals(other.requiredSeeds);
    }

    boolean sameInventory(GraphPlanningWork<K> other) { return PlanningInventory.sameAmounts(stock, other.stock); }
    boolean sameCatalog(GraphPlanningWork<K> other) { return searchOwner == other.searchOwner; }

    boolean independentSupply() { return independentSupply && originalProofComplete(); }

    // Only the ordinary request coordinator guarantees a fixed model across
    // catalyst trials. A public custom factory can vary stock or recipes.
    private PlanningBudget.Limit stoppedBy;
    PlanningBudget.Limit requestStop() { return requestTrial ? stoppedBy : null; }
    PlanningBudget.Limit domainStop() { return stoppedBy; }

    /** A restricted view owner may discard refill previews but still needs local proofs. */
    GraphPlanningWork<K> missingPreview(boolean enabled) {
        requireConfigurable();
        missingPreview = enabled;
        return this;
    }

    GraphPlanningWork<K> deferRefillView() {
        deferRefillView = graphMode == GraphMode.FULL;
        return this;
    }

    RefillBoundaryDiagnostics.Pending<K> takeRefillView() {
        var pending = refillView;
        refillView = null;
        return pending;
    }

    /** Positive witness search for a proposed refill boundary; no recursive previews. */
    static <K> GraphPlanningWork<K> refillView(GraphCompiler<K> compiler, GraphPlan<K> original, Map<K, Long> stock,
            Set<K> supply, Set<String> excluded, boolean force, PlanningBudget budget) {
        var work = new GraphPlanningWork<>(compiler, original.target(), original.amount(), stock, supply, original.seeds(),
                original.preserveSeeds(), force, budget, excluded, 1).missingPreview(false);
        // Try the compiled supply graph first; if it remains cyclic, admit
        // executable allocation before enumerating many source combinations.
        work.allocationAfterSources = 1;
        return work;
    }

    public GraphPlanningWork(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                             boolean preserve, boolean forceCraft, PlanningBudget budget) {
        this(compiler, target, amount, stock, Set.of(), Map.of(), preserve, forceCraft, budget);
    }

    public GraphPlanningWork(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                             boolean preserve, boolean forceCraft, PlanningBudget budget) {
        this(compiler, target, amount, stock, external, Map.of(), preserve, forceCraft, budget);
    }

    public GraphPlanningWork(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                             Map<K, Long> requiredSeeds, boolean preserve, boolean forceCraft, PlanningBudget budget) {
        this(compiler, target, amount, stock, external, requiredSeeds, preserve, forceCraft, budget, compiler.mode());
    }

    public GraphPlanningWork(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                             Map<K, Long> requiredSeeds, boolean preserve, boolean forceCraft, PlanningBudget budget, GraphMode mode) {
        this(requestedCompiler(compiler, mode), target, amount, stock, external, requiredSeeds, preserve, forceCraft, budget, Set.of(), 0);
        graphMode = mode;
        if (mode == GraphMode.ACYCLIC) catalystPolicy = CatalystPolicy.MINIMAL;
        domainPrepared = mode == compiler.mode();
        var order = new CapturedBounds.Order<>(target, amount, this.stock, this.external, this.requiredSeeds, forceCraft);
        outcomes.capture(CapturedProof.Subject.fixed(compiler, order, preserve, mode, true));
    }

    private static <K> GraphCompiler<K> requestedCompiler(GraphCompiler<K> compiler, GraphMode mode) {
        java.util.Objects.requireNonNull(mode);
        if (mode == GraphMode.FULL && compiler.mode() != GraphMode.FULL)
            throw new IllegalArgumentException("A restricted compiler cannot recover the FULL search model");
        return compiler;
    }

    private GraphPlanningWork(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> requiredSeeds,
                              boolean preserve, boolean forceCraft, PlanningBudget budget, Set<String> excluded, int nesting) {
        if (amount <= 0) throw new IllegalArgumentException("Non-positive order");
        if (nesting > 64) throw new PlanningBudget.Exhausted(PlanningBudget.Limit.GRAPH_LIMIT);
        this.compiler = compiler;
        this.searchOwner = compiler;
        this.graphMode = compiler.mode();
        if (graphMode == GraphMode.ACYCLIC) catalystPolicy = CatalystPolicy.MINIMAL;
        this.domainPrepared = true;
        this.target = target;
        this.amount = amount;
        this.outcomes = new PlanChannel<>(amount);
        this.stock = PlanningInventory.snapshot(stock);
        this.requiredSeeds = PlanningInventory.seeds(requiredSeeds);
        this.external = Set.copyOf(external);
        // Emission satisfies dependency demand even where a producer is
        // registered. An order explicitly requiring production at the
        // root must still select its actual producing pattern.
        if (forceCraft && this.external.contains(target)) {
            var leaves = new HashSet<>(this.external);
            leaves.remove(target);
            suppliedInputs = Set.copyOf(leaves);
        } else suppliedInputs = this.external;
        this.preserve = preserve;
        this.forceCraft = forceCraft;
        this.budget = budget;
        this.excluded = Set.copyOf(excluded);
        this.nesting = nesting;
        pending.add(Map.of());
        budget.note("source_search", "target=" + target + "; amount=" + amount + "; nesting=" + nesting + "; sources=" + compiler.producers(target).size());
        compiler.searchOpened();
        registeredSearch.set(true);
    }

    PlanningBudget ownerBudget() { return budget; }

    @Override
    public boolean advance(PlanningScheduler.Slice slice) {
        return advance(slice, slice == null);
    }

    /** Synchronous callers drive the exact same retained state machine. */
    public boolean step() { return stepAdmitted(null); }

    // A catalog or a bootstrap has already consumed this slice's dispatch.
    // Keep the slice for forks, but perform exactly one operation on that permit.
    boolean stepAdmitted(PlanningScheduler.Slice slice) {
        return advance(slice, true);
    }

    private boolean advance(PlanningScheduler.Slice slice, boolean admitted) {
        if (settled()) return true;
        if (!registeredSearch.get()) throw new IllegalStateException("Closed graph planning work");
        try {
            // Each step owns its charge. One timing scope spans this worker's slice.
            if (!admitted && !slice.nextUncharged()) return false;
            var origin = nesting == 0 ? PlanningCostTrace.Origin.COORDINATOR : null;
            try (var costs = budget.trace(origin, PlanningCostTrace.Stage.OTHER)) {
                while (true) {
                    boolean done = step(slice, costs);
                    // Children can record a denial in a paused integer branch
                    // or turn it into a local preview. Neither completes the
                    // parent order. Let the parent recover its own evidence.
                    if (nesting != 0 && budget.workRejected() && !PlanRetention.inFlight(waitingFor())) {
                        budget.checkCancellation();
                        throw new PlanningBudget.Exhausted(PlanningBudget.Limit.SEARCH_LIMIT);
                    }
                    if (done) return true;
                    if (admitted || waitingFor() != null || !slice.nextUncharged()) return false;
                    if (costs != null) costs.select(origin, PlanningCostTrace.Stage.OTHER);
                }
            }
        } catch (PlanningBudget.Exhausted limit) {
            throw limit; // admission is owned by the enclosing scheduler
        } catch (RuntimeException failure) {
            afterFailure(failure);
            return true;
        }
    }

    // Do not resume a failed optional operation. Only an independently
    // approved word or a completed inventory proof can be recovered here.
    GraphPlan<K> afterFailure(RuntimeException failure) {
        PlanRetention.checkSignal(failure);
        budget.checkCancellation();
        if (PlanRetention.inFlight(waitingFor())) throw failure;
        var stop = PlanRetention.exhaustion(failure);
        if (stop != null) return limited(stop);
        var answer = published == null ? interrupted(GraphPlan.Result.UNKNOWN, failure) : published;
        if (!PlanRetention.conclusive(answer)) throw failure;
        PlanRetention.secondaryFailure(budget, "graph_refinement", failure);
        return answer;
    }

    private boolean settled() {
        if (published == null || result != published) return false;
        budget.checkCancellation();
        return true;
    }

    private boolean step(PlanningScheduler.Slice slice, PlanningCostTrace.Scope costs) {
        if (!drive(slice, costs)) return false;
        // Completion precedes any later result(), limited() or slice admission.
        result();
        return true;
    }

    private boolean drive(PlanningScheduler.Slice slice, PlanningCostTrace.Scope costs) {
        startedWork = true;
        var observation = phase == 4 ? candidateObservation : null;
        long validationWork = observation == null ? 0 : budget.threadTicks();
        long validationNanos = observation == null ? 0 : System.nanoTime();
        var validationOwner = phase == 4 && validatingStockProposal ? stockView : null;
        int validationView = validationOwner == null ? -1 : validationOwner.proposalView();
        long validationSearch = validationOwner == null ? 0 : budget.threadSearchTicks();
        String failureBeforeStep = budget.failureDetail();
        try {
            // The optional annotation owns its cancellation/time check and
            // preserves the completed refill's failure detail on timeout.
            if (display == null && !(phase == 21 && missingExpansion.diagnosing())) budget.dispatch();
            // Prepare the recipe domain before any reuse, count model, allocation or refill path.
            if (!domainPrepared) {
                stepDomainPreparation();
                return false;
            }
            if (result != null) return finishResult();
            if (reuseVerification != null) {
                if (!stepReuseVerification()) return false;
                if (result != null) return true;
            }
            if (!initialSourcesChecked && phase == 0) {
                initialSourcesChecked = true;
                if (coupledTargetSources()) scoutSources();
            }
            scheduleFrontiers();
            if (costs != null) costs.select(nesting == 0 ? costOrigin() : null,
                    phase == 0 || phase == 1 ? PlanningCostTrace.Stage.PREPARE : PlanningCostTrace.Stage.SEARCH);
            return stepPhase(slice);
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() == PlanningBudget.Limit.MEMORY_LIMIT && validatingStockProposal && stockView != null) {
                // Retaining optional search state must not crowd out the final
                // verifier. Rebuild that verifier after releasing the views;
                // never resume its partially mutated, memory-failed state.
                if (productionProof != null) productionProof.close();
                productionProof = null;
                if (verifying != null) verifying.close();
                retireStockFrontier();
                budget.failureDetail(failureBeforeStep);
                verifying = PlanVerification.delivery(candidate, budget, forceCraft);
                phase = 4;
                return false;
            }
            finishObservation(PlanningBudget.CandidateOutcome.INCONCLUSIVE);
            result = limited(limit);
        } catch (ArithmeticException overflow) {
            finishObservation(PlanningBudget.CandidateOutcome.INCONCLUSIVE);
            budget.failureDetail("arithmetic: " + overflow + " at " + (overflow.getStackTrace().length == 0 ? "unknown" : overflow.getStackTrace()[0]));
            result = interrupted(GraphPlan.Result.AMOUNT_LIMIT);
        } catch (IllegalArgumentException invalid) {
            finishObservation(PlanningBudget.CandidateOutcome.INVALID);
            throw invalid;
        } finally {
            if (observation != null) observation.visit(validationWork, validationNanos);
            if (validationOwner != null) validationOwner.validationTicks(validationView, budget.threadSearchTicks() - validationSearch);
        }
        return result != null;
    }

    private void scheduleFrontiers() {
        if (waves != null) return;
        updatePackingCompletion();
        // A cheap ordinary alternative gets a bounded turn, not ownership
        // of the remaining order budget. Keep its partial compile/solve
        // alive while stock views run, then resume the same state.
        if (stockViewDelayed && !optionalQuantityTurn() && frontierWork() - stockDelayStarted >= stockDelayAllowance &&
                phase != 4 && phase != 8 && phase != 10 && phase != 17 && phase != 20 && phase != 22 &&
                !(phase == 3 && candidate.feasible())) {
            int resume = phase;
            if (startStockView()) {
                stockResumePhase = resume;
                budget.note("stock_view", "ordinary_source_headstart_limit; work=" + (frontierWork() - stockDelayStarted));
            }
        }
        if (stockView != null && !optionalQuantityTurn() && stockView.paused()) {
            // Optional retained proposals cannot crowd out the full model.
            // Evict before the next primary step, never retry a partially
            // mutated search after a memory-limit exception.
            if (budget.availableBytes() < stockSpareMemory) {
                stockView.close();
                stockView = null;
                budget.note("stock_view", "evicted_parked_frontier; memory_pressure");
            } else if (!Boolean.TRUE.equals(quantityBlocked) && !Boolean.TRUE.equals(stockBlocked) &&
                    // Recursive seed repair retains its continuation too.
                    // It must not own the rest of an order while a stock
                    // view waits. Finish an ordinary region candidate before
                    // switching so source choices retain their fair turn.
                    (phase == 0 || phase == 3 && !candidate.feasible() ||
                            phase == 5 || phase == 6 || phase == 9 || phase == 12) &&
                    // A restricted neighborhood must yield to admission of
                    // the complete source/count frontier at least once.
                    // With no queued sources the immediate-resume shortcut
                    // otherwise preempts this handoff on every single step.
                    !(phase == 0 && pending.isEmpty() && !countAttempted) &&
                    // At the final handoff both retained frontiers remain
                    // eligible. Run the older one rather than letting this
                    // earlier hook continually preempt integer search.
                    !(parkedCounts != null && (phase == 9 || phase == 0 && pending.isEmpty()) &&
                            stockPausedAt >= countPausedAt) &&
                    // A fixed wait larger than the remaining budget would
                    // permanently strand this continuation near the limit.
                    (frontierWork() - stockPausedAt >= stockResumeWait() || phase == 0 && pending.isEmpty() || phase == 9)) {
                        stockResumePhase = phase;
                        stockView.resume(Math.max(1, Math.min(2_097_152, budget.remainingWork() / 4)));
                        phase = 19;
                    }
        }
        // Retained integer views can finish without the expensive rational
        // precheck. Interleave the two continuations instead of requiring
        // the relaxation to finish before another integer-search slice.
        // Queued source alternatives need the same turn as allocation:
        // repeatedly resuming counts after a few proof-pruned choices can
        // fill memory before a cheap, still-pending source gets examined.
        // Stock-view repair is a retained frontier too. A long repair turn
        // must not prevent a complete-model continuation from receiving its
        // already-earned turn; it resumes the same view after handing back.
        if (parkedCounts != null && !optionalQuantityTurn() && (phase == 0 || phase == 5 || phase == 6 || phase == 9 ||
                // A recursive bootstrap on a provisional shortage can outlast
                // the order. Resume a live count candidate on the same clock.
                phase == 3 && !candidate.feasible() && parkedCounts.hasCandidateProgress() ||
                phase == 19 && stockCountCredit() >= 32_768 ||
                phase == 12 && quantities != null && quantities.heavyAnalysisActive() &&
                        (parkedCounts.hasScaledProgress() || parkedCounts.hasRetainedViews())) &&
                (frontierWork() - countPausedAt >= Math.min(
                        phase == 12 ? 131_072 : phase == 6 || phase == 19 || !pending.isEmpty() ? 1_048_576 : 32_768,
                        Math.max(4096, budget.remainingWork() / 8)) || phase == 0 && pending.isEmpty() || phase == 9)) {
            countResumePhase = phase;
            countSearch = parkedCounts;
            parkedCounts = null;
            if (phase == 19) {
                // Extra visits earn at most a quarter of the active view's
                // work. A broad count frontier can keep excluding dead
                // multisets without an executable candidate; more service
                // here displaces source/view progress and changes subsequent
                // branch handoffs. Full-model proofs keep their bounded turn.
                stockCountTurn = true;
                stockCountStarted = budget.searchWork();
                countSearch.considerExecutionScout();
                countSearch.resumeBounded(stockCountCredit());
            } else countSearch.resume();
            phase = 14;
        }
        // Deferred analysis also counts work spent in stock views. Excluding
        // that phase let a small complete-model proof wait behind millions of
        // restricted repair steps. An active count turn, however, must finish
        // or yield before deferred quantity analysis can resume.
        if (quantityDeferred && phase != 4 && phase != 8 && phase != 10 && phase != 14 && phase != 18 && phase != 20 &&
                !(phase == 3 && candidate.feasible()) &&
                (phase == 9 || frontierWork() - quickSearchStarted >= quickSearchAllowance)) {
            if (!countAttempted && quantities.scoutCountsBeforeHeavyAnalysis() &&
                    (catalystPolicy.maxExtraCopies() == 0 || candidate.seeds().isEmpty())) {
                // Feasibility scouts also help medium and unbounded count
                // domains. Magnitude is not an admission criterion. Retain
                // both frontiers when the bounded scout hands back control.
                // Extra-catalyst trials first keep their acceleration goal;
                // an early minimal witness would prematurely finish the
                // outer policy's search for affordable parallel seeds.
                quantityDeferred = false;
                quantityResumePhase = phase;
                countBeforeQuantity = true;
                budget.note("quantity", "scout_exact_counts_before_relaxation");
                startCountSearch(524_288);
            } else resumeQuantityAnalysis(phase);
        }
    }

    private boolean selectSourceBranch() {
        if (stockViewDelayed && pending.isEmpty()) {
            if (startStockView()) {
                stockResumePhase = 0;
                return false;
            }
        }
        if (bootstrapTooLarge && !countAttempted) {
            budget.note("source_dispatch", "bootstrap_range_limit; trying_exact_counts");
            startCountSearch();
            return false;
        }
        if (forceCraft && !external.contains(target) &&
                compiler.producers(target).stream().noneMatch(r -> !excluded.contains(r.id()))) {
            // No admitted recipe can manufacture the target. A shopping
            // list for it is a diagnostic only. Expanding final reserves
            // from that list could spend output that was never produced.
            budget.check();
            budget.note("target", "no_pattern; forced production unavailable; requested=" + amount);
            result = failure(graphMode == GraphMode.ACYCLIC ? GraphPlan.Result.INCOMPLETE_MODEL : GraphPlan.Result.UNKNOWN);
            return finishResult();
        }
        // Give alternate compiled source graphs a small head start.
        // One bad source must not send a large DAG straight into
        // per-batch allocation search. Mixed sources still get their
        // own attempt before enumerating the remaining combinations.
        if (allocating != null && (pending.isEmpty() || sourceAttempts >= allocationAfterSources)) {
            beginAllocationTurn();
            return false;
        }
        if (!allocationAttempted && best != null &&
                (pending.isEmpty() || sourceAttempts >= allocationAfterSources) && !singleSourceBill(best)) {
            allocationAttempted = true;
            allocating = newAllocation().proofs(proofs);
            beginAllocationTurn();
            return false;
        }
        if (pending.isEmpty()) {
            if (best == null || best.missingExact().isEmpty()) {
                budget.failureDetail(compiler.producers(target).stream().noneMatch(r -> !excluded.contains(r.id())) && forceCraft ?
                        "NO_TARGET_PATTERN: " + target : "NO_EXECUTABLE_WITNESS: source_choices=" + seen.size());
                result = failure(GraphPlan.Result.UNKNOWN);
                return finishResult();
            }
            if (stockBlocked == null) missingAnalysis = new MissingStockAnalysis<>(compiler, target, stock, external,
                    requiredSeeds.keySet(), excluded, forceCraft, budget);
            phase = 9;
            return false;
        }
        budget.check();
        choices = pending.removeFirst();
        queued.remove(choices);
        if (!seen.add(choices)) return false;
        // Source explanations were checked with all unmentioned
        // choices free. Reusing one does not require rebuilding the
        // same rejected dependency graph first.
        sourceCore = proofs == null || best == null ? null : proofs.sourceConflict(choices, true);
        if (sourceCore != null) {
            prepareAlternatives();
            budget.note("source_backjump", "before_compile; relevant_decisions=" + sourceCore.size());
            phase = 5;
            return false;
        }
        budget.release(graphMemory);
        graphMemory = 0;
        if (sourceAttempts == 0) firstGraphStarted = frontierWork();
        graph = compiler.cachedOwned(target, requiredSeeds.keySet(), choices, excluded, suppliedInputs, budget);
        if (graph == null) compiling = compiler.beginStockView(target, requiredSeeds.keySet(), choices, excluded, suppliedInputs, budget);
        phase = 1;
        return result != null && finishResult();
    }

    private boolean compileSourceBranch(PlanningScheduler.Slice slice) {
        if (compiling != null) {
            // The outer coordinator admitted this operation. A
            // second slice gate can starve compilation at quantum 1.
            if (!compiling.step(slice)) return false;
            graph = compiling.result();
            compiling.close();
            compiler.publishOwned(target, requiredSeeds.keySet(), choices, excluded, suppliedInputs, graph, budget);
            compiling = null;
        }
        long bytes = graph.estimatedBytes();
        budget.reserve(bytes);
        graphMemory = bytes;
        sourceCore = proofs == null ? null : proofs.sourceConflict(assignment());
        if (sourceCore != null && best != null) {
            prepareAlternatives();
            phase = 5;
            return false;
        }
        // Where a producer family is wider than this entire projection,
        // try the first-use cut before ranking or modelling all alternatives.
        if (sourceAttempts == 0 && firstSupply == null && graphMode == GraphMode.FULL && nesting == 0 &&
                forceCraft && external.isEmpty() && requiredSeeds.isEmpty() && excluded.isEmpty() &&
                choices.isEmpty() && compiler.catalog() == compiler.verificationCatalog()) {
            firstSupply = FirstSupply.begin(compiler, target, stock, graph, budget);
            if (firstSupply != null) {
                phase = 35;
                return false;
            }
        }
        return dispatchSource();
    }

    private void dropSupply() {
        if (firstSupply != null) firstSupply.close();
        firstSupply = null;
    }

    private boolean selectSupply() {
        if (!firstSupply.step()) return false;
        if (!firstSupply.applicable()) dropSupply();
        else {
            if (firstSupply.blocked()) {
                blockInventory();
                budget.note("stock_boundary", "mandatory producer blocked");
                if (!missingPreview) {
                    beginMissingPreview();
                    return false;
                }
            }
            if (firstSupply.ordinal > 0) {
                var next = Map.of(firstSupply.key, firstSupply.ordinal);
                queueChoice(next, true);
                if (!pending.isEmpty() && pending.peekFirst().equals(next)) {
                    // The first selection is still pending, not a rejected graph.
                    seen.remove(choices);
                    queueChoice(choices, false);
                    phase = 0;
                    return false;
                }
                dropSupply();
            }
        }
        return dispatchSource();
    }

    private boolean dispatchSource() {
        // Proven conflicts skipped above are not source attempts.
        sourceAttempts++;
        triedTargetSeedConsumption = false;
        budget.note("compile", "choice=" + seen.size() + "; recipes=" + graph.recipes().size() + "; regions=" + graph.regions().size() +
                "; cyclic=" + graph.regions().stream().filter(GraphCompiler.Region::cyclic).count());
        // A feedback component with competing sources can spend
        // most of its first pass trying to repair one bad mix.
        // Project all suppliers before committing to that mix.
        if (firstSupply == null && graphMode == GraphMode.FULL && sourceAttempts == 1 &&
                nesting == 0 && excluded.isEmpty() &&
                graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic)) {
            if (startOpening() || startActivationCheck()) return false;
            return startCycle();
        }
        solveRegions();
        return result != null && finishResult();
    }

    private boolean startCycle() {
        if (graph.recipes().values().stream().anyMatch(this::returnCandidate)) {
            series = new SeriesBatchAllocation<>(compiler, target, amount, stock, requiredSeeds,
                    external, forceCraft, preserve, budget, started);
            phase = 33;
            return false;
        }
        if (startCoupledCounts()) return false;
        solveRegions();
        return result != null && finishResult();
    }

    // Admit a cheap terminal receipt before the larger frontier starts.
    // Reuse a paid fold when the local binding and inventory checks are
    // smaller than a catalog scan. A first-use cut can also close a unit bill.
    private boolean earlyBill() {
        if (!missingPreview || positiveRefillVerified != null || sourceAttempts != 1 ||
                !completeDomain() || !PlanRetention.preview(candidate) ||
                !candidate.alternatives().isEmpty() || targetStockRebaseRequired(candidate)) return false;
        if (firstSupply != null) {
            if (firstSupply.blocked() || !PlanRetention.unitBill(candidate)) return false;
        } else {
            long checks = (long) graph.recipes().size() + graph.selected().size() +
                    candidate.initialExact().size() + candidate.missingExact().size();
            if (compiler.catalog().size() <= checks) return false;
        }
        // Reject an obvious intermediate before reserving scratch. The
        // resumable verifier must still check every outstanding material.
        return compiler.producers(candidate.missingExact().keySet().iterator().next()).isEmpty();
    }

    private boolean solveSourceBranch() {
        if (waves != null && solving == null) {
            if (!waves.step()) return false;
            if (waves.useful()) {
                graph = waves.graph();
                solveRegions();
                solving.regroup(waves);
            } else {
                releaseWaves();
                beginVerification(candidateOrigin);
                phase = 4;
            }
            return false;
        }
        if (!solving.step()) return false;
        candidate = solving.result();
        releaseSourceFold();
        boolean forced = solving.forcedInputs() && graphMode == GraphMode.FULL &&
                sourceAttempts == 1 && nesting == 0 && forceCraft && requiredSeeds.isEmpty() && choices.isEmpty() &&
                compiler.catalog() == compiler.verificationCatalog();
        // Retain only for the immediate handoff. Alternative and refill
        // searches need their entire workspace and can replace this word.
        if (candidate.feasible() || forced && missingPreview) sourceFold = solving.retainAssembly();
        else if (waves == null && earlyBill()) {
            var fold = solving.retainAssembly();
            if (fold != null || firstSupply != null) {
                sourceBill = new RefillWitnessCheck<>(compiler, stock, external, requiredSeeds, excluded, forceCraft, budget);
                if (firstSupply != null) sourceBill.indexed(firstSupply.key, firstSupply.ordinal);
                if (fold != null) sourceBill.fromAssembly(candidate, fold);
            }
        }
        unresolvedRegion = solving.unresolvedRegion();
        candidateOrigin = PlanningBudget.CandidateOrigin.SOURCE_GRAPH;
        if (sourceAttempts == 1) firstGraphWork = frontierWork() - firstGraphStarted;
        budget.note("region_solve", candidate.result() + "; missing_keys=" + candidate.missingExact().size());
        solving.close();
        solving = null;
        if (waves != null) {
            if (!candidate.feasible() && !candidate.missingExact().isEmpty()) bootstrap = new Bootstrap(candidate);
            phase = 3;
            return false;
        }
        if (forced) {
            budget.note("quantity", "forced single-output DAG; minimum terminal bill");
            terminalMinimum = candidate;
            blockInventory();
            beginMissingPreview();
            return false;
        }
        if (firstSupply != null) {
            if (!candidate.feasible() && firstSupply.blocked()) {
                dropSupply();
                // Original stock was ruled out. One purchased terminal unit
                // attains both integer lower bounds after physical verification.
                if (missingPreview && PlanRetention.unitBill(candidate) &&
                        compiler.producers(candidate.missingExact().keySet().iterator().next()).isEmpty())
                    terminalMinimum = candidate;
                beginMissingPreview();
                return false;
            }
            if (sourceBill == null) dropSupply();
        }
        if (graphMode == GraphMode.FULL && nesting == 0 && sourceAttempts == 1 &&
                excluded.isEmpty() && !candidate.missingExact().isEmpty() &&
                graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic) &&
                candidate.missingExact().keySet().stream().allMatch(k -> {
                    var sources = compiler.producers(k);
                    return sources.isEmpty() || RecipeCountModel.change(sources.get(0), k) <= 0;
                }))
            prices = new TerminalPriceProof<>(compiler, candidate, stock, requiredSeeds, external, budget);
        phase = 30;
        return result != null && finishResult();
    }

    private boolean startActivationCheck() {
        if (!forceCraft || !requiredSeeds.isEmpty()) return false;
        activationCheck = FirstProduction.begin(compiler, target, stock, external, excluded, budget);
        if (activationCheck == null) return false;
        openingPhase = phase;
        phase = 34;
        return true;
    }

    private void closeOpening() {
        if (periodTrial != null) { periodTrial.close(); periodTrial = null; }
        if (activationCheck != null) {
            activationCheck.close();
            activationCheck = null;
        }
        if (opening != null && opening.stockExhausted()) blockInventory();
        if (openingPlan != null) { openingPlan.close(); openingPlan = null; }
        if (opening != null) { opening.close(); opening = null; }
        if (openingBytes != 0) {
            budget.release(openingBytes);
            openingBytes = 0;
        }
    }

    private boolean startOpening() {
        if (openingTried || !missingPreview || !forceCraft || !external.isEmpty() || !requiredSeeds.isEmpty())
            return false;
        openingTried = true;
        opening = CapturedStockFrontier.priced(compiler, target, amount, stock, budget);
        if (opening == null) return false;
        openingPhase = phase;
        phase = 34;
        return true;
    }

    private boolean stepOpening() {
        boolean firstBlocked = false;
        try {
            if (activationCheck != null) {
                if (periodTrial == null && !activationCheck.step()) return false;
                firstBlocked = activationCheck.blocked();
                if (periodTrial == null) {
                    if (firstBlocked) blockInventory();
                    if (firstBlocked && !missingPreview) {
                        closeOpening();
                        beginMissingPreview();
                        return false;
                    }
                    periodTrial = RegenerativePeriod.tryBegin(compiler, graph, activationCheck.anchor(),
                            target, amount, stock, external, preserve, firstBlocked, budget, started);
                }
                if (periodTrial != null && !periodTrial.step()) return false;
            } else if (!tryOpening() || phase != 34) return false;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            closeOpening();
        }
        phase = openingPhase;
        if (periodTrial != null && periodTrial.result() != null) {
            var plan = periodTrial.result();
            if (plan.feasible()) acceptCountPlan(plan, PlanningBudget.CandidateOrigin.ALLOCATION);
            else {
                // A one-unit bill attains the integral lower bound only
                // after the original stock was independently ruled out.
                receiveShortage(plan, periodTrial.assembly(), true);
                candidate = returnMinimum = plan;
                beginMissingPreview();
            }
            closeOpening();
            return false;
        }
        closeOpening();
        if (firstBlocked) {
            solveRegions();
            return false;
        }
        return phase == 30 ? priceSourceBranch() : startCycle();
    }

    private boolean tryOpening() {
        if (openingPlan == null) {
            if (!opening.step()) return false;
            if (opening.path().isEmpty()) { closeOpening(); return true; }
            long bytes = 512L + 256L * opening.path().size();
            if (!budget.tryReserve(bytes)) { closeOpening(); return true; }
            openingBytes = bytes;
            var steps = opening.steps();
            var selected = new LinkedHashMap<String, GraphRecipe<K>>();
            for (var step : opening.path()) {
                budget.compilationCheck();
                var recipe = compiler.catalog().get(step.entry());
                selected.put(recipe.id(), recipe);
            }
            openingPlan = new AllocationSearch.Candidate<>(steps, selected, target, amount, stock, requiredSeeds,
                    external, preserve, forceCraft, true, budget, started, graphMode)
                    .startupCatalog(compiler.verificationCatalog(), excluded);
        }
        if (!openingPlan.step()) return false;
        var plan = openingPlan.plan;
        boolean minimum = plan != null && !plan.feasible() && opening.stockExhausted() &&
                plan.missingExact().equals(opening.refill());
        if (minimum) receiveShortage(plan, openingPlan, false);
        closeOpening();
        if (minimum) {
            budget.note("quantity", "minimum terminal debt on physical prefixes");
            candidate = terminalMinimum = plan;
            beginMissingPreview();
        } else if (plan != null && plan.feasible()) {
            acceptCountPlan(plan, PlanningBudget.CandidateOrigin.ALLOCATION);
        }
        return true;
    }

    private boolean priceSourceBranch() {
        if (sourceBill != null) {
            if (!sourceBill.checkOpening(candidate)) return false;
            boolean accepted = sourceBill.accepted();
            sourceBill.reset();
            sourceBill = null;
            if (accepted) {
                if (firstSupply != null) firstSupply.afterOffer(candidate);
                retainPositiveRefill(MissingMaterialExpansion.terminalResult(candidate));
                return false;
            }
            dropSupply();
        }
        if (firstSupply != null) {
            if (!firstSupply.quantityStep()) return false;
            boolean blocked = firstSupply.proved();
            dropSupply();
            if (blocked) {
                blockInventory();
                budget.note("stock_boundary", "closed support");
                terminalMinimum = candidate;
                beginMissingPreview();
                return false;
            }
        }
        if (prices != null) {
            if (!prices.step()) return false;
            boolean minimum = prices.minimum();
            boolean returned = prices.returned();
            prices.close();
            prices = null;
            if (minimum) {
                budget.note("quantity", "terminal price bounds match bill");
                if (returned) returnMinimum = candidate;
                else terminalMinimum = candidate;
                blockInventory();
                beginMissingPreview();
                return false;
            }
        }
        if (graphMode == GraphMode.FULL && nesting == 0 && sourceAttempts == 1 &&
                !candidate.feasible() && excluded.isEmpty() &&
                graph.selected().keySet().stream().anyMatch(key -> compiler.producers(key).size() > 1) &&
                (earlySupport() || startOpening()))
            return false;
        if (nesting == 0 && sourceAttempts == 1 && excluded.isEmpty() &&
                !candidate.feasible() && graph.regions().stream().noneMatch(GraphCompiler.Region::cyclic) &&
                graph.selected().keySet().stream().anyMatch(key -> compiler.producers(key).size() > 1)) {
            series = new SeriesBatchAllocation<>(compiler, target, amount, stock, requiredSeeds, external,
                    forceCraft, preserve, budget, started);
            if (missingPreview) series.allowBill();
            phase = 29;
            return false;
        }
        if (!candidate.feasible() && !stockViewTried && !stock.isEmpty() && !cheapCountView()) {
            if (startStockView()) return false;
        }
        if (seen.size() >= 2 && !candidate.feasible() && graph.selected().keySet().stream().anyMatch(key -> compiler.producers(key).size() > 1)) {
            ensureProofs();
            if (proofs != null && proofs.model != null) {
                explaining = new SourceExplanation<>(proofs, compiler, target, requiredSeeds.keySet(), excluded, graph, choices, budget);
                phase = 16;
                return false;
            }
        }
        afterSolve();
        return result != null && finishResult();
    }

    private boolean stepBootstrapCandidate(PlanningScheduler.Slice slice) {
        if (bootstrap != null) {
            if (!bootstrap.step(slice)) return false;
            candidate = bootstrap.result;
            candidateOrigin = PlanningBudget.CandidateOrigin.BOOTSTRAP;
            bootstrap.close();
            bootstrap = null;
        }
        if (waves != null && !increasesParallelism()) return acceptVerified();
        if (candidate.feasible()) {
            beginVerification(candidateOrigin);
            phase = 4;
        } else {
            if (best == null || (!candidate.missingExact().isEmpty() &&
                    (best.missingExact().isEmpty() || candidate.missingExact().size() < best.missingExact().size())))
                best = candidate;
            if (retryWithTargetSeed()) return false;
            prepareAlternatives();
            phase = 5;
        }
        return result != null && finishResult();
    }

    private boolean verifyCandidate() {
        if (!verifying.step()) return false;
        // Replaying the same word for its summary cannot make a completed
        // production proof provisional again. Ordinary view proposals still
        // require a fresh proof against this owner's request.
        if (forceCraft && !productionApproved(candidate)) {
            if (productionProof == null) productionProof = new ForceCraftProof<>(candidate, verifying, requiredSeeds, budget);
            if (!productionProof.step()) return false;
            boolean productive = productionProof.proved();
            CandidateFeedback feedback = productionProof.feedback();
            var outcome = productionProof.outcome();
            productionProof.close();
            productionProof = null;
            if (outcome == ForceCraftProof.Outcome.MEMORY_LIMIT && validatingStockProposal && stockView != null) {
                retireStockFrontier();
                return false;
            }
            if (!productive) {
                budget.note("force_craft", "candidate_rejected; reason=" + outcome);
                finishObservation(feedback == CandidateFeedback.REJECTED ? PlanningBudget.CandidateOutcome.REJECTED :
                        PlanningBudget.CandidateOutcome.INCONCLUSIVE);
                verifying.close();
                verifying = null;
                if (waves != null) return acceptVerified();
                if (validatingStockProposal) {
                    if (stockView != null) stockView.feedback(feedback);
                    candidate = stockInterruptedCandidate;
                    candidateOrigin = stockInterruptedOrigin;
                    stockInterruptedCandidate = null;
                    stockInterruptedOrigin = null;
                    validatingStockProposal = false;
                    if (stockView != null) phase = 19;
                    else if (stockResumePhase >= 0) {
                        phase = stockResumePhase;
                        stockResumePhase = -1;
                    } else afterSolve();
                    return false;
                }
                if (retryWithTargetSeed()) return false;
                // Reject this witness, not the remaining allocation
                // and count searches. Keep an unresolved placeholder
                // without closing their retained frontiers.
                if (best == null) best = new GraphPlan<>(target, amount, preserve, new PlanStep.Sequence(List.of()),
                        Map.of(), Map.of(), Map.of(), Map.of(), GraphPlan.Result.UNKNOWN, budget.nodes(), System.nanoTime() - started);
                prepareAlternatives();
                phase = 5;
                return false;
            }
        }
        if (verifying.verifiedDelta(target).compareTo(BigInteger.valueOf(amount)) >= 0)
            candidate.markNetProductionVerified();
        approve(candidate);
        finishObservation(PlanningBudget.CandidateOutcome.ACCEPTED);
        if (validatingStockProposal) {
            if (stockView != null) stockView.feedback(CandidateFeedback.ACCEPTED);
            stockView = null;
            stockInterruptedCandidate = null;
            stockInterruptedOrigin = null;
            validatingStockProposal = false;
        }
        // The debit floor belongs only to this exact approved word.
        // It skips a componentwise comparison, never a seed or proof pass.
        if (candidate != mandatoryShipment && startSharedCounts(candidate, 4)) return false;
        if (optimizeSeeds(candidate)) return false;
        return acceptVerified();
    }

    private boolean stepSourceAlternatives() {
        budget.check();
        if (repairs != null) {
            if (repairs.hasNext()) queueChoice(repairs.next());
            else {
                repairs = null;
                scoutSources();
                phase = 0;
            }
            return false;
        }
        if (!alternatives.hasNext()) {
            clearAlternativeOrder();
            scoutSources();
            phase = 0;
            return false;
        }
        K key = alternatives.next();
        int next = choices.getOrDefault(key, 0) + 1;
        long count = compiler.producers(key).stream().filter(recipe -> !excluded.contains(recipe.id())).count();
        if (next < count) {
            queueChoice(GraphSourceChoices.changed(choices, key, next), preferredAlternatives.contains(key));
        }
        return result != null && finishResult();
    }

    private boolean stepAllocationTurn() {
        // Allocation/count search retains its frontier, but must
        // also return to untried source combinations. Otherwise an
        // unlucky first batch can consume the entire order budget
        // while a cheap executable source graph is still queued.
        if (!pending.isEmpty() && !allocating.verifying() && allocating.searchWork() - allocationTurnStarted >= allocationTurnAllowance) {
            budget.note("allocation_handoff", "pending_sources=" + pending.size() + "; seen=" + seen.size());
            phase = 0;
            return false;
        }
        if (!allocating.step()) {
            // Compile and reuse nested programs before solving global
            // counts. A count witness may need enormous buffers where
            // the existing hierarchical program only needs one seed.
            if (!countAttempted && allocating.readyForCountSearch()) startCountSearch();
            return false;
        }
        GraphPlan<K> allocated = allocating.result();
        allocating = null;
        if (allocated != null) {
            budget.note("allocation", "witness_found");
            beginVerifiedProposal(allocated, PlanningBudget.CandidateOrigin.ALLOCATION);
            phase = 4;
        } else {
            budget.note("allocation", "no_witness; continuing alternatives");
            if (!countAttempted) startCountSearch();
            else phase = 0;
        }
        return result != null && finishResult();
    }

    private boolean assessShortage() {
        if (stockBlocked == null) {
            if (!missingAnalysis.step()) return false;
            stockBlocked = missingAnalysis.blocked();
            if (stockBlocked && completeDomain()) outcomes.proveOriginal();
            missingAnalysis.close();
            missingAnalysis = null;
        }
        // Source ordering and the number of alternatives do not prove a
        // shortage. If requested, verify this as a conditional word even
        // when the stock problem is unresolved.
        if (!missingPreview) {
            result = failure(inventoryBlocked() ? GraphPlan.Result.INFEASIBLE : GraphPlan.Result.UNKNOWN);
            return finishResult();
        }
        if (!inventoryBlocked())
            budget.failureDetail("UNPROVEN_MISSING: witness_needs=" + best.missingExact().size() + "; alternatives may still be feasible");
        // Prove the proposed missing-material preview really reaches
        // the goal when funded. It remains non-executable until its
        // exact deficits are supplied and a new request is planned.
        verifyMissing();
        return result != null && finishResult();
    }

    private boolean verifyShortage() {
        if (!verifying.step()) return false;
        boolean net = verifying.verifiedDelta(target).compareTo(BigInteger.valueOf(amount)) >= 0;
        if (net) best.markNetProductionVerified(verifying);
        // A request for final stock can use an opening balance. That does
        // not establish net manufacture for a later forced request.
        if (net || !needsProductionProof(best)) {
            approve(best);
            // This terminal bill is already funded and replayed. Optional
            // seed minimisation or source search can be interrupted before
            // ever calling back. Publish only the approved primary here.
            if (publishable(best)) outcomes.witness(best, completeDomain());
        }
        // A tight deficit still leaves the borrowed seed objective open.
        // Rejoin the same receipt path after the seed portfolio finishes.
        if (net && best != terminalMinimum && best != returnMinimum && startSharedCounts(best, 10)) return false;
        if (optimizeSeeds(best)) return false;
        if (expandMissing(best)) return false;
        result = missingPreview ? MissingMaterialExpansion.terminalResult(best) : best;
        discardQuantityAnalysis();
        phase = 8;
        return result != null && finishResult();
    }

    private boolean assessMissingInputs() {
        if (!missingAnalysis.step()) return false;
        stockBlocked = missingAnalysis.blocked();
        if (stockBlocked && completeDomain()) outcomes.proveOriginal();
        missingAnalysis.close();
        missingAnalysis = null;
        afterSolve();
        return result != null && finishResult();
    }

    private void closeActivation() {
        if (activationAssembly != null) { activationAssembly.close(); activationAssembly = null; }
        if (activation != null) { activation.close(); activation = null; }
    }

    private boolean stepActivation() {
        try {
            if (activationAssembly == null) {
                if (!activation.step()) return false;
                if (!activation.funded()) { closeActivation(); return false; }
                activationAssembly = new AllocationSearch.Candidate<>(activation.steps(), activation.bindings(), target, amount,
                        stock, requiredSeeds, external, preserve, forceCraft, false, budget, started, graphMode)
                        .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded);
            }
            if (!activationAssembly.step()) return false;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            closeActivation();
            return false;
        }
        if (activationAssembly.plan == null) { closeActivation(); return false; }
        budget.note("quantity", "activated_sources; count=" + activationAssembly.plan.recipes().size());
        candidate = activationAssembly.plan;
        beginVerification(PlanningBudget.CandidateOrigin.ALLOCATION);
        phase = 4;
        return false;
    }

    private boolean stepQuantityBounds() {
        if (activation != null) return stepActivation();
        if (!countAttempted && quantities.hasBinaryChoices()) {
            // Bounded integer choices can be solved directly before
            // paying for a relaxation that admits fractional choices.
            countBeforeQuantity = true;
            budget.note("quantity", "binary_choices; try_integer_preprocessing");
            startCountSearch();
            return false;
        }
        if (quantityResumePhase < 0 && quantities.readyForHeavyAnalysis()) {
            quantityDeferred = true;
            quickSearchStarted = frontierWork();
            quickSearchAllowance = quantities.quickSearchAllowance();
            budget.note("quantity", "bounds_inconclusive; deferred_exact_analysis");
            afterSolve();
            return false;
        }
        boolean done;
        boolean optional = quantities.sparsePotential();
        long before = optional ? budget.threadSearchTicks() : 0;
        try {
            done = quantities.step();
            needsMultipleSources = quantities.needsMultipleSources();
        } finally { if (optional) suspendFrontierClocks(budget.threadSearchTicks() - before); }
        if (!done) {
            activation = quantities.takeProposal();
            return false;
        }
        if (quantities.blocked()) blockInventory();
        else if (quantityBlocked == null) quantityBlocked = false;
        budget.note("quantity", "proven_blocked=" + quantityBlocked);
        quantities = null;
        if (quantityBlocked) {
            beginMissingPreview();
        } else if (quantityResumePhase >= 0) {
            phase = quantityResumePhase;
            quantityResumePhase = -1;
        } else afterSolve();
        return result != null && finishResult();
    }

    private CountPaymentExchange<K> paymentExchange;
    private boolean paymentOffered;

    private boolean exchangeable(GraphPlan<K> incumbent) {
        var head = latest().plan();
        return PlanRetention.preview(incumbent) && PlanRetention.sameWitness(head, incumbent) &&
                incumbent.alternatives().isEmpty() && head.alternatives().isEmpty() &&
                incumbent.refillOptimality() == null && head.refillOptimality() == null;
    }

    private boolean stepExchange() {
        if (!paymentExchange.step(compiler, stock, requiredSeeds, external, excluded, forceCraft, started)) return false;
        var plan = paymentExchange.result;
        if (plan != null && !targetStockRebaseRequired(plan) && positiveRefillVerified == paymentExchange.receipt &&
                exchangeable(paymentExchange.receipt)) {
            refillDeficitMemory += paymentExchange.takeCharge();
            retainPositiveRefill(plan.feasible() ? plan : MissingMaterialExpansion.terminalResult(plan));
            // A second paid witness cannot replace the first on its own.
            // The original physical check and strict box improvement authorize it.
            if (!plan.feasible()) outcomes.improve(positiveRefillVerified, completeDomain());
        }
        paymentExchange.close();
        paymentExchange = null;
        return result != null && finishResult();
    }

    private boolean stepCountTurn(PlanningScheduler.Slice slice) {
        if (paymentExchange != null) return stepExchange();
        if (!countSearch.step(slice)) return false;
        if (countSearch.terminalLimit() != null) {
            result = limited(countSearch.terminalLimit());
            return true;
        }
        if (countSearch.paused() && packingCompletionOwner != null &&
                countSearch.activePackingCompletion() == packingCompletionOwner) {
            long left = packingCompletionUntil - budget.searchWork();
            if (left > 0) {
                countSearch.resumeBounded(left);
                return false;
            }
        }
        if (stockCountTurn) {
            stockCountWork += budget.searchWork() - stockCountStarted;
            stockCountTurn = false;
        }
        GraphPlan<K> counted = countSearch.result();
        boolean proved = countSearch.infeasible();
        // A paused branch can already hold a stock witness. Settle it before
        // spending any more service on optional repair of a paid alternative.
        if (counted == null && !proved && !paymentOffered && missingPreview && nesting == 0 &&
                graphMode == GraphMode.FULL && countSearch.paused() && exchangeable(positiveRefillVerified)) {
            paymentExchange = countSearch.exchange(positiveRefillVerified);
            if (paymentExchange != null) {
                paymentOffered = true;
                return false;
            }
        }
        budget.note("integer_counts", "witness=" + (counted != null) + "; proven_infeasible=" + proved);
        if (countSearch.paused()) {
            parkedCounts = countSearch;
            countPausedAt = frontierWork();
        }
        countSearch = null;
        if (balance != null && (counted != null || proved)) {
            balance.close();
            balance = null;
            countResumePhase = -1;
        }
        if (counted != null) {
            if (allocating != null) allocating.discard();
            allocating = null;
            beginVerifiedProposal(counted, PlanningBudget.CandidateOrigin.INTEGER_COUNTS);
            phase = 4;
        } else if (proved) {
            // This proof concerns every allowed source and the
            // captured inventory. UI preview availability cannot
            // send an already closed order back into source search.
            blockInventory();
            if (best != null && !best.missingExact().isEmpty()) candidate = best;
            beginMissingPreview();
        } else {
            if (countResumePhase >= 0) {
                phase = countResumePhase;
                countResumePhase = -1;
            } else if (countBeforeQuantity) {
                countBeforeQuantity = false;
                phase = 12;
            } else phase = allocating == null ? 0 : 6;
            if (balance == null && !allocationAttempted) scoutAllocation();
        }
        return result != null && finishResult();
    }

    private boolean stepConflict() {
        if (!explaining.step()) return false;
        sourceCore = explaining.result();
        if (proofs.rootBlocked()) blockInventory();
        explaining.close();
        explaining = null;
        afterSolve();
        return result != null && finishResult();
    }

    private boolean stepAllocationScout() {
        // Pass the turn back once the executable prefix has been explored
        // and a region or deferred proof is waiting. A region finishing one
        // step earlier must not make the proof wait for a full DFS scout.
        boolean waiting = solving != null || allocationResumePhase == 12;
        boolean active = !waiting || !allocating.readyForCountSearch();
        if (allocating.verifying() || active && frontierWork() - allocationScoutStarted < allocationScoutAllowance) {
            if (!allocating.step()) return false;
            var allocated = allocating.result();
            allocating = null;
            if (allocated != null) {
                budget.note("allocation_scout", "witness; work=" + (frontierWork() - allocationScoutStarted));
                beginVerifiedProposal(allocated, PlanningBudget.CandidateOrigin.ALLOCATION);
                phase = 4;
                return false;
            }
        }
        budget.note("allocation_scout", "handoff; work=" + (frontierWork() - allocationScoutStarted) + "; frontier_retained=" + (allocating != null));
        phase = allocationResumePhase == 6 && allocating == null ? 0 : allocationResumePhase;
        return result != null && finishResult();
    }

    private boolean stepPhase(PlanningScheduler.Slice slice) {
        switch (phase) {
            case 0 -> { return selectSourceBranch(); }
            case 1 -> { return compileSourceBranch(slice); }
            case 35 -> { return selectSupply(); }
            case 2 -> { return solveSourceBranch(); }
            case 30 -> { return priceSourceBranch(); }
            case 3 -> { return stepBootstrapCandidate(slice); }
            case 4 -> { return verifyCandidate(); }
            case 5 -> { return stepSourceAlternatives(); }
            case 6 -> { return stepAllocationTurn(); }
            case 9 -> { return assessShortage(); }
            case 10 -> { return verifyShortage(); }
            case 11 -> { return assessMissingInputs(); }
            case 12 -> { return stepQuantityBounds(); }
            case 14 -> { return stepCountTurn(slice); }
            case 15 -> startCountSearch();
            case 16 -> { return stepConflict(); }
            case 17 -> { if (!stepSeedOptimization()) return false; }
            case 18 -> { return stepAllocationScout(); }
            case 19 -> { if (!stepStockView()) return false; }
            case 20 -> { if (!stepOutputView()) return false; }
            case 21 -> { if (!stepMissingExpansion()) return false; }
            case 22 -> selectMissingPreview();
            case 23 -> stepCountDemand();
            case 24 -> stepCyclicStockCounts();
            case 26 -> stepSharedCounts();
            case 27 -> stepPositiveRefill();
            case 28 -> stepFlowReplay();
            case 29, 33 -> stepSeries();
            case 34 -> { return stepOpening(); }
            case 31, 32 -> stepBalance();
            default -> {
                return true;
            }
        }
        return result != null && finishResult();
    }

    private boolean stepReuseVerification() {
        if (!reuseVerification.step()) return false;
        GraphPlan<K> reused = reuseVerification.result();
        reuseVerification.close();
        reuseVerification = null;
        if (reused != null) {
            result = approve(reused);
            budget.phase(PlanningBudget.Phase.COMPLETE);
            phase = 8;
        }
        return true;
    }

    private void stepDomainPreparation() {
        if (domainCompilation == null) domainCompilation = compiler.beginDomain(target, amount, stock, external, requiredSeeds, forceCraft, graphMode, budget);
        if (!domainCompilation.step()) return;
        compiler = domainCompilation.result();
        // Its retained domain/index reservation lives until this solve closes.
        domainPrepared = true;
        var hint = domainCompilation.unitFlowHint();
        if (hint == null || !missingPreview && !hint.missing().isEmpty()) return;
        // Only the filtered concrete catalog may supply the physical bindings.
        // Counts are already in transfer order. Ordinary assembly still derives
        // the prefix, actual shortfall and target obligation independently.
        var bindings = new LinkedHashMap<String, GraphRecipe<K>>();
        for (var recipe : compiler.catalog()) {
            budget.compilationCheck();
            if (!excluded.contains(recipe.id()) && hint.counts().containsKey(recipe.id()))
                bindings.put(recipe.id(), recipe);
        }
        if (bindings.size() != hint.counts().size()) return;
        var batches = new ArrayList<PlanStep>();
        for (var entry : hint.counts().entrySet()) {
            budget.compilationCheck();
            batches.add(PlanStep.batch(entry.getKey(), entry.getValue()));
        }
        flowStart = budget.searchTicks();
        flowAllowance = Math.min(32_768, budget.remainingWork() / 4);
        if (flowAllowance < 1024) return;
        try {
            flowAssembly = new AllocationSearch.Candidate<>(new PlanStep.Sequence(batches), bindings,
                    target, amount, stock, requiredSeeds, external, preserve, forceCraft, true, budget, started, graphMode);
            phase = 28;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            discardFlowReplay();
        }
    }

    // A balanced execution can be payable before the selected cycle has
    // priced parallel startup copies. Publish that execution immediately.
    // Reuse the region and bootstrap passes for one optional improvement,
    // with no shortage search or new source frontier on the incumbent.
    private void acceptCountPlan(GraphPlan<K> plan, PlanningBudget.CandidateOrigin origin) {
        candidate = approve(plan);
        candidateOrigin = origin;
        if (graphMode == GraphMode.FULL && preserve && amount > 1 && catalystPolicy.parallelism() > 1 &&
                nesting == 0 && excluded.isEmpty() && !plan.initialExact().isEmpty()) {
            waves = new CatalystWaves<>(graph, compiler, plan, stock, external, catalystPolicy, budget);
            phase = 2;
            return;
        }
        beginVerification(origin);
        phase = 4;
    }

    private void releaseWaves() {
        if (waves != null) waves.close();
        waves = null;
    }

    private boolean increasesParallelism() {
        if (!candidate.feasible()) return false;
        for (var seed : verified.seeds().entrySet()) {
            budget.check();
            if (candidate.seeds().getOrDefault(seed.getKey(), 0L) < seed.getValue()) return false;
        }
        for (var seed : candidate.seeds().entrySet()) {
            budget.check();
            var used = verified.initialExact().get(seed.getKey());
            if (used == null) continue;
            if (used.compareTo(BigInteger.valueOf(seed.getValue())) <= 0 &&
                    seed.getValue() > verified.seeds().getOrDefault(seed.getKey(), 0L)) return true;
            // Extra copies of a returned tool are working stock. They allow
            // wider dispatch without increasing the mandatory return floor.
            // A larger serial prefix alone is not evidence of parallelism.
            if (sourceFold != null && sourceFold.word() == candidate.steps() &&
                    verified.seeds().containsKey(seed.getKey())) {
                var opening = candidate.initialExact().getOrDefault(seed.getKey(), BigInteger.ZERO);
                var flow = sourceFold.summary();
                if (opening.compareTo(used) > 0 && opening.compareTo(flow.required(seed.getKey())) > 0 &&
                        flow.delta(seed.getKey()).signum() >= 0) return true;
            }
        }
        return false;
    }

    private boolean acceptVerified() {
        releaseWaves();
        result = verified;
        discardQuantityAnalysis();
        budget.phase(PlanningBudget.Phase.COMPLETE);
        phase = 8;
        return finishResult();
    }

    private void solveRegions() {
        solving = new GraphSolve<>(graph, target, amount, stock, external, requiredSeeds, preserve, forceCraft, budget, started, catalystPolicy, stock, graphMode)
                .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded)
                .program(compiler.demandProgram(graph, budget));
        phase = 2;
    }

    private boolean returnCandidate(GraphRecipe<K> recipe) {
        if (recipe.inputs().size() != 1 || recipe.outputs().size() != 2) return false;
        budget.compilationCheck();
        var inputs = compiler.producers(recipe.inputs().keySet().iterator().next());
        if (inputs.size() != 1) return false;
        var source = inputs.get(0);
        return source.inputs().size() == 1 && source.outputs().size() == 1 &&
                recipe.outputs().containsKey(source.inputs().keySet().iterator().next());
    }

    private boolean startCoupledCounts() {
        // A selection composed of unary transfers can close a cycle even
        // when the complete domain has an independent way to feed it.
        boolean unitCoProducts = !graph.recipes().values().stream().allMatch(r -> r.outputs().size() == 1)
                && graph.recipes().values().stream().noneMatch(r -> r.outputs().size() > 1 &&
                        r.outputs().values().stream().anyMatch(n -> n > 1));
        if (unitCoProducts) {
            // A unit return can hide the only recycle route behind a
            // competing, separately produced input. A second copy of the
            // same co-production, or a returned tool with no net gain,
            // gives no reason to delay the first regional schedule.
            for (K key : graph.selected().keySet()) {
                var alternatives = compiler.producers(key);
                if (alternatives.size() < 2) continue;
                int available = 0;
                boolean separate = false;
                for (var recipe : alternatives) {
                    budget.compilationCheck();
                    if (RecipeCountModel.change(recipe, key) <= 0) continue;
                    separate |= recipe.outputs().size() == 1;
                    if (++available > 1 && separate) {
                        if (!startBalance(31)) return false;
                        if (!supplyTried) startSupplySearch(true);
                        return true;
                    }
                }
            }
            return false;
        }
        return graph.selected().keySet().stream().anyMatch(k -> compiler.producers(k).size() > 1) &&
                startBalance(31);
    }

    private boolean startBalance(int step) {
        if (graphMode != GraphMode.FULL || nesting != 0 || !forceCraft || !requiredSeeds.isEmpty() ||
                !excluded.isEmpty()) return false;
        balancePending = true;
        // Inspect the integer floors once per order. Multiple small
        // components can be coupled through a shared resource, so use
        // the size of their reachable union, not the largest cycle.
        if (!supplyTried && graph != null && graph.recipes().size() > 192 &&
                graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic)) startSupplySearch(false);
        phase = step;
        return true;
    }

    private void startSupplySearch(boolean splitOnly) {
        supplyTried = true;
        if (budget.remainingWork() / 8 < 32_768 || external.contains(target)) return;
        balanceStart = -1;
        supplySearch = new CountSupplySearch<>(compiler, target, amount, stock, external, preserve, budget, started);
        if (splitOnly) supplySearch.preferSplit();
    }

    private void takeSupplyCharge() {
        supplyBytes += supplySearch.takeCharge();
        supplyFold = supplySearch.fold();
    }

    // Only the unrestricted root balance search owns this slot. The original
    // inventory proof and the checked, terminal-only payment are independent
    // events. Neither requires the optional pricing pass to finish.
    private GraphPlan<K> supplyResult() {
        var proposal = supplySearch.result();
        if (supplySearch.checkedOptions(proposal)) alternativesVerified = proposal;
        // The certificate covers the original quantity model even when
        // the split arm has no publishable bill, or its bill is deferred.
        if (supplySearch.blocked() && (proposal == null || !proposal.feasible())) blockInventory();
        return proposal;
    }

    private void collectSupplyResult() {
        var proposal = supplyResult();
        if (proposal != null && (proposal.feasible() || missingPreview) &&
                (verified == null || !verified.feasible() && proposal.feasible())) {
            takeSupplyCharge();
            if (proposal.feasible()) approve(proposal);
            else {
                var bill = MissingMaterialExpansion.terminalResult(proposal);
                if (Boolean.TRUE.equals(quantityBlocked)) approve(bill);
                else if (positiveRefillVerified == null) retainPositiveRefill(bill);
            }
        }
        supplySearch.close();
        supplySearch = null;
    }

    private boolean offeredOpening;

    private void stepSupplySearch() {
        if (!supplySearch.step() && (missingPreview || !supplySearch.blocked())) {
            // The price and balance passes can outlive the first fully
            // checked bill. Publish that word now, without claiming that
            // a purchase is necessary or that the active view is complete.
            if (missingPreview && !offeredOpening && supplySearch.result() != null) {
                offeredOpening = true;
                var paid = supplySearch.result();
                if (latest().plan() == null && PlanRetention.preview(paid) && !targetStockRebaseRequired(paid)) {
                    long bytes = supplySearch.takeOpeningCharge();
                    if (bytes > 0) {
                        supplyBytes += bytes;
                        admitBill(MissingMaterialExpansion.terminalResult(paid.restrictedChoice()));
                    }
                }
            }
            return;
        }
        cyclicStockTried |= supplySearch.fundedStockTried();
        var proposal = supplyResult();
        boolean blocked = supplySearch.blocked(), tight = supplySearch.tight();
        boolean finalBill = supplySearch.acceptsBill();
        if (blocked) tryStockFirst = false;
        boolean tightTransfer = supplySearch.tightTransfer();
        if (proposal != null && (proposal.feasible() || missingPreview)) takeSupplyCharge();
        supplySearch.close();
        supplySearch = null;
        boolean funded = proposal != null && proposal.feasible();
        if (funded || blocked && (!missingPreview || proposal != null && finalBill)) {
            balancePending = false;
            if (balance != null) { balance.close(); balance = null; }
            if (phase == 31) firstGraphWork = frontierWork() - firstGraphStarted;
            if (funded) {
                acceptCountPlan(proposal, PlanningBudget.CandidateOrigin.INTEGER_COUNTS);
            } else {
                // Before the first region neither the proof nor the firing
                // vector consulted the catalyst policy. Keep the minimal
                // seed refinement that would otherwise run on the last trial.
                if (requestTrial && phase == 31 && best == null && missingPreview) {
                    independentSupply = true;
                }
                if (tight) terminalMinimum = proposal;
                else if (tightTransfer) {
                    returnMinimum = proposal;
                    retainSourceTrade();
                }
                candidate = proposal;
                if (missingPreview) approve(proposal);
                beginMissingPreview();
            }
            return;
        }
        // Failing to exclude a zero-purchase execution keeps the funded
        // portfolio alive. The replayed alternative is only a conditional bill.
        if (proposal != null && missingPreview && positiveRefillVerified == null)
            retainPositiveRefill(MissingMaterialExpansion.terminalResult(proposal));
        if (!balancePending && balance == null) resumeAfterBalance();
    }

    private void resumeAfterBalance() {
        if (phase == 31) {
            solveRegions();
            // A selected region can consume the entire request budget
            // while another source is already payable from stock.
            if (tryStockFirst) scoutAllocation();
        } else if (balanceBeforeRouting && series != null) phase = 29;
        else afterSeries();
    }

    // A minimum joint purchase can use more of a particular input.
    // Replay the original route independently before offering it.
    private void retainSourceTrade() {
        if (candidate != null && !candidate.missingExact().isEmpty()) displacedSource = candidate;
    }

    private boolean advanceBalance() {
        if (supplySearch == null) return balance.step();
        var previous = budget.parked(supplySearch);
        try { return balance.step(); }
        finally { budget.parked(previous); }
    }

    private void stepBalance() {
        // Try integer views before a stalled pivot restart or a paired
        // demand fallback. Keep the current rows and local service clock.
        if (balance != null && balance.preferCounts() && !balance.checking() && supplySearch == null &&
                !countAttempted && !quantityDeferred && !external.contains(target)) {
            countResumePhase = phase;
            startCountSearch();
            return;
        }
        if (supplySearch != null) {
            // Preserve the direct trial's continuation. Do not charge the
            // integer preflight to its head start or interrupt short checks.
            if (balanceStart < 0 && supplySearch.preferBalance()) balanceStart = frontierWork();
            if (balanceStart < 0 || !balancePending && (balance == null ||
                    frontierWork() - balanceStart >= 256L * graph.recipes().size() && !balance.checking())) {
                stepSupplySearch();
                return;
            }
        }
        if (balancePending) {
            balancePending = false;
            balance = new BalanceTrial<>(compiler, target, amount, stock, external, preserve, missingPreview, budget, started);
        }
        GraphPlan<K> plan = null;
        try {
            if (!advanceBalance()) {
                // The first source selection may be a tiny DAG that omits
                // an entire feedback route. Count only reachable recipes
                // already observed on this order, not the network catalog.
                if (!supplyTried && balance.discoveredRecipes() > 192)
                    startSupplySearch(false);
                // A balanced vector may spend the final return before it
                // exists. Preserve this scan and try an inventory split only
                // after a repeated stall or a rejected physical order.
                else if (!supplyTried && balance.hasAlternatives() && balance.delayedOrder())
                    startSupplySearch(true);
                return;
            }
            plan = balance.result();
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
        }
        // Give the direct route the first opportunity on small models.
        // A failed balance with alternative producers can still have a
        // complete split at the integer price. An unpriced alternative
        // here must not preempt the ordinary preview portfolio.
        boolean tight = balance.tight();
        boolean joint = balance.jointBill();
        boolean split = plan == null && !supplyTried && balance.hasAlternatives();
        tryStockFirst = plan == null && phase == 31 && !allocationAttempted &&
                balance.stockSearchUseful();
        if (plan != null && !plan.feasible()) receiveShortage(plan, balance.assembly(), false);
        balance.close();
        balance = null;
        if (split) startSupplySearch(true);
        if (plan == null) {
            if (supplySearch == null) resumeAfterBalance();
            return;
        }
        if (supplySearch != null) { supplySearch.close(); supplySearch = null; }
        if (phase == 31) firstGraphWork = frontierWork() - firstGraphStarted;
        if (plan.feasible()) {
            acceptCountPlan(plan, PlanningBudget.CandidateOrigin.ALLOCATION);
        } else {
            budget.note("quantity", tight ? "balanced batches meet terminal price bounds" :
                    "positive terminal price bound; verified conditional schedule");
            if (joint) retainSourceTrade();
            candidate = plan;
            if (tight) terminalMinimum = plan;
            beginMissingPreview();
        }
    }

    /** The shortage proof and a usable bill are different facts. A
     * private return pool can require a starter even if it has a producer.
     * Its cycle annotation is optional and cannot be inferred here. */
    private void receiveShortage(GraphPlan<K> plan, AllocationSearch.Candidate<K> assembly, boolean returnPool) {
        blockInventory();
        if (!missingPreview || verified != null && verified.feasible() ||
                !assembly.checkedBill(plan, compiler, stock, external) ||
                !returnPool && !assembly.terminalDeficits()) return;
        var bill = assembly.terminalDeficits() ? MissingMaterialExpansion.terminalResult(plan) : plan;
        if (verified != null && productionApproved(verified) && refillBoundaryReady(verified))
            bill = PlanRetention.interruptedRefill(bill, verified, budget);
        approve(bill);
        admitBill(bill);
        refillBoundaryPending = false;
    }

    // A complete physical bill is useful while stock-only search continues.
    // A failed packing heuristic does not close the original inventory.
    private void collectSeriesBill() {
        if (!missingPreview || !series.directBill()) return;
        var previous = positiveRefillVerified;
        var offer = MissingMaterialExpansion.terminalResult(series.result());
        if (previous != null) {
            if (refillChoice != previous || !PlanRetention.preview(previous) ||
                    !previous.alternatives().isEmpty() && !alternativesApproved(previous)) return;
            // A verified one-unit purchase can lead the comparison without
            // implying that a different material is more expensive. Keep
            // the earlier word live until the metered frontier decides.
            offer = offer.restrictedChoice();
            var lead = PlanRetention.unitBill(offer) && !PlanRetention.unitBill(previous) ? offer : previous;
            seriesBills = RefillPublication.merge(previous, offer, lead, budget);
        }
        refillDeficitMemory += series.takeWitnessBytes();
        if (seriesBills == null) retainPositiveRefill(offer);
        else publishSeriesBills();
        positiveRefillTried = true;
    }

    private void publishSeriesBills() {
        var bill = seriesBills.result();
        if (PlanRetention.sameArchive(bill, positiveRefillVerified)) return;
        alternativesVerified = bill;
        retainPositiveRefill(bill);
        outcomes.selectArchive(positiveRefillVerified, completeDomain());
    }

    private void stepSeries() {
        GraphPlan<K> proposal = null;
        boolean minimal = false;
        try {
            if (!series.step()) {
                // A failed greedy scan can still be followed by the joint
                // balance trial. Retain the optional repair as continuation.
                if (phase == 29 && !balanceBeforeRouting && series.deferredRouting()) {
                    balanceBeforeRouting = true;
                    startBalance(32);
                }
                return;
            }
            proposal = series.result();
            minimal = series.minimumShortfall();
            if (!minimal) collectSeriesBill();
            if (seriesBills != null) {
                if (!seriesBills.step()) return;
                publishSeriesBills();
                seriesBills.close();
                seriesBills = null;
            }
            if (phase != 33 && !minimal && proposal != null && !proposal.missingExact().isEmpty()) {
                if (seriesComparison == null) seriesComparison = new RefillFrontier.Comparison<>(proposal, candidate, budget);
                if (!seriesComparison.step()) return;
                if (seriesComparison.improvesMissing()) candidate = proposal;
            }
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
        }
        seriesComparison = null;
        if (minimal) receiveShortage(proposal, series.assembly(), series.hasReturns());
        boolean returned = series.hasReturns();
        terminalLots |= series.packing();
        if (series.mandatoryDebits()) mandatoryShipment = proposal;
        series.close();
        series = null;
        if (proposal != null && proposal.feasible()) {
            acceptCountPlan(proposal, PlanningBudget.CandidateOrigin.ALLOCATION);
            return;
        }
        if (minimal) {
            budget.note("quantity", "series minimum exceeds opening stock");
            candidate = proposal;
            if (returned) returnMinimum = proposal;
            else terminalMinimum = proposal;
            beginMissingPreview();
            return;
        }
        if (phase == 33) {
            if (!startCoupledCounts()) solveRegions();
            return;
        }
        // The pooled single-output cover has first refusal on a DAG.
        // Unselected suppliers can still hide coupled co-products.
        if (terminalLots || balanceBeforeRouting || !startBalance(32)) afterSeries();
    }

    private void afterSeries() {
        if (!stockViewTried && !stock.isEmpty() && !cheapCountView() && startStockView()) return;
        afterSolve();
    }

    private void stepFlowReplay() {
        try {
            if (PlanningBudget.units(budget.searchTicks() - flowStart) >= flowAllowance) { discardFlowReplay(); return; }
            if (flowReplay == null) {
                if (!flowAssembly.step()) return;
                var plan = flowAssembly.plan;
                if (plan == null || !plan.missingExact().equals(domainCompilation.unitFlowHint().missing())) {
                    discardFlowReplay();
                    return;
                }
                flowReplay = new RefillWitnessCheck<>(compiler, stock, external, requiredSeeds, excluded, forceCraft, budget);
                // A funded preview remains a conditional bill. Only a true
                // zero-refill execution may update first-accepted timings.
                if (plan.feasible()) flowObservation = budget.observeCandidate(PlanningBudget.CandidateOrigin.ALLOCATION);
            }
            long work = flowObservation == null ? 0 : budget.threadTicks();
            long nanos = flowObservation == null ? 0 : System.nanoTime();
            try (var cost = budget.trace(PlanningCostTrace.Origin.ALLOCATION, PlanningCostTrace.Stage.VERIFY)) {
                if (!flowReplay.step(flowAssembly.plan)) return;
            } finally {
                if (flowObservation != null) flowObservation.visit(work, nanos);
            }
            if (flowObservation != null) {
                flowObservation.finish(flowReplay.accepted() ? PlanningBudget.CandidateOutcome.ACCEPTED :
                        PlanningBudget.CandidateOutcome.REJECTED);
                flowObservation = null;
            }
            if (flowReplay.accepted()) {
                result = approve(flowAssembly.plan);
                budget.note("acyclic_unit_flow", "verified; missing_keys=" + result.missingExact().size());
                budget.phase(PlanningBudget.Phase.COMPLETE);
            }
            discardFlowReplay();
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            discardFlowReplay();
        }
    }

    private void discardFlowReplay() {
        if (flowObservation != null) flowObservation.finish(PlanningBudget.CandidateOutcome.INCONCLUSIVE);
        flowObservation = null;
        if (flowReplay != null) flowReplay.reset();
        flowReplay = null;
        if (flowAssembly != null) flowAssembly.close();
        flowAssembly = null;
        if (phase == 28) phase = result == null ? 0 : 8;
    }

    // A conditional word may have paid for exactly this opening and
    // bill before seed optimization. A second verified program can add
    // an explicit return guarantee without changing a single withdrawal.
    // Keep the new program, not a certificate on the old program.
    private GraphPlan<K> seedReceipt;

    private <V> boolean samePayment(Map<K, V> left, Map<K, V> right) {
        if (left == right) return true;
        if (left.size() != right.size()) return false;
        for (var entry : left.entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (!entry.getValue().equals(right.get(entry.getKey()))) return false;
        }
        return true;
    }

    private void publishSeedWinner(GraphPlan<K> winner) {
        if (!productionApproved(winner) && !seedOptimization.productionVerifiedResult(winner)) return;
        if (PlanRetention.sameWitness(seedReceipt, winner) &&
                PlanRetention.strongerSeedEvidence(winner, refillChoice)) {
            refillChoice = winner.alternatives().isEmpty() ? winner : winner.withAlternatives(List.of());
            outcomes.improve(refillChoice, completeDomain());
        }
        // A seed improvement may add a nondominated alternative while
        // leaving the primary untouched. Preserve this entire checked prefix
        // before a later expansion, cancellation or archive merge can fail.
        if (seedEntryApproved && !winner.alternatives().isEmpty() && publishable(winner) &&
                winner.alternatives().stream().allMatch(this::publishable)) {
            var status = winner.feasible() ? PlanRetention.interruptedStatus(winner) : GraphPlan.Result.INCOMPLETE_MODEL;
            outcomes.selectArchive(winner.reportedInDomain(status, winner.searchNodes(), winner.planningNanos()), completeDomain());
        } else publishImprovement(winner);
    }

    // A bound belongs to one approved net-production witness, including
    // seed-proof metadata copies. It cannot follow a new order, binding or bill.
    private boolean verifiedMinimum(GraphPlan<K> bound, GraphPlan<K> plan) {
        return PlanRetention.sameWitness(bound, plan) && plan.netProductionVerified() && productionApproved(plan);
    }

    private boolean publishable(GraphPlan<K> plan) {
        return plan.feasible() || missingPreview && refillBoundaryReady(plan) &&
                (verifiedMinimum(returnMinimum, plan) || !MissingMaterialExpansion.hasProducibleMissing(compiler, plan));
    }

    private void publishImprovement(GraphPlan<K> plan) {
        if (publishable(plan)) publishTrial(plan);
    }

    // A local improvement need not beat the request's incumbent. Only
    // the primary of a trial has been checked here. Preserve incomparable
    // choices until the owning frontier finishes its metered comparison.
    private void publishTrial(GraphPlan<K> plan) {
        var previous = latest().plan();
        if (plan.feasible() || !PlanRetention.preview(refillChoice) ||
                !PlanRetention.preview(previous) || PlanRetention.sameWitness(previous, plan)) {
            outcomes.improve(plan, completeDomain());
            return;
        }
        if (!plan.alternatives().isEmpty()) plan = plan.withAlternatives(List.of());
        if (!plan.conditionalPreview())
            plan = plan.reportedInDomain(GraphPlan.Result.INCOMPLETE_MODEL, plan.searchNodes(), plan.planningNanos());
        // Publish a strict reduction as soon as the relation is known. The
        // owner's resumable merge still owns longer bills and alternatives.
        var selected = previous.alternatives().isEmpty() && previous.conditionalPreview() &&
                RefillFrontier.strictReduction(plan, previous, budget) ? plan : combineBills(previous, plan);
        outcomes.selectArchive(selected, completeDomain());
    }

    private GraphPlan<K> combineBills(GraphPlan<K> saved, GraphPlan<K> next) {
        var winner = PlanRetention.interruptedRefill(saved, next, budget);
        return RefillPublication.interrupted(winner, winner == saved ? next : saved, budget);
    }

    private GraphPlan<K> takeSeedWinner() {
        var winner = seedOptimization.result();
        // Entry, changed primary and alternative words have separate proofs.
        if (productionApproved(winner) || seedOptimization.productionVerifiedResult(winner)) {
            // The seed archive admits only physically checked replacements.
            // Demotion is safe only when its starting archive was approved too.
            if (seedEntryApproved) alternativesVerified = winner;
            approve(winner);
        }
        seedOptimization.close();
        seedOptimization = null;
        seedReceipt = null;
        return winner;
    }

    private boolean stepSeedOptimization() {
        if (!seedOptimization.step()) return false;
        result = takeSeedWinner();
        if (expandMissing(result)) { result = null; return false; }
        if (missingPreview) result = MissingMaterialExpansion.terminalResult(result);
        discardQuantityAnalysis();
        budget.phase(PlanningBudget.Phase.COMPLETE);
        phase = 8;
        return true;
    }

    private boolean stepStockView() {
        if (!stockView.step()) return false;
        if (stockView.confirmedInfeasible()) {
            blockInventory();
            stockView.close();
            stockView = null;
            if (best != null && !best.missingExact().isEmpty()) candidate = best;
            beginMissingPreview();
            return true;
        }
        var proposal = stockView.result();
        if (stockView.paused()) stockPausedAt = frontierWork();
        else if (proposal == null) {
            stockView.close();
            stockView = null;
        }
        if (proposal != null) {
            stockInterruptedCandidate = candidate;
            stockInterruptedOrigin = candidateOrigin;
            validatingStockProposal = true;
            if (stockView.verifiedSupport() == proposal) {
                beginVerifiedProposal(proposal, PlanningBudget.CandidateOrigin.SUPPORT_NEIGHBORHOOD);
            } else {
                candidate = proposal;
                beginVerification(PlanningBudget.CandidateOrigin.STOCK_VIEW);
            }
            phase = 4;
        } else if (stockResumePhase >= 0) {
            phase = stockResumePhase;
            stockResumePhase = -1;
        } else afterSolve();
        return true;
    }

    private boolean stepOutputView() {
        if (!outputView.step()) return false;
        var proposal = outputView.result();
        outputView.close();
        outputView = null;
        if (proposal != null) {
            beginVerifiedProposal(proposal, PlanningBudget.CandidateOrigin.SOURCE_GRAPH);
            phase = 4;
        } else afterSolve();
        return true;
    }

    /** The goal builder differs only by refusing stored target stock. No
     * rebasing is needed when that stock is absent or the complete frontier
     * has no target startup requirement. Archives are checked by the resumable
     * normalizer rather than scanned at a publication limit. */
    private boolean targetStockRebaseRequired(GraphPlan<K> plan) {
        return plan != null && forceCraft && !external.contains(target) && PlanningInventory.exactAmount(stock, target).signum() > 0 &&
                (plan.initialExact().getOrDefault(target, BigInteger.ZERO).signum() > 0 || !plan.alternatives().isEmpty());
    }

    private void publishExpansion(GraphPlan<K> plan) {
        if (!missingExpansion.productionVerifiedResult(plan) ||
                missingExpansionRequiresDeficits && targetStockRebaseRequired(plan)) return;
        if (plan.feasible() || missingPreview && PlanRetention.preview(plan)) publishTrial(plan);
    }

    private boolean stepMissingExpansion() {
        if (missingDeficits == null) {
            // When there is a competing bill, describe the winner. A view
            // computed for a different execution word cannot be transplanted.
            if (deferRefillView || refillChoice != null || displacedSource != null)
                missingExpansion.deferDiagnostics();
            if (!missingExpansion.step()) return false;
            var completed = missingExpansion.result();
            if (completed == null) {
                // This grouped word exceeds the representable loan. Keep
                // any verified earlier invoice or existing stock proof.
                result = interrupted(GraphPlan.Result.AMOUNT_LIMIT);
                return true;
            }
            if (missingExpansionRequiresDeficits && targetStockRebaseRequired(completed))
                missingDeficits = new RefillDeficitNormalization<>(completed, stock, external, false, budget)
                        .recheckOptions(new RefillWitnessCheck<>(compiler, stock, external, requiredSeeds, excluded, forceCraft, budget));
            else {
                result = completed;
                if (missingExpansion.checkedOptions(completed)) alternativesVerified = completed;
            }
        }
        if (missingDeficits != null) {
            if (!missingDeficits.step()) return false;
            result = alternativesVerified = missingDeficits.result();
            refillDeficitMemory += missingDeficits.takeResultCharge();
            missingDeficits.close(); missingDeficits = null;
            // Keep the imported physical word's builder charged until close.
            missingExpansionRetained = missingExpansion;
        }
        if (result != null) refillBoundaryPending = false;
        if (missingExpansion.productionVerifiedResult(result)) {
            productionVerified = result;
            admitBill(result);
        }
        if (result != null && !result.missingExact().isEmpty()) {
            if (refillView != null) refillView.close();
            refillView = missingExpansion.takeDiagnostics();
        }
        if (missingExpansion != missingExpansionRetained) missingExpansion.close();
        missingExpansion = null;
        discardQuantityAnalysis();
        phase = 8;
        return true;
    }

    /** Shared coproducts need joint counts; the graph remains the ordinary DAG. */
    private boolean startSharedCounts(GraphPlan<K> plan, int resume) {
        if (sharedCountsTried || graph == null || graph.recipes().size() < 2 || graph.recipes().size() > 8192 ||
                budget.remainingWork() < 98_304 || !productionApproved(plan) ||
                graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic)) return false;
        if (!plan.feasible()) publishImprovement(plan);
        sharedCountsTried = true;
        sharedCountsResume = resume; sharedCountsBase = plan;
        sharedCountsRecipes = graph.recipes().values().iterator();
        sharedCountsModelBytes = 4096L + 256L * graph.recipes().size();
        sharedCountsRemaining = Math.min(8192, budget.remainingWork() / 8);
        phase = 26;
        return true;
    }

    private void stepSharedCounts() {
        if (sharedCountsComparison != null) {
            if (!sharedCountsComparison.step()) return;
            boolean accept = sharedCountsComparison.leftDominates() || sharedCountsComparison.improvesMissing();
            if (sharedCountsResume == 10 && accept && !sharedCountsComparison.leftDominates() &&
                    refillChoice == null && !sharedCountsBase.missingExact().isEmpty())
                refillChoice = sharedCountsBase;
            var proposal = sharedCountsProposal;
            finishSharedCounts();
            if (accept) {
                if (verifying != null) verifying.close(); verifying = null;
                publishImprovement(proposal);
                if (sharedCountsResume == 4) beginVerifiedProposal(proposal, PlanningBudget.CandidateOrigin.INTEGER_COUNTS);
                else { best = proposal; approve(proposal); verifyMissing(); }
                budget.note("shared_counts", "componentwise_improvement");
            }
            return;
        }
        if (sharedCounts != null) {
            if (!sharedCounts.step()) return;
            sharedCountsProposal = sharedCounts.result();
            refillDeficitMemory += sharedCounts.takeResultCharge();
            sharedCounts.close(); sharedCounts = null;
            if (sharedCountsProposal == null) { finishSharedCounts(); return; }
            // An original, fully funded witness beats every projected bill.
            // Comparing bill quality may itself exhaust the remaining slice.
            if (sharedCountsProposal.feasible() && (verified == null || !verified.feasible()))
                approve(sharedCountsProposal);
            sharedCountsComparison = new RefillFrontier.Comparison<>(sharedCountsProposal, sharedCountsBase, budget);
            return;
        }
        // This bounded discovery only reads selected DAG outputs and terminal
        // inputs. It does not inspect original cycles or infer startup reserves.
        for (int operation = 0; operation < 32; operation++) {
            if (sharedCountsRemaining-- <= 0) { finishSharedCounts(); return; }
            budget.check();
            if (sharedCountsInitial == null) {
                if (sharedCountsPorts != null && sharedCountsPorts.hasNext()) {
                    K key = sharedCountsPorts.next();
                    sharedCountsModelBytes += 128;
                    if (sharedCountsOutputs.contains(key)) sharedCountsShared = true;
                    else {
                        if (!budget.tryReserve(96)) { finishSharedCounts(); return; }
                        sharedCountsMemory += 96; sharedCountsOutputs.add(key);
                    }
                } else if (sharedCountsRecipes.hasNext()) sharedCountsPorts = sharedCountsRecipes.next().executionOutputs().keySet().iterator();
                else {
                    if (!sharedCountsShared) { finishSharedCounts(); return; }
                    sharedCountsInitial = sharedCountsBase.initialExact().keySet().iterator();
                    sharedCountsOutputs.clear(); budget.release(sharedCountsMemory); sharedCountsMemory = 0;
                }
            } else if (sharedCountsInitial.hasNext()) {
                K key = sharedCountsInitial.next();
                if (compiler.producers(key).isEmpty() && !external.contains(key)) {
                    if (!budget.tryReserve(96)) { finishSharedCounts(); return; }
                    sharedCountsMemory += 96; sharedCountsTerminals.add(key);
                }
            } else {
                if (sharedCountsTerminals.isEmpty()) { finishSharedCounts(); return; }
                // Joint allocation owns only the selected ordinary recipes.
                // Full-catalog cycle alternatives remain in the normal solver.
                if (!budget.tryReserve(sharedCountsModelBytes)) { finishSharedCounts(); return; }
                sharedCountsMemory += sharedCountsModelBytes;
                var selected = new GraphCompiler<>(List.copyOf(graph.recipes().values()), compiler.mode(), compiler.verificationCatalog());
                sharedCounts = new RefillTerminalSearch<>(selected, sharedCountsBase, stock, external,
                        Set.copyOf(sharedCountsTerminals), excluded, forceCraft, budget,
                        Math.min(65_536, budget.remainingWork() / 3)).requestedSeeds(requiredSeeds);
                return;
            }
        }
    }

    private void finishSharedCounts() {
        if (sharedCounts != null) sharedCounts.close(); sharedCounts = null;
        sharedCountsComparison = null; sharedCountsProposal = null; sharedCountsBase = null;
        sharedCountsRecipes = null; sharedCountsPorts = sharedCountsInitial = null;
        sharedCountsOutputs.clear(); sharedCountsTerminals.clear();
        budget.release(sharedCountsMemory); sharedCountsMemory = 0;
        phase = sharedCountsResume;
    }

    /** The accepted primary for this exact contract, before optional
     * improvements. Local bounds and unverified search proposals stay here. */
    private GraphPlan<K> approve(GraphPlan<K> plan) {
        verified = productionVerified = plan;
        // A funded word can still require rebasing or terminal expansion.
        // Bills are admitted separately after those checks.
        if (plan.feasible()) outcomes.witness(plan, completeDomain());
        return plan;
    }

    private void admitBill(GraphPlan<K> plan) {
        if (!missingPreview || !PlanRetention.preview(plan)) return;
        if (!plan.alternatives().isEmpty() && alternativesApproved(plan) &&
                (latest().plan() == null || PlanRetention.sameWitness(latest().plan(), plan))) {
            outcomes.selectArchive(plan, false);
        } else outcomes.witness(plan, completeDomain());
    }

    boolean checkingWord() { return phase == 4 && validationPending; }

    GraphPlan<K> verifiedWord() {
        return verified != null && verified.feasible() && productionApproved(verified) ? verified : null;
    }

    private boolean productionApproved(GraphPlan<K> plan) {
        return PlanRetention.sameWitness(productionVerified, plan);
    }

    private boolean alternativesApproved(GraphPlan<K> plan) {
        if (refillPublication != null && plan == refillPublication.result()) return true;
        return PlanRetention.sameArchive(alternativesVerified, plan) ||
                PlanRetention.sameArchive(positiveOptionsApproved, plan);
    }

    private boolean conditionalRefillMayReplace(GraphPlan<K> plan) {
        return switch (plan.result()) {
            // Proving that the order needs supplies does not invalidate a paid
            // execution against those supplies. Only the completed primary
            // inventory model may lift its conditional status.
            case INFEASIBLE -> missingPreview && originalProofComplete() && PlanRetention.preview(positiveRefillVerified);
            case UNKNOWN, INCOMPLETE_MODEL, TIMEOUT, SEARCH_LIMIT, MEMORY_LIMIT, GRAPH_LIMIT, QUEUE_LIMIT, AMOUNT_LIMIT -> true;
            default -> false;
        };
    }

    private boolean refillBoundaryReady(GraphPlan<K> plan) {
        return !refillBoundaryPending || plan.feasible() || plan == positiveRefillVerified;
    }

    private GraphPlan<K> retainWitness(GraphPlan<K> terminal) {
        if (terminal.feasible() || !terminal.missingExact().isEmpty() || !conditionalRefillMayReplace(terminal))
            return terminal;
        if (verified != null && productionApproved(verified) && refillBoundaryReady(verified)) return verified;
        if (positiveRefillVerified != null) return productionVerified = positiveRefillVerified;
        return terminal;
    }

    private boolean needsProductionProof(GraphPlan<K> plan) {
        return forceCraft && (plan.feasible() || !plan.missingExact().isEmpty());
    }

    /** Delivery funded by supplied target stock is not a manufacturing witness.
     * Optional material choices carry the same full request obligations. */
    private boolean finishResult() {
        if (display == null) {
            if (!selectFinalResult()) return false;
            admitBill(result);
            if (deferRefillView || refillView == null || !PlanRetention.preview(result)) return true;
            display = refillView.select(result);
        }
        if (!display.step()) return false;
        collectDisplay();
        return true;
    }

    private void collectDisplay() {
        // The choice and all options were committed before labeling began.
        result = approve(alternativesVerified = display.result());
        display.close();
        display = null;
        refillView.close();
        refillView = null;
    }

    private boolean selectFinalResult() {
        if (refillPublication == null) {
            if (!verifyFinalProduction()) return false;
            if (result.feasible() || result.missingExact().isEmpty()) return true;
            // Relabelling this exact verified bill after a stock proof
            // creates no new binding or alternative to replay.
            if (refillChoice != null && !PlanRetention.sameArchive(refillChoice, result) && result != positiveRefillVerified) {
                refillPublication = new RefillPublication<>(refillChoice, result, budget).preferTerminal(compiler);
                // Publishing an early invoice cannot give it permanent priority
                // over an attained bound on a different set of terminals.
                if (verifiedMinimum(terminalMinimum, result) || verifiedMinimum(returnMinimum, result))
                    refillPublication.preferProposal();
            } else if (displacedSource != null && result.alternatives().isEmpty())
                refillPublication = new RefillPublication<>(result, displacedSource, budget).terminalTrade();
            else return true;
            refillPublication.recheck(new RefillWitnessCheck<>(compiler, stock, external, requiredSeeds, excluded, forceCraft, budget));
        }
        boolean complete = refillPublication.step();
        // The new prefix and the previous, fully verified archive have
        // distinct receipts. Do not revoke either one during a rebuild.
        var committed = refillPublication.result();
        if (refillChoice != committed && (complete || !PlanRetention.sameWitness(refillChoice, committed) ||
                committed.alternatives().size() > refillChoice.alternatives().size())) {
            refillChoice = committed;
            if (committed.feasible() || missingPreview) outcomes.selectArchive(committed, false);
        }
        if (!complete) return false;
        alternativesVerified = refillChoice;
        closeRefillPublication();
        result = approve(refillChoice);
        return true;
    }

    private void closeRefillPublication() {
        displacedSource = null;
        if (refillPublication != null) refillPublication.close();
        refillPublication = null;
    }

    private boolean verifyFinalProduction() {
        result = retainWitness(result);
        if (!needsProductionProof(result)) return true;
        if (finalProductionPlan == null) {
            if (productionApproved(result) && (result.alternatives().isEmpty() || alternativesApproved(result))) return true;
            finalProductionPlan = result;
            finalPrimaryDone = productionApproved(result);
            finalAlternativeIndex = 0;
            finalSeedsChecked = false; finalMandatorySeeds = null;
            finalApprovedAlternatives = new ArrayList<>();
            if (finalPrimaryDone) approve(result.withAlternatives(List.of()));
        }
        if (finalPrimaryDone && finalAlternativeIndex == finalProductionPlan.alternatives().size()) {
            result = verified.withAlternatives(finalApprovedAlternatives);
            approve(alternativesVerified = result);
            finalProductionPlan = null; finalApprovedAlternatives = null;
            return true;
        }
        var subject = finalPrimaryDone ? finalProductionPlan.alternatives().get(finalAlternativeIndex) : finalProductionPlan;
        if (!subject.target().equals(target) || subject.amount() != amount || subject.preserveSeeds() != preserve ||
                !needsProductionProof(subject)) return rejectFinalSubject("request_scope");
        if (!finalSeedsChecked) {
            if (finalMandatorySeeds == null) finalMandatorySeeds = requiredSeeds.entrySet().iterator();
            for (int inspected = 0; inspected < 32 && finalMandatorySeeds.hasNext(); inspected++) {
                budget.check();
                var seed = finalMandatorySeeds.next();
                if (subject.seeds().getOrDefault(seed.getKey(), 0L) < seed.getValue())
                    return rejectFinalSubject("mandatory_seed");
            }
            if (finalMandatorySeeds.hasNext()) return false;
            finalMandatorySeeds = null; finalSeedsChecked = true;
        }
        if (finalVerification == null) {
            finalVerification = verifyWithAssembly(subject.fundedForVerification());
        }
        try {
            if (!finalVerification.step()) return false;
        } catch (IllegalArgumentException invalid) {
            if (!finalPrimaryDone) throw invalid;
            finalVerification.close(); finalVerification = null;
            return rejectFinalSubject("physical_verification");
        }
        if (finalProductionProof == null) finalProductionProof = new ForceCraftProof<>(subject, finalVerification, requiredSeeds, budget);
        if (!finalProductionProof.step()) return false;
        boolean productive = finalProductionProof.proved();
        var outcome = finalProductionProof.outcome();
        if (productive && finalVerification.verifiedDelta(target).compareTo(BigInteger.valueOf(amount)) >= 0)
            subject.markNetProductionVerified(finalVerification);
        finalProductionProof.close(); finalProductionProof = null;
        finalVerification.close(); finalVerification = null;
        if (!finalPrimaryDone) {
            if (!productive) return rejectFinalSubject(outcome.toString());
            // The main manufacturing word is already safe even when optional
            // alternative validation reaches the remaining budget boundary.
            approve(subject.withAlternatives(List.of()));
            admitBill(verified);
            finalPrimaryDone = true;
            finalSeedsChecked = false;
        } else {
            if (productive) {
                finalApprovedAlternatives.add(subject.withAlternatives(List.of()));
                if ((verified.feasible() || missingPreview) && refillBoundaryReady(verified))
                    outcomes.selectArchive(verified.withAlternatives(finalApprovedAlternatives), false);
            } else budget.note("force_craft", "alternative_rejected; reason=" + outcome);
            finalAlternativeIndex++;
            finalSeedsChecked = false;
        }
        return false;
    }

    private boolean rejectFinalSubject(String reason) {
        budget.note("force_craft", (finalPrimaryDone ? "alternative_rejected; reason=" : "final_refill_rejected; reason=") + reason);
        finalMandatorySeeds = null; finalSeedsChecked = false;
        if (finalPrimaryDone) { finalAlternativeIndex++; return false; }
        result = originalProofComplete() ? withoutMissingPreview(reason) :
                failure(graphMode == GraphMode.ACYCLIC ? GraphPlan.Result.INCOMPLETE_MODEL : GraphPlan.Result.UNKNOWN);
        finalProductionPlan = null; finalApprovedAlternatives = null;
        result = retainWitness(result);
        return true;
    }

    // Keep these cold preview phases out of the coordinator's hot method. Its
    // bytecode must stay small enough for ordinary JVM compilation policies.
    private void selectMissingPreview() {
        if (previewSelection != null) {
            if (!previewSelection.step()) return;
            best = previewSelection.result();
            previewSelection = null;
        }
        // Comparison never makes a preview executable. The chosen word still
        // passes funded verification and base-material expansion before publication.
        verifyMissing();
    }

    private void beginVerification(PlanningBudget.CandidateOrigin origin) {
        if (candidate != mandatoryShipment) mandatoryShipment = null;
        candidateOrigin = origin;
        if (validationPending) throw new IllegalStateException("Previous candidate has no validation outcome");
        validationPending = true;
        // A recursively manufactured seed is not the requested final witness.
        candidateObservation = nesting == 0 ? budget.observeCandidate(origin) : null;
        budget.note("candidate", "proposed; origin=" + origin);
        long work = candidateObservation == null ? 0 : budget.threadTicks();
        long nanos = candidateObservation == null ? 0 : System.nanoTime();
        try (var costs = budget.trace(nesting == 0 ? PlanningCostTrace.Origin.valueOf(origin.name()) : null,
                PlanningCostTrace.Stage.VERIFY)) {
            verifying = verifyWithAssembly(candidate);
        } finally {
            if (candidateObservation != null) candidateObservation.visit(work, nanos);
        }
    }

    /** These internal producers already checked the original request's funded
     * word, seed obligations and forced production. Retain their incumbent
     * before releasing the producer's slot: a deadline during the coordinator's
     * repeated verification cannot erase it. Ordinary source/stock-view
     * proposals still require that verification before becoming incumbents. */
    private void beginVerifiedProposal(GraphPlan<K> proposal, PlanningBudget.CandidateOrigin origin) {
        candidate = proposal;
        if (proposal.feasible() && proposal.missingExact().isEmpty()) approve(proposal);
        beginVerification(origin);
    }

    private PlanningCostTrace.Origin costOrigin() {
        return switch (phase) {
            case 0, 1, 2, 5, 16, 30, 35 -> PlanningCostTrace.Origin.SOURCE_GRAPH;
            case 3 -> bootstrap == null ? PlanningCostTrace.Origin.SOURCE_GRAPH : PlanningCostTrace.Origin.BOOTSTRAP;
            case 4 -> PlanningCostTrace.Origin.valueOf(candidateOrigin.name());
            case 6, 13, 18, 29, 31, 32, 33, 34 -> PlanningCostTrace.Origin.ALLOCATION;
            case 14, 23 -> PlanningCostTrace.Origin.INTEGER_COUNTS;
            case 17 -> PlanningCostTrace.Origin.SEED_OPTIMIZATION;
            case 19 -> PlanningCostTrace.Origin.STOCK_VIEW;
            default -> PlanningCostTrace.Origin.COORDINATOR;
        };
    }

    private void retireStockFrontier() {
        stockView.close();
        stockView = null;
        budget.note("stock_view", "released_for_final_validation; memory_pressure");
    }

    private void finishObservation(PlanningBudget.CandidateOutcome outcome) {
        if (validationPending) budget.note("candidate", "outcome=" + outcome + "; origin=" + candidateOrigin);
        validationPending = false;
        if (candidateObservation != null) candidateObservation.finish(outcome);
        candidateObservation = null;
    }

    private void beginAllocationTurn() {
        allocationAfterSources = sourceAttempts + 8;
        // Stock views and proof/count strategies may interrupt this turn. They
        // consume the shared request budget, not the paused allocator's quota.
        // Otherwise a long interruption repeatedly hands back an unadvanced
        // frontier before it can admit the complete count model.
        allocationTurnStarted = allocating.searchWork();
        allocationTurnAllowance = Math.min(1_048_576, budget.remainingWork() / 8);
        phase = 6;
    }

    /** The request's search clock is shared by the owner and competing
     * frontiers. Compilation can yield a slice without buying or expiring
     * a search grant. Keep this rare handoff outside the hot loop. */
    private void updatePackingCompletion() {
        if (packingCompletionOwner != null && (budget.searchWork() >= packingCompletionUntil ||
                packingCompletionOwner.expandedCompletionWork() == 0 ||
                (countSearch == null || !countSearch.ownsPackingCompletion(packingCompletionOwner)) &&
                (parkedCounts == null || !parkedCounts.ownsPackingCompletion(packingCompletionOwner)))) {
            if (countSearch != null) countSearch.clearPackingCompletion();
            if (parkedCounts != null) parkedCounts.clearPackingCompletion();
            packingCompletionOwner = null;
            packingCompletionUntil = 0;
        }
        if (!packingCompletionAttempted &&
                (phase == 14 || parkedCounts != null && (phase == 0 || phase == 5 || phase == 6 || phase == 9 || phase == 19)) &&
                (terminalLots || budget.searchWork() >= 16_777_216)) {
            var retained = phase == 14 ? countSearch : parkedCounts;
            var owner = retained.activePackingCompletion();
            if (owner != null) {
                packingCompletionAttempted = true;
                long remaining = budget.remainingWork();
                long grant = Math.min(owner.expandedCompletionWork(), Math.min(8_388_608, remaining - remaining / 8));
                long until = owner.completionDeadline(grant);
                if (grant > 0 && retained.preferPackingCompletion(owner, until)) {
                    packingCompletionOwner = owner;
                    packingCompletionUntil = until;
                    if (stockCountTurn) {
                        stockCountWork += budget.searchWork() - stockCountStarted;
                        stockCountTurn = false;
                    }
                    budget.note("packing_outer_completion", "grant=" + grant + "; until=" + packingCompletionUntil);
                    if (phase != 14) {
                        countResumePhase = phase;
                        countSearch = parkedCounts;
                        parkedCounts = null;
                        countSearch.resumeBounded(grant);
                        phase = 14;
                    }
                }
            }
        }
    }

    private long stockResumeWait() {
        int currentMissing = candidate == null || candidate.missingExact().isEmpty() ?
                Integer.MAX_VALUE : candidate.missingExact().size();
        // Residuals only guide scheduling. A promising ordinary route must
        // keep its turn too: unconditional aggressive tail resumption merely
        // moves starvation from stock views to the source frontier.
        int share = stockView.missingKeys() < currentMissing ? 8 : 2;
        return Math.min(1_048_576, Math.max(4096, budget.remainingWork() / share));
    }

    private void startCountSearch() { startCountSearch(0); }

    private void startCountSearch(long scoutWork) {
        if (quantityDeferred) {
            if (bootstrapTooLarge) {
                // Exact counts can avoid the oversized speculative seed and
                // exploit a common order multiplier. Keep the deferred quantity
                // analysis for fallback instead of spending it before this try.
                quantityDeferred = false;
                quantityResumePhase = 0;
                countBeforeQuantity = true;
                budget.note("quantity", "bootstrap_range_limit; exact_counts_before_relaxation");
            } else {
                resumeQuantityAnalysis(15);
                return;
            }
        }
        countAttempted = true;
        // The count strategy can transfer its immutable model and explanations
        // without rebuilding a second closure before a cheap DP/Boolean hit.
        if (proofs == null) proofs = new OrderProofs<>(null, budget);
        if (allocating != null) allocating.proofs(proofs);
        budget.note("integer_counts", "start");
        try (var costs = budget.trace(nesting == 0 ? PlanningCostTrace.Origin.INTEGER_COUNTS : null, PlanningCostTrace.Stage.PREPARE)) {
            countSearch = stockView == null ? null : stockView.takeFullSearch(compiler, target, amount, stock, requiredSeeds,
                    external, excluded, preserve, forceCraft, budget, started, proofs);
            if (countSearch == null) {
                countSearch = new IntegerCountSearch<>(compiler, target, amount, stock, requiredSeeds,
                        external, excluded, preserve, forceCraft, budget, started, proofs);
                countSearch.forward(outcomes, publicationScope());
                if (scoutWork != 0) countSearch.scout(scoutWork);
            } else {
                countSearch.forward(outcomes, publicationScope());
                if (scoutWork != 0) countSearch.boundResumedTurn(scoutWork);
            }
        }
        phase = 14;
    }

    private void scoutAllocation() {
        // An unfinished count strategy must not repeatedly regain the budget
        // before inventory search has explored its own executable prefixes.
        // Keep both frontiers; all work remains charged to the same order.
        allocationAttempted = true;
        allocating = newAllocation().proofs(proofs);
        allocationResumePhase = phase;
        allocationScoutStarted = frontierWork();
        allocationScoutAllowance = Math.min(1_048_576, budget.remainingWork() / 8);
        budget.note("allocation_scout", "start; allowance=" + allocationScoutAllowance);
        phase = 18;
    }

    private void beginMissingPreview() {
        discardQuantityAnalysis();
        countBeforeQuantity = false;
        if (allocating != null) allocating.discard();
        allocating = null;
        if (!missingPreview) {
            budget.note("missing_preview", "omitted_by_view_owner; local_proof_retained");
            // The owner interprets this local result. Do not publish a global
            // failure detail from a restricted coordinate/coverage view.
            result = failure(GraphPlan.Result.INFEASIBLE);
            return;
        }
        if (candidate != null && !candidate.missingExact().isEmpty()) {
            if (best != null && best != candidate && !best.missingExact().isEmpty())
                previewSelection = new RefillPreviewSelection<>(best, candidate, budget);
            else best = candidate;
        }
        if (best != null && !best.missingExact().isEmpty()) {
            budget.note("missing_preview", "order_proven_infeasible; reuse_solver_witness; backward_requirements");
            phase = 22;
        } else {
            refillBoundaryPending = true;
            missingExpansionRequiresDeficits = true;
            missingExpansion = MissingMaterialExpansion.fromRequest(compiler, target, amount, stock, external,
                    requiredSeeds, excluded, preserve, forceCraft, budget).refineCycles(nesting == 0 && graphMode == GraphMode.FULL).refineSources(nesting == 0).publishTo(this::publishExpansion);
            budget.note("missing_preview", "order_proven_infeasible; from_goals; backward_requirements");
            phase = 21;
        }
    }

    /** Inventory proof for exactly this compiler, independent of any
     * positive bill found while optional refill optimization runs. */
    // Terminal absence in the optimistic activation closure is a proof
    // even when the amount and ordering models ran out of space. Keep
    // their scheduling states separate from this publication predicate.
    private boolean inventoryBlocked() {
        // A covered zero-credit layer can complete before reconstructing
        // or pricing the supply witness. Neither timeout nor an empty path
        // is evidence of coverage.
        return outcomes.latest().originalInfeasible() ||
                Boolean.TRUE.equals(quantityBlocked) || Boolean.TRUE.equals(stockBlocked) ||
                proofs != null && proofs.rootBlocked() || opening != null && opening.stockExhausted();
    }

    private PlanChannel.Scope publicationScope() {
        return completeDomain() ? PlanChannel.Scope.EXACT : PlanChannel.Scope.SUBSET;
    }

    private boolean completeDomain() {
        return graphMode == GraphMode.FULL && nesting == 0 && excluded.isEmpty();
    }

    private void blockInventory() {
        quantityBlocked = true;
        if (completeDomain()) outcomes.proveOriginal();
    }

    boolean originalProofComplete() {
        return outcomes.latest().originalInfeasible() ||
                completeDomain() && inventoryBlocked() && (result == null || !result.feasible());
    }

    private GraphPlan<K> withoutMissingPreview(String detail) {
        budget.failureDetail("PROVEN_INFEASIBLE: captured inventory cannot fulfill order; MISSING_PREVIEW_UNAVAILABLE: " + detail);
        return failure(GraphPlan.Result.INFEASIBLE);
    }

    private AllocationSearch<K> newAllocation() {
        try (var costs = budget.trace(nesting == 0 ? PlanningCostTrace.Origin.ALLOCATION : null, PlanningCostTrace.Stage.PREPARE)) {
            return new AllocationSearch<>(compiler, target, amount, stock, external, requiredSeeds,
                    preserve, forceCraft, excluded, budget, started);
        }
    }

    private void ensureProofs() {
        if (proofAttempted || proofs != null && proofs.model != null) return;
        proofAttempted = true;
        var model = RecipeCountModel.forProofs(compiler, target, amount, stock, requiredSeeds, external, excluded, forceCraft, budget);
        if (model != null) {
            if (proofs == null) proofs = new OrderProofs<>(model, budget);
            else proofs.adopt(model);
        }
    }

    private boolean optimizeSeeds(GraphPlan<K> plan) {
        if (graphMode != GraphMode.FULL || seedAttempted || nesting != 0 || !preserve || plan.seeds().isEmpty()) return false;
        if (!independentSupply && catalystPolicy.parallelism() != 1) {
            if (plan.feasible()) return false;
            boolean unfundedParallelSeed = false;
            for (var entry : plan.seeds().entrySet()) {
                budget.check();
                if (entry.getValue() > requiredSeeds.getOrDefault(entry.getKey(), 0L) &&
                        plan.missingExact().containsKey(entry.getKey())) { unfundedParallelSeed = true; break; }
            }
            if (!unfundedParallelSeed) return false;
        }
        seedAttempted = true;
        seedEntryApproved = productionApproved(plan) &&
                (plan.alternatives().isEmpty() || alternativesApproved(plan));
        // A smaller seed support can require a different purchase. Preserve
        // the attained refill bound independently of that second objective.
        if (refillChoice == null && seedEntryApproved && verifiedMinimum(returnMinimum, plan))
            refillChoice = plan;
        // Compare prices once, on entry. Neither a stop handler nor
        // a publication callback may start another inventory walk.
        if (seedEntryApproved && missingPreview && PlanRetention.preview(plan) &&
                positiveRefillVerified != null && refillChoice == positiveRefillVerified &&
                refillChoice.alternatives().isEmpty() &&
                samePayment(plan.missingExact(), refillChoice.missingExact()) &&
                samePayment(plan.initialExact(), refillChoice.initialExact()) &&
                (refillChoice.seeds().isEmpty() || samePayment(plan.seeds(), refillChoice.seeds())))
            seedReceipt = plan;
        seedOptimization = new SeedPortfolio<>(compiler, plan, stock, requiredSeeds, external, excluded, forceCraft,
                budget, verifying);
        seedOptimization.publishTo(this::publishSeedWinner);
        phase = 17;
        return true;
    }

    private Map<K, Integer> assignment() {
        Map<K, Integer> result = new LinkedHashMap<>();
        graph.selected().keySet().forEach(key -> result.put(key, choices.getOrDefault(key, 0)));
        return result;
    }

    private void prepareAlternatives() {
        clearAlternativeOrder();
        if (sourceCore == null) {
            repairs = null;
            orderAlternatives();
            return;
        }
        // A solution must differ on at least one explained decision. Directly
        // revisit those levels, including lower indexed alternatives; jumping
        // only forward would silently lose valid source combinations.
        repairs = sourceCore.keySet().stream().flatMap(key -> java.util.stream.IntStream.range(0,
                (int) compiler.producers(key).stream().filter(r -> !excluded.contains(r.id())).count())
                .filter(i -> i != choices.getOrDefault(key, 0)).mapToObj(i -> {
                    budget.check();
                    return GraphSourceChoices.changed(choices, key, i);
                })).iterator();
    }

    private void orderAlternatives() {
        alternatives = graph.selected().keySet().iterator();
        if (candidate == null) return;
        boolean unresolved = candidate.missingExact().isEmpty() && unresolvedRegion != null;
        if (candidate.missingExact().isEmpty() && !unresolved) return;
        long started = budget.threadTicks();
        long allowance = Math.min(262_144, budget.remainingWork() / 16);
        long scratch = 0;
        try {
            Map<K, List<K>> consumers = new LinkedHashMap<>();
            var counts = unresolved ? null : candidate.patternTimesExact();
            for (var entry : graph.selected().entrySet()) {
                if (budget.workSince(started) >= allowance) return;
                budget.check();
                var recipe = entry.getValue();
                if (counts != null && !counts.containsKey(recipe.id())) continue;
                for (K input : recipe.inputs().keySet()) {
                    if (budget.workSince(started) >= allowance) return;
                    budget.check();
                    if (!budget.tryReserve(128)) return;
                    scratch += 128;
                    consumers.computeIfAbsent(input, key -> new ArrayList<>()).add(entry.getKey());
                }
            }
            Set<K> visited = new HashSet<>();
            Deque<K> affected = new ArrayDeque<>();
            List<K> preferred = new ArrayList<>();
            // An unknown local solve has no missing bill. Its blocked SCC is
            // still a useful repair hint: first change its selected producers
            // or the consumers that impose its demand. No source is excluded,
            // and this local failure is never installed as a negative proof.
            if (unresolved) for (var recipe : unresolvedRegion.recipes()) for (K key : recipe.outputs().keySet()) {
                if (budget.workSince(started) >= allowance) return;
                budget.check();
                if (visited.add(key)) {
                    if (!budget.tryReserve(128)) return;
                    scratch += 128;
                    affected.addLast(key);
                }
            }
            for (K key : candidate.missingExact().keySet()) {
                if (budget.workSince(started) >= allowance) return;
                budget.check();
                if (!budget.tryReserve(128)) return;
                scratch += 128;
                visited.add(key);
                affected.add(key);
            }
            while (!affected.isEmpty()) {
                if (budget.workSince(started) >= allowance) return;
                budget.check();
                K key = affected.removeFirst();
                if (graph.selected().containsKey(key) && compiler.producers(key).stream()
                        .filter(recipe -> !excluded.contains(recipe.id())).limit(2).count() > 1)
                    preferred.add(key);
                for (K output : consumers.getOrDefault(key, List.of())) {
                    if (budget.workSince(started) >= allowance) return;
                    budget.check();
                    if (visited.add(output)) {
                        if (!budget.tryReserve(128)) return;
                        scratch += 128;
                        affected.addLast(output);
                    }
                }
            }
            if (preferred.isEmpty()) return;
            long retained = 128L * graph.selected().size();
            // Ranking is optional. Retain the original traversal if its small
            // workspace or allowance cannot fit in the remaining order budget.
            if (!budget.tryReserve(retained)) return;
            alternativeMemory = retained;
            preferredAlternatives = Set.copyOf(preferred);
            // These choices go to the front of the frontier. Reverse insertion
            // keeps the nearest consumers of a deficit first, including repairs
            // to a previous repair when several source choices must change.
            Collections.reverse(preferred);
            Set<K> ordered = new LinkedHashSet<>(preferred);
            ordered.addAll(graph.selected().keySet());
            alternatives = ordered.iterator();
            // A shortage is a scheduling hint, not an infeasibility proof:
            // shared inventory and byproducts can require unrelated choices.
            budget.note("source_order", (unresolved ? "unresolved_region_related=" : "shortage_related=") + preferred.size() + "; selected=" + graph.selected().size());
        } finally {
            budget.release(scratch);
        }
    }

    private void clearAlternativeOrder() {
        alternatives = null;
        preferredAlternatives = Set.of();
        budget.release(alternativeMemory);
        alternativeMemory = 0;
    }

    /** Only an actual coproduct dependency needs ranking before the first
     * ordinary source. Independent final-output alternatives keep that turn. */
    private boolean coupledTargetSources() {
        if (nesting != 0 || !excluded.isEmpty() || compiler.producers(target).size() < 2) return false;
        long started = budget.nodes(), allowance = Math.min(8192, budget.remainingWork() / 32), memory = 0;
        var coproducts = new HashMap<K, GraphRecipe<K>>();
        try {
            for (var recipe : compiler.producers(target)) {
                if (budget.nodes() - started >= allowance) return false;
                budget.check();
                for (K output : recipe.executionOutputs().keySet()) {
                    if (budget.nodes() - started >= allowance) return false;
                    budget.check();
                    if (!output.equals(target)) {
                        if (!coproducts.containsKey(output)) {
                            if (!budget.tryReserve(96)) return false;
                            memory += 96; coproducts.put(output, recipe);
                        } else if (coproducts.get(output) != recipe) coproducts.put(output, null);
                    }
                }
            }
            if (coproducts.isEmpty()) return false;
            for (var recipe : compiler.producers(target)) for (K input : recipe.inputs().keySet()) {
                if (budget.nodes() - started >= allowance) return false;
                budget.check();
                if (coproducts.containsKey(input) && coproducts.get(input) != recipe) return true;
            }
            return false;
        } finally { budget.release(memory); }
    }

    private void scoutSources() {
        if (sourceScoutTried || nesting != 0 || !excluded.isEmpty()) return;
        sourceScoutTried = true;
        // One-at-a-time repairs can require thousands of intermediate graphs
        // when several stock-backed sources need to change together. These
        // assignments only propose candidates: the original frontier remains,
        // and every proposal uses the same cycle solve and exact verification.
        var proposals = GraphSourceScout.choices(compiler, target, stock, external, requiredSeeds.keySet(), forceCraft, budget);
        for (var proposal : proposals) queueChoice(proposal, true);
        budget.note("source_scout", "grouped_assignments=" + proposals.size());
    }

    private void queueChoice(Map<K, Integer> changed) {
        queueChoice(changed, false);
    }

    private void queueChoice(Map<K, Integer> changed, boolean preferred) {
        if (seen.contains(changed) || queued.contains(changed)) return;
        if (pending.size() >= 4096) {
            frontierTruncated = true;
            return;
        }
        var retained = GraphSourceChoices.retain(changed);
        long bytes = retained.retainedBytes();
        if (!budget.tryReserve(bytes)) {
            frontierTruncated = true;
            return;
        }
        frontierMemory += bytes;
        queued.add(retained);
        if (preferred) pending.addFirst(retained);
        else pending.addLast(retained);
    }

    private boolean retryWithTargetSeed() {
        if (graphMode != GraphMode.FULL || triedTargetSeedConsumption || !forceCraft || external.contains(target) ||
                graph == null || !GraphSolve.canUseOpening(graph, target, stock, requiredSeeds, preserve))
            return false;
        // Retain the original net-production attempt, including its bootstrap,
        // before trying a smaller productive cycle that consumes a target seed.
        // Otherwise a cheaper but unprovable gross-output candidate can hide a
        // perfectly executable net-output plan using exactly the same sources.
        triedTargetSeedConsumption = true;
        budget.note("region_solve", "retry_with_target_seed; same_sources");
        solving = new GraphSolve<>(graph, target, amount, stock, external, requiredSeeds, preserve, forceCraft, budget, started, catalystPolicy, stock, graphMode)
                .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded)
                .program(compiler.demandProgram(graph, budget))
                .allowTargetSeedConsumption(true);
        phase = 2;
        return true;
    }

    private void afterSolve() {
        // A proved original-stock cut survives an inconclusive region.
        // Do not repeat other stock-only branches before trying a bill.
        if (completeDomain() && missingPreview && Boolean.TRUE.equals(quantityBlocked) &&
                latest().plan() == null &&
                verified == null && positiveRefillVerified == null && best == null &&
                candidate.result() == GraphPlan.Result.UNKNOWN && candidate.missingExact().isEmpty()) {
            beginMissingPreview();
            return;
        }
        if (!positiveRefillTried && nesting == 0 && catalystPolicy.parallelism() == 1 && missingPreview && !candidate.feasible() &&
                !candidate.missingExact().isEmpty() && budget.remainingWork() >= 8192) {
            positiveRefillTried = true;
            positiveRefillFailure = budget.failureDetail();
            positiveRefillStarted = budget.nodes();
            positiveRefillAllowance = Math.min(8192, budget.remainingWork() / 16);
            try {
                positiveRefill = MissingMaterialExpansion.fromRequest(compiler, target, amount, stock, external,
                        requiredSeeds, excluded, preserve, forceCraft, budget).refineSources(false).refineCycles(false);
                phase = 27;
                return;
            } catch (PlanningBudget.Exhausted limit) {
                if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
                budget.failureDetail(positiveRefillFailure);
            }
        }
        if (!candidate.feasible() && !countDemandTried && graph != null &&
                graph.regions().stream().anyMatch(region -> region.cyclic() && region.recipes().size() > 192)) {
            countDemandTried = true;
            countDemand = new CountDemandSearch<>(compiler, target, amount, stock, external, requiredSeeds, excluded,
                    preserve, forceCraft, budget, started);
            phase = 23;
            return;
        }
        if (!candidate.feasible() && quantityBlocked == null && quantities == null) {
            quantities = new QuantityAnalysis<>(compiler, target, amount, stock, external, requiredSeeds, excluded, budget, forceCraft);
            phase = 12;
            return;
        }
        if (cyclicStockPending && graphMode == GraphMode.FULL) {
            cyclicStockPending = false;
            // Let the existing cheap supply bounds reject genuinely unfunded
            // requests before projecting another cyclic candidate. An
            // inconclusive/deferred analysis still leaves this proposal a turn.
            if (!candidate.feasible() && !Boolean.TRUE.equals(quantityBlocked) && !Boolean.TRUE.equals(stockBlocked)) {
                cyclicStockCounts = new CountCyclicStockSearch<>(compiler, target, amount, stock, external,
                        requiredSeeds, excluded, preserve, forceCraft, budget, started);
                phase = 24;
                return;
            }
        }
        if (!candidate.feasible() && !candidate.missingExact().isEmpty()) {
            if (Boolean.TRUE.equals(quantityBlocked)) {
                // Proof completion does not rank source words. Compare this
                // bill with the retained one before verifying/publishing it.
                beginMissingPreview();
                return;
            }
            if (stockBlocked == null) {
                // Check every allowed source before spending search on seed
                // bootstrapping. Failure in this optimistic model is a proof;
                // an arbitrary failed ordering or exhausted budget is not.
                missingAnalysis = new MissingStockAnalysis<>(compiler, target, stock, external,
                        requiredSeeds.keySet(), excluded, forceCraft, budget);
                phase = 11;
                return;
            }
            if (stockBlocked) {
                beginMissingPreview();
                return;
            }
            if (graphMode == GraphMode.FULL && !outputViewTried) {
                // A chosen parallel-seed contract already has a bootstrap
                // path and an extra-copy cap. Preserve that path instead of
                // replacing its missing seed loan by an unrelated bulk plan.
                if (candidate.seeds().entrySet().stream().allMatch(e ->
                        external.contains(e.getKey()) || e.getValue() <= stock.getOrDefault(e.getKey(), 0L)) &&
                        GraphOutputView.eligible(graph, budget)) {
                    // An acyclic or unfunded source choice has not tried a
                    // coproduct startup view. Keep it available for later SCCs.
                    outputViewTried = true;
                    outputView = new GraphOutputView<>(compiler, graph, target, amount, stock, requiredSeeds, external,
                            excluded, preserve, forceCraft, catalystPolicy, budget, started);
                    phase = 20;
                    return;
                }
            }
            if (startStockView()) return;
            // Ordinary DAG propagation already accounts for every selected
            // input. Recursively crafting its missing leaves cannot improve
            // that source selection; compile the alternatives instead.
            if (graphMode == GraphMode.FULL && graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic)) bootstrap = new Bootstrap(candidate);
        }
        if (!candidate.feasible() && candidate.missingExact().isEmpty() && startStockView()) return;
        phase = 3;
    }

    /** A conditional supply witness needs no negative inventory proof and
     * leaves the primary frontiers alive. A complete feasible word ends the
     * request just like any other verified primary witness. */
    private void stepPositiveRefill() {
        boolean done = false;
        try {
            if (positiveRefillDeficits == null) {
                done = positiveRefill.step();
                var proposal = positiveRefill.result();
                if (positiveRefill.productionVerifiedResult(proposal)) {
                    if (targetStockRebaseRequired(proposal)) {
                        positiveRefillDeficits = new RefillDeficitNormalization<>(proposal, stock, external, false, budget)
                                .recheckOptions(new RefillWitnessCheck<>(compiler, stock, external, requiredSeeds, excluded, forceCraft, budget));
                        done = false;
                    } else done = true;
                }
            } else done = positiveRefillDeficits.step();
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            done = true;
        }
        if (done || budget.nodes() - positiveRefillStarted >= positiveRefillAllowance) {
            retirePositiveRefill();
            budget.failureDetail(positiveRefillFailure);
            if (result == null) afterSolve();
        }
    }

    /** A child may already have published before its optional cleanup,
     * ranking or diagnostics stop. Do not start a new rebase at a limit. */
    private void retirePositiveRefill() {
        if (positiveRefillDeficits != null) {
            var normalized = positiveRefillDeficits.result();
            if (normalized != null) {
                refillDeficitMemory += positiveRefillDeficits.takeResultCharge();
                retainPositiveRefill(normalized);
            }
            positiveRefillDeficits.close();
            positiveRefillDeficits = null;
        } else if (positiveRefill != null) {
            var proposal = positiveRefill.result();
            if (positiveRefill.productionVerifiedResult(proposal) && !targetStockRebaseRequired(proposal))
                retainPositiveRefill(proposal);
        }
        if (positiveRefill != null && positiveRefill != positiveRefillRetained) positiveRefill.close();
        positiveRefill = null;
    }

    private void retainPositiveRefill(GraphPlan<K> normalized) {
        var previous = positiveRefillVerified;
        positiveRefillKind = normalized.result();
        positiveRefillVerified = GraphPlan.ownedRefill(normalized, normalized.steps(), normalized.recipes(),
                normalized.initialExact(), normalized.missingExact(), normalized.feasible() ?
                        GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.INCOMPLETE_MODEL, budget.nodes())
                .withMissingSourcesFrom(normalized).withAlternatives(normalized.alternatives());
        positiveOptionsApproved = alternativesApproved(normalized) || positiveRefillDeficits != null ||
                positiveRefill != null && positiveRefill.checkedOptions(normalized) ? positiveRefillVerified : null;
        if (refillChoice == null || refillChoice == previous) refillChoice = positiveRefillVerified;
        // Keep physical storage charged alongside the normalized output maps.
        if (positiveRefill != null) positiveRefillRetained = positiveRefill;
        admitBill(positiveRefillVerified);
        budget.note("positive_refill", normalized.feasible() ? "verified_feasible_witness" : "conditional_manufacturing_witness");
        if (normalized.feasible()) {
            result = verified != null && verified.feasible() && productionApproved(verified) ? verified : positiveRefillVerified;
            approve(result);
            phase = 8;
            budget.phase(PlanningBudget.Phase.COMPLETE);
        }
    }

    private void stepCountDemand() {
        if (!countDemand.step()) return;
        GraphPlan<K> proposal = countDemand.result();
        countDemand.close(); countDemand = null;
        if (proposal != null) {
            beginVerifiedProposal(proposal, PlanningBudget.CandidateOrigin.INTEGER_COUNTS);
            phase = 4;
        } else {
            // Preservation changes the accepted seed contract, not which
            // funded count strategies an ordinary crafting request can use.
            cyclicStockPending = !stock.isEmpty() && !cyclicStockTried;
            afterSolve();
        }
    }

    private void stepCyclicStockCounts() {
        if (!cyclicStockCounts.step()) return;
        GraphPlan<K> proposal = cyclicStockCounts.result();
        cyclicStockCounts.close(); cyclicStockCounts = null;
        if (proposal != null) {
            beginVerifiedProposal(proposal, PlanningBudget.CandidateOrigin.INTEGER_COUNTS);
            phase = 4;
        } else afterSolve();
    }

    private static final int COUNT_VIEW_LIMIT = 8192;

    // If even a single key overflows the count model, let a stock view
    // serve the first turn before expanding all suppliers for allocation.
    private boolean earlySupport() {
        int resume = phase;
        if (stockViewTried || stock.isEmpty() || compiler.catalog().size() <= COUNT_VIEW_LIMIT ||
                graph.selected().keySet().stream().noneMatch(k -> compiler.producers(k).size() > COUNT_VIEW_LIMIT) ||
                !startStockView()) return false;
        stockResumePhase = resume;
        return true;
    }

    private boolean cheapCountView() {
        if (cheapCountView != null) return cheapCountView;
        // Reuse the bound model's actual supported closure, rather than gate
        // on the whole catalog's size. If it cannot be built, demand views
        // keep their early turn; this is no infeasibility conclusion.
        long workspace = 524_288;
        if (!budget.tryReserve(workspace)) return cheapCountView = false;
        try {
            cheapCountView = compiler.countClosure(target, requiredSeeds.keySet(), excluded, COUNT_VIEW_LIMIT, COUNT_VIEW_LIMIT, budget) != null;
            return cheapCountView;
        } finally {
            budget.release(workspace);
        }
    }

    private boolean startStockView() {
        if (stockViewTried || stock.isEmpty() || Boolean.TRUE.equals(quantityBlocked) || Boolean.TRUE.equals(stockBlocked)) return false;
        if (needsMultipleSources) {
            stockViewDelayed = false;
            stockViewTried = true;
            budget.note("stock_view", "target_requires_multiple_producers");
            return false;
        }
        if (Boolean.TRUE.equals(cheapCountView) && sourceAttempts == 1 && !stockViewDelayed) {
            for (K key : graph.selected().keySet()) {
                budget.check();
                int alternatives = 0;
                for (var source : compiler.producers(key)) {
                    budget.check();
                    if (!excluded.contains(source.id()) && ++alternatives >= 2) {
                        stockViewDelayed = true;
                        stockDelayStarted = frontierWork();
                        stockDelayAllowance = Math.max(1, Math.min(2_097_152,
                                Math.min(Math.max(32_768, Math.min(1_048_576, firstGraphWork) * 2), budget.remainingWork() / 8)));
                        // Both timers lend ordinary sources a head start.
                        // Yield at the earlier deadline so a stock handoff
                        // cannot interrupt the ensuing count/allocation turn.
                        if (quantityDeferred)
                            stockDelayAllowance = Math.min(stockDelayAllowance,
                                    Math.max(0, quickSearchAllowance - (stockDelayStarted - quickSearchStarted)));
                        budget.note("stock_view", "ordinary_source_headstart; allowance=" + stockDelayAllowance);
                        return false;
                    }
                }
            }
        }
        stockViewDelayed = false;
        stockViewTried = true;
        stockSpareMemory = Math.min(33_554_432, budget.availableBytes() / 4);
        try (var costs = budget.trace(nesting == 0 ? PlanningCostTrace.Origin.STOCK_VIEW : null, PlanningCostTrace.Stage.PREPARE)) {
            stockView = new GraphStockViewPortfolio<>(compiler, target, amount, stock, external, requiredSeeds,
                    excluded, preserve, forceCraft, catalystPolicy, budget, started);
            stockView.forward(outcomes, publicationScope());
        }
        phase = 19;
        return true;
    }

    private long frontierWork() { return PlanningBudget.units(budget.searchTicks() - pausedSearchTicks); }

    private long stockCountCredit() {
        return stockView == null ? 0 : Math.max(0, stockView.searchWork() / 4 - stockCountWork);
    }

    private boolean optionalQuantityTurn() {
        return phase == 12 && quantities != null && quantities.sparsePotential();
    }

    private void suspendFrontierClocks(long ticks) {
        // The proof still consumes the shared request budget. It does not spend
        // a suspended bootstrap/source turn or make a parked view due again.
        // Otherwise a small optional analysis can evict a useful continuation
        // and cause many millions of units of repeated source exploration.
        pausedSearchTicks += ticks;
        if (bootstrap != null && bootstrap.seedWork != null) bootstrap.seedWork.suspendFrontierClocks(ticks);
    }

    private void resumeQuantityAnalysis(int resumePhase) {
        quantityDeferred = false;
        quantityResumePhase = resumePhase;
        budget.note("quantity", "resume_exact_analysis; quick_work=" + (frontierWork() - quickSearchStarted));
        phase = 12;
    }

    private void discardQuantityAnalysis() {
        closeActivation();
        if (quantities != null) quantities.discard();
        quantities = null;
        quantityDeferred = false;
    }

    private void releaseSourceFold() {
        if (sourceFold == null) return;
        budget.release(sourceFold.bytes());
        sourceFold = null;
    }

    private PlanVerification<K> verifyWithAssembly(GraphPlan<K> funded) {
        if (periodTrial != null && periodTrial.result() == funded)
            return new PlanVerification<>(funded, budget, periodTrial.assembly());
        if (activationAssembly != null && activationAssembly.plan == funded)
            return new PlanVerification<>(funded, budget, activationAssembly);
        if (sourceFold != null && sourceFold.word() == funded.steps())
            return sourceFold.verify(funded, budget);
        return supplyFold == null ? PlanVerification.delivery(funded, budget, forceCraft) : supplyFold.verify(funded, budget);
    }

    private void verifyMissing() {
        verifying = verifyWithAssembly(best.fundedForVerification());
        phase = 10;
    }

    // The primary price and the alternative target loan have separate
    // witnesses. Refining the loan as if it were a missing consumable
    // would reopen both objectives. Never transfer either proof.
    private boolean settledSeedTrade(GraphPlan<K> plan) {
        var loan = plan.seedOptimality();
        return seedEntryApproved && !plan.feasible() && productionApproved(plan)
                && refillChoice != null && PlanRetention.sameWitness(returnMinimum, refillChoice)
                && refillChoice.netProductionVerified() && plan.missingExact().size() == 1
                && plan.missingExact().containsKey(target) && plan.seeds().containsKey(target)
                && BigInteger.valueOf(plan.seeds().get(target)).compareTo(plan.missingExact().get(target)) >= 0
                && loan != null && loan.cardinalityProven() && loan.quantitiesParetoProven();
    }

    private boolean expandMissing(GraphPlan<K> plan) {
        if (verifiedMinimum(terminalMinimum, plan)) return false;
        if (verifiedMinimum(returnMinimum, plan) || settledSeedTrade(plan)) {
            // A returned unit has a real producer. Annotate that boundary
            // without trading a proven minimum for another supply path.
            if (verifying != null) { verifying.close(); verifying = null; }
            missingExpansion = new MissingMaterialExpansion<>(compiler, plan, stock, external,
                    excluded, forceCraft, false, budget).annotateVerified().publishTo(this::publishExpansion);
            phase = 21;
            return true;
        }
        if (!missingPreview || !MissingMaterialExpansion.needed(compiler, plan, nesting == 0)) return false;
        var known = verifying != null ? verifying.checkedFold(plan) : null;
        if (verifying != null) { verifying.close(); verifying = null; }
        refillBoundaryPending = true;
        missingExpansionRequiresDeficits = false;
        missingExpansion = new MissingMaterialExpansion<>(compiler, plan, stock, external, excluded, forceCraft, false, budget)
                .refineCycles(nesting == 0 && graphMode == GraphMode.FULL).refineSources(nesting == 0).requestedSeeds(requiredSeeds).publishTo(this::publishExpansion);
        if (productionApproved(plan) && (plan.alternatives().isEmpty() || alternativesApproved(plan)))
            missingExpansion.retainUnchanged(completeDomain() && outcomes.latest().originalInfeasible());
        if (known != null) missingExpansion.reuseSuffix(plan, known);
        budget.note("missing_expansion", "start; verified_program_retained; initial_keys=" + plan.missingExact().size());
        phase = 21;
        return true;
    }

    @Override
    public CompletableFuture<?> waitingFor() {
        if (countSearch != null) {
            var waiting = countSearch.waitingFor();
            if (waiting != null) return waiting;
        }
        if (compiling != null) {
            var waiting = compiling.waitingFor();
            if (waiting != null) return waiting;
        }
        if (bootstrap != null && bootstrap.seedWork != null) return bootstrap.seedWork.waitingFor();
        return null;
    }

    @Override
    public GraphPlan<K> result() {
        if (published != null && result == published) return published;
        if (result == null || finalProductionPlan != null || refillPublication != null || display != null || needsProductionProof(result) &&
                (!productionApproved(result) || !result.alternatives().isEmpty() && !alternativesApproved(result)))
            throw new IllegalStateException("Search is incomplete");
        return publish(publishDomainResult(result));
    }

    private GraphPlan<K> publish(GraphPlan<K> answer) {
        if (originalProofComplete()) outcomes.proveOriginal();
        result = published = outcomes.settle(answer);
        return published;
    }

    private GraphPlan<K> publishDomainResult(GraphPlan<K> plan) {
        if (!missingPreview && PlanRetention.preview(plan)) {
            var status = originalProofComplete() ? GraphPlan.Result.INFEASIBLE :
                    graphMode == GraphMode.ACYCLIC ? GraphPlan.Result.INCOMPLETE_MODEL : GraphPlan.Result.UNKNOWN;
            return emptyResult(status);
        }
        if (plan.conditionalPreview() && originalProofComplete() && PlanRetention.sameWitness(positiveRefillVerified, plan)) {
            var kind = positiveRefillKind == GraphPlan.Result.MISSING_SEED ?
                    GraphPlan.Result.MISSING_SEED : GraphPlan.Result.MISSING_INPUT;
            budget.failureDetail("PROVEN_INFEASIBLE: captured inventory cannot fulfill order; verified refill retained");
            return plan.reportedInDomain(kind, budget.nodes(), plan.planningNanos());
        }
        if (graphMode != GraphMode.ACYCLIC) {
            if (!PlanRetention.preview(plan)) return plan;
            if (inventoryBlocked() || plan.conditionalPreview() && plan.alternatives().isEmpty()) return plan;
            return plan.reportedInDomain(GraphPlan.Result.INCOMPLETE_MODEL, plan.searchNodes(), plan.planningNanos())
                    .withAlternatives(plan.alternatives().stream().map(this::publishDomainResult).toList());
        }
        if (budget.failureDetail().startsWith("PROVEN_INFEASIBLE:"))
            budget.failureDetail("RESTRICTED_PROOF_NOT_TRANSFERRED: ACYCLIC recipe domain");
        // Restrict feasibility claims, not the reason that stopped the solver.
        // The owner may receive this result through step() as well as limited().
        if (switch (plan.result()) {
            case TIMEOUT, SEARCH_LIMIT, MEMORY_LIMIT, GRAPH_LIMIT, QUEUE_LIMIT,
                    AMOUNT_LIMIT, UNSUPPORTED_PATTERN_SEMANTICS -> true;
            default -> false;
        }) return plan;
        // Publication must erase every restricted proof, including those
        // attached to alternatives. Source labels are optional UI data.
        var restricted = plan.restrictedChoice();
        if (!plan.missingExact().isEmpty()) {
            Map<K, GraphPlan.MissingSource> labels;
            try {
                labels = domainMissingSources(plan);
            } catch (RuntimeException failure) {
                PlanRetention.secondaryFailure(budget, "domain_missing_sources", failure);
                labels = Map.of();
            }
            restricted = restricted.withMissingSources(GraphPlan.MissingSource.UNASSESSED, labels);
        }
        return plan.alternatives().isEmpty() ? restricted :
                restricted.withAlternatives(plan.alternatives().stream().map(this::publishDomainResult).toList());
    }

    private Map<K, GraphPlan.MissingSource> domainMissingSources(GraphPlan<K> plan) {
        var sources = new LinkedHashMap<K, GraphPlan.MissingSource>();
        for (K key : plan.missingExact().keySet()) {
            var source = plan.missingBoundary(key).source();
            if (compiler.producers(key).isEmpty()) {
                if (compiler.verificationProducerIndexAvailable()) {
                    source = compiler.hasVerificationProducer(key) ? GraphPlan.MissingSource.EXCLUDED_SOURCES :
                            GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE;
                } else if (source == GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE) {
                    source = GraphPlan.MissingSource.UNASSESSED;
                }
            } else if (source == GraphPlan.MissingSource.UNASSESSED) {
                source = GraphPlan.MissingSource.UNEXPANDED_SOURCE;
            }
            sources.put(key, source);
        }
        return sources;
    }

    @Override
    public GraphPlan<K> limited(PlanningBudget.Exhausted limit) {
        if (published != null && result == published) return published;
        if (!registeredSearch.get()) throw new IllegalStateException("Closed graph planning work");
        budget.checkCancellation();
        stoppedBy = limit.limit();
        return interrupted(GraphPlan.Result.valueOf(limit.limit().name()));
    }

    private GraphPlan<K> approvedPrefix(GraphPlan<K> plan) {
        // The two sources of a merge may be at different validation stages.
        // Apply each scope check before joining either list.
        if (finalProductionPlan != null && finalPrimaryDone && PlanRetention.sameWitness(verified, plan))
            return plan.withAlternatives(finalApprovedAlternatives);
        if (needsProductionProof(plan) && !plan.alternatives().isEmpty() && !alternativesApproved(plan))
            return plan.withAlternatives(List.of());
        return plan;
    }

    private GraphPlan<K> interrupted(GraphPlan.Result reason) {
        return interrupted(reason, null);
    }

    private GraphPlan<K> interrupted(GraphPlan.Result reason, RuntimeException fault) {
        if (display != null) {
            collectDisplay();
            return result();
        }
        // Read-only harvesting of an already completed normalization does not
        // continue search or spend another work unit after the owner limit.
        retirePositiveRefill();
        var retained = limitedInDomain(reason);
        if (needsProductionProof(retained) && !productionApproved(retained)) {
            // An exhausted account cannot finish a new physical manufacturing
            // proof. Retain only the incumbent whose full request was checked.
            if (verified != null && productionApproved(verified) && refillBoundaryReady(verified)) retained = verified;
            else if (inventoryBlocked()) retained = withoutMissingPreview("production proof interrupted");
            else if (finalProductionPlan != null && graphMode == GraphMode.ACYCLIC)
                retained = failure(GraphPlan.Result.INCOMPLETE_MODEL);
            else retained = failure(reason);
        }
        retained = approvedPrefix(retainWitness(retained));
        if (refillChoice != null && !retained.feasible() && retained.result() != GraphPlan.Result.INFEASIBLE &&
                (PlanRetention.preview(retained) || conditionalRefillMayReplace(retained))) {
            var saved = approvedPrefix(refillChoice);
            // These receipts belong to one request, unlike comparisons
            // between catalyst policies or unapproved trial proposals.
            retained = productionVerified = PlanRetention.preview(retained) ? combineBills(saved, retained) : saved;
        }
        var answer = publishDomainResult(retained);
        var status = PlanRetention.interruptedStatus(answer);
        if (status != answer.result()) answer = answer.reportedInDomain(status, answer.searchNodes(), answer.planningNanos());
        if (fault != null && !PlanRetention.conclusive(answer) && latest().plan() == null) throw fault;
        publish(answer);
        closeRefillPublication();
        abandonFinalProduction();
        return published;
    }

    private void abandonFinalProduction() {
        if (finalProductionProof != null) finalProductionProof.close();
        finalProductionProof = null;
        if (finalVerification != null) finalVerification.close();
        finalVerification = null;
        finalProductionPlan = null; finalApprovedAlternatives = null; finalMandatorySeeds = null;
        finalSeedsChecked = false;
    }

    /** Same admission set as beginVerifiedProposal. These children already
     * checked the physical word against the original request. Never take
     * tentative source orders, raw count vectors or stock-view guesses. */
    private GraphPlan<K> paidChild() {
        GraphPlan<K> answer;
        if (reuseVerification != null && (answer = reuseVerification.result()) != null) return answer;
        if (stockView != null && (answer = stockView.verifiedSupport()) != null) return answer;
        if (allocating != null && (answer = allocating.verifiedResult()) != null) return answer;
        if (outputView != null && (answer = outputView.result()) != null) return answer;
        if (countDemand != null && (answer = countDemand.result()) != null && answer.feasible()) return answer;
        if (cyclicStockCounts != null && (answer = cyclicStockCounts.result()) != null && answer.feasible()) return answer;
        if (openingPlan != null && (answer = openingPlan.plan) != null) {
            if (answer.feasible()) return answer;
            if (opening.stockExhausted()) receiveShortage(answer, openingPlan, false);
        }
        if (balance != null && (answer = balance.result()) != null) {
            if (answer.feasible()) return answer;
            receiveShortage(answer, balance.assembly(), false);
        }
        if (series != null && (answer = series.result()) != null) {
            if (answer.feasible()) return answer;
            if (series.minimumShortfall()) receiveShortage(answer, series.assembly(), series.hasReturns());
            else collectSeriesBill();
        }
        return null;
    }

    private GraphPlan<K> limitedInDomain(GraphPlan.Result reason) {
        // A completed, verified refill is just as stable at the publication
        // boundary as a completed feasible plan. Do not replace it with an
        // empty failure when the owner reaches its limit before harvesting it.
        if (result != null) return result;
        if (verified == null || !verified.feasible()) {
            var paid = paidChild();
            if (paid != null) return approve(paid);
        }
        if (missingExpansion != null) {
            // A goal builder uses a target-stock-free convention internally.
            // Its raw result is never a publishable bill in this owner.
            GraphPlan<K> raw = missingExpansion.result();
            boolean requiresRebase = missingExpansionRequiresDeficits && raw != null && targetStockRebaseRequired(raw);
            GraphPlan<K> completed = requiresRebase ? missingDeficits == null ? null : missingDeficits.result() : raw;
            if (requiresRebase && completed != null) {
                refillDeficitMemory += missingDeficits.takeResultCharge();
                missingExpansionRetained = missingExpansion;
            }
            if (completed == null && !missingExpansionRequiresDeficits &&
                    productionApproved(verified) && missingExpansion.retainsTerminal(verified))
                completed = MissingMaterialExpansion.terminalResult(verified);
            if (missingExpansion.productionVerifiedResult(completed)) productionVerified = completed;
            if (completed != null && (requiresRebase || missingExpansion.checkedOptions(completed)))
                alternativesVerified = completed;
            // The witness is funded, but its displayed supply boundary has not
            // completed expansion. Do not publish a truncated intermediate bill.
            if (missingDeficits != null) { missingDeficits.close(); missingDeficits = null; }
            if (missingExpansion != missingExpansionRetained) missingExpansion.close();
            missingExpansion = null;
            if (completed != null) { refillBoundaryPending = false; return result = completed; }
            return incompleteMissingExpansion(reason);
        }
        if (seedOptimization != null) {
            GraphPlan<K> retained = takeSeedWinner();
            discardQuantityAnalysis();
            // The startup bill was admitted before seed search; only its
            // optional boundary annotation remains. Do not call it terminal.
            if (missingPreview && verifiedMinimum(returnMinimum, retained)) return retained;
            if (missingPreview && MissingMaterialExpansion.hasProducibleMissing(compiler, retained)) {
                return incompleteMissingExpansion(reason);
            }
            return missingPreview ? MissingMaterialExpansion.terminalResult(retained) : retained;
        }
        if (supplySearch != null) collectSupplyResult();
        if (countSearch == null && parkedCounts != null) {
            countSearch = parkedCounts;
            parkedCounts = null;
        }
        if (countSearch != null) {
            GraphPlan<K> counted = countSearch.result();
            if (counted != null) approve(counted);
            // A completed root proof can be harvested alongside a sibling that
            // exhausted the order budget. Retain that conclusion just as we
            // retain an already verified witness; optional recovery views never
            // enter this original-domain countSearch slot.
            if (countSearch.infeasible()) blockInventory();
            countSearch.close();
        }
        discardQuantityAnalysis();
        if (verified != null && refillBoundaryReady(verified)) return verified;
        if (inventoryBlocked()) return missingPreview ? withoutMissingPreview("preview stopped by " + reason)
                : failure(GraphPlan.Result.INFEASIBLE);
        return failure(reason);
    }

    private GraphPlan<K> incompleteMissingExpansion(GraphPlan.Result reason) {
        refillBoundaryPending = true;
        String detail = "MISSING_EXPANSION_INCOMPLETE: " + reason;
        // Only this original-domain proof slot can establish infeasibility.
        // A funded suffix, rank refusal or failed restricted view cannot.
        if (inventoryBlocked()) return withoutMissingPreview(detail);
        budget.failureDetail(detail);
        return failure(reason);
    }

    private GraphPlan<K> failure(GraphPlan.Result reason) {
        if (countSearch != null) countSearch.close();
        if (parkedCounts != null) parkedCounts.close();
        discardQuantityAnalysis();
        if (reason == GraphPlan.Result.UNKNOWN && inventoryBlocked()) {
            reason = GraphPlan.Result.INFEASIBLE;
            budget.failureDetail("PROVEN_INFEASIBLE: inventory blocked; no verified preview");
        } else if (reason == GraphPlan.Result.UNKNOWN && frontierTruncated) {
            budget.failureDetail("candidate_frontier=4096; remaining strategies exhausted");
            reason = GraphPlan.Result.SEARCH_LIMIT;
        }
        budget.note("planning_result", reason + "; phase=" + phase + "; choices=" + seen.size() + "; pending=" + pending.size() +
                "; allocation_tried=" + allocationAttempted + "; counts_tried=" + countAttempted);
        return emptyResult(reason);
    }

    // Publication can run after cleanup and must not re-enter frontier disposal.
    private GraphPlan<K> emptyResult(GraphPlan.Result reason) {
        return new GraphPlan<>(target, amount, preserve, new PlanStep.Sequence(List.of()), Map.of(), Map.of(), Map.of(), Map.of(),
                reason, budget.nodes(), System.nanoTime() - started);
    }

    @Override
    public void close() {
        outcomes.retire();
        if (paymentExchange != null) { paymentExchange.close(); paymentExchange = null; }
        packingCompletionOwner = null;
        packingCompletionUntil = 0;
        if (countDemand != null) countDemand.close();
        countDemand = null;
        if (cyclicStockCounts != null) cyclicStockCounts.close();
        cyclicStockCounts = null;
        try (var costs = budget.trace(nesting == 0 ? PlanningCostTrace.Origin.COORDINATOR : null, PlanningCostTrace.Stage.CLEANUP)) {
            closeMeasured();
        }
    }

    private void closeMeasured() {
        if (sourceBill != null) { sourceBill.reset(); sourceBill = null; }
        dropSupply();
        closeOpening();
        if (supplySearch != null) { supplySearch.close(); supplySearch = null; }
        releaseSourceFold();
        budget.release(supplyBytes); supplyBytes = 0; supplyFold = null;
        if (seriesBills != null) { seriesBills.close(); seriesBills = null; }
        if (series != null) { series.close(); series = null; }
        mandatoryShipment = null;
        if (balance != null) { balance.close(); balance = null; }
        if (prices != null) { prices.close(); prices = null; }
        if (display != null) { display.close(); display = null; }
        if (refillView != null) { refillView.close(); refillView = null; }
        discardFlowReplay();
        closeRefillPublication();
        previewSelection = null;
        finishSharedCounts();
        abandonFinalProduction();
        if (reuseVerification != null) reuseVerification.close();
        reuseVerification = null;
        if (domainCompilation != null) domainCompilation.close();
        domainCompilation = null;
        if (registeredSearch.compareAndSet(true, false)) searchOwner.searchClosed();
        finishObservation(PlanningBudget.CandidateOutcome.ABANDONED);
        budget.release(graphMemory);
        graphMemory = 0;
        graph = null;
        pending.clear();
        queued.clear();
        seen.clear();
        budget.release(frontierMemory);
        frontierMemory = 0;
        if (compiling != null) compiling.close();
        compiling = null;
        releaseWaves();
        if (solving != null) solving.close();
        solving = null;
        if (stockView != null) stockView.close();
        stockView = null;
        if (outputView != null) outputView.close();
        outputView = null;
        stockInterruptedCandidate = null;
        stockInterruptedOrigin = null;
        validatingStockProposal = false;
        if (missingAnalysis != null) missingAnalysis.close();
        missingAnalysis = null;
        if (missingDeficits != null) { missingDeficits.close(); missingDeficits = null; }
        if (positiveRefillDeficits != null) { positiveRefillDeficits.close(); positiveRefillDeficits = null; }
        if (missingExpansionRetained != null) { missingExpansionRetained.close(); missingExpansionRetained = null; }
        budget.release(refillDeficitMemory); refillDeficitMemory = 0;
        if (positiveRefill != null) positiveRefill.close();
        positiveRefill = null;
        if (positiveRefillRetained != null) positiveRefillRetained.close();
        positiveRefillRetained = null;
        if (missingExpansion != null) missingExpansion.close();
        missingExpansion = null;
        if (productionProof != null) productionProof.close();
        productionProof = null;
        clearAlternativeOrder();
        if (countSearch != null) countSearch.close();
        if (parkedCounts != null) parkedCounts.close();
        if (allocating != null) allocating.discard();
        if (bootstrap != null) bootstrap.close();
        if (verifying != null) verifying.close();
        discardQuantityAnalysis();
        if (explaining != null) explaining.close();
        explaining = null;
        if (proofs != null) proofs.close();
        proofs = null;
        if (seedOptimization != null) seedOptimization.close();
        seedOptimization = null;
    }

    /** A failed bounded sequence search does not by itself prove missing stock. */
    private boolean singleSourceBill(GraphPlan<K> plan) {
        if (plan.missingExact().isEmpty() || graph == null) return false;
        for (K key : graph.selected().keySet())
            if (compiler.producers(key).stream().filter(recipe -> !excluded.contains(recipe.id())).count() > 1) return false;
        // Unique DAG and single-recipe regions have exact quantity propagation.
        if (graph.regions().stream().allMatch(region -> !region.cyclic() || region.recipes().size() == 1)) return true;
        for (var region : graph.regions()) {
            if (!region.cyclic()) continue;
            Set<K> internal = new HashSet<>();
            region.recipes().forEach(recipe -> internal.addAll(recipe.outputs().keySet()));
            boolean needed = internal.stream().anyMatch(plan.missing()::containsKey);
            boolean canStart = region.recipes().stream().anyMatch(recipe -> recipe.inputs().entrySet().stream()
                    .filter(input -> internal.contains(input.getKey()))
                    .allMatch(input -> external.contains(input.getKey()) || stock.getOrDefault(input.getKey(), 0L) >= input.getValue()));
            // Every recipe requires an unavailable internal input, and each such
            // input has only its selected producer: no internal first step exists.
            if (needed && !canStart) return true;
        }
        return false;
    }

    private final class Bootstrap implements AutoCloseable {

        private final GraphPlan<K> original;
        private final PlanningBudget.Meter active = new PlanningBudget.Meter();
        private final Iterator<Map.Entry<K, BigInteger>> deficits;
        private final List<PlanStep> prefix = new ArrayList<>();
        private final Map<String, GraphRecipe<K>> recipes;
        private final Map<K, BigInteger> available = new LinkedHashMap<>(PlanningInventory.exactAmounts(stock));
        private GraphPlanningWork<K> seedWork;
        private SummaryComputation<K> summary;
        private Iterator<K> updating;
        private GraphSolve<K> restarted;
        private PlanAssembly<K> assembly;
        private GraphPlan<K> result;

        private Bootstrap(GraphPlan<K> original) {
            this.original = original;
            deficits = original.missingExact().entrySet().iterator();
            recipes = new LinkedHashMap<>(original.recipes());
        }

        private boolean step(PlanningScheduler.Slice slice) {
            try (var turn = active.enter(budget)) {
                return advance(slice);
            }
        }

        private boolean advance(PlanningScheduler.Slice slice) {
            budget.check();
            // A provisional ordering can ask for a large amount of a returned
            // intermediate as if it were an external seed. Do not spend the
            // whole request manufacturing that speculative prefix before the
            // allocator can construct and verify a different execution order.
            if (active.search() > 32_768L + 128L * graph.recipes().size()) {
                result = original;
                return true;
            }
            if (nesting >= 64) {
                result = original;
                return true;
            }
            if (assembly != null) {
                if (assembly.step()) result = assembly.result();
                return result != null;
            }
            if (restarted != null) {
                if (!restarted.step()) return false;
                GraphPlan<K> tail = restarted.result();
                restarted.close();
                restarted = null;
                recipes.putAll(tail.recipes());
                prefix.add(tail.steps());
                assembly = new PlanAssembly<>(target, amount, preserve, new PlanStep.Sequence(prefix), recipes,
                        tail.seeds(), stock, external, graph, budget, started, catalystPolicy, graphMode, false).startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded);
                return false;
            }
            if (summary != null) {
                if (updating == null) {
                    if (!summary.step()) return false;
                    updating = summary.result().delta().keySet().iterator();
                }
                if (updating.hasNext()) {
                    K key = updating.next();
                    BigInteger next = available.getOrDefault(key, BigInteger.ZERO).add(summary.result().delta(key));
                    if (next.signum() < 0) {
                        // This speculative prefix cannot fit the bootstrap's
                        // inventory representation. It says nothing about an
                        // interleaved count witness or another source choice.
                        budget.note("bootstrap", "prefix_inventory_out_of_range; resource=" + key + "; exact=" + next + "; continuing_other_strategies");
                        bootstrapTooLarge = true;
                        result = original;
                        return true;
                    }
                    available.put(key, next);
                } else {
                    summary.close();
                    summary = null;
                    updating = null;
                }
                return false;
            }
            if (seedWork != null) {
                if (!seedWork.stepAdmitted(slice)) return false;
                GraphPlan<K> seed = seedWork.result();
                seedWork.close();
                seedWork = null;
                if (seed.feasible()) {
                    prefix.add(seed.steps());
                    recipes.putAll(seed.recipes());
                    seed.initialExact().forEach((key, count) -> {
                        if (external.contains(key)) available.merge(key, count, BigInteger::max);
                    });
                    summary = SummaryComputation.borrowed(seed.steps(), seed.recipes(), budget);
                } else if (seed.result() == GraphPlan.Result.SEARCH_LIMIT || seed.result() == GraphPlan.Result.GRAPH_LIMIT) {
                    // A seed subproblem's local source frontier is not the
                    // order's budget. This check still propagates a genuinely
                    // exhausted cumulative budget before another strategy runs.
                    budget.check();
                    result = original;
                    return true;
                } else if (seed.result() == GraphPlan.Result.TIMEOUT || seed.result() == GraphPlan.Result.MEMORY_LIMIT) {
                    throw new PlanningBudget.Exhausted(PlanningBudget.Limit.valueOf(seed.result().name()));
                }
                return false;
            }
            if (!deficits.hasNext()) {
                if (prefix.isEmpty()) {
                    result = original;
                    return true;
                }
                if (waves != null) {
                    // Only the top-up precedes this already chosen periodic tail.
                    // A new stock search could select a different period or treat
                    // manufactured seeds as fresh inventory. Replay the exact
                    // concatenation instead; any deficit retains the paid plan.
                    prefix.add(original.steps());
                    assembly = new PlanAssembly<>(target, amount, preserve, new PlanStep.Sequence(prefix), recipes,
                            original.seeds(), stock, external, graph, budget, started, catalystPolicy, graphMode, false)
                            .startupCatalog(compiler.verificationCatalog(), excluded);
                    return false;
                }
                // Bootstrapping material is newly manufactured, not new stock that
                // grants another allowance of extra catalysts during the tail solve.
                restarted = new GraphSolve<>(graph, target, amount, PlanningInventory.exactSnapshot(available), external, requiredSeeds, preserve, forceCraft, budget, started, catalystPolicy, stock, graphMode)
                        .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded)
                        .program(compiler.demandProgram(graph, budget))
                        .allowTargetSeedConsumption(triedTargetSeedConsumption);
                return false;
            }
            var deficit = deficits.next();
            if (deficit.getValue().compareTo(ExactAmounts.LONG_MAX) > 0) {
                budget.note("bootstrap", "seed_request_out_of_range; continuing_other_strategies");
                bootstrapTooLarge = true;
                result = original;
                return true;
            }
            if (waves != null) {
                var source = waves.direct(deficit.getKey());
                if (source != null) {
                    var n = CheckedAmounts.ceilDiv(deficit.getValue(), BigInteger.valueOf(source.outputs().get(deficit.getKey())));
                    recipes.put(source.id(), source);
                    var batch = new PlanStep.Batch(source.id(), n.longValueExact());
                    prefix.add(batch);
                    summary = SummaryComputation.borrowed(batch, recipes, budget);
                    return false;
                }
            }
            var owner = graph.regions().stream().filter(region -> region.cyclic() &&
                    region.recipes().stream().anyMatch(recipe -> recipe.outputs().containsKey(deficit.getKey()))).findFirst().orElse(null);
            if (owner == null) return false;
            Set<String> banned = new HashSet<>(excluded);
            owner.recipes().forEach(recipe -> banned.add(recipe.id()));
            if (compiler.producers(deficit.getKey()).stream().noneMatch(recipe -> !banned.contains(recipe.id()))) return false;
            seedWork = new GraphPlanningWork<>(compiler, deficit.getKey(), deficit.getValue().longValueExact(), PlanningInventory.exactSnapshot(available), external, Map.of(), false, true, budget, banned, nesting + 1);
            seedWork.missingPreview(waves == null && missingPreview);
            return false;
        }

        @Override
        public void close() {
            if (seedWork != null) seedWork.close();
            seedWork = null;
            if (summary != null) summary.close();
            summary = null;
            if (restarted != null) restarted.close();
            restarted = null;
            if (assembly != null) assembly.close();
            assembly = null;
        }
    }
}
