// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Sparse, backwards construction of one funded prefix on fixed slot bindings.
 * Holds the original suffix and an immutable producer order. Emits a checked
 * word and open pricing opportunities. Does not launch further searches.
 */
final class CountPrefix<K> implements AutoCloseable {
    private enum Phase { START, REQUIREMENTS, RECIPES, RANK, QUEUE, SELECT, DIRECT, SOURCE, PAIR, FUNDING, SUPPORT, COMPARE, APPLY, DEFICITS, PUBLISH, VERIFY, DONE }
    private final GraphPlan<K> original;
    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean forceCraft, ignoreTargetStock;
    private final PlanningBudget budget;
    private final boolean allowMixed;
    private boolean borrowedOrder;
    private final BigInteger targetProduction;
    private final Map<K, BigInteger> required = new ReceiptAmounts<>();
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
    final Set<K> startupRepairKeys = new LinkedHashSet<>();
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
    private boolean partialOpportunity, mixtureOpportunity;
    private boolean pairTried, repair;
    private boolean firstRead, secondRead;
    boolean firstRead() { return firstRead; }
    boolean secondRead() { return secondRead; }
    private RefillPairCounts.Choice<K> jointChoice;
    private RefillCover<K> pair;
    private K refillInput, displaced;
    private CountSplitTrail splits;
    void distribute(CountSplitTrail trail) { splits = trail; }
    private void bind(GraphRecipe<K> recipe) {
        recipes.put(recipe.id(), recipe);
    }

    // For fixed stock, max(opening - stock, 0) is monotone. An
    // existing paid opening below this one covers its terminal price
    // too. Never use this for loan revisions, productive deficits or
    // an intermediate search guide. This is local to the proposed
    // order and says nothing about alternative orders of its counts.
    private Map<K, BigInteger> openingBound;
    private int covered;

    void openingBound(GraphPlan<K> verified) {
        if (!verified.preserveSeeds() && verified.seeds().isEmpty() && compiler.verificationProducerIndexAvailable())
            openingBound = verified.initialExact();
    }

    private boolean simpleSourcesOnly;
    private boolean choiceFork, alternate, pinned;
    private int firstPartial, nextPartial;
    private boolean protectProductionCredit;
    private boolean goalConstruction;
    private final Set<K> crossedCycle = new HashSet<>();
    private Map<K, GraphRecipe<K>> preferredSources = Map.of();
    private Set<K> usedSourcePreferences = Set.of();
    private Map<K, BigInteger> deficits;
    private boolean terminalSeedReplacement;
    private long memory;
    private BigInteger targetDelta = BigInteger.ZERO;
    private SequenceSummary<K> originalSummary;
    private long originalSummaryBytes;
    private Map<K, Long> requestedSeeds;

    CountPrefix(GraphCompiler<K> compiler, GraphPlan<K> original, Map<K, Long> stock,
                             Set<K> external, Set<String> excluded, boolean forceCraft, boolean ignoreTargetStock, PlanningBudget budget) {
        this(compiler, original, stock, external, excluded, forceCraft, ignoreTargetStock, budget, false, null, BigInteger.ZERO);
    }
    private CountPrefix(GraphCompiler<K> compiler, GraphPlan<K> original, Map<K, Long> stock,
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
            else { result = original; phase = Phase.DONE; }
        }
    }

    // In a price move, a new payment is a boundary of this trial. It may
    // be reduced by an already funded producer, never opened recursively
    // against fresh debt or shifted back to the coordinate being displaced.
    void displace(K previous) { displaced = previous; }

    CountPrefix<K> refillInput(K key) { refillInput = key; return this; }
    CountPrefix<K> requestedSeeds(Map<K, Long> seeds) { requestedSeeds = seeds; return this; }
    /** Only the same completed witness may lend its immutable suffix.
     * Prefix construction copies its bindings and refuses conflicting IDs.
     * Retained vectors have an optional reservation, owned by this expansion. */
    CountPrefix<K> reuseSuffix(GraphPlan<K> verified, SequenceSummary<K> summary) {
        if (verified != original || phase != Phase.START || summary == null || originalSummary != null) return this;
        long bytes = 256L + 128L * ((long) summary.required().size() + summary.delta().size() + summary.peak().size());
        if (!budget.tryReserveSpare(bytes)) return this;
        memory += bytes; originalSummaryBytes = bytes; originalSummary = summary;
        return this;
    }
    /** A funded empty word has no existing production credit. Forced fallback
     * goals must therefore establish the order's credit while adding a prefix;
     * ordinary refinement only preserves the credit of its verified suffix. */
    static <K> CountPrefix<K> fromGoals(GraphCompiler<K> compiler, GraphPlan<K> boundary, Map<K, Long> stock,
                                                     Set<K> external, Set<String> excluded, boolean force, PlanningBudget budget) {
        BigInteger production = force ? BigInteger.valueOf(boundary.amount()) : BigInteger.ZERO;
        var work = new CountPrefix<>(compiler, boundary, stock, external, excluded, force, false, budget, false, null, production);
        work.goalConstruction = true;
        return work;
    }

    /** The single goal-based entry point shared by main planning and ordinary fallback. */
    static <K> CountPrefix<K> fromRequest(GraphCompiler<K> compiler, K target, long amount,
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
            var result = fromGoals(compiler, boundary, stock, external, excluded, force, budget);
            result.memory += charge; charge = 0;
            return result;
        } finally { budget.release(charge); }
    }
    /** An alternative reuses complete support, without recursively
     * searching more cyclic prefixes or publishing a nested frontier. */
    static <K> CountPrefix<K> alternative(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> stock,
            Set<K> external, Set<String> excluded, boolean force, boolean ignoreTargetStock, PlanningBudget budget, RefillProducerOrder<K> order) {
        return new CountPrefix<>(compiler, plan, stock, external, excluded, force, ignoreTargetStock, budget, true, order, BigInteger.ZERO);
    }
    /** Candidate-local source preference; it never excludes the old sources or
     * turns failure of this restricted trial into a full-model negative proof. */
    static <K> CountPrefix<K> sourceAlternative(GraphCompiler<K> compiler, GraphPlan<K> goals, Map<K, Long> stock,
            Set<K> external, Set<String> excluded, boolean force, boolean ignoreTargetStock, PlanningBudget budget,
                                           RefillProducerOrder<K> order, BigInteger production, Map<K, GraphRecipe<K>> preferred) {
        var work = new CountPrefix<>(compiler, goals, stock, external, excluded, force, ignoreTargetStock,
                budget, true, order, production);
        work.preferredSources = preferred;
        work.usedSourcePreferences = new HashSet<>();
        work.simpleSourcesOnly = true;
        return work;
    }
    static <K> CountPrefix<K> jointAlternative(GraphCompiler<K> compiler, GraphPlan<K> goals, Map<K, Long> stock,
            Set<K> external, Set<String> excluded, boolean force, boolean ignoreTargetStock, PlanningBudget budget,
            RefillProducerOrder<K> order, BigInteger production, RefillPairCounts.Choice<K> choice) {
        var work = sourceAlternative(compiler, goals, stock, external, excluded, force, ignoreTargetStock, budget,
                order, production, Map.of(choice.key(), choice.first()));
        work.jointChoice = choice;
        return work;
    }
    static <K> boolean hasProducibleMissing(GraphCompiler<K> compiler, GraphPlan<K> plan) {
        // Only a cheap index lookup here. Source inspection belongs to the
        // budgeted continuation, including rejected/excluded alternatives.
        for (K key : plan.missingExact().keySet()) if (!compiler.producers(key).isEmpty()) return true;
        return false;
    }

    CountPrefix<K> mixture() {
        return new CountPrefix<>(compiler, original, stock, external, excluded, forceCraft, ignoreTargetStock,
                budget, true, order, targetProduction).requestedSeeds(requestedSeeds);
    }

    CountPrefix<K> restart() {
        var attempt = alternative(compiler, result, stock, external, excluded, forceCraft, ignoreTargetStock, budget, order);
        attempt.repair = true;
        return attempt.requestedSeeds(requestedSeeds).reuseSuffix(result, summary());
    }

    boolean pendingLoan() { return !startupRepairKeys.isEmpty(); }
    boolean mixtureOpportunity() { return mixtureOpportunity; }
    boolean terminalOriginal() { return terminalOriginal; }
    boolean goalConstruction() { return goalConstruction; }
    GraphPlan<K> suffix() { return original; }
    void borrow(RefillProducerOrder<K> index) {
        if (order != null) throw new IllegalStateException("Duplicate prefix index");
        order = index;
        borrowedOrder = true;
    }
    void retainUnchanged() {
        retainUnchanged = phase == Phase.START && !goalConstruction && !ignoreTargetStock && !allowMixed;
    }

    GraphPlan<K> result() { return result; }
    RefillProducerOrder<K> order() { return order; }
    SequenceSummary<K> summaryOf(GraphPlan<K> word) {
        return result != null && result.steps() == word.steps() && result.recipes() == word.recipes() ? summary() : null;
    }
    SequenceSummary<K> summary() {
        return verification != null && candidate == result && result != null ? verification.summary() : null;
    }

    boolean step() {
        budget.checkpoint();
        if (phase == Phase.DONE) return true;
        if (phase == Phase.RANK) {
            if (!order.step()) return false;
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
            if ((splits != null || displaced != null) && pair instanceof RefillBatchMixture<?>) sources = Collections.emptyIterator();
            proposal = new Proposal(pair, delta); pair = null;
            keys = summary.delta().keySet().iterator(); outputSupport = true; phase = Phase.SUPPORT;
            return false;
        }
        if (phase == Phase.VERIFY) {
            if (!verification.step()) return false;
            if (!verifyStartup()) return phase == Phase.DONE;
            if (verification.verifiedDelta(candidate.target()).compareTo(BigInteger.valueOf(candidate.amount())) >= 0)
                candidate.markNetProductionVerified();
            candidate.retainNetPrefix(verification);
            result = candidate; phase = Phase.DONE;
            return true;
        }
        do {
            budget.check();
            if (advance()) return true;
            if (phase == Phase.RANK || phase == Phase.PAIR || phase == Phase.VERIFY) return false;
        } while (budget.continueTurn());
        return false;
    }

    // The builder is in execution-reverse order. Include the suffix
    // once, at the first prepend. Publication transfers the frozen view.
    private void prepend(PlanStep step) {
        if (prefix.isEmpty() && !(original.steps() instanceof PlanStep.Sequence seq && seq.children().isEmpty()))
            prefix.add(original.steps());
        prefix.add(step);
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
            if (startupKeys.hasNext()) do {
                budget.check();
                K key = startupKeys.next();
                if (external.contains(key) || compiler.producers(key).isEmpty()) continue;
                if (SeedStartupGuard.spendsAfterDelivery(summary, key, candidate.target(), candidate.amount()))
                    startupNeeded = true;
                if (circulation == null && needsReturnCheck(key) && SeedLoops.uncovered(summary, key, candidate.seeds()))
                    circulation = new SeedLoops.Word<>(candidate, budget);
            } while (startupKeys.hasNext() && budget.continueTurn());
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
                    if (entry.getValue().bitLength() > 63) {
                        // Discard only this optional word. An interleaving
                        // may have a much smaller startup than grouped runs.
                        budget.note("missing_expansion", "declined_seed_capacity");
                        if (!goalConstruction) result = original;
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
        if (repair && originalSummary != null && preservesStartupBoundary()) {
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
            if (!repair && gap.signum() > 0) {
                // Only reopen an already selected, directly productive
                // self-loop. General feedback remains the primary solver's
                // responsibility; this is one more ordinary source prefix.
                for (var producer : compiler.producers(key)) {
                    budget.check();
                    if (producer.inputs().getOrDefault(key, 0L) > 0 && gain(producer, key).signum() > 0 &&
                            !producer.batchSensitiveInputs() && !excluded.contains(producer.id()) &&
                            producer.equals(candidate.recipes().get(producer.id()))) {
                        reserve(64); startupRepairKeys.add(key); break;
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
                entries = original.initialExact().entrySet().iterator();
                if (order != null) newQueue();
                phase = Phase.REQUIREMENTS;
            }
            case REQUIREMENTS -> {
                if (entries.hasNext()) {
                    var entry = entries.next();
                    required.put(entry.getKey(), entry.getValue());
                    if (order != null) enqueue(entry.getKey());
                }
                if (!entries.hasNext()) {
                    entries = null;
                    if (order != null && original.recipes().isEmpty()) phase = Phase.SELECT;
                    else { bindings = original.recipes().entrySet().iterator(); phase = Phase.RECIPES; }
                }
            }
            case RECIPES -> {
                if (bindings.hasNext()) bind(bindings.next().getValue());
                if (!bindings.hasNext()) {
                    bindings = null;
                    if (order == null) {
                        order = new RefillProducerOrder<>(compiler, original.missingExact().keySet(), external, excluded, budget);
                        if (targetProduction.signum() > 0 && external.contains(original.target()))
                            order.manufacture(original.target());
                        phase = Phase.RANK;
                    } else phase = Phase.SELECT;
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
                    if (prefix.isEmpty() && !original.preserveSeeds()) { result = original; phase = Phase.DONE; return true; }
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
                    deficits = new ReceiptAmounts<>();
                    // The suffix may have needed a cycle seed that the new
                    // prefix now manufactures entirely from ordinary inputs.
                    terminalSeedReplacement = original.result() == GraphPlan.Result.MISSING_SEED &&
                            compiler.mode() == GraphMode.FULL && compiler.verificationProducerIndexAvailable();
                    entries = required.entrySet().iterator(); phase = Phase.DEFICITS;
                } else {
                    expanding = pending.remove(); queued.remove(expanding);
                    if (!expanding.equals(original.target())) firstPartial = 0;
                    if (deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta).signum() == 0) break;
                    var node = order.get(expanding);
                    if (node == null || node.sources.isEmpty()) break;
                    if (simpleSourcesOnly && direct(node)) break;
                    sources = node.sources.iterator();
                    pinned = mayMix = mixing = partialOpportunity = pairTried = false;
                    phase = Phase.SOURCE;
                    // The ordinary pass evaluated the entire source list. A
                    // coordinate move has already picked its exact binding.
                    // Use the shared producer index, retaining the ordinary
                    // scan for repeated visits, cycles and joint covers.
                    var choice = preferredSources.get(expanding);
                    firstRead |= choice != null;
                    if (choice != null && !node.cycle && jointChoice == null &&
                            !usedSourcePreferences.contains(expanding) && order.binding(choice) != null) {
                        pinned = true;
                        sources = Collections.singleton(order.binding(choice)).iterator();
                } else if (splits != null && node.sources.size() > 1 && !crossedCycle.contains(expanding)) {
                        pair = new RefillBatchMixture<>(node, recipes,
                                deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta),
                                splits, budget);
                        phase = Phase.PAIR;
                    } else if (node.sources.size() == 2 && refillInput == null) {
                        var a = node.sources.get(0).recipe; var b = node.sources.get(1).recipe;
                        if (!a.id().equals(b.id()) && RefillBatchCounts.ordinary(a, expanding) && RefillBatchCounts.ordinary(b, expanding) &&
                                a.inputs().keySet().equals(b.inputs().keySet()) &&
                                (recipes.get(a.id()) == null || recipes.get(a.id()).equals(a)) &&
                                (recipes.get(b.id()) == null || recipes.get(b.id()).equals(b))) {
                            pair = RefillPairCounts.sameInput(new RefillPairCounts.Choice<>(expanding, a, b),
                                    deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta), budget);
                            phase = Phase.PAIR;
                        }
                    } else if (node.sources.size() >= 2 && !node.cycle &&
                            !preferredSources.containsKey(expanding)) {
                        var gap = deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta);
                        if (refillInput != null) {
                            pair = new RefillBatchMixture<>(node, recipes, gap, refillInput, key ->
                                    external.contains(key) || forceCraft && key.equals(original.target()) ? BigInteger.ZERO :
                                            available(key).subtract(required.getOrDefault(key, BigInteger.ZERO)).max(BigInteger.ZERO), budget);
                        } else pair = RefillBatchMixture.create(node, recipes, gap, budget);
                        if (pair != null) {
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
                    mixing = true;
                    // After a pure delivery lot the target gap only shrinks
                    // and free inputs cannot grow. Resume the partial pass
                    // only. A whole lot may now fit and is always retested.
                    nextPartial = simpleSourcesOnly && jointChoice == null && expanding.equals(original.target())
                            ? firstPartial : -1;
                    sources = order.get(expanding).sources.listIterator(Math.max(0, nextPartial));
                } else if (selected != null && selected.funded || !sources.hasNext()) {
                    if ((selected == null || !selected.funded) && !pairTried && jointChoice != null &&
                            expanding.equals(jointChoice.key()) && preferred(expanding, jointChoice.first())) {
                        secondRead = pairTried = true;
                        var first = jointChoice.first(); var second = jointChoice.second();
                        if (!excluded.contains(first.id()) && !excluded.contains(second.id()) &&
                                (recipes.get(first.id()) == null || recipes.get(first.id()).equals(first)) &&
                                (recipes.get(second.id()) == null || recipes.get(second.id()).equals(second))) {
                            pair = new RefillPairCounts<>(jointChoice,
                                    key -> deficit(key, required.getOrDefault(key, BigInteger.ZERO), targetDelta), budget);
                            phase = Phase.PAIR; break;
                        }
                    }
                    applySelected();
                } else {
                    source = sources.next().recipe;
                    if (mixing && nextPartial >= 0) {
                        if (source.outputs().size() != 1 || source.inputs().containsKey(expanding)) nextPartial = -1;
                        else nextPartial++;
                    }
                    if (simpleSourcesOnly && source.batchSensitiveInputs()) break;
                    GraphRecipe<K> existing = recipes.get(source.id());
                    if (existing != null && !existing.equals(source)) break;
                    BigInteger count = CheckedAmounts.ceilDiv(deficit(expanding, required.getOrDefault(expanding, BigInteger.ZERO), targetDelta), gain(source, expanding));
                    if (mixing) {
                        if (count.compareTo(BigInteger.ONE) <= 0) break;
                        fundedRuns = count.subtract(BigInteger.ONE);
                        keys = source.inputs().keySet().iterator(); phase = Phase.FUNDING;
                    } else {
                        // A bound source can also cover just the residual
                        // after a funded prefix. Keep the whole lot too.
                        mayMix |= (pinned || !preferred(expanding, source)) &&
                                count.compareTo(BigInteger.ONE) > 0 && order.get(expanding).sources.size() > 1;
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
                    prefixPort(entry.getKey());
                    if (entry.getValue().signum() == 0) required.remove(entry.getKey());
                    else required.put(entry.getKey(), entry.getValue());
                    enqueue(entry.getKey());
                }
                if (!entries.hasNext()) {
                    if (selected.crossedCycle && !crossedCycle.contains(expanding)) {
                        reserve(64); crossedCycle.add(expanding);
                    }
                    if (preferred(expanding, selected.recipe)) {
                        reserve(64); usedSourcePreferences.add(expanding);
                    }
                    if (selected.pair != null) {
                        var sources = selected.pair.bindings();
                        if (selected.bindingAt < sources.size()) bind(sources.get(selected.bindingAt++));
                        if (selected.bindingAt < sources.size()) break;
                        prepend(selected.pair.word());
                    } else {
                        bind(selected.recipe);
                        prepend(PlanStep.batch(selected.recipe.id(), selected.runs));
                    }
                    selected.close(); selected = null; entries = null; phase = Phase.SELECT;
                }
            }
            case DEFICITS -> {
                if (entries.hasNext()) {
                    var entry = entries.next(); BigInteger value = missing(entry.getKey(), entry.getValue());
                    if (openingBound != null) {
                        var previous = openingBound.get(entry.getKey());
                        if (previous != null && previous.compareTo(entry.getValue()) <= 0) covered++;
                        if (value.signum() > 0 && compiler.hasVerificationProducer(entry.getKey())) openingBound = null;
                    }
                    if (value.signum() > 0) {
                        K key = entry.getKey();
                        deficits.put(key, value);
                        if (terminalSeedReplacement && (original.seeds().containsKey(key) || requestedSeeds.containsKey(key) ||
                                compiler.hasVerificationProducer(key))) terminalSeedReplacement = false;
                    }
                }
                if (!entries.hasNext()) {
                    entries = null;
                    if (openingBound != null && covered == openingBound.size()) {
                        phase = Phase.DONE;
                        return true;
                    }
                    phase = Phase.PUBLISH;
                }
            }
            case PUBLISH -> {
                // These private builders are never mutated after transfer. The
                // public constructors still defensively copy caller collections.
                candidate = GraphPlan.ownedRefill(original,
                        prefix.isEmpty() ? original.steps() : FrozenPlanSteps.ownedReverse(prefix), recipes, required, deficits,
                        deficits.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL :
                                terminalSeedReplacement ? GraphPlan.Result.MISSING_INPUT :
                        original.feasible() ? GraphPlan.Result.INCOMPLETE_MODEL : original.result(), budget.nodes());
                var funded = GraphPlan.ownedRefill(candidate, candidate.steps(), candidate.recipes(), candidate.initialExact(), Map.of(),
                        GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, budget.nodes());
                verification = originalSummary == null ? PlanVerification.refill(funded, budget) :
                        PlanVerification.refillFolded(funded, budget, original.steps(), originalSummary);
                phase = Phase.VERIFY;
            }
            case DONE -> { return true; }
            default -> throw new IllegalStateException("Child continuation must use its own slice");
        }
        return false;
    }
    private void newQueue() {
        pending = new PriorityQueue<>(Comparator.<K>comparingInt(order::rank).reversed());
    }
    private void queueRequirements() {
        newQueue();
        keys = required.keySet().iterator(); phase = Phase.QUEUE;
    }
    /** A single producer outside a recursive component has no competing mixture
     * and all inputs are strictly lower. With disjoint ordinary ports, prepend
     * it directly. Every prefix and every port remains separately charged. */
    private boolean direct(RefillProducerOrder<K>.Node node) {
        if (node.sources.size() != 1 || node.cycle || node.rank <= 0 || preferredSources.containsKey(expanding))
            return false;
        var recipe = node.sources.get(0).recipe;
        if (recipe.hasInputReturns() || recipe.batchSensitiveInputs() || recipe.inputs().containsKey(original.target())) return false;
        if (displaced != null && (expanding.equals(refillInput) || recipe.inputs().containsKey(displaced))) return false;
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
            prepend(PlanStep.batch(source.id(), directRuns));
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
        var after = before(source, expanding, runs);
        boolean restoring = restoringProduction();
        if (!restoring && deficit(expanding, after, nextDelta).compareTo(old) >= 0) return;
        proposal = new Proposal(source, runs, nextDelta);
        long bytes = 192L + 128L * ((long) source.inputs().size() + source.outputs().size());
        budget.reserve(bytes); proposal.bytes = bytes;
        // We just priced the expanded port. For a production arc with
        // no other output its residual cannot introduce a new debt.
        if (!restoring && source.outputs().size() == 1 && !source.inputs().containsKey(expanding))
            proposal.output = after;
        keys = source.inputs().keySet().iterator(); outputSupport = false; phase = Phase.SUPPORT;
    }
    private void finishInputs() {
        outputSupport = true;
        if (proposal.output != null) proposal.needs.put(expanding, proposal.output);
        else keys = proposal.recipe.outputs().keySet().iterator();
    }
    private void inspectSupport() {
        if (!keys.hasNext() && !outputSupport) finishInputs();
        if (!keys.hasNext()) { finishSupport(); return; }
        K input = keys.next();
        // Scan the ordered union without allocating an unbounded temporary set.
        if (proposal.pair != null || !outputSupport || !proposal.recipe.inputs().containsKey(input)) {
            BigInteger need = proposal.pair == null ? before(proposal.recipe, input, proposal.runs) :
                    proposal.pair.summary().required(input).max(required.getOrDefault(input, BigInteger.ZERO).subtract(proposal.pair.summary().delta(input)));
            proposal.needs.put(input, need);
            BigInteger previous = deficit(input, required.getOrDefault(input, BigInteger.ZERO), targetDelta);
            BigInteger next = deficit(input, need, proposal.delta);
            // An unpreferred whole or partial proposal cannot win once
            // it both needs credit and loses a coordinate. The ordinary
            // pass still inspects all inputs for partial opportunities.
            if (allowMixed && selected != null && !selected.funded && proposal.pair == null &&
                    !preferred(expanding, proposal.recipe)) {
                proposal.losesMaterial |= need.compareTo(selected.need(input)) > 0;
                if (proposal.losesMaterial && (!proposal.funded || next.compareTo(previous) > 0)) {
                    finishComparison(false); return;
                }
            }
            if (next.compareTo(previous) > 0) {
                proposal.funded = false;
                if (displaced != null && (input.equals(displaced) || expanding.equals(refillInput))) {
                    finishComparison(false);
                    return;
                }
                if (proposal.partialRuns != null && proposal.partialRuns.signum() > 0)
                    proposal.partialRuns = limitFunding(input, proposal.partialRuns, previous);
                // First-ready ranks can hide a deeper, cheaper derivation.
                // A private trial may cross that order once per preferred key.
                // After applying it, every later expansion of that key again
                // obeys the old rank guard. Finite preferences cannot turn a
                // cyclic choice into an endlessly renewable rank exception.
                if (!(displaced != null && input.equals(refillInput)) && order.rank(input) >= order.rank(expanding) &&
                        !preferred(expanding, proposal.recipe) && !restoringProduction()) {
                    var from = order.get(expanding); var to = order.get(input);
                    // A goal word may enter a cycle once along its selected
                    // producer, stopping at a genuine feedback boundary rather
                    // than buying its downstream output. Reopening an already
                    // crossed material is forbidden; no budget cutoff defines it.
                    if ((!goalConstruction && splits == null) || from == null || to == null || !from.cycle ||
                            from.componentId != to.componentId || input.equals(expanding) ||
                            crossedCycle.contains(expanding) || crossedCycle.contains(input)) {
                        finishComparison(false); return;
                    }
                    proposal.crossedCycle = true;
                }
            }
        }
        // Iterator handoffs need no extra arithmetic/work unit or scheduler turn.
        if (!keys.hasNext() && !outputSupport) finishInputs();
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
        boolean stockSplit = pinned && mixing && selected != null && !selected.funded && proposal.funded;
        if (displacesCompleteTarget || stockSplit) {
            choiceFork = true;
            // This pass keeps the pinned whole lot. One funded split
            // establishes the fork. Its other arm scans from the start.
            if (stockSplit && !alternate) sources = Collections.emptyIterator();
            // Start with the bound lot for a split, the funded lot
            // for competing whole sources. Visit the opposite choice
            // once the first word has been offered to the archive.
            finishComparison(stockSplit ? alternate : !alternate);
        } else if (selected == null || proposal.funded && !selected.funded) finishComparison(true);
        else if (!selected.funded && proposal.pair != null && preferred(expanding, proposal.recipe)) finishComparison(true);
        else if (!selected.funded && preferred(expanding, proposal.recipe) != preferred(expanding, selected.recipe))
            finishComparison(preferred(expanding, proposal.recipe));
        // Output beyond the remaining delivery obligation is not protected
        // production. It cannot veto a cheaper, fully credited batch.
        else if (forceCraft && proposal.delta.compareTo(selected.delta.min(targetProduction)) < 0) finishComparison(false);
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
        proposal = null; keys = null;
        // Close the scan on the last comparison. Partial and paired
        // sources, and the other size of a plateau, remain live choices.
        if (plateauRuns == null && (selected != null && selected.funded ||
                !sources.hasNext() && jointChoice == null && !(allowMixed && !mixing && mayMix))) applySelected();
        else phase = Phase.SOURCE;
    }
    private void applySelected() {
        // A maximal funded partial either exhausts an input or leaves at
        // most one lot of that source. Neither permits another partial.
        firstPartial = mixing && nextPartial > 0 && selected != null && selected.funded &&
                selected.recipe == source ? nextPartial : 0;
        mixtureOpportunity |= partialOpportunity && (selected == null || !selected.funded);
        sources = null; source = null;
        if (selected == null) phase = Phase.SELECT;
        else {
            reserve(160L + 128L * selected.ports());
            targetDelta = selected.delta;
            entries = selected.needs.entrySet().iterator();
            phase = Phase.APPLY;
        }
    }
    private boolean preferred(K key, GraphRecipe<K> recipe) {
        return recipe == preferredSources.get(key) && !usedSourcePreferences.contains(key);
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
        boolean funded = true, crossedCycle, losesMaterial;
        int bindingAt;
        BigInteger partialRuns, output;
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
            if (pair.completeBatchCover()) return pair.summary().delta().size();
            long size = 0;
            for (var binding : pair.bindings()) size += binding.inputs().size() + binding.outputs().size();
            return size;
        }
        BigInteger need(K key) { return needs.getOrDefault(key, required.getOrDefault(key, BigInteger.ZERO)); }
        @Override public void close() { if (pair != null) pair.close(); budget.release(bytes); bytes = 0; }
    }

    BigInteger prefixProduction() { return targetDelta; }
    boolean choiceFork() { return choiceFork; }
    void alternate() { alternate = true; }
    /** A parent retaining this completed alternative takes its conservative
     * builder charge; close still releases verifier/child scratch separately. */
    long takeResultCharge() {
        if (result == null) throw new IllegalStateException("No completed refill to retain");
        long charge = memory - originalSummaryBytes;
        memory = originalSummaryBytes;
        return charge;
    }
    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }
    private void releaseOriginalSummary() {
        originalSummary = null;
        budget.release(originalSummaryBytes); memory -= originalSummaryBytes; originalSummaryBytes = 0;
    }

    @Override public void close() {
        if (circulation != null) { circulation.close(); circulation = null; }
        if (startupGuard != null) startupGuard.close();
        startupGuard = null;
        releaseOriginalSummary();
        if (pair != null) { pair.close(); pair = null; }
        if (proposal != null) { proposal.close(); proposal = null; }
        if (selected != null) { selected.close(); selected = null; }
        keys = null; entries = null; bindings = null; sources = null; source = null; startupKeys = null;
        revisedLoans = null;
        directPorts = null;
        if (order != null && !borrowedOrder) order.close();
        if (verification != null) verification.close();
        budget.release(memory); memory = 0;
    }
}
