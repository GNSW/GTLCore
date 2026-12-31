// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Refines a concrete refill witness by exact backward prefix requirements.
 * No forward inventory loans, depth cutoff, or recipe-count cutoff establish a leaf.
 * Prefix expansion retains physical bindings and seed obligations. An optional
 * verified whole-word pass can subsequently remove surplus cycle firings.
 */
final class MissingMaterialExpansion<K> implements AutoCloseable {
    private static final int OPERATIONS_PER_STEP = 64;
    private static final long MIX_WORK_LIMIT = 8192;
    private enum Phase { START, REQUIREMENTS, RECIPES, RANK, QUEUE, SELECT, DIRECT, SOURCE, PAIR, FUNDING, SUPPORT, COMPARE, APPLY, STEPS, DEFICITS, PUBLISH, VERIFY, PRUNE, DONE }
    private final GraphPlan<K> original;
    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean forceCraft, ignoreTargetStock;
    private final PlanningBudget budget;
    private final boolean allowMixed, borrowedOrder;
    private final BigInteger targetProduction;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final Map<K, BigInteger> required = new LinkedHashMap<>();
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final List<PlanStep> prefix = new ArrayList<>();
    private final Set<K> queued = new HashSet<>();
    private RefillProducerOrder<K> order;
    private PriorityQueue<K> pending;
    private PlanVerification<K> verification;
    private GraphPlan<K> candidate, result;
    private SeedStartupGuard<K> startupGuard;
    private boolean startupChecked, checkOriginal, retainUnchanged;
    private final boolean terminalOriginal;
    private Iterator<K> startupKeys;
    private boolean startupNeeded, startupScanned;
    private SeedLoops.Word<K> circulation;
    private Set<K> revisedLoans;
    private MissingMaterialExpansion<K> startupRepair;
    private boolean startupRepairAllowed = true, startupRepairPending;
    private final Set<K> startupRepairKeys = new LinkedHashSet<>();
    private long startupRepairStart, startupRepairWork;
    private String startupRepairFailure;
    private Phase phase = Phase.START;
    private Iterator<Map.Entry<K, BigInteger>> entries;
    private Iterator<Map.Entry<String, GraphRecipe<K>>> bindings;
    private Iterator<K> keys;
    private Iterator<RefillProducerOrder<K>.Source> sources;
    private K expanding;
    private GraphRecipe<K> source;
    private BigInteger plateauRuns, fundedRuns, directRuns;
    private Iterator<Map.Entry<K, Long>> directPorts;
    private Proposal selected, proposal;
    private boolean outputSupport, comparingSelected, strict, mayMix, mixing;
    private boolean partialOpportunity, mixtureOpportunity, comparingMixture;
    private MissingMaterialExpansion<K> improvement;
    private RefillWordPruning<K> pruning;
    private RefillSupplySearch<K> cycleSearch;
    private RefillSourceSearch<K> sourceSearch;
    private boolean sourceSearchDone, sourceSearchEnabled = true;
    private RefillSourceSearch<K> reallocation;
    private boolean reallocationDone;
    private RefillSourceSearch<K> jointSearch;
    private boolean jointSearchDone, pairTried;
    private RefillPairCounts.Choice<K> jointChoice;
    private RefillCover<K> pair;
    private K refillInput;
    private RefillSourceSearch<K> sourceTrial;
    private boolean productiveReturn;

    void requireImprovement(RefillSourceSearch<K> trial) { sourceTrial = trial; }

    private void bind(GraphRecipe<K> recipe) {
        productiveReturn |= recipe.productiveReturn();
        recipes.put(recipe.id(), recipe);
    }

    // Further prepends cannot lower the initial requirement of a material
    // with no producer. Decline just this private trial; no negative result
    // about the order or any other recipe domain follows.
    private boolean exceedsBill(K key, BigInteger need) {
        if (sourceTrial == null || need.signum() <= 0 || !compiler.producers(key).isEmpty()) return false;
        return excessive(key, missing(key, need));
    }

    private boolean excessive(K key, BigInteger gap) {
        if (gap.compareTo(sourceTrial.result().missingExact().getOrDefault(key, BigInteger.ZERO)) <= 0) return false;
        phase = Phase.DONE;
        return true;
    }
    private boolean simpleSourcesOnly;
    private boolean preferredTargetPlateau, preferCompleteTarget;
    private boolean protectProductionCredit;
    private boolean goalConstruction;
    private final Set<K> crossedCycle = new HashSet<>();
    private Map<K, String> preferredSources = Map.of();
    private Set<K> usedSourcePreferences = Set.of();
    private RefillBoundaryDiagnostics<K> diagnostics;
    private boolean deferDiagnostics;
    private RefillProducerOrder<K> deferredOrder;
    private RefillPlanningSearch<K> boundarySearch;
    private boolean balanceTried, originalUnitMinimum;
    private boolean annotateOnly;
    private BalanceTrial<K> balance;
    private RefillPublication<K> balanced;
    private boolean boundarySearchDone, boundarySearchEnabled = true;
    private boolean cycleSearchEnabled, cycleSearchTried;
    private long improvementStart, improvementWork;
    private String retainedFailure;
    private List<PlanStep> steps;
    private Map<K, BigInteger> deficits;
    private boolean terminalSeedReplacement;
    private int prefixIndex;
    private long memory;
    private BigInteger targetDelta = BigInteger.ZERO;
    private SequenceSummary<K> originalSummary;
    private long originalSummaryBytes;
    private Map<K, Long> requestedSeeds;

    MissingMaterialExpansion(GraphCompiler<K> compiler, GraphPlan<K> original, Map<K, Long> stock,
                             Set<K> external, Set<String> excluded, boolean forceCraft, boolean ignoreTargetStock, PlanningBudget budget) {
        this(compiler, original, stock, external, excluded, forceCraft, ignoreTargetStock, budget, false, null, BigInteger.ZERO);
    }
    private MissingMaterialExpansion(GraphCompiler<K> compiler, GraphPlan<K> original, Map<K, Long> stock,
                                     Set<K> external, Set<String> excluded, boolean forceCraft, boolean ignoreTargetStock,
                                     PlanningBudget budget, boolean allowMixed, RefillProducerOrder<K> completedOrder, BigInteger targetProduction) {
        this.compiler = compiler; this.original = original; this.stock = stock; this.external = external;
        this.excluded = excluded; this.forceCraft = forceCraft; this.ignoreTargetStock = ignoreTargetStock; this.budget = budget;
        this.allowMixed = allowMixed;
        this.targetProduction = targetProduction;
        requestedSeeds = original.seeds();
        order = completedOrder; borrowedOrder = completedOrder != null;
        terminalOriginal = !allowMixed && !(targetProduction.signum() > 0 && external.contains(original.target())) &&
                !hasProducibleMissing(compiler, original);
        if (terminalOriginal) {
            // Terminal-only bills already satisfy expansion's boundary contract.
            // Their word still needs a startup check in PRESERVE mode: a raw
            // bill alone does not prove that the final cycle token survives.
            if (original.preserveSeeds() && compiler.mode() == GraphMode.FULL) checkOriginal = true;
            else { result = original; phase = Phase.PRUNE; }
        }
    }
    static <K> boolean needed(GraphCompiler<K> compiler, GraphPlan<K> plan) {
        return needed(compiler, plan, true);
    }
    static <K> boolean needed(GraphCompiler<K> compiler, GraphPlan<K> plan, boolean sourceChoices) {
        if (plan.feasible() || plan.missingExact().isEmpty()) return false;
        return !(plan.steps() instanceof PlanStep.Batch) || sourceChoices && compiler.producers(plan.target()).size() > 1 ||
                hasProducibleMissing(compiler, plan);
    }
    /** Use only when the bill is known to have no indexed producer. */
    static <K> GraphPlan<K> terminalResult(GraphPlan<K> plan) {
        return plan.feasible() || plan.missingExact().isEmpty() ? plan :
                plan.withMissingSources(GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE, Map.of());
    }
    /** The main planner may search a small cyclic prefix; ordinary fallback
     * keeps its existing expansion/word-reduction responsibilities. */
    MissingMaterialExpansion<K> refineCycles(boolean enabled) { cycleSearchEnabled = enabled; return this; }
    /** Bootstrap subrequests still owe their owner later search opportunities. */
    MissingMaterialExpansion<K> refineSources(boolean enabled) { sourceSearchEnabled = enabled; return this; }
    MissingMaterialExpansion<K> refillInput(K key) { refillInput = key; return this; }
    /** Leave path extraction and the alternative archive to the final selection. */
    MissingMaterialExpansion<K> deferDiagnostics() { deferDiagnostics = true; return this; }

    MissingMaterialExpansion<K> annotateVerified() {
        annotateOnly = true;
        sourceSearchEnabled = boundarySearchEnabled = cycleSearchEnabled = false;
        result = original;
        order = new RefillProducerOrder<>(compiler, original.missingExact().keySet(), external, excluded, budget);
        phase = Phase.RANK;
        return this;
    }
    RefillBoundaryDiagnostics.Pending<K> takeDiagnostics() {
        if (deferredOrder == null) return null;
        var pending = new RefillBoundaryDiagnostics.Pending<>(compiler, deferredOrder, budget);
        deferredOrder = null;
        return pending;
    }
    /** A replacement word owes request seeds, not the old word's optional
     * parallelism reserve. Refinements of that old word still retain its seeds. */
    MissingMaterialExpansion<K> requestedSeeds(Map<K, Long> seeds) { requestedSeeds = seeds; return this; }
    /** Ordinary fallback expands dependencies up to cycle boundaries. Sharing
     * the constructor must not recursively launch the primary cyclic solver. */
    MissingMaterialExpansion<K> ordinaryFallback() {
        cycleSearchEnabled = false;
        boundarySearchEnabled = false;
        return this;
    }
    /** Only for a fully replayed archive supplied by its current owner,
     * with the same inventory, recipe domain and requested obligations.
     * The optional unit bound also requires
     * a complete proof against the unmodified inventory. It does not
     * authorize a different bill, binding or ordering. */
    void retainUnchanged(boolean originalInfeasible) {
        retainUnchanged = phase == Phase.START && !goalConstruction && !ignoreTargetStock && !allowMixed;
        // A terminal invoice may have entered PRUNE in the constructor.
        originalUnitMinimum = originalInfeasible && terminalOriginal && !goalConstruction && !ignoreTargetStock &&
                original.netProductionVerified() && PlanRetention.unitBill(original);
    }

    /** Only the same completed witness may lend its immutable suffix.
     * Prefix construction copies its bindings and refuses conflicting IDs.
     * Retained vectors have an optional reservation, owned by this expansion. */
    MissingMaterialExpansion<K> reuseSuffix(GraphPlan<K> verified, SequenceSummary<K> summary) {
        if (verified != original || phase != Phase.START || summary == null || originalSummary != null) return this;
        long bytes = 256L + 128L * ((long) summary.required().size() + summary.delta().size() + summary.peak().size());
        if (bytes > budget.availableBytes() / 16 || !budget.tryReserve(bytes)) return this;
        memory += bytes; originalSummaryBytes = bytes; originalSummary = summary;
        return this;
    }
    /** A funded empty word has no existing production credit. Forced fallback
     * goals must therefore establish the order's credit while adding a prefix;
     * ordinary refinement only preserves the credit of its verified suffix. */
    static <K> MissingMaterialExpansion<K> fromGoals(GraphCompiler<K> compiler, GraphPlan<K> boundary, Map<K, Long> stock,
                                                     Set<K> external, boolean force, PlanningBudget budget) {
        BigInteger production = force ? BigInteger.valueOf(boundary.amount()) : BigInteger.ZERO;
        var work = new MissingMaterialExpansion<>(compiler, boundary, stock, external, Set.of(), force, force, budget, false, null, production);
        work.goalConstruction = true;
        return work;
    }

    /** The single goal-based entry point shared by main planning and ordinary fallback. */
    static <K> MissingMaterialExpansion<K> fromRequest(GraphCompiler<K> compiler, K target, long amount,
            Map<K, Long> stock, Set<K> external, Map<K, Long> seeds, Set<String> excluded,
            boolean preserve, boolean force, PlanningBudget budget) {
        long charge = 0;
        try {
            Map<K, BigInteger> initial = new LinkedHashMap<>(), missing = new LinkedHashMap<>();
            for (var entry : seeds.entrySet()) {
                budget.check(); budget.reserve(384); charge += 384;
                initial.put(entry.getKey(), BigInteger.valueOf(entry.getValue()));
            }
            budget.check();
            if (!initial.containsKey(target)) { budget.reserve(384); charge += 384; }
            initial.merge(target, BigInteger.valueOf(amount), BigInteger::add);
            for (var entry : initial.entrySet()) {
                budget.check();
                BigInteger available = force && target.equals(entry.getKey()) ? BigInteger.ZERO : PlanningInventory.exactAmount(stock, entry.getKey());
                BigInteger gap = entry.getValue().subtract(available);
                if (gap.signum() > 0 && !external.contains(entry.getKey())) missing.put(entry.getKey(), gap);
            }
            var boundary = new GraphPlan<>(target, amount, preserve, new PlanStep.Sequence(List.of()), Map.of(), initial, seeds, missing,
                    missing.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.MISSING_INPUT, budget.nodes(), 0);
            BigInteger production = force ? BigInteger.valueOf(amount) : BigInteger.ZERO;
            var result = new MissingMaterialExpansion<>(compiler, boundary, stock, external, excluded, force, force, budget, false, null, production);
            result.goalConstruction = true;
            result.memory += charge; charge = 0;
            return result;
        } finally { budget.release(charge); }
    }
    /** A bounded alternative reuses complete support, without recursively
     * searching more cyclic prefixes or publishing a nested frontier. */
    static <K> MissingMaterialExpansion<K> alternative(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> stock,
            Set<K> external, Set<String> excluded, boolean force, boolean ignoreTargetStock, PlanningBudget budget, RefillProducerOrder<K> order) {
        return new MissingMaterialExpansion<>(compiler, plan, stock, external, excluded, force, ignoreTargetStock, budget, true, order, BigInteger.ZERO);
    }
    /** Candidate-local source preference; it never excludes the old sources or
     * turns failure of this restricted trial into a full-model negative proof. */
    static <K> MissingMaterialExpansion<K> sourceAlternative(GraphCompiler<K> compiler, GraphPlan<K> goals, Map<K, Long> stock,
            Set<K> external, Set<String> excluded, boolean force, boolean ignoreTargetStock, PlanningBudget budget,
            RefillProducerOrder<K> order, BigInteger production, Map<K, String> preferred) {
        var work = new MissingMaterialExpansion<>(compiler, goals, stock, external, excluded, force, ignoreTargetStock,
                budget, true, order, production);
        work.preferredSources = preferred;
        work.usedSourcePreferences = new HashSet<>();
        work.simpleSourcesOnly = true;
        return work;
    }
    static <K> MissingMaterialExpansion<K> jointAlternative(GraphCompiler<K> compiler, GraphPlan<K> goals, Map<K, Long> stock,
            Set<K> external, Set<String> excluded, boolean force, boolean ignoreTargetStock, PlanningBudget budget,
            RefillProducerOrder<K> order, BigInteger production, RefillPairCounts.Choice<K> choice) {
        var work = sourceAlternative(compiler, goals, stock, external, excluded, force, ignoreTargetStock, budget,
                order, production, Map.of(choice.key(), choice.first().id()));
        work.jointChoice = choice;
        return work;
    }
    static <K> boolean hasProducibleMissing(GraphCompiler<K> compiler, GraphPlan<K> plan) {
        // Only a cheap index lookup here. Source inspection belongs to the
        // budgeted continuation, including rejected/excluded alternatives.
        for (K key : plan.missingExact().keySet()) if (!compiler.producers(key).isEmpty()) return true;
        return false;
    }
    private java.util.function.Consumer<GraphPlan<K>> improvements;
    private GraphPlan<K> lastSelection;

    MissingMaterialExpansion<K> publishTo(java.util.function.Consumer<GraphPlan<K>> owner) {
        improvements = owner;
        return this;
    }

    boolean step() {
        try (var visit = service.enter(budget)) {
            return advanceExpansion();
        } finally {
            // A retained selection can change inside a child that is still
            // optimizing. Never build diagnostic option lists to observe it.
            if (improvements != null) {
                var selected = selection();
                if (selected != lastSelection && selected != null) {
                    lastSelection = selected;
                    improvements.accept(selected);
                }
            }
        }
    }

    private boolean advanceExpansion() {
        if (balance != null || balanced != null) return improveBill();
        if (boundarySearch != null && !boundarySearchDone) {
            if (!boundarySearch.step()) return false;
            result = boundarySearch.publication(); boundarySearchDone = true;
            return explainBoundary();
        }
        if (diagnostics != null) {
            if (!diagnostics.step()) return false;
            result = diagnostics.result(); diagnostics.close(); diagnostics = null; return true;
        }
        if (sourceSearch != null && !sourceSearchDone) {
            if (!sourceSearch.step()) return false;
            result = sourceSearch.result(); sourceSearchDone = true; return explainBoundary();
        }
        if (reallocation != null && !reallocationDone) {
            if (!reallocation.step()) return false;
            result = reallocation.result(); reallocationDone = true; return explainBoundary();
        }
        if (jointSearch != null && !jointSearchDone) {
            if (!jointSearch.step()) return false;
            result = jointSearch.result(); jointSearchDone = true; return explainBoundary();
        }
        if (cycleSearch != null) {
            if (!cycleSearch.step()) return false;
            result = cycleSearch.result();
            cycleSearch.close(); cycleSearch = null; return explainBoundary();
        }
        if (phase == Phase.PRUNE) {
            phase = Phase.DONE;
            // This terminal bill was complete before entering this pass. Do
            // not spend a mandatory work unit just to decline optional work.
            pruning = new RefillWordPruning<>(result, stock, external, forceCraft, ignoreTargetStock, budget,
                    budget.remainingWork() >= 512 ? pruningAllowance() : 0).startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded).graphMode(compiler.mode());
        }
        if (pruning != null) {
            if (!pruning.step()) return false;
            result = pruning.result(); pruning.close(); pruning = null; return searchCycles();
        }
        if (improvement != null) return improve();
        // Do not put a complete child slice after this pass's own operations.
        if (phase == Phase.RANK) {
            if (!order.step()) return false;
            if (annotateOnly) return explainBoundary();
            queueRequirements(); return false;
        }
        if (phase == Phase.PAIR) {
            if (!pair.step()) return false;
            var summary = pair.summary();
            if (summary == null) { pair.close(); pair = null; phase = Phase.SOURCE; return false; }
            BigInteger delta = targetDelta.add(summary.delta(original.target()));
            if (losesProtectedProduction(delta)) {
                pair.close(); pair = null; phase = Phase.SOURCE; return false;
            }
            BigInteger need = summary.required(expanding).max(required.getOrDefault(expanding, BigInteger.ZERO).subtract(summary.delta(expanding)));
            if (!restoringProduction() && deficit(expanding, need, delta)
                    .compareTo(deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta)) >= 0) {
                pair.close(); pair = null; phase = Phase.SOURCE; return false;
            }
            proposal = new Proposal(pair, delta); pair = null;
            keys = summary.delta().keySet().iterator(); outputSupport = true; phase = Phase.SUPPORT;
            return false;
        }
        if (phase == Phase.VERIFY) {
            if (!verification.step()) return false;
            if (!verifyStartup()) return phase == Phase.DONE;
            if (startupRepairPending || startupRepair != null) {
                if (sourceTrial != null) sourceTrial.variablePolicy();
                repairStartup();
                return false;
            }
            if (verification.verifiedDelta(candidate.target()).compareTo(BigInteger.valueOf(candidate.amount())) >= 0)
                candidate.markNetProductionVerified();
            candidate.retainNetPrefix(verification);
            result = candidate; phase = Phase.DONE;
            budget.note("missing_expansion", "backward_requirements; prefixes=" + prefix.size() + "; missing_keys=" + result.missingExact().size());
            if (!allowMixed && mixtureOpportunity && !result.feasible() && budget.remainingWork() >= 512) {
                // The ordinary expanded bill is already verified and remains
                // available at every optional-search/parent publication limit.
                verification.close(); verification = null;
                improvementStart = service.work();
                improvementWork = Math.min(budget.remainingWork() / 4,
                        Math.min(MIX_WORK_LIMIT, Math.max(512, Math.min(MIX_WORK_LIMIT, improvementStart) * 4)));
                retainedFailure = budget.failureDetail();
                // Rankings and source lists are complete and stock-independent.
                // This child has exactly the same roots/exclusions/compiler and
                // borrows them read-only; only the parent releases their charge.
                improvement = new MissingMaterialExpansion<>(compiler, original, stock, external, excluded, forceCraft, ignoreTargetStock, budget, true, order, targetProduction);
                return false;
            }
            return complete();
        }
        for (int i = 0; i < OPERATIONS_PER_STEP; i++) {
            budget.check();
            if (advance()) return true;
            if (phase == Phase.RANK || phase == Phase.PAIR || phase == Phase.VERIFY || pruning != null || cycleSearch != null ||
                    sourceSearch != null && !sourceSearchDone || reallocation != null && !reallocationDone ||
                    jointSearch != null && !jointSearchDone || boundarySearch != null && !boundarySearchDone || diagnostics != null) return false;
        }
        return false;
    }

    // A verified suffix can start a wide batch yet need only a single
    // round's reserve to restart. Supplying an unrelated input must not
    // turn every unit of that batch into a new final obligation. Both
    // direct ports and proposal support include zero-net returns.
    private void prefixPort(K key) {
        if (goalConstruction || !original.preserveSeeds() || !original.seeds().containsKey(key)) return;
        if (revisedLoans == null) revisedLoans = new HashSet<>();
        if (!revisedLoans.contains(key)) {
            reserve(96);
            revisedLoans.add(key);
        }
    }

    private boolean needsReturnCheck(K key) {
        return goalConstruction || !original.seeds().containsKey(key) || revisedLoans != null && revisedLoans.contains(key);
    }

    private boolean verifyStartup() {
        if (compiler.mode() == GraphMode.ACYCLIC || startupChecked || !candidate.preserveSeeds()) return true;
        if (!startupScanned) {
            // An indexed producer is necessary but not sufficient. Net
            // consumption needs the catalog guard. A returned working
            // balance needs a physical loop in this particular word.
            var summary = verification.summary();
            if (startupKeys == null) {
                K target = candidate.target();
                if (!summary.required().containsKey(target) &&
                        SeedStartupGuard.spendsAfterDelivery(summary, target, target, candidate.amount())) {
                    budget.check();
                    startupNeeded = !external.contains(target) && !compiler.producers(target).isEmpty();
                }
                startupKeys = summary.required().keySet().iterator();
            }
            for (int i = 0; i < 24 && startupKeys.hasNext(); i++) {
                budget.check();
                K key = startupKeys.next();
                if (external.contains(key) || compiler.producers(key).isEmpty()) continue;
                if (SeedStartupGuard.spendsAfterDelivery(summary, key, candidate.target(), candidate.amount()))
                    startupNeeded = true;
                if (circulation == null && needsReturnCheck(key) && SeedLoops.uncovered(summary, key, candidate.seeds()))
                    circulation = new SeedLoops.Word<>(candidate, budget);
            }
            if (startupKeys.hasNext()) return false;
            startupKeys = null;
            startupScanned = true;
            if (startupNeeded || circulation != null) return false;
        }
        if (circulation != null) {
            if (!circulation.step(verification.summary(), external)) return false;
            var returned = circulation.additional();
            if (!returned.isEmpty()) {
                var loans = new LinkedHashMap<K, Long>();
                for (var entry : returned.entrySet()) {
                    budget.check();
                    if (!needsReturnCheck(entry.getKey())) continue;
                    if (entry.getValue().bitLength() > 63 && goalConstruction) {
                        // Discard only this optional word. An interleaving
                        // may have a much smaller startup than grouped runs.
                        budget.note("missing_expansion", "declined_seed_capacity");
                        circulation.close();
                        circulation = null;
                        phase = Phase.DONE;
                        return false;
                    }
                    loans.put(entry.getKey(), CheckedAmounts.amount(entry.getValue()));
                }
                if (!loans.isEmpty()) retainLoans(loans);
            }
            circulation.close();
            circulation = null;
            if (!returned.isEmpty()) return false;
        }
        if (!startupNeeded) { startupChecked = true; return true; }
        if (!startupRepairAllowed && originalSummary != null && preservesStartupBoundary()) {
            // The exact suffix and all its seed obligations were checked by
            // our owner. A source prefix that cannot spend any produced key
            // and cannot reduce its funded final stock preserves that proof.
            startupChecked = true;
            return true;
        }
        if (startupGuard == null) {
            Collection<GraphRecipe<K>> available = compiler.verificationCatalog();
            if (!excluded.isEmpty()) {
                reserve(48L * available.size());
                var allowed = new ArrayList<GraphRecipe<K>>();
                for (var recipe : available) { budget.check(); if (!excluded.contains(recipe.id())) allowed.add(recipe); }
                available = allowed;
            }
            startupGuard = new SeedStartupGuard<>(available, verification.summary(), stock, candidate.seeds(), external,
                    candidate.target(), candidate.amount(), budget);
        }
        if (!startupGuard.step()) return false;
        startupChecked = true;
        boolean done = startupGuard.lost().isEmpty();
        if (!done) retainLoans(startupGuard.lost());
        startupGuard.close(); startupGuard = null;
        return done;
    }

    private void retainLoans(Map<K, Long> additional) {
        var summary = verification.summary();
        reserve(256L + 192L * (candidate.initialExact().size() + (long) candidate.seeds().size() + additional.size()));
        var seeds = new LinkedHashMap<>(candidate.seeds());
        var initial = new LinkedHashMap<>(candidate.initialExact());
        var missing = new LinkedHashMap<>(candidate.missingExact());
        boolean missingLoan = false;
        for (var entry : additional.entrySet()) {
            budget.check(); K key = entry.getKey(); seeds.merge(key, entry.getValue(), Math::max);
            BigInteger goal = BigInteger.valueOf(seeds.get(key));
            if (key.equals(candidate.target())) goal = goal.add(BigInteger.valueOf(candidate.amount()));
            BigInteger need = summary.required(key).max(goal.subtract(summary.delta(key)));
            initial.merge(key, need, BigInteger::max);
            BigInteger gap = missing(key, need);
            if (gap.signum() > 0) {
                missing.merge(key, gap, BigInteger::max);
                missingLoan = true;
            }
            if (startupRepairAllowed && gap.signum() > 0) {
                // Only reopen an already selected, directly productive
                // self-loop. General feedback remains the primary solver's
                // responsibility; this is one more ordinary source prefix.
                for (var producer : compiler.producers(key)) {
                    budget.check();
                    if (producer.inputs().getOrDefault(key, 0L) > 0 && gain(producer, key).signum() > 0 &&
                            !producer.batchSensitiveInputs() && !excluded.contains(producer.id()) &&
                            producer.equals(candidate.recipes().get(producer.id()))) {
                        reserve(64); startupRepairKeys.add(key); startupRepairPending = true; break;
                    }
                }
            }
        }
        candidate = new GraphPlan<>(candidate.target(), candidate.amount(), true, candidate.steps(), candidate.recipes(),
                initial, seeds, missing, missing.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL :
                missingLoan ? GraphPlan.Result.MISSING_SEED : candidate.result(),
                budget.nodes(), candidate.planningNanos()).withMissingSourcesFrom(candidate);
        var funded = candidate.fundedForVerification();
        verification.close();
        // Only the final seed obligation changed; prefix and production
        // geometry already have an exact fold. Gross output counts are not
        // consumed by refill publication and can dwarf a deep shared chain.
        verification = PlanVerification.refillFolded(funded, budget, candidate.steps(), summary);
    }

    private boolean preservesStartupBoundary() {
        var summary = verification.summary();
        // The original word is an immutable suffix: its entire key set also
        // occurs in this fold, including zero net deltas.
        for (var entry : summary.delta().entrySet()) {
            budget.check(); K key = entry.getKey();
            if (external.contains(key) || compiler.producers(key).isEmpty()) continue;
            if (entry.getValue().compareTo(originalSummary.delta(key)) < 0) return false;
            BigInteger have = PlanningInventory.exactAmount(stock, key);
            BigInteger before = have.max(original.initialExact().getOrDefault(key, BigInteger.ZERO)).add(originalSummary.delta(key));
            BigInteger after = have.max(candidate.initialExact().getOrDefault(key, BigInteger.ZERO)).add(entry.getValue());
            if (after.compareTo(before) < 0) return false;
        }
        return true;
    }

    /** Keep the verified seed loan until one bounded ordinary expansion has
     * actually replaced it. The child may validate more startup obligations,
     * but cannot recursively create another repair or invoke cyclic search. */
    private void repairStartup() {
        if (startupRepairPending) result = candidate;
        try {
            budget.checkpoint();
            if (startupRepairPending) {
                startupRepairPending = false;
                startupRepairStart = service.work();
                startupRepairWork = Math.min(Math.max(0, budget.remainingWork() - 512),
                        Math.min(65_536, Math.max(8192, 64L * candidate.recipes().size())));
                startupRepairFailure = budget.failureDetail();
                if (startupRepairWork < 512) return;
                startupRepair = new MissingMaterialExpansion<>(compiler, candidate, stock, external, excluded,
                        forceCraft, ignoreTargetStock, budget, true, order, BigInteger.ZERO);
                startupRepair.startupRepairAllowed = false;
                startupRepair.ordinaryFallback().refineSources(false).reuseSuffix(candidate, verification.summary());
            }
            if (service.work() - startupRepairStart >= startupRepairWork) { finishStartupRepair(false); return; }
            if (!startupRepair.step()) return;
            var repaired = startupRepair.result();
            if (repaired.feasible()) { finishStartupRepair(true); return; }
            boolean improved = false;
            for (K key : startupRepairKeys) {
                budget.check();
                improved |= repaired.missingExact().getOrDefault(key, BigInteger.ZERO)
                        .compareTo(candidate.missingExact().getOrDefault(key, BigInteger.ZERO)) < 0;
            }
            // Trading a newly found seed loan for raw supply is useful. A
            // different produced-material loan is not a completed repair.
            for (var entry : repaired.missingExact().entrySet()) {
                budget.check();
                if (service.work() - startupRepairStart >= startupRepairWork ||
                        !compiler.producers(entry.getKey()).isEmpty() && entry.getValue()
                                .compareTo(candidate.missingExact().getOrDefault(entry.getKey(), BigInteger.ZERO)) > 0) {
                    improved = false; break;
                }
            }
            finishStartupRepair(improved);
        } catch (PlanningBudget.Exhausted limit) {
            // Cancellation has its own exception and must propagate. Optional
            // quality work cannot discard the already verified safe boundary.
            startupRepairPending = false;
            if (startupRepairFailure != null) budget.failureDetail(startupRepairFailure);
            finishStartupRepair(false);
        }
    }

    private void finishStartupRepair(boolean accept) {
        if (startupRepair == null) return;
        if (accept) {
            result = candidate = startupRepair.result();
            startupRepair.releaseOriginalSummary();
            memory += startupRepair.takeResultCharge();
            verification.close(); verification = startupRepair.verification;
            startupRepair.verification = null;
        }
        startupRepair.close(); startupRepair = null;
        budget.note("fallback_seed_repair", (accept ? "accepted" : "retained_safe_boundary") +
                "; work=" + (service.work() - startupRepairStart));
    }
    private boolean advance() {
        switch (phase) {
            case START -> {
                if (checkOriginal) {
                    candidate = original;
                    var funded = GraphPlan.ownedRefill(original, original.steps(), original.recipes(), original.initialExact(), Map.of(),
                            GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, budget.nodes());
                    verification = originalSummary == null ? PlanVerification.refill(funded, budget) :
                            PlanVerification.refillFolded(funded, budget, original.steps(), originalSummary);
                    phase = Phase.VERIFY;
                    break;
                }
                reserve(256L + 128L * original.initialExact().size() + 96L * original.recipes().size());
                entries = original.initialExact().entrySet().iterator(); phase = Phase.REQUIREMENTS;
            }
            case REQUIREMENTS -> {
                if (entries.hasNext()) { var entry = entries.next(); required.put(entry.getKey(), entry.getValue()); }
                else { entries = null; bindings = original.recipes().entrySet().iterator(); phase = Phase.RECIPES; }
            }
            case RECIPES -> {
                if (bindings.hasNext()) { var entry = bindings.next(); bind(entry.getValue()); }
                else {
                    bindings = null;
                    if (order == null) {
                        order = new RefillProducerOrder<>(compiler, original.missingExact().keySet(), external, excluded, budget);
                    if (targetProduction.signum() > 0 && external.contains(original.target()))
                        order.manufacture(original.target());
                        phase = Phase.RANK;
                    } else queueRequirements();
                }
            }
            case QUEUE -> {
                if (keys.hasNext()) enqueue(keys.next());
                else { keys = null; phase = Phase.SELECT; }
            }
            case SELECT -> {
                if (pending.isEmpty()) {
                    if (prefix.isEmpty() && retainUnchanged) {
                        checkOriginal = true;
                        phase = Phase.START;
                        break;
                    }
                    if (prefix.isEmpty() && !original.preserveSeeds()) { result = original; return complete(); }
                    if (forceCraft && targetDelta.signum() < 0) {
                        // A private rank-crossing trial may reach a closed
                        // turnover. Its owner rejects insufficient production;
                        // do not publish the partially expanded word or abort
                        // the already verified incumbent.
                        if (simpleSourcesOnly) { result = original; phase = Phase.DONE; return true; }
                        if (!protectProductionCredit) {
                            // Material ranks may stop at a cycle boundary, but
                            // supplying target stock cannot repay production
                            // spent by this prefix. Allow one target-production
                            // repair across that rank, then forbid reopening
                            // its debt. Its new cyclic inputs remain real loans.
                            protectProductionCredit = true;
                            enqueue(original.target());
                            if (!pending.isEmpty()) break;
                        }
                        throw new IllegalStateException("Refill lost verified production credit");
                    }
                    steps = new ArrayList<>(); prefixIndex = prefix.size(); phase = Phase.STEPS;
                } else {
                    expanding = pending.remove(); queued.remove(expanding);
                    if (deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta).signum() == 0) break;
                    var node = order.get(expanding);
                    if (node == null || node.sources.isEmpty()) break;
                    if (sourceTrial != null) sourceTrial.readChoice(expanding);
                    if (simpleSourcesOnly && direct(node)) break;
                    sources = node.sources.iterator(); mayMix = false; mixing = false; partialOpportunity = false; pairTried = false; phase = Phase.SOURCE;
                    if (node.sources.size() == 2) {
                        var a = node.sources.get(0).recipe; var b = node.sources.get(1).recipe;
                        if (!a.id().equals(b.id()) && RefillBatchCounts.ordinary(a, expanding) && RefillBatchCounts.ordinary(b, expanding) &&
                                a.inputs().keySet().equals(b.inputs().keySet()) &&
                                (recipes.get(a.id()) == null || recipes.get(a.id()).equals(a)) &&
                                (recipes.get(b.id()) == null || recipes.get(b.id()).equals(b))) {
                            pair = RefillPairCounts.sameInput(new RefillPairCounts.Choice<>(expanding, a, b),
                                    deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta), budget);
                            phase = Phase.PAIR;
                        }
                    } else if (node.sources.size() > 2 && !node.cycle &&
                            !preferredSources.containsKey(expanding)) {
                        var gap = deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta);
                        if (refillInput != null) {
                            pair = new RefillStockCover<>(node, recipes, gap, refillInput, key ->
                                    external.contains(key) || forceCraft && key.equals(original.target()) ? BigInteger.ZERO :
                                            available(key).subtract(required.getOrDefault(key, BigInteger.ZERO)).max(BigInteger.ZERO), budget);
                        } else pair = RefillBatchMixture.create(node, recipes, gap, budget);
                        if (pair != null) {
                            // A smaller remaining share can change the mixed
                            // batch policy even with identical preferences.
                            if (sourceTrial != null) sourceTrial.variablePolicy();
                            phase = Phase.PAIR;
                        }
                    }
                }
            }
            case DIRECT -> { return applyDirect(); }
            case SOURCE -> {
                // Evaluate both counts before the funded-source early exit.
                // A plateau must not skip its old count's useful coproducts.
                if (plateauRuns != null) {
                    BigInteger runs = plateauRuns; plateauRuns = null; beginProposal(runs);
                } else if (allowMixed && !mixing && mayMix && (selected == null || !selected.funded) &&
                        (selected == null || selected.pair == null || !selected.pair.completeBatchCover()) && !sources.hasNext()) {
                    // Keep every whole-source proposal ahead of a partial one.
                    // In particular, a later fully funded source must still win.
                    // Complete covers already account for stock. Replacing a
                    // cover with a partial source would lose its allocation.
                    mixing = true; sources = order.get(expanding).sources.iterator();
                } else if (selected != null && selected.funded || !sources.hasNext()) {
                    if ((selected == null || !selected.funded) && !pairTried && jointChoice != null &&
                            expanding.equals(jointChoice.key()) && preferred(expanding, jointChoice.first())) {
                        pairTried = true;
                        var first = jointChoice.first(); var second = jointChoice.second();
                        if (!excluded.contains(first.id()) && !excluded.contains(second.id()) &&
                                (recipes.get(first.id()) == null || recipes.get(first.id()).equals(first)) &&
                                (recipes.get(second.id()) == null || recipes.get(second.id()).equals(second))) {
                            pair = new RefillPairCounts<>(jointChoice,
                                    key -> deficit(key, required.getOrDefault(key, BigInteger.ZERO), targetDelta), budget);
                            phase = Phase.PAIR; break;
                        }
                    }
                    mixtureOpportunity |= partialOpportunity && (selected == null || !selected.funded);
                    sources = null; source = null;
                    if (selected == null) phase = Phase.SELECT;
                    else {
                        reserve(160L + 128L * selected.ports());
                        targetDelta = selected.delta; entries = selected.needs.entrySet().iterator(); phase = Phase.APPLY;
                    }
                } else {
                    source = sources.next().recipe;
                    if (simpleSourcesOnly && source.batchSensitiveInputs()) break;
                    GraphRecipe<K> existing = recipes.get(source.id());
                    if (existing != null && !existing.equals(source)) break;
                    BigInteger count = CheckedAmounts.ceilDiv(deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta), gain(source, expanding));
                    if (mixing) {
                        if (count.compareTo(BigInteger.ONE) <= 0) break;
                        fundedRuns = count.subtract(BigInteger.ONE);
                        keys = source.inputs().keySet().iterator(); phase = Phase.FUNDING;
                    } else {
                        mayMix |= count.compareTo(BigInteger.ONE) > 0 && !stock.isEmpty() && order.get(expanding).sources.size() > 1;
                        BigInteger plateau = plateau(source, expanding, count);
                        plateauRuns = plateau.equals(count) ? null : plateau;
                        beginProposal(count);
                    }
                }
            }
            case FUNDING -> {
                if (fundedRuns.signum() > 0 && keys.hasNext()) {
                    K key = keys.next();
                    fundedRuns = limitFunding(key, fundedRuns, deficit(key, required.getOrDefault(key, BigInteger.ZERO), targetDelta));
                }
                if (fundedRuns.signum() == 0 || !keys.hasNext()) {
                    keys = null; phase = Phase.SOURCE;
                    BigInteger runs = fundedRuns; fundedRuns = null;
                    if (runs.signum() > 0) beginProposal(runs);
                }
            }
            case SUPPORT -> inspectSupport();
            case COMPARE -> compare();
            case APPLY -> {
                // Only a completely evaluated/compared proposal can mutate the
                // retained suffix. No other proposal runs during partial apply.
                if (entries.hasNext()) {
                    var entry = entries.next();
                    if (exceedsBill(entry.getKey(), entry.getValue())) return true;
                    prefixPort(entry.getKey());
                    if (entry.getValue().signum() == 0) required.remove(entry.getKey());
                    else required.put(entry.getKey(), entry.getValue());
                    enqueue(entry.getKey());
                } else {
                    if (selected.crossedCycle && !crossedCycle.contains(expanding)) {
                        reserve(64); crossedCycle.add(expanding);
                    }
                    if (preferred(expanding, selected.recipe)) {
                        reserve(64); usedSourcePreferences.add(expanding);
                    }
                    if (selected.pair != null) {
                        var sources = selected.pair.bindings();
                        // Preserve the two-recipe slice for wider groups.
                        for (int i = 0; i < 2 && selected.bindingAt < sources.size(); i++) {
                            var binding = sources.get(selected.bindingAt++);
                            bind(binding);
                        }
                        if (selected.bindingAt < sources.size()) break;
                        prefix.add(selected.pair.word());
                    } else {
                        bind(selected.recipe);
                        prefix.add(PlanStep.batch(selected.recipe.id(), selected.runs));
                    }
                    selected.close(); selected = null; entries = null; phase = Phase.SELECT;
                }
            }
            case STEPS -> {
                if (prefixIndex > 0) steps.add(prefix.get(--prefixIndex));
                else {
                    steps.add(original.steps()); deficits = new LinkedHashMap<>();
                    // The suffix may have needed a cycle seed that the new
                    // prefix now manufactures entirely from ordinary inputs.
                    terminalSeedReplacement = original.result() == GraphPlan.Result.MISSING_SEED &&
                            compiler.mode() == GraphMode.FULL && compiler.verificationProducerIndexAvailable();
                    entries = required.entrySet().iterator(); phase = Phase.DEFICITS;
                }
            }
            case DEFICITS -> {
                if (entries.hasNext()) {
                    var entry = entries.next(); BigInteger value = missing(entry.getKey(), entry.getValue());
                    if (value.signum() > 0) {
                        K key = entry.getKey();
                        // Prefix decisions are complete. Startup checks can
                        // only add inventory unless a bound, productive
                        // self-loop can be reopened by repairStartup().
                        if (sourceTrial != null && (!original.preserveSeeds() || !productiveReturn) &&
                                excessive(key, value)) return true;
                        deficits.put(key, value);
                        if (terminalSeedReplacement && (original.seeds().containsKey(key) || requestedSeeds.containsKey(key) ||
                                compiler.hasVerificationProducer(key))) terminalSeedReplacement = false;
                    }
                } else { entries = null; phase = Phase.PUBLISH; }
            }
            case PUBLISH -> {
                // These private builders are never mutated after transfer. The
                // public constructors still defensively copy caller collections.
                candidate = GraphPlan.ownedRefill(original, FrozenPlanSteps.owned(steps), recipes, required, deficits,
                        deficits.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL :
                                terminalSeedReplacement ? GraphPlan.Result.MISSING_INPUT :
                        original.feasible() ? GraphPlan.Result.INCOMPLETE_MODEL : original.result(), budget.nodes());
                var funded = GraphPlan.ownedRefill(candidate, candidate.steps(), candidate.recipes(), candidate.initialExact(), Map.of(),
                        GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, budget.nodes());
                // This owner proves net production or passes the word on for
                // a separate force proof. No one consumes gross output totals
                // here. Publish the replay before optional refinement can stop.
                if (startupRepairAllowed && service.work() < MIX_WORK_LIMIT / 4) releaseOriginalSummary();
                verification = originalSummary == null ? PlanVerification.refill(funded, budget) :
                        PlanVerification.refillFolded(funded, budget, original.steps(), originalSummary);
                phase = Phase.VERIFY;
            }
            case DONE -> { return true; }
            default -> throw new IllegalStateException("Child continuation must use its own slice");
        }
        return false;
    }
    private boolean complete() {
        if (verification == null) releaseOriginalSummary();
        phase = Phase.DONE;
        if (!allowMixed && !result.feasible() && budget.remainingWork() >= 512) {
            // Only the exact candidate just verified can lend its fold. This
            // parent keeps its charged verifier alive through the child's work.
            var known = verification != null && candidate == result ? verification.summary() : null;
            pruning = new RefillWordPruning<>(result, stock, external, forceCraft, ignoreTargetStock, budget, pruningAllowance(), known)
                    .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded).graphMode(compiler.mode());
            return false;
        }
        return searchCycles();
    }
    private boolean searchCycles() {
        if (compiler.mode() == GraphMode.ACYCLIC || !cycleSearchEnabled || cycleSearchTried || order == null || result.feasible() || budget.remainingWork() < 4096) return explainBoundary();
        cycleSearchTried = true;
        cycleSearch = new RefillSupplySearch<>(result, order, stock, external, forceCraft, ignoreTargetStock, budget).tradeoffs(compiler, excluded);
        return false;
    }
    private boolean explainBoundary() {
        if (allowMixed || result.feasible() || result.missingExact().isEmpty()) return true;
        if (sourceSearchEnabled && sourceSearch == null && result.alternatives().isEmpty() && budget.remainingWork() >= 512) {
            sourceSearch = new RefillSourceSearch<>(compiler, result, stock, external, excluded, forceCraft, ignoreTargetStock, budget);
            return false;
        }
        var diagnosticOrder = sourceSearch == null ? null : sourceSearch.completedOrder();
        if (sourceSearchEnabled && reallocation == null && sourceSearch != null && sourceSearch.mayReallocate() &&
                result.alternatives().isEmpty() && budget.remainingWork() >= 512) {
            reallocation = RefillSourceSearch.reallocate(compiler, result, stock, external, excluded,
                    forceCraft, ignoreTargetStock, budget, diagnosticOrder);
            return false;
        }
        if (reallocation != null && reallocation.completedOrder() != null) diagnosticOrder = reallocation.completedOrder();
        if (sourceSearchEnabled && jointSearch == null && sourceSearch != null &&
                (sourceSearch.mayJoint() || reallocation != null && reallocation.mayJoint()) &&
                result.alternatives().isEmpty() && budget.remainingWork() >= 512) {
            jointSearch = RefillSourceSearch.joint(compiler, result, stock, external, excluded,
                    forceCraft, ignoreTargetStock, budget, diagnosticOrder);
            return false;
        }
        if (jointSearch != null && jointSearch.completedOrder() != null) diagnosticOrder = jointSearch.completedOrder();
        // Only reopen integer quantities when the preceding source scan
        // actually found competing sources. A simple terminal deficit or a
        // long single-source chain gains nothing from another full tableau.
        if (!balanceTried && (jointSearch != null || sourceSearch != null && sourceSearch.mayMix()) &&
                compiler.mode() == GraphMode.FULL &&
                forceCraft && cycleSearchEnabled && sourceSearchEnabled && boundarySearchEnabled &&
                excluded.isEmpty() && budget.remainingWork() >= 4096 &&
                // BalanceTrial accepts only a strict componentwise decrease.
                // For a checked one-unit bill this means zero, already ruled
                // out. Source, seed and alternative searches remain separate.
                !(originalUnitMinimum && retainsTerminal(result))) {
            balanceTried = true;
            var available = purchaseStock();
            balance = new BalanceTrial<>(compiler, result.target(), result.amount(), available, external,
                    result.preserveSeeds(), true, budget, System.nanoTime());
            balance.improve(result, requestedSeeds);
            return false;
        }
        if (boundarySearchEnabled && sourceSearchEnabled && boundarySearch == null && budget.remainingWork() >= 4096 && hasProducibleMissing(compiler, result)) {
            boundarySearch = new RefillPlanningSearch<>(compiler, result, diagnosticOrder == null ? order : diagnosticOrder,
                    stock, external, excluded, forceCraft, ignoreTargetStock, budget).retainTrades(cycleSearchEnabled)
                    .requestedSeeds(requestedSeeds);
            return false;
        }
        if (diagnosticOrder == null) diagnosticOrder = order;
        if (diagnosticOrder == null) { result = terminalResult(result); return true; }
        // A search cut after handoff leaves the owner its checked archive.
        // Do not start a new display pass on that immutable result. An
        // already admitted diagnostic keeps its independent allowance.
        if (result == lastSelection && budget.remainingWork() == 0) return true;
        diagnostics = new RefillBoundaryDiagnostics<>(result, compiler, diagnosticOrder, budget);
        if (deferDiagnostics) {
            deferredOrder = diagnosticOrder;
            diagnostics.classifyOnly();
        }
        return false;
    }
    private long pruningAllowance() {
        return Math.min(budget.remainingWork() / 4,
                Math.min(MIX_WORK_LIMIT, Math.max(512, Math.min(MIX_WORK_LIMIT, service.work()) * 4)));
    }
    private void queueRequirements() {
        pending = new PriorityQueue<>(Comparator.<K>comparingInt(order::rank).reversed());
        keys = required.keySet().iterator(); phase = Phase.QUEUE;
    }
    private boolean improve() {
        try {
            budget.checkpoint();
            if (service.work() - improvementStart >= improvementWork) return finishImprovement(false);
            if (!comparingMixture) {
                if (improvement.step()) {
                    candidate = improvement.result();
                    if (candidate.feasible()) return finishImprovement(true);
                    keys = candidate.missingExact().keySet().iterator();
                    strict = candidate.missingExact().size() < result.missingExact().size(); comparingMixture = true;
                }
                return false;
            }
            // Compare the completed supply bills, not local slack: partially
            // funded choices can steal stock from a different unfinished path.
            for (int i = 0; i < OPERATIONS_PER_STEP; i++) {
                if (!keys.hasNext()) return finishImprovement(strict);
                budget.check(); K key = keys.next();
                int comparison = candidate.missingExact().get(key).compareTo(result.missingExact().getOrDefault(key, BigInteger.ZERO));
                if (comparison > 0) return finishImprovement(false);
                strict |= comparison < 0;
            }
            return false;
        } catch (PlanningBudget.Exhausted limit) {
            // Optional quality work cannot erase a completed preview. A real
            // cancellation remains exceptional and is never swallowed here.
            budget.failureDetail(retainedFailure);
            return finishImprovement(false);
        }
    }
    private boolean finishImprovement(boolean accept) {
        if (accept) result = candidate;
        improvement.close(); improvement = null; keys = null; candidate = result;
        budget.note("missing_mix", (accept ? "accepted" : "retained_original") + "; work=" + (service.work() - improvementStart));
        return complete();
    }
    /** A single producer outside a recursive component has no competing mixture
     * and all inputs are strictly lower. With disjoint ordinary ports, prepend
     * it directly. Every prefix and every port remains separately charged. */
    private boolean direct(RefillProducerOrder<K>.Node node) {
        if (node.sources.size() != 1 || node.cycle || node.rank <= 0 || preferredSources.containsKey(expanding))
            return false;
        var recipe = node.sources.get(0).recipe;
        if (recipe.hasInputReturns() || recipe.batchSensitiveInputs() || recipe.inputs().containsKey(original.target())) return false;
        var existing = recipes.get(recipe.id());
        if (existing != null && !existing.equals(recipe)) return false;
        directRuns = CheckedAmounts.ceilDiv(deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta),
                BigInteger.valueOf(recipe.outputs().get(expanding)));
        reserve(160L + 128L * ((long) recipe.inputs().size() + recipe.outputs().size()));
        Long credit = recipe.outputs().get(original.target());
        if (credit != null) targetDelta = targetDelta.add(BigInteger.valueOf(credit).multiply(directRuns));
        source = recipe;
        outputSupport = false;
        directPorts = recipe.inputs().entrySet().iterator();
        phase = Phase.DIRECT;
        return true;
    }

    private boolean applyDirect() {
        if (!directPorts.hasNext() && !outputSupport) {
            outputSupport = true;
            directPorts = source.outputs().entrySet().iterator();
        }
        if (!directPorts.hasNext()) {
            prefix.add(PlanStep.batch(source.id(), directRuns));
            bind(source);
            directRuns = null; directPorts = null;
            source = null; phase = Phase.SELECT;
            return false;
        }
        var port = directPorts.next();
        K key = port.getKey();
        prefixPort(key);
        var value = BigInteger.valueOf(port.getValue()).multiply(directRuns);
        var old = required.getOrDefault(key, BigInteger.ZERO);
        var need = outputSupport ? old.subtract(value) : old.add(value);
        if (!outputSupport && exceedsBill(key, need)) return true;
        if (need.signum() <= 0) required.remove(key);
        else {
            required.put(key, need);
            enqueue(key);
        }
        return false;
    }

    private void beginProposal(BigInteger runs) {
        BigInteger nextDelta = targetDelta.add(gain(source, original.target()).multiply(runs));
        if (losesProtectedProduction(nextDelta)) return;
        BigInteger old = deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta);
        if (!restoringProduction() && deficit(expanding, before(source, expanding, runs), nextDelta).compareTo(old) >= 0) return;
        proposal = new Proposal(source, runs, nextDelta);
        long bytes = 192L + 128L * ((long) source.inputs().size() + source.outputs().size());
        budget.reserve(bytes); proposal.bytes = bytes;
        keys = source.inputs().keySet().iterator(); outputSupport = false; phase = Phase.SUPPORT;
    }
    private void inspectSupport() {
        if (!keys.hasNext() && !outputSupport) {
            keys = proposal.recipe.outputs().keySet().iterator(); outputSupport = true;
        }
        if (!keys.hasNext()) { finishSupport(); return; }
        K input = keys.next();
        // Scan the ordered union without allocating an unbounded temporary set.
        if (proposal.pair != null || !outputSupport || !proposal.recipe.inputs().containsKey(input)) {
            BigInteger need = proposal.pair == null ? before(proposal.recipe, input, proposal.runs) :
                    proposal.pair.summary().required(input).max(required.getOrDefault(input, BigInteger.ZERO).subtract(proposal.pair.summary().delta(input)));
            proposal.needs.put(input, need);
            BigInteger previous = deficit(input, required.getOrDefault(input, BigInteger.ZERO), targetDelta);
            BigInteger next = deficit(input, need, proposal.delta);
            if (next.compareTo(previous) > 0) {
                proposal.funded = false;
                if (proposal.partialRuns != null && proposal.partialRuns.signum() > 0)
                    proposal.partialRuns = limitFunding(input, proposal.partialRuns, previous);
                // First-ready ranks can hide a deeper, cheaper derivation.
                // A private trial may cross that order once per preferred key.
                // After applying it, every later expansion of that key again
                // obeys the old rank guard. Finite preferences cannot turn a
                // cyclic choice into an endlessly renewable rank exception.
                if (order.rank(input) >= order.rank(expanding) && !preferred(expanding, proposal.recipe) && !restoringProduction()) {
                    var from = order.get(expanding); var to = order.get(input);
                    // A goal word may enter a cycle once along its selected
                    // producer, stopping at a genuine feedback boundary rather
                    // than buying its downstream output. Reopening an already
                    // crossed material is forbidden; no budget cutoff defines it.
                    if (!goalConstruction || from == null || to == null || !from.cycle ||
                            from.componentId != to.componentId || input.equals(expanding) ||
                            crossedCycle.contains(expanding) || crossedCycle.contains(input)) {
                        finishComparison(false); return;
                    }
                    proposal.crossedCycle = true;
                }
            }
        }
        // Iterator handoffs need no extra arithmetic/work unit or scheduler turn.
        if (!keys.hasNext() && !outputSupport) {
            keys = proposal.recipe.outputs().keySet().iterator(); outputSupport = true;
        }
        if (!keys.hasNext()) finishSupport();
    }
    private void finishSupport() {
        if (!allowMixed && !proposal.funded && proposal.partialRuns != null && proposal.partialRuns.signum() > 0 &&
                deficit(expanding, before(source, expanding, proposal.partialRuns), targetDelta.add(gain(source, original.target()).multiply(proposal.partialRuns)))
                        .compareTo(deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta)) < 0)
            partialOpportunity = true;
        boolean displacesCompleteTarget = selected != null && forceCraft && expanding.equals(original.target()) &&
                targetProduction.signum() > 0 && preferred(expanding, selected.recipe) &&
                selected.delta.compareTo(targetProduction) >= 0 && proposal.delta.compareTo(targetProduction) < 0 &&
                proposal.funded && !selected.funded;
        if (displacesCompleteTarget) preferredTargetPlateau = true;
        if (selected == null || proposal.funded && !selected.funded && !(preferCompleteTarget && displacesCompleteTarget)) finishComparison(true);
        else if (!selected.funded && proposal.pair != null && preferred(expanding, proposal.recipe)) finishComparison(true);
        else if (!selected.funded && preferred(expanding, proposal.recipe) != preferred(expanding, selected.recipe))
            finishComparison(preferred(expanding, proposal.recipe));
        else if (forceCraft && proposal.delta.compareTo(selected.delta) < 0) finishComparison(false);
        else {
            strict = false; comparingSelected = false;
            keys = proposal.needs.keySet().iterator(); phase = Phase.COMPARE;
        }
    }
    private void compare() {
        // Compare the full requirement vector and production credit, not a sum
        // of unlike missing items. Incomparable supplies retain source priority.
        if (!keys.hasNext() && !comparingSelected) {
            keys = selected.needs.keySet().iterator(); comparingSelected = true;
        }
        if (!keys.hasNext()) { finishComparison(strict); return; }
        K key = keys.next();
        if (!comparingSelected || !proposal.needs.containsKey(key)) {
            int comparison = proposal.need(key).compareTo(selected.need(key));
            if (comparison > 0) { finishComparison(false); return; }
            strict |= comparison < 0;
        }
        if (!keys.hasNext() && !comparingSelected) {
            keys = selected.needs.keySet().iterator(); comparingSelected = true;
        }
        if (!keys.hasNext()) finishComparison(strict);
    }
    private void finishComparison(boolean accept) {
        if (accept) {
            if (selected != null) selected.close();
            selected = proposal;
        } else proposal.close();
        proposal = null; keys = null; phase = Phase.SOURCE;
    }
    private boolean preferred(K key, GraphRecipe<K> recipe) {
        return recipe.id().equals(preferredSources.get(key)) && !usedSourcePreferences.contains(key);
    }
    private boolean restoringProduction() {
        return expanding.equals(original.target()) &&
                (protectProductionCredit && targetDelta.signum() < 0 || !simpleSourcesOnly && targetProduction.signum() > 0 && targetDelta.compareTo(targetProduction) < 0);
    }
    private boolean losesProtectedProduction(BigInteger next) {
        // A goal constructor has no suffix to preserve its delivery credit.
        // Once established, do not spend it around the same closed component
        // and repeatedly reopen the target. The remaining cycle input is a
        // real supply boundary; alternate executable cycles remain searchable.
        if (forceCraft && next.signum() < 0) {
            if (protectProductionCredit) return true;
            // Spending target stock for a final reserve requires a way to
            // replace it. Emission can fund inputs but cannot manufacture
            // the requested output. Only admitted net producers can repay.
            var target = order.get(original.target());
            if (target == null || target.sources.isEmpty()) return true;
        }
        return !simpleSourcesOnly && targetProduction.signum() > 0 &&
                targetDelta.compareTo(targetProduction) >= 0 && next.compareTo(targetProduction) < 0;
    }
    private void enqueue(K key) {
        var node = order.get(key);
        if (node != null && !node.sources.isEmpty() && deficit(key, required.getOrDefault(key, BigInteger.ZERO), targetDelta).signum() > 0 && queued.add(key))
            pending.add(key);
    }
    private BigInteger missing(K key, BigInteger need) {
        if (external.contains(key)) return BigInteger.ZERO;
        return need.subtract(available(key)).max(BigInteger.ZERO);
    }
    private BigInteger available(K key) {
        return ignoreTargetStock && original.target().equals(key) ? BigInteger.ZERO : PlanningInventory.exactAmount(stock, key);
    }
    private BigInteger deficit(K key, BigInteger need, BigInteger prefixDelta) {
        BigInteger value = missing(key, need);
        // A prefix may use target stock to prepare a cyclic input, but must
        // replace that consumption. Preserve the verified suffix's production
        // credit instead of treating existing finished goods as new crafting.
        return forceCraft && original.target().equals(key) ? value.max(targetProduction.subtract(prefixDelta)) : value;
    }
    private BigInteger gain(GraphRecipe<K> recipe, K key) {
        return BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L)).subtract(BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L)));
    }
    private BigInteger before(GraphRecipe<K> recipe, K key, BigInteger runs) {
        BigInteger delta = gain(recipe, key);
        BigInteger first = BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L))
                .add(delta.negate().max(BigInteger.ZERO).multiply(runs.subtract(BigInteger.ONE)));
        return first.max(required.getOrDefault(key, BigInteger.ZERO).subtract(delta.multiply(runs)));
    }
    /** Largest positive batch that introduces no additional supply deficit. */
    private BigInteger limitFunding(K key, BigInteger limit, BigInteger previous) {
        BigInteger delta = gain(source, key), loss = delta.negate();
        if (!external.contains(key)) {
            BigInteger ceiling = available(key).add(previous);
            BigInteger input = BigInteger.valueOf(source.inputs().getOrDefault(key, 0L));
            if (input.compareTo(ceiling) > 0) return BigInteger.ZERO;
            if (loss.signum() > 0) {
                limit = limit.min(ceiling.subtract(input).divide(loss).add(BigInteger.ONE))
                        .min(ceiling.subtract(required.getOrDefault(key, BigInteger.ZERO)).divide(loss));
            }
        }
        if (forceCraft && original.target().equals(key) && loss.signum() > 0)
            limit = limit.min(targetDelta.add(previous).subtract(targetProduction).divide(loss));
        return limit;
    }
    /** Keep the old count too: its extra firings may supply a useful coproduct. */
    private BigInteger plateau(GraphRecipe<K> recipe, K key, BigInteger old) {
        long input = recipe.inputs().getOrDefault(key, 0L);
        if (BigInteger.valueOf(input).compareTo(available(key)) <= 0) return old;
        BigInteger delta = gain(recipe, key);
        BigInteger gap = required.getOrDefault(key, BigInteger.ZERO).subtract(BigInteger.valueOf(input)).max(BigInteger.ZERO);
        BigInteger runs = CheckedAmounts.ceilDiv(gap, delta).max(BigInteger.ONE);
        if (forceCraft && original.target().equals(key))
            runs = runs.max(CheckedAmounts.ceilDiv(targetProduction.subtract(targetDelta).max(BigInteger.ZERO), delta));
        return runs;
    }

    private final class Proposal implements AutoCloseable {
        final GraphRecipe<K> recipe;
        final BigInteger runs, delta;
        final RefillCover<K> pair;
        final Map<K, BigInteger> needs = new LinkedHashMap<>();
        boolean funded = true, crossedCycle;
        int bindingAt;
        BigInteger partialRuns;
        long bytes;
        Proposal(GraphRecipe<K> recipe, BigInteger runs, BigInteger delta) {
            this.recipe = recipe; this.runs = runs; this.delta = delta; pair = null;
            if (!allowMixed && mayMix && runs.compareTo(BigInteger.ONE) > 0) partialRuns = runs.subtract(BigInteger.ONE);
        }
        Proposal(RefillCover<K> pair, BigInteger delta) {
            this.pair = pair; recipe = pair.bindings().get(0); runs = pair.firstCount(); this.delta = delta;
        }
        long ports() {
            if (pair == null) return (long) recipe.inputs().size() + recipe.outputs().size();
            if (pair.completeBatchCover()) return 2L * pair.bindings().size();
            long size = 0;
            for (var binding : pair.bindings()) size += binding.inputs().size() + binding.outputs().size();
            return size;
        }
        BigInteger need(K key) { return needs.getOrDefault(key, required.getOrDefault(key, BigInteger.ZERO)); }
        @Override public void close() { if (pair != null) pair.close(); budget.release(bytes); bytes = 0; }
    }

    GraphPlan<K> result() {
        // Labeling may already have completed the primary cycle while a
        // later alternative still owns the diagnostic continuation.
        return diagnostics == null ? selection() : diagnostics.result();
    }

    private GraphPlan<K> selection() {
        if (pruning != null) return pruning.result();
        if (boundarySearch != null && !boundarySearchDone) return boundarySearch.publication();
        if (sourceSearch != null && !sourceSearchDone) return sourceSearch.result();
        if (reallocation != null && !reallocationDone) return reallocation.result();
        if (jointSearch != null && !jointSearchDone) return jointSearch.result();
        return cycleSearch == null ? result : cycleSearch.result();
    }
    /** Re-ranking other producers does not invalidate a previously verified
     * terminal batch. Only its owner knows whether all physical checks ran. */
    boolean retainsTerminal(GraphPlan<K> plan) {
        return terminalOriginal && PlanRetention.sameWitness(original, plan) && PlanRetention.preview(plan);
    }

    boolean checkedOptions(GraphPlan<K> plan) {
        return boundarySearch != null && boundarySearch.checkedOptions(plan);
    }

    boolean productionVerifiedResult(GraphPlan<K> plan) {
        return plan != null && plan.netProductionVerified();
    }
    BigInteger prefixProduction() { return targetDelta; }
    boolean preferredTargetPlateau() { return preferredTargetPlateau; }
    MissingMaterialExpansion<K> preferCompleteTarget() { preferCompleteTarget = true; return this; }
    /** A parent retaining this completed alternative takes its conservative
     * builder charge; close still releases verifier/child scratch separately. */
    long takeResultCharge() {
        if (result == null) throw new IllegalStateException("No completed refill to retain");
        long charge = memory - originalSummaryBytes;
        memory = originalSummaryBytes;
        return charge;
    }
    boolean diagnosing() { return diagnostics != null; }
    private Map<K, Long> purchaseStock() {
        return ignoreTargetStock && stock.containsKey(result.target())
                ? PlanningInventory.withAmount(stock, result.target(), BigInteger.ZERO) : stock;
    }

    private boolean improveBill() {
        if (balance != null) {
            if (!balance.step()) return false;
            var replacement = balance.result();
            balance.close();
            balance = null;
            if (replacement == null) return explainBoundary();
            reserve(512L + 160L * (replacement.initialExact().size() + (long) replacement.recipes().size()));
            balanced = new RefillPublication<>(result, replacement, budget)
                    .recheck(new RefillWitnessCheck<>(compiler, purchaseStock(), external, requestedSeeds, excluded, true, budget));
            return false;
        }
        if (!balanced.step()) return false;
        result = balanced.result();
        balanced.close();
        balanced = null;
        return explainBoundary();
    }

    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }
    private void releaseOriginalSummary() {
        originalSummary = null;
        budget.release(originalSummaryBytes); memory -= originalSummaryBytes; originalSummaryBytes = 0;
    }

    @Override public void close() {
        if (startupRepair != null) startupRepair.close();
        startupRepair = null;
        if (circulation != null) { circulation.close(); circulation = null; }
        if (startupGuard != null) startupGuard.close();
        startupGuard = null;
        releaseOriginalSummary();
        if (diagnostics != null) { diagnostics.close(); diagnostics = null; }
        if (boundarySearch != null) { boundarySearch.close(); boundarySearch = null; }
        if (balanced != null) { balanced.close(); balanced = null; }
        if (balance != null) { balance.close(); balance = null; }
        if (pair != null) { pair.close(); pair = null; }
        if (jointSearch != null) { jointSearch.close(); jointSearch = null; }
        if (reallocation != null) { reallocation.close(); reallocation = null; }
        if (sourceSearch != null) { sourceSearch.close(); sourceSearch = null; }
        if (cycleSearch != null) { cycleSearch.close(); cycleSearch = null; }
        if (pruning != null) { pruning.close(); pruning = null; }
        if (improvement != null) { improvement.close(); improvement = null; }
        if (proposal != null) { proposal.close(); proposal = null; }
        if (selected != null) { selected.close(); selected = null; }
        keys = null; entries = null; bindings = null; sources = null; source = null; startupKeys = null;
        revisedLoans = null;
        directPorts = null;
        sourceTrial = null;
        if (order != null && !borrowedOrder) order.close();
        if (verification != null) verification.close();
        budget.release(memory); memory = 0;
    }
}
