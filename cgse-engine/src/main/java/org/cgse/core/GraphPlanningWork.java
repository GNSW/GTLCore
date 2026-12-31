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
    private boolean sharedCountsTried, sharedCountsShared;
    private int sharedCountsResume;
    private long sharedCountsMemory, sharedCountsModelBytes;
    private GraphPlan<K> sharedCountsBase, sharedCountsProposal;
    private Iterator<GraphRecipe<K>> sharedCountsRecipes;
    private Iterator<K> sharedCountsPorts, sharedCountsInitial;
    private final Set<K> sharedCountsOutputs = new HashSet<>(), sharedCountsTerminals = new LinkedHashSet<>();
    private CountFunding<K> sharedCounts;
    private RefillFrontier.Comparison<K> sharedCountsComparison;
    private final K target;
    private final PlanChannel<K> outcomes;
    private ProgramPortfolio<K> programs;
    private boolean searchDone;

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
    private SearchDispatch dispatch;
    private int stockResumePhase = -1;
    private Bootstrap bootstrap;
    private PlanVerification<K> verifying;
    private PlanningBudget.CandidateObservation candidateObservation;
    private boolean validationPending;
    private String beforeValidation;
    private CatalystWaves<K> waves;
    private PlanningBudget.CandidateOrigin candidateOrigin = PlanningBudget.CandidateOrigin.SOURCE_GRAPH;
    private ForceCraftProof<K> productionProof;
    private GraphPlan<K> productionVerified, alternativesVerified, supplyReceipt, retainedSupply, published;
    private PlanVerification<K> finalVerification;
    private ForceCraftProof<K> finalProductionProof;
    private GraphPlan<K> finalProductionPlan;
    private boolean finalPrimaryDone;
    private int finalAlternativeIndex;
    private ReceiptOptions<K> finalApprovedAlternatives;
    private Iterator<Map.Entry<K, Long>> finalMandatorySeeds;
    private boolean finalSeedsChecked;
    private AllocationSearch<K> allocating;
    private IntegerCountSearch<K> countSearch;
    private boolean terminalLots;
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
    private CountPayments<K> missingExpansion;
    private boolean refillBoundaryPending;
    private boolean deferRefillView;
    private RefillBoundaryDiagnostics.Pending<K> refillView;
    private RefillBoundaryDiagnostics<K> display;
    private RefillPreviewSelection.Display<K> selection;
    private long paidWitnessMemory;
    private CountPayments<K> positiveRefill, positiveRefillRetained;
    private GraphPlan<K> positiveRefillVerified, refillChoice;
    private GraphPlan.Result positiveRefillKind;
    private GraphPlan<K> displacedSource;
    private RefillPublication<K> refillPublication;
    private boolean positiveRefillTried;
    private QuantityAnalysis<K> quantities;
    private SupplySchedule<K> activation;
    private AllocationSearch.Candidate<K> activationAssembly;
    private boolean quantityDeferred;
    private boolean missingPreview = true;
    private boolean expandAllocations;
    private Boolean quantityBlocked;
    private boolean needsMultipleSources;
    private Boolean stockBlocked;
    private boolean allocationAttempted, countAttempted, frontierTruncated;
    private boolean bootstrapTooLarge;
    private boolean triedTargetSeedConsumption;
    private GraphSourceScout<K> sourceScout;
    private boolean sourceScoutTried;
    private InitialSources initialSources;
    private Iterator<K> alternatives;
    private GraphSourceOrder<K> alternativeOrder;
    private GraphPlan<K> candidate, best, verified, result;
    private SeriesBatchAllocation<K> series;
    private GraphPlan<K> mandatoryShipment;
    private boolean balanceBeforeRouting;
    private RefillPublication<K> seriesBills;
    private BalanceTrial<K> balance;
    private CountSupplySearch<K> supplySearch;
    private long supplyBytes;
    private PlanVerification.Fold<K> supplyFold, sourceFold;
    private boolean supplyTried, tryStockFirst;
    private TerminalPriceProof<K> prices;
    private FirstSupply<K> firstSupply;
    private RefillWitnessCheck<K> sourceBill;
    private CapturedStockFrontier<K> opening;
    private DisjointSupply<K> disjoint;
    private StockBackchain<K> backchain;
    private AllocationSearch.Candidate<K> stockAssembly;
    private long stockBytes;
    private record SuspendedSource<K>(int phase, GraphPlan<K> candidate, PlanningBudget.CandidateOrigin origin,
                                      GraphPlan<K> mandatory) {}
    private SuspendedSource<K> stockTrial;
    private AllocationSearch.Candidate<K> openingPlan;
    private long openingBytes;
    private boolean openingTried, meteredTried;
    private int openingPhase;
    private FirstProduction<K> activationCheck;
    private RegenerativePeriod<K> periodTrial;
    private GraphPlan<K> terminalMinimum, jointMinimum;
    private GraphPlan<K> returnMinimum;
    private GraphPlan<K> preferredRotation;
    private RefillFrontier.Comparison<K> seriesComparison;
    private RefillPreviewSelection<K> previewSelection;
    private int phase;
    private int sourceAttempts;
    private CountProposals<K> countDemand;
    private boolean countDemandTried, cyclicStockTried;
    private CatalystPolicy catalystPolicy = CatalystPolicy.STOCK;
    private boolean requestTrial, independentSupply;
    private PlanReuseVerification<K> reuseVerification;
    private PlanReuseVerification.Race replayRace;
    private boolean startedWork;

    private void requireConfigurable() {
        if (startedWork || phase != 0 || published != null || !registeredSearch.get())
            throw new IllegalStateException("Planning already started");
    }
    private final java.util.concurrent.atomic.AtomicBoolean registeredSearch = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Recheck one prior complete execution witness. The caller
     * must retain the actual program, not just counts; failed proposals never
     * become cached conclusions. Recipe bindings and current request obligations
     * are checked again, and an accepted plan carries no old optimality claim.
     */
    public GraphPlanningWork<K> reuseCandidate(GraphPlan<K> previous) {
        requireConfigurable();
        if (graphMode == GraphMode.ACYCLIC) return this;
        dropReplay();
        reuseVerification = previous == null ? null : new PlanReuseVerification<>(previous, compiler, target, amount,
                stock, external, requiredSeeds, preserve, forceCraft, budget, started, Set.of());
        return this;
    }

    public GraphPlanningWork<K> catalysts(CatalystPolicy policy) {
        requireConfigurable();
        catalystPolicy = graphMode == GraphMode.ACYCLIC ? CatalystPolicy.MINIMAL : policy;
        return this;
    }

    /**
     * Continue beyond representative source changes and explore integer lot
     * splits and their combinations. Uses the same work and memory account.
     * The returned archive still makes no claim of global completeness.
     */
    public GraphPlanningWork<K> exploreRefillAllocations() {
        requireConfigurable();
        expandAllocations = true;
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
                forceCraft == other.forceCraft && target.equals(other.target) &&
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

    // A shortcut to existing pricing work. Never copied into the child's
    // own proof channel or into a changed request.
    private CapturedCatalog<K>.Work receiptOwner;

    /** The immutable owner of this exact child has proved a shortage
     * on the entire captured catalogue. A binding subset cannot restore stock.
     * Only route the child into billing. Keep the certificate with its owner. */
    void refineCapturedReceipt(CapturedCatalog<K>.Work owner) {
        requireConfigurable();
        if (missingPreview && completeDomain()) receiptOwner = owner;
    }

    /** The parent may finish certifying an invoice while we are finding
     * endpoints. Re-check at ordinary transitions, without canceling a
     * running search or importing its proof into the restricted view. */
    private boolean capturedShortage() {
        return receiptOwner != null && receiptOwner.refillingSupport(this);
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
        if (amount <= 0) throw new IllegalArgumentException("Non-positive order");
        this.compiler = requestedCompiler(compiler, mode);
        this.searchOwner = compiler;
        graphMode = mode;
        if (mode == GraphMode.ACYCLIC) catalystPolicy = CatalystPolicy.MINIMAL;
        domainPrepared = mode == compiler.mode();
        this.target = target;
        this.amount = amount;
        this.outcomes = new PlanChannel<>(amount);
        this.stock = PlanningInventory.snapshot(stock);
        this.requiredSeeds = PlanningInventory.seeds(requiredSeeds);
        this.external = PlanningInventory.externalSnapshot(external, target);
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
        pending.add(Map.of());
        var order = new CapturedBounds.Order<>(target, amount, this.stock, this.external, this.requiredSeeds, forceCraft);
        outcomes.capture(CapturedProof.Subject.fixed(compiler, order, preserve, mode, true));
        budget.note("source_search", "target=" + target + "; amount=" + amount + "; sources=" + compiler.producers(target).size());
        compiler.searchOpened();
        registeredSearch.set(true);
    }

    private static <K> GraphCompiler<K> requestedCompiler(GraphCompiler<K> compiler, GraphMode mode) {
        java.util.Objects.requireNonNull(mode);
        if (mode == GraphMode.FULL && compiler.mode() != GraphMode.FULL)
            throw new IllegalArgumentException("A restricted compiler cannot recover the FULL search model");
        return compiler;
    }

    PlanningBudget ownerBudget() { return budget; }

    @Override
    public boolean advance(PlanningScheduler.Slice slice) {
        return advance(slice, slice == null);
    }

    /** Synchronous callers drive the exact same retained state machine. */
    public boolean step() { return stepAdmitted(null); }

    // A catalog has already consumed this slice's dispatch.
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
            var origin = PlanningCostTrace.Origin.COORDINATOR;
            try (var costs = budget.trace(origin, PlanningCostTrace.Stage.OTHER)) {
                while (true) {
                    boolean done;
                    // Keep shared proof caches reclaimable even while a different
                    // strategy is running. The scope follows the active worker.
                    try (var shared = proofs == null ? null : budget.retained(proofs)) {
                        done = step(slice, costs);
                    }
                    if (done) return true;
                    if (admitted || waitingFor() != null || !slice.nextUncharged()) return false;
                    if (costs != null) costs.select(origin, PlanningCostTrace.Stage.OTHER);
                }
            }
        } catch (PlanningBudget.Exhausted limit) {
            // An owner's own step may stop in a portfolio arm before drive()
            // is entered. Slice admission and child joins belong to the caller.
            if (!admitted || PlanRetention.inFlight(waitingFor())) throw limit;
            limited(limit);
            return true;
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
        if (programs != null) {
            budget.checkCancellation();
            if (!programs.primary(slice, !searchDone)) return false;
        }
        if (!searchDone) {
            try (var turn = programs == null ? null : programs.searchTurn()) {
                searchDone = drive(slice, costs);
            }
            if (published != null && published == result) return true;
            if (completeDomain() && waitingFor() == null) {
                var paid = searchDone && PlanRetention.usable(result) ? result : latest().plan();
                if (paid != null && paid.amount() == amount && (programs != null || ProgramPortfolio.applicable(paid))) {
                    if (programs == null) programs = new ProgramPortfolio<>(budget, compiler, outcomes, stock, external,
                            requiredSeeds, forceCraft, catalystPolicy, started);
                    programs.observe(paid);
                    if (searchDone) outcomes.selectArchive(programs.retained(publishDomainResult(paid)), true);
                }
            }
            if (!searchDone || programs != null && !programs.idle()) return false;
        }
        // The physical portfolio has settled. A different primary in the
        // same archive must never enqueue a second round of optimization.
        if (selection == null && missingPreview && PlanRetention.preview(result) &&
                (graphMode == GraphMode.FULL || compiler.verificationProducerIndexAvailable()) &&
                // An independently funded minimizer of the joint bill is
                // already a priced recommendation. Keep the entire archive,
                // but do not replace its leader by counting missing keys.
                !verifiedMinimum(jointMinimum, result) &&
                !result.alternatives().isEmpty() && alternativesApproved(result) &&
                (programs == null || programs.retained(result) == result))
            selection = new RefillPreviewSelection.Display<>(result, compiler, stock, budget);
        if (selection != null) {
            if (!selection.step()) return false;
            selectDisplay();
        }
        // Completion precedes any later result(), limited() or slice admission.
        result();
        return true;
    }

    private boolean drive(PlanningScheduler.Slice slice, PlanningCostTrace.Scope costs) {
        startedWork = true;
        if (reuseVerification != null && domainPrepared && result == null && waitingFor() == null) {
            if (replayRace == null && !reuseVerification.expanded()) return stepReuseVerification();
            var current = latest().plan();
            if (originalProofComplete() || current != null && current.feasible()) dropReplay();
            else {
                if (replayRace == null) replayRace = new PlanReuseVerification.Race(budget, this::dropReplay);
                return replayRace.step(this::stepReuseVerification, () -> driveSearch(slice, costs));
            }
        }
        return driveSearch(slice, costs);
    }

    private boolean driveSearch(PlanningScheduler.Slice slice, PlanningCostTrace.Scope costs) {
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
            return dispatch(slice, costs);
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() == PlanningBudget.Limit.MEMORY_LIMIT && stockTrial != null) {
                finishObservation(PlanningBudget.CandidateOutcome.INCONCLUSIVE);
                if (productionProof != null) { productionProof.close(); productionProof = null; }
                if (verifying != null) { verifying.close(); verifying = null; }
                resumeStockTrial();
                budget.failureDetail(failureBeforeStep);
                return false;
            }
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

    /** The source cursor owns its control flow. Its siblings have their own
     * search states and borrow the current worker for one resumable step.
     * No elapsed service from another cursor can expire a parked search. */
    private boolean dispatch(PlanningScheduler.Slice slice, PlanningCostTrace.Scope costs) {
        // Finished partitions must transfer their service and failures
        // before another candidate can replace the owner's control flow.
        if (disjoint != null && !disjoint.drain()) return false;
        // A child may publish an exact proof before its final owner visit.
        // Drain that handoff before testing whether stock search is blocked.
        if (countSearch != null && (countSearch.waitingFor() != null || countSearch.confirmedInfeasible())) {
            if (dispatch == null) dispatch = new SearchDispatch();
            // Only the mandatory handoff bypasses SearchDispatch.next().
            // Regular count turns already own a running integer ticket.
            long before = budget.serviceTicks();
            try {
                return dispatch.counts(slice, costs);
            } finally {
                dispatch.integer.account(budget.serviceTicks() - before);
            }
        }
        if (waves != null || phase == 4 || phase == 8 || phase == 10 ||
                phase == 3 && candidate.feasible()) return stepSource(slice, costs);
        boolean pricing = positiveRefill != null && positiveRefillVerified == null;
        // The capture may have proved a shortage since this support opened.
        // Park its stock-only turns while pricing, without importing a claim
        // into the child's evidence or skipping any completed join above.
        boolean refining = phase == 17 || inventoryBlocked() || pricingDomain() && capturedShortage();
        boolean funding = supplySearch != null && (phase == 31 || phase == 32);
        if (refining && !pricing && (!funding || balance == null)) return stepSource(slice, costs);
        boolean waitingStock = stockViewDelayed || stockView != null && phase != 19;
        // A paid word proves delivery on extra inputs, not impossibility on
        // current stock. A surviving supply cursor can also outlive the
        // balancing pass with no such word. Give the shared quantity proof
        // its ordinary ticket in both cases, without changing the phase.
        if (!refining && pricingDomain() && !waitingStock && stockResumePhase < 0 &&
                quantities == null && quantityBlocked == null && !countAttempted &&
                (balance == null || PlanRetention.preview(latest().plan()) ||
                        catalystPolicy.maxExtraCopies() == 0 && !balance.checking())) {
            beginQuantity();
            quantityDeferred = true;
        }
        if (countSearch == null && countDemand == null && allocating == null && !waitingStock &&
                !quantityDeferred && sourceScout == null && initialSources == null && !stockSupplyActive() &&
                !funding && !pricing)
            return stepSource(slice, costs);
        if (dispatch == null) dispatch = new SearchDispatch();
        return dispatch.next(slice, costs, waitingStock, funding, pricing, refining);
    }

    private boolean stepSource(PlanningScheduler.Slice slice, PlanningCostTrace.Scope costs) {
        if (costs != null) costs.select(costOrigin(),
                phase == 0 || phase == 1 ? PlanningCostTrace.Stage.PREPARE : PlanningCostTrace.Stage.SEARCH);
        if (stockView == null || phase == 19) return stepPhase(slice);
        try (var owner = budget.retained(stockView)) { return stepPhase(slice); }
    }

    private final class SearchDispatch implements PlanningBudget.Reclaimable {
        // The proposal rows and their demand workspace are speculative. Only
        // retire a parked, empty proposal on a failed mandatory reservation,
        // after reclaiming caches and checkpoints. Neither a failed attempt nor
        // eviction excludes a recipe from the full model.
        @Override public void trim(long bytes, PlanningBudget.Pressure level) {
            if (level == PlanningBudget.Pressure.RETIRE && countDemand != null && countDemand.result() == null) {
                countDemand.close();
                countDemand = null;
            }
        }

        private final AnytimeQueue queue = new AnytimeQueue(budget);
        private final AnytimeQueue.Ticket source = queue.add("source");
        private final AnytimeQueue.Ticket scout = queue.add("source assignments");
        private final AnytimeQueue.Ticket stockSupply = queue.add("stock allocation");
        private final AnytimeQueue.Ticket integer = queue.add("counts");
        private final AnytimeQueue.Ticket projection = queue.add("count proposals");
        private final AnytimeQueue.Ticket allocation = queue.add("allocation");
        private final AnytimeQueue.Ticket views = queue.add("stock");
        private final AnytimeQueue.Ticket quantity = queue.add("quantity");
        private final AnytimeQueue.Ticket funding = queue.add("terminal prices");
        private final AnytimeQueue.Ticket receipt = queue.add("purchase witness");
        private final AnytimeQueue.Ticket exchange = queue.add("receipt exchange");

        boolean next(PlanningScheduler.Slice slice, PlanningCostTrace.Scope costs, boolean waitingStock, boolean paying,
                     boolean pricing, boolean refining) {
            // No path through a final negative handoff may strand a live
            // alternative. A completed positive check is published immediately.
            boolean terminal = phase == 9 || phase == 0 && pending.isEmpty() &&
                    (allocationAttempted || best == null || singleSourceBill(best));
            source.ready(refining || !terminal && phase != 19 && (!paying || balance != null));
            receipt.ready(pricing);
            scout.ready(!refining && (sourceScout != null || initialSources != null));
            stockSupply.ready(!refining && stockSupplyActive() && graph != null);
            funding.ready(paying && (!refining || balance != null));
            integer.ready(!refining && countSearch != null);
            exchange.ready(!refining && paymentExchange != null);
            projection.ready(!refining && countDemand != null);
            allocation.ready(!refining && allocating != null);
            views.ready(!refining && (phase == 19 || waitingStock));
            quantity.ready(!refining && quantityDeferred);
            // The selected component cannot run until its opening quote
            // returns. Give that dependency the initial count preference
            // only while it is the sole remaining gate on the first bill.
            boolean firstPrice = missingPreview && paying && balance == null && phase == 31 && latest().plan() == null;
            var chosen = queue.select();
            if (chosen == null) return stepSource(slice, costs);
            try (var turn = chosen.begin();
                 var parked = countDemand == null || chosen == projection ? null : budget.retained(this)) {
                if (chosen == receipt) {
                    if (costs != null) costs.select(PlanningCostTrace.Origin.COORDINATOR, PlanningCostTrace.Stage.SEARCH);
                    stepPositiveRefill();
                    return result != null && finishResult();
                }
                if (chosen == funding) {
                    if (firstPrice) turn.focus();
                    if (costs != null) costs.select(PlanningCostTrace.Origin.INTEGER_COUNTS,
                            PlanningCostTrace.Stage.SEARCH);
                    stepSupplySearch();
                    return result != null && finishResult();
                }
                if (chosen == integer) {
                    // A bound child shares service with the catalog's own
                    // allocation search. Let it finish pricing a receipt.
                    // Extra catalysts need the source's bootstrap quote too.
                    if (!firstPrice && !stockSupplyActive() && catalystPolicy.maxExtraCopies() == 0 &&
                            !pricing && (!paying || receiptOwner == null)) turn.focus();
                    return counts(slice, costs);
                }
                if (chosen == exchange) {
                    if (costs != null) costs.select(PlanningCostTrace.Origin.INTEGER_COUNTS, PlanningCostTrace.Stage.SEARCH);
                    return stepExchange();
                }
                if (chosen == projection) {
                    if (costs != null) costs.select(PlanningCostTrace.Origin.INTEGER_COUNTS,
                            PlanningCostTrace.Stage.SEARCH);
                    stepCountDemand();
                    return false;
                }
                if (chosen == scout) {
                    if (costs != null) costs.select(PlanningCostTrace.Origin.SOURCE_GRAPH,
                            PlanningCostTrace.Stage.SEARCH);
                    if (initialSources != null) {
                        if (initialSources.step()) {
                            boolean coupled = initialSources.coupled;
                            boolean direct = initialSources.direct;
                            closeInitialSources();
                            if (coupled) scoutSources();
                            else if (direct && !countAttempted && !inventoryBlocked()) startCountSearch();
                        }
                        return false;
                    }
                    boolean complete = sourceScout.step();
                    var proposal = sourceScout.poll();
                    if (proposal != null) queueChoice(proposal, true);
                    if (complete) closeScout();
                    return false;
                }
                if (chosen == stockSupply) {
                    if (costs != null) costs.select(PlanningCostTrace.Origin.ALLOCATION, PlanningCostTrace.Stage.SEARCH);
                    stepStockSupply(slice);
                    if (stockTrial != null) turn.progress();
                    return false;
                }
                if (chosen == allocation) {
                    if (costs != null) costs.select(PlanningCostTrace.Origin.ALLOCATION,
                            PlanningCostTrace.Stage.SEARCH);
                    return stepAllocationTurn();
                }
                if (chosen == views && phase != 19) {
                    int resume = phase;
                    if (stockView == null) {
                        if (!startStockView()) { stockViewDelayed = false; return false; }
                    } else {
                        phase = 19;
                    }
                    stockResumePhase = resume;
                } else if (chosen == quantity) {
                    if (!countAttempted && (quantities.readyForHeavyAnalysis() ||
                            (phase == 31 || phase == 32) && quantities.eliminating()) &&
                            (catalystPolicy.maxExtraCopies() == 0 || candidate == null || candidate.seeds().isEmpty()))
                        startCountSearch();
                    if (costs != null) costs.select(PlanningCostTrace.Origin.COORDINATOR,
                            PlanningCostTrace.Stage.SEARCH);
                    return stepQuantityBounds();
                }
                return stepSource(slice, costs);
            }
        }

        boolean counts(PlanningScheduler.Slice slice, PlanningCostTrace.Scope costs) {
            if (costs != null) costs.select(PlanningCostTrace.Origin.INTEGER_COUNTS,
                    PlanningCostTrace.Stage.SEARCH);
            if (stockView != null) countSearch.considerExecutionScout();
            return stepCountTurn(slice);
        }
    }

    private boolean selectSourceBranch() {
        if (bootstrapTooLarge && !countAttempted) {
            budget.note("source_dispatch", "bootstrap_range_limit; trying_exact_counts");
            startCountSearch();
            return false;
        }
        if (forceCraft && !external.contains(target) &&
                compiler.producers(target).isEmpty()) {
            // No admitted recipe can manufacture the target. A shopping
            // list for it is a diagnostic only. Expanding final reserves
            // from that list could spend output that was never produced.
            budget.check();
            budget.note("target", "no_pattern; forced production unavailable; requested=" + amount);
            result = failure(graphMode == GraphMode.ACYCLIC ? GraphPlan.Result.INCOMPLETE_MODEL : GraphPlan.Result.UNKNOWN);
            return finishResult();
        }
        if (!allocationAttempted && best != null && !singleSourceBill(best)) {
            scoutAllocation();
            if (pending.isEmpty()) return false;
        }
        if (pending.isEmpty()) {
            if (best == null || best.missingExact().isEmpty()) {
                budget.failureDetail(compiler.producers(target).isEmpty() && forceCraft ?
                        "NO_TARGET_PATTERN: " + target : "NO_EXECUTABLE_WITNESS: source_choices=" + seen.size());
                result = failure(GraphPlan.Result.UNKNOWN);
                return finishResult();
            }
            if (stockBlocked == null) missingAnalysis = new MissingStockAnalysis<>(compiler, target, stock, external,
                    requiredSeeds.keySet(), Set.of(), forceCraft, budget);
            phase = 9;
            return false;
        }
        budget.check();
        choices = pending.removeFirst();
        queued.remove(choices);
        if (!seen.add(choices)) return false;
        // Requeuing the first selection can empty seen while the shared
        // coproduct scan still owns its position and scratch space.
        if (seen.size() == 1 && !sourceScoutTried && initialSources == null &&
                compiler.producers(target).size() > 1)
            initialSources = new InitialSources();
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
        graph = compiler.cachedOwned(target, requiredSeeds.keySet(), choices, Set.of(), suppliedInputs, budget);
        if (graph == null) compiling = compiler.beginStockView(target, requiredSeeds.keySet(), choices, Set.of(), suppliedInputs, budget);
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
            compiler.publishOwned(target, requiredSeeds.keySet(), choices, Set.of(), suppliedInputs, graph, budget);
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
        if (sourceAttempts == 0 && firstSupply == null && graphMode == GraphMode.FULL &&
                forceCraft && external.isEmpty() && requiredSeeds.isEmpty() &&
                compiler.catalog() == compiler.verificationCatalog()) {
            if (graph.recipes().size() == 1) {
                disjoint = DisjointSupply.begin(compiler.producers(target), target, amount, stock, budget);
                if (disjoint != null) disjoint.checkScope(compiler);
            } else if (!stock.isEmpty() && graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic))
                backchain = new StockBackchain<>(compiler, target, amount, stock, catalystPolicy, budget);
            return checkFirstSupply();
        }
        return dispatchSource();
    }

    private boolean checkFirstSupply() {
        if (!choices.isEmpty()) return dispatchSource();
        // Try a first-use cut before ranking a wide family of alternatives.
        firstSupply = FirstSupply.begin(compiler, target, stock, graph, budget);
        if (firstSupply == null) return dispatchSource();
        phase = 35;
        return false;
    }

    private boolean stockSupplyActive() {
        return disjoint != null || backchain != null || stockAssembly != null;
    }

    // This optional stock-only strategy owns neither the source cursor
    // nor the priced opening. A proposal borrows the common verifier and
    // returns the interrupted source unchanged on rejection.
    private void stepStockSupply(PlanningScheduler.Slice slice) {
        String previous = budget.failureDetail();
        try {
            if (!tryStockSupply(slice)) return;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            budget.failureDetail(previous);
            closeStockSupply();
            return;
        }
        if (disjoint != null && disjoint.exhaustedStock()) {
            budget.checkCancellation();
            closeStockSupply();
            blockInventory();
            budget.note("stock_boundary", "all physical suppliers exhaust exclusive raw inputs");
            beginMissingPreview();
            return;
        }
        if (stockAssembly == null || stockAssembly.plan == null || !stockAssembly.plan.feasible()) {
            closeStockSupply();
            return;
        }
        stockTrial = new SuspendedSource<>(phase, candidate, candidateOrigin, mandatoryShipment);
        candidate = stockAssembly.plan;
        beginVerification(PlanningBudget.CandidateOrigin.ALLOCATION);
        phase = 4;
    }

    private void resumeStockTrial() {
        phase = stockTrial.phase();
        candidate = stockTrial.candidate();
        candidateOrigin = stockTrial.origin();
        mandatoryShipment = stockTrial.mandatory();
        closeStockSupply();
    }

    // An assembled word isn't an incumbent until its first physical replay.
    // Keep its fold through that replay, including across slice boundaries.
    private void verifyOpening() {
        candidate = openingPlan.plan;
        beginVerification(PlanningBudget.CandidateOrigin.ALLOCATION);
        phase = 4;
    }

    private boolean tryStockSupply(PlanningScheduler.Slice slice) {
        if (stockAssembly == null && backchain != null) {
            if (!backchain.step()) return false;
            if (!backchain.funded()) return true;
            stockAssembly = new AllocationSearch.Candidate<>(backchain.steps(), backchain.recipes(),
                    target, amount, stock, requiredSeeds, external, preserve, forceCraft, false, budget, started, graphMode)
                    .startupCatalog(compiler.verificationCatalog(), Set.of());
        }
        if (stockAssembly == null) {
            if (!disjoint.step(slice)) return false;
            if (disjoint.exhaustedStock()) return true;
            var selection = disjoint.selection();
            disjoint.close();
            disjoint = null;
            if (selection.isEmpty()) return true;
            long bytes = 512L + 256L * selection.size();
            if (!budget.tryReserveSpare(bytes)) return true;
            stockBytes = bytes;
            var steps = new ArrayList<PlanStep>(selection.size());
            var selected = new LinkedHashMap<String, GraphRecipe<K>>();
            for (var recipe : selection) {
                budget.check();
                steps.add(new PlanStep.Batch(recipe.id(), 1));
                selected.put(recipe.id(), recipe);
            }
            stockAssembly = new AllocationSearch.Candidate<>(new PlanStep.Sequence(steps), selected,
                    target, amount, stock, requiredSeeds, external, preserve, forceCraft, false, budget, started, graphMode)
                    .startupCatalog(compiler.verificationCatalog(), Set.of());
        }
        return stockAssembly.step();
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
                graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic)) {
            if (startOpening() || startActivationCheck()) return false;
            return startCycle();
        }
        solveRegions();
        return result != null && finishResult();
    }

    private boolean startCycle() {
        if (!meteredTried && forceCraft && external.isEmpty() && requiredSeeds.isEmpty()) {
            meteredTried = true;
            opening = CapturedStockFrontier.metered(compiler, target, amount, stock, budget);
            if (opening != null) {
                openingPhase = phase;
                phase = 34;
                return false;
            }
        }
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
                !candidate.alternatives().isEmpty()) return false;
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
                sourceAttempts == 1 && forceCraft && requiredSeeds.isEmpty() && choices.isEmpty() &&
                compiler.catalog() == compiler.verificationCatalog();
        // Retain only for the immediate handoff. Alternative and refill
        // searches need their entire workspace and can replace this word.
        if (candidate.feasible() || forced && missingPreview) sourceFold = solving.retainAssembly();
        else if (waves == null && earlyBill()) {
            var fold = solving.retainAssembly();
            if (fold != null || firstSupply != null) {
                sourceBill = new RefillWitnessCheck<>(compiler, stock, external, requiredSeeds, Set.of(), forceCraft, budget);
                if (firstSupply != null) sourceBill.indexed(firstSupply.key, firstSupply.ordinal);
                if (fold != null) sourceBill.fromAssembly(candidate, fold);
            }
        }
        unresolvedRegion = solving.unresolvedRegion();
        candidateOrigin = PlanningBudget.CandidateOrigin.SOURCE_GRAPH;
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
        if (graphMode == GraphMode.FULL && sourceAttempts == 1 &&
                !candidate.missingExact().isEmpty() &&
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
        activationCheck = FirstProduction.begin(compiler, target, stock, external, Set.of(), budget);
        if (activationCheck == null) return false;
        openingPhase = phase;
        phase = 34;
        return true;
    }

    private void closeStockSupply() {
        if (disjoint != null) { disjoint.close(); disjoint = null; }
        if (backchain != null) { backchain.close(); backchain = null; }
        if (stockAssembly != null) { stockAssembly.close(); stockAssembly = null; }
        budget.release(stockBytes);
        stockBytes = 0;
        stockTrial = null;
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
        meteredTried = true;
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
            if (opening.path().isEmpty()) {
                boolean covered = opening.meteredExhausted();
                closeOpening();
                if (!covered) return true;
                // Coverage belongs to this stock layer. Keep the payment
                // continuation alive without another stock-only search.
                beginMissingPreview();
                return false;
            }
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
                    .startupCatalog(compiler.verificationCatalog(), Set.of());
        }
        if (!openingPlan.step()) return false;
        var plan = openingPlan.plan;
        if (plan != null && plan.feasible()) {
            verifyOpening();
            return true;
        }
        boolean minimum = plan != null && !plan.feasible() && opening.stockExhausted() &&
                plan.missingExact().equals(opening.refill());
        if (minimum) receiveShortage(plan, openingPlan, false);
        closeOpening();
        if (minimum) {
            budget.note("quantity", "minimum terminal debt on physical prefixes");
            candidate = terminalMinimum = plan;
            beginMissingPreview();
        }
        return true;
    }

    // A paid direct source missing a first-batch raw input cannot start
    // from stock. Give the next target binding first refusal before building
    // a whole-catalog balance. The bill remains live and the new binding
    // still gets the ordinary joint searches on failure.
    private void redirectUnfundedSource() {
        if (!forceCraft || firstSupply != null || stockSupplyActive() || graph.recipes().size() != 1 ||
                !choices.isEmpty() || !pending.isEmpty() || compiler.producers(target).size() < 2 ||
                inventoryBlocked() || capturedShortage()) return;
        var key = candidate.missingExact().keySet().iterator().next();
        var recipe = graph.selected().get(target);
        if (recipe == null || external.contains(key) || !compiler.producers(key).isEmpty() ||
                recipe.inputs().getOrDefault(key, 0L) <= stock.getOrDefault(key, 0L)) return;
        queueNextSource(target, true);
        if (!pending.isEmpty()) {
            // The predecessor stays in seen. It never qualified for the
            // first stock attempt, so retain that admission for its sibling.
            sourceAttempts = 0;
            phase = 0;
        }
    }

    private boolean priceSourceBranch() {
        if (sourceBill != null) {
            if (!sourceBill.checkOpening(candidate)) return false;
            boolean accepted = sourceBill.accepted();
            sourceBill.reset();
            sourceBill = null;
            if (accepted) {
                if (firstSupply != null) firstSupply.afterOffer(candidate);
                retainPositiveRefill(PlanRetention.terminalResult(candidate));
                redirectUnfundedSource();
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
        if (graphMode == GraphMode.FULL && sourceAttempts == 1 &&
                !candidate.feasible() &&
                graph.selected().keySet().stream().anyMatch(key -> compiler.producers(key).size() > 1) &&
                startOpening()) return false;
        if (sourceAttempts == 1 &&
                !candidate.feasible() && graph.regions().stream().noneMatch(GraphCompiler.Region::cyclic) &&
                graph.selected().keySet().stream().anyMatch(key -> compiler.producers(key).size() > 1)) {
            series = new SeriesBatchAllocation<>(compiler, target, amount, stock, requiredSeeds, external,
                    forceCraft, preserve, budget, started);
            if (missingPreview) series.allowBill();
            phase = 29;
            return false;
        }
        if (seen.size() >= 2 && !candidate.feasible() && graph.selected().keySet().stream().anyMatch(key -> compiler.producers(key).size() > 1)) {
            ensureProofs();
            if (proofs != null && proofs.model != null) {
                explaining = new SourceExplanation<>(proofs, compiler, target, requiredSeeds.keySet(), Set.of(), graph, choices, budget);
                phase = 16;
                return false;
            }
        }
        afterSolve();
        return result != null && finishResult();
    }

    private boolean stepBootstrapCandidate() {
        if (bootstrap != null) {
            if (!bootstrap.step()) return false;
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
                if (stockTrial != null) {
                    resumeStockTrial();
                    return false;
                }
                if (openingPlan != null && openingPlan.plan == candidate) closeOpening();
                if (waves != null) return acceptVerified();
                if (validatingStockProposal) {
                    if (stockView != null) stockView.feedback(feedback);
                    if (activationAssembly != null && activationAssembly.plan == candidate) closeActivation();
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
        if (stockTrial != null || openingPlan != null && openingPlan.plan == candidate) {
            if (stockTrial != null) closeStockSupply();
            else closeOpening();
            if (startWaves(candidate)) {
                verifying.close();
                verifying = null;
                return false;
            }
        }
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
        if (repairs != null) {
            budget.check();
            if (repairs.hasNext()) queueChoice(repairs.next());
            else {
                repairs = null;
                scoutSources();
                phase = 0;
            }
            return false;
        }
        if (alternativeOrder != null) {
            if (!alternativeOrder.step()) return false;
            K preferred = alternativeOrder.poll();
            if (preferred != null) {
                queueNextSource(preferred, true);
                return false;
            }
            alternativeOrder.close();
            alternativeOrder = null;
        }
        budget.check();
        if (!alternatives.hasNext()) {
            clearAlternativeOrder();
            scoutSources();
            phase = 0;
            return false;
        }
        queueNextSource(alternatives.next(), false);
        return false;
    }

    private void queueNextSource(K key, boolean preferred) {
        int next = choices.getOrDefault(key, 0) + 1;
        var sources = compiler.producers(key);
        if (next >= sources.size()) return;
        queueChoice(GraphSourceChoices.changed(choices, key, next), preferred);
    }

    private boolean stepAllocationTurn() {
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
        result = missingPreview ? PlanRetention.terminalResult(best) : best;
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
                        .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), Set.of());
            }
            if (!activationAssembly.step()) return false;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            closeActivation();
            return false;
        }
        if (activationAssembly.plan == null) { closeActivation(); return false; }
        budget.note("quantity", "activated_sources; count=" + activationAssembly.plan.recipes().size());
        if (pricingDomain()) {
            // This is still a proposal. A failed forced-production check
            // must return to the same source cursor and its previous bill.
            stockResumePhase = phase;
            saveStockProposal();
        }
        candidate = activationAssembly.plan;
        beginVerification(PlanningBudget.CandidateOrigin.ALLOCATION);
        phase = 4;
        return false;
    }

    private boolean pricingDomain() {
        return (phase == 31 || phase == 32) && (supplySearch != null || balance != null);
    }

    // A zero-credit proof must not discard the live shared-terminal
    // allocation or the positive-credit variables on the same inventory.
    private boolean pendingPrice() {
        return missingPreview && (pricingDomain() || phase == 29 && series != null);
    }

    private void beginQuantity() {
        quantities = new QuantityAnalysis<>(compiler, target, amount, stock, external, requiredSeeds, Set.of(), budget, forceCraft);
    }

    private boolean stepQuantityBounds() {
        if (activation != null) return stepActivation();
        if (!quantityDeferred && quantities.readyToShare()) {
            quantityDeferred = true;
            budget.note("quantity", "bounds_inconclusive; deferred_exact_analysis");
            afterSolve();
            return false;
        }
        boolean done = quantities.step();
        needsMultipleSources = quantities.needsMultipleSources();
        if (!done) {
            activation = quantities.takeProposal();
            return false;
        }
        if (quantities.blocked()) blockInventory();
        else if (quantityBlocked == null) quantityBlocked = false;
        budget.note("quantity", "proven_blocked=" + quantityBlocked);
        quantities = null;
        boolean deferred = quantityDeferred;
        quantityDeferred = false;
        if (quantityBlocked) {
            if (pendingPrice()) return false;
            beginMissingPreview();
        }
        else if (!deferred) afterSolve();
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
        if (!paymentExchange.step(compiler, stock, requiredSeeds, external, Set.of(), forceCraft, started)) return false;
        var plan = paymentExchange.result;
        if (plan != null && positiveRefillVerified == paymentExchange.receipt &&
                exchangeable(paymentExchange.receipt)) {
            paidWitnessMemory += paymentExchange.takeCharge();
            retainPositiveRefill(plan.feasible() ? plan : PlanRetention.terminalResult(plan));
            // A second paid witness cannot replace the first on its own.
            // The original physical check and strict box improvement authorize it.
            if (!plan.feasible()) outcomes.improve(positiveRefillVerified, completeDomain());
        }
        closeExchange();
        return result != null && finishResult();
    }

    private void closeExchange() {
        if (paymentExchange != null) {
            paymentExchange.close();
            paymentExchange = null;
        }
    }

    private boolean stepCountTurn(PlanningScheduler.Slice slice) {
        if (!countSearch.step(slice)) {
            if (!paymentOffered && missingPreview && graphMode == GraphMode.FULL &&
                    countSearch.waitingFor() == null && exchangeable(positiveRefillVerified)) {
                paymentExchange = countSearch.exchange(positiveRefillVerified);
                paymentOffered = paymentExchange != null;
            }
            return false;
        }
        // The exchange uses this search's immutable model. Its frontier
        // cannot outlive the count owner or delay a terminal handoff.
        closeExchange();
        if (countSearch.terminalLimit() != null) {
            result = limited(countSearch.terminalLimit());
            return true;
        }
        GraphPlan<K> counted = countSearch.result();
        boolean proved = countSearch.infeasible();
        budget.note("integer_counts", "witness=" + (counted != null) + "; proven_infeasible=" + proved);
        countSearch = null;
        // An unfinished stock equation has no payment columns. The
        // other cursor already owns independent credit variables.
        if (balance != null && (counted != null || proved && (!missingPreview ||
                supplySearch != null && balance.solvingStock()))) {
            balance.close();
            balance = null;
        }
        if (counted != null) {
            if (allocating != null) allocating.discard();
            allocating = null;
            acceptCountPlan(counted, PlanningBudget.CandidateOrigin.INTEGER_COUNTS);
        } else if (proved) {
            // This proof concerns every allowed source and the
            // captured inventory. UI preview availability cannot
            // send an already closed order back into source search.
            blockInventory();
            // Closing the zero-credit domain says nothing about either
            // price cursor. Their current lower bounds and trial vectors
            // remain valid under precisely the same inventory.
            if (pendingPrice()) return false;
            if (best != null && !best.missingExact().isEmpty()) candidate = best;
            beginMissingPreview();
        } else if (balance == null && !allocationAttempted) {
            scoutAllocation();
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

    private boolean stepPhase(PlanningScheduler.Slice slice) {
        switch (phase) {
            case 0 -> { return selectSourceBranch(); }
            case 1 -> { return compileSourceBranch(slice); }
            case 35 -> { return selectSupply(); }
            case 2 -> { return solveSourceBranch(); }
            case 30 -> { return priceSourceBranch(); }
            case 3 -> { return stepBootstrapCandidate(); }
            case 4 -> { return verifyCandidate(); }
            case 5 -> { return stepSourceAlternatives(); }
            case 9 -> { return assessShortage(); }
            case 10 -> { return verifyShortage(); }
            case 11 -> { return assessMissingInputs(); }
            case 12 -> { return stepQuantityBounds(); }
            case 16 -> { return stepConflict(); }
            case 17 -> { if (!stepSeedOptimization()) return false; }
            case 19 -> { if (!stepStockView()) return false; }
            case 20 -> { if (!stepOutputView()) return false; }
            case 21 -> { if (!stepMissingExpansion()) return false; }
            case 22 -> selectMissingPreview();
            case 26 -> stepSharedCounts();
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

    private void dropReplay() {
        if (reuseVerification != null) reuseVerification.close();
        reuseVerification = null;
        replayRace = null;
    }

    private boolean stepReuseVerification() {
        budget.dispatch();
        if (!reuseVerification.step()) return false;
        var reused = reuseVerification.result();
        dropReplay();
        if (reused == null) return false;
        result = approve(reused);
        budget.phase(PlanningBudget.Phase.COMPLETE);
        phase = 8;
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
        try {
            flowAssembly = new AllocationSearch.Candidate<>(hint.witness(), hint.bindings(),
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
        if (startWaves(plan)) return;
        beginVerification(origin);
        phase = 4;
    }

    private boolean startWaves(GraphPlan<K> plan) {
        if (graph != null && graphMode == GraphMode.FULL && preserve && amount > 1 && catalystPolicy.parallelism() > 1 &&
                !plan.initialExact().isEmpty()) {
            // A verified peer can win during an ordinary region or
            // bootstrap. Neither cursor describes this witness's waves.
            if (solving != null) { solving.close(); solving = null; }
            if (bootstrap != null) { bootstrap.close(); bootstrap = null; }
            waves = new CatalystWaves<>(graph, compiler, plan, stock, external, catalystPolicy, budget);
            phase = 2;
            return true;
        }
        return false;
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
        // A cyclic first selection may spend its entire visit in one
        // component. Let stock-backed competitors advance on the same
        // queue before that selection has produced a missing-input bill.
        if (graphMode == GraphMode.FULL && sourceAttempts == 1 && !stock.isEmpty() && !inventoryBlocked() &&
                graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic) &&
                graph.selected().keySet().stream().anyMatch(key -> compiler.producers(key).size() > 1))
            requestStockView();
        solving = new GraphSolve<>(graph, target, amount, stock, external, requiredSeeds, preserve, forceCraft, budget, started, catalystPolicy, stock, graphMode)
                .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), Set.of())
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
        if (graphMode != GraphMode.FULL || !forceCraft || !requiredSeeds.isEmpty()) return false;
        balance = new BalanceTrial<>(compiler, target, amount, stock, external, preserve, missingPreview, budget, started);
        // The zero-credit and positive-credit relaxations own separate cursors.
        // A short direct route can close the request while pricing is still live.
        if (!capturedShortage() && !supplyTried && !external.contains(target)) {
            supplyTried = true;
            supplySearch = new CountSupplySearch<>(compiler, target, amount, stock, external, preserve, budget, started);
            supplySearch.preferStockWhen(() -> positiveRefillVerified != null && !inventoryBlocked());
        }
        phase = step;
        return true;
    }

    // Only the unrestricted root balance search owns this slot. The original
    // inventory proof and the checked terminal words are independent events.
    // Transfer the complete receipt, including a challenger whose physical
    // replay has finished but whose relative rank may still be pending.
    private GraphPlan<K> takeSupplyResult() {
        var proposal = supplySearch.result();
        if (supplySearch.blocked() && (proposal == null || !proposal.feasible())) blockInventory();
        if (proposal != null && (proposal.feasible() || missingPreview)) {
            if (supplySearch.checkedOptions(proposal)) supplyReceipt = proposal;
            supplyBytes += supplySearch.takeCharge();
            supplyFold = supplySearch.fold();
        }
        supplySearch.close();
        supplySearch = null;
        return proposal;
    }

    // The competing balance search finished or the owner was interrupted.
    // Do not drop the paid words when another route has already published one.
    private void collectSupplyResult() {
        var proposal = takeSupplyResult();
        if (proposal == null || verified != null && verified.feasible()) return;
        if (proposal.feasible()) approve(proposal);
        else if (missingPreview) {
            var bill = PlanRetention.terminalResult(proposal);
            if (inventoryBlocked()) {
                retainVerifiedSupply(bill);
                if (verified == null) approve(bill);
            } else retainConditionalSupply(bill);
        }
    }

    private void retainConditionalSupply(GraphPlan<K> bill) {
        if (positiveRefillVerified == null) retainPositiveRefill(bill);
        else {
            var offered = publishDomainResult(bill);
            if (alternativesApproved(bill)) supplyReceipt = offered;
            retainVerifiedSupply(offered);
        }
    }

    private void retainVerifiedSupply(GraphPlan<K> bill) {
        if (!PlanRetention.preview(bill) || !bill.netProductionVerified()) return;
        if (refillChoice != null && !refillChoice.alternatives().isEmpty() && !alternativesApproved(refillChoice)) return;
        if (!bill.alternatives().isEmpty() && !alternativesApproved(bill)) return;
        refillChoice = refillChoice == null ? bill : combineBills(refillChoice, bill);
        // Expansion has its own checked prefix and can advance independently.
        retainedSupply = refillChoice;
    }

    private boolean offeredOpening;

    private void stepSupplySearch() {
        if ((completeDomain() && originalProofComplete()) || capturedShortage()) supplySearch.originalClosed();
        if (!supplySearch.step() && (missingPreview || !supplySearch.blocked())) {
            // The price and balance passes can outlive the first fully
            // checked bill. Publish that word now, without claiming that
            // a purchase is necessary or that the active view is complete.
            if (missingPreview && !offeredOpening && supplySearch.result() != null) {
                offeredOpening = true;
                var paid = supplySearch.result();
                if (latest().plan() == null && PlanRetention.preview(paid)) {
                    long bytes = supplySearch.takeOpeningCharge();
                    if (bytes > 0) {
                        supplyBytes += bytes;
                        admitBill(PlanRetention.terminalResult(paid.restrictedChoice()));
                    }
                }
            }
            return;
        }
        cyclicStockTried |= supplySearch.fundedStockTried();
        boolean blocked = supplySearch.blocked(), tight = supplySearch.tight();
        if (blocked) tryStockFirst = false;
        boolean tightTransfer = supplySearch.tightTransfer();
        var proposal = takeSupplyResult();
        boolean funded = proposal != null && proposal.feasible();
        if (blocked && missingPreview && proposal != null && !funded &&
                !tight && !tightTransfer && balance != null) {
            // Evidence that buying is necessary does not price the best
            // schedule. Keep the live independent price/stock continuation.
            approve(proposal);
            admitBill(proposal);
            retainVerifiedSupply(PlanRetention.terminalResult(proposal));
            best = proposal;
            return;
        }
        if (funded || blocked && (!missingPreview || proposal != null)) {
            if (balance != null) { balance.close(); balance = null; }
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
        if (proposal != null && missingPreview)
            retainConditionalSupply(PlanRetention.terminalResult(proposal));
        if (balance == null) {
            if (inventoryBlocked()) beginMissingPreview();
            else resumeAfterBalance();
        }
    }

    private void resumeAfterBalance() {
        if (phase == 31) {
            solveRegions();
            // A selected region can consume the entire request budget
            // while another source is already payable from stock.
            if (tryStockFirst) scoutAllocation();
        } else if (balanceBeforeRouting && series != null) phase = 29;
        else afterSolve();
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
        if (balance == null) {
            if (supplySearch != null) stepSupplySearch();
            else resumeAfterBalance();
            return;
        }
        if (RefillEffort.assess(completeDomain() && inventoryBlocked(), expandAllocations, latest().plan(), null).stop(balance)) {
            balance.close();
            balance = null;
            if (supplySearch == null) beginMissingPreview();
            return;
        }
        if (!inventoryBlocked() && balance.preferCounts() && !balance.checking() &&
                !countAttempted && !quantityDeferred && !external.contains(target)) {
            if (capturedShortage()) {
                balance.close();
                balance = null;
                beginMissingPreview();
                return;
            }
            startCountSearch();
        }
        GraphPlan<K> plan = null;
        try {
            if (!advanceBalance()) {
                if (balance.paymentPending()) requestPayment();
                return;
            }
            plan = balance.result();
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
        }
        boolean tight = balance.tight();
        boolean joint = balance.jointBill();
        tryStockFirst = plan == null && phase == 31 && !allocationAttempted &&
                balance.stockSearchUseful();
        if (plan != null && !plan.feasible()) receiveShortage(plan, balance.assembly(), false);
        balance.close();
        balance = null;
        if (plan == null) {
            if (supplySearch == null) {
                if (inventoryBlocked()) beginMissingPreview();
                else resumeAfterBalance();
            }
            return;
        }
        if (supplySearch != null) {
            if (plan.feasible()) {
                supplySearch.close();
                supplySearch = null;
            } else {
                collectSupplyResult();
                if (verified != null && verified.feasible()) {
                    acceptCountPlan(verified, PlanningBudget.CandidateOrigin.INTEGER_COUNTS);
                    return;
                }
            }
        }
        if (plan.feasible()) {
            acceptCountPlan(plan, PlanningBudget.CandidateOrigin.ALLOCATION);
        } else {
            budget.note("quantity", tight ? "balanced batches meet terminal price bounds" :
                    "positive terminal price bound; verified conditional schedule");
            if (joint) {
                if (tight) jointMinimum = plan;
                retainSourceTrade();
            }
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
        var bill = assembly.terminalDeficits() ? PlanRetention.terminalResult(plan) : plan;
        if (verified != null && productionApproved(verified) && refillBoundaryReady(verified)) {
            // Ranking two checked words does not prove that one purchase
            // dominates the other. Keep both through a cut before pricing.
            var leader = PlanRetention.interruptedRefill(bill, verified, budget);
            var other = leader == verified ? bill : verified;
            if (!PlanRetention.sameArchive(leader, other)) retainVerifiedSupply(other);
            bill = leader;
        }
        approve(bill);
        admitBill(bill);
        refillBoundaryPending = false;
    }

    // A complete physical bill is useful while stock-only search continues.
    // A failed packing heuristic does not close the original inventory.
    private void collectSeriesBill() {
        if (!missingPreview || !series.directBill()) return;
        var previous = positiveRefillVerified;
        var offer = PlanRetention.terminalResult(series.result());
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
        paidWitnessMemory += series.takeWitnessBytes();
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
        if (terminalLots || balanceBeforeRouting || !startBalance(32)) afterSolve();
    }

    private void stepFlowReplay() {
        try {
            if (flowReplay == null) {
                if (!flowAssembly.step()) return;
                var plan = flowAssembly.plan;
                if (plan == null || !plan.missingExact().equals(domainCompilation.unitFlowHint().missing())) {
                    discardFlowReplay();
                    return;
                }
                flowReplay = new RefillWitnessCheck<>(compiler, stock, external, requiredSeeds, Set.of(), forceCraft, budget);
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
                (verifiedMinimum(returnMinimum, plan) || !CountPrefix.hasProducibleMissing(compiler, plan));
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
        // The producing search owns comparison. A handoff never starts a
        // second unresumable comparison on the last work unit.
        outcomes.selectArchive(combineBills(previous, plan), completeDomain());
    }

    private GraphPlan<K> combineBills(GraphPlan<K> saved, GraphPlan<K> next) {
        // A root inventory proof may arrive between the two physical
        // receipts, including during interrupted harvesting. Apply it to
        // both primaries before comparing them. Otherwise the later receipt
        // can displace the incumbent solely because it saw the proof first.
        if (saved.conditionalPreview() != next.conditionalPreview() && completeDomain() && originalProofComplete()) {
            if (saved.conditionalPreview()) saved = provenBill(saved);
            else next = provenBill(next);
        }
        return RefillPublication.interrupted(saved, next, budget);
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
        if (missingPreview) result = PlanRetention.terminalResult(result);
        discardQuantityAnalysis();
        budget.phase(PlanningBudget.Phase.COMPLETE);
        phase = 8;
        return true;
    }

    private void saveStockProposal() {
        stockInterruptedCandidate = candidate;
        stockInterruptedOrigin = candidateOrigin;
        validatingStockProposal = true;
    }

    private boolean stepStockView() {
        if (!stockView.step()) {
            resumeSource();
            return false;
        }
        if (stockView.confirmedInfeasible()) {
            blockInventory();
            stockView.close();
            stockView = null;
            if (best != null && !best.missingExact().isEmpty()) candidate = best;
            beginMissingPreview();
            return true;
        }
        var proposal = stockView.result();
        if (proposal == null) {
            stockView.close();
            stockView = null;
        }
        if (proposal != null) {
            saveStockProposal();
            if (stockView.verifiedSupport() == proposal) {
                beginVerifiedProposal(proposal, PlanningBudget.CandidateOrigin.SUPPORT_NEIGHBORHOOD);
            } else {
                candidate = proposal;
                beginVerification(PlanningBudget.CandidateOrigin.STOCK_VIEW);
            }
            phase = 4;
        } else resumeSource();
        return true;
    }

    private void resumeSource() {
        if (stockResumePhase >= 0) {
            phase = stockResumePhase;
            stockResumePhase = -1;
        } else afterSolve();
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

    private void publishExpansion(GraphPlan<K> plan) {
        if (plan == null || !plan.netProductionVerified()) return;
        if (missingExpansion.incorporated(refillChoice)) refillChoice = null;
        if (missingPreview && !plan.feasible() && !plan.alternatives().isEmpty() &&
                missingExpansion.checkedOptions(plan) && (refillChoice == null ||
                PlanRetention.sameWitness(refillChoice, plan) || PlanRetention.sameWitness(latest().plan(), plan))) {
            // A primary-only notification would erase an already checked
            // option when the parent is interrupted before final selection.
            outcomes.selectArchive(plan, completeDomain() && originalProofComplete());
            return;
        }
        if (plan.feasible() || missingPreview && PlanRetention.preview(plan)) publishTrial(plan);
    }

    private boolean stepMissingExpansion() {
        // Every proposal was priced at the original inventory. Production
        // credit is a separate constraint, including when borrowing the target.
        if (deferRefillView || graphMode == GraphMode.ACYCLIC || refillChoice != null || displacedSource != null)
            missingExpansion.deferDiagnostics();
        if (completeDomain() && outcomes.latest().originalInfeasible()) missingExpansion.originalBlocked();
        if (!missingExpansion.step()) return false;
        result = missingExpansion.result();
        if (result == null) {
            result = interrupted(GraphPlan.Result.AMOUNT_LIMIT);
            return true;
        }
        if (missingExpansion.checkedOptions(result)) alternativesVerified = result;
        refillBoundaryPending = false;
        if (missingExpansion.rotatedOpening(refillChoice)) preferredRotation = result;
        if (result.netProductionVerified()) {
            productionVerified = result;
            admitBill(result);
        }
        if (result != null && !result.missingExact().isEmpty()) {
            if (refillView != null) refillView.close();
            refillView = missingExpansion.takeDiagnostics();
        }
        missingExpansion.close();
        missingExpansion = null;
        discardQuantityAnalysis();
        phase = 8;
        return true;
    }

    /** Shared coproducts need joint counts; the graph remains the ordinary DAG. */
    private boolean startSharedCounts(GraphPlan<K> plan, int resume) {
        if (sharedCountsTried || graph == null || graph.recipes().size() < 2 || !productionApproved(plan) ||
                graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic)) return false;
        if (!plan.feasible()) publishImprovement(plan);
        sharedCountsTried = true;
        sharedCountsResume = resume; sharedCountsBase = plan;
        sharedCountsRecipes = graph.recipes().values().iterator();
        sharedCountsModelBytes = 4096L + 256L * graph.recipes().size();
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
            if (sharedCountsProposal != null) paidWitnessMemory += sharedCounts.takeCharge();
            sharedCounts.close(); sharedCounts = null;
            if (sharedCountsProposal == null) { finishSharedCounts(); return; }
            // An original, fully funded witness beats every projected bill.
            // Comparing bill quality may itself exhaust the remaining slice.
            if (sharedCountsProposal.feasible() && (verified == null || !verified.feasible()))
                approve(sharedCountsProposal);
            sharedCountsComparison = new RefillFrontier.Comparison<>(sharedCountsProposal, sharedCountsBase, budget);
            return;
        }
        // Only selected DAG outputs and terminal inputs. The projection
        // cannot import a cycle or infer startup reserves in ACYCLIC.
        do {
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
                sharedCounts = CountFunding.terminals(selected, sharedCountsBase, stock, requiredSeeds, external,
                        Set.copyOf(sharedCountsTerminals), Set.of(), forceCraft, budget);
                return;
            }
        } while (budget.continueTurn());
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

    private boolean productionApproved(GraphPlan<K> plan) {
        return PlanRetention.sameWitness(productionVerified, plan);
    }

    private boolean alternativesApproved(GraphPlan<K> plan) {
        if (refillPublication != null && plan == refillPublication.result()) return true;
        return PlanRetention.sameArchive(retainedSupply, plan) || PlanRetention.sameArchive(alternativesVerified, plan) ||
                PlanRetention.sameArchive(supplyReceipt, plan) ||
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
            if (deferRefillView || !PlanRetention.preview(result)) return true;
            if (refillView != null) display = refillView.select(result);
            else if (graphMode == GraphMode.ACYCLIC)
                display = new RefillBoundaryDiagnostics<>(result, compiler, null, budget);
            else return true;
        }
        if (!display.step()) return false;
        collectDisplay();
        return true;
    }

    private void selectDisplay() {
        var settled = selection;
        selection = null;
        var selected = settled.result();
        if (selected != result) {
            result = approve(alternativesVerified = selected);
            outcomes.selectArchive(result, false);
        }
    }

    private void collectDisplay() {
        // The choice and all options were committed before labeling began.
        result = approve(alternativesVerified = display.result());
        display.close();
        display = null;
        if (refillView != null) refillView.close();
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
                if (verifiedMinimum(terminalMinimum, result) || verifiedMinimum(returnMinimum, result)
                        || PlanRetention.sameWitness(preferredRotation, result))
                    refillPublication.preferProposal();
            } else if (displacedSource != null && result.alternatives().isEmpty())
                refillPublication = new RefillPublication<>(result, displacedSource, budget).terminalTrade();
            else return true;
            refillPublication.review(new RefillWitnessCheck<>(compiler, stock, external, requiredSeeds, Set.of(),
                    forceCraft, budget), this::alternativesApproved);
        }
        boolean complete = refillPublication.step();
        // The new prefix and the previous, fully verified archive have
        // distinct receipts. Do not revoke either one during a rebuild.
        var committed = refillPublication.result();
        if (refillChoice != committed) {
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
            finalApprovedAlternatives = ReceiptOptions.empty();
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
                finalApprovedAlternatives = finalApprovedAlternatives.append(subject.withAlternatives(List.of()));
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
        beforeValidation = budget.failureDetail();
        // A recursively manufactured seed is not the requested final witness.
        candidateObservation = budget.observeCandidate(origin);
        budget.note("candidate", "proposed; origin=" + origin);
        long work = candidateObservation == null ? 0 : budget.threadTicks();
        long nanos = candidateObservation == null ? 0 : System.nanoTime();
        try (var costs = budget.trace(PlanningCostTrace.Origin.valueOf(origin.name()),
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
            case 13, 29, 31, 32, 33, 34 -> PlanningCostTrace.Origin.ALLOCATION;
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

    private void startCountSearch() {
        if (countAttempted) return;
        countAttempted = true;
        // The count strategy can transfer its immutable model and explanations
        // without rebuilding a second closure before a cheap DP/Boolean hit.
        if (proofs == null) proofs = new OrderProofs<>(null, budget);
        if (allocating != null) allocating.proofs(proofs);
        budget.note("integer_counts", "start");
        try (var costs = budget.trace(PlanningCostTrace.Origin.INTEGER_COUNTS, PlanningCostTrace.Stage.PREPARE)) {
            countSearch = stockView == null ? null : stockView.takeFullSearch(compiler, target, amount, stock, requiredSeeds,
                    external, Set.of(), preserve, forceCraft, budget, started, proofs);
            if (countSearch == null) {
                countSearch = new IntegerCountSearch<>(compiler, target, amount, stock, requiredSeeds,
                        external, Set.of(), preserve, forceCraft, budget, started, proofs);
            }
            countSearch.forward(outcomes, publicationScope());
        }
        if (balance == null && !allocationAttempted) scoutAllocation();
    }

    private void scoutAllocation() {
        if (allocationAttempted) return;
        allocationAttempted = true;
        allocating = newAllocation().proofs(proofs);
        budget.note("allocation", "ready");
    }

    private void beginMissingPreview() {
        discardQuantityAnalysis();
        if (allocating != null) allocating.discard();
        allocating = null;
        // Another frontier may settle the inventory question while this
        // request is already pricing a bill. Keep its cursor, archive and
        // workspace. New paid options use the existing approval gate.
        if (missingExpansion != null) {
            inheritApproval();
            phase = 21;
            return;
        }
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
            // Resume the very same priced prefix. Do not build a second
            // order/model after the inventory proof catches up.
            if (positiveRefill != null) {
                missingExpansion = positiveRefill;
                positiveRefill = null;
            } else if (positiveRefillRetained != null) {
                missingExpansion = positiveRefillRetained;
                positiveRefillRetained = null;
            } else {
                missingExpansion = CountPayments.fromRequest(compiler, target, amount, stock, external,
                        requiredSeeds, Set.of(), preserve, forceCraft, budget);
            }
            missingExpansion.exploreAllocations(expandAllocations).publishTo(this::publishExpansion);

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
        return graphMode == GraphMode.FULL;
    }

    private void blockInventory() {
        quantityBlocked = true;
        if (completeDomain()) outcomes.proveOriginal();
    }

    boolean originalProofComplete() {
        return outcomes.latest().originalInfeasible() ||
                completeDomain() && inventoryBlocked() && (result == null || !result.feasible());
    }

    // A bootstrap or a restricted recipe domain may close its own inventory
    // while sharing the outer order's budget. Keep the actual stop visible.
    private void inventoryFailure(String detail) {
        if (originalProofComplete()) budget.failureDetail("PROVEN_INFEASIBLE: " + detail);
        else budget.note("restricted_inventory", "mode=" + graphMode + "; " + detail);
    }

    private GraphPlan<K> withoutMissingPreview(String detail) {
        inventoryFailure("captured inventory cannot fulfill order; MISSING_PREVIEW_UNAVAILABLE: " + detail);
        return failure(GraphPlan.Result.INFEASIBLE);
    }

    private AllocationSearch<K> newAllocation() {
        try (var costs = budget.trace(PlanningCostTrace.Origin.ALLOCATION, PlanningCostTrace.Stage.PREPARE)) {
            return new AllocationSearch<>(compiler, target, amount, stock, external, requiredSeeds,
                    preserve, forceCraft, Set.of(), budget, started);
        }
    }

    private void ensureProofs() {
        if (proofAttempted || proofs != null && proofs.model != null) return;
        proofAttempted = true;
        var model = RecipeCountModel.forProofs(compiler, target, amount, stock, requiredSeeds, external, Set.of(), forceCraft, budget);
        if (model != null) {
            if (proofs == null) proofs = new OrderProofs<>(model, budget);
            else proofs.adopt(model);
        }
    }

    private boolean optimizeSeeds(GraphPlan<K> plan) {
        if (graphMode != GraphMode.FULL || seedAttempted || !preserve || plan.seeds().isEmpty()) return false;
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
        // A seed cardinality proof may outlive the complete search. Offer a
        // funded word in parallel, without borrowing the seed proof.
        if (refillChoice == null && !publishable(plan)) requestPayment(plan);
        seedEntryApproved = productionApproved(plan) &&
                (plan.alternatives().isEmpty() || alternativesApproved(plan));
        // A smaller seed support can require a different purchase. Preserve
        // the attained refill bound independently of that second objective.
        if (refillChoice == null && seedEntryApproved && verifiedMinimum(returnMinimum, plan))
            refillChoice = plan;
        if (seedEntryApproved && plan.netProductionVerified() && PlanRetention.preview(plan) &&
                (refillChoice == null || refillChoice.alternatives().isEmpty() || alternativesApproved(refillChoice)) &&
                expandMissing(plan)) {
            missingExpansion.optimizeSeeds();
            return true;
        }
        // Compare prices once, on entry. Neither a stop handler nor
        // a publication callback may start another inventory walk.
        if (seedEntryApproved && missingPreview && PlanRetention.preview(plan) &&
                positiveRefillVerified != null && refillChoice == positiveRefillVerified &&
                refillChoice.alternatives().isEmpty() &&
                samePayment(plan.missingExact(), refillChoice.missingExact()) &&
                samePayment(plan.initialExact(), refillChoice.initialExact()) &&
                (refillChoice.seeds().isEmpty() || samePayment(plan.seeds(), refillChoice.seeds())))
            seedReceipt = plan;
        seedOptimization = new SeedPortfolio<>(compiler, plan, stock, requiredSeeds, external, Set.of(), forceCraft,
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
            alternatives = graph.selected().keySet().iterator();
            if (candidate != null && (!candidate.missingExact().isEmpty() || unresolvedRegion != null)) {
                var region = candidate.missingExact().isEmpty() ? unresolvedRegion : null;
                alternativeOrder = new GraphSourceOrder<>(compiler, graph.selected(), candidate, region, budget);
            }
            return;
        }
        // A solution must differ on at least one explained decision. Directly
        // revisit those levels, including lower indexed alternatives; jumping
        // only forward would silently lose valid source combinations.
        repairs = sourceCore.keySet().stream().flatMap(key -> java.util.stream.IntStream.range(0,
                compiler.producers(key).size())
                .filter(i -> i != choices.getOrDefault(key, 0)).mapToObj(i -> {
                    budget.check();
                    return GraphSourceChoices.changed(choices, key, i);
                })).iterator();
    }

    private void clearAlternativeOrder() {
        alternatives = null;
        if (alternativeOrder != null) alternativeOrder.close();
        alternativeOrder = null;
    }

    /** A coproduct dependency can justify an early whole-source scout.
     * Inspect the family alongside, never ahead of, the ordinary source. */
    private final class InitialSources {
        final List<GraphRecipe<K>> family = compiler.producers(target);
        final Map<K, GraphRecipe<K>> coproducts = new HashMap<>();
        GraphRecipe<K> current;
        Iterator<K> ports;
        int at;
        boolean inputs, coupled, direct, joint;
        boolean terminal = true;
        long memory;

        boolean step() {
            do {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (ports == null || !ports.hasNext()) {
                    if (at == family.size()) {
                        if (inputs) {
                            direct = terminal && joint;
                            return true;
                        }
                        // One-resource lots have a direct stock split. Do not
                        // race that split or reorder equivalent suppliers.
                        if (!joint && coproducts.isEmpty()) return true;
                        inputs = true;
                        at = 0;
                    }
                    current = family.get(at++);
                    joint |= current.inputs().size() > 1;
                    ports = (inputs ? current.inputs() : current.executionOutputs()).keySet().iterator();
                    continue;
                }
                K key = ports.next();
                if (inputs) {
                    // A closed raw-input family is already the full
                    // allocation problem, even without coproducts.
                    terminal &= compiler.producers(key).isEmpty();
                    if (!terminal && coproducts.isEmpty()) return true;
                    if (coproducts.containsKey(key) && coproducts.get(key) != current)
                        return coupled = true;
                } else if (!key.equals(target)) {
                    if (!coproducts.containsKey(key)) {
                        if (!budget.tryReserveSpare(96)) return true;
                        memory += 96;
                        coproducts.put(key, current);
                    } else if (coproducts.get(key) != current) coproducts.put(key, null);
                }
            } while (budget.continueTurn());
            return false;
        }
    }

    private void closeInitialSources() {
        if (initialSources == null) return;
        budget.release(initialSources.memory);
        initialSources = null;
    }

    private void scoutSources() {
        if (sourceScoutTried) return;
        closeInitialSources();
        sourceScoutTried = true;
        // One-at-a-time repairs can require thousands of intermediate graphs
        // when several stock-backed sources need to change together. These
        // assignments only propose candidates: the original frontier remains,
        // and every proposal uses the same cycle solve and exact verification.
        sourceScout = new GraphSourceScout<>(compiler, target, stock, external, requiredSeeds.keySet(), forceCraft, budget);
    }

    private void closeScout() {
        closeInitialSources();
        if (sourceScout != null) sourceScout.close();
        sourceScout = null;
    }

    private void queueChoice(Map<K, Integer> changed) {
        queueChoice(changed, false);
    }

    private void queueChoice(Map<K, Integer> changed, boolean preferred) {
        if (seen.contains(changed) || queued.contains(changed)) return;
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
                .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), Set.of())
                .program(compiler.demandProgram(graph, budget))
                .allowTargetSeedConsumption(true);
        phase = 2;
        return true;
    }

    private void afterSolve() {
        if (capturedShortage() && !candidate.feasible()) {
            beginMissingPreview();
            return;
        }
        // A proved original-stock cut survives an inconclusive region.
        // Do not repeat other stock-only branches before trying a bill.
        if (completeDomain() && missingPreview && Boolean.TRUE.equals(quantityBlocked) &&
                latest().plan() == null &&
                verified == null && positiveRefillVerified == null && best == null &&
                candidate.result() == GraphPlan.Result.UNKNOWN && candidate.missingExact().isEmpty()) {
            beginMissingPreview();
            return;
        }
        if (catalystPolicy.parallelism() == 1) requestPayment(candidate);
        if (!candidate.feasible() && !countDemandTried && graph != null && !inventoryBlocked() &&
                graphMode == GraphMode.FULL && graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic)) {
            countDemandTried = true;
            countDemand = new CountProposals<>(compiler, target, amount, stock, external, null, requiredSeeds,
                    Set.of(), preserve, forceCraft, !stock.isEmpty() && !cyclicStockTried, budget, started);
        }
        if (!candidate.feasible() && quantityBlocked == null && quantities == null) {
            beginQuantity();
            phase = 12;
            return;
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
                        requiredSeeds.keySet(), Set.of(), forceCraft, budget);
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
                            Set.of(), preserve, forceCraft, catalystPolicy, budget, started);
                    phase = 20;
                    return;
                }
            }
            requestStockView();
            // Ordinary DAG propagation already accounts for every selected
            // input. Recursively crafting its missing leaves cannot improve
            // that source selection; compile the alternatives instead.
            if (graphMode == GraphMode.FULL && graph.regions().stream().anyMatch(GraphCompiler.Region::cyclic)) bootstrap = new Bootstrap(candidate);
        }
        if (!candidate.feasible() && candidate.missingExact().isEmpty()) requestStockView();
        phase = 3;
    }

    /** A conditional supply witness needs no negative inventory proof and
     * leaves the primary frontiers alive. A complete feasible word ends the
     * request just like any other verified primary witness. */
    private void requestPayment(GraphPlan<K> shortage) {
        if (!shortage.feasible() && !shortage.missingExact().isEmpty()) requestPayment();
    }

    private void requestPayment() {
        if (positiveRefillTried || !missingPreview || positiveRefillVerified != null ||
                missingExpansion != null) return;
        positiveRefillTried = true;
        positiveRefill = CountPayments.fromRequest(compiler, target, amount, stock, external,
                requiredSeeds, Set.of(), preserve, forceCraft, budget).exploreAllocations(expandAllocations);
    }

    private void stepPositiveRefill() {
        String previous = budget.failureDetail();
        try {
            if (completeDomain() && outcomes.latest().originalInfeasible()) positiveRefill.originalBlocked();
            boolean done = positiveRefill.step();
            var proposal = positiveRefill.result();
            if (!done && (proposal == null || !proposal.netProductionVerified())) return;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
        } finally {
            budget.failureDetail(previous);
        }
        retirePositiveRefill();
    }

    /** A child may already have published before its optional cleanup,
     * ranking or diagnostics stop. Retain its checked invoice at a limit. */
    private void retirePositiveRefill() {
        if (positiveRefill != null) {
            var proposal = positiveRefill.result();
            if (proposal != null && proposal.netProductionVerified())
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
        positiveOptionsApproved = alternativesApproved(normalized) ||
                positiveRefill != null && positiveRefill.checkedOptions(normalized) ? positiveRefillVerified : null;
        if (refillChoice == null || refillChoice == previous) {
            refillChoice = positiveRefillVerified;
            inheritApproval();
        } else {
            // Another paid frontier can already own the retained archive.
            retainVerifiedSupply(positiveRefillVerified);
        }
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
        }
    }

    // Stock projection is useful when the selected sources still leave a
    // live stock question. It should not rescan the count closure, or run
    // ahead of a cheaper direct cover or material impossibility check.
    private void requestStockView() {
        if (!stockViewTried && !stock.isEmpty()) stockViewDelayed = true;
    }

    private boolean startStockView() {
        if (stockViewTried || stock.isEmpty() || Boolean.TRUE.equals(quantityBlocked) || Boolean.TRUE.equals(stockBlocked)) return false;
        if (needsMultipleSources) {
            stockViewDelayed = false;
            stockViewTried = true;
            budget.note("stock_view", "target_requires_multiple_producers");
            return false;
        }
        stockViewDelayed = false;
        stockViewTried = true;
        try (var costs = budget.trace(PlanningCostTrace.Origin.STOCK_VIEW, PlanningCostTrace.Stage.PREPARE)) {
            stockView = new GraphStockViewPortfolio<>(compiler, target, amount, stock, external, requiredSeeds,
                    Set.of(), preserve, forceCraft, catalystPolicy, budget, started);
            stockView.forward(outcomes, publicationScope());
        }
        phase = 19;
        return true;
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
        if (stockAssembly != null && stockAssembly.plan == funded)
            return new PlanVerification<>(funded, budget, stockAssembly);
        if (openingPlan != null && openingPlan.plan == funded)
            return new PlanVerification<>(funded, budget, openingPlan);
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

    private void inheritApproval() {
        if (missingExpansion != null && refillChoice != null &&
                (refillChoice.alternatives().isEmpty() || alternativesApproved(refillChoice)))
            missingExpansion.inherit(refillChoice);
    }

    private boolean expandMissing(GraphPlan<K> plan) {
        if (!missingPreview) return false;
        boolean priced = verifiedMinimum(terminalMinimum, plan);
        boolean minimum = priced || verifiedMinimum(returnMinimum, plan) || settledSeedTrade(plan);
        if (!CountPayments.needed(compiler, plan) && (!minimum || priced)) return false;
        // An exact price bound is guidance on further improvements. Ownership
        // of a verified receipt does not depend on how the bound was found.
        var known = verifying != null ? verifying.checkedFold(plan) : null;
        if (verifying != null) { verifying.close(); verifying = null; }
        refillBoundaryPending = !minimum;
        missingExpansion = new CountPayments<>(compiler, plan, stock, external, Set.of(), forceCraft, false, budget)
                .requestedSeeds(requiredSeeds).exploreAllocations(expandAllocations).publishTo(this::publishExpansion);
        if (minimum) missingExpansion.atMinimum();

        if (productionApproved(plan) && (plan.alternatives().isEmpty() || alternativesApproved(plan)))
            missingExpansion.retainUnchanged(completeDomain() && outcomes.latest().originalInfeasible());
        if (known != null) missingExpansion.reuseSuffix(plan, known);
        inheritApproval();
        budget.note("missing_expansion", "start; verified_program_retained; initial_keys=" + plan.missingExact().size());
        phase = 21;
        return true;
    }

    @Override
    public CompletableFuture<?> waitingFor() {
        if (programs != null && programs.waitingFor() != null) return programs.waitingFor();
        if (disjoint != null) {
            var waiting = disjoint.waitingFor();
            if (waiting != null) return waiting;
        }
        // A retained frontier can still own a settled join until its next
        // turn. It must not interrupt each step of another frontier. Keep
        // live joins visible across handoffs, and let the issuing phase
        // observe even a wave that finished before the first poll.
        if (countSearch != null) {
            var waiting = countSearch.waitingFor();
            if (waiting != null) return waiting;
        }
        if (compiling != null) {
            var waiting = compiling.waitingFor();
            if (waiting != null && (phase == 1 || !waiting.isDone())) return waiting;
        }
        return null;
    }

    @Override
    public GraphPlan<K> result() {
        if (published != null && result == published) return published;
        if (result == null || finalProductionPlan != null || refillPublication != null || selection != null || display != null || needsProductionProof(result) &&
                (!productionApproved(result) || !result.alternatives().isEmpty() && !alternativesApproved(result)))
            throw new IllegalStateException("Search is incomplete");
        return publish(publishDomainResult(result));
    }

    private GraphPlan<K> publish(GraphPlan<K> answer) {
        if (originalProofComplete()) outcomes.proveOriginal();
        if (programs != null) answer = programs.retained(answer);
        result = published = outcomes.settle(answer);
        return published;
    }

    // Infeasibility under the original inventory is request-wide. The
    // seed explanation and any optimality bounds belong to this word.
    private GraphPlan<K> provenBill(GraphPlan<K> plan) {
        var kind = positiveRefillKind == GraphPlan.Result.MISSING_SEED &&
                PlanRetention.sameWitness(positiveRefillVerified, plan) ?
                GraphPlan.Result.MISSING_SEED : GraphPlan.Result.MISSING_INPUT;
        return plan.reportedInDomain(kind, budget.nodes(), plan.planningNanos());
    }

    private GraphPlan<K> publishDomainResult(GraphPlan<K> plan) {
        if (!missingPreview && PlanRetention.preview(plan)) {
            var status = originalProofComplete() ? GraphPlan.Result.INFEASIBLE :
                    graphMode == GraphMode.ACYCLIC ? GraphPlan.Result.INCOMPLETE_MODEL : GraphPlan.Result.UNKNOWN;
            return emptyResult(status);
        }
        if (plan.conditionalPreview() && originalProofComplete()) {
            budget.failureDetail("PROVEN_INFEASIBLE: captured inventory cannot fulfill order; verified refill retained");
            return provenBill(plan);
        }
        if (graphMode != GraphMode.ACYCLIC) {
            if (!PlanRetention.preview(plan)) return plan;
            if (inventoryBlocked() || plan.conditionalPreview() && plan.alternatives().isEmpty()) return plan;
            var priced = plan.reportedInDomain(GraphPlan.Result.INCOMPLETE_MODEL, plan.searchNodes(), plan.planningNanos());
            var view = ReceiptOptions.conditional(plan.alternatives());
            return plan.alternativesCompared() ? priced.comparedAlternatives(view) : priced.withAlternatives(view);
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
        return plan.restrictedArchive();
    }

    @Override
    public GraphPlan<K> limited(PlanningBudget.Exhausted limit) {
        if (published != null && result == published) return published;
        if (!registeredSearch.get()) throw new IllegalStateException("Closed graph planning work");
        budget.checkCancellation();
        stoppedBy = limit.limit();
        // A limit can arrive at slice entry or in a competing task before
        // driveSearch resumes. Settle the paid observation at the common exit.
        boolean retained = validationPending && candidate != null && candidate.feasible() &&
                productionApproved(candidate) && PlanRetention.sameWitness(candidate, latest().plan());
        if (validationPending) finishObservation(retained ? PlanningBudget.CandidateOutcome.ACCEPTED :
                PlanningBudget.CandidateOutcome.INCONCLUSIVE);
        var answer = interrupted(GraphPlan.Result.valueOf(limit.limit().name()));
        if (retained && answer.feasible()) budget.failureDetail(beforeValidation);
        return answer;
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
        if (selection != null) {
            selectDisplay();
            return result();
        }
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
        var reviewed = refillPublication == null ? null : refillPublication.reviewedPrefix(retained);
        if (reviewed != null) {
            retained = productionVerified = alternativesVerified = reviewed;
        } else if (refillChoice != null && !retained.feasible() && retained.result() != GraphPlan.Result.INFEASIBLE &&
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
        if (opening != null && openingPlan != null && (answer = openingPlan.plan) != null &&
                !answer.feasible() && opening.stockExhausted()) receiveShortage(answer, openingPlan, false);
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
            GraphPlan<K> completed = missingExpansion.result();
            if (completed == null && productionApproved(verified) && missingExpansion.retainsTerminal(verified))
                completed = PlanRetention.terminalResult(verified);
            if (completed != null && completed.netProductionVerified()) productionVerified = completed;
            if (completed != null && missingExpansion.checkedOptions(completed)) alternativesVerified = completed;
            // The witness is funded, but its displayed supply boundary has not
            // completed expansion. Do not publish a truncated intermediate bill.
            missingExpansion.close();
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
            if (missingPreview && CountPrefix.hasProducibleMissing(compiler, retained)) {
                return incompleteMissingExpansion(reason);
            }
            return missingPreview ? PlanRetention.terminalResult(retained) : retained;
        }
        if (supplySearch != null) collectSupplyResult();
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
        discardQuantityAnalysis();
        if (reason == GraphPlan.Result.UNKNOWN && inventoryBlocked()) {
            reason = GraphPlan.Result.INFEASIBLE;
            inventoryFailure("inventory blocked; no verified preview");
        } else if (reason == GraphPlan.Result.UNKNOWN && frontierTruncated) {
            budget.failureDetail("candidate_frontier=truncated; remaining strategies exhausted");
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
        receiptOwner = null;
        if (programs != null) { programs.close(); programs = null; }
        closeExchange();
        if (countDemand != null) countDemand.close();
        countDemand = null;
        try (var costs = budget.trace(PlanningCostTrace.Origin.COORDINATOR, PlanningCostTrace.Stage.CLEANUP)) {
            closeMeasured();
        }
    }

    private void closeMeasured() {
        closeScout();
        if (sourceBill != null) { sourceBill.reset(); sourceBill = null; }
        dropSupply();
        closeStockSupply();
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
        dropReplay();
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
        budget.release(paidWitnessMemory); paidWitnessMemory = 0;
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
            if (compiler.producers(key).size() > 1) return false;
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
        private final Iterator<Map.Entry<K, BigInteger>> deficits;
        private final List<PlanStep> prefix = new ArrayList<>();
        private final Map<String, GraphRecipe<K>> recipes;
        private final Map<K, BigInteger> available = new LinkedHashMap<>(PlanningInventory.exactAmounts(stock));
        private CountFunding<K> seedWork;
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

        private boolean step() {
            budget.check();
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
                        tail.seeds(), stock, external, graph, budget, started, catalystPolicy, graphMode).startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), Set.of());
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
                if (!seedWork.step()) return false;
                GraphPlan<K> seed = seedWork.result();
                if (seed != null) paidWitnessMemory += seedWork.takeCharge();
                seedWork.close();
                seedWork = null;
                if (seed != null && seed.feasible()) {
                    prefix.add(seed.steps());
                    recipes.putAll(seed.recipes());
                    seed.initialExact().forEach((key, count) -> {
                        if (external.contains(key)) available.merge(key, count, BigInteger::max);
                    });
                    summary = SummaryComputation.borrowed(seed.steps(), seed.recipes(), budget);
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
                            original.seeds(), stock, external, graph, budget, started, catalystPolicy, graphMode)
                            .startupCatalog(compiler.verificationCatalog(), Set.of());
                    return false;
                }
                // Bootstrapping material is newly manufactured, not new stock that
                // grants another allowance of extra catalysts during the tail solve.
                restarted = new GraphSolve<>(graph, target, amount, PlanningInventory.exactSnapshot(available), external, requiredSeeds, preserve, forceCraft, budget, started, catalystPolicy, stock, graphMode)
                        .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), Set.of())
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
            Set<String> banned = new HashSet<>();
            owner.recipes().forEach(recipe -> banned.add(recipe.id()));
            if (compiler.producers(deficit.getKey()).stream().noneMatch(recipe -> !banned.contains(recipe.id()))) return false;
            // A startup request is a zero-purchase box with its owner
            // component removed. Neither a failed probe nor a proof in
            // this smaller model excludes an order-level execution.
            seedWork = new CountFunding<>(compiler, deficit.getKey(), deficit.getValue().longValueExact(),
                    PlanningInventory.exactSnapshot(available), Map.of(), external, banned,
                    false, true, Map.of(), budget, started);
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
