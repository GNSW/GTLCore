// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.BooleanSupplier;

/** One owned, resumable subtree. No mutable solver state is shared between workers. */
final class IntegerCountBranch<K> implements AutoCloseable {

    enum State {
        OPEN,
        SPLIT,
        DEAD,
        UNRESOLVED,
        FOUND,
        PRUNED
    }

    final RecipeCountModel<K> model;
    final CountExecution<K> execution;
    final K target;
    final long amount, started;
    final Map<K, Long> stock, seeds;
    final Set<K> external;
    final boolean preserve, force;
    boolean preprocessingOnly;
    private boolean sampled, sampling;
    // Park only an exact fractional result. The numerical matrix has
    // already been released or transferred into an optional hint.
    private ExactLinearProgram deferred;
    private CountSparseRelaxation.Snapshot inheritedHint, sharedHint;
    final PlanningBudget budget;
    final List<ExactLinearProgram.Constraint> current;
    final List<List<ExactLinearProgram.Constraint>> children = new ArrayList<>();
    final Set<ExactLinearProgram.Constraint> learnedMaterials = new LinkedHashSet<>();
    final Set<ExactLinearProgram.Constraint> usedMaterials = new LinkedHashSet<>();
    final List<CountGuard> supportConflicts = new ArrayList<>();
    /** Newly proved original-coordinate clauses awaiting coordinator publication. */
    final Set<CountConflict> learnedChoices = new LinkedHashSet<>();
    private long executionConflictMemory;
    private List<CountConflict> knownChoices = List.of();
    private List<ExactLinearProgram.Constraint> knownMaterials = List.of();
    List<ExactLinearProgram.Constraint> linearConstraints;
    CountBounds propagating;
    CountBounds.Seed inheritedBounds, sharedBounds;
    CountReduction reduction;
    private CountRatioForest.Proposal ratioProposal;
    private int ratioRow;
    private int[] ratioCoordinates;
    boolean compiled, reducedLinear;
    CountPartition partition;
    CountComponents components;
    CountSeparator separator;
    CountNetwork network;
    BigInteger[] separatorPartial;
    boolean separatorCandidate;
    boolean structuralCandidate;
    CountGroups groups;
    CountConditioning conditioning;
    CountRecovery<K> recovery;
    CountScale scaling;
    CountScale parkedScaling;
    boolean scalingResuming, preferScaleResume = true;
    boolean splitWitness;
    CountDiophantine diophantine;
    boolean equationScout;
    CountStructureSearch structural;
    CountStructureSearch parkedStructural;
    boolean structureScouted, structureEarly, structureResuming, preferStructureResume;
    CountCongruence congruence;
    CountPacking packing;
    private long packingViewWork, packingServiceCredit;
    CountJump jumping;
    CountProbing probing;
    boolean probed, jumpCandidate, jumpLate;
    CountCoverCuts covering;
    CountCliques cliques;
    CountRoundingCuts rounding;
    boolean roundingTried;
    CountZeroHalfCuts zeroHalf;
    CountRowBalance rowBalance;
    private BitSet tightRows, mirrored;
    boolean rowBalanceAttempted;
    ExactRational[] coverPoint, coverFallback;
    final List<ExactLinearProgram.Constraint> relaxationCuts = new ArrayList<>();
    int coverRounds;
    CountQuickSolve sourceFace;
    int sourceFaceAttempt;
    boolean compileRecovery = true;
    CountMeetInMiddle matching;
    boolean matchingScout, matchingScouted;
    CountRepairPortfolio repair;
    ExactRational[] repairPoint;
    ExactRational[] uncutRepairPoint;
    int repairAttempts;
    CountBoolean binary;
    boolean earlyBinary, triedBinary;
    CountDomainSearch cdcl;
    CountModelViews modelViews;
    CountViewSearch viewSearch;
    CountLpSearch lpSearch;
    boolean lpTried, lpActive, lpResuming, preferLpResume = true;
    boolean lpScoutsSampled, lpAfterScouts;
    // A candidate temporarily lends the continuation to the physical scheduler.
    // Rejection returns to exactly the same caller as a view yielding no point.
    enum AfterView {
        NONE, PREPARE, REDUCE, CONGRUENCE, DIAGRAM, YIELD, PORTFOLIO, GROUPS,
        BOOLEAN, RESUME_LP, PACKING, MATCH, LINEAR
    }
    AfterView viewStage = AfterView.NONE, viewCandidateStage = AfterView.NONE;
    CountLcg auxiliaryLcg;
    int auxiliaryMode;
    long auxiliaryWork;
    long auxiliaryUntil = 262144;
    boolean auxiliaryCompared, auxiliaryLive;
    boolean proofTask, proofContradiction, assumptionsClosed;
    boolean deferredVisit;
    CountDecisionDiagram diagram;
    CountObbt obbt;
    boolean gomoryTried;
    Boolean feedbackRegion;
    boolean obbtTried;
    ExactRational[] obbtPoint;
    boolean triedCdcl, domainCandidate;
    CountNeighborhood neighborhood;
    CountNeighborhood failureNeighborhood;
    boolean failureNeighborhoodTried, failureCandidate;
    BigInteger[] incumbentCounts;
    boolean incumbentTried;
    ExactRational[] neighborhoodPoint;
    boolean neighborhoodCandidate;
    CountBranchProbe branchProbe;
    CountBranchHistory branchHistory;
    ExactRational[] branchProbePoint;
    private int probeSplit = -1;
    ExactLinearProgram linear;
    ExactLinearProgram.Basis inheritedBasis, sharedBasis;
    boolean inheritedBasisOriginal, sharedBasisOriginal;
    CountReduction.Coordinates inheritedCoordinates;
    CountSchedule<K> scheduling;
    private CountSchedule<K> witnessSchedule;
    private CountScheduleContinuations<K> scheduleContinuations;
    private boolean sharedSchedules;
    private PlanPreference<K> feedbackIncumbent;
    private CountPortfolioPolicy.Mode portfolioMode = CountPortfolioPolicy.Mode.FIRST_WITNESS;
    long commonCompilationWork;
    CountSupportSearch<K> supportSearch;
    CountProgram<K> program;
    AllocationSearch.Candidate<K> assembling;
    PlanVerification<K> verifying;
    BigInteger[] counts, lower, upper;
    GraphPlan<K> plan;
    PlanPreference<K> preference, lowerCost;
    BigInteger witnessExecutions;
    State state = State.OPEN;
    PlanningBudget.Exhausted limit;
    boolean initialized, partitioned, rescue, retried, choicePruned, needsRepair;
    boolean executionRefined;
    private boolean candidateOnly;
    boolean autonomousSchedule;
    boolean repairAssist;
    // Workers publish completed facts only. The coordinator still owns the
    // queues, conflict exchange, incumbent pricing and workspace transfers.
    IntegerCountSearch<K> publisher;
    boolean ownsPartition;
    private BigInteger[] partitionCursor, rejectedCounts;
    boolean cursorClosed;

    // A partitioned parent may still owe the feasibility check of the
    // exact vector omitted by its children. Only redundant work can be
    // abandoned without leaving a hole in the partition.
    boolean owesCoverage() {
        return auxiliaryMode == 0 && !proofTask && !splitWitness && !candidateOnly &&
                !autonomousSchedule && !repairAssist && !cursorClosed;
    }
    private CountViewSearch.CandidateOrigin candidateOrigin;
    private long candidateStarted, runStarted, observedWork;
    private boolean measuringRun;
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget.Charges scheduleCharges = new PlanningBudget.Charges();
    private long unmergedTicks, faceTicks, repairTicks;
    long memory, workspace, work, schedulingWork;

    /** Only the owner of a completed wave can consume this outbox. */
    long drainWorkTicks() {
        long ticks = unmergedTicks;
        unmergedTicks = work = 0;
        return ticks;
    }
    int globalRows, checkedChoices;
    final Set<CountConflict> usedChoices = new LinkedHashSet<>();

    IntegerCountBranch(RecipeCountModel<K> model, CountExecution<K> execution, K target, long amount, Map<K, Long> stock,
                       Map<K, Long> seeds, Set<K> external, boolean preserve, boolean force,
                       PlanningBudget budget, long started, List<ExactLinearProgram.Constraint> current) {
        this.model = model;
        this.execution = execution;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.seeds = seeds;
        this.external = external;
        this.preserve = preserve;
        this.force = force;
        preprocessingOnly = model.recipes.size() > 64 || model.keys.size() > 96;
        this.budget = budget;
        scheduleContinuations = new CountScheduleContinuations<>(model, budget);
        this.started = started;
        this.current = List.copyOf(current);
        long bytes = 512L + current.stream().mapToLong(row -> 192L + 48L * row.terms().size()).sum();
        if (budget.tryReserve(bytes)) memory = bytes;
        else state = State.UNRESOLVED;
    }

    void run(long quantum, List<ExactLinearProgram.Constraint> materials, List<CountGuard> support, List<CountConflict> choices,
             PlanPreference<K> incumbent, BooleanSupplier stopped) {
        run(quantum, materials, support, choices, incumbent, incumbent == null ? CountPortfolioPolicy.Mode.FIRST_WITNESS : CountPortfolioPolicy.Mode.IMPROVEMENT, stopped);
    }

    void proveRoot(long allowance) {
        if (initialized || !current.isEmpty() || allowance <= 0) throw new IllegalArgumentException("Invalid root proof task");
        proofTask = true;
        auxiliaryMode = 3;
        auxiliaryUntil = allowance;
        partitioned = true;
    }

    void run(long quantum, List<ExactLinearProgram.Constraint> materials, List<CountGuard> support, List<CountConflict> choices,
             PlanPreference<K> incumbent, CountPortfolioPolicy.Mode goal, BooleanSupplier stopped) {
        Objects.requireNonNull(goal);
        if (goal == CountPortfolioPolicy.Mode.IMPROVEMENT && incumbent == null)
            throw new IllegalArgumentException("Plan improvement requires an executable incumbent");
        long before = budget.threadTicks();
        long turn = budget.serviceTicks();
        runStarted = before;
        measuringRun = true;
        try {
            if (state != State.OPEN || stopped.getAsBoolean()) return;
            if (proofTask && incumbent != null) {
                // The original-domain feasibility question is already settled.
                // Preserve witnesses completed by other members of the wave.
                state = State.PRUNED;
                return;
            }
            feedbackIncumbent = incumbent;
            // Learned clauses describe pruning progress, not a change in what
            // this task is seeking. Only the caller's explicit goal may select
            // proof-only feedback; ordinary orders still seek their first plan.
            portfolioMode = goal;
            if (viewSearch != null) viewSearch.mode(portfolioMode);
            scheduleContinuations.trim();
            if (!knownChoices.equals(choices)) checkedChoices = 0;
            knownChoices = choices;
            knownMaterials = materials;
            if (!initialized && rejectsChoices()) {
                choicePruned = true;
                closeContradiction();
                return;
            }
            if (workspace == 0) {
                if (!budget.tryReserve(2L << 20)) {
                    state = State.UNRESOLVED;
                    return;
                }
                workspace = 2L << 20;
            }
            if (!initialized) {
                initialized = true;
                supportConflicts.addAll(support);
                linearConstraints = new ArrayList<>(model.constraints);
                for (int i = 0; i < model.recipes.size(); i++) {
                    var recipe = model.recipes.get(i);
                    budget.check();
                    // A deterministic identity firing leaves the marking
                    // unchanged. Delete it from any witness without changing
                    // the enabledness of the surrounding program. Canonicalize
                    // its count to zero so no-good partitioning cannot spend
                    // branches adding arbitrarily many useless firings.
                    if (recipe.configurationInputs().isEmpty() && recipe.reusableInputs().isEmpty() &&
                            recipe.inputs().equals(recipe.outputs()))
                        linearConstraints.add(bound(i, BigInteger.ZERO, false));
                }
                linearConstraints.addAll(materials);
                globalRows = linearConstraints.size();
                linearConstraints.addAll(current);
                propagating = new CountBounds(model.recipes.size(), linearConstraints, budget, globalRows, inheritedBounds);
                if (propagating.blocked()) {
                    acceptConflict();
                    return;
                }
                if (auxiliaryMode == 0 && current.isEmpty() && !proofTask)
                    propagating.enableCandidates();
                if (inheritedBounds != null) {
                    inheritedBounds.close();
                    inheritedBounds = null;
                }
            }
            if (propagating != null) propagating.learn(choices);
            do {
                // Queued work checked the owner before setup. Poll again
                // after charged setup and each visit, never twice at entry.
                if (budget.serviceTicks() != turn && stopped.getAsBoolean()) return;
                if (auxiliaryMode != 0 && auxiliaryWork + charges.pending(budget, before) >= auxiliaryUntil) {
                    state = State.UNRESOLVED;
                    return;
                }
                budget.dispatch();
                if (incumbent != null && lowerCost != null && lowerCost.cannotImprove(incumbent)) {
                    state = State.PRUNED;
                    return;
                }
                long scheduleBefore = budget.threadTicks();
                boolean inSchedule = scheduling != null;
                if (budget.metricsEnabled()) {
                    String strategy = activeStrategy();
                    long start = System.nanoTime();
                    try {
                        advance(before, turn, quantum, stopped);
                    } finally {
                        budget.strategyTicks(strategy, budget.threadTicks() - scheduleBefore, System.nanoTime() - start);
                    }
                } else advance(before, turn, quantum, stopped);
                if (inSchedule) schedulingWork += scheduleCharges.add(budget, scheduleBefore);
                // The speculation threshold pays for alternative order search.
                // Never move a productive first scan into the optional continuation
                // cache: memory pressure can immediately discard its only copy.
                // The normal slice and the request's hard limits still apply.
                if (scheduling != null && schedulingWork >= 8192 && !scheduling.deliveringOrder()) {
                    if (speculativeCandidate() && (ratioCoordinates == null || ratioCoordinates.length != 0)) {
                        rejectSpeculativeCandidate(true);
                        return;
                    }
                    if (!partitioned) {
                        partitionCounts();
                        return;
                    }
                }
            } while (state == State.OPEN && budget.serviceSince(turn) < quantum);
        } catch (ExactRational.PrecisionLimit precision) {
            if (state == State.OPEN) state = State.UNRESOLVED;
        } catch (PlanningBudget.Exhausted exhausted) {
            limit = exhausted;
            if (state == State.OPEN) state = State.UNRESOLVED;
        } finally {
            long ticks = budget.threadTicks() - before;
            unmergedTicks += ticks;
            long spent = charges.addTicks(ticks);
            work += spent;
            observedWork += spent;
            measuringRun = false;
            if (auxiliaryMode != 0) auxiliaryWork += spent;
        }
    }

    // Record the proof before the coordinator can run out of work. Only
    // unconditional contradictions cover the entire original count domain.
    // Closing a split's remaining cursor by itself does not establish this.
    private void closeContradiction() {
        closeContradiction(current.isEmpty());
    }

    private void closeContradiction(boolean independent) {
        assumptionsClosed = true;
        proofContradiction = independent;
        state = State.DEAD;
        if (publisher != null && !candidateOnly) publisher.publishContradiction(this);
    }

    // Even a child can establish an assumption-free proof for this
    // RecipeCountModel. This never by itself exports a portable count cut:
    // e.g. an unreachable execution can still balance all material rows.
    private void closeModel() {
        closeContradiction(true);
    }

    private void learnContradiction() {
        closeContradiction();
        learnedChoices.add(new CountConflict(current));
    }

    private void advance(long runStart, long turn, long quantum, BooleanSupplier stopped) {
        if (upper != null) while (checkedChoices < knownChoices.size()) {
            var conflict = knownChoices.get(checkedChoices++);
            if (conflict.impliedBy(lower, upper, budget)) {
                usedChoices.add(conflict);
                choicePruned = true;
                closeContradiction();
                return;
            }
        }
        if (verifying != null) {
            if (verifying.step()) acceptWitness();
            return;
        }
        if (assembling != null) {
            if (!assembling.step()) return;
            plan = assembling.plan;
            if (plan == null) {
                if (retryScheduleOrder()) return;
                candidateFeedback(CountViewSearch.CandidateOutcome.REJECTED);
                unresolved();
                return;
            }
            verifying = assembling.pendingReplay();
            if (verifying == null) acceptWitness();
            return;
        }
        if (program != null) {
            if (!program.step()) return;
            if (!program.available()) {
                state = State.UNRESOLVED;
                return;
            }
            beginAssembly(program.program());
            program.close();
            program = null;
            return;
        }
        if (scheduling != null) {
            try {
                if (!scheduling.step()) return;
            } finally {
                // The physical scheduler can disprove a whole branch only if
                // its exact multiset is forced. Drain even on a diagnostic or
                // cleanup failure after the terminal transition.
                if (scheduling.result() == CountSchedule.Result.DEAD && !candidateOnly &&
                        (lower != null && Arrays.equals(lower, counts) && Arrays.equals(upper, counts) ||
                                compiled && reduction.fixes(counts)))
                    closeContradiction();
            }
            CountSchedule.Result status = scheduling.result();
            if (assumptionsClosed) {
                candidateFeedback(CountViewSearch.CandidateOutcome.SCHEDULE_DEAD);
                scheduling.close();
                scheduling = null;
                return;
            }
            if (status == CountSchedule.Result.DEAD && owesCoverage() && !speculativeCandidate()) {
                rejectedCounts = counts;
                closeRejectedCursor();
            }
            candidateFeedback(switch (status) {
                case WITNESS -> CountViewSearch.CandidateOutcome.SCHEDULE_WITNESS;
                case DEAD -> CountViewSearch.CandidateOutcome.SCHEDULE_DEAD;
                case UNKNOWN -> CountViewSearch.CandidateOutcome.SCHEDULE_UNKNOWN;
            });
            if (autonomousSchedule && status != CountSchedule.Result.WITNESS) {
                // This is a positive-only continuation, not a subtree of the
                // count domain. It cannot close that domain or publish a cut.
                state = State.UNRESOLVED;
                return;
            }
            if (cursorClosed && publisher != null && publisher.partitionComplete()) {
                scheduling.close();
                scheduling = null;
                state = State.DEAD;
                return;
            }
            if (status == CountSchedule.Result.DEAD) learnUnexecutableCounts();
            if (speculativeCandidate() && status != CountSchedule.Result.WITNESS) {
                // Failure to schedule a local-search candidate must leave the
                // original count domain and all the other strategies available.
                rejectSpeculativeCandidate();
                return;
            }
            if (status == CountSchedule.Result.WITNESS) {
                witnessSchedule = scheduling;
                beginAssembly(scheduling.witness());
            } else scheduling.close();
            scheduling = null;
            if (status == CountSchedule.Result.DEAD) {
                execution.refine(model);
                needsRepair = true;
                supportSearch = new CountSupportSearch<>(model, counts, budget);
            } else if (status == CountSchedule.Result.UNKNOWN) unresolved();
            return;
        }
        if (failureNeighborhood != null && !failureCandidate) {
            if (!failureNeighborhood.step()) return;
            counts = failureNeighborhood.counts();
            if (counts != null) {
                failureCandidate = true;
                beginScheduling();
            } else {
                failureNeighborhood.close();
                failureNeighborhood = null;
                resumeSpeculativeCandidate();
            }
            return;
        }
        if (supportSearch != null) {
            if (!supportSearch.step()) return;
            var status = supportSearch.result();
            if (status == CountSupportSearch.Result.WITNESS) {
                // This witness may use different counts than the dead candidate.
                // It is checked against the immutable order, not accepted as a
                // solution of this branch's incidental count assumptions.
                counts = supportSearch.counts();
                lowerCost = null;
                beginAssembly(supportSearch.witness());
            } else if (status == CountSupportSearch.Result.CLOSED) {
                var cut = supportSearch.cut();
                if (cut.terms().isEmpty() && cut.upper().signum() < 0) {
                    // The original recipe arcs have no exit from a checked set
                    // containing the initial stock and excluding every goal.
                    // This closes execution, not the algebraic balance model.
                    closeModel();
                } else {
                    learnedMaterials.add(cut);
                    // All remaining solutions use an outside source.
                    if (cursorClosed) state = State.DEAD;
                    else {
                        enqueue(current, cut);
                        partitioned = true;
                        state = State.SPLIT;
                    }
                }
            } else {
                partitionCounts();
                closeRejectedCursor();
                state = preprocessingOnly ? State.UNRESOLVED : State.DEAD;
            }
            supportSearch.close();
            supportSearch = null;
            return;
        }
        if (rescue) {
            program = new CountProgram<>(model.recipes, counts, budget);
            return;
        }
        if (lpActive) {
            if (!lpSearch.step()) return;
            long completedLpWork = lpSearch.sliceWork();
            // A completed candidate must be lifted before optional sharing.
            if (lpSearch.retained()) lpSearch.publishCuts(modelViews, reduction);
            // Leave the initial sample bounded so cheap candidate strategies
            // can run. Later, productive cuts earn a bounded continuation
            // before branch fan-out disperses the remaining budget.
            if ((lpResuming || lpScoutsSampled) && lpSearch.continueOnCuts()) {
                // Keep the admitted candidate frontier alongside productive
                // LP learning. Both retain their existing nonrenewable limits;
                // a new cut alone must not postpone all packing work until
                // the LP has consumed its entire preferential allowance. Offer
                // one bounded policy batch, accounting for the LP work just
                // completed. Read it before continueOnCuts() resumes the LP.
                long candidateQuantum = packingQuantum(completedLpWork);
                if (candidateQuantum > 0) {
                    lpActive = false;
                    viewSearch.resume(candidateQuantum);
                    viewStage = AfterView.RESUME_LP;
                }
                return;
            }
            lpActive = false;
            counts = lpSearch.counts();
            boolean impossible = lpSearch.infeasible();
            if (!lpSearch.retained()) {
                lpSearch.close();
                lpSearch = null;
            }
            // The initial LP turn precedes registration of reduced views.
            // Return through the portfolio entrance before ordinary strategies;
            // a retained LP search must not hide those equivalent coordinates.
            AfterView continuation = lpAfterScouts ? AfterView.BOOLEAN :
                    lpResuming ? AfterView.YIELD : AfterView.PORTFOLIO;
            lpAfterScouts = false;
            if (counts != null) {
                viewCandidateStage = continuation;
                beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else afterViewSearch(continuation);
            return;
        }
        if (viewStage != AfterView.NONE) {
            long before = viewSearch.packingService();
            boolean done;
            try { done = viewSearch.step(); }
            finally {
                if (viewStage == AfterView.PACKING)
                    packingServiceCredit += Math.min(viewSearch.packingService() - before, Long.MAX_VALUE - packingServiceCredit);
            }
            if (!done) return;
            AfterView continuation = viewStage;
            viewStage = AfterView.NONE;
            counts = viewSearch.counts();
            if (counts != null) {
                candidateOrigin = viewSearch.candidateOrigin();
                candidateStarted = measuredWork();
                viewCandidateStage = continuation;
                beginScheduling();
            } else if (viewSearch.infeasible()) {
                learnContradiction();
            } else {
                long completion = viewSearch.roundingCompletionQuantum();
                if (completion == 0 && continuation == AfterView.CONGRUENCE) completion = viewSearch.allocationCompletionQuantum();
                if (completion == 0) completion = viewSearch.messageCompletionQuantum();
                if (completion > 0) {
                    // Finish the owned candidate completion window, then
                    // return to the same parked continuation. All work still
                    // spends its captured local and shared request ceilings.
                    viewSearch.resume(completion);
                    viewStage = continuation;
                } else afterViewSearch(continuation);
            }
            return;
        }
        if (congruence != null) {
            if (!congruence.step()) return;
            boolean impossible = congruence.infeasible();
            congruence.close();
            congruence = null;
            if (impossible) {
                learnContradiction();
            } else diophantine = new CountDiophantine(reduction.rows(), reduction.lower(), reduction.upper(), budget).retained();
            return;
        }
        if (diophantine != null) {
            if (!diophantine.step()) return;
            counts = reduction.expand(diophantine.counts());
            if (viewSearch == null || !viewSearch.retain(reduction, diophantine)) diophantine.close();
            diophantine = null;
            if (equationScout) {
                equationScout = false;
                if (counts == null) beginMatchingScout();
                else {
                    viewCandidateStage = AfterView.MATCH;
                    beginScheduling();
                }
                return;
            }
            if (counts != null) beginScheduling();
            else if (current.isEmpty() && !structureScouted) structural = new CountStructureSearch(reduction.rows(), reduction.lower(), reduction.upper(), budget, 4_500_000);
            else if (current.isEmpty()) afterStructure();
            else dispatchCompiledStrategies();
            return;
        }
        if (structural != null) {
            if (!structural.step()) return;
            counts = reduction.expand(structural.counts());
            boolean impossible = structural.infeasible();
            if (structural.paused()) {
                parkedStructural = structural;
                preferStructureResume = !structureResuming;
                budget.note("count_structure", "frontier_retained; same_rows_and_domains");
            } else structural.close();
            structural = null;
            if (counts != null) {
                structuralCandidate = true;
                beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else if (structureEarly) {
                // Retaining the early structural frontier must not skip the
                // remaining root strategies. Resume it only after those have
                // had their first turn, including the reduced-coordinate view.
                structureEarly = false;
                structureResuming = false;
                beginCompiledPortfolio();
            } else if (structureResuming) state = State.UNRESOLVED;
            else afterStructure();
            return;
        }
        if (sourceFace != null) {
            long before = budget.threadTicks();
            boolean complete;
            try {
                complete = PlanningBudget.units(faceTicks) >= 262_144 || sourceFace.step();
            } finally {
                faceTicks += budget.threadTicks() - before;
            }
            if (!complete) return;
            counts = reduction.expand(sourceFace.counts());
            sourceFace.close();
            sourceFace = null;
            // A trial face cannot export its negative conclusions or conflicts.
            if (counts != null) beginScheduling();
            else {
                if (sourceFaceAttempt++ == 1) {
                    faceTicks = 0;
                    sourceFace = CountQuickSolve.sourceFace(reduction.rows(), reduction.lower(), reduction.upper(), budget, true);
                }
                if (sourceFace == null) packing = new CountPacking(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            }
            return;
        }
        if (packing != null) {
            long before = packing.work();
            boolean done;
            try { done = packing.step(); }
            finally { packingViewWork += packing.work() - before; }
            if (!done) {
                // Service an already admitted initial frontier alongside the
                // ordinary packing search. Credit only this tool's measured
                // work; neither the portfolio nor either local cap is reset.
                if (packingViewWork >= CountPortfolioPolicy.MAX_QUANTUM) {
                    long quantumForViews = viewSearch == null ? 0 : viewSearch.packingScoutQuantum(packingViewWork);
                    packingViewWork = 0;
                    if (quantumForViews > 0) {
                        viewSearch.resume(quantumForViews);
                        viewStage = AfterView.PACKING;
                    }
                }
                return;
            }
            packingViewWork = 0;
            counts = reduction.expand(packing.counts());
            packing.close();
            packing = null;
            if (counts != null) beginScheduling();
            else jumping = new CountJump(reduction.rows(), reduction.lower(), reduction.upper(), budget, 32_768);
            return;
        }
        if (covering != null) {
            if (!covering.step()) return;
            var cuts = covering.cuts();
            covering.close();
            covering = null;
            if (cuts.isEmpty() && !roundingTried) {
                ExactRational[] local = reducedLinear ? Arrays.stream(reduction.representatives()).mapToObj(i -> coverPoint[i]).toArray(ExactRational[]::new) : coverPoint;
                cliques = new CountCliques(relaxationRows(), reducedLinear ? reduction.lower() : lower,
                        reducedLinear ? reduction.upper() : upper, local, budget);
            } else acceptCuts(cuts);
            return;
        }
        if (cliques != null) {
            if (!cliques.step()) return;
            var cuts = cliques.cuts();
            cliques.close();
            cliques = null;
            if (cuts.isEmpty() && !roundingTried) {
                roundingTried = true;
                ExactRational[] local = reducedLinear ? Arrays.stream(reduction.representatives()).mapToObj(i -> coverPoint[i]).toArray(ExactRational[]::new) : coverPoint;
                rounding = new CountRoundingCuts(relaxationRows(), reducedLinear ? reduction.lower() : lower, local, budget);
            } else acceptCuts(cuts);
            return;
        }
        if (rounding != null) {
            if (!rounding.step()) return;
            var cuts = rounding.cuts();
            rounding.close();
            rounding = null;
            acceptCuts(cuts);
            return;
        }
        if (rowBalance != null) {
            if (!rowBalance.step()) return;
            try (var found = rowBalance) {
                rowBalance = null;
                if (found.prices() != null && found.right().signum() < 0 && acceptBalancedRows(found.prices())) return;
                if (found.prices() != null && found.right().signum() == 0) {
                    // Row indices refer to the immutable prefix of the original
                    // view. No equality is imposed on the covering search.
                    var prices = found.prices();
                    var direction = found.reflected();
                    long bytes = 64L + (prices.length + 7L) / 8;
                    if (direction != null) bytes += 64L + (model.recipes.size() + 7L) / 8;
                    if (budget.tryReserve(bytes)) {
                        workspace += bytes;
                        budget.wordOperations(0,prices.length);
                        mirrored = direction;
                        tightRows = new BitSet(prices.length);
                        for (int i = 0; i < prices.length; i++) if (prices[i].signum() > 0) tightRows.set(i);
                    }
                }
            }
            afterBounds();
            return;
        }
        if (zeroHalf != null) {
            if (!zeroHalf.step()) return;
            var cuts = zeroHalf.cuts();
            zeroHalf.close();
            zeroHalf = null;
            long bytes = cuts.stream().mapToLong(row -> 192L + 128L * row.terms().size()).sum();
            if (!cuts.isEmpty() && budget.tryReserve(bytes)) {
                workspace += bytes;
                linearConstraints.addAll(cuts);
                learnedMaterials.addAll(cuts);
            }
            beginReduction();
            return;
        }
        if (neighborhood != null) {
            if (!neighborhood.step()) return;
            counts = reduction.expand(neighborhood.counts());
            neighborhood.close();
            neighborhood = null;
            if (counts != null) {
                neighborhoodCandidate = true;
                beginScheduling();
            } else resumeSpeculativeCandidate();
            return;
        }
        if (branchProbe != null) {
            if (!branchProbe.step()) return;
            boolean impossible = branchProbe.infeasible();
            int chosen = reduction.representatives()[branchProbe.chosen()];
            counts = reduction.expand(branchProbe.counts());
            branchProbe.close();
            branchProbe = null;
            if (impossible) learnContradiction();
            else if (counts != null) {
                // Keep the exhaustive split available until physical replay.
                probeSplit = chosen;
                beginScheduling();
            } else {
                splitPoint(branchProbePoint, chosen);
                branchProbePoint = null;
            }
            return;
        }
        if (jumping != null) {
            if (!jumping.step()) return;
            counts = reduction.expand(jumping.counts());
            jumping.close();
            jumping = null;
            if (counts != null) {
                jumpCandidate = true;
                beginScheduling();
            } else afterJump();
            return;
        }
        if (probing != null) {
            if (!probing.step()) return;
            var cuts = probing.cuts();
            boolean impossible = probing.infeasible();
            if (!impossible) importReducedConflicts(probing.learnedConflicts());
            probing.close();
            probing = null;
            if (impossible) {
                learnContradiction();
            } else if (!cuts.isEmpty() && budget.tryReserve(256L * cuts.size())) {
                workspace += 256L * cuts.size();
                var mapping = CountMapping.representatives(reduction.representatives());
                for (var cut : cuts) {
                    var row = mapping.row(cut, budget);
                    linearConstraints.add(row);
                    var term = row.terms().entrySet().iterator().next();
                    int id = term.getKey();
                    if (term.getValue().signum() < 0) lower[id] = lower[id].max(row.upper().negate());
                    else upper[id] = upper[id] == null ? row.upper() : upper[id].min(row.upper());
                }
                // The tightened model gets its own reduction, view portfolio and
                // sample. probed prevents an immediate repeat of the early LP visit.
                closeViews();
                sampled = false;
                if (parkedStructural != null) parkedStructural.close();
                parkedStructural = null;
                structureScouted = structureEarly = structureResuming = false;
                reduction.close();
                beginReduction();
                compiled = false;
                triedBinary = false;
                triedCdcl = false;
            } else dispatchCompiledStrategies();
            return;
        }
        if (recovery != null) {
            if (!recovery.step()) return;
            var body = recovery.witness();
            recovery.close();
            recovery = null;
            if (body != null) {
                Map<String, BigInteger> used = PlanCountComputation.of(body);
                counts = model.recipes.stream().map(r -> used.getOrDefault(r.id(), BigInteger.ZERO)).toArray(BigInteger[]::new);
                beginAssembly(body);
            } else beginGroups();
            return;
        }
        if (scaling != null) {
            if (!scaling.step()) return;
            counts = reduction.expand(scaling.counts());
            if (scaling.paused()) parkedScaling = scaling;
            else scaling.close();
            scaling = null;
            AfterView continuation = scalingResuming ? AfterView.YIELD : AfterView.GROUPS;
            if (counts != null) {
                viewCandidateStage = continuation;
                beginScheduling();
            } else afterViewSearch(continuation);
            return;
        }
        if (groups != null) {
            if (!groups.step()) return;
            counts = reduction.expand(groups.counts());
            boolean impossible = groups.infeasible();
            if (counts == null && !impossible) importReducedConflicts(groups.learnedConflicts());
            groups.close();
            groups = null;
            if (counts != null) {
                if (!preprocessingOnly && refineSupport()) state = State.SPLIT;
                else beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else components = new CountComponents(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            return;
        }
        if (components != null) {
            if (!components.step()) return;
            counts = reduction.expand(components.counts());
            boolean impossible = components.infeasible();
            if (counts == null && !impossible) importReducedConflicts(components.learnedConflicts());
            BigInteger[] partial = components.partial();
            components.close();
            components = null;
            if (counts != null) {
                if (!preprocessingOnly && refineSupport()) state = State.SPLIT;
                else beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else {
                separatorPartial = partial;
                separator = new CountSeparator(reduction.rows(), reduction.lower(), reduction.upper(), budget).retained();
            }
            return;
        }
        if (separator != null) {
            if (!separator.step()) return;
            counts = reduction.expand(separator.counts());
            boolean impossible = separator.infeasible();
            if (viewSearch == null || !viewSearch.retain(reduction, separator)) separator.close();
            separator = null;
            if (counts != null) {
                separatorCandidate = true;
                beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else network = new CountNetwork(reduction.rows(), reduction.lower(), reduction.upper(), budget)
                    .minimize(Arrays.stream(reduction.objective(model.objective(true))).map(BigInteger::negate).toArray(BigInteger[]::new));
            return;
        }
        if (network != null) {
            if (!network.step()) return;
            counts = reduction.expand(network.counts());
            boolean impossible = network.infeasible();
            network.close();
            network = null;
            if (counts != null) {
                separatorCandidate = true;
                beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else {
                conditioning = new CountConditioning(reduction.rows(), reduction.lower(), reduction.upper(), separatorPartial, budget);
                separatorPartial = null;
            }
            return;
        }
        if (conditioning != null) {
            if (!conditioning.step()) return;
            counts = reduction.expand(conditioning.counts());
            boolean impossible = conditioning.infeasible();
            conditioning.close();
            conditioning = null;
            if (impossible) learnContradiction();
            else if (counts != null) {
                if (!preprocessingOnly && refineSupport()) state = State.SPLIT;
                else beginScheduling();
            } else partition = new CountPartition(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            return;
        }
        if (partition != null) {
            if (!partition.step()) return;
            counts = reduction.expand(partition.counts());
            partition.close();
            partition = null;
            if (counts != null) {
                if (!preprocessingOnly && refineSupport()) state = State.SPLIT;
                else beginScheduling();
            } else if (weightedChoices()) matching = new CountMeetInMiddle(reduction.rows(), reduction.lower(), reduction.upper(), budget).retained();
            else beginBoolean();
            return;
        }
        if (matching != null) {
            if (!matching.step()) return;
            counts = reduction.expand(matching.counts());
            boolean impossible = matching.infeasible();
            if (viewSearch == null || !viewSearch.retain(reduction, matching)) matching.close();
            matching = null;
            boolean scout = matchingScout;
            matchingScout = false;
            if (counts != null) {
                if (scout) {
                    viewCandidateStage = AfterView.PORTFOLIO;
                    beginScheduling();
                } else if (!preprocessingOnly && refineSupport()) state = State.SPLIT;
                else beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else if (scout) beginCompiledPortfolio();
            else beginBoolean();
            return;
        }
        if (binary != null) {
            if (!binary.step()) return;
            counts = reduction.expand(binary.counts());
            boolean impossible = binary.infeasible();
            if (counts == null && !impossible) importReducedConflicts(binary.learnedConflicts());
            if (viewSearch == null || !viewSearch.retain(reduction, binary)) binary.close();
            binary = null;
            if (counts != null) {
                if (!preprocessingOnly && refineSupport()) state = State.SPLIT;
                else beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else if (current.isEmpty() && !triedCdcl) {
                triedCdcl = true;
                if (viewSearch != null && viewSearch.retained()) {
                    viewSearch.resume(1_048_576);
                    viewStage = AfterView.DIAGRAM;
                } else cdcl = new CountDomainSearch(reduction.rows(), reduction.lower(), reduction.upper(), budget, 1_048_576).retained();
            } else afterBoolean();
            return;
        }
        if (auxiliaryLcg != null) {
            // Keep the current worker slice inside the same owned LCG. Its
            // atomic steps retain their work/cancellation checks; only repeated
            // outer dispatch, incumbent checks and timing samples are avoided.
            // Yield at the original worker quantum and auxiliary allowance.
            long allowance = auxiliaryMode == 0 ? quantum : Math.min(quantum, auxiliaryUntil - auxiliaryWork);
            while (!auxiliaryLcg.step()) {
                if (stopped.getAsBoolean() || budget.workSince(runStart) >= allowance) return;
            }
            counts = reduction.expand(auxiliaryLcg.counts());
            boolean impossible = auxiliaryLcg.infeasible();
            if (counts == null && !impossible && auxiliaryLcg.paused()) {
                auxiliaryLive = true;
                state = State.UNRESOLVED;
                return;
            }
            if (counts == null && !impossible) importReducedConflicts(auxiliaryLcg.learnedConflicts());
            auxiliaryLcg.close();
            auxiliaryLcg = null;
            auxiliaryLive = false;
            if (counts != null) {
                domainCandidate = true;
                beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else state = State.UNRESOLVED;
            return;
        }
        if (cdcl != null) {
            if (!cdcl.step()) return;
            if (auxiliaryMode == 1 && cdcl.paused()) {
                state = State.UNRESOLVED;
                return;
            }
            counts = reduction.expand(cdcl.counts());
            boolean impossible = cdcl.infeasible();
            if (counts == null && !impossible) importReducedConflicts(cdcl.learnedConflicts());
            if (viewSearch == null || !viewSearch.retain(reduction, cdcl)) cdcl.close();
            cdcl = null;
            if (counts != null) {
                domainCandidate = true;
                beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else if (auxiliaryMode != 0) state = State.UNRESOLVED;
            else diagram = new CountDecisionDiagram(reduction.rows(), reduction.lower(), reduction.upper(), budget, 65536).retained();
            return;
        }
        if (obbt != null) {
            if (!obbt.step()) return;
            boolean impossible = obbt.infeasible();
            var cuts = obbt.cuts();
            counts = reduction.expand(obbt.counts());
            obbt.close();
            obbt = null;
            if (impossible) {
                learnContradiction();
            } else if (counts != null) {
                domainCandidate = true;
                beginScheduling();
            } else if (!cuts.isEmpty()) {
                if (!reducedLinear) {
                    CountMapping mapping = CountMapping.representatives(reduction.representatives());
                    cuts = cuts.stream().map(c -> mapping.row(c, budget)).toList();
                }
                coverPoint = obbtPoint;
                acceptCuts(cuts);
            } else branchPoint(obbtPoint);
            obbtPoint = null;
            return;
        }
        if (diagram != null) {
            if (!diagram.step()) return;
            counts = reduction.expand(diagram.counts());
            boolean impossible = diagram.infeasible();
            if (viewSearch == null || !viewSearch.retain(reduction, diagram)) diagram.close();
            diagram = null;
            if (counts != null) {
                domainCandidate = true;
                beginScheduling();
            } else if (impossible) {
                learnContradiction();
            } else afterBoolean();
            return;
        }
        if (repair != null) {
            long before = budget.threadTicks();
            boolean repaired;
            try {
                repaired = repair.step();
            } finally {
                repairTicks += budget.threadTicks() - before;
            }
            if (!repaired) return;
            counts = reduction.expand(repair.counts());
            repair.close();
            repair = null;
            if (counts != null) {
                repairPoint = null;
                if (refineSupport()) state = State.SPLIT;
                else beginScheduling();
            } else {
                repairAttempts = 4;
                neighborhoodPoint = repairPoint;
                ExactRational[] local = Arrays.stream(reduction.representatives()).mapToObj(i -> repairPoint[i]).toArray(ExactRational[]::new);
                neighborhood = new CountNeighborhood(reduction.rows(), reduction.lower(), reduction.upper(), local, budget).pump(PlanningBudget.units(repairTicks) < 262144);
                repairPoint = null;
            }
            return;
        }
        if (ratioProposal != null) {
            checkRatioPoint();
            return;
        }
        if (propagating != null) {
            if (!propagating.step()) return;
            if (propagating.blocked()) {
                acceptConflict();
                return;
            }
            if (auxiliaryMode == 0 && current.isEmpty() && !proofTask)
                ratioProposal = propagating.proposal();
            lower = propagating.lowerBounds();
            upper = propagating.upperBounds();
            usedChoices.addAll(propagating.usedConflicts());
            sharedBounds = propagating.snapshot();
            linearConstraints.addAll(propagating.tightened());
            propagating.close();
            propagating = null;
            if (ratioProposal == null) afterBounds();
            return;
        }
        if (!compiled) {
            long reductionStarted = budget.threadTicks();
            boolean reduced = reduction.step();
            if (viewSearch != null) viewSearch.commonSince(reductionStarted);
            if (!reduced) return;
            if (reduction.infeasible()) {
                learnContradiction();
                return;
            }
            compiled = true;
            preprocessingOnly = (reduction.variables() > 64 || reduction.rows().size() > 512) &&
                    !ExactRevisedProgram.extendsDenseAdmission(reduction.variables(), reduction.rows()) && !mediumBooleanLp();
            if (!proofTask) lowerCost = PlanPreference.compiledLowerBound(model, reduction, lower, seeds, budget);
            if (proofTask) {
                modelViews = CountModelViews.create(linearConstraints, lower, upper, budget);
                if (modelViews == null) {
                    state = State.UNRESOLVED;
                    return;
                }
                modelViews.compileLight();
                modelViews.retainTemplates(model);
                modelViews.addReduced(reduction);
                viewSearch = new CountViewSearch(modelViews, budget);
                viewSearch.mode(CountPortfolioPolicy.Mode.PROOF);
                // This task owns its root propagation/reduction; charge that
                // cost once rather than recharging order-wide compilation.
                viewSearch.commonWork(measuredWork());
                viewSearch.resume(Math.max(1, auxiliaryUntil - auxiliaryWork - charges.pending(budget, runStarted)));
                viewStage = AfterView.YIELD;
            } else if (auxiliaryMode == 1) cdcl = new CountDomainSearch(reduction.rows(), reduction.lower(), reduction.upper(), budget, 131072, CountCdcl.Branching.LEARNING_RATE).retained();
            else if (auxiliaryMode >= 2) {
                int anchor = auxiliaryMode == 4 ? CountIntegerLpLearning.support(reduction.rows(),
                    reduction.lower(), reduction.upper(), budget,
                    Math.min(CountPortfolioPolicy.MAX_QUANTUM, Math.min(budget.remainingWork(),
                            auxiliaryUntil - auxiliaryWork - charges.pending(budget, runStarted))) -
                            CountIntegerLpLearning.MIN_VISIT) : -1;
                if (auxiliaryMode == 4 && anchor < 0) {
                    state = State.UNRESOLVED;
                    return;
                }
                auxiliaryLcg = new CountLcg(reduction.rows(), reduction.lower(), reduction.upper(), budget, 131072)
                        .minimizeIntegerConflicts();
                if (auxiliaryMode == 2) auxiliaryLcg.retainedFiniteHint();
                // Root witness arms own longer retained slices. Give bounded
                // integer LP proposals an owned frontier rather
                // than restarting a numerical probe in every short view visit.
                // Preserve the ordinary LCG too: numerical phases complement
                // its decision order, and cannot safely replace it.
                if (auxiliaryMode == 4) {
                    auxiliaryLcg.integerRelaxation(anchor);
                    if (auxiliaryLcg.learnedRelaxationEnabled())
                        budget.note("count_integer_lp_auxiliary", "bounded_integer_support; retained_root_witness; shared_request_budget");
                }
            }
            else {
                if (!matchingScouted && current.isEmpty()) {
                    matchingScouted = true;
                    diophantine = CountDiophantine.wideBalanceScout(reduction, budget);
                    if (diophantine != null) equationScout = true;
                    else beginMatchingScout();
                } else beginCompiledPortfolio();
            }
            return;
        }
        // Offer the remaining service in this visit, preserving at least one
        // operation when dispatch overhead alone filled a one-unit quantum.
        long lpVisit = quantum - budget.serviceSince(turn);
        if (auxiliaryMode != 0) lpVisit = Math.min(lpVisit, auxiliaryUntil - auxiliaryWork - charges.pending(budget, runStart));
        if (!linear.visit(lpVisit)) return;
        var status = linear.result();
        if (sampling) {
            sampling = false;
            if (status == ExactLinearProgram.Result.OPTIMAL) {
                BigInteger[] candidate = ExactLinearProgram.integralPoint(linear.point());
                if (candidate != null) {
                    counts = reducedLinear ? reduction.expand(candidate) : candidate;
                    linear.close();
                    linear = null;
                    viewCandidateStage = AfterView.PORTFOLIO;
                    beginScheduling();
                    return;
                }
                deferred = linear;
            }
            if (status != ExactLinearProgram.Result.INFEASIBLE) {
                if (deferred == null) linear.close();
                linear = null;
                beginCompiledPortfolio();
                return;
            }
        }
        if (linear.probing() && status == ExactLinearProgram.Result.UNKNOWN && !preprocessingOnly) {
            linear.close();
            ordinaryLinear(true);
            return;
        }
        ExactRational[] point = reducedLinear ? reduction.expand(linear.point()) : linear.point();
        if (status == ExactLinearProgram.Result.INFEASIBLE && !current.isEmpty() &&
                !reducedLinear && !linear.hot() && relaxationCuts.isEmpty()) {
            try {
                learnMaterialConflict(linear.certificate());
            } catch (PlanningBudget.Exhausted exhausted) {
                // This row can only accelerate siblings. The exact LP has
                // already certified the contradiction under our own guard.
                limit = exhausted;
            } catch (RuntimeException fault) {
                PlanRetention.secondaryFailure(budget, "count_material_cache", fault);
            }
        }
        if (sharedBasis != null) sharedBasis.close();
        sharedBasis = linear.takeBasis();
        if (sharedHint != null) sharedHint.close();
        sharedHint = linear.takeHint();
        sharedBasisOriginal = !reducedLinear;
        linear.close();
        linear = null;
        if (status == ExactLinearProgram.Result.INFEASIBLE) {
            learnContradiction();
            return;
        }
        if (status != ExactLinearProgram.Result.OPTIMAL) {
            if (coverFallback != null) {
                var previous = coverFallback;
                coverFallback = null;
                useRelaxation(previous);
            } else finishCountSearch();
            return;
        }
        coverFallback = null;
        if (current.isEmpty() && coverRounds < 2 && fractionalChoice(point) >= 0) {
            ExactRational[] local = reducedLinear ? Arrays.stream(reduction.representatives()).mapToObj(i -> point[i]).toArray(ExactRational[]::new) : point;
            covering = new CountCoverCuts(relaxationRows(), reducedLinear ? reduction.lower() : lower,
                    reducedLinear ? reduction.upper() : upper, local, budget);
            coverPoint = point;
            coverRounds++;
            return;
        }
        useRelaxation(point);
    }

    private String activeStrategy() {
        // Match the dispatch precedence in advance(), including parked tools.
        // In particular lpSearch is retained while other tools run; lpActive
        // selects its visits. An unlisted tool must not masquerade as compiling.
        if (verifying != null) return "count_verify";
        if (assembling != null || program != null) return "count_assemble";
        if (scheduling != null) return "count_schedule";
        if (failureNeighborhood != null && !failureCandidate) return "count_failure_repair";
        if (supportSearch != null) return "count_support";
        if (rescue) return "count_assemble";
        if (lpActive) return lpSearch.activeStrategy();
        if (viewStage != AfterView.NONE) return "count_views";
        if (congruence != null) return "count_congruence";
        if (diophantine != null) return "count_diophantine";
        if (structural != null) return "count_structure";
        if (sourceFace != null) return "count_source_face";
        if (packing != null) return "count_dp";
        if (rowBalance != null) return "count_row_balance";
        if (covering != null || cliques != null || rounding != null || zeroHalf != null) return "count_cuts";
        if (neighborhood != null) return "count_heuristics";
        if (branchProbe != null) return "count_probing";
        if (jumping != null) return "count_heuristics";
        if (probing != null) return "count_probing";
        if (recovery != null || scaling != null) return "count_recovery";
        if (groups != null || components != null) return "count_decompose";
        if (separator != null) return "count_separator";
        if (network != null) return "count_network";
        if (conditioning != null) return "count_decompose";
        if (partition != null) return "count_dp";
        if (matching != null) return "count_mitm";
        if (binary != null) return "count_boolean";
        if (auxiliaryLcg != null) return "count_portfolio_lcg";
        if (cdcl != null) return "count_cdcl";
        if (obbt != null) return "count_obbt";
        if (diagram != null) return "count_diagram";
        if (repair != null) return "count_heuristics";
        if (propagating != null) return "count_bounds";
        return compiled ? "count_lp" : "count_compile";
    }

    private void useRelaxation(ExactRational[] point) {
        ExactRational operations = ExactRational.ZERO;
        for (ExactRational value : point) operations = operations.add(value);
        lowerCost = PlanPreference.lowerBound(model, lower, seeds, operations.ceil(), budget);
        if (refineMaterials(point)) {
            state = State.SPLIT;
            return;
        }
        for (CountGuard conflict : supportConflicts) if (conflict.violated(point, budget)) {
            branch(conflict);
            state = State.SPLIT;
            return;
        }
        // All branches share the same inventory and original recipe indices.
        // Separate one violated condition directly instead of copying every
        // use x source row into each branch after a dead schedule.
        CountGuard bound = execution.refinedViolation(point);
        if (bound != null) {
            branch(bound);
            state = State.SPLIT;
            return;
        }
        if (current.isEmpty() && repairAttempts < 4 && fractionalChoice(point) >= 0) {
            repairPoint = point;
            beginRepair();
            return;
        }
        branchPoint(point);
    }

    private void acceptCuts(List<ExactLinearProgram.Constraint> cuts) {
        // Small finite or strongly eliminated allocation domains benefit from early tableau cuts.
        // Keep the original LP point as a separate, resumable repair view.
        if (cuts.isEmpty() && sharedBasis != null && current.isEmpty() && repairAttempts == 0 &&
                earlyCutDomain()) {
            ExactRational[] local = reducedLinear ? Arrays.stream(reduction.representatives()).mapToObj(i -> coverPoint[i]).toArray(ExactRational[]::new) : coverPoint;
            cuts = CountGomory.separate(sharedBasis, local, budget);
            if (!cuts.isEmpty()) {
                if (uncutRepairPoint == null) uncutRepairPoint = coverPoint;
                gomoryTried = true;
            }
        }
        long bytes = cuts.stream().mapToLong(row -> 192L + 128L * row.terms().size()).sum();
        if (cuts.isEmpty() || !budget.tryReserve(bytes)) {
            var point = coverPoint;
            coverPoint = null;
            useRelaxation(point);
        } else {
            workspace += bytes;
            relaxationCuts.addAll(cuts);
            CountMapping mapping = CountMapping.representatives(reduction.representatives());
            for (var cut : cuts) learnedMaterials.add(reducedLinear ? mapping.row(cut, budget) : cut);
            coverFallback = coverPoint;
            coverPoint = null;
            if (inheritedBasis != null) inheritedBasis.close();
            inheritedBasis = sharedBasis == null ? null : sharedBasis.retain();
            inheritedBasisOriginal = sharedBasisOriginal;
            inheritedCoordinates = reduction.coordinates();
            inheritHint(this);
            beginLinear();
        }
    }

    private boolean earlyCutDomain() {
        if (mediumBooleanLp()) return true;
        if (reduction.variables() > 64) return false;
        BigInteger[] low = reduction.lower(), high = reduction.upper();
        boolean eliminated = 2 * reduction.variables() <= model.recipes.size();
        for (int i = 0; i < low.length; i++) if (high[i] == null ||
                !eliminated && high[i].subtract(low[i]).compareTo(BigInteger.valueOf(8)) > 0)
            return false;
        return true;
    }

    private void afterBoolean() {
        if (earlyBinary) {
            if (!probed) beginProbing();
            else beginCompiledStrategies();
        } else beginLinear();
        earlyBinary = false;
    }

    private void resumeSpeculativeCandidate() {
        if (structuralCandidate) {
            structuralCandidate = false;
            if (structureEarly) {
                structureEarly = false;
                structureResuming = false;
                beginCompiledPortfolio();
            } else if (structureResuming) state = State.UNRESOLVED;
            else afterStructure();
            return;
        }
        if (viewCandidateStage != AfterView.NONE) {
            AfterView continuation = viewCandidateStage;
            viewCandidateStage = AfterView.NONE;
            afterViewSearch(continuation);
            return;
        }
        if (auxiliaryMode != 0) {
            state = State.UNRESOLVED;
            return;
        }
        if (separatorCandidate) {
            separatorCandidate = false;
            conditioning = new CountConditioning(reduction.rows(), reduction.lower(), reduction.upper(), separatorPartial, budget);
            separatorPartial = null;
        } else if (domainCandidate) {
            domainCandidate = false;
            afterBoolean();
        } else if (neighborhoodPoint != null) {
            neighborhoodCandidate = false;
            var point = neighborhoodPoint;
            neighborhoodPoint = null;
            branchPoint(point);
        } else {
            jumpCandidate = false;
            afterJump();
        }
    }

    private void beginRepair() {
        ExactRational[] reduced = Arrays.stream(reduction.representatives()).mapToObj(i -> repairPoint[i]).toArray(ExactRational[]::new);
        ExactRational[] alternative = uncutRepairPoint == null ? null : Arrays.stream(reduction.representatives()).mapToObj(i -> uncutRepairPoint[i]).toArray(ExactRational[]::new);
        repair = new CountRepairPortfolio(reduction.rows(), reduction.lower(), reduction.upper(), reduced, alternative, budget);
        uncutRepairPoint = null;
    }

    /**
     * A projected endpoint is only a candidate. Recheck the complete original
     * model and the subsequently tightened intervals, one row per visit.
     */
    private void acceptConflict() {
        var conflict = propagating.conflictingAssumptions();
        // A missing explanation is not an empty explanation.
        if (conflict != null && conflict.isEmpty()) closeModel();
        else closeContradiction();
        usedChoices.addAll(propagating.usedConflicts());
        if (proofTask && current.isEmpty()) learnedChoices.add(new CountConflict(List.of()));
        else if (conflict != null) {
            List<ExactLinearProgram.Constraint> used = new ArrayList<>();
            for (int i = conflict.nextSetBit(0); i >= 0; i = conflict.nextSetBit(i + 1)) used.add(current.get(i));
            learnedChoices.add(new CountConflict(used));
        }
        propagating.close();
        propagating = null;
    }

    private void checkRatioPoint() {
        var point = ratioProposal.counts();
        if (ratioRow < linearConstraints.size()) {
            if (!CountBounds.holds(linearConstraints.get(ratioRow), point, budget)) {
                ratioProposal = null;
                afterBounds();
                return;
            }
            if (++ratioRow < linearConstraints.size()) return;
        }
        counts = point;
        int[] roots = ratioProposal.independent();
        ratioCoordinates = Arrays.stream(roots).filter(i -> !lower[i].equals(upper[i])).toArray();
        ratioProposal = null;
        budget.note("count_ratio_point", "checked; free_coordinates=" + ratioCoordinates.length);
        beginScheduling();
    }

    // The offer is independent of any local cuts or propagated domains.
    // Replay on the unmodified count matrix before publishing a contradiction.
    private boolean acceptBalancedRows(BigInteger[] prices) {
        var rows = model.constraints;
        int n = model.recipes.size();
        long terms = 0;
        budget.wordOperations(0, rows.size());
        for (var row : rows) terms += row.terms().size();
        if (budget.remainingWork() < 4L * rows.size() + 2 * terms + n) return false;
        long bytes = 512L * n + 512L * rows.size() + 192L * terms + 8192L;
        if (!budget.tryReserve(bytes)) return false;
        try {
            budget.charge(rows.size()+terms);
            var weights = Arrays.stream(prices).map(ExactRational::of).toArray(ExactRational[]::new);
            var cert = CountProof.certificate("row_balance", n, rows, List.of(), weights, true);
            if (CountProof.verify(cert, budget.remainingWork(), budget::charge) != CountProof.Verdict.VERIFIED)
                return false;
            closeModel();
            budget.exportProof(sink -> sink.addCertificate("row_balance", n, rows, List.of(), weights, true,
                    List.of(), CountModelViews.source(model, lower, budget)));
            return true;
        } finally { budget.release(bytes); }
    }

    private void afterBounds() {
        if (!rowBalanceAttempted && current.isEmpty() && auxiliaryMode == 0 && !proofTask && !candidateOnly) {
            rowBalanceAttempted = true;
            rowBalance = CountRowBalance.physical(model.constraints, model.recipes.size(), budget, budget.remainingWork());
            if (rowBalance != null) return;
        }
        if (current.isEmpty() && auxiliaryMode == 0)
            zeroHalf = CountZeroHalfCuts.pairs(linearConstraints, lower, upper, budget);
        if (zeroHalf == null) beginReduction();
    }

    private void beginReduction() {
        reduction = new CountReduction(linearConstraints, lower, upper, budget, auxiliaryMode == 3);
        if (current.isEmpty()) reduction.strengthenCapacities();
        if (proofTask) reduction.retainStrideView();
        if (current.isEmpty() && auxiliaryMode == 0) {
            modelViews = CountModelViews.create(linearConstraints, lower, upper, budget);
            if (modelViews != null) {
                modelViews.retainTemplates(model);
                reduction.retainStrideView();
                viewSearch = new CountViewSearch(modelViews, budget);
                viewSearch.mode(portfolioMode);
                viewSearch.commonWork(commonCompilationWork);
                if (viewSearch.startResourceFlow()) viewStage = AfterView.REDUCE;
                else if (!proofTask && !candidateOnly && viewSearch.startTransport()) viewStage = AfterView.PREPARE;
                else prepareDirect();
            }
        }
    }

    // A declined trial or rejected physical schedule still owes the
    // direct view its first visit. Keep its prepared state on resumption.
    private void prepareDirect() {
        if (!proofTask && !candidateOnly && viewSearch.startPricedSearch(tightRows, mirrored)) viewStage = AfterView.PREPARE;
        else if (!CountBoolean.preferred(linearConstraints, lower, upper, budget)) {
            viewSearch.resume(CountPortfolioPolicy.MAX_QUANTUM);
            viewStage = AfterView.REDUCE;
        }
    }

    private void beginCompiledStrategies() {
        if (current.isEmpty() && compileRecovery) recovery = new CountRecovery<>(this);
        else if (current.isEmpty()) beginGroups();
        else beginLinear();
    }

    private void beginMatchingScout() {
        long allowance = CountMeetInMiddle.scoutWork(reduction.rows(), reduction.lower(), reduction.upper(), budget);
        if (allowance > 0) {
            matchingScout = true;
            matching = new CountMeetInMiddle(reduction.rows(), reduction.lower(), reduction.upper(), budget, allowance).retained();
        } else beginCompiledPortfolio();
    }

    private void beginCompiledPortfolio() {
        if (!structureScouted && current.isEmpty()) {
            structureScouted = structureEarly = true;
            structural = new CountStructureSearch(reduction.rows(), reduction.lower(), reduction.upper(), budget, 262144).retained();
            return;
        }
        if (!lpTried && current.isEmpty()) {
            lpTried = true;
            lpSearch = CountLpSearch.create(reduction, model.recipes.size(), budget);
            if (lpSearch != null) {
                if (modelViews != null) lpSearch.shareRows();
                lpActive = true;
                return;
            }
        }
        if (!sampled && current.isEmpty() && !probed) {
            sampled = true;
            // Before the large portfolio, try an integral vertex or a
            // separator. Fractional solutions feed the regular LP turn.
            if (reuseLinear() && startProbe()) {
                sampling = true;
                return;
            }
        }
        if (modelViews != null) {
            long compilationStarted = budget.threadTicks();
            modelViews.compileLight();
            modelViews.addReduced(reduction);
            viewSearch.commonSince(compilationStarted);
            if (!CountBoolean.preferred(reduction.rows(), reduction.lower(), reduction.upper(), budget)) {
                viewSearch.resumeCompiled(262144);
                viewStage = AfterView.CONGRUENCE;
                return;
            }
        }
        congruence = new CountCongruence(reduction.rows(), reduction.variables(), budget);
    }

    private void afterStructure() {
        sourceFace = CountQuickSolve.sourceFace(reduction.rows(), reduction.lower(), reduction.upper(), budget, false);
        sourceFaceAttempt = 1;
        if (sourceFace == null) packing = new CountPacking(reduction.rows(), reduction.lower(), reduction.upper(), budget);
    }

    private void dispatchCompiledStrategies() {
        if (current.isEmpty() && !triedBinary && CountBoolean.preferred(reduction.rows(), reduction.lower(), reduction.upper(), budget)) {
            earlyBinary = true;
            beginBoolean();
            budget.note("count_dispatch", "unit_boolean_first; variables=" + reduction.variables());
        } else beginCompiledStrategies();
    }

    private void afterJump() {
        if (jumpLate) state = State.UNRESOLVED;
        // Preserve the canonical Boolean search on its preferred unit rows.
        // Only probe after that cheap attempt fails: valid domain deductions can
        // otherwise change its branching order before it sees an easy witness.
        else if (!probed && (triedBinary || !CountBoolean.preferred(reduction.rows(), reduction.lower(), reduction.upper(), budget))) beginProbing();
        else dispatchCompiledStrategies();
    }

    private void beginProbing() {
        probed = true;
        probing = new CountProbing(reduction.rows(), reduction.lower(), reduction.upper(), budget);
    }

    private void finishCountSearch() {
        if (current.isEmpty() && !jumpLate) {
            jumpLate = true;
            jumping = new CountJump(reduction.rows(), reduction.lower(), reduction.upper(), budget, 524_288);
        } else state = State.UNRESOLVED;
    }

    private void beginGroups() {
        scaling = new CountScale(reduction.rows(), reduction.lower(), reduction.upper(), budget, true, true);
        scalingResuming = false;
    }

    private void beginBoolean() {
        // Source faces, packing, decomposition and matching retain their first
        // chances at a cheap witness. Only then extend a productive LP sample;
        // rejection/cutoff returns to this same Boolean entrance, not a replay
        // of those completed scouts or an unresolved root/child fan-out.
        if (!earlyBinary && !lpScoutsSampled) {
            lpScoutsSampled = true;
            if (lpSearch != null && lpSearch.continueOnCuts()) {
                lpAfterScouts = lpActive = true;
                return;
            }
        }
        // A local cutoff falls through to other representations, but revisiting
        // the identical rows and bounds would merely repeat the same search.
        if (triedBinary) {
            beginLinear();
        } else {
            triedBinary = true;
            binary = new CountBoolean(reduction.rows(), reduction.lower(), reduction.upper(), budget).retained();
        }
    }

    private void branchPoint(ExactRational[] point) {
        if (!incumbentTried && incumbentCounts != null && reduction != null && fractionalChoice(point) >= 0) {
            incumbentTried = true;
            neighborhoodPoint = point;
            int[] representatives = reduction.representatives();
            neighborhood = new CountNeighborhood(reduction.rows(), reduction.lower(), reduction.upper(),
                    Arrays.stream(representatives).mapToObj(i -> point[i]).toArray(ExactRational[]::new), budget)
                    .incumbent(Arrays.stream(representatives).mapToObj(i -> incumbentCounts[i]).toArray(BigInteger[]::new),
                            Arrays.stream(reduction.objective(model.objective(true))).map(BigInteger::negate).toArray(BigInteger[]::new));
            return;
        }
        int chosen = fractionalChoice(point);
        if (chosen >= 0) {
            // Retain the uncut relaxation for lattice repair and primal
            // neighborhoods first. An equally valid, stronger relaxation can
            // put those heuristics on a much harder face of the polytope.
            if (current.isEmpty() && !gomoryTried && sharedBasis != null && PlanningBudget.units(repairTicks) < 262144) {
                gomoryTried = true;
                ExactRational[] local = reducedLinear ? Arrays.stream(reduction.representatives()).mapToObj(i -> point[i]).toArray(ExactRational[]::new) : point;
                var cuts = CountGomory.separate(sharedBasis, local, budget);
                if (!cuts.isEmpty()) {
                    coverPoint = point;
                    acceptCuts(cuts);
                    return;
                }
            }
            if (feedbackRegion == null) feedbackRegion = CountBranchProbe.feedback(model, budget);
            // In small recycle regions inference exposes seed competition;
            // objective probes often favor a cheaper but unstartable count
            // vector. Leave the original inference search its opportunity.
            if (current.isEmpty() && !obbtTried && !feedbackRegion && PlanningBudget.units(repairTicks) < 262144) {
                obbtTried = true;
                obbtPoint = point;
                ExactRational[] local = Arrays.stream(reduction.representatives()).mapToObj(i -> point[i]).toArray(ExactRational[]::new);
                obbt = new CountObbt(reduction.rows(), reduction.lower(), reduction.upper(), local, budget);
                return;
            }
            if (current.size() <= 3) {
                int[] representatives = reduction.representatives();
                int localChoice = Arrays.binarySearch(representatives, chosen);
                if (localChoice < 0) {
                    // An uncompressed LP may violate an integer-only affine
                    // relation. Split its ORIGINAL coordinate, not a nonexistent
                    // reduced variable, and retain both integer subdomains.
                    splitPoint(point, chosen);
                    return;
                }
                ExactRational[] local = Arrays.stream(representatives).mapToObj(i -> point[i]).toArray(ExactRational[]::new);
                branchProbePoint = point;
                branchProbe = new CountBranchProbe(reduction.rows(), reduction.lower(), reduction.upper(), local, localChoice, budget,
                        feedbackRegion).history(branchHistory, representatives);
                if (!feedbackRegion) branchProbe.objective(reduction.objective(model.objective(true)));
            } else splitPoint(point, chosen);
            return;
        }
        counts = Arrays.stream(point).map(ExactRational::numerator).toArray(BigInteger[]::new);
        if (refineSupport()) {
            state = State.SPLIT;
            return;
        }
        beginScheduling();
    }

    private void splitPoint(ExactRational[] point, int chosen) {
        enqueue(current, bound(chosen, point[chosen].floor(), false));
        enqueue(current, bound(chosen, point[chosen].ceil(), true));
        state = State.SPLIT;
    }

    void inheritHint(IntegerCountBranch<K> parent) {
        if (inheritedHint != null) inheritedHint.close();
        inheritedHint = null;
        if (parent.sharedHint != null)
            PlanRetention.optional(budget, "lp_inherit", () -> inheritedHint = parent.sharedHint.retain());
    }

    private boolean reuseLinear() {
        // The tiny LP path has no tableau caching cost and stable tie breaking.
        return (model.recipes.size() + 2L) * (model.constraints.size() + 2L) > 256;
    }

    private boolean startProbe() {
        reducedLinear = !mediumBooleanLp() && reduction.variables() != model.recipes.size();
        try {
            linear = ExactLinearProgram.probe(relaxationRows(),
                    reducedLinear ? reduction.objective(model.objective(true)) : model.objective(true),
                    budget, inheritedHint);
            return linear != null;
        } finally {
            if (inheritedHint != null) inheritedHint.close();
            inheritedHint = null;
        }
    }

    private void beginLinear() {
        if (deferred != null) {
            // A fractional point only suggests a split. Let a productive, already
            // funded elimination finish before creating competing child branches.
            if (viewSearch != null && viewSearch.hasPendingElimination() && viewSearch.resumable(262144)) {
                viewSearch.resume(262144);
                viewStage = AfterView.LINEAR;
                return;
            }
            linear = deferred;
            deferred = null;
            return;
        }
        boolean reuse = reuseLinear();
        // A row extension has its own replay. Never repeat a failed
        // numerical visit on exactly the same root and bounds.
        if ((!sampled || !relaxationCuts.isEmpty()) && inheritedBasis == null &&
                (preprocessingOnly || reuse) && startProbe()) return;
        if (preprocessingOnly) finishCountSearch();
        else ordinaryLinear(reuse);
    }

    private void ordinaryLinear(boolean reuse) {
        // Leave columns in place when a small Boolean change would
        // otherwise renumber an ancestor's exact basis.
        reducedLinear = reuse && !mediumBooleanLp() && reduction.variables() != model.recipes.size();
        linear = new ExactLinearProgram(reducedLinear ? reduction.variables() : model.recipes.size(),
                relaxationRows(),
                reducedLinear ? reduction.objective(model.objective(true)) : model.objective(true), budget,
                reuse && (reducedLinear ? !inheritedBasisOriginal && reduction.coordinates().equals(inheritedCoordinates) : inheritedBasisOriginal) ? inheritedBasis : null, reuse);
        if (inheritedBasis != null) {
            inheritedBasis.close();
            inheritedBasis = null;
        }
    }

    private boolean speculativeCandidate() {
        return probeSplit >= 0 || ratioCoordinates != null || failureCandidate || jumpCandidate || neighborhoodCandidate || domainCandidate || separatorCandidate || structuralCandidate || viewCandidateStage != AfterView.NONE;
    }

    private void learnUnexecutableCounts() {
        // DEAD exhausts this original multiset (or checks an optimistic startup
        // obstruction). It is equally useful when a primal heuristic supplied
        // the counts. Publish before discarding that candidate, never on UNKNOWN
        // or after rejecting just one executable order during seed assembly.
        long bytes = 256L + 768L * counts.length;
        for (var count : counts) {
            budget.check();
            bytes += (count.bitLength() + 7L) / 8;
        }
        if (!budget.tryReserve(bytes)) return;
        executionConflictMemory += bytes;
        var fixed = new ArrayList<ExactLinearProgram.Constraint>();
        for (int i = 0; i < counts.length; i++) {
            budget.check();
            fixed.add(bound(i, counts[i], false));
            if (counts[i].signum() > 0) fixed.add(bound(i, counts[i], true));
        }
        learnedChoices.add(new CountConflict(fixed));
        // A fixed-count exclusion is not a generalized startup explanation.
        // Keep its publication separate from the trigger for a global state
        // search; launching that search here preempts productive continuations.
        budget.note("count_execution_conflict", "exact_original_multiset; speculative=" + speculativeCandidate());
    }

    void releaseExecutionConflicts() {
        budget.release(executionConflictMemory);
        executionConflictMemory = 0;
    }

    private void rejectSpeculativeCandidate() {
        rejectSpeculativeCandidate(false);
    }

    private void rejectSpeculativeCandidate(boolean retainSchedule) {
        if (probeSplit >= 0) {
            clearCandidate(retainSchedule);
            counts = null;
            splitPoint(branchProbePoint, probeSplit);
            branchProbePoint = null;
            probeSplit = -1;
            return;
        }
        if (ratioCoordinates != null) {
            // Physical rejection, a verification failure, or a local pause
            // leaves the ordinary presolve and every other view available.
            ratioCoordinates = null;
            clearCandidate(retainSchedule);
            counts = null;
            afterBounds();
            return;
        }
        if (failureCandidate) {
            clearCandidate(retainSchedule);
            failureCandidate = false;
            counts = null;
            failureNeighborhood.rejectFailureCandidate();
            return;
        }
        if (!failureNeighborhoodTried && scheduling != null && counts != null && lower != null &&
                model.recipes.size() <= 256 && linearConstraints.size() <= 1024 && budget.remainingWork() >= 65536) {
            failureNeighborhoodTried = true;
            BitSet region = scheduling.failureRegion();
            if (!region.isEmpty()) {
                var point = Arrays.stream(counts).map(ExactRational::of).toArray(ExactRational[]::new);
                failureNeighborhood = new CountNeighborhood(linearConstraints, lower, upper, point, budget);
                failureNeighborhood.failureRegion(region);
                clearCandidate(retainSchedule);
                counts = null;
                return;
            }
        }
        clearCandidate(retainSchedule);
        counts = null;
        resumeSpeculativeCandidate();
    }

    private void beginScheduling() {
        scheduleCharges.reset();
        schedulingWork = 0;
        PlanStep reused = scheduleContinuations.witness(counts);
        if (reused != null) {
            beginAssembly(reused);
            return;
        }
        scheduling = scheduleContinuations.acquire(counts);
    }

    private boolean retryScheduleOrder() {
        if (witnessSchedule == null) return false;
        if (!witnessSchedule.retryAfterRejectedWitness()) {
            witnessSchedule.close();
            witnessSchedule = null;
            return false;
        }
        if (assembling != null) assembling.close();
        if (verifying != null) verifying.close();
        assembling = null;
        verifying = null;
        plan = null;
        preference = null;
        scheduling = witnessSchedule;
        witnessSchedule = null;
        return true;
    }

    IntegerCountBranch<K> shareSchedules(CountScheduleContinuations<K> pool) {
        if (initialized || sharedSchedules) throw new IllegalStateException("Late schedule pool handoff");
        scheduleContinuations.close();
        scheduleContinuations = pool;
        sharedSchedules = true;
        return this;
    }

    /** Drop only the candidate pipeline, retaining the searches that proposed it. */
    private void clearCandidate() {
        clearCandidate(false);
    }

    private void clearCandidate(boolean retainSchedule) {
        candidateFeedback(CountViewSearch.CandidateOutcome.UNRESOLVED);
        if (scheduling != null && (!retainSchedule || !scheduleContinuations.retain(scheduling))) scheduling.close();
        if (witnessSchedule != null) witnessSchedule.close();
        if (program != null) program.close();
        if (assembling != null) assembling.close();
        if (verifying != null) verifying.close();
        scheduling = null;
        witnessSchedule = null;
        program = null;
        assembling = null;
        verifying = null;
        plan = null;
        preference = null;
        scheduleCharges.reset();
        schedulingWork = 0;
    }

    private long measuredWork() {
        // The coordinator drains work after each slice. Observations need a
        // separate lifetime clock across those handoffs, including worker moves.
        return observedWork + (measuringRun ? charges.pending(budget, runStarted) : 0);
    }

    private void candidateFeedback(CountViewSearch.CandidateOutcome outcome) {
        if (candidateOrigin == null) return;
        var origin = candidateOrigin;
        if (outcome != CountViewSearch.CandidateOutcome.SCHEDULE_WITNESS) candidateOrigin = null;
        boolean improved = feedbackIncumbent == null;
        if (outcome == CountViewSearch.CandidateOutcome.VERIFIED && !improved && preference != null) {
            try {
                improved = preference.preferredTo(feedbackIncumbent);
            } catch (RuntimeException failure) {
                PlanRetention.secondaryFailure(budget, "count_feedback_score", failure);
            }
        }
        viewSearch.feedback(origin, outcome, Math.max(0, measuredWork() - candidateStarted), improved);
    }

    private boolean mediumBooleanLp() {
        if (model.recipes.size() < 64 || model.recipes.size() > 128 || reduction.rows().size() > 512) return false;
        BigInteger[] low = reduction.lower(), high = reduction.upper();
        for (int i = 0; i < low.length; i++) {
            budget.check();
            if (low[i].signum() < 0 || high[i] == null || high[i].compareTo(BigInteger.ONE) > 0) return false;
        }
        return true;
    }

    private List<ExactLinearProgram.Constraint> relaxationRows() {
        var rows = new ArrayList<>(reducedLinear ? reduction.rows() : linearConstraints);
        rows.addAll(relaxationCuts);
        return rows;
    }

    private boolean weightedChoices() {
        // Cardinality/clause systems are handled directly by Boolean
        // propagation. Building a multidimensional equality index adds no
        // useful structure there; reserve it for genuinely weighted choices.
        for (var row : reduction.rows()) for (var weight : row.terms().values()) {
            budget.check();
            if (weight.abs().compareTo(BigInteger.ONE) > 0) return true;
        }
        return false;
    }

    private int fractionalChoice(ExactRational[] point) {
        int best = -1, bestActivity = -1;
        for (int id : reduction.representatives()) if (!point[id].integral()) {
            int activity = 0;
            int weight = knownChoices.size();
            for (var conflict : knownChoices) {
                for (var row : conflict.assumptions()) {
                    budget.check();
                    if (row.terms().containsKey(id)) activity += weight;
                }
                weight--;
            }
            if (activity > bestActivity) {
                best = id;
                bestActivity = activity;
            }
        }
        // Integer presolve may have rounded rows before discovering an
        // equality. The raw relaxation need not satisfy that equality, so
        // integral representatives alone do not certify an integer vector.
        if (best < 0) for (int id = 0; id < point.length; id++) if (!point[id].integral()) return id;
        return best;
    }

    private boolean rejectsChoices() {
        if (knownChoices.isEmpty()) return false;
        BigInteger[] low = new BigInteger[model.recipes.size()], high = new BigInteger[model.recipes.size()];
        Arrays.fill(low, BigInteger.ZERO);
        // Cheap decision bounds can reuse a learned core before rebuilding
        // propagation or simplex. General assumptions remain in the full model.
        for (var row : current) {
            budget.check();
            if (row.terms().size() != 1) continue;
            var term = row.terms().entrySet().iterator().next();
            int id = term.getKey();
            if (term.getValue().equals(BigInteger.ONE)) high[id] = high[id] == null ? row.upper() : high[id].min(row.upper());
            else if (term.getValue().equals(BigInteger.ONE.negate())) low[id] = low[id].max(row.upper().negate());
        }
        for (var conflict : knownChoices) if (conflict.impliedBy(low, high, budget)) {
            usedChoices.add(conflict);
            return true;
        }
        return false;
    }

    private void acceptWitness() {
        // Widths were checked while assembling these exact initial amounts.
        // Retain the dispatch limit without a post-verification budget gate.
        if (assembling.initialBeyondLong) {
            if (retryScheduleOrder()) return;
            candidateFeedback(CountViewSearch.CandidateOutcome.REJECTED);
            unresolved();
            return;
        }
        // Execution and representability are established. Neither pricing
        // nor optional improvement work is part of the feasibility receipt.
        state = State.FOUND;
        if (publisher != null) publisher.publishWitness(this);
        try {
            priceWitness();
        } catch (RuntimeException failure) {
            PlanRetention.secondaryFailure(budget, "count_improvement", failure);
            limit = PlanRetention.exhaustion(failure);
        }
    }

    private void priceWitness() {
        witnessExecutions = Arrays.stream(counts).reduce(BigInteger.ZERO, BigInteger::add);
        preference = PlanPreference.of(plan, assembling.summary, witnessExecutions);
        if (lowerCost != null && lowerCost.cannotImprove(preference)) {
            partitioned = true;
            budget.note("count_cost_bound", "witness_attains_componentwise_lower_bound; no_improvement_branches");
        } else partitionCounts();
        if (witnessSchedule != null) {
            scheduleContinuations.remember(counts, witnessSchedule.witness());
            witnessSchedule.close();
            witnessSchedule = null;
        }
        candidateFeedback(CountViewSearch.CandidateOutcome.VERIFIED);
    }

    private void beginAssembly(PlanStep witness) {
        Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
        model.recipes.forEach(recipe -> recipes.put(recipe.id(), recipe));
        assembling = new AllocationSearch.Candidate<>(witness, recipes, target, amount, stock, seeds, external,
                preserve, force, false, budget, started, model.graphMode);
        if (model.verificationRecipes != null) assembling.startupCatalog(model.verificationRecipes, model.verificationExcluded);
        assembling.sharedSummaries = scheduleContinuations.programs;
    }

    /** A lifted optional kernel exports a witness, never a proof or search exclusion. */
    void compiledCandidate(BigInteger[] candidate, PlanStep witness) {
        initialized = partitioned = candidateOnly = true;
        compileRecovery = false;
        counts = candidate;
        beginAssembly(witness);
    }

    /** Continue the already paid execution search independently of its proposer. */
    void scheduledCandidate(CountSchedule<K> continuation) {
        initialized = partitioned = candidateOnly = autonomousSchedule = true;
        compileRecovery = false;
        scheduling = continuation;
        counts = continuation.counts();
    }

    private void unresolved() {
        if (candidateOnly) {
            plan = null;
            state = State.UNRESOLVED;
            return;
        }
        if (speculativeCandidate()) {
            // A schedulable vector can still fail the exact force-crafting or
            // seed checks. Preserve the same continuation as scheduling failure.
            rejectSpeculativeCandidate();
            return;
        }
        plan = null;
        partitionCounts();
        state = State.UNRESOLVED;
    }

    boolean resume() {
        if (autonomousSchedule) return false;
        // A split root keeps its already-paid searches. Its children cover the
        // full domain; this continuation must never create the same children
        // again or make a local cutoff invalidate their coverage.
        if (proofTask) {
            if (limit != null || viewSearch == null || !viewSearch.resumable(auxiliaryUntil - auxiliaryWork)) return false;
            clearCandidate();
            counts = null;
            viewCandidateStage = AfterView.NONE;
            viewSearch.resume(auxiliaryUntil - auxiliaryWork);
            viewStage = AfterView.YIELD;
            state = State.OPEN;
            return true;
        }
        if (auxiliaryMode != 0) {
            if (limit != null) return false;
            if (auxiliaryMode == 1) {
                if (cdcl == null) return false;
                if (cdcl.paused()) cdcl.resume(131072);
            } else {
                if (auxiliaryLcg == null) return false;
                if (auxiliaryLcg.paused()) auxiliaryLcg.resume(131072);
            }
            auxiliaryUntil = auxiliaryWork + Math.min(262144, budget.remainingWork());
            state = State.OPEN;
            return true;
        }
        if (limit == null && parkedScaling != null && (preferScaleResume || parkedStructural == null &&
                (lpSearch == null || !lpSearch.retained()) && (viewSearch == null || !viewSearch.resumable(262144)))) {
            return resumeScaling();
        }
        if (limit == null && parkedStructural != null &&
                (preferStructureResume || (lpSearch == null || !lpSearch.retained()) && (viewSearch == null || !viewSearch.resumable(262144)))) {
            clearCandidate();
            jumpCandidate = neighborhoodCandidate = domainCandidate = separatorCandidate = structuralCandidate = false;
            counts = null;
            viewCandidateStage = AfterView.NONE;
            structural = parkedStructural;
            parkedStructural = null;
            structural.resume(262144);
            structureResuming = true;
            preferStructureResume = false;
            if ((lpSearch == null || !lpSearch.retained()) && (viewSearch == null || !viewSearch.resumable(262144))) preferScaleResume = true;
            state = State.OPEN;
            return true;
        }
        if (limit == null && lpSearch != null && lpSearch.retained() &&
                (viewSearch == null || (preferLpResume && !viewSearch.owesCompletion(lpSearch.ordinaryService())) ||
                        !viewSearch.resumable(262144))) {
            clearCandidate();
            jumpCandidate = neighborhoodCandidate = domainCandidate = separatorCandidate = structuralCandidate = false;
            viewCandidateStage = AfterView.NONE;
            counts = null;
            lpSearch.resume(262144);
            lpActive = lpResuming = true;
            preferLpResume = false;
            preferStructureResume = true;
            if (viewSearch == null || !viewSearch.resumable(262144)) preferScaleResume = true;
            state = State.OPEN;
            return true;
        }
        if (limit == null && viewSearch != null && viewSearch.resumable(262144)) {
            // Other strategies have had their turn. Continue the same model
            // searches rather than silently closing their unfinished domains.
            // A rejected assembly must not run again ahead of the resumed view.
            clearCandidate();
            jumpCandidate = neighborhoodCandidate = domainCandidate = separatorCandidate = structuralCandidate = false;
            viewCandidateStage = AfterView.NONE;
            counts = null;
            viewSearch.resume(262144);
            viewStage = AfterView.YIELD;
            preferLpResume = true;
            preferStructureResume = true;
            preferScaleResume = true;
            state = State.OPEN;
            return true;
        }
        if (splitWitness || retried || counts == null || memory == 0 || limit != null) return false;
        releaseWorkspace();
        initialized = true;
        retried = rescue = true;
        state = State.OPEN;
        return true;
    }

    boolean retainSplitWitness() {
        if (state != State.SPLIT || proofTask || auxiliaryMode != 0 || limit != null) return false;
        boolean rootSearch = current.isEmpty() && (parkedStructural != null ||
                lpSearch != null && lpSearch.retained() || viewSearch != null && viewSearch.retained());
        if (parkedScaling == null && !rootSearch) return false;
        splitWitness = true;
        partitioned = true;
        budget.note("count_split_continuation", "owned_frontiers_retained; children_cover_domain");
        return resume();
    }

    boolean finiteProbing() {
        return matching != null && matching.probing() || scaling != null && scaling.finiteProbing() ||
                parkedScaling != null && parkedScaling.finiteProbing();
    }

    private boolean resumeScaling() {
        clearCandidate();
        jumpCandidate = neighborhoodCandidate = domainCandidate = separatorCandidate = structuralCandidate = false;
        counts = null;
        viewCandidateStage = AfterView.NONE;
        scaling = parkedScaling;
        parkedScaling = null;
        scaling.resume(262144);
        scalingResuming = true;
        preferScaleResume = false;
        state = State.OPEN;
        return true;
    }

    /** Same original recipe coordinates and exact domain, not just a similar matrix. */
    boolean sameAuxiliarySearch(IntegerCountBranch<K> other) {
        if (other == this || auxiliaryMode < 2 || other.auxiliaryMode < 2 || model != other.model ||
                auxiliaryLcg == null || other.auxiliaryLcg == null || limit != null || other.limit != null ||
                auxiliaryLcg.learnedRelaxationEnabled() != other.auxiliaryLcg.learnedRelaxationEnabled() ||
                !auxiliaryLive || !other.auxiliaryLive || memory == 0 || workspace == 0 ||
                other.memory == 0 || other.workspace == 0 || other.state != State.OPEN ||
                state != State.OPEN && state != State.UNRESOLVED ||
                !current.equals(other.current) || reduction == null || other.reduction == null ||
                reduction.variables() != other.reduction.variables())
            return false;
        var rows = reduction.rows();
        var otherRows = other.reduction.rows();
        if (rows.size() != otherRows.size()) return false;
        // Bounds accessors clone their arrays; this optional comparison owns
        // that temporary storage and declines when it does not fit.
        long bytes = 256L + 64L * reduction.variables();
        if (!budget.tryReserve(bytes)) return false;
        try {
            for (int i = 0; i < model.recipes.size(); i++) {
                budget.check();
                budget.check();
                budget.check();
            }
            if (!reduction.sameCoordinates(other.reduction)) return false;
            var low = reduction.lower();
            var high = reduction.upper();
            var otherLow = other.reduction.lower();
            var otherHigh = other.reduction.upper();
            for (int i = 0; i < low.length; i++) {
                budget.check();
                if (!low[i].equals(otherLow[i]) || !Objects.equals(high[i], otherHigh[i])) return false;
            }
            for (int r = 0; r < rows.size(); r++) {
                budget.check();
                var row = rows.get(r);
                var next = otherRows.get(r);
                if (!row.upper().equals(next.upper()) || row.terms().size() != next.terms().size()) return false;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    if (!term.getValue().equals(next.terms().get(term.getKey()))) return false;
                }
            }
            return true;
        } finally {
            budget.release(bytes);
        }
    }

    void releaseWorkspace() {
        if (!sharedSchedules) scheduleContinuations.close();
        closeViews();
        if (lpSearch != null) lpSearch.close();
        lpSearch = null;
        lpActive = false;
        if (diophantine != null) diophantine.close();
        diophantine = null;
        if (structural != null) structural.close();
        structural = null;
        if (parkedStructural != null) parkedStructural.close();
        parkedStructural = null;
        if (repair != null) repair.close();
        repair = null;
        repairPoint = null;
        if (linear != null) linear.close();
        if (obbt != null) obbt.close();
        obbt = null;
        if (diagram != null) diagram.close();
        diagram = null;
        if (propagating != null) propagating.close();
        if (partition != null) partition.close();
        if (components != null) components.close();
        if (separator != null) separator.close();
        if (network != null) network.close();
        if (groups != null) groups.close();
        if (conditioning != null) conditioning.close();
        if (recovery != null) recovery.close();
        if (scaling != null) scaling.close();
        scaling = null;
        if (parkedScaling != null) parkedScaling.close();
        parkedScaling = null;
        if (packing != null) packing.close();
        if (jumping != null) jumping.close();
        jumping = null;
        if (probing != null) probing.close();
        probing = null;
        if (covering != null) covering.close();
        if (cliques != null) cliques.close();
        covering = null;
        if (rounding != null) rounding.close();
        rounding = null;
        if (rowBalance != null) rowBalance.close();
        rowBalance = null;
        if (zeroHalf != null) zeroHalf.close();
        zeroHalf = null;
        if (neighborhood != null) neighborhood.close();
        neighborhood = null;
        if (failureNeighborhood != null) failureNeighborhood.close();
        failureNeighborhood = null;
        failureCandidate = false;
        if (branchProbe != null) branchProbe.close();
        branchProbe = null;
        if (cdcl != null) cdcl.close();
        cdcl = null;
        branchProbePoint = neighborhoodPoint = null;
        coverPoint = coverFallback = null;
        if (congruence != null) congruence.close();
        if (sourceFace != null) sourceFace.close();
        if (matching != null) matching.close();
        if (binary != null) binary.close();
        if (scheduling != null) scheduling.close();
        if (witnessSchedule != null) witnessSchedule.close();
        if (supportSearch != null) supportSearch.close();
        if (program != null) program.close();
        if (assembling != null) assembling.close();
        if (verifying != null) verifying.close();
        linear = null;
        propagating = null;
        partition = null;
        components = null;
        groups = null;
        conditioning = null;
        recovery = null;
        matching = null;
        binary = null;
        scheduling = null;
        witnessSchedule = null;
        supportSearch = null;
        program = null;
        assembling = null;
        verifying = null;
        tightRows = mirrored = null;
        budget.release(workspace);
        workspace = 0;
    }

    private boolean refineSupport() {
        var point = Arrays.stream(counts).map(ExactRational::of).toArray(ExactRational[]::new);
        if (refineMaterials(point)) return true;
        CountGuard condition = execution.violated(point);
        if (condition != null) {
            executionRefined = true;
            learn(condition);
            branch(condition);
            return true;
        }
        var startup = CountStartup.separateAll(model, counts, budget);
        if (!startup.isEmpty()) {
            executionRefined = true;
            for (var proof : startup) learn(proof.guard());
            branch(startup.get(0).guard());
            return true;
        }
        return false;
    }

    private boolean refineMaterials(ExactRational[] point) {
        // A sibling can certify a new boundary while this LP is suspended.
        // Apply that shared proof before branching on a stale relaxation.
        for (var row : knownMaterials) {
            if (linearConstraints.contains(row)) continue;
            ExactRational sum = ExactRational.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                sum = sum.add(point[term.getKey()].multiply(ExactRational.of(term.getValue())));
            }
            if (sum.compareTo(ExactRational.of(row.upper())) > 0) {
                usedMaterials.add(row);
                enqueue(current, row);
                return true;
            }
        }
        return false;
    }

    private void partitionCounts() {
        if (partitioned) return;
        partitioned = true;
        // Large models get optional arithmetic preprocessing, not an enlarged
        // general branch tree. An undecided candidate remains UNKNOWN.
        if (preprocessingOnly) return;
        // Disjoint lexicographic siblings cover every OTHER integer vector.
        // An undecided fixed vector stays owned by this retained branch.
        var prefix = new ArrayList<>(current);
        int[] coordinates = ratioCoordinates != null ? ratioCoordinates : compiled ? reduction.representatives() : java.util.stream.IntStream.range(0, counts.length).toArray();
        for (int i : coordinates) {
            if (counts[i].compareTo(lower[i]) > 0) enqueue(prefix, bound(i, counts[i].subtract(BigInteger.ONE), false));
            if (upper[i] == null || counts[i].compareTo(upper[i]) < 0) enqueue(prefix, bound(i, counts[i].add(BigInteger.ONE), true));
            prefix.add(bound(i, counts[i], false));
            prefix.add(bound(i, counts[i], true));
        }
        // Set only after a genuine partition of the count domain. The
        // partitioned flag also names auxiliary and preprocessing-only work.
        if (owesCoverage() && !speculativeCandidate() && (scheduling != null || counts == rejectedCounts))
            partitionCursor = counts;
    }

    private void closeRejectedCursor() {
        // The complementary vectors must have independent owners first.
        // Never publish an empty guard, even for the original root cursor.
        if (partitionCursor == null || partitionCursor != rejectedCounts || !owesCoverage()) return;
        cursorClosed = true;
        if (publisher != null && children.isEmpty()) publisher.publishContradiction(this);
    }

    private void learn(CountGuard condition) {
        if (!supportConflicts.contains(condition)) supportConflicts.add(condition);
        learnedChoices.add(condition.conflict());
    }

    // A closed domain already publishes its entire guard. Every lifted
    // child conflict would repeat that guard with extra assumptions.
    private void importReducedConflicts(List<CountConflict> values) {
        if (values.isEmpty()) return;
        // Auxiliary branches publish only unconditional conflicts.
        if (auxiliaryMode != 0) {
            if (current.isEmpty()) for (var conflict : values) if (conflict.assumptions().isEmpty())
                learnedChoices.add(conflict);
            return;
        }
        CountMapping mapping = CountMapping.representatives(reduction.representatives());
        for (var conflict : values) {
            List<ExactLinearProgram.Constraint> guarded = new ArrayList<>(current);
            guarded.addAll(mapping.conflict(conflict, budget).assumptions());
            learnedChoices.add(new CountConflict(guarded));
        }
        budget.note("count_view_conflicts", "imported=" + values.size() + "; branch_guards=" + current.size());
    }

    List<CountConflict> knownChoices() {
        return knownChoices;
    }

    private void branch(CountGuard conflict) {
        enqueue(current, bound(conflict.recipe(), BigInteger.ZERO, false));
        if (!conflict.required().terms().isEmpty()) {
            var required = new ArrayList<>(current);
            required.add(bound(conflict.recipe(), BigInteger.ONE, true));
            enqueue(required, conflict.required());
        }
    }

    private void learnMaterialConflict(ExactRational[] proof) {
        if (proof == null || proof.length < globalRows || learnedMaterials.size() >= 64) return;
        // Combine only globally valid material rows. The other Farkas terms
        // describe this branch; dropping those terms leaves a reusable resource
        // inequality that is valid for all branches of THIS inventory snapshot.
        BigInteger scale = BigInteger.ONE;
        for (int i = 0; i < globalRows; i++) {
            scale = scale.divide(scale.gcd(proof[i].denominator())).multiply(proof[i].denominator());
            if (scale.bitLength() > 2048) return;
        }
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        BigInteger upper = BigInteger.ZERO;
        for (int i = 0; i < globalRows; i++) {
            BigInteger weight = proof[i].numerator().multiply(scale.divide(proof[i].denominator()));
            if (weight.signum() < 0) return;
            if (weight.signum() == 0) continue;
            upper = upper.add(linearConstraints.get(i).upper().multiply(weight));
            for (var term : linearConstraints.get(i).terms().entrySet()) {
                budget.check();
                terms.merge(term.getKey(), term.getValue().multiply(weight), BigInteger::add);
            }
        }
        terms.values().removeIf(value -> value.signum() == 0);
        if (terms.isEmpty()) return;
        BigInteger common = upper.abs();
        for (BigInteger coefficient : terms.values()) common = common.gcd(coefficient);
        BigInteger divisor = common;
        if (divisor.signum() > 0) {
            terms.replaceAll((key, value) -> value.divide(divisor));
            upper = upper.divide(divisor);
        }
        if (upper.bitLength() > 2048 || terms.values().stream().anyMatch(value -> value.bitLength() > 2048)) return;
        learnedMaterials.add(new ExactLinearProgram.Constraint(terms, upper));
    }

    private void enqueue(List<ExactLinearProgram.Constraint> prefix, ExactLinearProgram.Constraint constraint) {
        var next = new ArrayList<>(prefix);
        next.add(constraint);
        children.add(List.copyOf(next));
    }

    /** Early service advances an existing companion's opportunity. Offset its
     * later LP service once; never subtract from actual/global work counters. */
    private long packingQuantum(long completedLpWork) {
        // An optional rounding domain that spent work without a candidate must
        // not immediately claim the same amount of extra service again. Give
        // the retained LP its opportunity, using measured effort rather than
        // a fixed number of turns. No actual work or local cap is refunded.
        long cooldown = viewSearch == null ? 0 : viewSearch.takePackingCooldown();
        packingServiceCredit += Math.min(cooldown, Long.MAX_VALUE - packingServiceCredit);
        long quantum = viewSearch == null ? 0 : viewSearch.packingContinuationQuantum(completedLpWork);
        long credited = Math.min(quantum, packingServiceCredit);
        packingServiceCredit -= credited;
        return quantum - credited;
    }

    private void afterViewSearch(AfterView continuation) {
        switch (continuation) {
            case NONE -> throw new IllegalStateException("No view continuation");
            case CONGRUENCE -> congruence = new CountCongruence(reduction.rows(), reduction.variables(), budget);
            case DIAGRAM -> diagram = new CountDecisionDiagram(reduction.rows(), reduction.lower(), reduction.upper(),
                    budget, 65536).retained();
            case YIELD -> state = State.UNRESOLVED;
            case PORTFOLIO -> beginCompiledPortfolio();
            case GROUPS -> groups = new CountGroups(reduction.rows(), reduction.lower(), reduction.upper(), budget);
            case BOOLEAN -> beginBoolean();
            case RESUME_LP -> lpActive = true; // Its next slice was already granted.
            case MATCH -> beginMatchingScout();
            case LINEAR -> beginLinear();
            case PREPARE -> prepareDirect();
            case REDUCE, PACKING -> { } // The owning stack is still on the branch.
        }
    }

    private void closeViews() {
        // Probing may fix a bound and replace the reduction. A result
        // from the old coordinates cannot be lifted through the new one.
        if (deferred != null) deferred.close();
        deferred = null;
        candidateFeedback(CountViewSearch.CandidateOutcome.UNRESOLVED);
        if (viewSearch != null) viewSearch.close();
        if (lpSearch != null) lpSearch.detachView();
        if (modelViews != null) modelViews.close();
        viewSearch = null;
        modelViews = null;
        viewStage = viewCandidateStage = AfterView.NONE;
        packingServiceCredit = 0;
    }

    private static ExactLinearProgram.Constraint bound(int variable, BigInteger value, boolean lower) {
        return new ExactLinearProgram.Constraint(Map.of(variable, lower ? BigInteger.ONE.negate() : BigInteger.ONE), lower ? value.negate() : value);
    }

    @Override
    public void close() {
        releaseExecutionConflicts();
        candidateFeedback(CountViewSearch.CandidateOutcome.UNRESOLVED);
        if (auxiliaryLcg != null) auxiliaryLcg.close();
        auxiliaryLcg = null;
        releaseWorkspace();
        if (inheritedBounds != null) {
            inheritedBounds.close();
            inheritedBounds = null;
        }
        if (sharedBounds != null) {
            sharedBounds.close();
            sharedBounds = null;
        }
        if (inheritedBasis != null) {
            inheritedBasis.close();
            inheritedBasis = null;
        }
        if (sharedHint != null) sharedHint.close();
        if (inheritedHint != null) inheritedHint.close();
        sharedHint = inheritedHint = null;
        if (sharedBasis != null) {
            sharedBasis.close();
            sharedBasis = null;
        }
        if (reduction != null) {
            reduction.close();
            reduction = null;
        }
        budget.release(memory);
        memory = 0;
    }
}
