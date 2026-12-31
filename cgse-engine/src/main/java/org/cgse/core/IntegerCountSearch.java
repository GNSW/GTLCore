// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/** Bounded branch search with retained continuations, shared proofs and verified incumbents. */
final class IntegerCountSearch<K> implements AutoCloseable {

    private static final int MAX_PENDING_CACHES = 128;
    private static final long CACHE_ENTRY_BYTES = 96;

    private final RecipeCountModel<K> model;
    private GraphCompiler<K> compiler;
    private final CountExecution<K> execution;
    private final K target;
    private final long amount, started, preprocessingAllowance;
    private long allowance, scoutMaximum;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final boolean preserve, force;
    private final boolean compileRecovery;
    private final PlanningBudget budget;
    private final Deque<IntegerCountBranch<K>> pending = new ArrayDeque<>(), deferred = new ArrayDeque<>();
    private final Map<IntegerCountBranch<K>, Long> propagationCaches = new IdentityHashMap<>();
    private final long propagationCacheLimit;
    private long propagationCacheBytes;
    private final CountCutPool materialConflicts;
    private final Set<CountGuard> supportConflicts = new LinkedHashSet<>();
    private final CountConflictPool choiceConflicts;
    private OrderProofs<K> proofs;
    private OrderProofs<K>.Exchange exchange;
    private CountBranchHistory branchHistory;
    private CountScheduleContinuations<K> scheduleContinuations;
    private long compilationWork;
    private final AtomicBoolean stopped = new AtomicBoolean(), released = new AtomicBoolean();
    private volatile CompletableFuture<List<IntegerCountBranch<K>>> running;
    private PlanningScheduler.Slice waveOwner;
    private List<IntegerCountBranch<K>> dispatched = List.of();
    private Incumbent<K> best;
    // One obligation for each admitted ordinary domain, including those
    // currently in a worker. An unfinished or refused domain never pays it.
    private final AtomicLong outstanding = new AtomicLong();
    private final PlanChannel<K> outcomes;
    private volatile Throwable terminalSignal;
    private PlanningBudget.Exhausted terminalLimit;

    PlanningBudget.Exhausted terminalLimit() { return terminalLimit; }
    private volatile boolean unresolved;
    private boolean complete, repairScheduled, paused;
    private boolean scouting;
    private boolean repairScoutExtended;
    private boolean completionTailAttempted;
    private boolean portfolioScheduled;
    private record Exchange(int free, long work, long bytes) {}
    private Exchange rootSplit;
    private CountShellCompilation<K> shell;
    private CountShellSearch<K> shellSearch;
    private CountShellCompilation.Proposal shellProposal;
    private boolean shellPrepared;
    private IntegerCountBranch<K> shellProbe;
    private long shellWork, shellAllowance;
    private boolean executionBlocked, reachabilityAttempted;
    private boolean executionScoutRequested, executionScoutAssessed;
    private CountReachability<K> reachability;
    private IntegerCountBranch<K> reachabilityProbe;
    private long reachabilityWork, reachabilityAllowance, reachabilityMaximum;
    private boolean reachabilityProofGranted;
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget.Charges shellCharges = new PlanningBudget.Charges();
    private final PlanningBudget.Charges reachabilityCharges = new PlanningBudget.Charges();
    private long work, improvementUntil = Long.MAX_VALUE, firstWitnessWork = -1, firstWitnessNanos;
    // Unsigned ticks, not rounded visits. Each bucket is a subset of
    // the two request clocks and is drained exactly once per wave.
    private long frontierWork, continuationWork;
    private IntegerCountBranch<K> packingCompletionBranch;
    private CountPackingCore packingCompletionOwner;
    private long packingCompletionUntil;
    private long packingCompletionProbeAfter;
    private IntegerCountBranch<K> packingCompletionObserved, packingCompletionDispatched;
    private int branches, rounds, suspensions, boundPrunes, choicePrunes, peakWidth;

    private record Incumbent<K>(GraphPlan<K> plan, PlanPreference<K> cost, BigInteger executions, long memory) {}

    IntegerCountSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                       Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean preserve, boolean force,
                       PlanningBudget budget, long started) {
        this(compiler, target, amount, stock, seeds, external, excluded, preserve, force, budget, started, null);
    }

    IntegerCountSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                       Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean preserve, boolean force,
                       PlanningBudget budget, long started, OrderProofs<K> proofs) {
        this(compiler, target, amount, stock, seeds, external, excluded, preserve, force, budget, started, proofs, true);
    }

    IntegerCountSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                       Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean preserve, boolean force,
                       PlanningBudget budget, long started, OrderProofs<K> proofs, boolean compileRecovery) {
        try (var costs = budget.trace(budget.traceContext() == null ? PlanningCostTrace.Origin.INTEGER_COUNTS : null, PlanningCostTrace.Stage.PREPARE)) {
            this.compileRecovery = compileRecovery;
            this.compiler = compiler;
            this.target = target;
            this.amount = amount;
        this.outcomes = new PlanChannel<>(amount);
            this.stock = PlanningInventory.snapshot(stock);
            this.seeds = Map.copyOf(seeds);
            this.external = Set.copyOf(external);
            this.preserve = preserve;
            this.force = force;
            this.budget = budget;
            propagationCacheLimit = Math.min(16L << 20, Math.max(0, budget.availableBytes()) / 8);
            this.proofs = proofs;
            choiceConflicts = new CountConflictPool(budget);
            materialConflicts = new CountCutPool(budget);
            this.started = started;
            allowance = Math.min(2_000_000, budget.remainingWork() / 4);
            preprocessingAllowance = Math.min(16_000_000, budget.remainingWork() / 5 * 4);
            long compilationStarted = budget.threadTicks();
            model = RecipeCountModel.create(compiler, target, amount, this.stock, this.seeds, this.external, excluded, force, budget);
            try {
                execution = model == null ? null : CountExecution.deferred(model, budget);
                compilationWork = budget.workSince(compilationStarted);
                if (model == null) {
                    complete = true;
                    close();
                    return;
                }
                if (proofs != null) {
                    exchange = proofs.connect(model, choiceConflicts);
                    if (acceptRootProof()) return;
                    exchange.receive();
                }
                branchHistory = new CountBranchHistory(model.recipes.size(), budget);
                scheduleContinuations = new CountScheduleContinuations<>(model, budget);
                if (!reuseCountFacts()) enqueue(List.of());
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }
    }

    // Sessions recheck support against this exact model. An empty
    // conjunction closes the model without admission to a bounded pool,
    // branch construction or another search turn.
    private boolean reuseCountFacts() {
        var checked = compiler.countSessions.reuse(model, budget);
        for (var conflict : checked) if (conflict.assumptions().isEmpty()) {
            outcomes.proveOriginal();
            return true;
        }
        choiceConflicts.add(checked);
        for (var cut : compiler.rowTemplates.reuse(model, budget)) materialConflicts.offer(cut.row());
        return false;
    }

    private boolean acceptRootProof() {
        if (exchange == null || !exchange.closesModel()) return false;
        outcomes.proveOriginal();
        paused = false;
        return true;
    }

    boolean step() {
        return step(null);
    }

    boolean admitted() { return model != null; }

    enum Handoff { DECLINED, SHARED, TRANSFERRED }

    /** Join an idle scout to its own order; preserve differently ordered searches. */
    Handoff joinFullSearch(GraphCompiler<K> destination, K target, long amount, Map<K, Long> stock,
                    Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean preserve, boolean force,
                    PlanningBudget budget, long started, OrderProofs<K> proofs) {
        if (model == null || complete || stopped.get() || running != null || !dispatched.isEmpty() ||
                this.proofs != null || proofs == null || !compileRecovery || this.budget != budget || this.started != started ||
                !this.target.equals(target) || this.amount != amount || this.preserve != preserve || this.force != force ||
                !PlanningInventory.sameAmounts(this.stock, stock) || !this.seeds.equals(seeds) || !this.external.equals(external)) return Handoff.DECLINED;
        // Equal dimensions or matching ids do not establish complete supply.
        // Check the destination's whole backward closure, including seed goals
        // and exclusions. Object identity also covers bindings and slot semantics.
        // The selected columns alone cannot tell whether consuming the last
        // unit still leaves a legal restart source. Check before sharing cuts.
        if (model.graphMode != destination.mode()) return Handoff.DECLINED;
        if (preserve && model.graphMode == GraphMode.FULL) {
            if (!model.verificationExcluded.equals(excluded)) return Handoff.DECLINED;
            var sources = destination.verificationCatalog();
            if (model.verificationRecipes != sources) {
                if (model.verificationRecipes == null || model.verificationRecipes.size() != sources.size()) return Handoff.DECLINED;
                var other = sources.iterator();
                for (var recipe : model.verificationRecipes) {
                    budget.compilationCheck();
                    if (recipe != other.next()) return Handoff.DECLINED;
                }
            }
        }
        long workspace = (512L << 10) + 64L * model.recipes.size();
        if (!budget.tryReserve(workspace)) return Handoff.DECLINED;
        boolean sameOrder;
        try {
            var closure = destination.countClosure(target, seeds.keySet(), excluded, 8192, 8192, budget);
            if (closure == null || closure.recipes().size() != model.recipes.size()) return Handoff.DECLINED;
            Set<GraphRecipe<K>> available = Collections.newSetFromMap(new IdentityHashMap<>());
            for (var recipe : model.recipes) {
                budget.compilationCheck();
                available.add(recipe);
            }
            for (var recipe : closure.recipes()) {
                budget.compilationCheck();
                if (!available.contains(recipe)) return Handoff.DECLINED;
            }
            sameOrder = closure.recipes().equals(model.recipes) && closure.keys().equals(model.keys);
        } finally {
            budget.release(workspace);
        }
        // Keep this model's columns, branches, cuts and execution continuations
        // together. No live state is remapped into a different recipe order.
        this.compiler = destination;
        this.proofs = proofs;
        exchange = proofs.connect(model, choiceConflicts);
        if (acceptRootProof()) return Handoff.TRANSFERRED;
        exchange.publish();
        if (reuseCountFacts()) {
            paused = false;
            return Handoff.TRANSFERRED;
        }
        model.recoveryTemplates = destination.recoveryTemplates;
        model.rowTemplates = destination.rowTemplates;
        if (!sameOrder) {
            // Recipe order diversifies actual branching and candidate search.
            // A complete supply match permits clauses, not removal of that arm.
            exchange.receive();
            budget.note("integer_counts_share", "complete_scope; distinct_order; recipes=" + model.recipes.size());
            return Handoff.SHARED;
        }
        paused = true;
        resume();
        budget.note("integer_counts_transfer", "complete_scope; recipes=" + model.recipes.size() +
                "; retained_work=" + work + "; branches=" + branches);
        return Handoff.TRANSFERRED;
    }

    /** Pull original order clauses into an optional program view. No reverse inference is made. */
    void importProgramConflicts(RecipeCountModel<K> original, Map<String, PlanStep> programs, List<CountConflict> conflicts) {
        if (model == null || partitionComplete() || conflicts.isEmpty() || work != 0) return;
        Map<String, Integer> positions = new HashMap<>();
        for (int i = 0; i < original.recipes.size(); i++) positions.put(original.recipes.get(i).id(), i);
        List<Map<Integer, BigInteger>> terms = new ArrayList<>();
        for (int i = 0; i < original.recipes.size(); i++) terms.add(new LinkedHashMap<>());
        for (int i = 0; i < model.recipes.size(); i++) {
            String id = model.recipes.get(i).id();
            Map<String, BigInteger> counts = programs.containsKey(id) ? PlanCountComputation.of(programs.get(id)) : Map.of(id, BigInteger.ONE);
            for (var entry : counts.entrySet()) {
                budget.check();
                Integer position = positions.get(entry.getKey());
                if (position == null) throw new IllegalArgumentException("Unmapped program recipe " + entry.getKey());
                terms.get(position).put(i, entry.getValue());
            }
        }
        CountMapping mapping = new CountMapping(terms.stream().map(row -> new CountMapping.Expression(row, BigInteger.ZERO)).toList());
        choiceConflicts.add(mapping.conflicts(conflicts, budget));
        budget.note("count_program_conflicts", "pulled=" + conflicts.size() + "; scope=optional_program_view");
    }

    boolean step(PlanningScheduler.Slice slice) {
        try (var costs = budget.trace(budget.traceContext() == null ? PlanningCostTrace.Origin.INTEGER_COUNTS : null, PlanningCostTrace.Stage.SEARCH)) {
            return stepMeasured(slice);
        } catch (Error failure) {
            recordSignal(failure);
            throw failure;
        } catch (RuntimeException failure) {
            // A caller can consume the search directly without a parent
            // limited() hook. Only completed work can authorize recovery.
            recordSignal(failure);
            PlanRetention.checkSignal(failure);
            budget.checkCancellation();
            if (PlanRetention.inFlight(running)) throw failure;
            collectCompleted();
            if (!settled()) throw failure;
            terminalLimit = PlanRetention.exhaustion(failure);
            if (terminalLimit == null) PlanRetention.secondaryFailure(budget, "count_refinement", failure);
            complete = true;
            paused = false;
            close();
            return true;
        }
    }

    private boolean stepMeasured(PlanningScheduler.Slice slice) {
        if (complete || paused) return true;
        if (running != null) {
            if (!running.isDone()) return false;
            harvest(true);
        }
        if (partitionComplete()) return finish(true);
        budget.requireSearchRoom();
        budget.dispatch();
        // Keep useful component work and its downstream candidate pipeline
        // alive for another bounded slice of the same order budget, instead of
        // discarding it at the branch-search quota and redoing sources.
        if (scouting && work >= allowance && allowance < scoutMaximum && hasCandidateProgress()) {
            allowance += Math.min(524_288, scoutMaximum - allowance);
            budget.note("integer_counts_scout", "candidate_progress; allowance=" + allowance);
        }
        if (scouting && !repairScoutExtended && work >= allowance && allowance < scoutMaximum &&
                pending.size() == 1 && deferred.isEmpty() && pending.peekFirst().repair != null && pending.peekFirst().repair.competingViews()) {
            repairScoutExtended = true;
            allowance += Math.min(262144, Math.min(scoutMaximum - allowance, budget.remainingWork() / 16));
            budget.note("integer_counts_scout", "retained_relaxation_views; allowance=" + allowance);
        }
        if (!scouting && work >= allowance && best == null && pending.size() == 1 && pending.peekFirst().matching != null)
            allowance = preprocessingAllowance;
        if (!scouting && !completionTailAttempted && work >= allowance && best == null &&
                pending.size() == 1 && deferred.isEmpty()) {
            // Once per unbounded visit, finish already funded allocation
            // service or let an established signature table probe briefly.
            var branch = pending.peekFirst();
            boolean probing = branch.finiteProbing();
            long extra = probing ? Math.min(262144, Math.min(allowance / 16, budget.remainingWork() / 16)) :
                    branch.proofTask || branch.viewSearch == null ? 0 : branch.viewSearch.allocationCompletionQuantum();
            if (probing || extra > 0) {
                completionTailAttempted = true;
                allowance += Math.min(extra, Long.MAX_VALUE - allowance);
                budget.note("integer_counts_tail", (probing ? "completed_signature_table" : "allocation_completion") +
                        "; allowance=" + allowance);
            }
        }
        if (work >= allowance || work >= improvementUntil) {
            if (best == null && (!pending.isEmpty() || !deferred.isEmpty() || scheduleContinuations.hasPending() || reachability != null)) {
                paused = true;
                if (exchange != null) exchange.publish();
                budget.note("integer_counts_pause", "work=" + work + "; branches=" + branches + "; pending=" + (pending.size() + deferred.size()));
                return true;
            }
            return finish(false);
        }
        if (!shellPrepared) {
            shellPrepared = true;
            prepareShell();
        }
        if (shell != null) return stepShell();
        if (best == null && executionScoutRequested && !executionScoutAssessed && !reachabilityAttempted &&
                work >= 32768 && allowance - work >= 16384 && budget.remainingWork() >= 32768) {
            executionScoutAssessed = true;
            long before = budget.threadTicks();
            boolean smallPopulation;
            try { smallPopulation = compileRecovery && CountReachability.smallClosedPopulation(model); }
            finally { work += charges.add(budget, before); }
            if (smallPopulation) {
                prepareReachability();
                // Optional admission failure must not suppress the older
                // recovery attempt after an actual execution conflict.
                if (reachability == null) reachabilityAttempted = false;
            }
        }
        if (best == null && !reachabilityAttempted && work >= 32768 &&
                (executionBlocked || unresolved && pending.isEmpty() && deferred.isEmpty())) prepareReachability();
        if (reachability != null) return stepReachability();
        int width = slice == null || model.recipes.size() <= 16 ? 1 : Math.min(16, slice.parallelism());
        long setup = budget.threadTicks();
        try {
            prepareDispatch(width);
        } finally {
            work += charges.add(budget, setup);
        }
        if (pending.isEmpty() && deferred.isEmpty()) return finish(!unresolved && best == null);
        int batchWidth = width == 1 ? 1 : width * 2;
        int residentLimit = Math.max(4, batchWidth);
        List<IntegerCountBranch<K>> wave = take(batchWidth, residentLimit);
        // take() transfers ownership out of the frontier. Register it before
        // any deadline/cancellation check in shared-conflict snapshots, so
        // close() can release even a wave that never reaches its first worker.
        dispatched = wave;
        if (wave.isEmpty()) return finish(false);
        peakWidth = Math.max(peakWidth, wave.size());
        long quantum = Math.max(1, Math.min(4096, (Math.min(allowance, improvementUntil) - work) / wave.size()));
        var materials = materialConflicts.snapshot();
        var support = List.copyOf(supportConflicts);
        var choices = choiceConflicts.snapshot();
        PlanPreference<K> incumbent = best == null ? null : best.cost();
        // A conflict pool can be populated before the very first candidate,
        // including from a prior request's certified clauses. It does not turn
        // this witness-seeking order into an infeasibility-only task.
        CountPortfolioPolicy.Mode goal = incumbent == null ? CountPortfolioPolicy.Mode.FIRST_WITNESS : CountPortfolioPolicy.Mode.IMPROVEMENT;
        List<Supplier<IntegerCountBranch<K>>> partitions = new ArrayList<>();
        BigInteger[] incumbentCounts = best == null ? null : model.recipes.stream()
                .map(recipe -> best.plan().patternTimesExact().getOrDefault(recipe.id(), BigInteger.ZERO)).toArray(BigInteger[]::new);
        for (var branch : wave) partitions.add(() -> {
            try {
                if (!sameOrder(branch)) return branch;
                branch.publisher = this;
                branch.incumbentCounts = incumbentCounts;
                branch.run(quantum, materials, support, choices, incumbent,
                        branch.proofTask ? CountPortfolioPolicy.Mode.PROOF : goal, stopped::get);
                return branch;
            } catch (RuntimeException | Error failure) {
                recordSignal(failure);
                throw failure;
            }
        });
        rounds++;
        if (slice != null && wave.size() > 1) {
            waveOwner = slice;
            running = slice.forkStealing(PlanningBudget.Phase.SOLVE, partitions);
            return false;
        }
        for (var partition : partitions) partition.get();
        merge(wave, true);
        dispatched = List.of();
        return false;
    }

    CompletableFuture<?> waitingFor() {
        var join = running;
        return join == null ? null : join.thenApply(ignored -> null);
    }

    boolean paused() {
        return paused;
    }

    /** Budget scheduling hint only; partial quantities are not an executable plan. */
    boolean hasCandidateProgress() {
        if (running != null || pending.size() != 1 || !deferred.isEmpty()) return false;
        var branch = pending.peekFirst();
        // Completing the last component clears its solver before scheduling,
        // assembly and validation finish. Keep the bounded continuation through
        // that handoff; a faster count witness must not lose its existing turn.
        // Inspect live stages, not a sticky success flag or an old count vector:
        // rejecting a candidate must also stop granting it this preference.
        return branch.state == IntegerCountBranch.State.OPEN &&
                (branch.components != null && branch.components.hasSolvedComponent() ||
                        branch.scheduling != null || branch.program != null ||
                        branch.assembling != null || branch.verifying != null ||
                        branch.recovery != null && branch.recovery.hasCandidateProgress());
    }

    /** A retained scaled subproblem can finish without the original large-number relaxation. */
    boolean hasScaledProgress() {
        if (running != null || pending.size() != 1 || !deferred.isEmpty()) return false;
        return pending.peekFirst().scaling != null;
    }

    private IntegerCountBranch<K> uniquePackingCompletionBranch() {
        if (complete || stopped.get() || released.get() || running != null) return null;
        IntegerCountBranch<K> found = null;
        for (var branch : pending) if (branch.state == IntegerCountBranch.State.OPEN && !branch.proofTask && branch.viewSearch != null &&
                branch.viewSearch.activePackingCompletion() != null) {
            if (found != null) return null;
            found = branch;
        }
        for (var branch : deferred) if (branch.state == IntegerCountBranch.State.OPEN && !branch.proofTask && branch.viewSearch != null &&
                branch.viewSearch.activePackingCompletion() != null) {
            if (found != null) return null;
            found = branch;
        }
        return found;
    }

    CountPackingCore activePackingCompletion() {
        if (complete || stopped.get() || released.get() || running != null) return null;
        if (packingCompletionBranch != null) {
            var branch = packingCompletionBranch;
            return branch.state == IntegerCountBranch.State.OPEN && !branch.proofTask && branch.viewSearch != null &&
                    branch.viewSearch.activePackingCompletion() == packingCompletionOwner ? packingCompletionOwner : null;
        }
        // Discovery and expiry use the outer planner's search clock.
        // A queue scan consumes the service slice, never its own cooldown.
        long probeStarted = budget.searchWork();
        if (probeStarted < packingCompletionProbeAfter) return null;
        packingCompletionProbeAfter = probeStarted + Math.min(65_536, Long.MAX_VALUE - probeStarted);
        budget.dispatch((long) pending.size() + deferred.size());
        packingCompletionObserved = uniquePackingCompletionBranch();
        return packingCompletionObserved == null ? null : packingCompletionObserved.viewSearch.activePackingCompletion();
    }

    boolean preferPackingCompletion(CountPackingCore owner, long until) {
        var branch = packingCompletionObserved;
        packingCompletionObserved = null;
        if (complete || stopped.get() || released.get() || running != null || branch == null ||
                packingCompletionBranch != null || !(pending.contains(branch) || deferred.contains(branch)) ||
                branch.proofTask || branch.state != IntegerCountBranch.State.OPEN || branch.viewSearch == null ||
                branch.viewSearch.activePackingCompletion() != owner || until <= budget.searchWork()) return false;
        packingCompletionBranch = branch;
        packingCompletionOwner = owner;
        packingCompletionUntil = until;
        return true;
    }

    boolean ownsPackingCompletion(CountPackingCore owner) {
        return !complete && !stopped.get() && !released.get() && packingCompletionBranch != null &&
                packingCompletionOwner == owner && budget.searchWork() < packingCompletionUntil &&
                packingCompletionBranch.state == IntegerCountBranch.State.OPEN &&
                !packingCompletionBranch.proofTask && packingCompletionBranch.viewSearch != null &&
                packingCompletionBranch.viewSearch.activePackingCompletion() == owner;
    }

    void clearPackingCompletion() {
        packingCompletionObserved = null;
        packingCompletionBranch = null;
        packingCompletionOwner = null;
        packingCompletionUntil = 0;
    }

    boolean hasRetainedViews() {
        if (running != null) return false;
        return hasSpecializedWork() || pending.stream().anyMatch(branch -> branch.viewSearch != null && branch.viewSearch.retained()) ||
                deferred.stream().anyMatch(branch -> branch.viewSearch != null && branch.viewSearch.retained());
    }

    private boolean hasSpecializedWork() {
        // Structural, weighted-LP and grouped-partition frontiers already own
        // bounded continuations. Duplicating generic root workers can starve those
        // frontiers under the shared work limit even with spare CPU threads.
        return pending.stream().anyMatch(branch -> branch.structural != null || branch.parkedStructural != null ||
                branch.lpSearch != null && branch.lpSearch.retained() ||
                branch.viewSearch != null && branch.viewSearch.hasGroupedPartition()) ||
                deferred.stream().anyMatch(branch -> branch.structural != null || branch.parkedStructural != null ||
                        branch.lpSearch != null && branch.lpSearch.retained() ||
                        branch.viewSearch != null && branch.viewSearch.hasGroupedPartition());
    }

    /** A short first attempt keeps its full frontier for the normal continuation. */
    void scout(long maxWork) {
        if (work != 0 || paused || running != null || maxWork <= 0) throw new IllegalStateException("Count search already started");
        boundResumedTurn(maxWork);
    }

    /** Limit only the remaining service. A transferred search has already
     * received a resume grant and may have built a frontier at zero work. */
    void boundResumedTurn(long maxWork) {
        if (maxWork <= 0 || paused || running != null) throw new IllegalStateException("No count turn");
        if (complete) return;
        scouting = true;
        long available = Math.max(0, allowance - work);
        scoutMaximum = work + Math.min(available, maxWork <= Long.MAX_VALUE / 4 ? maxWork * 4 : Long.MAX_VALUE);
        allowance = work + Math.min(available, maxWork);
    }

    /** The coordinator returns unused order work, never refunds work already charged. */
    void resume() {
        resume(2_000_000, false);
    }

    /** The coordinator may test execution shape when sharing a stock-view turn. */
    void considerExecutionScout() { executionScoutRequested = true; }

    /** A competing frontier funds this turn; local progress cannot enlarge its grant. */
    void resumeBounded(long maximumWork) {
        if (maximumWork <= 0) throw new IllegalArgumentException("Non-positive count grant");
        resume(Math.min(2_000_000, maximumWork), true);
    }

    private void resume(long maximumWork, boolean bounded) {
        if (!paused || complete) throw new IllegalStateException("Count search is not suspended");
        long extra = Math.max(1, Math.min(maximumWork, budget.remainingWork() / 2));
        allowance = work > Long.MAX_VALUE - extra ? Long.MAX_VALUE : work + extra;
        scouting = bounded;
        scoutMaximum = allowance;
        completionTailAttempted = false;
        paused = false;
        if (exchange != null && !acceptRootProof()) exchange.receive();
        budget.note("integer_counts_resume", "work=" + work + "; allowance=" + allowance + "; branches=" + branches);
    }

    private List<IntegerCountBranch<K>> take(int width, int residentLimit) {
        List<IntegerCountBranch<K>> selected = new ArrayList<>();
        if (packingCompletionBranch != null) {
            var owner = packingCompletionBranch;
            if (budget.searchWork() < packingCompletionUntil && owner.state == IntegerCountBranch.State.OPEN &&
                    owner.viewSearch != null && owner.viewSearch.activePackingCompletion() == packingCompletionOwner &&
                    (pending.remove(owner) || deferred.remove(owner))) {
                selected.add(owner);
                packingCompletionDispatched = owner;
                releasePropagationCache(owner);
                return selected;
            }
            clearPackingCompletion();
        }
        budget.dispatch((long) pending.size() + deferred.size());
        int resident = 0;
        boolean partition = false;
        for (var branch : pending) if (branch.initialized) {
            resident++;
            partition |= branch.ownsPartition;
        }
        for (var branch : deferred) if (branch.initialized) {
            resident++;
            partition |= branch.ownsPartition;
        }
        // Children still own the proof after a root split. Leave them a
        // residency slot even if every optional search can suspend forever.
        boolean split = rootSplit != null && outstanding.get() > 0;
        boolean needPartition = split && !partition;
        // Share paid service, not turns. After splitting, each retained root
        // competes with one primary frontier. Queuing more siblings is not
        // progress and must not dilute the original witness work.
        if (!deferred.isEmpty() && (split
                ? Long.compareUnsigned(Long.divideUnsigned(continuationWork, Math.min(residentLimit - 1, deferred.size())), frontierWork) <= 0
                : Long.compareUnsigned(continuationWork, Long.divideUnsigned(frontierWork, 3)) <= 0))
            selected.add(deferred.removeFirst());
        int scanned = pending.size();
        while (selected.size() < width && scanned-- > 0) {
            var branch = pending.removeFirst();
            if (!branch.initialized && (resident >= residentLimit ||
                    needPartition && !branch.ownsPartition && resident == residentLimit - 1)) {
                pending.addLast(branch);
                continue;
            }
            if (!branch.initialized) resident++;
            if (branch.ownsPartition) needPartition = false;
            selected.add(branch);
        }
        while (selected.size() < width && !deferred.isEmpty()) selected.add(deferred.removeFirst());
        // The branch keeps its reference until initialization or disposal. Only
        // waiting references count against this optional frontier cache quota.
        selected.forEach(this::releasePropagationCache);
        return selected;
    }

    private void harvest(boolean continueSearch) {
        var future = running;
        running = null;
        waveOwner = null;
        try {
            if (future.isCompletedExceptionally()) {
                // allOf completes only after every child has stopped. Recover
                // independently verified siblings even if another hit a limit.
                merge(dispatched, false);
                future.join();
            } else merge(future.join(), continueSearch);
        } catch (RuntimeException | Error failure) {
            // Both merge paths have already inspected settled siblings.
            // Repeating a failed comparison here can also prevent cleanup.
            dispatched.forEach(IntegerCountBranch::close);
            Throwable cause = PlanRetention.cause(failure);
            if (cause instanceof PlanningBudget.Exhausted limit) throw limit;
            throw failure;
        } finally {
            dispatched = List.of();
        }
    }

    private boolean sameOrder(IntegerCountBranch<K> branch) {
        if (branch.model != model || branch.budget != budget) return false;
        // Registered children inherit the exact admission scope. A separate
        // probe must match it before being attached or sharing feedback.
        if (branch.publisher != null) return branch.publisher == this;
        return branch.amount == amount && branch.force == force && branch.preserve == preserve &&
                Objects.equals(branch.target, target) && branch.seeds.equals(seeds) &&
                branch.external.equals(external) && PlanningInventory.sameAmounts(branch.stock, stock);
    }

    // Called by the owning worker only after original-domain physical
    // validation. Do not transfer workspace or compare partially priced plans.
    void publishWitness(IntegerCountBranch<K> branch) {
        if (branch.model == model && branch.publisher == this && branch.state == IntegerCountBranch.State.FOUND &&
                branch.plan != null && branch.plan.feasible() && branch.plan.missingExact().isEmpty())
            outcomes.witness(branch.plan, true);
    }

    void publishContradiction(IntegerCountBranch<K> branch) {
        if (branch.model != model || branch.publisher != this || (!branch.assumptionsClosed && !branch.cursorClosed)) return;
        if (branch.proofContradiction) outcomes.proveOriginal();
        if (branch.children.isEmpty() && (branch.owesCoverage() || branch.cursorClosed)) closePartition(branch);
    }

    // Single writer per branch. A parent is released only after all its
    // children are registered. No queue walks or harvests on the read side.
    private void closePartition(IntegerCountBranch<K> branch) {
        if (branch.model != model || branch.publisher != this || !branch.ownsPartition) return;
        branch.ownsPartition = false;
        if (outstanding.decrementAndGet() == 0 && !unresolved && !settled()) {
            outcomes.proveOriginal();
            budget.note("count_proof_task", "scope=closed_partition; outcome=PROVEN_INFEASIBLE");
        }
    }

    boolean partitionComplete() { return outcomes.latest().originalInfeasible(); }

    void forward(PlanChannel<K> owner, PlanChannel.Scope scope) {
        outcomes.forward(owner, scope);
    }

    private void collectSettled(List<IntegerCountBranch<K>> wave) {
        // Inspect every completed sibling before optional conflict caches or
        // resumed workspaces can encounter the shared limit. An earlier sibling
        // exhausting during merge must not hide a later closed root proof.
        for (var branch : wave) if (branch.proofContradiction &&
                branch.state == IntegerCountBranch.State.DEAD && sameOrder(branch)) {
            outcomes.proveOriginal();
            budget.note("count_proof_task", "scope=full_root; outcome=PROVEN_INFEASIBLE; work=" + branch.auxiliaryWork);
        }
        for (var branch : wave) if (branch.state == IntegerCountBranch.State.FOUND) retain(branch);
    }

    private void merge(List<IntegerCountBranch<K>> wave, boolean continueSearch) {
        // Commit every paid conclusion before feedback, child setup or
        // another sibling can hit the request limit.
        for (var branch : wave) {
            // Captured extra service is charged to raw work and request budget,
            // but creates no debt in the ordinary continuation/frontier ratio.
            long ticks = branch.drainWorkTicks();
            if (branch == packingCompletionDispatched) packingCompletionDispatched = null;
            else if (branch.deferredVisit) continuationWork += ticks;
            else frontierWork += ticks;
            // Branch and coordinator can run on different workers. Merge the
            // exact visit once, rounding after all branches have contributed.
            work += charges.addTicks(ticks);
            if (branch.choicePruned) choicePrunes++;
        }
        // All worker debits above come from branch-owned receipts,
        // including the inline worker. Only now start a coordinator visit:
        // conflict implications, child propagation and repair setup also
        // belong to this scout. Never start its clock before inline run().
        long before = budget.threadTicks();
        try {
            collectSettled(wave);
            // Workers leave local stops to their owner. A refused
            // cumulative debit, however, closes every search on this account.
            // Commit the whole wave first, but do not start feedback, another
            // view, or a parent recovery on the already refused account.
            if (continueSearch && budget.workRejected()) {
                budget.checkCancellation();
                throw new PlanningBudget.Exhausted(PlanningBudget.Limit.SEARCH_LIMIT);
            }
            consumeBranches(wave, continueSearch);
        } finally {
            work += charges.add(budget, before);
        }
    }

    private void consumeBranches(List<IntegerCountBranch<K>> wave, boolean continueSearch) {
        for (var branch : wave) {
            if (!continueSearch || !sameOrder(branch)) {
                if (branch.ownsPartition && branch.state != IntegerCountBranch.State.FOUND) unresolved = true;
                branch.close();
                continue;
            }
            executionBlocked |= branch.needsRepair || branch.executionRefined;
            if (branch.needsRepair && !repairScheduled) enqueueRepair();
            try {
                shareFeedback(branch);
            } catch (PlanningBudget.Exhausted limit) {
                throw limit;
            } catch (RuntimeException fault) {
                // A completed sibling already settled the original question.
                // Keep the witness/proof; only the shared cache may be partial.
                if (!settled()) throw fault;
                PlanRetention.secondaryFailure(budget, "count_feedback", fault);
            }
            // This is a publication outbox, like learnedMaterials above.
            // Replaying an oversized batch on every yield makes its evicted
            // entries evict one another again, without new proof or usage.
            // Optional cache refusal/eviction loses pruning, never coverage.
            branch.usedMaterials.clear();
            branch.learnedMaterials.clear();
            branch.learnedChoices.clear();
            branch.releaseExecutionConflicts();
            branch.usedChoices.clear();
            // A proof scout may discover a useful count vector whose execution
            // requires support branching. Keep the primary search responsible
            // for those domains; otherwise a bounded optional task could spawn
            // an unbounded ordinary frontier outside its own allowance.
            boolean handedOff = !branch.children.isEmpty() && !branch.proofTask;
            if (handedOff && branch.ownsPartition && branch.current.isEmpty() &&
                    branch.state == IntegerCountBranch.State.SPLIT) {
                rootSplit = trial(branch);
            }
            if (handedOff) for (var child : branch.children) enqueue(child, branch);
            branch.children.clear();
            if (handedOff && (branch.state == IntegerCountBranch.State.SPLIT || branch.cursorClosed))
                closePartition(branch);
            if (duplicateAuxiliary(branch)) {
                budget.note("count_portfolio_reuse", "identical_rows_domains_and_recipe_mapping; retired_mode=" + branch.auxiliaryMode);
                branch.close();
                continue;
            }
            switch (branch.state) {
                case OPEN -> {
                    suspensions++;
                    // A resumed split parent still owns the same retained
                    // frontier throughout its visit. Putting it back behind
                    // fresh children after one worker quantum defeats the
                    // reserved continuation turns as the child queue grows.
                    if (branch.deferredVisit) deferred.addLast(branch);
                    else pending.addLast(branch);
                }
                case FOUND -> branch.close();
                case SPLIT -> {
                    // Keep owned root searches across the split. Children keep
                    // complete coverage; local cutoffs of this optional parent
                    // neither remove children nor open another domain.
                    if (branch.retainSplitWitness()) {
                        suspensions++;
                        branch.deferredVisit = true;
                        deferred.addLast(branch);
                    } else branch.close();
                }
                case UNRESOLVED -> {
                    if (branch.resume()) {
                        suspensions++;
                        branch.deferredVisit = true;
                        deferred.addLast(branch);
                    } else {
                        if (branch.ownsPartition && branch.owesCoverage()) unresolved = true;
                        branch.close();
                    }
                }
                case PRUNED -> {
                    boundPrunes++;
                    branch.close();
                }
                default -> branch.close();
            }
        }
    }

    private void shareFeedback(IntegerCountBranch<K> branch) {
        for (var conflict : branch.learnedMaterials) {
            if (materialConflicts.offer(conflict)) {
                Map<Integer, BigInteger> opposite = new LinkedHashMap<>();
                conflict.terms().forEach((key, value) -> opposite.put(key, value.negate()));
                choiceConflicts.add(List.of(new CountConflict(List.of(new ExactLinearProgram.Constraint(
                        opposite, conflict.upper().negate().subtract(BigInteger.ONE))))));
            }
        }
        materialConflicts.used(branch.usedMaterials);
        if (supportConflicts.size() < 64) for (var conflict : branch.supportConflicts) {
            if (supportConflicts.size() == 64) break;
            supportConflicts.add(conflict);
        }
        // Partial auxiliary conflicts do not change the primary branch's
        // established decision order. Only a closed
        // root proof is promoted immediately; incumbent plans are shared
        // after the same original-recipe execution verification as before.
        if (branch.auxiliaryMode == 0) choiceConflicts.add(branch.learnedChoices);
        else choiceConflicts.add(branch.learnedChoices.stream().filter(c -> c.assumptions().isEmpty()).toList());
        choiceConflicts.used(branch.usedChoices);
    }

    private boolean duplicateAuxiliary(IntegerCountBranch<K> branch) {
        if (branch.auxiliaryMode < 2 || branch.auxiliaryLcg == null || !branch.auxiliaryLive || branch.auxiliaryCompared ||
                branch.state != IntegerCountBranch.State.OPEN && branch.state != IntegerCountBranch.State.UNRESOLVED)
            return false;
        branch.auxiliaryCompared = true;
        for (var other : pending) if (branch.sameAuxiliarySearch(other)) return true;
        for (var other : deferred) if (branch.sameAuxiliarySearch(other)) return true;
        return false;
    }

    private void prepareDispatch(int width) {
        if (best == null) enqueueSchedule();
        if (pending.isEmpty() && deferred.isEmpty()) {
            if (unresolved && best == null && !portfolioScheduled) enqueuePortfolio();
            if (pending.isEmpty()) return;
        }
        // Tiny count models benefit from immediate sibling feedback. Issuing
        // many simultaneous branches delays that feedback and can spend the
        // entire order budget before reaching the cheap sequential witness.
        // Keep their search grain serial; the scheduler still runs other orders
        // and larger independent models on the shared worker pool.
        if (best == null && !portfolioScheduled &&
                (rootSplit != null || !scouting && work >= 131072 && width > 1 && !hasSpecializedWork()))
            enqueuePortfolio();
        if (best == null && !repairScheduled && work >= 32_768) enqueueRepair();
    }

    private void enqueueSchedule() {
        if (!scheduleContinuations.hasPending()) return;
        IntegerCountBranch<K> branch = null;
        try {
            budget.dispatch((long) pending.size() + deferred.size());
            if (pending.stream().filter(value -> value.autonomousSchedule).count() +
                    deferred.stream().filter(value -> value.autonomousSchedule).count() >= 4) return;
            branch = new IntegerCountBranch<>(model, execution, target, amount, stock, seeds, external,
                    preserve, force, budget, started, List.of());
            if (branch.state != IntegerCountBranch.State.OPEN) return;
            branch.shareSchedules(scheduleContinuations);
            var schedule = scheduleContinuations.takePending();
            if (schedule == null) return;
            branch.scheduledCandidate(schedule);
            pending.addLast(branch);
            branch = null;
            branches++;
        } finally {
            if (branch != null) branch.close();
        }
    }

    private void retain(IntegerCountBranch<K> branch) {
        if (!sameOrder(branch) || branch.plan == null || !branch.plan.feasible() || !branch.plan.missingExact().isEmpty()) return;
        if (branch.workspace == 0) return; // Already transferred or disposed.
        // Strict preference is transitive, including a strict win on
        // a known prefix. A previous nonwinner cannot dominate a later
        // improvement. Only the incumbent needs a live workspace.
        if (best != null) {
            try {
                boolean better = best.cost() != null && branch.preference != null
                        ? branch.preference.preferredTo(best.cost())
                        : PlanPreference.preferredPrefix(branch.plan, branch.witnessExecutions,
                                best.plan(), best.executions());
                if (!better) return;
            } catch (RuntimeException failure) {
                PlanRetention.secondaryFailure(budget, "count_comparison", failure);
                improvementUntil = work;
                return;
            }
        }
        // Transfer the branch's existing workspace reservation with the retained
        // program. Harvesting a verified result needs no new deadline-sensitive
        // allocation, and discarded alternatives release their own reservation.
        Incumbent<K> candidate = new Incumbent<>(branch.plan, branch.preference, branch.witnessExecutions, branch.workspace);
        branch.workspace = 0;
        if (best == null) {
            best = candidate;
            outcomes.select(candidate.plan());
            firstWitnessWork = work;
            firstWitnessNanos = System.nanoTime();
            budget.note("integer_counts_first", "work=" + work + "; elapsed_ms=" + (firstWitnessNanos - started) / 1_000_000.0 +
                    "; branches=" + branches + "; result=" + branch.plan.result());
            // Cheap witnesses should not pay a fixed, larger optimization bill.
            // This caps optional improvement only; a verified incumbent is kept.
            long improvement = Math.min(16_384L, Math.max(1024L, work / 16));
            // An unpriced witness is feasible. Never use it as a bound.
            improvementUntil = candidate.cost() == null ? work :
                    Math.min(allowance, work + Math.min(improvement, Math.max(0, (allowance - work) / 8)));
        } else {
            var previous = best;
            best = candidate;
            outcomes.select(candidate.plan());
            if (candidate.cost() == null) improvementUntil = work;
            budget.release(previous.memory());
        }
    }

    private void enqueue(List<ExactLinearProgram.Constraint> constraints) {
        enqueue(constraints, null);
    }

    private void prepareShell() {
        // Small models already have cheap propagation. Optional program views
        // must not recursively start another structural probe of their own.
        if (!compileRecovery || model.recipes.size() < 16) return;
        long before = budget.threadTicks();
        try {
            shell = CountShellCompilation.create(model, target);
            if (shell == null) return;
            boolean small = shell.peeled() < 8 || shell.peeled() * 4L < model.recipes.size();
            if (!shell.targetPeeled() || small && !shell.possibleForkJoin() && !shell.possibleRendezvous()) {
                closeShell();
                return;
            }
            shellAllowance = Math.min(131072, budget.remainingWork() / 32);
            if (shellAllowance < 4096) {
                closeShell();
                return;
            }
            if (small) {
                shellProposal = CountForkJoin.create(model, shell);
                if (shellProposal == null) shellProposal = CountRendezvous.create(model, shell);
                if (shellProposal == null) closeShell();
            } else shellSearch = new CountShellSearch<>(model, shell);
        } finally {
            work += charges.add(budget, before);
        }
    }

    private boolean stepShell() {
        long before = budget.threadTicks();
        try {
            if (shellProbe == null) {
                if (shellProposal != null ? shellProposal.step(shellAllowance - shellWork) : shellSearch.step()) {
                    PlanStep witness = shellProposal != null ? shellProposal.witness() : shellSearch.witness();
                    if (witness == null) {
                        if (shellProposal instanceof CountForkJoin<?> && shell.possibleRendezvous()) {
                            closeShellSearch();
                            shellProposal = CountRendezvous.create(model, shell);
                            if (shellProposal != null) return false;
                        }
                        closeShell();
                        return false;
                    }
                    shellProbe = new IntegerCountBranch<>(model, execution, target, amount, stock, seeds, external,
                            preserve, force, budget, started, List.of());
                    shellProbe.publisher = this;
                    shellProbe.compiledCandidate(shellProposal != null ? shellProposal.counts() : shellSearch.counts(), witness);
                    closeShellSearch();
                    // Verification scales with the original program, not the
                    // small residual solver. It has its own bounded allowance.
                    shellAllowance = shellWork + Math.min(1_000_000, budget.remainingWork() / 8);
                }
            } else shellProbe.run(Math.max(1, Math.min(4096, shellAllowance - shellWork)), List.of(), List.of(),
                    List.of(), null, CountPortfolioPolicy.Mode.FIRST_WITNESS, stopped::get);
        } finally {
            shellWork += shellCharges.add(budget, before);
            work += charges.add(budget, before);
        }
        boolean found = shellProbe != null && shellProbe.state == IntegerCountBranch.State.FOUND;
        if (found) retain(shellProbe);
        if (found || shellProbe != null && shellProbe.state != IntegerCountBranch.State.OPEN || shellWork >= shellAllowance) {
            budget.note("count_shell_probe", "peeled=" + shell.peeled() + "; witness=" + found + "; work=" + shellWork);
            // No assumptions, learned rows, failure or optimization bounds from
            // this restricted view enter the untouched primary count search.
            closeShell();
            if (found) return finish(false);
        }
        return false;
    }

    private void closeShellSearch() {
        if (shellProposal != null) shellProposal.close();
        shellProposal = null;
        if (shellSearch != null) shellSearch.close();
        shellSearch = null;
    }

    private void closeShell() {
        if (shellProbe != null) shellProbe.close();
        shellProbe = null;
        closeShellSearch();
        if (shell != null) shell.close();
        shell = null;
    }

    private void prepareReachability() {
        // A short residual turn cannot start the retained traversal. Keep
        // the conflict eligible when the coordinator resumes this branch.
        if (allowance - work < ForwardCoverability.MINIMUM_WORK) return;
        reachabilityAttempted = true;
        if (!compileRecovery) return;
        long before = budget.threadTicks();
        try {
            reachabilityMaximum = Math.min(524288, budget.remainingWork() / 16);
            reachabilityAllowance = Math.min(32768, Math.min(budget.remainingWork() / 32, allowance - work));
            reachability = CountReachability.create(model, reachabilityAllowance);
            if (reachability != null) reachability.retained();
        } finally {
            accountReachability(before);
        }
    }

    private void accountReachability(long before) {
        reachabilityWork += reachabilityCharges.add(budget, before);
        long spent = charges.add(budget, before);
        work += spent;
        // This separately bounded side task must not evict a nearly completed
        // primary branch from its current turn. Preserve that branch's grant;
        // every auxiliary operation still consumes the shared request budget.
        // Short recovery/scouting views must keep their original handoff cap;
        // extending those can crowd out the next source view entirely.
        if (!scouting) allowance += Math.min(spent, Long.MAX_VALUE - allowance);
    }

    private boolean stepReachability() {
        long before = budget.threadTicks();
        try {
            if (reachabilityProbe == null) {
                if (reachability.step()) {
                    if (reachability.result() == BackwardCoverability.Result.CLOSED) {
                        // This proves the original execution problem, not its
                        // state equation. Never publish an empty count conflict
                        // or let a restricted branch/view export this result.
                        outcomes.proveOriginal();
                    } else if (reachability.result() == BackwardCoverability.Result.WITNESS) {
                        reachabilityProbe = new IntegerCountBranch<>(model, execution, target, amount, stock, seeds, external,
                                preserve, force, budget, started, List.of());
                        reachabilityProbe.publisher = this;
                        reachabilityProbe.compiledCandidate(reachability.counts(), reachability.witness());
                        // A coverability witness still owes forced production,
                        // seed preservation and original-recipe verification.
                        reachabilityAllowance = reachabilityWork + Math.min(131072, budget.remainingWork() / 32);
                    }
                }
            } else reachabilityProbe.run(Math.max(1, Math.min(4096, reachabilityAllowance - reachabilityWork)),
                    List.of(), List.of(), List.of(), null, CountPortfolioPolicy.Mode.FIRST_WITNESS, stopped::get);
        } finally {
            accountReachability(before);
        }
        boolean found = reachabilityProbe != null && reachabilityProbe.state == IntegerCountBranch.State.FOUND;
        if (found) retain(reachabilityProbe);
        if (reachabilityProbe == null && reachability.paused() && !reachabilityProofGranted &&
                reachabilityWork >= reachabilityMaximum && reachability.proofCompletionWork() > 0) {
            // A completed original-state frontier is stronger progress than
            // another unexecutable count vector. Finish its independent check
            // once, within the shared cap; no extra state search is admitted.
            reachabilityProofGranted = true;
            long extra = Math.min(reachability.proofCompletionWork(), Math.min(2_097_152, budget.remainingWork() / 16));
            reachabilityMaximum += Math.min(extra, Long.MAX_VALUE - reachabilityMaximum);
            budget.note("count_reachability_proof", "completed_frontier; additional_work=" + extra);
        }
        if (reachabilityProbe == null && reachability.paused() && reachabilityWork < reachabilityMaximum) {
            // Keep both the original-state frontier and independent checker.
            // More work buys new transitions/checks, not another cold traversal.
            // This optional task still shares the original order's hard cap.
            long extra = Math.min(Math.max(32768, reachabilityWork),
                    Math.min(reachabilityMaximum - reachabilityWork, budget.remainingWork() / 16));
            if (extra >= 1024) {
                reachability.resume(extra);
                reachabilityAllowance = reachabilityWork + extra;
                return false;
            }
        }
        if (partitionComplete() || found || reachabilityProbe != null && reachabilityWork >= reachabilityAllowance ||
                reachabilityProbe == null && reachability.result() != null ||
                reachabilityProbe != null && reachabilityProbe.state != IntegerCountBranch.State.OPEN) {
            budget.note("count_reachability", "closed=" + partitionComplete() + "; verified_witness=" + found + "; work=" + reachabilityWork);
            closeReachability();
            if (partitionComplete() || found) return finish(partitionComplete());
        }
        return false;
    }

    private void closeReachability() {
        if (reachabilityProbe != null) reachabilityProbe.close();
        reachabilityProbe = null;
        if (reachability != null) reachability.close();
        reachability = null;
    }

    private void enqueueRepair() {
        repairScheduled = true;
        if (model.keys.size() > 16 || model.recipes.size() > 32) return;
        var branch = new IntegerCountBranch<>(model, execution, target, amount, stock, seeds, external, preserve, force, budget, started, List.of()).shareSchedules(scheduleContinuations);
        branch.compileRecovery = compileRecovery;
        try {
            if (branch.state != IntegerCountBranch.State.OPEN) return;
            branch.initialized = true;
            branch.partitioned = true;
            branch.repairAssist = true;
            branch.supportSearch = CountSupportSearch.allSources(model, budget);
            if (branch.supportSearch.result() == CountSupportSearch.Result.UNKNOWN) return;
            // This is an optional witness/proof aid. The existing count branches
            // retain their original subspaces and prove nothing from its cutoff.
            pending.addFirst(branch);
            branches++;
            branch = null;
        } finally {
            if (branch != null) branch.close();
        }
    }

    /** A scheduling estimate. Immutable metadata is enough; the child still
     * pays for and validates its own propagation, domain and physical check. */
    private Exchange trial(IntegerCountBranch<K> root) {
        if (root.modelViews == null) return null;
        var reduced = root.modelViews.reduced();
        var view = reduced == null ? root.modelViews.original() : reduced;
        var shape = view.shape();
        int n = shape.variables(), m = view.rows().size();
        if (shape.unfixed() < 2 || !CountModelViews.admissible(n, m, shape.terms(), budget)) return null;
        long first = Math.max(shape.cost(), CountLcg.rootVisit(n, m, shape.terms()));
        long storage = root.workspace + CountLcg.workspaceBytes(n, m, shape.terms());
        return new Exchange(shape.unfixed(), first, storage);
    }

    private static final int[] START_ORDER = {1, 2, 3, 4};
    private static final int[] SPLIT_ORDER = {3, 4, 2, 1};

    private void enqueuePortfolio() {
        int width = START_ORDER.length;
        boolean split = rootSplit != null;
        if (split) {
            // Leave one first visit to the open primary domain. A short
            // scout can try again on its next grant; it cannot enlarge it.
            long room = Math.min(allowance - work, budget.remainingWork());
            long estimate = Math.max(CountPortfolioPolicy.MIN_QUANTUM, rootSplit.work());
            long count = Math.min(room / estimate, budget.availableBytes() / rootSplit.bytes()) - 1;
            if (count <= 0) return;
            width = (int) Math.min(Math.min(count, width), rootSplit.free());
        } else if (model.recipes.size() < 8 || model.recipes.size() > 192 || budget.remainingWork() < 262144) return;
        portfolioScheduled = true;
        for (int i = 0; i < width; i++) {
            int mode = split ? SPLIT_ORDER[i] : START_ORDER[i];
            var branch = new IntegerCountBranch<>(model, execution, target, amount, stock, seeds, external,
                    preserve, force, budget, started, List.of()).shareSchedules(scheduleContinuations);
            if (branch.state != IntegerCountBranch.State.OPEN) {
                branch.close();
                continue;
            }
            branch.auxiliaryMode = mode;
            branch.partitioned = true;
            if (mode == 3) {
                // Reuse the existing strengthened-root slot. Its explicit goal
                // is a bounded exact contradiction search alongside the two
                // witness-seeking continuations, not a reaction to learning a
                // conflict. Its cutoff leaves the primary domain untouched.
                branch.proveRoot(Math.min(262144, budget.remainingWork() / 16));
                budget.note("count_proof_task", "scope=full_root; allowance=" + branch.auxiliaryUntil);
            }
            // Distinct algorithms, same explicit root scope. Their certified
            // conflicts and checked witnesses use the existing merge protocol;
            // a local cutoff cannot close the primary search's pending space.
            pending.addLast(branch);
            branches++;
        }
        budget.note("count_portfolio", "offered=" + width + "; root_split=" + split +
                "; shared_order_budget; original_view_retained");
    }

    private void enqueue(List<ExactLinearProgram.Constraint> constraints, IntegerCountBranch<K> parent) {
        // Pending assumptions are lightweight and explicitly memory charged.
        // Only a bounded number of workspaces are resident; the cumulative
        // number of already closed branches is not a reason to drop siblings.
        var branch = new IntegerCountBranch<>(model, execution, target, amount, stock, seeds, external, preserve, force, budget, started, constraints).shareSchedules(scheduleContinuations);
        branch.branchHistory = branchHistory;
        branch.commonCompilationWork = compilationWork;
        branch.compileRecovery = compileRecovery;
        branches++;
        boolean ordinary = parent == null || parent.ownsPartition;
        if (branch.state != IntegerCountBranch.State.OPEN) {
            if (ordinary) unresolved = true;
            branch.close();
        } else {
            try {
                if (parent != null && parent.sharedBounds != null) retainPropagationCache(branch, parent.sharedBounds);
                if (parent != null) branch.inheritHint(parent);
                if (parent != null && parent.sharedBasis != null) {
                    branch.inheritedBasis = parent.sharedBasis.retain();
                    branch.inheritedBasisOriginal = parent.sharedBasisOriginal;
                    branch.inheritedCoordinates = parent.reduction.coordinates();
                }
                branch.publisher = this;
                branch.ownsPartition = ordinary;
                if (ordinary) outstanding.incrementAndGet();
                pending.addLast(branch);
            } catch (RuntimeException | Error failure) {
                releasePropagationCache(branch);
                branch.close();
                throw failure;
            }
        }
    }

    private void retainPropagationCache(IntegerCountBranch<K> branch, CountBounds.Seed seed) {
        long bytes = seed.retainedBytes();
        // Each waiting sibling is charged conservatively even when it shares
        // a seed. Rejecting a cache retains the branch's complete assumptions;
        // CountBounds reconstructs the same propagation state when it runs.
        if (propagationCaches.size() >= MAX_PENDING_CACHES || bytes > propagationCacheLimit - propagationCacheBytes ||
                !budget.tryReserve(CACHE_ENTRY_BYTES))
            return;
        try {
            propagationCaches.put(branch, bytes);
            branch.inheritedBounds = seed.retain();
            propagationCacheBytes += bytes;
        } catch (RuntimeException | Error failure) {
            propagationCaches.remove(branch);
            budget.release(CACHE_ENTRY_BYTES);
            throw failure;
        }
    }

    private void releasePropagationCache(IntegerCountBranch<K> branch) {
        Long bytes = propagationCaches.remove(branch);
        if (bytes == null) return;
        propagationCacheBytes -= bytes;
        budget.release(CACHE_ENTRY_BYTES);
    }

    private boolean settled() {
        return outcomes.latest().revision() != 0;
    }

    private void collectCompleted() {
        if (released.get()) return;
        // A global deadline can expire between parallel completion and the next
        // coordinator slice. Recover already verified witnesses before cleanup.
        if (running != null && running.isDone()) {
            try {
                harvest(false);
            } catch (PlanningBudget.Exhausted ignored) {
                // Only the interrupted owner's caller classifies this limit.
            } catch (RuntimeException failure) {
                if (!settled()) throw failure;
                PlanRetention.secondaryFailure(budget, "count_sibling", failure);
            }
        }
        if (running == null && !dispatched.isEmpty()) collectSettled(dispatched);
    }

    // Observe a hard stop immediately, even when a different worker has not
    // drained yet. Keep the scheduler's precedence for competing failures.
    private synchronized void recordSignal(Throwable failure) {
        var cause = PlanRetention.cause(failure);
        if (PlanRetention.severity(cause) > PlanRetention.severity(terminalSignal))
            terminalSignal = cause;
    }

    private void checkPublication() {
        var join = running;
        var signal = terminalSignal;
        if (signal != null) PlanRetention.checkSignal(signal);
        if (join != null && join.isCompletedExceptionally()) {
            try { join.join(); }
            catch (RuntimeException failure) {
                PlanRetention.checkSignal(failure);
                if (!released.get() && !settled() &&
                        PlanRetention.exhaustion(failure) == null) {
                    budget.checkCancellation();
                    throw failure;
                }
            }
        }
        budget.checkCancellation();
    }

    /** Nonblocking reads. Only the coordinator can consume a worker barrier. */
    GraphPlan<K> confirmedPlan() {
        checkPublication();
        return outcomes.latest().plan();
    }

    boolean confirmedInfeasible() {
        checkPublication();
        return partitionComplete();
    }

    // Once step has delivered a stop, the historical result remains
    // inspectable. A live wave may still hold an unobserved hard stop.
    GraphPlan<K> result() {
        return running == null ? outcomes.latest().plan() : confirmedPlan();
    }

    boolean infeasible() {
        return running == null ? partitionComplete() : confirmedInfeasible();
    }

    private boolean finish(boolean proved) {
        complete = true;
        if (proved && !unresolved && outstanding.get() == 0 && !settled()) outcomes.proveOriginal();
        budget.note("integer_counts", "branches=" + branches + "; slices=" + rounds + "; suspended=" + suspensions +
                "; peak_width=" + peakWidth + "; work=" + work + "/" + allowance + "; incumbent_bytes=" + (best == null ? 0 : best.memory()) +
                "; bound_prunes=" + boundPrunes + "; unresolved=" + unresolved + "; witness=" + (best != null) +
                "; first_work=" + firstWitnessWork + "; improvement_work=" + (firstWitnessWork < 0 ? 0 : work - firstWitnessWork) +
                "; improvement_ms=" + (firstWitnessWork < 0 ? 0 : (System.nanoTime() - firstWitnessNanos) / 1_000_000.0));
        choiceConflicts.report();
        materialConflicts.report();
        try {
            if (model != null) compiler.countSessions.remember(model, choiceConflicts.snapshot(), budget);
            if (exchange != null) exchange.publish();
        } catch (PlanningBudget.Exhausted exhausted) {
            // Reusing a finished proof in a later request is optional. A cache
            // admission or its independent checker cannot revoke the already
            // established result when the shared deadline has just expired.
            budget.note("count_cache", "finished_result_retained; optional_publish_limit=" + exhausted.limit());
        } catch (RuntimeException fault) {
            if (!settled()) throw fault;
            PlanRetention.secondaryFailure(budget, "count_cache", fault);
        } finally {
            close();
        }
        return true;
    }

    @Override
    public void close() {
        if (!stopped.compareAndSet(false, true)) return;
        CompletableFuture<?> future = running;
        if (future != null && waveOwner != null) waveOwner.releaseAfter(future, this::release);
        else release();
    }

    private void release() {
        if (!released.compareAndSet(false, true)) return;
        // close() reaches here only after the workers drain. Drop the
        // completed batch without keeping all of its branch objects alive.
        var join = running;
        if (join != null && join.isCompletedExceptionally()) {
            try { join.join(); }
            catch (RuntimeException failure) { recordSignal(failure); }
        }
        running = null;
        waveOwner = null;
        clearPackingCompletion();
        packingCompletionDispatched = null;
        closeShell();
        closeReachability();
        budget.release(CACHE_ENTRY_BYTES * propagationCaches.size());
        propagationCaches.clear();
        propagationCacheBytes = 0;
        pending.forEach(IntegerCountBranch::close);
        deferred.forEach(IntegerCountBranch::close);
        dispatched.forEach(IntegerCountBranch::close);
        pending.clear();
        deferred.clear();
        dispatched = List.of();
        if (model != null && (proofs == null || proofs.model != model)) model.close();
        if (execution != null) execution.close();
        choiceConflicts.close();
        materialConflicts.close();
        if (branchHistory != null) branchHistory.close();
        if (scheduleContinuations != null) scheduleContinuations.close();
        if (best != null) budget.release(best.memory());
    }

    /** A local neighborhood may borrow this idle frontier only until resume. */
    CountPaymentExchange<K> exchange(GraphPlan<K> receipt) {
        if (!paused || complete || stopped.get() || released.get() || running != null ||
                pending.size() + deferred.size() != 1) return null;
        var branch = pending.isEmpty() ? deferred.peekFirst() : pending.peekFirst();
        if (branch.state != IntegerCountBranch.State.OPEN || branch.proofTask ||
                branch.auxiliaryMode != 0 || branch.viewSearch == null) return null;
        var source = branch.viewSearch.paymentSource();
        return source == null ? null : new CountPaymentExchange<>(model, receipt, budget,
                source.work(), source.parentCount(), source::parentPoint);
    }
}
