// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Global source/order search for returned startup loans, with explicit optimality bounds. */
final class SeedOptimization<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private final PlanningBudget.Charges pricingCharges = new PlanningBudget.Charges();

    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> original;
    private GraphPlan<K> best, candidate, checkedBest;
    private final Map<K, Long> stock, mandatory;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force;
    private final PlanningBudget budget;
    private long work, stepStarted;
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final Deque<K> pending = new ArrayDeque<>();
    private final Set<K> discovered = new HashSet<>(), produced = new LinkedHashSet<>();
    private final SeedFunding<K> funding;
    private List<GraphRecipe<K>> allActions, alternatives;
    private ForceCraftProof<K> production;
    private final List<K> choices = new ArrayList<>();
    private List<K> quantityKeys;
    private final List<BackwardCoverability.Action<K>> macros = new ArrayList<>();
    private SummaryComputation<K> summarizing;
    private PlanCountComputation counting;
    private Map<String, GraphRecipe<K>> usedRecipes;
    private SeedLoops<K> loops;
    private long loopBytes;
    private SequenceSummary<K> summary;
    private BackwardCoverability<?> searching;
    private AnytimeQueue orders;
    private AnytimeQueue.Ticket fixed;
    private IncumbentOrder<K> reschedule;
    private boolean checkingOrder;
    private SeedOutput<K> output;
    private SeedStartupGuard<K> startup;
    private Map<K, Long> proposedSeeds;
    private PlanVerification<K> verifying;
    private PlanStep program;
    private boolean proposing;
    private PlanStep nextProposal;
    private SeedSupport<K> support;
    private final List<ExactLinearProgram.Constraint> supportRows = new ArrayList<>(); // search-only exclusions
    private final Map<BitSet, ExactLinearProgram.Constraint> supportCuts = new LinkedHashMap<>();
    private CountBoolean selecting;
    private CountDomainSearch learnedSelection;
    private CountHittingSet supportPricing;
    private boolean pricingDirty;
    private long supportPricingWork;
    private List<ExactLinearProgram.Constraint> selectionRows;
    private BitSet selected;
    private boolean enumerateSupports;
    private int supportPrunes;
    private int supportLowerBound;
    private int phase, cardinality, quantityIndex, trials, lowerBound;
    private int unresolvedCardinality = Integer.MAX_VALUE;
    private int[] combination;
    private boolean nextLevel, cardinalityProven, amountsProven = true, complete;
    private BigInteger low, high, middle;
    private Map<K, BigInteger> supplied;
    private long memory;
    private final boolean flexibleMaterials;
    private boolean hasTerminal, closureReady;

    // Opening material purchases only relax constraints on keys with no
    // producer. A changed word can change the loan domain too.
    boolean unchangedPurchaseDomain() {
        return closureReady && !hasTerminal && PlanRetention.sameWitness(original, best);
    }
    private final ReceiptOptions.Storage options;
    private final boolean ownsOptions;
    private final Set<K> purchased = new LinkedHashSet<>();
    private RefillFrontier<K> staging;

    SeedOptimization(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> stock, Map<K, Long> mandatory,
                     Set<K> external, Set<String> excluded, boolean force, PlanningBudget budget) {
        this(compiler, plan, stock, mandatory, external, excluded, force, budget, false);
    }

    SeedOptimization(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> stock, Map<K, Long> mandatory,
                     Set<K> external, Set<String> excluded, boolean force, PlanningBudget budget, boolean flexibleMaterials) {
        this(compiler, plan, stock, mandatory, external, excluded, force, budget, flexibleMaterials, null);
    }

    SeedOptimization(GraphCompiler<K> compiler, GraphPlan<K> plan, Map<K, Long> stock, Map<K, Long> mandatory,
                     Set<K> external, Set<String> excluded, boolean force, PlanningBudget budget,
                     boolean flexibleMaterials, ReceiptOptions.Storage options) {
        ownsOptions = options == null;
        this.options = ownsOptions ? new ReceiptOptions.Storage(budget) : options;
        this.compiler = compiler;
        this.flexibleMaterials = flexibleMaterials;
        original = best = plan;
        funding = new SeedFunding<>(plan, stock, mandatory, force, external.contains(plan.target()), budget);
        this.stock = stock;
        this.mandatory = mandatory;
        this.external = external;
        this.excluded = excluded;
        this.force = force;
        this.budget = budget;
        pending.add(plan.target());
        pending.addAll(mandatory.keySet());
        lowerBound = mandatory.size();
    }

    private java.util.function.Consumer<GraphPlan<K>> improvements;

    void publishTo(java.util.function.Consumer<GraphPlan<K>> owner) {
        improvements = owner;
    }

    private void improved() {
        if (improvements != null) improvements.accept(result());
    }

    void reuse(PlanVerification<K> verified) {
        if (phase != 0) throw new IllegalStateException("Seed search already started");
        summary = verified.checkedFold(original);
    }

    boolean step() {
        stepStarted = budget.threadTicks();
        try {
            return advance();
        } finally {
            work += charges.add(budget, stepStarted);
        }
    }

    private long usedWork() {
        return work + charges.pending(budget, stepStarted);
    }

    private boolean advance() {
        if (complete) return true;
        budget.check();
        switch (phase) {
            case 0 -> {
                if (!pending.isEmpty()) {
                    K key = pending.removeFirst();
                    if (!discovered.add(key)) return false;
                    boolean physicalSource = false;
                    for (var recipe : compiler.producers(key)) {
                        budget.check();
                        if (excluded.contains(recipe.id())) continue;
                        physicalSource = true;
                        if (recipes.containsKey(recipe.id())) continue;
                        if (recipe.batchSensitiveInputs()) return finish("batch_sensitive_configuration");
                        // Includes funding and type/quantity maps for
                        // input coordinates and the second action order.
                        long bytes = 208L + 256L * recipe.inputs().size() + 144L * recipe.outputs().size();
                        if (!budget.tryReserve(bytes)) return finish("memory");
                        memory += bytes;
                        recipes.put(recipe.id(), recipe);
                        pending.addAll(recipe.inputs().keySet());
                        produced.addAll(recipe.executionOutputs().keySet());
                        funding.observe(recipe);
                    }
                    // A logical return of a reusable input is a loan,
                    // not a physical producer. Even a terminal with a
                    // final reserve can buy a separate consumable unit.
                    if (!physicalSource && !external.contains(key) && !key.equals(original.target())) {
                        hasTerminal = true;
                        if (flexibleMaterials) purchased.add(key);
                    }
                } else if (funding.projected(compiler, recipes.size(), excluded, discovered, external)) {
                    allActions = List.copyOf(recipes.values());
                    if (!purchased.isEmpty() && funding.hasReaders())
                        allActions = debitFirst();
                    if (funding.needsOutput())
                        output = new SeedOutput<>(original.target(), original.amount(),
                                external.contains(original.target()), allActions, budget);
                    closureReady = true;
                    if (summary == null) summarizing = SummaryComputation.borrowed(original.steps(), original.recipes(), budget);
                    phase = 1;
                }
            }
            case 1 -> {
                if (output != null) {
                    if (!output.step()) return false;
                    if (!output.ready()) output = null;
                }
                if (summary == null) {
                    if (!summarizing.step()) return false;
                    summary = summarizing.result();
                }
                boolean covered = true;
                for (var entry : original.recipes().entrySet()) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    if (recipes.get(entry.getKey()) != entry.getValue()) { covered = false; break; }
                }
                if (covered) macros.add(new BackwardCoverability.Action<>(original.steps(), summary));
                summarizing = null;
                for (K key : produced) if (!external.contains(key) && !mandatory.containsKey(key))
                    if (!original.feasible() || stock.getOrDefault(key, 0L) > 0) choices.add(key);
                choices.sort(Comparator.comparing(key -> summary.required(key).signum() == 0));
                Map<K, BigInteger> base = funding.typeTrial();
                Map<K, BigInteger> loans = new LinkedHashMap<>();
                choices.forEach(key -> loans.put(key, funding.opening(key, ExactAmounts.LONG_MAX)));
                support = new SeedSupport<>(allActions, choices, base, loans, searchExternal(), mandatory.keySet(),
                        original.target(), original.amount(), force, budget);
                combination = new int[0];
                phase = 2;
                // A paid repeat may stop after the last delivery without
                // returning optional working stock. This does not require
                // financing an earlier launch with the requested output.
                boolean tail = original.feasible() && !funding.hasTargetInput() &&
                        original.steps() instanceof PlanStep.Repeat;
                boolean rotation = funding.pricesLaunch() && !original.seeds().containsKey(original.target()) &&
                        loans.containsKey(original.target());
                if (covered && (tail || rotation) && original.seeds().size() > mandatory.size() &&
                        summary.delta(original.target()).signum() > 0) {
                    var trials = new SeedRotation<>(original, stock, external, budget)
                            .propose(summary, funding, mandatory, (long) discovered.size() + produced.size());
                    if (trials != null) {
                        memory += trials.retainedBytes();
                        supplied = funding.typeTrial();
                        for (K key : choices) {
                            budget.check();
                            funding.allow(supplied, key, ExactAmounts.LONG_MAX);
                        }
                        proposing = true;
                        nextProposal = trials.reduced() == null ? null : trials.shifted();
                        inspect(trials.reduced() == null ? trials.shifted() : trials.reduced());
                    }
                }
            }
            case 2 -> {
                if (!cardinalityProven && priceSupports()) return false;
                if (supportLowerBound > cardinality) {
                    cardinality = supportLowerBound;
                    nextLevel = false;
                    combination = new int[cardinality];
                    for (int i = 0; i < cardinality; i++) combination[i] = i;
                }
                int bestFree = (int) best.seeds().keySet().stream().filter(key -> !mandatory.containsKey(key)).count();
                if (cardinality >= bestFree) {
                    cardinalityProven = unresolvedCardinality >= bestFree || supportLowerBound >= bestFree;
                    if (cardinalityProven) {
                        lowerBound = best.seeds().size();
                        improved();
                    }
                    quantityKeys = new ArrayList<>(best.seeds().keySet());
                    phase = 5;
                    return quantityKeys.isEmpty() && finish("searched");
                }
                if (nextLevel) {
                    nextLevel = false;
                    cardinality++;
                    if (unresolvedCardinality >= cardinality) lowerBound = mandatory.size() + cardinality;
                    combination = new int[cardinality];
                    for (int i = 0; i < combination.length; i++) combination[i] = i;
                    return false;
                }
                if (cardinality > 0 && !enumerateSupports) {
                    if (selecting == null && learnedSelection == null) {
                        var rows = new ArrayList<>(supportCuts.values());
                        rows.addAll(supportRows);
                        Map<Integer, BigInteger> positive = new LinkedHashMap<>(), negative = new LinkedHashMap<>();
                        for (int i = 0; i < choices.size(); i++) {
                            positive.put(i, BigInteger.ONE);
                            negative.put(i, BigInteger.ONE.negate());
                        }
                        rows.add(new ExactLinearProgram.Constraint(positive, BigInteger.valueOf(cardinality)));
                        rows.add(new ExactLinearProgram.Constraint(negative, BigInteger.valueOf(-cardinality)));
                        BigInteger[] lower = new BigInteger[choices.size()], upper = new BigInteger[choices.size()];
                        Arrays.fill(lower, BigInteger.ZERO);
                        Arrays.fill(upper, BigInteger.ONE);
                        selecting = new CountBoolean(rows, lower, upper, budget);
                        selectionRows = rows;
                    }
                    BigInteger[] witness;
                    boolean closed;
                    if (learnedSelection != null) {
                        if (!learnedSelection.step()) return false;
                        witness = learnedSelection.counts();
                        closed = learnedSelection.infeasible();
                        learnedSelection.close();
                        learnedSelection = null;
                    } else {
                        if (!selecting.step()) return false;
                        witness = selecting.counts();
                        closed = selecting.infeasible();
                        selecting.close();
                        selecting = null;
                        if (witness == null && !closed) {
                            BigInteger[] lower = new BigInteger[choices.size()], upper = new BigInteger[choices.size()];
                            Arrays.fill(lower, BigInteger.ZERO);
                            Arrays.fill(upper, BigInteger.ONE);
                            learnedSelection = new CountDomainSearch(selectionRows, lower, upper, budget);
                            return false;
                        }
                    }
                    selectionRows = null;
                    if (witness == null) {
                        if (closed) nextLevel = true;
                        else {
                            enumerateSupports = true;
                            combination = new int[cardinality];
                            for (int i = 0; i < cardinality; i++) combination[i] = i;
                        }
                        return false;
                    }
                    combination = java.util.stream.IntStream.range(0, witness.length).filter(i -> witness[i].signum() > 0).toArray();
                }
                selected = new BitSet();
                for (int i : combination) selected.set(i);
                BitSet cut = support.conflict(selected);
                if (cut != null) {
                    addSupportCut(cut);
                    supportPrunes++;
                    if (cardinality == 0 || enumerateSupports) advanceCombination();
                    return false;
                }
                supplied = funding.typeTrial();
                for (int i : combination) funding.allow(supplied, choices.get(i), ExactAmounts.LONG_MAX);
                if (cardinality == 0 || enumerateSupports) advanceCombination();
                if (funding.pricesLaunch() && funding.needsLoan(supplied, support)) {
                    requireAnotherSource();
                    supportPrunes++;
                    return false;
                }
                beginSearch();
            }
            case 3 -> {
                if (orders != null) {
                    var ticket = orders.select();
                    try (var turn = ticket.begin()) {
                        if (ticket == fixed) {
                            if (reschedule == null) {
                                var opening = funding.minimumOpening();
                                reschedule = new IncumbentOrder<>(original, opening, funding.goals(opening),
                                        external, compiler.mode(), budget);
                            }
                            if (!reschedule.step()) return false;
                            PlanStep word = reschedule.word();
                            closeOrder();
                            if (word != null) {
                                checkingOrder = true;
                                inspect(word);
                            }
                            return false;
                        }
                        if (!searching.step()) return false;
                        if (searching.result() == BackwardCoverability.Result.UNKNOWN) {
                            ticket.finish();
                            return false;
                        }
                    }
                } else if (!searching.step()) return false;
                var result = searching.result();
                if (result == BackwardCoverability.Result.WITNESS) {
                    inspect(searching.witness());
                } else if (quantityKeys == null) {
                    if (result != BackwardCoverability.Result.CLOSED) {
                        unresolvedCardinality = Math.min(unresolvedCardinality, cardinality);
                        excludeSupport();
                    } else {
                        // If the largest allowed loan in this support cannot
                        // work, neither can any subset. Every future solution
                        // must add at least one loan outside this support.
                        requireAnotherSource();
                    }
                    phase = 2;
                } else {
                    if (result == BackwardCoverability.Result.CLOSED) low = middle.add(BigInteger.ONE);
                    else {
                        amountsProven = false;
                        quantityIndex++;
                        low = high = null;
                    }
                    phase = 5;
                }
                if (result != BackwardCoverability.Result.WITNESS) closeSearch();
                if (phase == 5 && low != null && low.compareTo(high) >= 0) return nextQuantity();
            }
            case 4 -> {
                if (verifying != null) {
                    if (staging != null && !staging.step()) return false;
                    if (!verifying.step()) return false;
                    if (force && verifying.verifiedDelta(candidate.target()).compareTo(BigInteger.valueOf(candidate.amount())) < 0) {
                        if (production == null) production = new ForceCraftProof<>(candidate, verifying, mandatory, budget);
                        if (!production.step()) return false;
                        boolean accepted = production.proved();
                        production.close();
                        production = null;
                        if (!accepted) {
                            verifying.close();
                            verifying = null;
                            staging = null;
                            rejected();
                            return false;
                        }
                    }
                    boolean net = verifying.verifiedDelta(candidate.target()).compareTo(BigInteger.valueOf(candidate.amount())) >= 0;
                    if (net) candidate.markNetProductionVerified();
                    var joined = options.retain(best, staging.result());
                    staging = null;
                    boolean promoted = PlanRetention.sameWitness(joined, candidate);
                    if (promoted) {
                        if (net) joined.markNetProductionVerified();
                        checkedBest = joined;
                    }
                    closeSearch();
                    best = joined;
                    // A retained alternative proves nothing about the primary.
                    // Only a selected witness can shrink the quantity interval.
                    if (!promoted && !proposing) {
                        improved();
                        verifying.close();
                        verifying = null;
                        rejected();
                        return false;
                    }
                    if (quantityKeys != null) {
                        // Decreasing one coordinate can eliminate a DIFFERENT
                        // one. Admitted vectors are componentwise no larger.
                        if (quantityKeys.size() != best.seeds().size()) {
                            quantityKeys = new ArrayList<>(best.seeds().keySet());
                            quantityIndex = 0;
                            low = high = null;
                            cardinalityProven = lowerBound == best.seeds().size();
                            lowerBound = Math.min(lowerBound, best.seeds().size());
                            amountsProven = true;
                        } else high = BigInteger.valueOf(best.seeds().get(quantityKeys.get(quantityIndex)));
                    }
                    improved();
                    verifying.close();
                    verifying = null;
                    if (proposing && anotherProposal()) return false;
                    phase = quantityKeys == null ? 2 : 5;
                    if (phase == 5 && quantityKeys.isEmpty()) return finish("searched");
                    if (phase == 5 && low != null && low.compareTo(high) >= 0) return nextQuantity();
                    return false;
                }
                if (counting != null) {
                    if (!counting.step(budget)) return false;
                    usedRecipes = new LinkedHashMap<>();
                    loops = new SeedLoops<>();
                    for (var entry : counting.result().entrySet()) {
                        budget.operation(PlanningBudget.Operation.SCAN, 0);
                        if (entry.getValue().signum() <= 0) continue;
                        var row = recipes.get(entry.getKey());
                        usedRecipes.put(entry.getKey(), row);
                        long bytes = SeedLoops.indexBytes(row);
                        if (!budget.tryReserveSpare(bytes)) {
                            // The physical check takes precedence over
                            // a speculative second relaxed witness.
                            closeSearch();
                            if (!budget.tryReserveSpare(bytes)) return finish("memory");
                        }
                        loopBytes += bytes;
                        loops.include(row);
                    }
                    counting = null;
                    return false;
                }
                if (startup == null) {
                    if (!summarizing.step()) return false;
                    var fold = summarizing.result();
                    if (!loops.inspect(fold, mandatory, external, budget)) return false;
                    proposedSeeds = seedTerms(fold);
                    releaseLoops();
                    if (proposedSeeds == null) {
                        summarizing = null;
                        rejected();
                        return false;
                    }
                    startup = new SeedStartupGuard<>(compiler.verificationCatalog(), excluded, fold, stock,
                            proposedSeeds, external, original.target(), original.amount(), budget);
                }
                if (!startup.step()) return false;
                var fold = summarizing.result();
                startup.lost().forEach((key, amount) -> proposedSeeds.merge(key, amount, Math::max));
                startup.close();
                startup = null;
                candidate = assemble(fold, proposedSeeds);
                proposedSeeds = null;
                summarizing = null;
                if (candidate == null) {
                    rejected();
                } else {
                    // A well-funded net-production candidate no
                    // longer needs an alternative for a gross check.
                    if (!force || fold.delta(candidate.target()).compareTo(BigInteger.valueOf(candidate.amount())) >= 0)
                        closeSearch();
                    // Rotating the same counts may exchange one loan for
                    // another, or spend a different material. Compare such
                    // alternatives on their own stock and bill coordinates.
                    boolean improvedSupport = candidate.seeds().size() < original.seeds().size() &&
                            candidate.seeds().size() <= best.seeds().size();
                    staging = proposing && !improvedSupport ? RefillFrontier.trade(best, candidate, budget) :
                            RefillFrontier.seed(best, candidate, budget);
                    verifying = PlanVerification.delivery(candidate.fundedForVerification(), budget, force);
                }
            }
            case 5 -> {
                if (quantityIndex == quantityKeys.size()) return finish("searched");
                K key = quantityKeys.get(quantityIndex);
                if (low == null) {
                    // Zero is a real alternative for an optional seed. If a
                    // smaller support was previously undecided, skipping zero
                    // would falsely certify a Pareto-minimal quantity vector.
                    low = BigInteger.valueOf(mandatory.getOrDefault(key, 0L));
                    high = BigInteger.valueOf(best.seeds().get(key));
                    if (cardinalityProven) low = low.max(BigInteger.ONE);
                    if (low.compareTo(high) < 0 && key.equals(original.target()) && funding.pricesLaunch()) {
                        var floor = funding.launchMinimum(quantityOpening(key, high), support);
                        if (floor.compareTo(high) <= 0) low = low.max(floor);
                    }
                    // If even the immediate predecessor cannot unlock a
                    // gain in the optimistic closure, no smaller cap can.
                    if (low.compareTo(high) < 0 && !key.equals(original.target())
                            && support.blocked(quantityOpening(key, high.subtract(BigInteger.ONE))))
                        return nextQuantity();
                }
                if (low.compareTo(high) >= 0) return nextQuantity();
                middle = low.add(high).shiftRight(1);
                supplied = quantityOpening(key, middle);
                beginSearch();
            }
            default -> throw new IllegalStateException("Invalid seed optimization phase");
        }
        return false;
    }

    // Only for a support proved insufficient even with its largest
    // allowed loans. Trial rejection and exhaustion do not justify a cut.
    private void requireAnotherSource() {
        var outside = new BitSet();
        outside.set(0, choices.size());
        outside.andNot(selected);
        addSupportCut(outside);
    }

    private Map<K, BigInteger> quantityOpening(K key, BigInteger cap) {
        var opening = funding.start();
        best.seeds().forEach((seed, value) ->
                funding.allow(opening, seed, seed.equals(key) ? cap : BigInteger.valueOf(value)));
        return opening;
    }

    private boolean nextQuantity() {
        // Commit the final closed interval before asking for another grant.
        low = high = null;
        return ++quantityIndex == quantityKeys.size() && finish("searched");
    }

    private void closeOrder() {
        if (reschedule != null) reschedule.close();
        reschedule = null;
        fixed = null;
        orders = null;
    }

    private void closeSearch() {
        closeOrder();
        checkingOrder = false;
        if (searching != null) searching.close();
        searching = null;
    }

    private void inspect(PlanStep word) {
        program = word;
        counting = new PlanCountComputation(word);
        summarizing = SummaryComputation.borrowed(word, recipes, budget);
        phase = 4;
    }

    // A failed rewrite cannot close a support trial. A checked tail
    // remains in the frontier when the second word changes the bill.
    private boolean anotherProposal() {
        if (nextProposal != null && !best.feasible()) {
            inspect(nextProposal);
            nextProposal = null;
            return true;
        }
        nextProposal = null;
        proposing = false;
        return false;
    }

    private void rejected() {
        if (checkingOrder) {
            checkingOrder = false;
            phase = 3;
            return;
        }
        if (proposing) {
            if (!anotherProposal()) phase = 2;
            return;
        }
        if (searching != null && searching.resumeAfterRejection()) {
            phase = 3;
            return;
        }
        closeSearch();
        if (quantityKeys == null) {
            unresolvedCardinality = Math.min(unresolvedCardinality, cardinality);
            excludeSupport();
            phase = 2;
        } else {
            amountsProven = false;
            quantityIndex++;
            low = high = null;
            phase = 5;
        }
    }

    private void beginSearch() {
        funding.restrictCollateral(supplied, support);
        if (quantityKeys == null) budget.note("seed_trial", "types=" + cardinality + "; selected=" + funding.selected());
        boolean displaced = funding.displacesIncumbent(purchased);
        var actions = displaced ? alternativeFirst() : allActions;
        var goals = funding.goals(supplied);
        searching = output != null
                ? output.search(actions, supplied, goals, searchExternal())
                : new BackwardCoverability<>(actions, supplied, goals, searchExternal(),
                        displaced ? List.of() : macros, budget);
        searching.retainFrontier(displaced ? funding::restrictedReturn : null);
        // Rescheduling the same counts may avoid a displaced loan. Its
        // failure never closes a support or a quantity bound.
        if (quantityKeys == null && !macros.isEmpty() && !funding.allowed(original.seeds())) {
            orders = new AnytimeQueue(budget);
            fixed = orders.add("retained counts");
            orders.add("all counts");
        }
        trials++;
        phase = 3;
    }

    private List<GraphRecipe<K>> debitFirst() {
        var rows = new ArrayList<GraphRecipe<K>>(allActions.size());
        var held = new ArrayList<GraphRecipe<K>>();
        for (var recipe : allActions) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (recipe.reusableInputs().keySet().stream().anyMatch(purchased::contains)) held.add(recipe);
            else rows.add(recipe);
        }
        rows.addAll(held);
        return rows;
    }

    // A rejected macro alone could consume the first search receipt.
    // Try other sources first only when the optimistic marking allows the
    // old loan even though the trial does not. Keep every physical row.
    private List<GraphRecipe<K>> alternativeFirst() {
        if (alternatives != null) return alternatives;
        var rows = new ArrayList<GraphRecipe<K>>(allActions.size());
        for (var recipe : allActions) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (!original.recipes().containsKey(recipe.id())) rows.add(recipe);
        }
        for (var recipe : allActions) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (original.recipes().containsKey(recipe.id())) rows.add(recipe);
        }
        return alternatives = rows;
    }

    private void advanceCombination() {
        int i = combination.length - 1;
        while (i >= 0 && combination[i] == choices.size() - combination.length + i) i--;
        if (i < 0) {
            nextLevel = true;
            return;
        }
        combination[i]++;
        for (int j = i + 1; j < combination.length; j++) combination[j] = combination[j - 1] + 1;
    }

    private void supportBound(int count) {
        if (count <= supportLowerBound) return;
        supportLowerBound = count;
        lowerBound = Math.max(lowerBound, mandatory.size() + count);
        if (!cardinalityProven && mandatory.size() + count == best.seeds().size()) {
            cardinalityProven = true;
            improved();
        }
    }

    // Compare in the immutable original choice order. A necessary clause
    // S subsumes every T containing S, independently of the trial support.
    private boolean subset(BitSet small, BitSet large) {
        if (small.length() > large.length()) return false;
        budget.operations(PlanningBudget.Operation.SCAN, 0, (int) ((small.length() + 63L) / 64));
        for (int bit = small.nextSetBit(0); bit >= 0; bit = small.nextSetBit(bit + 1)) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (!large.get(bit)) return false;
        }
        return true;
    }

    private long supportBytes(BitSet cut, int size) {
        return 192L + 96L * size + 8L * ((cut.length() + 63L) / 64);
    }

    private void addSupportCut(BitSet cut) {
        if (supportCuts.containsKey(cut)) return;
        // A nonempty verified cut already requires one optional seed type.
        // Archiving it to avoid revisiting other combinations is secondary.
        if (!cut.isEmpty()) supportBound(1);
        // Maintain only inclusion-minimal necessary clauses. A new strict
        // subset replaces previous rows even when the size is unchanged.
        // A previously published bound remains true. No active selector
        // uses these rows while accepting a support explanation.
        int size = cut.cardinality();
        long bytes = supportBytes(cut, size);
        for (var it = supportCuts.entrySet().iterator(); it.hasNext(); ) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            var row = it.next();
            int n = row.getValue().terms().size();
            if (n < size && subset(row.getKey(), cut)) return;
            if (n > size && subset(cut, row.getKey())) {
                bytes -= supportBytes(row.getKey(), n);
                it.remove();
            }
        }
        // A strict subset fits in the released space of any removed row.
        if (bytes > 0) budget.reserve(bytes);
        else budget.release(-bytes);
        memory += bytes;
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        for (int i = cut.nextSetBit(0); i >= 0; i = cut.nextSetBit(i + 1)) terms.put(i, BigInteger.ONE.negate());
        supportCuts.put(cut.get(0, cut.length()), new ExactLinearProgram.Constraint(terms, BigInteger.ONE.negate()));
        // Pairwise disjoint necessary supports demand distinct seed types.
        // This is a checked lower bound, not an estimate from a failed search.
        BitSet occupied = new BitSet();
        int packed = 0, common = -1;
        for (var clause : supportCuts.keySet().stream().sorted(Comparator.comparingInt(BitSet::cardinality)).toList()) {
            budget.check();
            if (packed == 0) common = clause.nextSetBit(0);
            else if (common >= 0 && !clause.get(common)) common = -1;
            if (!clause.isEmpty() && !clause.intersects(occupied)) {
                occupied.or(clause);
                supportBound(++packed);
            }
        }
        // A common selector already meets every pricing row at unit cost.
        pricingDirty = common < 0;
    }

    /**
     * Strengthen the seed-type lower bound using only PROVED necessary
     * supports. Search-only exclusions from UNKNOWN trials never enter this
     * master, and its solution is not an executable seed plan.
     */
    private boolean priceSupports() {
        if (supportPricing == null) {
            // Disjoint packing is exact for one or two supports.
            if (supportCuts.size() < 3 || !pricingDirty) return false;
            pricingDirty = false;
            long before = budget.threadTicks();
            try {
                supportPricing = CountHittingSet.unitCosts(List.copyOf(supportCuts.keySet()), choices.size(), budget);
                if (supportPricing == null) return false;
            } finally {
                supportPricingWork += pricingCharges.add(budget, before);
            }
        }
        long before = budget.threadTicks();
        try {
            if (!supportPricing.step()) return true;
            supportBound(supportPricing.lowerBound().intValueExact());
            supportPricing.close();
            supportPricing = null;
            return false;
        } finally {
            supportPricingWork += pricingCharges.add(budget, before);
        }
    }

    private void excludeSupport() {
        // Search-only blocking of an unresolved trial. The unresolved
        // cardinality remains visible, so master exhaustion cannot certify it.
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        for (int i = 0; i < choices.size(); i++) terms.put(i, selected.get(i) ? BigInteger.ONE : BigInteger.ONE.negate());
        supportRows.add(new ExactLinearProgram.Constraint(terms, BigInteger.valueOf(selected.cardinality() - 1L)));
        long bytes = 192L + 96L * terms.size();
        budget.reserve(bytes);
        memory += bytes;
    }

    private Map<K, Long> seedTerms(SequenceSummary<K> value) {
        if (force && value.delta(original.target()).signum() <= 0) return null;
        Map<K, Long> seeds = new LinkedHashMap<>(mandatory);
        for (K key : value.keys()) if (!external.contains(key) && value.required(key).signum() > 0) {
            if (!funding.canSpend(key) && !purchased.contains(key) && value.delta(key).signum() < 0) return null;
            var amount = loops.additional().get(key);
            if (amount == null) {
                if (purchased.contains(key) || funding.repaid(key, value.required(key), value.delta(key))) continue;
                amount = funding.unfundedPrefix(key, value.required(key));
            }
            if (amount.compareTo(ExactAmounts.LONG_MAX) > 0) return null;
            if (amount.signum() > 0) seeds.merge(key, amount.longValueExact(), Math::max);
        }
        return seeds;
    }

    private GraphPlan<K> assemble(SequenceSummary<K> value, Map<K, Long> seeds) {
        // The relaxed marking may let a raw item act as an unselected
        // catalyst. Reject the witness, never close that trial as a proof.
        if (!funding.allowed(seeds)) return null;
        Map<K, BigInteger> initial = new LinkedHashMap<>(), missing = new LinkedHashMap<>();
        Set<K> keys = value.keys();
        keys.addAll(seeds.keySet());
        keys.add(original.target());
        for (K key : keys) {
            budget.check();
            BigInteger goal = BigInteger.valueOf(seeds.getOrDefault(key, 0L));
            if (key.equals(original.target())) goal = goal.add(BigInteger.valueOf(original.amount()));
            BigInteger need = value.required(key).max(goal.subtract(value.delta(key)));
            if (!external.contains(key) && !purchased.contains(key) &&
                    !funding.covers(key, need, seeds.getOrDefault(key, 0L)) &&
                    !funding.repaid(key, need, value.delta(key))) return null;
            if (need.signum() > 0) initial.put(key, need);
            BigInteger gap = need.subtract(PlanningInventory.exactAmount(stock, key));
            if (!external.contains(key) && gap.signum() > 0) missing.put(key, gap);
        }
        if (best.feasible() && !missing.isEmpty()) return null;
        return new GraphPlan<>(original.target(), original.amount(), true, program, usedRecipes, initial, seeds, missing,
                missing.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.MISSING_INPUT, budget.nodes(), original.planningNanos());
    }

    private GraphPlan<K> certified(boolean quantities) {
        // A second, more permissive material search need not clear an existing
        // certificate for the unchanged word if its own proof is incomplete.
        var old = best.seedOptimality();
        if (old != null && (old.cardinalityProven() && !cardinalityProven ||
                old.quantitiesParetoProven() && !quantities && (old.cardinalityProven() || !cardinalityProven)))
            return best;
        return best.withSeedOptimality(new GraphPlan.SeedOptimality(Math.min(lowerBound, best.seeds().size()),
                best.seeds().size(), cardinalityProven, quantities, !original.feasible(), flexibleMaterials));
    }

    private boolean finish(String detail) {
        // Cardinality closes independently before any per-key amount search.
        if (!detail.equals("searched")) amountsProven = false;
        complete = true;
        best = certified(amountsProven);
        improved();
        budget.note("global_seeds", detail + "; types=" + original.seeds().size() + "->" + best.seeds().size() +
                "; lower_bound=" + lowerBound + "; cardinality_proven=" + cardinalityProven + "; amounts_proven=" + amountsProven +
                "; all_source_recipes=" + recipes.size() + "; trials=" + trials + "; work=" + usedWork());
        budget.note("seed_support", "checked_cuts=" + supportCuts.size() + "; startup_prunes=" + supportPrunes + "; pricing_work=" + supportPricingWork + "; enumerating=" + enumerateSupports);
        releaseSearch();
        return true;
    }

    boolean productionVerifiedResult(GraphPlan<K> plan) {
        return PlanRetention.sameWitness(checkedBest, plan);
    }

    GraphPlan<K> result() {
        return !complete && cardinalityProven ? certified(false) : best;
    }

    private Set<K> searchExternal() {
        // An external output alone cannot replace a forced firing.
        boolean mustProduce = force && external.contains(original.target()) && !funding.hasTargetInput();
        if (purchased.isEmpty() && !mustProduce) return external;
        Set<K> result = new LinkedHashSet<>(external);
        if (mustProduce) result.remove(original.target());
        result.addAll(purchased);
        return result;
    }

    boolean cardinalityProven() {
        return cardinalityProven;
    }

    boolean amountsProven() {
        return complete && amountsProven;
    }

    int lowerBound() {
        return lowerBound;
    }

    private void releaseLoops() {
        loops = null;
        if (loopBytes > 0) budget.release(loopBytes);
        loopBytes = 0;
    }

    @Override
    public void close() {
        releaseSearch();
        if (ownsOptions) options.close();
    }

    private void releaseSearch() {
        releaseLoops();
        if (startup != null) startup.close();
        startup = null;
        proposedSeeds = null;
        staging = null;
        if (supportPricing != null) supportPricing.close();
        supportPricing = null;
        if (learnedSelection != null) learnedSelection.close();
        learnedSelection = null;
        selectionRows = null;
        if (summarizing != null) summarizing.close();
        summarizing = null;
        if (output != null) output.close();
        output = null;
        if (production != null) production.close();
        production = null;
        if (verifying != null) verifying.close();
        verifying = null;
        if (selecting != null) selecting.close();
        selecting = null;
        closeSearch();
        budget.release(memory);
        memory = 0;
    }
}
