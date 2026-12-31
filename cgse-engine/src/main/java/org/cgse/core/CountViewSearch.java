// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Fair, deterministic slices over equivalent representations. Search states
 * survive local handoffs; only a checked witness or a full-domain contradiction
 * is conclusive. No cutoff or view-local clause is exported as a global proof.
 */
final class CountViewSearch implements AutoCloseable {

    private final CountModelViews models;
    private final PlanningBudget budget;
    private final List<Search> searches = new ArrayList<>();
    private final CountPortfolioPolicy policy = new CountPortfolioPolicy();
    private Search active;
    private Search paymentSource;

    CountPackingPopulation paymentSource() {
        return paymentSource != null && !paymentSource.done &&
                paymentSource.specialist instanceof CountPackingPopulation population &&
                population.canOfferParent() ? population : null;
    }
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget.Charges shared = new PlanningBudget.Charges();
    private long work, until, compiledUntil, packingService;
    private boolean infeasible;
    private BigInteger[] counts;
    private long candidateSequence;
    private CandidateOrigin candidateOrigin;
    private Search candidateSource;
    private boolean strideScoutAttempted;
    private boolean integerLpAttempted;
    private int lpFinite = -1, lpViews;
    private boolean groupedPartitionAttempted;
    private boolean relaxationNeighborhoodAttempted;
    private boolean packingCoreAttempted;
    private long packingRetryBytes;
    private CountModelViews.View projectedPacking;
    private boolean equalitySupportAttempted, equalityDomainsAttempted, equalityMessageAttempted;
    private boolean earlyEqualityMessage, sampledEqualityMessage;
    private record WaitingEquality(CountModelViews.View view, Engine engine, boolean probe, long bytes) {}
    private List<WaitingEquality> waiting;
    private record PartitionCheck(long version, int fixed, long pendingBytes) {}
    private final Map<CountModelViews.View, PartitionCheck> partitionViews = new IdentityHashMap<>();
    private long commonWork, reportedCommonWork, restorationWork;
    private CountPortfolioPolicy.Mode candidateMode;

    /** A starting vector in a single owner's coordinates, never a candidate or bound. */
    private record JumpStart(CountModelViews.View view, BigInteger[] point, long bytes) {}
    private JumpStart jumpStart;

    private void dropJumpStart() {
        if (jumpStart != null) budget.release(jumpStart.bytes);
        jumpStart = null;
    }

    void mode(CountPortfolioPolicy.Mode mode) {
        if (mode == CountPortfolioPolicy.Mode.PROOF) dropJumpStart();
        CountPortfolioPolicy.Mode previous = policy.mode();
        policy.mode(mode);
        if (mode != previous) compiledUntil = 0;
        if (previous == CountPortfolioPolicy.Mode.PROOF && mode != CountPortfolioPolicy.Mode.PROOF)
            for (var view : models.available())
                if (searches.stream().anyMatch(search -> search.view == view) && binary(view)) addSearch(view, Engine.JUMP);
        for (Search search : searches) search.scheduling.eligible = mode != CountPortfolioPolicy.Mode.PROOF || search.engine.provesInfeasibility();
        // A selected candidate-only batch can be retained across a goal change,
        // but cannot consume a proof-only task's allowance.
        if (active != null && !active.scheduling.eligible) active = null;
    }

    void commonSince(long started) { commonWork(shared.add(budget, started)); }

    void commonWork(long work) {
        if (work < 0) throw new IllegalArgumentException("Negative common work");
        commonWork = work > Long.MAX_VALUE - commonWork ? Long.MAX_VALUE : commonWork + work;
    }

    record CandidateOrigin(long id, String view, String engine) {}

    enum CandidateOutcome {
        SCHEDULE_WITNESS,
        SCHEDULE_DEAD,
        SCHEDULE_UNKNOWN,
        VERIFIED,
        REJECTED,
        UNRESOLVED
    }

    private static final class Search {

        final CountModelViews.View view;
        final CountPortfolioPolicy.Arm scheduling;
        final Engine engine;
        CountLcg solver;
        int lpFocus = -1;
        CountCdcl cdcl;
        CountJump jump;
        CountContinuation specialist;
        boolean covering;
        BigInteger[] proposal;
        PlanningBudget proposalBudget;
        long proposalBytes;
        final PlanningBudget.Charges charges = new PlanningBudget.Charges();
        long sliceWork, progress, work, candidates, verified, dead, unknown, downstreamWork;
        int repairCompletionObserved;
        int allocationCompletionObserved;
        long continuationLimit, continuationProgress, continuationCheckpoint;
        long observedRoundingWork;
        long publishedRoots;
        long deliveredRoots, readingRoots;
        CountFactCursor liveBounds;
        CountModelViews.BoundCursor importedBounds;
        final CountFactCursor publishedConflicts = new CountFactCursor(), importedConflicts = new CountFactCursor();
        final CountFactCursor importedCuts = new CountFactCursor(), publishedCuts = new CountFactCursor();
        CountModelViews.Domains scope;
        boolean done, batchPending, integerJump;

        Search(CountModelViews.View view, CountPortfolioPolicy.Arm scheduling, Engine engine) {
            this.view = view;
            this.scheduling = scheduling;
            this.engine = engine;
        }

        boolean inheritedService() {
            return work < continuationCheckpoint &&
                    specialist instanceof CountPackingPopulation population && population.seeded();
        }

        boolean activeElimination() {
            return !done && scheduling.eligible && continuationLimit > work &&
                    (progress > continuationProgress || work - continuationCheckpoint < 262144) &&
                    specialist instanceof CountDiophantine numeric && numeric.hasCoupledElimination();
        }

        boolean started() {
            return solver != null || cdcl != null || jump != null || specialist != null || proposal != null;
        }

        boolean paused() {
            return specialist != null ? specialist.paused() : solver != null ? solver.paused() : cdcl != null ? cdcl.paused() : jump != null && jump.paused();
        }

        void resume(long quantum, PlanningBudget budget, CountModelViews models, BigInteger[] initial) {
            if (proposal != null) return;
            var domains = started() ? null : models.domains(view);
            if (domains != null && domains.version() > 0)
                budget.note("count_view_facts", "destination=" + view.name() + "; engine=" + engine + "; imported_version=" + domains.version());
            if (specialist != null) specialist.resume(quantum);
            else if (engine == Engine.TRANSPORT) {
                specialist = new CountTransit(view.rows(), domains.lower(), domains.upper(), view.shape().terms(), budget, quantum);
            }
            else if (engine == Engine.RESOURCE_FLOW) {
                covering = true; // An infeasible relaxation excludes the view.
                specialist = new CountNetwork(view.rows(), domains.lower(), domains.upper(), budget,
                        view.shape().resourceRow(), quantum);
            }
            else if (engine == Engine.SEPARATOR) {
                covering = true;
                specialist = new CountSeparator(view.rows(), domains.lower(), domains.upper(), budget, quantum).retained();
            } else if (engine == Engine.MITM) {
                covering = true;
                specialist = new CountMeetInMiddle(view.rows(), domains.lower(), domains.upper(), budget, quantum).retained();
            } else if (engine == Engine.PB) {
                if (cdcl == null) {
                    cdcl = new CountCdcl(view.rows(), domains.lower(), domains.upper(), budget, quantum,
                            CountCdcl.Branching.ACTIVITY, models.source(view)).retained();
                    scope = domains.version() == 0 ? domains : cdcl.conflictScope(domains.version());
                } else cdcl.resume(quantum);
                int imported = models.importConflicts(view, importedConflicts, this, cdcl);
                if (imported > 0) budget.note("count_view_conflicts", "destination=" + view.name() + "; engine=" + engine + "; imported=" + imported);
            } else if (engine == Engine.JUMP) {
                if (jump == null) jump = new CountJump(view.rows(), domains.lower(), domains.upper(), budget, quantum, initial).retained();
                else jump.resume(quantum);
            } else {
                if (solver == null) {
                    solver = new CountLcg(view, domains, budget, quantum, models.source(view),
                            engine == Engine.LCG && view == models.original());
                    scope = domains.version() == 0 ? domains : solver.conflictScope(domains.version());
                    deliveredRoots = domains.version();
                    if (models.sharesCuts(view)) solver.shareRows();
                    if (engine == Engine.LOCKS) solver.lockBranching();
                    if (engine == Engine.INTEGER_LP) solver.integerRelaxation(lpFocus);
                } else solver.resume(quantum);
                if (budget.proofJournal() != null && models.boundVersion() > 0) {
                    if (importedBounds == null) importedBounds = new CountModelViews.BoundCursor();
                    int bounds = models.importProofBounds(view, importedBounds, solver);
                    if (bounds > 0) budget.note("count_view_facts", "destination=" + view.name() + "; engine=" + engine + "; certified_bounds=" + bounds);
                }
                int imported = models.importConflicts(view, importedConflicts, this, solver);
                if (imported > 0) budget.note("count_view_conflicts", "destination=" + view.name() + "; engine=" + engine + "; imported=" + imported);
                int linear = models.importCuts(view, importedCuts, this, solver);
                if (linear > 0) budget.note("count_view_cuts", "destination=" + view.name() + "; engine=" + engine + "; imported=" + linear);
                if (deliveredRoots < models.boundVersion() && solver.acceptsLiveBounds()) {
                    int bounds = transferRootBounds(quantum, budget, models);
                    if (bounds > 0) budget.note("count_view_facts", "destination=" + view.name() + "; engine=" + engine + "; live_bounds=" + bounds);
                }
            }
        }

        void publish(CountModelViews models) {
            if (specialist instanceof CountNetwork flow) flow.publishBounds(models, view);
            var learned = solver != null ? solver.learnedConflicts() : cdcl != null ? cdcl.learnedConflicts() : List.<CountConflict>of();
            if (!learned.isEmpty()) models.publishConflicts(view, scope, learned, publishedConflicts, this);
            if (solver != null || specialist instanceof CountPackingCore) {
                var cuts = solver != null ? solver.sharedRows() : ((CountPackingCore) specialist).sharedRows();
                models.publishCuts(view, cuts, publishedCuts, this);
            }
        }

        /** Only this retained solver can consume the owning view's roots.
         * A partial scan never acknowledges a publication that came later. */
        private int transferRootBounds(long quantum, PlanningBudget budget, CountModelViews models) {
            if (deliveredRoots >= models.boundVersion() || budget.proofJournal() != null || !models.sharesBounds(view)) return 0;
            // Check the conflict-delivery share before each atomic, fully
            // charged side. A tiny batch need not open a transfer at all.
            long allowance = Math.min(quantum, budget.remainingWork()) / 32;
            if (allowance == 0) return 0;
            int sides = 2 * models.original().lower().length;
            if (liveBounds == null) liveBounds = new CountFactCursor();
            liveBounds.bind(models, view, solver, false);
            if (!liveBounds.ready(sides, budget)) return 0;
            if (liveBounds.next == 0) readingRoots = models.boundVersion();
            int count = 0;
            long start = budget.threadTicks();
            for (; liveBounds.next < sides; liveBounds.advance()) {
                if (!solver.acceptsLiveBounds() || budget.workSince(start) >= allowance) return count;
                int side = models.nextBoundSide(liveBounds.next);
                if (side < 0) break;
                liveBounds.next = side;
                budget.check();
                var endpoint = models.changedBound(view, side);
                if (endpoint == null) continue;
                if (solver.learnBound(endpoint, liveBounds)) count++;
                if (liveBounds.waiting()) return count;
            }
            deliveredRoots = readingRoots;
            liveBounds.next = 0;
            return count;
        }

        void close() {
            if (solver != null) solver.close();
            if (cdcl != null) cdcl.close();
            if (jump != null) jump.close();
            if (specialist != null) specialist.close();
            if (proposalBudget != null) proposalBudget.release(proposalBytes);
            proposalBudget = null;
            proposalBytes = 0;
            proposal = null;
            liveBounds = null;
            scope = null;
            solver = null;
            cdcl = null;
            jump = null;
            specialist = null;
            covering = false;
        }

        boolean step() {
            if (proposal != null) return true;
            if (specialist != null) return specialist.step();
            return cdcl != null ? cdcl.step() : jump != null ? jump.step() : solver.step();
        }

        long progress() {
            if (proposal != null) return 1;
            if (specialist != null) return specialist.progress();
            return cdcl != null ? cdcl.progress() : jump != null ? jump.progress() : solver.progress();
        }

        BigInteger[] counts() {
            if (proposal != null) return proposal;
            if (specialist != null) return specialist.counts();
            return cdcl != null ? cdcl.counts() : jump != null ? jump.counts() : solver.counts();
        }

        boolean infeasible() {
            if (specialist != null)
                return covering && specialist instanceof CountContinuation.WithProof proof &&
                        !proof.paused() && proof.infeasible();
            return cdcl != null ? cdcl.infeasible() : solver != null && solver.infeasible();
        }
    }

    private enum Engine {

        LCG,
        RESOURCE_FLOW,
        TRANSPORT,
        INTEGER_LP,
        INTEGER_LP_HINT,
        PB,
        LOCKS,
        JUMP,
        SEPARATOR,
        MITM,
        GROUPED_PARTITION,
        PRICED_TABLE,
        TIGHT_FACE,
        RELAXATION_NEIGHBORHOOD,
        PACKING_CORE,
        POPULATION,
        EQUALITY_SUPPORT,
        EQUALITY_DOMAINS,
        EQUALITY_MESSAGE,
        DOMAIN,
        DIAGRAM,
        BOOLEAN,
        DIOPHANTINE;

        boolean initialTrial() {
            return this == TRANSPORT || this == PRICED_TABLE || this == TIGHT_FACE;
        }

        boolean provesInfeasibility() {
            return this == LCG || this == INTEGER_LP || this == PB || this == LOCKS || this == RESOURCE_FLOW;
        }
    }

    CountViewSearch(CountModelViews models, PlanningBudget budget) {
        this.models = models;
        this.budget = budget;
    }

    // The initial compiled portfolio already has a fixed grant. If the
    // ordinary quarter-request handoff interrupts a productive LCG search,
    // let the portfolio use up to a third of the original remaining work
    // inside that grant. Capture both deadlines once, never on resumption.
    void resumeCompiled(long allowance) {
        long remaining = budget.remainingWork();
        resume(allowance);
        if (models.reduced() == null ||
                policy.mode() != CountPortfolioPolicy.Mode.FIRST_WITNESS) return;
        // Keep the ordinary handoff when a dense elimination of the
        // remaining coordinates looks affordable. Its cubic work estimate
        // only affects ordering, never eligibility or a negative result.
        long free = models.reduced().shape().unfixed();
        if (free * free * free > remaining)
            compiledUntil = saturatedAdd(work, Math.min(allowance, remaining / 3));
    }

    /** Try the sole capacity row on the original incidence matrix before
     * dense reductions. Reuse this same arm if ordinary searches are needed.
     * The initial handoff uses the normal quarter-request ceiling. */
    boolean startResourceFlow() {
        var view = models.original();
        if (budget.proofJournal() != null || !view.shape().singleResource()) return false;
        addSearch(view, Engine.RESOURCE_FLOW);
        until = saturatedAdd(work, budget.remainingWork() / 4);
        return true;
    }

    /** Narrow the original matrix to a flow, then repair every omitted row.
     * All visits use the normal portfolio service and parent deadline. */
    boolean startTransport() {
        var view = models.original();
        if (!searches.isEmpty() || !view.shape().transport() || budget.proofJournal() != null ||
                policy.mode() != CountPortfolioPolicy.Mode.FIRST_WITNESS) return false;
        addSearch(view, Engine.TRANSPORT);
        until = saturatedAdd(work, continuationGrant(CountPortfolioPolicy.MAX_QUANTUM));
        return true;
    }

    /** A bounded first visit, retaining the same frontier on a quiet batch. */
    boolean startPricedSearch(BitSet tight) {
        return startPricedSearch(tight,null);
    }

    boolean startPricedSearch(BitSet tight, BitSet mirrored) {
        var view = models.original();
        var shape = view.shape();
        if (counts != null || policy.mode() != CountPortfolioPolicy.Mode.FIRST_WITNESS) return false;
        // One visit per strategy. A finished table must still yield
        // the tight rows to a different solver. If a frontier is merely
        // parked it already belongs to the general portfolio.
        boolean table = shape.pricedTables() || mirrored != null;
        for (var s : searches) {
            if (!s.done) return false;
            if (s.engine == Engine.PRICED_TABLE) table = false;
            else if (s.engine != Engine.TRANSPORT) return false;
        }
        if (!table && tight == null) return false;
        long remaining = budget.remainingWork();
        long audit = shape.terms() + 2L * shape.variables() + view.rows().size();
        long trial = policy.trial(remaining, shape.cost() + audit, audit);
        if (trial <= 0) return false;
        // Keep the same residual share as the equality-message frontier,
        // and also fund restoration and a competing initial visit.
        long allowance = remaining - Math.max(remaining / 8, audit + trial);
        if (allowance < trial) return false;
        var domains = models.domains(view);
        CountContinuation frontier = table ? CountCarrierProjection.create(view.rows(),
                domains.lower(), domains.upper(), budget, trial, mirrored) : null;
        Engine engine = Engine.PRICED_TABLE;
        if (frontier == null && tight != null) {
            engine = Engine.TIGHT_FACE;
            if (shape.unfixed() > tight.cardinality())
                frontier = CountRouteSupports.open(view.rows(), tight, domains.lower(), domains.upper(), budget, allowance, trial);
            if (frontier == null)
                frontier = CountTightFace.open(view.rows(), tight, domains.lower(), domains.upper(), budget, allowance, trial);
            if (frontier == null)
                frontier = CountTightBox.open(view.rows(), tight, domains.lower(), domains.upper(), budget, allowance, trial);
        }
        if (frontier == null) return false;
        var search = new Search(view, policy.add(shape.cost(), engine), engine);
        search.specialist = frontier;
        searches.add(search);
        policy.selected(search.scheduling);
        search.batchPending = true;
        active = search;
        until = saturatedAdd(work, allowance);
        return true;
    }

    // An advertised completion must fit the same grant that resume() can
    // actually open. Otherwise the owner can requeue an unchanged view
    // forever with the last few work units still unspent.
    private long continuationGrant(long allowance) {
        return Math.min(allowance, budget.remainingWork() / 4);
    }

    private long completionGrant(long opportunity) {
        return continuationGrant(Math.min(262144, opportunity));
    }

    void resume(long allowance) {
        if (allowance <= 0 || infeasible) throw new IllegalStateException("Invalid view search continuation");
        counts = null;
        compiledUntil = 0;
        until = saturatedAdd(work, continuationGrant(allowance));
        long before = budget.threadTicks();
        try { prepareViews(); }
        finally { commonSince(before); }
    }

    private void prepareViews() {
        models.resumeInitialBounds(until - work);
        // An adopted specialist must not suppress the proving engines' first
        // visit. Once those exist, do not rescan domains at every handoff.
        for (var view : models.available()) if (unprepared(view)) {
            boolean binary = binary(view);
            if (budget.proofJournal() == null && view.shape().resourceRow() >= 0 &&
                    view == models.original())
                addSearch(view, Engine.RESOURCE_FLOW);
            addSearch(view, Engine.LCG);
            // The weighted Boolean engine has different propagation, phase
            // saving and conflicts. Retain that complementary search too;
            // repeatedly restarting a short PB attempt discards its learning.
            if (binary) {
                addSearch(view, Engine.PB);
                addSearch(view, Engine.LOCKS);
                if (policy.mode() != CountPortfolioPolicy.Mode.PROOF) addSearch(view, Engine.JUMP);
            }
        }
        addStrideScout();
        addGroupedPartition();
        // Once the compiler exposes finite original domains, a small packing
        // core need not wait for every unrelated representation to stall twice.
        if (!addPackingCore() && waiting != null && !hasGroupedPartition() &&
                searches.stream().noneMatch(this::pendingMessageCompletion)) retryEquality(true);
    }

    /** Observe an already owned, eligible frontier; do not construct a new scout. */
    long packingContinuationQuantum() {
        return packingContinuationQuantum(0);
    }

    long packingContinuationQuantum(long completedCompetingWork) {
        return packingContinuationQuantum(completedCompetingWork, false);
    }

    /** Complement an ordinary packing search until the first trial closes.
     * Later repairs retain their normal portfolio and LP continuation routes. */
    long packingScoutQuantum(long completedCompetingWork) {
        return packingContinuationQuantum(completedCompetingWork, true);
    }

    private long packingContinuationQuantum(long completedCompetingWork, boolean initialOnly) {
        if (completedCompetingWork < 0) throw new IllegalArgumentException("Negative completed effort");
        for (Search search : searches) {
            if (!search.done && search.scheduling.eligible && search.progress > 0 &&
                    search.specialist instanceof CountPackingCore packing && packing.remainingAllowance() > 0 &&
                    (!initialOnly || packing.initialOpportunity())) {
                // A productive LP can spend a much larger batch outside this
                // portfolio. One repeatedly tiny candidate sample need not be
                // fair service, even when both frontiers retain their state.
                // Compensate for measured competing work, capped at one normal
                // portfolio batch and the candidate's original local ceiling.
                long quantum = Math.max(policy.quantum(search.scheduling, budget.remainingWork()),
                        Math.min(CountPortfolioPolicy.MAX_QUANTUM, completedCompetingWork));
                quantum = Math.max(quantum, Math.min(1_048_576, packing.roundingContinuationWork()));
                return Math.min(quantum, Math.min(packing.remainingAllowance(), budget.remainingWork()));
            }
        }
        return 0;
    }

    /** Consume each unsuccessful complementary attempt's measured cost once.
     * This only cools extra companion service; the retained portfolio stays live. */
    long takePackingCooldown() {
        long result = 0;
        for (Search search : searches) if (search.specialist instanceof CountPackingCore packing) {
            long measured = packing.failedRoundingWork();
            result = saturatedAdd(result, measured - search.observedRoundingWork);
            search.observedRoundingWork = measured;
        }
        return result;
    }

    boolean hasGroupedPartition() {
        return searches.stream().anyMatch(search -> !search.done && search.scheduling.eligible &&
                search.engine == Engine.GROUPED_PARTITION);
    }

    /** Continue a selected allocation opportunity, including newly checked residual depths. */
    long allocationCompletionQuantum() {
        // Exact capacity groups admit a self-contained allocation search.
        // Packing/LP neighborhoods still need their existing interleaved
        // service: running their repair alone can delay useful competing cuts.
        for (Search search : searches) if (pendingAllocationCompletion(search))
            return completionGrant(search.continuationLimit - search.work);
        return 0;
    }

    /** Honor only the fixed, owned completion window after initial service.
     * No new frontier, memory reservation or grant is created by observation. */
    long roundingCompletionQuantum() {
        for (Search search : searches) if (!search.done && search.scheduling.eligible &&
                search.specialist instanceof CountPackingCore packing && packing.roundingContinuationWork() > 0)
            return completionGrant(packing.roundingContinuationWork());
        return 0;
    }

    CountPackingCore activePackingCompletion() {
        for (Search search : searches) if (!search.done && search.scheduling.eligible &&
                search.specialist instanceof CountPackingCore packing && packing.expandedCompletionWork() > 0) return packing;
        return null;
    }

    /** A single captured opportunity for a narrow equality candidate, never a renewed grant. */
    long messageCompletionQuantum() {
        for (Search search : searches) if (pendingMessageCompletion(search))
            return completionGrant(search.continuationLimit - search.work);
        return 0;
    }

    private void addGroupedPartition() {
        if (groupedPartitionAttempted || policy.mode() == CountPortfolioPolicy.Mode.PROOF) return;
        for (var view : models.available()) {
            // Capacity groups are often clearer before substitution. Keep
            // that original representation eligible before compilation,
            // while allowing a later new view one admission check too.
            var last = partitionViews.get(view);
            long room = budget.availableBytes() / 8;
            if (last != null && last.pendingBytes() != 0 && last.pendingBytes() <= room) last = null;
            long version = budget.proofJournal() == null ? models.boundVersion() : 0;
            if (last != null && (version <= last.version() || last.fixed() >= view.shape().unfixed())) continue;
            // Root coordinates can use the publisher's count directly. In
            // an affine view x=2y, x<=1 can fix y even with x still free.
            int fixed = models.fixedColumns();
            boolean direct = view.substitution() == null && view.lower() == models.original().lower() &&
                    view.upper() == models.original().upper();
            if (last != null && direct && fixed <= last.fixed()) continue;
            // Only shared boxes can reuse this count without a projection.
            if (direct && view.shape().unfixed() - fixed > CountGroupedPartition.MAX_ACTIVE_COLUMNS) continue;
            // A memory refusal is not a structural rejection. If neither
            // engine fits, defer even the scan. If only one fits, recheck
            // once when the other workspace becomes affordable.
            int n = view.lower().length, rows = view.rows().size();
            long entries = view.shape().terms();
            long scalar = CountGroupedPartition.workspace(n, rows, entries);
            long vector = CountVectorPartition.workspace(n, rows, entries);
            if (Math.min(scalar, vector) > room) continue;
            long pending = Math.max(scalar, vector);
            var domains = models.domains(view);
            if (domains.version() == 0) fixed = 0;
            else if (!direct) {
                fixed = 0;
                for (int i = 0; i < domains.size(); i++) {
                    budget.check();
                    if (!view.lower()[i].equals(view.upper()[i]) &&
                            domains.lower(i).equals(domains.upper(i))) fixed++;
                }
            }
            partitionViews.put(view, new PartitionCheck(version, fixed, pending > room ? pending : 0));
            // Tightenings coalesce until this handoff. Only a change in
            // the free columns can re-open a declined structural probe.
            if (last != null && fixed <= last.fixed()) continue;
            if (view.shape().unfixed() - fixed > CountGroupedPartition.MAX_ACTIVE_COLUMNS) continue;
            var input = CountGroupedPartition.inspect(view.rows(), domains.lower(), domains.upper(),
                    budget, CountPortfolioPolicy.MIN_QUANTUM, true);
            if (input == null) continue;
            CountContinuation partition = CountGroupedPartition.create(input, budget, CountPortfolioPolicy.MIN_QUANTUM);
            // Vector allocation requires single-sign rows and at least four
            // capacity groups after fixed terms are removed. The compiler
            // already visits those terms: do not copy/reduce an inapplicable model to
            // rediscover that fact before the ordinary engines' first turn.
            // New shared bounds may fix the offending coordinates, so a
            // hint from the declared domains cannot reject that new scope.
            if (partition == null && (view.shape().vectorAllocation() || domains.version() != 0))
                partition = CountVectorPartition.create(input, budget, CountPortfolioPolicy.MIN_QUANTUM);
            if (partition == null) continue;
            Search search = new Search(view, policy.add(view.shape().cost(), Engine.GROUPED_PARTITION), Engine.GROUPED_PARTITION);
            search.specialist = partition;
            searches.add(search);
            groupedPartitionAttempted = true;
            return;
        }
    }

    /** Do not displace cheap compilation or existing engines' initial visits with another LCG. */
    private boolean addIntegerLp() {
        if (integerLpAttempted || !models.compiledAlternatives()) return false;
        int finite = budget.proofJournal() == null ? models.finiteGains() : 0;
        if (lpViews == models.viewCount() && lpFinite == finite) return false;
        var candidates = viewsByCost();
        lpViews = candidates.size();
        lpFinite = finite;
        long started = budget.threadTicks();
        long limit = 0;
        for (var view : candidates) {
            var shape = view.shape();
            if (shape.unfixed() == 0) continue;
            long restoration = 2L * shape.variables() + shape.terms() + view.rows().size();
            // Pay a single admission window for all representations, including
            // scans and completion of unrepresented coordinates.
            limit = Math.max(limit, policy.trial(budget.remainingWork(),
                    4L * (shape.cost() + view.rows().size()) + restoration, restoration));
            long room = limit - budget.workSince(started) - CountIntegerLpLearning.MIN_VISIT;
            if (room <= 0 || models.boundVersion() > 0 && budget.proofJournal() == null &&
                    room <= models.original().lower().length && models.sharesBounds(view)) continue;
            var domains = models.domains(view);
            var low = domains.lower();
            var high = domains.upper();
            int anchor = CountIntegerLpLearning.support(view.rows(), low, high, budget,
                    limit - budget.workSince(started) - CountIntegerLpLearning.MIN_VISIT);
            if (anchor < 0) continue;
            integerLpAttempted = true;
            try (var probe = new CountIntegerLpLearning();
                 var result = probe.solve(view.rows(), low, high, anchor, budget,
                         limit - budget.workSince(started))) {
                if (result == null) return false;
                boolean added = false;
                // An exact count witness is useful even when no new cut exists.
                // Checking it consumes the scout's existing allowance, and the
                // one-shot proposal cannot prove infeasibility or restart LCG.
                if (policy.mode() != CountPortfolioPolicy.Mode.PROOF)
                    added = retainLpProposal(view, domains, result.integerPoint, limit - budget.workSince(started));
                if (result.cut != null && !view.rows().contains(result.cut.row())) {
                    var search = new Search(view, policy.add(shape.cost(), Engine.INTEGER_LP), Engine.INTEGER_LP);
                    search.lpFocus = anchor;
                    searches.add(search);
                    models.publishCuts(view, List.of(result.cut), 0, this);
                    budget.note("count_integer_lp_scout", "certified_cut; retained_arm; view=" + view.name());
                    added = true;
                }
                return added;
            }
        }
        return false;
    }

    /** Complete missing coordinates only as a candidate, then check every original view row and domain. */
    private boolean retainLpProposal(CountModelViews.View view, CountModelViews.Domains domains,
                                     BigInteger[] suggested, long limit) {
        if (suggested == null || suggested.length != domains.size() || limit <= 0) return false;
        long started = budget.threadTicks(), bytes = 256L + 8L * suggested.length;
        for (int i = 0; i < suggested.length; i++) {
            if (budget.workSince(started) >= limit) return false;
            budget.check();
            var value = suggested[i] == null ? domains.lower(i) : suggested[i];
            bytes += 48L + (value.bitLength() + 7L) / 8;
        }
        if (bytes > budget.availableBytes() / 8 || !budget.tryReserve(bytes)) return false;
        try {
            var point = suggested.clone();
            boolean moved = false;
            for (int i = 0; i < point.length; i++) {
                if (budget.workSince(started) >= limit) return false;
                budget.check();
                if (point[i] == null) point[i] = domains.lower(i);
                else moved |= !point[i].equals(domains.lower(i));
                if (point[i].compareTo(domains.lower(i)) < 0 ||
                        domains.upper(i) != null && point[i].compareTo(domains.upper(i)) > 0) return false;
            }
            for (var row : view.rows()) {
                if (budget.workSince(started) >= limit) return false;
                budget.check();
                var total = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    if (budget.workSince(started) >= limit) return false;
                    budget.check();
                    var value = point[term.getKey()];
                    budget.operation(PlanningBudget.Operation.INTEGER, Math.max(value.bitLength(), term.getValue().bitLength()));
                    total = total.add(value.multiply(term.getValue()));
                }
                if (total.compareTo(row.upper()) > 0) {
                    // The optional jump keeps its own admission and original grant.
                    // Its constructor clips this start to the latest shared domains.
                    if (moved && jumpStart == null && view.semantics() == CountModelViews.Semantics.EQUIVALENT &&
                            CountJump.supportsSize(point.length, view.rows().size(), view.shape().terms()) &&
                            searches.stream().noneMatch(search -> search.engine == Engine.JUMP)) {
                        jumpStart = new JumpStart(view, point, bytes);
                        bytes = 0;
                    }
                    return false;
                }
            }
            Search search = new Search(view, policy.add(view.shape().cost(), Engine.INTEGER_LP_HINT), Engine.INTEGER_LP_HINT);
            search.proposal = point;
            search.proposalBudget = budget;
            search.proposalBytes = bytes;
            searches.add(search);
            bytes = 0;
            budget.note("count_integer_lp_scout", "checked_point; candidate_only; view=" + view.name());
            return true;
        } finally { budget.release(bytes); }
    }

    /** Transfer an already-paid frontier, only in its unchanged reduced coordinate scope. */
    boolean retain(CountReduction reduction, CountContinuation frontier) {
        if (!frontier.paused()) return false;
        var view = models.reduced();
        if (view == null) {
            models.addReduced(reduction);
            view = models.reduced();
        }
        if (view == null || !frontier.matches(view.rows(), view.lower(), view.upper())) return false;
        Engine engine = frontier instanceof CountSeparator ? Engine.SEPARATOR :
                frontier instanceof CountMeetInMiddle ? Engine.MITM :
                frontier instanceof CountDomainSearch ? Engine.DOMAIN :
                frontier instanceof CountDecisionDiagram ? Engine.DIAGRAM :
                frontier instanceof CountDiophantine ? Engine.DIOPHANTINE :
                frontier instanceof CountBoolean ? Engine.BOOLEAN : null;
        if (engine == null) throw new IllegalArgumentException("Unknown count continuation");
        for (Search search : searches) if (search.view == view && search.engine == engine) return false;
        Search search = new Search(view, policy.add(view.shape().cost(), engine), engine);
        search.specialist = frontier;
        // matches() established identical rows and intervals. The continuation
        // still decides whether it completed an exact proof or only a trial.
        search.covering = true;
        search.progress = frontier.progress();
        search.work = frontier.work();
        search.scheduling.eligible = policy.mode() != CountPortfolioPolicy.Mode.PROOF;
        policy.selected(search.scheduling);
        policy.feedback(search.scheduling, frontier.work(), frontier.progress());
        searches.add(search);
        budget.note("count_continuation", "adopted; engine=" + engine.name().toLowerCase(Locale.ROOT) +
                "; work=" + frontier.work() + "; same_model_and_domains");
        return true;
    }

    private void addSearch(CountModelViews.View view, Engine engine) {
        if (searches.stream().noneMatch(search -> search.view == view && search.engine == engine))
            searches.add(new Search(view, policy.add(view.shape().cost(), engine), engine));
    }

    private void addStrideScout() {
        if (policy.mode() == CountPortfolioPolicy.Mode.PROOF) return;
        if (strideScoutAttempted) return;
        var views = models.available();
        var stride = views.stream().filter(view -> view.name().equals("stride")).findFirst().orElse(null);
        if (stride == null) return;
        // Compare with the coordinates the existing specialist paths consume,
        // rather than treating ordinary affine elimination as a stride benefit.
        var reduced = models.reduced();
        if (reduced == null) return;
        // A delayed view can arrive near the end of a grant. Check both
        // boxes together before scanning either one for a new specialist.
        long scan = (long) stride.shape().variables() + reduced.shape().variables()
                + stride.shape().terms() + reduced.shape().terms();
        if (scan > continuationGrant(until - work)) return;
        strideScoutAttempted = true;
        Engine engine = null;
        if (separatorDomains(stride) && !separatorDomains(reduced)) engine = Engine.SEPARATOR;
        else if (CountMeetInMiddle.scoutWork(stride.rows(), stride.lower(), stride.upper(), budget) > 0 &&
                CountMeetInMiddle.scoutWork(reduced.rows(), reduced.lower(), reduced.upper(), budget) == 0)
            engine = Engine.MITM;
        if (engine != null) {
            searches.add(new Search(stride, policy.add(stride.shape().cost(), engine), engine));
            budget.note("count_stride_scout", "new_domain_admission; engine=" + engine.name().toLowerCase(Locale.ROOT) + "; bounded_equivalent_domain");
        }
    }

    private boolean separatorDomains(CountModelViews.View view) {
        if (view.lower().length > 256 || view.rows().size() > 2048) return false;
        for (int i = 0; i < view.lower().length; i++) {
            budget.check();
            if (view.upper()[i] == null) return false;
            BigInteger width = view.upper()[i].subtract(view.lower()[i]);
            if (width.signum() < 0 || width.compareTo(BigInteger.valueOf(31)) > 0) return false;
        }
        return true;
    }

    private boolean binary(CountModelViews.View view) {
        if (!CountCdcl.supportsShape(view.lower().length, view.rows().size(), view.shape().terms())) return false;
        for (int i = 0; i < view.lower().length; i++) {
            budget.check();
            var upper = view.upper()[i];
            if (!view.lower()[i].equals(upper) && !IntegerBounds.consecutive(view.lower()[i], upper)) return false;
        }
        return true;
    }

    boolean step() {
        if (counts != null || infeasible) return true;
        if (work >= until) {
            if (work >= compiledUntil || searches.stream().noneMatch(search ->
                    search.engine == Engine.LCG && !search.done && search.scheduling.eligible &&
                    search.progress > 0 && policy.idleSlices(search.scheduling) == 0)) return true;
            until = compiledUntil;
            budget.note("count_view_continuation", "productive_lcg; remaining=" + (until - work));
        }
        long before = budget.threadTicks();
        boolean completedSlice = false;
        boolean rejectedRestoration = false;
        long gained = 0;
        long scoutTicks = 0;
        try {
            if (active == null) {
                active = select();
                if (active == null) return true;
            }
            if (!active.batchPending) {
                // The parent allowance controls when step() yields, not when a
                // retained solver finishes its batch. Carry unfinished batches
                // across parent handoffs and publish feedback only on completion.
                long quantum = policy.quantum(active.scheduling, budget.remainingWork());
                // The Boolean walk crosses temporary violation barriers before
                // establishing a new best point. Keep its full bounded batch.
                // A later general-integer scout starts with the policy's normal
                // sample; bypassing that limit can displace established exact
                // searches under a tight request budget.
                // Pricing constructs one flow over many augmentations. Use a
                // full portfolio batch and yield between paths on long runs.
                // A population keeps its parents and random stream across batches.
                if (active.engine == Engine.POPULATION || active.engine == Engine.RESOURCE_FLOW ||
                        active.engine == Engine.JUMP && !active.integerJump)
                    quantum = Math.min(CountPortfolioPolicy.MAX_QUANTUM, budget.remainingWork());
                if (quantum <= 0) {
                    // Another worker can consume the shared last unit between
                    // parent handoffs. Report budget exhaustion, not an invalid
                    // resume(0) on a retained solver.
                    budget.requireSearchRoom();
                    active = null;
                    return true;
                }
                policy.selected(active.scheduling);
                active.sliceWork = 0;
                var hint = active.integerJump ? jumpStart : null;
                // Equal dimensions do not imply the same bounds or inverse map.
                var initial = hint != null && hint.view == active.view ? hint.point : null;
                active.resume(quantum, budget, models, initial);
                if (hint != null) dropJumpStart();
                if (initial != null) budget.note("count_integer_lp_scout", "repair_seed; view=" + active.view.name());
                active.batchPending = true;
            }
            if (!stepActive()) return false;
            long progress = active.progress();
            gained = Math.max(0, progress - active.progress);
            active.progress = progress;
            completedSlice = true;
            BigInteger[] candidate = active.counts();
            infeasible = active.infeasible() && active.view.semantics().transfersProof();
            // Restore the point under its original rows before spending
            // any budget on sharing search hints with other views.
            if (candidate == null && !infeasible) {
                long priorRoots = models.boundVersion();
                if (!active.infeasible() && active.solver != null && active.solver.rootVersion() > active.publishedRoots &&
                        active.solver.publishRoots(models, active.view, active.publishedRoots)) {
                    active.publishedRoots = active.solver.rootVersion();
                    if (active.deliveredRoots == priorRoots) active.deliveredRoots = models.boundVersion();
                }
                active.publish(models);
            }
            if (candidate != null) {
                long restoreStarted = budget.threadTicks();
                counts = models.restoreAndCheck(active.view, candidate);
                restorationWork = budget.workSince(restoreStarted);
                if (counts != null) {
                    candidateMode = active.scheduling.selectedMode;
                    candidateSource = active;
                    candidateOrigin = new CandidateOrigin(++candidateSequence, active.view.name(), active.engine.name().toLowerCase(Locale.ROOT));
                    active.candidates++;
                } else rejectedRestoration = true;
            }
            if (!active.paused()) {
                if (counts == null && active.specialist instanceof CountPackingCore packing &&
                        policy.mode() != CountPortfolioPolicy.Mode.PROOF) {
                    long started = budget.threadTicks();
                    try {
                        var frontier = packing.continuedPopulation();
                        if (frontier != null) {
                            var search = new Search(active.view, policy.add(active.view.shape().cost(), Engine.POPULATION),
                                    Engine.POPULATION);
                            search.specialist = frontier;
                            // Identity coordinates only. We reprice against the original rows.
                            if (active.view.inverse() == null) paymentSource = search;
                            // A paid frontier can pass on its service preference
                            // up to its own measured work. Never grant more work.
                            search.continuationCheckpoint = packing.work();
                            searches.add(search);
                        }
                    } finally {
                        scoutTicks = budget.threadTicks() - started;
                        commonWork(shared.addTicks(scoutTicks));
                    }
                }
                active.done = true;
                active.scheduling.retired = true;
                active.close();
            }
            budget.note("count_view", active.view.name() + "; engine=" + active.engine.name().toLowerCase(Locale.ROOT) + "; slices=" + policy.selections(active.scheduling) + "; progress=" + gained + "; witness=" + (counts != null) +
                    "; proven_infeasible=" + infeasible + "; retained=" + !active.done);
            // The startup call precedes ordinary presolve. A quiet batch
            // hands control back to the owner, retaining the exact frontier.
            if (active.engine.initialTrial() &&
                    searches.stream().allMatch(s -> s == active || s.done && s.engine.initialTrial())) {
                if (active.done || gained == 0 && policy.idleSlices(active.scheduling) != 0) return true;
                // During local enumeration a completed block says nothing
                // about the joint allocation. Yield to a runnable partition
                // after startup, retaining the table for its next turn.
                if (active.specialist instanceof CountCarrierProjection table && table.buildingBlocks() &&
                        policy.selections(active.scheduling) == 1) {
                    long started = budget.threadTicks();
                    try {
                        addGroupedPartition();
                        return groupedPartitionAttempted;
                    } finally {
                        scoutTicks = budget.threadTicks() - started;
                        commonWork(shared.addTicks(scoutTicks));
                    }
                }
                return false;
            }
            // Let complementary arithmetic/source strategies run when every
            // live representation has stalled. A later resume keeps the exact
            // queues and clauses; this handoff is neither failure nor closure.
            boolean stalled = true;
            int visits = Integer.MAX_VALUE;
            for (Search search : searches) {
                if (search.done || !search.scheduling.eligible) continue;
                int idle = policy.idleSlices(search.scheduling);
                if (search == active && search.scheduling.selectedMode == policy.mode())
                    idle = gained > 0 ? 0 : idle + 1;
                if (idle < 2) stalled = false;
                visits = Math.min(visits, policy.selections(search.scheduling));
            }
            boolean sampled = stalled || visits >= 2;
            // One representation can get several slices while others still
            // have one. After every first visit, let sparse equation searches
            // compete with that lead. Keep other scouts on their usual turn.
            boolean equations = visits == 1 && policy.selections(active.scheduling) > 1 &&
                    active.engine == Engine.LCG && policy.mode() == CountPortfolioPolicy.Mode.FIRST_WITNESS &&
                    !sampledEqualityMessage && models.reduced() != null;
            boolean projected = active.engine == Engine.LCG && active.view == projectedPacking &&
                    policy.mode() != CountPortfolioPolicy.Mode.PROOF;
            if ((sampled || equations || projected) && counts == null && !infeasible) {
                long scoutStarted = budget.threadTicks();
                boolean added;
                try {
                    if (projected) {
                        packingCoreAttempted = false;
                        projectedPacking = null;
                    }
                    added = projected && addPackingCore();
                    if (!added && sampled) added = addIntegerLp() || addRelaxationNeighborhood() || addPackingCore();
                    if (!added && (sampled || equations)) added = addEqualityScout(sampled);
                    if (added || (sampled && addIntegerJump())) stalled = false;
                } finally {
                    long addedTicks = budget.threadTicks() - scoutStarted;
                    scoutTicks += addedTicks;
                    commonWork(shared.addTicks(addedTicks));
                }
            }
            // An owned allocation completion opportunity can cross a quiet
            // phase (for example, kernel search before box enumeration). The
            // outer coordinator must not interpret two idle feedback batches
            // as surrendering that already bounded opportunity. Keep ordinary
            // owner deadlines: another resume cannot renew its work ceiling.
            if (stalled && searches.stream().anyMatch(this::pendingAllocationCompletion)) stalled = false;
            if (stalled && searches.stream().anyMatch(this::pendingMessageCompletion)) stalled = false;
            return counts != null || infeasible || stalled;
        } finally {
            long ticks = budget.threadTicks() - before;
            work += charges.addTicks(ticks);
            if (active != null) {
                // A new engine's admission/proof preparation is common work,
                // not a cost penalty on the engine whose slice just completed.
                long service = active.charges.addTicks(ticks - scoutTicks);
                active.work += service;
                active.sliceWork += service;
                if (completedSlice) policy.feedback(active.scheduling, active.sliceWork, gained);
                // Include the decisive solver step; publishing before this
                // accounting made a one-step proof appear to cost no work.
                if (completedSlice && infeasible) {
                    long common = takeCommonWork();
                    policy.candidateFeedback(CountPortfolioPolicy.Mode.PROOF, active.scheduling, active.work, common, true, true);
                    budget.note("count_candidate_cost", "mode=PROOF; solver_work=" + active.work + "; common_work=" + common + "; outcome=PROVEN_INFEASIBLE");
                } else if (rejectedRestoration) {
                    long common = takeCommonWork();
                    policy.candidateFeedback(active.scheduling.selectedMode, active.scheduling,
                            Math.max(0, active.work - restorationWork), saturatedAdd(common, restorationWork), true, false);
                    budget.note("count_candidate_cost", "mode=" + active.scheduling.selectedMode + "; common_work=" + common + "; restore_work=" + restorationWork + "; outcome=RESTORE_REJECTED");
                }
                if (active.done || !active.started() || active.paused()) {
                    active.batchPending = false;
                    active = null;
                }
            }
        }
    }

    // Only the failed memory reservation is resumable. No saved facts,
    // guessed bounds or allowance survive an unsuccessful construction.
    private boolean retryEquality(boolean activate) {
        if (waiting == null || policy.mode() == CountPortfolioPolicy.Mode.PROOF ||
                budget.proofJournal() != null || continuationGrant(1) == 0) return false;
        // A competing worker can reserve memory after observation.
        // Requeue via the allocator, but visit each original offer once.
        for (int i = 0, n = waiting.size(); n-- > 0; ) {
            var offer = waiting.get(i);
            if (offer.bytes() > budget.availableBytes() ||
                    offer.engine() != Engine.EQUALITY_MESSAGE && budget.remainingWork() < CountSupportedSearch.MIN_WORK) {
                i++;
                continue;
            }
            if (!activate) return true;
            waiting.remove(i);
            if (tryEquality(offer.view(), offer.engine(), offer.probe())) return true;
        }
        if (waiting.isEmpty()) waiting = null;
        return false;
    }

    private boolean tryEquality(CountModelViews.View view, Engine engine, boolean probe) {
        if (waiting != null) for (var other : waiting)
            if (other.engine() == engine && other.view() == view) return false;
        // Only the allocator can distinguish a memory refusal from a bad
        // shape. It may recover a parked workspace during the attempt.
        Runnable blocked = () -> {
            int n = view.shape().variables(), rows = view.rows().size();
            long terms = view.shape().terms();
            long bytes = engine == Engine.EQUALITY_MESSAGE ? CountMessageSearch.workspaceBytes(n, rows, terms) :
                    CountSupportedSearch.workspaceBytes(n, rows, terms, engine == Engine.EQUALITY_DOMAINS);
            if (waiting == null) waiting = new ArrayList<>();
            waiting.add(new WaitingEquality(view, engine, probe, bytes));
        };
        boolean added = engine == Engine.EQUALITY_MESSAGE ? launchMessage(view, probe, blocked) :
                launchSupport(view, engine == Engine.EQUALITY_DOMAINS, blocked);
        if (added && waiting != null) {
            waiting.removeIf(offer -> offer.engine() == engine);
            if (waiting.isEmpty()) waiting = null;
        }
        return added;
    }

    private long equalityWindow(long estimated) {
        long remaining = budget.remainingWork();
        return Math.min(estimated, remaining - remaining / 8);
    }

    private boolean addEqualityScout(boolean sampled) {
        if (!models.compiledAlternatives() || policy.mode() == CountPortfolioPolicy.Mode.PROOF ||
                budget.proofJournal() != null) return false;
        // Possible capacity rows can overlap. Defer to an actual allocation
        // search, and retain the shape hint only for ordering the scouts.
        boolean hasSupport = false;
        for (var search : searches) {
            if (search.done || !search.scheduling.eligible) continue;
            if (search.engine == Engine.GROUPED_PARTITION || pendingMessageCompletion(search)) return false;
            if (search.engine == Engine.EQUALITY_SUPPORT) hasSupport = true;
        }
        var shape = models.original().shape();
        // Initial models can contain many rows removed by normalization.
        // Use the cheapest visible route when giving the existing message
        // path a first visit. A quote carries no feasibility information.
        long remaining = budget.remainingWork();
        boolean costly = CountMessageSearch.firstPass(shape) > remaining;
        if (costly && !equalityMessageAttempted && (!equalitySupportAttempted || hasSupport)) {
            for (var view : models.available()) {
                if (CountMessageSearch.firstPass(view.shape()) <= remaining) { costly = false; break; }
            }
        }
        boolean hullFirst = shape.vectorAllocation() || costly;
        if (hullFirst && addEqualitySupport(false)) return true;
        if ((!costly || !hasSupport) && addEqualityMessage()) return true;
        if (!hullFirst && addEqualitySupport(false)) return true;
        return sampled && addEqualitySupport(true);
    }

    /** Existing shape metadata only. Stable ties preserve registration order. */
    private List<CountModelViews.View> viewsByCost() {
        var views = new ArrayList<>(models.available());
        views.sort(Comparator.comparingLong(view -> view.shape().cost()));
        return views;
    }

    private boolean addEqualitySupport(boolean discrete) {
        if ((discrete ? equalityDomainsAttempted : equalitySupportAttempted) || !models.compiledAlternatives() ||
                (discrete ? work < 16_777_216 : work == 0) ||
                policy.mode() == CountPortfolioPolicy.Mode.PROOF || budget.proofJournal() != null) return false;
        if (discrete) equalityDomainsAttempted = true;
        else equalitySupportAttempted = true;
        // The smaller affine/finite representations retain their established
        // path. This companion addresses sparse narrow domains above their
        // ambient admission, without constructing a dense high-rank lattice.
        var views = viewsByCost();
        for (var view : views) {
            if (!view.shape().weightedPair() || view.shape().variables() <= 128 || view.shape().variables() > 512 ||
                    view.shape().terms() > 12L * view.shape().variables()) continue;
            Engine engine = discrete ? Engine.EQUALITY_DOMAINS : Engine.EQUALITY_SUPPORT;
            if (tryEquality(view, engine, false)) return true;
        }
        return false;
    }

    private boolean launchSupport(CountModelViews.View view, boolean discrete, Runnable blocked) {
        var domains = models.domains(view);
        var search = CountSupportedSearch.create(view.rows(), domains.lower(), domains.upper(), budget, CountPortfolioPolicy.MIN_QUANTUM, discrete, blocked);
        if (search == null) return false;
        // Interior-domain reasoning has a different cost and trajectory.
        // Keep the successful hull frontier and add one later, bounded
        // candidate instead of restarting or replacing that frontier.
        Engine engine = discrete ? Engine.EQUALITY_DOMAINS : Engine.EQUALITY_SUPPORT;
        Search arm = new Search(view, policy.add(view.shape().cost(), engine), engine);
        arm.specialist = search; searches.add(arm);
        if (!discrete) {
            earlyEqualityMessage = true;
            // Spend at most the estimated first competing sweep as an
            // initial preference. This is not an extra grant.
            arm.continuationLimit = equalityWindow(CountMessageSearch.firstPass(view.shape()));
        }
        return true;
    }

    private boolean addEqualityMessage() {
        if (equalityMessageAttempted || !models.compiledAlternatives() ||
                policy.mode() == CountPortfolioPolicy.Mode.PROOF || budget.proofJournal() != null) return false;
        boolean early = budget.searchWork() < 16_777_216;
        // Reached after the original searches have all stalled or
        // taken their first slices. Probe a sparse coupled model once,
        // without waiting for the later exact domain support checkpoint.
        boolean probe = early && !earlyEqualityMessage;
        if (probe && (work == 0 || sampledEqualityMessage)) return false;
        if (probe) sampledEqualityMessage = true;
        earlyEqualityMessage = false;
        if (!early) equalityMessageAttempted = true;
        // Preserve the cheap exact and supported paths before trying a different
        // value ordering. Declared bounds keep this private candidate independent
        // of arrival timing of shared facts; every result still passes restoration.
        for (var view : viewsByCost()) {
            var shape = view.shape();
            if (!shape.messageRows() || shape.variables() <= (probe ? 48 : 128) || shape.variables() > 512 ||
                    shape.terms() > 12L * shape.variables()) continue;
            if (probe) {
                if (shape.unfixed() <= 48 || shape.terms() <= 2L * shape.unfixed() || shape.coefficientBits() > 16)
                    continue;
            } else if (early && !CountMessageSearch.wideEqualities(view, budget)) continue;
            if (tryEquality(view, Engine.EQUALITY_MESSAGE, probe)) return true;
        }
        return false;
    }

    private boolean launchMessage(CountModelViews.View view, boolean probe, Runnable blocked) {
        var shape = view.shape();
        var candidate = CountMessageSearch.create(view.rows(), view.lower(), view.upper(), budget,
                CountPortfolioPolicy.MIN_QUANTUM, blocked);
        if (candidate == null) return false;
        equalityMessageAttempted = true;
        Search arm = new Search(view, policy.add(view.shape().cost(), Engine.EQUALITY_MESSAGE), Engine.EQUALITY_MESSAGE);
        arm.specialist = candidate;
        long priority = 33_554_432;
        // Paired rows are an estimate of rank used only for scheduling.
        // Hand small nearly determined systems back to the affine kernel
        // early. The message frontier remains resumable.
        if (probe && shape.variables() <= 128 && shape.unfixed() - view.rows().size() / 2 <= 48)
            priority = Math.min(priority, Math.max(CountPortfolioPolicy.MIN_QUANTUM,
                    8L * shape.cost() * shape.variables()));
        arm.continuationLimit = equalityWindow(priority);
        searches.add(arm);
        budget.note("count_message_completion", "view=" + view.name() + "; allowance=" + arm.continuationLimit +
                "; candidate_only; retained_exact_frontiers");
        return true;
    }

    private boolean addRelaxationNeighborhood() {
        if (relaxationNeighborhoodAttempted || !models.compiledAlternatives() ||
                policy.mode() == CountPortfolioPolicy.Mode.PROOF) return false;
        relaxationNeighborhoodAttempted = true;
        var views = viewsByCost();
        for (var view : views) {
            var domains = models.domains(view);
            var repair = CountRelaxationNeighborhood.create(view, domains, budget, CountPortfolioPolicy.MIN_QUANTUM);
            if (repair == null) continue;
            Search search = new Search(view, policy.add(view.shape().cost(), Engine.RELAXATION_NEIGHBORHOOD), Engine.RELAXATION_NEIGHBORHOOD);
            search.specialist = repair; searches.add(search);
            return true;
        }
        return false;
    }

    private boolean packingCanRetry() {
        return packingRetryBytes > 0 && policy.mode() != CountPortfolioPolicy.Mode.PROOF &&
                budget.availableBytes() >= packingRetryBytes && continuationGrant(1) > 0;
    }

    private boolean addPackingCore() {
        if (!models.compiledAlternatives() || policy.mode() == CountPortfolioPolicy.Mode.PROOF ||
                packingCoreAttempted && !packingCanRetry()) return false;
        packingCoreAttempted = true;
        packingRetryBytes = 0;
        var views = viewsByCost();
        CountModelViews.View projected = null;
        for (var view : views) {
            if (CountPackingStructure.supportsSize(view.lower().length)) {
                // Keep the cheap exact visit ahead of optional setup. A
                // single integer arm has a different first-visit quantum.
                if (searches.stream().anyMatch(s -> s.view == view && s.engine == Engine.PB) &&
                        searches.stream().anyMatch(s -> s.view == view && s.engine == Engine.LCG &&
                                !s.done && policy.selections(s.scheduling) == 0)) {
                    projectedPacking = view;
                    return false;
                }
                if (addPackingCore(view)) return true;
            } else if (projected == null && CountPackingStructure.supportsProjection(view))
                projected = view;
        }
        // Protect the first LCG visit on this view. Its workspace might
        // already have been used before the alternatives were compiled.
        if (projected != null) for (var search : searches)
            if (search.engine == Engine.LCG && search.view == projected) {
                if (search.done || policy.selections(search.scheduling) > 0) return addPackingCore(projected);
                projectedPacking = projected;
                break;
            }
        return false;
    }

    private boolean addPackingCore(CountModelViews.View view) {
        projectedPacking = null;
        var offer = models.packingOffer(view);
        var core = models.packingStructure(view) == null ? null :
                offer.start(budget, CountPortfolioPolicy.MIN_QUANTUM);
        if (core == null) {
            long needed = offer.retryBytes();
            if (needed != 0 && (packingRetryBytes == 0 || needed < packingRetryBytes)) packingRetryBytes = needed;
            return false;
        }
        packingRetryBytes = 0;
        Search search = new Search(view, policy.add(view.shape().cost(), Engine.PACKING_CORE), Engine.PACKING_CORE);
        search.specialist = core; searches.add(search);
        return true;
    }

    private boolean addIntegerJump() {
        if (policy.mode() == CountPortfolioPolicy.Mode.PROOF) return false;
        // Give general integer local search one bounded initial opportunity
        // after the exact views have each received an initial and a resumed
        // sample, so initialization alone does not trigger the extra arm.
        // Learned conflicts do not establish that a first witness is close;
        // requiring every view
        // to stop learning at the same time could postpone this arm forever.
        // Later work shares the usual fair policy; do not duplicate the walk
        // on every equivalent representation.
        if (searches.stream().anyMatch(search -> search.engine == Engine.JUMP)) return false;
        var view = models.available().stream().filter(candidate -> CountJump.supportsSize(
                candidate.shape().variables(), candidate.rows().size(), candidate.shape().terms()))
                .min(Comparator.comparingLong(candidate -> candidate.shape().cost())).orElse(null);
        if (view == null) return false;
        Search search = new Search(view, policy.add(view.shape().cost(), Engine.JUMP), Engine.JUMP);
        search.integerJump = true;
        searches.add(search);
        return true;
    }

    private Search select() {
        // Pay each eligible engine's first visit before extending an already
        // productive exact-elimination path. A learned conflict alone never
        // turns a witness task into a proof task or disables other engines.
        boolean sampled = searches.stream().noneMatch(search -> !search.done && search.scheduling.eligible &&
                policy.selections(search.scheduling) == 0);
        if (sampled) for (Search search : searches) if (pendingMessageCompletion(search)) return search;
        if (sampled) for (Search search : searches) if (!search.done && search.scheduling.eligible &&
                search.specialist instanceof CountPackingCore packing && packing.roundingContinuationWork() > 0) return search;
        if (sampled) for (Search search : searches) {
            if (search.done || !search.scheduling.eligible ||
                    !(search.specialist instanceof CountGroupedPartition || search.specialist instanceof CountVectorPartition ||
                            search.specialist instanceof CountRelaxationNeighborhood ||
                            search.specialist instanceof CountPackingCore || search.specialist instanceof CountPackingPopulation) ||
                    search.progress == 0 && !search.inheritedService()) continue;
            // Reachable sums or a usable LP point leave an owned candidate
            // frontier. Give it one bounded completion opportunity after all
            // mandatory first visits. Handoffs never replenish this ceiling.
            // A newly compiled repair is distinct from another slice of the
            // same search. Observe it once, inside the tool's fixed total cap;
            // its local assumptions are never evidence for switching to PROOF.
            if (search.specialist instanceof CountPackingCore packing && packing.completionEpoch() > search.repairCompletionObserved) {
                search.repairCompletionObserved = packing.completionEpoch();
                // Restoring the saved PB frontier is a distinct event. Only
                // the final repair preference compensates for the completed
                // scout's measured cost, once. Request and local caps still pay
                // every operation, including the scout itself.
                long interrupted = packing.phase() == CountPackingCore.Phase.DISTANCE_REPAIR ||
                        packing.phase() == CountPackingCore.Phase.RESUMED_ENUMERATION ? packing.restoredScoutWork() : 0;
                long opportunity = packing.roundingContinuationWork() > 0 ? packing.roundingContinuationWork() :
                        Math.min(packing.remainingAllowance(), saturatedAdd(budget.remainingWork() / 3, interrupted));
                search.continuationLimit = Math.max(search.continuationLimit, saturatedAdd(search.work, opportunity));
            }
            if (search.continuationLimit == 0) {
                long opportunity = search.specialist instanceof CountPackingPopulation ?
                        budget.remainingWork() / 3 :
                        search.specialist instanceof CountPackingCore packing ?
                        Math.min(packing.remainingAllowance(), budget.remainingWork() / 3) :
                        Math.min(4_194_304, search.specialist instanceof CountVectorPartition vector ?
                                continuationGrant(vector.remainingAllowance()) : budget.remainingWork() / 8);
                search.continuationLimit = saturatedAdd(search.work, opportunity);
            }
            extendVectorCompletion(search);
            if (search.work < search.continuationLimit) return search;
            if (search.specialist instanceof CountPackingPopulation population &&
                    policy.mode() != CountPortfolioPolicy.Mode.PROOF) {
                // The walk can claim half the remaining work. One subsequent
                // cardinality proposal can earn at most a third of the new
                // remainder. Other frontiers keep at least a third overall.
                long remaining = budget.remainingWork();
                if (population.offerWalk(remaining / 3, remaining / 2)) return search;
            }
        }
        if (sampled) for (Search search : searches) {
            if (search.done || !search.scheduling.eligible || !(search.specialist instanceof CountDiophantine numeric) ||
                    !numeric.hasCoupledElimination()) continue;
            if (search.continuationLimit == 0) {
                long remaining = budget.remainingWork();
                search.continuationLimit = saturatedAdd(search.work, remaining - remaining / 8);
                search.continuationCheckpoint = search.work;
                search.continuationProgress = search.progress;
            }
            if (search.progress > search.continuationProgress) {
                search.continuationCheckpoint = search.work;
                search.continuationProgress = search.progress;
            }
            // The one-time work ceiling and a charged-work stagnation window
            // bound this preference. Ordinary selection resumes after either;
            // the retained state and its undecided domain are never discarded.
            if (search.activeElimination())
                return search;
        }
        // Across differently reduced binary models, raw progress counts also
        // reward a distant walk with many small improvements. Near a resource
        // boundary, prefer the smallest normalized shortfall below one unit.
        // A single quiet batch can be a barrier crossing. As with the stall
        // test above, two quiet samples end the preference. First visits and
        // aging still take precedence, with unchanged quanta and deadlines.
        CountPortfolioPolicy.Arm preferred = null;
        if (sampled && policy.mode() == CountPortfolioPolicy.Mode.FIRST_WITNESS) {
            double best = 1;
            for (var search : searches) {
                if (search.done || !search.scheduling.eligible || search.jump == null ||
                        policy.idleSlices(search.scheduling) >= 2) continue;
                double shortfall = search.jump.binaryShortfall();
                if (shortfall < best) {
                    preferred = search.scheduling;
                    best = shortfall;
                }
            }
        }
        var chosen = policy.select(preferred);
        return searches.stream().filter(search -> search.scheduling == chosen).findFirst().orElse(null);
    }

    private boolean pendingMessageCompletion(Search search) {
        return !search.done && search.scheduling.eligible && (search.engine == Engine.EQUALITY_MESSAGE ||
                search.engine == Engine.EQUALITY_SUPPORT) && search.work < search.continuationLimit;
    }

    private boolean pendingAllocationCompletion(Search search) {
        if (!search.done && search.scheduling.eligible) extendVectorCompletion(search);
        return !search.done && search.scheduling.eligible && search.progress > 0 &&
                search.work < search.continuationLimit &&
                (search.specialist instanceof CountGroupedPartition || search.specialist instanceof CountVectorPartition);
    }

    private void extendVectorCompletion(Search search) {
        if (search.continuationLimit == 0 || search.work < search.continuationLimit ||
                !(search.specialist instanceof CountVectorPartition vector) ||
                vector.interiorCompletionDepth() <= search.allocationCompletionObserved) return;
        search.allocationCompletionObserved = vector.interiorCompletionDepth();
        // Only a verified allocation prefix with an admitted residual repair
        // earns this finite scheduling preference. It spends the existing
        // request/local allowances; pauses and repeated decompositions do not
        // renew it. Packing and generic LP service remain unchanged.
        long grant = Math.min(vector.remainingAllowance(), Math.min(2_097_152, budget.remainingWork() / 8));
        search.continuationLimit = saturatedAdd(search.work, grant);
        budget.note("count_vector_completion", "depth=" + search.allocationCompletionObserved + "; allowance=" + grant);
    }

    /** Charged work in completed or retained portfolio steps. */
    // A requested companion turn can serve another arm (including a proof
    // task after a mode switch). Only debit service delivered to the owner.
    private boolean stepActive() {
        if (!(active.specialist instanceof CountPackingCore core)) return active.step();
        long before = core.work();
        try { return active.step(); }
        finally { packingService += core.work() - before; }
    }

    long packingService() { return packingService; }

    // Compare one competing frontier with the mean paid service per live
    // sampled arm. Closed predecessors still count in the total, so a new
    // arm cannot erase earlier effort. Only an existing continuation may
    // change turn order. Its allowance and the request limit stay fixed.
    boolean owesCompletion(long otherService) {
        if (otherService == 0 || policy.mode() != CountPortfolioPolicy.Mode.FIRST_WITNESS) return false;
        int served = 0;
        boolean pending = false;
        for (Search search : searches) {
            if (search.done || !search.scheduling.eligible) continue;
            if (search.work > 0) served++;
            if (!pending) pending = search.engine == Engine.DIOPHANTINE ? search.activeElimination() :
                    search.work < search.continuationLimit || search.inheritedService();
        }
        return pending && served != 0 && otherService > work / served;
    }

    long work() { return work; }

    BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    CandidateOrigin candidateOrigin() {
        return candidateOrigin;
    }

    /** Request-local selection feedback; proof domains and mandatory exploration are unchanged. */
    void feedback(CandidateOrigin origin, CandidateOutcome outcome, long downstreamWork) {
        feedback(origin, outcome, downstreamWork, true);
    }

    void feedback(CandidateOrigin origin, CandidateOutcome outcome, long downstreamWork, boolean improved) {
        if (!Objects.equals(origin, candidateOrigin) || candidateSource == null) return;
        Search source = candidateSource;
        boolean terminal = outcome != CandidateOutcome.SCHEDULE_WITNESS;
        if (outcome == CandidateOutcome.VERIFIED) source.verified++;
        else if (outcome == CandidateOutcome.SCHEDULE_DEAD) source.dead++;
        else if (outcome == CandidateOutcome.SCHEDULE_UNKNOWN || outcome == CandidateOutcome.UNRESOLVED) source.unknown++;
        if (terminal) source.downstreamWork += downstreamWork;
        // Attribute each common compilation charge once. Dividing the full
        // lifetime total by successive candidate ids counted it harmonically.
        long sharedCost = terminal ? takeCommonWork() : 0;
        long overhead = saturatedAdd(sharedCost, saturatedAdd(restorationWork, downstreamWork));
        if (terminal) policy.candidateFeedback(candidateMode, source.scheduling, Math.max(0, source.work - restorationWork), overhead,
                candidateMode != CountPortfolioPolicy.Mode.PROOF && (outcome == CandidateOutcome.VERIFIED || outcome == CandidateOutcome.SCHEDULE_DEAD || outcome == CandidateOutcome.REJECTED),
                candidateMode != CountPortfolioPolicy.Mode.PROOF && outcome == CandidateOutcome.VERIFIED &&
                        (candidateMode != CountPortfolioPolicy.Mode.IMPROVEMENT || improved));
        budget.note("count_candidate", "id=" + origin.id() + "; view=" + origin.view() + "; engine=" + origin.engine() +
                "; outcome=" + outcome + "; solver_work=" + source.work + "; downstream_work=" + downstreamWork +
                "; candidates=" + source.candidates + "; verified=" + source.verified + "; dead=" + source.dead +
                "; unknown=" + source.unknown + "; total_downstream_work=" + source.downstreamWork +
                "; selection_efficiency=" + policy.candidateEfficiency(source.scheduling));
        if (terminal) budget.note("count_candidate_cost", "mode=" + candidateMode + "; common_work=" + sharedCost + "; restore_work=" + restorationWork + "; downstream_work=" + downstreamWork);
        if (terminal) {
            candidateOrigin = null;
            candidateSource = null;
        }
    }

    private static long saturatedAdd(long a, long b) {
        return b > Long.MAX_VALUE - a ? Long.MAX_VALUE : a + b;
    }

    private long takeCommonWork() {
        long pending = commonWork - reportedCommonWork;
        reportedCommonWork = commonWork;
        return pending;
    }

    boolean infeasible() {
        return infeasible;
    }

    boolean resumable(long allowance) {
        return continuationGrant(allowance) > 0 && retained();
    }

    /** The coupled elimination frontier has a charged grant which survives a handoff.
     * Reuse its original deadline and stagnation test; never issue a second preference. */
    boolean hasPendingElimination() {
        return searches.stream().anyMatch(Search::activeElimination);
    }

    /** Completing an early optional arm does not consume the primary visit. */
    private boolean unprepared(CountModelViews.View view) {
        return searches.stream().noneMatch(search -> search.view == view && search.engine == Engine.LCG);
    }

    boolean retained() {
        // Exact arms may all have declined during the same memory shortage.
        // Only advertise the deferred scout once its next reservation fits.
        return packingCanRetry() || retryEquality(false) || searches.stream().anyMatch(search -> !search.done && search.scheduling.eligible) ||
                models.available().stream().anyMatch(this::unprepared);
    }

    @Override
    public void close() {
        for (var search : searches) search.close();
        searches.clear();
        waiting = null;
        dropJumpStart();
        active = null;
    }
}
