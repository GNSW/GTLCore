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

    private final RecipeCountModel<K> model;
    private GraphCompiler<K> compiler;
    private final CountExecution<K> execution;
    private final K target;
    private final long amount, started;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final boolean preserve, force;
    private final boolean compileRecovery;
    private final PlanningBudget budget;
    private final Deque<IntegerCountBranch<K>> pending = new ArrayDeque<>(), deferred = new ArrayDeque<>();
    final CountBounds.Checkpoints checkpoints = new CountBounds.Checkpoints();
    private final CountCutPool materialConflicts;
    private final CountConflictPool choiceConflicts;
    private OrderProofs<K> proofs;
    private OrderProofs<K>.Exchange exchange;
    private CountBranchHistory branchHistory;
    private CountScheduleContinuations<K> scheduleContinuations;
    private long compilationWork;
    private final AtomicBoolean stopped = new AtomicBoolean(), released = new AtomicBoolean();
    private volatile CompletableFuture<?> running;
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
    private boolean complete, repairScheduled;
    private boolean portfolioScheduled;
    private boolean rootSplit;
    private CountShellCompilation<K> shell;
    private AnytimeQueue.Ticket shellLane;
    private CountShellCompilation.Proposal shellProposal;
    private boolean shellPrepared;
    private IntegerCountBranch<K> shellProbe;
    private long shellWork;
    private boolean executionBlocked, reachabilityAttempted;
    private boolean executionScoutRequested, executionScoutAssessed;
    private final AnytimeQueue lanes;
    private final AnytimeQueue.Ticket tree;
    private AnytimeQueue.Ticket originalState;
    private CountReachability<K> reachability;
    private IntegerCountBranch<K> reachabilityProbe;
    private long reachabilityWork;
    private final Service service = new Service();
    private final PlanningBudget.Charges shellCharges = new PlanningBudget.Charges();
    private final PlanningBudget.Charges reachabilityCharges = new PlanningBudget.Charges();
    private long firstWitnessWork = -1, firstWitnessNanos;
    private int branches, rounds, suspensions, boundPrunes, choicePrunes, peakWidth;
    private long descents, steals;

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
            this.proofs = proofs;
            choiceConflicts = new CountConflictPool(budget);
            materialConflicts = new CountCutPool(budget);
            this.started = started;
            long compilationStarted = budget.threadTicks();
            model = RecipeCountModel.create(compiler, target, amount, this.stock, this.seeds, this.external, excluded, force, budget);
            lanes = new AnytimeQueue(budget);
            // Start with one pass over the coordinates. Subsequent service
            // follows measured visits, including every donated partition.
            tree = lanes.add("tree", model == null ? 0 :
                    ((long) model.keys.size() + model.recipes.size()) * PlanningBudget.WORK_SCALE, 0);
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
        // The closure accounts for its own traversal. Only the temporary
        // identity set and the two immutable lists are needed for handoff.
        long workspace = 512L + 80L * model.recipes.size() + 16L * model.keys.size();
        if (!budget.tryReserve(workspace)) return Handoff.DECLINED;
        boolean sameOrder;
        try {
            var closure = destination.countClosure(target, seeds.keySet(), excluded, budget);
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
        if (reuseCountFacts()) return Handoff.TRANSFERRED;
        model.recoveryTemplates = destination.recoveryTemplates;
        model.rowTemplates = destination.rowTemplates;
        if (!sameOrder) {
            // Recipe order diversifies actual branching and candidate search.
            // A complete supply match permits clauses, not removal of that arm.
            exchange.receive();
            budget.note("integer_counts_share", "complete_scope; distinct_order; recipes=" + model.recipes.size());
            return Handoff.SHARED;
        }
        exchange.receive();
        budget.note("integer_counts_transfer", "complete_scope; recipes=" + model.recipes.size() +
                "; retained_work=" + service.work() + "; branches=" + branches);
        return Handoff.TRANSFERRED;
    }

    /** Pull original order clauses into an optional program view. No reverse inference is made. */
    void importProgramConflicts(RecipeCountModel<K> original, Map<String, PlanStep> programs, List<CountConflict> conflicts) {
        if (model == null || partitionComplete() || conflicts.isEmpty() || service.work() != 0) return;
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
        try (var shared = proofs == null ? null : budget.retained(proofs);
             var feedback = budget.retained(choiceConflicts);
             var cuts = budget.retained(materialConflicts);
             var retained = budget.retained(checkpoints);
             var costs = budget.trace(budget.traceContext() == null ? PlanningCostTrace.Origin.INTEGER_COUNTS : null, PlanningCostTrace.Stage.SEARCH)) {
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
            close();
            return true;
        }
    }

    private boolean stepMeasured(PlanningScheduler.Slice slice) {
        if (complete) return true;
        var returning = running;
        if (returning != null) {
            if (!returning.isDone()) return false;
            harvest(true);
        }
        if (partitionComplete()) return finish(true);
        if (exchange != null && best == null) {
            long before = budget.threadTicks();
            try {
                // A visit can resume on another worker or after another full-model
                // frontier. Exchange only new revisions while the workers are idle.
                if (acceptRootProof()) return finish(true);
                exchange.receive();
                exchange.publish();
            } finally {
                service.account(budget, before);
            }
        }
        // A verified plan is already visible. Finish its peers that are
        // assembling or checking an execution word, without opening another
        // speculative tree or assigning a fixed improvement allowance.
        if (best != null) {
            pending.removeIf(this::retireUnpriced);
            deferred.removeIf(this::retireUnpriced);
            if (pending.isEmpty() && deferred.isEmpty()) return finish(false);
        }
        // The return path settles a previously won turn. Finish any
        // conclusive result above, but do not bypass the parent queue
        // to start another search or fork a second wave.
        if (returning != null) return false;
        budget.requireSearchRoom();
        budget.dispatch();
        if (best == null && executionScoutRequested && !executionScoutAssessed && !reachabilityAttempted && rounds != 0) {
            executionScoutAssessed = true;
            long before = budget.threadTicks();
            boolean smallPopulation;
            try { smallPopulation = compileRecovery && CountReachability.smallClosedPopulation(model); }
            finally { service.account(budget, before); }
            if (smallPopulation) {
                prepareReachability();
                // Optional admission failure must not suppress the older
                // recovery attempt after an actual execution conflict.
                if (reachability == null) reachabilityAttempted = false;
            }
        }
        if (best == null && !reachabilityAttempted &&
                (executionBlocked || unresolved && pending.isEmpty() && deferred.isEmpty())) prepareReachability();
        if (best != null && shellLane != null) closeShell();
        if (best != null && reachability != null) closeReachability();
        var lane = lanes.select();
        if (lane == null) return finish(!unresolved && best == null);
        try (var turn = lane.begin()) {
            if (lane == shellLane) {
                do {
                    budget.dispatch();
                    if (stepShell()) return true;
                } while (shellLane != null && !turn.yielded());
                return false;
            }
            if (lane == originalState) {
                do {
                    budget.dispatch();
                    if (stepReachability()) return true;
                } while (reachability != null && !turn.yielded());
                return false;
            }
            return stepTree(slice);
        }
    }

    private boolean retireUnpriced(IntegerCountBranch<K> branch) {
        if (branch.assembling != null || branch.verifying != null) return false;
        branch.close();
        return true;
    }

    private boolean stepTree(PlanningScheduler.Slice slice) {
        int width = slice == null ? 1 : slice.parallelism();
        long setup = budget.threadTicks();
        try {
            prepareDispatch();
        } finally {
            service.account(budget, setup);
        }
        if (pending.isEmpty() && deferred.isEmpty()) {
            tree.finish();
            return shellLane == null && reachability == null && finish(!unresolved && best == null);
        }
        int batchWidth = width == 1 ? 1 : width * 2;
        return dispatchWave(take(batchWidth, Math.max(4, batchWidth)), slice);
    }

    /** Transfer exclusive ownership of a mutable wave before the first
     * interruptible snapshot. Only its coordinator may start or harvest it. */
    boolean dispatchWave(List<IntegerCountBranch<K>> wave, PlanningScheduler.Slice slice) {
        if (running != null || !dispatched.isEmpty() || complete || stopped.get())
            throw new IllegalStateException("Count search cannot accept another wave");
        dispatched = wave;
        if (wave.isEmpty()) return finish(false);
        peakWidth = Math.max(peakWidth, wave.size());
        rounds++;
        var guidance = new Guidance();
        if (slice != null && wave.size() > 1) {
            waveOwner = slice;
            running = new TreeTurn(slice, wave, guidance).start();
            return false;
        }
        for (var branch : wave) guidance.visit(branch);
        merge(wave, true);
        dispatched = List.of();
        return false;
    }

    /** Immutable for the duration of a visit. Only an independently
     * validated and priced solution supplies an improvement bound. */
    private final class Guidance {
        final List<ExactLinearProgram.Constraint> materials = materialConflicts.snapshot();
        final List<CountGuard> support = materialConflicts.guards();
        final List<CountConflict> choices = choiceConflicts.snapshot();
        final PlanPreference<K> incumbent = best == null ? null : best.cost();
        final BigInteger[] counts = best == null ? null : model.recipes.stream()
                .map(recipe -> best.plan().patternTimesExact().getOrDefault(recipe.id(), BigInteger.ZERO)).toArray(BigInteger[]::new);

        void visit(IntegerCountBranch<K> branch) {
            if (!sameOrder(branch)) return;
            branch.publisher = IntegerCountSearch.this;
            branch.incumbentCounts = counts;
            branch.run(materials, support, choices, incumbent,
                    branch.proofTask ? CountPortfolioPolicy.Mode.PROOF :
                    incumbent == null ? CountPortfolioPolicy.Mode.FIRST_WITNESS : CountPortfolioPolicy.Mode.IMPROVEMENT,
                    stopped::get);
        }
    }

    /**
     * One bounded visit per worker. A lane finishing early can descend
     * into a fresh child or steal an untouched sibling without a new fork.
     * Only frontier transfers run under this lock. The normal merge path
     * registers all children before paying the parent's proof obligation.
     * The scheduler's private drain still owns every unfinished branch.
     */
    private final class TreeTurn {
        final PlanningScheduler.Slice slice;
        final List<IntegerCountBranch<K>> live;
        volatile Guidance guidance;

        TreeTurn(PlanningScheduler.Slice slice, List<IntegerCountBranch<K>> wave, Guidance guidance) {
            this.slice = slice;
            this.live = wave;
            this.guidance = guidance;
        }

        CompletableFuture<?> start() {
            var tasks = new ArrayList<Supplier<Boolean>>(live.size());
            for (var branch : live) tasks.add(() -> service(branch));
            // The tracked barrier itself owns the mutable visit list. An
            // untracked projection can still be pending when dispose runs.
            return slice.forkStealing(PlanningBudget.Phase.SOLVE, tasks);
        }

        private Boolean service(IntegerCountBranch<K> branch) {
            long start = System.nanoTime();
            long before = budget.serviceTicks();
            try (var retained = budget.retained(checkpoints)) {
                while (true) {
                    guidance.visit(branch);
                    // Completed witnesses are already visible to the anytime
                    // publisher. Keep their comparison in frontier order so
                    // completion races do not break ties on incomparable costs.
                    if (branch.plan != null ||
                            branch.state == IntegerCountBranch.State.OPEN && branch.children.isEmpty()) return true;
                    branch = transfer(branch, start, before);
                    if (branch == null) return true;
                }
            } catch (RuntimeException | Error failure) {
                recordSignal(failure);
                throw failure;
            }
        }

        private synchronized IntegerCountBranch<K> transfer(IntegerCountBranch<K> branch, long start, long before) {
            if (terminalSignal != null || stopped.get() || budget.workRejected()) return null;
            boolean children = !branch.children.isEmpty() && branch.ownsPartition;
            boolean changed = !branch.learnedChoices.isEmpty() || !branch.learnedMaterials.isEmpty() ||
                    !branch.supportConflicts.isEmpty();
            merge(List.of(branch), true);
            live.remove(branch);
            if (changed && !partitionComplete()) guidance = new Guidance();
            if (branch.state == IntegerCountBranch.State.OPEN || pending.isEmpty() ||
                    partitionComplete() || best != null) return null;

            // The splitting worker keeps depth-first locality. A thief takes
            // the oldest pending domain. Deferred and already-live visits keep
            // their paid share through the normal coordinator dispatch.
            var next = children ? pending.peekLast() : pending.peekFirst();
            if (!next.ownsPartition || next.initialized) return null;
            if (!canExpand(budget.availableBytes(), CountBranchWorkspace.model(model, next.current.size()))) return null;
            if (!slice.tryDispatchWorker(start, before)) return null;
            live.add(next);
            if (children) pending.removeLast();
            else pending.removeFirst();
            if (children) descents++;
            else steals++;
            return next;
        }
    }

    CompletableFuture<?> waitingFor() {
        var join = running;
        return join == null ? null : join.thenApply(ignored -> null);
    }

    boolean awaitingWorkers() {
        return PlanRetention.inFlight(running);
    }

    void considerExecutionScout() { executionScoutRequested = true; }

    private List<IntegerCountBranch<K>> take(int width, int residentLimit) {
        List<IntegerCountBranch<K>> selected = new ArrayList<>();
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
        boolean needPartition = !partition && outstanding.get() > 0;
        // Both classes advance on actual service. A newly created sibling
        // cannot dilute the credit of the retained continuation queue.
        if (!deferred.isEmpty() && service.preferContinuation())
            selected.add(deferred.removeFirst());
        // Charge nothing until admission. During selection, the new siblings
        // have not yet opened their models, so they are absent from the ledger.
        long available = budget.availableBytes();
        int scanned = pending.size();
        while (selected.size() < width && scanned-- > 0) {
            var branch = pending.removeFirst();
            // Retained split parents and already-initialized proposals
            // can fill every nominal slot without owning any proof domain.
            // Pace optional opens, but keep one funded proof lane live.
            if (!branch.initialized && !(needPartition && branch.ownsPartition) &&
                    resident >= residentLimit - (needPartition ? 1 : 0)) {
                pending.addLast(branch);
                continue;
            }
            if (!branch.initialized) {
                long bytes = CountBranchWorkspace.model(model, branch.current.size());
                if (resident > 0 && !canExpand(available, bytes)) {
                    pending.addLast(branch);
                    continue;
                }
                available -= bytes;
                resident++;
            }
            if (branch.ownsPartition) needPartition = false;
            selected.add(branch);
        }
        while (selected.size() < width && !deferred.isEmpty()) selected.add(deferred.removeFirst());
        return selected;
    }

    // Opening another concurrent model also creates transient propagation
    // and validation state. Pace only the extra opens. The last runnable
    // branch always gets a normal, reclaiming allocation attempt.
    private static boolean canExpand(long free, long bytes) {
        return free - bytes >= bytes;
    }

    private void harvest(boolean continueSearch) {
        var future = running;
        running = null;
        waveOwner = null;
        long before = budget.serviceTicks();
        try {
            // The drain has stopped every child. Recover independently
            // verified siblings even if another worker hit a limit.
            merge(dispatched, continueSearch && !future.isCompletedExceptionally());
            future.join();
        } catch (RuntimeException | Error failure) {
            // Both merge paths have already inspected settled siblings.
            // Repeating a failed comparison here can also prevent cleanup.
            dispatched.forEach(IntegerCountBranch::close);
            Throwable cause = PlanRetention.cause(failure);
            if (cause instanceof PlanningBudget.Exhausted limit) throw limit;
            throw failure;
        } finally {
            dispatched = List.of();
            // Asynchronous harvest is outside the tree lease. The workers
            // have already returned their own ticks via delegation.
            tree.account(budget.serviceTicks() - before);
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

    /** Coordinator only, after every member of the supplied wave has stopped. */
    void collectSettled(List<IntegerCountBranch<K>> wave) {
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

    /** Worker receipts are drained once per wave. Coordinator work
     * contributes to the same rounded total without biasing either lane. */
    static final class Service {
        private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
        private long frontier, continuation, total;

        void collect(IntegerCountBranch<?> branch) {
            long paid = branch.drainServiceTicks();
            if (branch.deferredVisit) continuation += paid;
            else frontier += paid;
            total += charges.addTicks(branch.drainWorkTicks());
        }

        void account(PlanningBudget budget, long mark) {
            total += charges.add(budget, mark);
        }

        long work() { return total; }

        boolean preferContinuation() { return Long.compareUnsigned(continuation, frontier) <= 0; }
    }

    private void merge(List<IntegerCountBranch<K>> wave, boolean continueSearch) {
        // Commit every paid conclusion before feedback, child setup or
        // another sibling can hit the request limit.
        for (var branch : wave) {
            service.collect(branch);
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
            service.account(budget, before);
        }
    }

    private void consumeBranches(List<IntegerCountBranch<K>> wave, boolean continueSearch) {
        for (var branch : wave) {
            if (!continueSearch || !sameOrder(branch)) {
                if (branch.ownsPartition && branch.state != IntegerCountBranch.State.FOUND) unresolved = true;
                branch.close();
                continue;
            }
            // A root already validating a candidate does not need a duplicate
            // count model. Offer the structural projection once the ordinary
            // root starts solving or needs a different physical order.
            if (compileRecovery && !shellPrepared && best == null && branch.ownsPartition &&
                    branch.current.isEmpty() && branch.state == IntegerCountBranch.State.OPEN &&
                    !branch.partitioned && branch.scheduling == null && branch.assembling == null &&
                    branch.verifying == null && branch.lower != null && branch.upper != null) {
                shellPrepared = true;
                shellLane = lanes.add("suffix", (model.incidences + model.recipes.size()) * PlanningBudget.WORK_SCALE, 0);
            }
            // A stalled speculative ordering may send a local neighborhood
            // into a long repair without ever closing a physical branch.
            // Invite an independent small-state scout, not a contradiction.
            executionScoutRequested |= branch.failureNeighborhood != null;
            executionBlocked |= branch.needsRepair || branch.executionRefined;
            if (best == null && branch.needsRepair && !repairScheduled) enqueueRepair();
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
            branch.supportConflicts.clear();
            branch.usedSupport = null;
            branch.learnedMaterials.clear();
            // A proof scout may discover a useful count vector whose execution
            // requires support branching. Keep the primary search responsible
            // for those domains; otherwise a bounded optional task could spawn
            // an unbounded ordinary frontier outside its own allowance.
            boolean handedOff = !branch.children.isEmpty() && !branch.proofTask;
            if (handedOff && branch.ownsPartition && branch.current.isEmpty() &&
                    branch.state == IntegerCountBranch.State.SPLIT) {
                // Only start independent root variants for a genuine optimization split.
                // Physical partitions and single-variable splits have no distinct orderings.
                if (branch.modelViews != null) {
                    var reduced = branch.modelViews.reduced();
                    var view = reduced == null ? branch.modelViews.original() : reduced;
                    rootSplit = view.shape().unfixed() > 1;
                }
            }
            if (handedOff) for (var child : branch.children) enqueue(child, branch);
            branch.clearChildren();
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

    private void shareMaterial(ExactLinearProgram.Constraint row) {
        if (materialConflicts.offer(row))
            choiceConflicts.add(List.of(new CountConflict(List.of(CountConflict.opposite(row)))));
    }

    private void shareFeedback(IntegerCountBranch<K> branch) {
        for (var row : branch.learnedMaterials) shareMaterial(row);
        for (var condition : branch.supportConflicts) materialConflicts.offer(condition);
        materialConflicts.used(branch.usedMaterials, branch.usedSupport);
        branch.publishChoices(choiceConflicts);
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

    private void prepareDispatch() {
        if (best != null) return;
        enqueueSchedule();
        if (pending.isEmpty() && deferred.isEmpty()) {
            if (unresolved && best == null && !portfolioScheduled) enqueuePortfolio();
            if (pending.isEmpty()) return;
        }
        if (!portfolioScheduled && rootSplit) enqueuePortfolio();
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

    /** Lift a program expressed in this order's original coordinates.
     * The producer owns the returned branch until handoff or cleanup. It can
     * deliver a physically checked plan but cannot close the search domain. */
    IntegerCountBranch<K> proposal(BigInteger[] counts, PlanStep word) {
        if (model == null || stopped.get()) throw new IllegalStateException("Inactive count search");
        if (counts.length != model.recipes.size()) throw new IllegalArgumentException("Wrong count dimension");
        var branch = new IntegerCountBranch<>(model, execution, target, amount, stock, seeds, external,
                preserve, force, budget, started, List.of());
        try {
            branch.publisher = this;
            branch.compiledCandidate(counts, Objects.requireNonNull(word));
            return branch;
        } catch (RuntimeException | Error failure) {
            branch.close();
            throw failure;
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
                return;
            }
        }
        // Transfer only the paid program storage. Harvesting a verified
        // result must never need another reservation or deadline check.
        long retained = branch.witnessWorkspace();
        Incumbent<K> candidate = new Incumbent<>(branch.plan, branch.preference, branch.witnessExecutions, retained);
        branch.transferWorkspace(retained);
        if (best == null) {
            best = candidate;
            outcomes.select(candidate.plan());
            firstWitnessWork = service.work();
            firstWitnessNanos = System.nanoTime();
            budget.note("integer_counts_first", "work=" + service.work() + "; elapsed_ms=" + (firstWitnessNanos - started) / 1_000_000.0 +
                    "; branches=" + branches + "; result=" + branch.plan.result());
        } else {
            var previous = best;
            best = candidate;
            outcomes.select(candidate.plan());
            budget.release(previous.memory());
        }
    }

    private void enqueue(List<ExactLinearProgram.Constraint> constraints) {
        enqueue(constraints, null);
    }

    private boolean stepShell() {
        long before = budget.threadTicks();
        try {
            if (shellProbe != null) {
                shellProbe.run(List.of(), List.of(), List.of(), null, CountPortfolioPolicy.Mode.FIRST_WITNESS,
                        stopped::get);
            } else if (shellProposal == null) {
                if (shell == null) {
                    shell = CountShellCompilation.create(model, target);
                    if (shell == null) {
                        closeShell();
                        return false;
                    }
                }
                if (!shell.step()) return false;
                if (!shell.targetPeeled()) {
                    closeShell();
                    return false;
                }
                nextShellProposal();
                return false;
            } else {
                if (!shellProposal.step()) return false;
                var witness = shellProposal.witness();
                if (witness == null) {
                    nextShellProposal();
                    return false;
                }
                shellProbe = proposal(shellProposal.counts(), witness);
                shellProposal.close();
                shellProposal = null;
            }
        } finally {
            shellWork += shellCharges.add(budget, before);
            service.account(budget, before);
        }
        if (shellProbe.state == IntegerCountBranch.State.OPEN) return false;
        boolean found = shellProbe.state == IntegerCountBranch.State.FOUND;
        if (found) retain(shellProbe);
        budget.note("count_shell_probe", "peeled=" + shell.peeled() + "; witness=" + found + "; work=" + shellWork);
        closeShell();
        return found && finish(false);
    }

    private void nextShellProposal() {
        var previous = shellProposal;
        if (previous != null) previous.close();
        shellProposal = null;
        if (previous instanceof CountShellSearch<?>) {
            closeShell();
            return;
        }
        if (previous == null) shellProposal = CountForkJoin.create(model, shell);
        if (shellProposal == null && !(previous instanceof CountRendezvous<?>))
            shellProposal = CountRendezvous.create(model, shell);
        if (shellProposal == null) {
            // Fork and rendezvous also contribute a physical order. Only
            // suppress a duplicate generic projection of the active root.
            var root = pending.size() == 1 && deferred.isEmpty() ? pending.peekFirst() : null;
            if (root != null && root.ownsPartition && root.current.isEmpty() && shell.alreadyFixed(root.lower, root.upper))
                closeShell();
            else shellProposal = new CountShellSearch<>(model, shell);
        }
    }

    private void closeShell() {
        if (shellLane != null) shellLane.finish();
        shellLane = null;
        if (shellProbe != null) shellProbe.close();
        shellProbe = null;
        if (shellProposal != null) shellProposal.close();
        shellProposal = null;
        if (shell != null) shell.close();
        shell = null;
    }

    private void prepareReachability() {
        reachabilityAttempted = true;
        if (!compileRecovery) return;
        long before = budget.threadTicks();
        long service = budget.serviceTicks();
        try {
            reachability = CountReachability.create(model);
            if (reachability != null) {
                long setup = budget.serviceTicks() - service;
                originalState = lanes.add(reachability, setup, setup);
            }
        } finally {
            accountReachability(before);
        }
    }

    private void accountReachability(long before) {
        reachabilityWork += reachabilityCharges.add(budget, before);
        service.account(budget, before);
    }

    private boolean stepReachability() {
        boolean exhausted = false;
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
                        reachabilityProbe = proposal(reachability.counts(), reachability.witness());
                        // A coverability witness still owes forced production,
                        // seed preservation and original-recipe verification.
                    }
                    exhausted = reachabilityProbe == null;
                }
            } else reachabilityProbe.run(List.of(), List.of(), List.of(), null,
                    CountPortfolioPolicy.Mode.FIRST_WITNESS, stopped::get);
        } finally {
            accountReachability(before);
        }
        boolean found = reachabilityProbe != null && reachabilityProbe.state == IntegerCountBranch.State.FOUND;
        if (found) retain(reachabilityProbe);
        if (exhausted || reachabilityProbe != null && reachabilityProbe.state != IntegerCountBranch.State.OPEN) {
            budget.note("count_reachability", "closed=" + partitionComplete() + "; verified_witness=" + found + "; work=" + reachabilityWork);
            closeReachability();
            if (partitionComplete() || found) return finish(partitionComplete());
        }
        return false;
    }

    private void closeReachability() {
        if (originalState != null) originalState.finish();
        originalState = null;
        if (reachabilityProbe != null) reachabilityProbe.close();
        reachabilityProbe = null;
        if (reachability != null) reachability.close();
        reachability = null;
    }

    private void enqueueRepair() {
        repairScheduled = true;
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
    private void enqueuePortfolio() {
        portfolioScheduled = true;
        // A split or unresolved root is the signal for independent searches.
        // Queue descriptors only. Workspace is acquired when a branch runs.
        int offered = 0;
        for (int mode = 1; mode <= 4; mode++) {
            var branch = new IntegerCountBranch<>(model, execution, target, amount, stock, seeds, external,
                    preserve, force, budget, started, List.of()).shareSchedules(scheduleContinuations);
            if (branch.state != IntegerCountBranch.State.OPEN) {
                branch.close();
                continue;
            }
            branch.auxiliaryMode = mode;
            branch.partitioned = true;
            if (mode == 3) {
                // The strengthened root shares the ordinary continuation queue.
                branch.proveRoot();
                budget.note("count_proof_task", "scope=full_root");
            }
            // Distinct algorithms, same explicit root scope. Their certified
            // conflicts and checked witnesses use the existing merge protocol;
            // a local cutoff cannot close the primary search's pending space.
            pending.addLast(branch);
            branches++;
            offered++;
        }
        budget.note("count_portfolio", "offered=" + offered + "; root_split=" + rootSplit +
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
                if (parent != null && parent.sharedBounds != null) branch.inheritedBounds = parent.sharedBounds.retain();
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
                branch.close();
                throw failure;
            }
        }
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
                "; peak_width=" + peakWidth + "; descents=" + descents + "; steals=" + steals +
                "; work=" + service.work() + "; incumbent_bytes=" + (best == null ? 0 : best.memory()) +
                "; bound_prunes=" + boundPrunes + "; unresolved=" + unresolved + "; witness=" + (best != null) +
                "; first_work=" + firstWitnessWork + "; improvement_work=" + (firstWitnessWork < 0 ? 0 : service.work() - firstWitnessWork) +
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
        closeShell();
        closeReachability();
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

    CountPaymentExchange<K> exchange(GraphPlan<K> receipt) {
        var source = paymentSource();
        if (source == null) return null;
        return new CountPaymentExchange<>(model, receipt, budget, source.parentCount(), rank -> {
            // A count turn may revise or retire the population. Only copy
            // points from the current full coordinates while workers are idle.
            var current = paymentSource();
            return current == null || rank >= current.parentCount() ? null : current.parentPoint(rank);
        });
    }

    private CountPackingPopulation paymentSource() {
        if (complete || stopped.get() || released.get() || running != null ||
                pending.size() + deferred.size() != 1) return null;
        var branch = pending.isEmpty() ? deferred.peekFirst() : pending.peekFirst();
        if (branch.state != IntegerCountBranch.State.OPEN || branch.proofTask ||
                branch.auxiliaryMode != 0 || branch.viewSearch == null) return null;
        return branch.viewSearch.paymentSource();
    }
}
