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
final class CountViewSearch implements AutoCloseable, PlanningBudget.Reclaimable {

    private final CountModelViews models;
    private final PlanningBudget budget;
    private final List<Search> searches = new ArrayList<>();
    private final AnytimeQueue queue;
    private AnytimeQueue.Ticket discoveries;
    private final EnumMap<Engine, Family> families = new EnumMap<>(Engine.class);

    // A new coordinate system is another way to run an existing
    // algorithm. Compiling it must not multiply that algorithm's vote.
    // Both clocks follow the frontiers across outer turns and workers.
    private final class Family {
        final AnytimeQueue variants = AnytimeQueue.variants(budget);
        final AnytimeQueue.Ticket ticket;
        int live;

        Family(Engine engine, long estimate) { ticket = queue.add(engine, estimate, 0); }
    }
    private CountPortfolioPolicy.Mode mode = CountPortfolioPolicy.Mode.FIRST_WITNESS;
    private Search paymentSource;

    CountPackingPopulation paymentSource() {
        return paymentSource != null && !paymentSource.done &&
                paymentSource.specialist instanceof CountPackingPopulation population &&
                population.canOfferParent() ? population : null;
    }
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget.Charges shared = new PlanningBudget.Charges();
    private long work;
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
    private AnytimeQueue.Ticket packingCompile;
    private Iterator<CountModelViews.View> packingViews;
    private CountModelViews.View compiling;
    private boolean equalitySupportAttempted, equalityDomainsAttempted, equalityMessageAttempted;
    private record WaitingEquality(CountModelViews.View view, Engine engine, long bytes) {}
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

    void mode(CountPortfolioPolicy.Mode next) {
        if (next == mode) return;
        mode = next;
        if (mode == CountPortfolioPolicy.Mode.PROOF) dropJumpStart();
        else for (var view : models.available())
            if (searches.stream().anyMatch(search -> search.view == view) && binary(view)) addSearch(view, Engine.JUMP);
        families.forEach((engine, family) ->
                family.ticket.ready((family.live > 0 || family.ticket == packingCompile) && eligible(engine)));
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

    private boolean eligible(Engine engine) {
        return mode != CountPortfolioPolicy.Mode.PROOF || engine.provesInfeasibility();
    }

    private final class Search {
        final Family family;

        final CountModelViews.View view;
        final AnytimeQueue.Ticket ticket;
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
        long progress, work, candidates, verified, dead, unknown, downstreamWork;
        CountIntegerLpLearning probe;
        CountModelViews.Domains probeDomains;
        long publishedRoots;
        long deliveredRoots, readingRoots;
        CountFactCursor liveBounds;
        CountModelViews.BoundCursor importedBounds;
        final CountFactCursor publishedConflicts = new CountFactCursor(), importedConflicts = new CountFactCursor();
        final CountFactCursor importedCuts = new CountFactCursor(), publishedCuts = new CountFactCursor();
        CountModelViews.Domains scope;
        boolean done, integerJump;

        Search(CountModelViews.View view, Engine engine) {
            this.view = view;
            this.engine = engine;
            // Start from the actual size of the indexed domain. The first
            // slice is an estimate, not a local limit or an admission test.
            long pass = CountLcg.rootVisit(view.lower().length, view.rows().size(), view.shape().terms());
            // Include full-coordinate restoration in the service estimate.
            // Only actually performed operations are charged to the model.
            var original = models.original();
            pass += original.lower().length + original.shape().terms();
            long estimate = Math.max(view.shape().cost(), pass * PlanningBudget.WORK_SCALE);
            // A shared LP is input, not a shared cursor. Only alternative
            // coordinates of the same engine compete as one family.
            family = families.computeIfAbsent(engine, key -> new Family(key, estimate));
            ticket = family.variants.add(this, estimate, 0);
            if (family.live++ == 0) family.ticket.ready(eligible());
        }

        boolean eligible() {
            return !done && CountViewSearch.this.eligible(engine);
        }

        boolean started() {
            return solver != null || cdcl != null || jump != null || specialist != null || proposal != null;
        }

        void resume(BigInteger[] initial) {
            if (proposal != null || probe != null || specialist != null) return;
            var domains = started() ? null : models.domains(view);
            if (domains != null && domains.version() > 0)
                budget.note("count_view_facts", "destination=" + view.name() + "; engine=" + engine + "; imported_version=" + domains.version());
            if (engine == Engine.TRANSPORT) {
                specialist = new CountTransit(view.rows(), domains.lower(), domains.upper(), view.shape().terms(), budget);
            }
            else if (engine == Engine.RESOURCE_FLOW) {
                covering = true; // An infeasible relaxation excludes the view.
                specialist = new CountNetwork(view.rows(), domains.lower(), domains.upper(), budget,
                        view.shape().resourceRow());
            }
            else if (engine == Engine.FINITE) {
                covering = true;
                specialist = new CountSeparator(view.rows(), domains.lower(), domains.upper(), budget);
            } else if (engine == Engine.MITM) {
                covering = true;
                specialist = new CountMeetInMiddle(view.rows(), domains.lower(), domains.upper(), budget);
            } else if (engine == Engine.PB) {
                if (cdcl == null) {
                    cdcl = new CountCdcl(view.rows(), domains.lower(), domains.upper(), budget,
                            CountCdcl.Branching.ACTIVITY, models.source(view));
                    scope = domains.version() == 0 ? domains : cdcl.conflictScope(domains.version());
                }
                int imported = models.importConflicts(view, importedConflicts, this, cdcl);
                if (imported > 0) budget.note("count_view_conflicts", "destination=" + view.name() + "; engine=" + engine + "; imported=" + imported);
            } else if (engine == Engine.JUMP) {
                if (jump == null) jump = new CountJump(view.rows(), domains.lower(), domains.upper(), budget, initial);
                else if (jump.paused()) jump.resume();
            } else {
                if (solver == null) {
                    solver = new CountLcg(view, domains, budget, models.source(view),
                            engine == Engine.LCG && view == models.original());
                    scope = domains.version() == 0 ? domains : solver.conflictScope(domains.version());
                    deliveredRoots = domains.version();
                    if (models.sharesCuts(view)) solver.shareRows();
                    if (engine == Engine.LOCKS) solver.lockBranching();
                    if (engine == Engine.INTEGER_LP) solver.integerRelaxation(lpFocus);
                }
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
                    int bounds = transferRootBounds(budget, models);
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
        private int transferRootBounds(PlanningBudget budget, CountModelViews models) {
            if (deliveredRoots >= models.boundVersion() || budget.proofJournal() != null || !models.sharesBounds(view)) return 0;
            int sides = 2 * models.original().lower().length;
            if (liveBounds == null) liveBounds = new CountFactCursor();
            liveBounds.bind(models, view, solver, false);
            if (!liveBounds.ready(sides, budget)) return 0;
            if (liveBounds.next == 0) readingRoots = models.boundVersion();
            int count = 0;
            int first = liveBounds.next;
            for (; liveBounds.next < sides; liveBounds.advance()) {
                // One complete side survives even a tiny turn. A publication
                // concurrent with this pass keeps its own pending version.
                if (!solver.acceptsLiveBounds() || liveBounds.next != first && budget.yieldRequested()) return count;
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
            if (done) return;
            done = true;
            ticket.finish();
            if (--family.live == 0) family.ticket.ready(false);
            if (probe != null) probe.close();
            probe = null;
            probeDomains = null;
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
            if (probe != null) return stepLp(this);
            if (proposal != null) return true;
            if (specialist != null) return specialist.step();
            return cdcl != null ? cdcl.step() : jump != null ? jump.step() : solver.step();
        }

        long progress() {
            if (proposal != null || probe != null) return 0;
            if (specialist != null) return specialist.progress();
            return cdcl != null ? cdcl.progress() : jump != null ? jump.progress() : solver.progress();
        }

        BigInteger[] counts() {
            if (proposal != null || probe != null) return proposal;
            if (specialist != null) return specialist.counts();
            return cdcl != null ? cdcl.counts() : jump != null ? jump.counts() : solver.counts();
        }

        boolean infeasible() {
            if (specialist != null)
                return covering && specialist instanceof CountContinuation.WithProof proof && proof.infeasible();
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
        FINITE,
        MITM,
        GROUPED_PARTITION,
        RATIO_PARAMETERS,
        PRICED_TABLE,
        TIGHT_FACE,
        RELAXATION_NEIGHBORHOOD,
        PACKING_CORE,
        POPULATION,
        EQUALITY_SUPPORT,
        EQUALITY_DOMAINS,
        EQUALITY_MESSAGE;

        boolean provesInfeasibility() {
            return this == LCG || this == INTEGER_LP || this == PB || this == LOCKS || this == RESOURCE_FLOW ||
                    this == FINITE || this == MITM;
        }
    }

    CountViewSearch(CountModelViews models, PlanningBudget budget) {
        this.models = models;
        this.budget = budget;
        queue = new AnytimeQueue(budget);
    }

    private CountParameterSearch parameters;

    void parameters(CountParameterSearch cursor) { parameters = cursor; }

    // A grouped face often disappears under substitution. Offer the
    // original coordinates once while the reduction is still resumable.
    boolean startAllocation() {
        addGroupedPartition();
        return groupedPartitionAttempted;
    }

    /** Start the original resource relaxation without waiting for reduction. */
    boolean startResourceFlow() {
        var view = models.original();
        if (budget.proofJournal() != null || !view.shape().singleResource()) return false;
        addSearch(view, Engine.RESOURCE_FLOW);
        return true;
    }

    /** Narrow the original matrix to a flow, then repair every omitted row.
     * All visits use the normal portfolio service and parent deadline. */
    boolean startTransport() {
        var view = models.original();
        if (!searches.isEmpty() || !view.shape().transport() || budget.proofJournal() != null ||
                mode != CountPortfolioPolicy.Mode.FIRST_WITNESS) return false;
        addSearch(view, Engine.TRANSPORT);
        return true;
    }

    boolean startPricedSearch(BitSet tight, BitSet mirrored) {
        var view = models.original();
        var shape = view.shape();
        if (counts != null || mode != CountPortfolioPolicy.Mode.FIRST_WITNESS) return false;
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
        var domains = models.domains(view);
        CountContinuation frontier = table ? CountCarrierProjection.create(view.rows(),
                domains.lower(), domains.upper(), budget, mirrored) : null;
        Engine engine = Engine.PRICED_TABLE;
        if (frontier == null && tight != null) {
            engine = Engine.TIGHT_FACE;
            // Prefer the sparse support trial on the higher-dimensional
            // face. Dimension predicts cost, not applicability: a declined
            // basis or interval search still leaves finite supports.
            boolean routesFirst = shape.unfixed() > tight.cardinality();
            if (routesFirst)
                frontier = CountRouteSupports.open(view.rows(), tight, domains.lower(), domains.upper(), budget);
            if (frontier == null)
                frontier = CountTightFace.open(view.rows(), tight, domains.lower(), domains.upper(), budget);
            if (frontier == null)
                frontier = CountTightBox.open(view.rows(), tight, domains.lower(), domains.upper(), budget);
            if (frontier == null && !routesFirst)
                frontier = CountRouteSupports.open(view.rows(), tight, domains.lower(), domains.upper(), budget);
        }
        if (frontier == null) return false;
        var search = new Search(view, engine);
        search.specialist = frontier;
        searches.add(search);
        // A priced face is already evidence of coupling. Finite row
        // support can compete with face elimination on the same box
        // before reduction. A successful offer keeps its one family
        // ticket when normalized and substituted views arrive.
        if (engine == Engine.TIGHT_FACE && shape.messageRows() && budget.proofJournal() == null)
            tryEquality(view, Engine.EQUALITY_MESSAGE);
        return true;
    }

    @Override
    public void trim(long request, PlanningBudget.Pressure level) {
        if (level != PlanningBudget.Pressure.CACHE) return;
        if (candidateSource != null) for (var search : searches) {
            if (budget.shortage(request) == 0) return;
            if (search.specialist instanceof CountPackingCore core) core.makeRoom(request);
        }
        for (var search : searches) if (search.engine == Engine.LOCKS && search.solver != null) {
            if (budget.shortage(request) == 0) return;
            search.solver.trimLockScores(request, level);
        }
    }

    void resume() {
        if (infeasible) throw new IllegalStateException("Closed view search");
        if (candidateSource != null) return;
        // A consumed proposal must not masquerade as the next frontier.
        // Keep unacknowledged words stable for their physical owner.
        counts = null;
        long before = budget.threadTicks();
        try { prepareViews(); }
        finally { commonSince(before); }
    }

    private void prepareViews() {
        models.resumeInitialBounds();
        if (parameters != null) {
            var trial = new Search(models.original(), Engine.RATIO_PARAMETERS);
            trial.specialist = parameters;
            parameters = null;
            searches.add(trial);
        }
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
                if (mode != CountPortfolioPolicy.Mode.PROOF) addSearch(view, Engine.JUMP);
            }
        }
        addStrideScout();
        addGroupedPartition();
    }

    private void addGroupedPartition() {
        if (groupedPartitionAttempted || mode == CountPortfolioPolicy.Mode.PROOF) return;
        for (var view : models.available()) {
            // Capacity groups are often clearer before substitution. Keep
            // that original representation eligible before compilation,
            // while allowing a later new view one admission check too.
            var last = partitionViews.get(view);
            long room = budget.availableBytes();
            if (last != null && last.pendingBytes() != 0 && last.pendingBytes() <= room) last = null;
            long version = budget.proofJournal() == null ? models.boundVersion() : 0;
            if (last != null && (version <= last.version() || last.fixed() >= view.shape().unfixed())) continue;
            // Root coordinates can use the publisher's count directly. In
            // an affine view x=2y, x<=1 can fix y even with x still free.
            int fixed = models.fixedColumns();
            boolean direct = view.substitution() == null && view.lower() == models.original().lower() &&
                    view.upper() == models.original().upper();
            if (last != null && direct && fixed <= last.fixed()) continue;
            // The precomputed shape rejects only an impossible overlap or
            // insufficient live groups. A new fixing can change both.
            if (version == 0 && !view.shape().vectorAllocation()) {
                partitionViews.put(view, new PartitionCheck(version, fixed, 0));
                continue;
            }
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
            // A new bound can leave the free set unchanged, even after
            // projection. Preserve a deferred workspace across that event.
            if (last != null && fixed <= last.fixed()) {
                partitionViews.put(view, new PartitionCheck(version, fixed, last.pendingBytes()));
                continue;
            }
            var offer = CountAllocationLayout.offer(view.rows(), domains.lower(), domains.upper(), budget);
            partitionViews.put(view, new PartitionCheck(version, fixed, offer.pendingBytes()));
            if (offer.search() == null) continue;
            Search search = new Search(view, Engine.GROUPED_PARTITION);
            search.specialist = offer.search();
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
        for (var view : candidates) {
            var shape = view.shape();
            if (shape.unfixed() == 0) continue;
            var domains = models.domains(view);
            var low = domains.lower();
            var high = domains.upper();
            int anchor = CountIntegerLpLearning.support(view.rows(), low, high, budget);
            if (anchor < 0) continue;
            integerLpAttempted = true;
            var scout = new Search(view, Engine.INTEGER_LP_HINT);
            scout.probe = new CountIntegerLpLearning();
            scout.probeDomains = domains;
            scout.lpFocus = anchor;
            searches.add(scout);
            return true;
        }
        return false;
    }

    private boolean stepLp(Search scout) {
        var view = scout.view;
        var domains = scout.probeDomains;
        try (var result = scout.probe.pending() ? scout.probe.resume() :
                scout.probe.solve(view.rows(), domains.lower(), domains.upper(), scout.lpFocus, budget)) {
            if (result == null) return !scout.probe.pending();
            if (mode != CountPortfolioPolicy.Mode.PROOF && retainLpProposal(scout, view, domains, result.integerPoint)) return true;
            if (result.cut != null && !view.rows().contains(result.cut.row())) {
                var search = new Search(view, Engine.INTEGER_LP);
                search.lpFocus = scout.lpFocus;
                searches.add(search);
                models.publishCuts(view, List.of(result.cut), 0, this);
            }
            return true;
        }
    }

    /** Complete missing coordinates only as a candidate, then check every original view row and domain. */
    private boolean retainLpProposal(Search search, CountModelViews.View view, CountModelViews.Domains domains,
                                     BigInteger[] suggested) {
        if (suggested == null || suggested.length != domains.size()) return false;
        long bytes = 256L + 8L * suggested.length;
        for (int i = 0; i < suggested.length; i++) {
            budget.check();
            var value = suggested[i] == null ? domains.lower(i) : suggested[i];
            bytes += 48L + (value.bitLength() + 7L) / 8;
        }
        if (!budget.tryReserve(bytes)) return false;
        try {
            var point = suggested.clone();
            boolean moved = false;
            for (int i = 0; i < point.length; i++) {
                budget.check();
                if (point[i] == null) point[i] = domains.lower(i);
                else moved |= !point[i].equals(domains.lower(i));
                if (point[i].compareTo(domains.lower(i)) < 0 ||
                        domains.upper(i) != null && point[i].compareTo(domains.upper(i)) > 0) return false;
            }
            for (var row : view.rows()) {
                budget.check();
                var total = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    var value = point[term.getKey()];
                    budget.operation(PlanningBudget.Operation.INTEGER, Math.max(value.bitLength(), term.getValue().bitLength()));
                    total = total.add(value.multiply(term.getValue()));
                }
                if (total.compareTo(row.upper()) > 0) {
                    // A partial LP point is only a starting hint for a future jump.
                    // Its constructor clips this start to the latest shared domains.
                    if (moved && jumpStart == null && view.semantics() == CountModelViews.Semantics.EQUIVALENT &&
                            searches.stream().noneMatch(task -> task.engine == Engine.JUMP)) {
                        jumpStart = new JumpStart(view, point, bytes);
                        bytes = 0;
                    }
                    return false;
                }
            }
            search.proposal = point;
            search.proposalBudget = budget;
            search.proposalBytes = bytes;
            bytes = 0;
            budget.note("count_integer_lp_scout", "checked_point; candidate_only; view=" + view.name());
            return true;
        } finally { budget.release(bytes); }
    }

    /** Reduced finite searches and stride tables take turns in one
     * family. An owned continuation retains both paid service and
     * its proof scope. Never rebase it onto a different projected box. */
    boolean adopt(CountReduction reduction, CountContinuation.WithProof frontier) {
        var view = models.reduced();
        if (view == null) {
            models.addReduced(reduction);
            view = models.reduced();
        }
        if (view == null || !frontier.matches(view.rows(), view.lower(), view.upper())) return false;
        Engine engine = Engine.FINITE;
        for (Search search : searches) if (search.view == view && search.engine == engine) return false;
        Search search = new Search(view, engine);
        search.specialist = frontier;
        // matches() established identical rows and intervals. The continuation
        // still decides whether it completed an exact proof or only a trial.
        search.covering = true;
        search.progress = frontier.progress();
        search.work = frontier.work();
        long ticks = Math.min(Long.MAX_VALUE / PlanningBudget.WORK_SCALE, frontier.work()) * PlanningBudget.WORK_SCALE;
        search.ticket.account(ticks);
        search.family.ticket.account(ticks);
        searches.add(search);
        budget.note("count_continuation", "adopted; engine=" + engine.name().toLowerCase(Locale.ROOT) +
                "; work=" + frontier.work() + "; same_model_and_domains");
        return true;
    }

    private void addSearch(CountModelViews.View view, Engine engine) {
        if (searches.stream().noneMatch(search -> search.view == view && search.engine == engine))
            searches.add(new Search(view, engine));
    }

    private void addStrideScout() {
        if (mode == CountPortfolioPolicy.Mode.PROOF) return;
        if (strideScoutAttempted) return;
        var views = models.available();
        var stride = views.stream().filter(view -> view.name().equals("stride")).findFirst().orElse(null);
        if (stride == null) return;
        // Compare with the coordinates the existing specialist paths consume,
        // rather than treating ordinary affine elimination as a stride benefit.
        var reduced = models.reduced();
        if (reduced == null) return;
        strideScoutAttempted = true;
        Engine engine = null;
        if (widest(stride) < widest(reduced)) engine = Engine.FINITE;
        else if (CountMeetInMiddle.supports(stride.rows(), stride.lower(), stride.upper(), budget) &&
                !CountMeetInMiddle.supports(reduced.rows(), reduced.lower(), reduced.upper(), budget))
            engine = Engine.MITM;
        if (engine != null) {
            searches.add(new Search(stride, engine));
            budget.note("count_stride_scout", "new_domain_admission; engine=" + engine.name().toLowerCase(Locale.ROOT) + "; bounded_equivalent_domain");
        }
    }

    private long widest(CountModelViews.View view) {
        long largest = 0;
        for (int i = 0; i < view.lower().length; i++) {
            budget.check();
            if (view.upper()[i] == null) return Long.MAX_VALUE;
            var width = view.upper()[i].subtract(view.lower()[i]);
            if (width.signum() < 0 || width.bitLength() > 31) return Long.MAX_VALUE;
            largest = Math.max(largest, width.intValue());
        }
        return largest;
    }

    private boolean binary(CountModelViews.View view) {
        return view.shape().binary() &&
                CountCdcl.supportsShape(view.lower().length, view.rows().size(), view.shape().terms());
    }

    /** One safe service visit. The only outer handoff is the owning
     * branch's turn. No time mark or lease follows a worker migration. */
    boolean step() {
        if (counts != null || infeasible) return true;
        if (discoveries == null) discoveries = queue.add(CountViewSearch.class);
        discoveries.ready(canDiscover());
        var ticket = queue.select();
        if (ticket == null) return true;
        long before = budget.threadTicks();
        Search search = null;
        try (var outer = ticket.begin(); var scores = budget.retained(this)) {
            if (ticket == discoveries) discover();
            else if (ticket == packingCompile) {
                outer.focus();
                compilePacking();
            } else {
                var variant = families.get((Engine) ticket.key()).variants.select();
                search = (Search) variant.key();
                long previous = search.progress;
                try (var turn = variant.begin()) {
                    // A live proof on the whole domain can retire every
                    // competing proposal for this view. Include its scope
                    // once, only after the cursor has made actual progress.
                    if (search.covering && search.progress > 0 && search.view.semantics().transfersProof())
                        turn.focus(search.view.lower().length);
                    else if (search.specialist instanceof CountPackingPopulation population)
                        population.prioritize(turn);
                    else if (search.specialist instanceof CountPackingCore core && core.pricing()) turn.focus();
                    else if (search.engine == Engine.GROUPED_PARTITION) turn.focus(search.view.lower().length);
                    if (search.specialist instanceof CountMessageSearch messages && messages.improvingRoot())
                        turn.focus(search.view.lower().length);
                    serve(search, turn);
                }
                if (search.progress > previous) outer.progress();
            }
        } finally {
            long ticks = budget.threadTicks() - before;
            work += charges.addTicks(ticks);
            if (search == null) commonWork(shared.addTicks(ticks));
            else search.work += search.charges.addTicks(ticks);
        }
        if (infeasible) budget.note("count_candidate_cost", "mode=PROOF; solver_work=" + search.work +
                "; common_work=" + takeCommonWork() + "; outcome=PROVEN_INFEASIBLE");
        // Yield the worker as usual, but keep the first allocation pass
        // live instead of immediately starting an unrelated reduction.
        boolean initial = search != null && search.specialist instanceof CountVectorPartition vector && vector.initial();
        return counts != null || infeasible || budget.yieldRequested() && !initial;
    }

    private void serve(Search search, AnytimeQueue.Turn turn) {
        var hint = search.integerJump ? jumpStart : null;
        var initial = hint != null && hint.view == search.view ? hint.point : null;
        search.resume(initial);
        if (hint != null) dropJumpStart();
        boolean finished;
        do {
            finished = search.step();
        } while (!finished && !turn.yielded());
        long progress = search.progress();
        if (progress > search.progress) turn.progress();
        search.progress = progress;
        if (finished) {
            BigInteger[] candidate = search.counts();
            infeasible = search.infeasible() && search.view.semantics().transfersProof();
            if (candidate != null) {
                long start = budget.threadTicks();
                counts = models.restoreAndCheck(search.view, candidate);
                restorationWork = budget.workSince(start);
                if (counts != null) {
                    candidateMode = mode;
                    candidateSource = search;
                    candidateOrigin = new CandidateOrigin(++candidateSequence, search.view.name(),
                            search.engine.name().toLowerCase(Locale.ROOT));
                    search.candidates++;
                }
            }
        }
        if (counts == null && !infeasible) {
            long priorRoots = models.boundVersion();
            if (!search.infeasible() && search.solver != null &&
                    search.solver.rootVersion() > search.publishedRoots &&
                    search.solver.publishRoots(models, search.view, search.publishedRoots)) {
                search.publishedRoots = search.solver.rootVersion();
                if (search.deliveredRoots == priorRoots) search.deliveredRoots = models.boundVersion();
            }
            search.publish(models);
        }
        if (counts == null && search.specialist instanceof CountPackingCore packing &&
                mode != CountPortfolioPolicy.Mode.PROOF) {
            var frontier = packing.continuedPopulation();
            if (frontier != null) {
                var child = new Search(search.view, Engine.POPULATION);
                child.specialist = frontier;
                if (search.view.inverse() == null) paymentSource = child;
                searches.add(child);
            }
        }
        if (!finished) return;
        search.close();
        budget.note("count_view", search.view.name() + "; engine=" +
                search.engine.name().toLowerCase(Locale.ROOT) + "; witness=" + (counts != null) +
                "; proven_infeasible=" + infeasible);
    }

    private boolean canDiscover() {
        if (!models.compiledAlternatives()) return false;
        if (!integerLpAttempted && (lpViews != models.viewCount() ||
                lpFinite != (budget.proofJournal() == null ? models.finiteGains() : 0))) return true;
        return mode != CountPortfolioPolicy.Mode.PROOF && (
                !packingCoreAttempted || packingCanRetry() || !relaxationNeighborhoodAttempted ||
                !integerJumpAttempted || budget.proofJournal() == null && (
                !equalitySupportAttempted || !equalityDomainsAttempted ||
                !equalityMessageAttempted || retryEquality(false)));
    }

    private boolean integerJumpAttempted;
    private void discover() {
        if (addIntegerLp() || mode == CountPortfolioPolicy.Mode.PROOF) return;
        if (!packingCoreAttempted || packingCanRetry()) {
            packingCoreAttempted = true;
            packingRetryBytes = 0;
            packingViews = viewsByCost().iterator();
            // Compilation and numerical search are two stages of the same
            // offer. Preserve paid service when the first LP step is ready.
            packingCompile = families.computeIfAbsent(Engine.PACKING_CORE, key -> new Family(key, 1)).ticket;
            packingCompile.ready(true);
            return;
        }
        if (!relaxationNeighborhoodAttempted) { addRelaxationNeighborhood(); return; }
        if (!integerJumpAttempted) { integerJumpAttempted = true; addIntegerJump(); return; }
        if (budget.proofJournal() != null) return;
        if (!equalitySupportAttempted) { equalitySupportAttempted = true; addEquality(Engine.EQUALITY_SUPPORT); return; }
        if (!equalityMessageAttempted) { equalityMessageAttempted = true; addEquality(Engine.EQUALITY_MESSAGE); return; }
        if (!equalityDomainsAttempted) { equalityDomainsAttempted = true; addEquality(Engine.EQUALITY_DOMAINS); return; }
        retryEquality(true);
    }

    private void addEquality(Engine engine) {
        for (var view : viewsByCost()) {
            if (engine == Engine.EQUALITY_MESSAGE ? !view.shape().messageRows() : !view.shape().weightedPair()) continue;
            if (tryEquality(view, engine)) return;
        }
    }
    // Only the failed memory reservation is resumable. No saved facts,
    // guessed bounds or allowance survive an unsuccessful construction.
    private boolean retryEquality(boolean activate) {
        if (waiting == null || mode == CountPortfolioPolicy.Mode.PROOF || budget.proofJournal() != null) return false;
        // A competing worker can reserve memory after observation.
        // Requeue via the allocator, but visit each original offer once.
        for (int i = 0, n = waiting.size(); n-- > 0; ) {
            var offer = waiting.get(i);
            if (offer.bytes() > budget.availableBytes()) {
                i++;
                continue;
            }
            if (!activate) return true;
            waiting.remove(i);
            if (tryEquality(offer.view(), offer.engine())) return true;
        }
        if (waiting.isEmpty()) waiting = null;
        return false;
    }

    private boolean tryEquality(CountModelViews.View view, Engine engine) {
        if (waiting != null) for (var other : waiting)
            if (other.engine() == engine && other.view() == view) return false;
        // Only the allocator can distinguish a memory refusal from a bad
        // shape. It may recover a parked workspace during the attempt.
        java.util.function.LongConsumer blocked = bytes -> {
            if (waiting == null) waiting = new ArrayList<>();
            waiting.add(new WaitingEquality(view, engine, bytes));
        };
        boolean added = engine == Engine.EQUALITY_MESSAGE ? launchMessage(view, blocked) :
                launchSupport(view, engine == Engine.EQUALITY_DOMAINS, () -> blocked.accept(
                        CountSupportedSearch.workspaceBytes(view.shape().variables(), view.rows().size(),
                                view.shape().terms(), engine == Engine.EQUALITY_DOMAINS)));
        if (added && waiting != null) {
            waiting.removeIf(offer -> offer.engine() == engine);
            if (waiting.isEmpty()) waiting = null;
        }
        return added;
    }

    /** Existing shape metadata only. Stable ties preserve registration order. */
    private List<CountModelViews.View> viewsByCost() {
        var views = new ArrayList<>(models.available());
        views.sort(Comparator.comparingLong(view -> view.shape().cost()));
        return views;
    }

    private boolean launchSupport(CountModelViews.View view, boolean discrete, Runnable blocked) {
        var domains = models.domains(view);
        var search = CountSupportedSearch.create(view.rows(), domains.lower(), domains.upper(), budget, discrete, blocked);
        if (search == null) return false;
        Engine engine = discrete ? Engine.EQUALITY_DOMAINS : Engine.EQUALITY_SUPPORT;
        Search arm = new Search(view, engine);
        arm.specialist = search; searches.add(arm);
        return true;
    }

    private boolean launchMessage(CountModelViews.View view, java.util.function.LongConsumer blocked) {
        var domains = models.domains(view);
        var candidate = CountMessageSearch.create(view.rows(), domains.lower(), domains.upper(), budget, blocked);
        if (candidate == null) return false;
        equalityMessageAttempted = true;
        Search arm = new Search(view, Engine.EQUALITY_MESSAGE);
        arm.specialist = candidate;
        searches.add(arm);
        return true;
    }

    private boolean addRelaxationNeighborhood() {
        if (relaxationNeighborhoodAttempted || !models.compiledAlternatives() ||
                mode == CountPortfolioPolicy.Mode.PROOF) return false;
        relaxationNeighborhoodAttempted = true;
        var views = viewsByCost();
        for (var view : views) {
            var domains = models.domains(view);
            var repair = CountRelaxationNeighborhood.create(view, domains, budget);
            if (repair == null) continue;
            Search search = new Search(view, Engine.RELAXATION_NEIGHBORHOOD);
            search.specialist = repair; searches.add(search);
            return true;
        }
        return false;
    }

    private boolean packingCanRetry() {
        return packingCompile == null && packingRetryBytes > 0 && mode != CountPortfolioPolicy.Mode.PROOF &&
                budget.availableBytes() >= packingRetryBytes;
    }

    private void compilePacking() {
        if (compiling == null && packingViews.hasNext()) compiling = packingViews.next();
        if (compiling != null) {
            var offer = models.packingOffer(compiling);
            long before = budget.serviceTicks();
            var structure = models.packingStructure(compiling);
            if (structure != null && before != budget.serviceTicks() && budget.yieldRequested()) return;
            var core = structure == null ? null : offer.start(budget);
            if (core == null) {
                if (offer.preparing()) return;
                long needed = offer.retryBytes();
                if (needed != 0 && (packingRetryBytes == 0 || needed < packingRetryBytes)) packingRetryBytes = needed;
                compiling = null;
                return;
            }
            packingRetryBytes = 0;
            var search = new Search(compiling, Engine.PACKING_CORE);
            search.specialist = core;
            searches.add(search);
        }
        compiling = null;
        packingViews = null;
        if (families.get(Engine.PACKING_CORE).live == 0) packingCompile.ready(false);
        packingCompile = null;
    }

    private boolean addIntegerJump() {
        if (mode == CountPortfolioPolicy.Mode.PROOF) return false;
        // A single ordinary integer jump suffices across equivalent views.
        if (searches.stream().anyMatch(search -> search.engine == Engine.JUMP)) return false;
        var view = models.available().stream()
                .min(Comparator.comparingLong(candidate -> candidate.shape().cost())).orElse(null);
        if (view == null) return false;
        Search search = new Search(view, Engine.JUMP);
        search.integerJump = true;
        searches.add(search);
        return true;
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
        budget.note("count_candidate", "id=" + origin.id() + "; view=" + origin.view() + "; engine=" + origin.engine() +
                "; outcome=" + outcome + "; solver_work=" + source.work + "; downstream_work=" + downstreamWork +
                "; candidates=" + source.candidates + "; verified=" + source.verified + "; dead=" + source.dead +
                "; unknown=" + source.unknown + "; total_downstream_work=" + source.downstreamWork +
                "; improved=" + improved);
        if (terminal) budget.note("count_candidate_cost", "mode=" + candidateMode + "; common_work=" + sharedCost + "; restore_work=" + restorationWork + "; downstream_work=" + downstreamWork);
        if (terminal) {
            candidateOrigin = null;
            candidateSource = null;
        }
    }

    private long takeCommonWork() {
        long pending = commonWork - reportedCommonWork;
        reportedCommonWork = commonWork;
        return pending;
    }

    boolean infeasible() {
        return infeasible;
    }

    boolean resumable() {
        return !infeasible && (candidateSource != null || retained());
    }

    /** Completing an early optional arm does not consume the primary visit. */
    private boolean unprepared(CountModelViews.View view) {
        return searches.stream().noneMatch(search -> search.view == view && search.engine == Engine.LCG);
    }

    private boolean partitionCanRetry() {
        if (groupedPartitionAttempted || mode == CountPortfolioPolicy.Mode.PROOF ||
                partitionViews.isEmpty()) return false;
        long room = budget.availableBytes();
        for (var check : partitionViews.values())
            if (check.pendingBytes() != 0 && check.pendingBytes() <= room) return true;
        return false;
    }

    boolean retained() {
        // Exact arms may all have declined during the same memory shortage.
        // Only advertise the deferred scout once its next reservation fits.
        return canDiscover() || partitionCanRetry() || packingCompile != null && mode != CountPortfolioPolicy.Mode.PROOF ||
                searches.stream().anyMatch(search -> !search.done && search.eligible()) ||
                models.available().stream().anyMatch(this::unprepared);
    }

    @Override
    public void close() {
        if (parameters != null) parameters.close();
        parameters = null;
        for (var search : searches) search.close();
        searches.clear();
        families.clear();
        partitionViews.clear();
        waiting = null;
        dropJumpStart();
        if (discoveries != null) discoveries.finish();
    }
}
