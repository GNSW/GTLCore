// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resumable local sequence/ratio search; feasibility is checked by a separate witness verifier. */
public final class RegionSelection<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    public record Choice<K>(PlanStep body, SequenceSummary<K> summary, BigInteger runs, Map<K, Long> seeds) {}

    private final GraphCompiler.Region<K> region;
    private final Map<K, BigInteger> demand;
    private final Map<K, Long> stock;
    private Map<K, Long> catalystStock;
    private Map<K, Long> seedCredits = Map.of();
    private final K target;
    private final long amount;
    private final boolean preserve, forceTarget;
    private final PlanningBudget budget;
    private final Set<K> external;
    private final Map<String, GraphRecipe<K>> byId = new LinkedHashMap<>();
    private final Set<K> produced = new LinkedHashSet<>();
    private final List<List<GraphRecipe<K>>> permutations = new ArrayList<>();
    private int phase, index, order, variant;
    private int missing;
    private BigInteger runs;
    private List<PlanStep> children;
    private PlanStep body;
    private SummaryComputation<K> computation;
    private SequenceSummary<K> summary;
    private SequenceSummary<K> unitSummary;
    private Iterator<K> keys;
    private BigInteger count;
    private BigInteger unitProduced;
    private boolean consumeTargetSeed;
    private Map<K, Long> reserve;
    private boolean possible, needsWork;
    private Choice<K> best;
    private Choice<K> fundedStartup;
    private PlanPreference<K> preference;
    private CatalystPolicy catalystPolicy = CatalystPolicy.MINIMAL;
    private boolean scaled;
    private int workingCopies = 1;
    private RegionOrder<K> ordering;
    private List<GraphRecipe<K>> preferredOrder;
    private boolean blockedSupport;
    private long permutationBytes;
    private long work, stepStarted;
    private RegionCounts<K> counts;
    private UniqueRegionPeriod<K> period;
    private boolean multipleUnits;
    private boolean triedPeriod;
    private long countWork, countsStarted;
    private RegionSelection<K> single;
    private boolean triedSingles;
    private boolean triedPartialCounts;
    private boolean triedReturnCounts;
    private RegionBootstrap<K> bootstrap;
    private boolean triedBootstrap;
    private boolean regionScout;

    RegionSelection<K> scoutRegions(boolean enabled) {
        if (phase != 0 || index != 0) throw new IllegalStateException("Region search already started");
        regionScout = enabled;
        return this;
    }

    /** Explicit final reserves are already included in the incoming demand. */
    RegionSelection<K> seedCredits(Map<K, Long> credits) {
        if (phase != 0 || index != 0) throw new IllegalStateException("Region search already started");
        seedCredits = credits;
        return this;
    }

    private long extraSeed(K key, long seed) { return Math.max(0, seed - seedCredits.getOrDefault(key, 0L)); }

    public RegionSelection(GraphCompiler.Region<K> region, Map<K, BigInteger> demand, Map<K, Long> stock,
                           K target, long amount, boolean preserve, boolean forceTarget, Set<K> external, PlanningBudget budget, CatalystPolicy policy, Map<K, Long> catalystStock) {
        this(region, demand, stock, target, amount, preserve, forceTarget, external, budget);
        catalystPolicy = policy;
        this.catalystStock = catalystStock;
    }

    public RegionSelection(GraphCompiler.Region<K> region, Map<K, BigInteger> demand, Map<K, Long> stock,
                           K target, long amount, boolean preserve, boolean forceTarget, PlanningBudget budget) {
        this(region, demand, stock, target, amount, preserve, forceTarget, Set.of(), budget);
    }

    public RegionSelection(GraphCompiler.Region<K> region, Map<K, BigInteger> demand, Map<K, Long> stock,
                           K target, long amount, boolean preserve, boolean forceTarget, Set<K> external, PlanningBudget budget) {
        long before = budget.threadTicks();
        this.region = region;
        this.demand = demand;
        this.stock = stock;
        this.catalystStock = stock;
        this.target = target;
        this.amount = amount;
        this.preserve = preserve;
        this.forceTarget = forceTarget;
        this.budget = budget;
        this.external = external;
        work = charges.add(budget, before);
    }

    RegionSelection<K> allowTargetSeedConsumption(boolean allow) {
        if (phase != 0) throw new IllegalStateException("Region search already started");
        consumeTargetSeed = allow;
        return this;
    }

    public boolean step() {
        stepStarted = budget.threadTicks();
        try {
            return advance();
        } finally {
            work += charges.add(budget, stepStarted);
        }
    }

    private long currentWork() {
        return work + charges.pending(budget, stepStarted);
    }

    private GraphRecipeCatalog<?> startupSources;
    void startupSources(GraphRecipeCatalog<?> sources) { startupSources = sources; }

    private CatalystWaves<K> waves;

    /** Try the paid route once, without starting another order search. */
    void regroup(CatalystWaves<K> schedule) {
        waves = schedule;
        var order = schedule.order(region);
        if (order.size() != region.recipes().size()) phase = 8;
        else preferredOrder = order;
    }

    private boolean advance() {
        budget.check();
        budget.phase(PlanningBudget.Phase.SOLVE);
        List<GraphRecipe<K>> recipes = region.recipes();
        if (period != null) {
            if (!period.step()) return false;
            var proposal = period.result();
            period.close();
            period = null;
            countWork += currentWork() - countsStarted;
            if (proposal != null) {
                best = proposal;
                phase = 8;
                return true;
            }
        }
        // A speculative local ordering must leave budget for allocation search.
        // Keep a concrete candidate even when this local search is cut short.
        // Its deficits do not prove that stock is missing: the caller must still
        // try other allocations or independently prove that no plan can start.
        if (phase != 8 && phase != 10 && phase != 11 && phase != 12 && phase != 13 && phase != 14 && region.cyclic() && currentWork() - countWork > 32_768L + 128L * recipes.size()) {
            if (ordering != null) {
                ordering.close();
                ordering = null;
            }
            phase = 8;
            if (computation != null) computation.close();
            computation = null;
            return complete();
        }
        switch (phase) {
            case 0 -> {
                if (index < recipes.size()) {
                    GraphRecipe<K> recipe = recipes.get(index++);
                    byId.put(recipe.id(), recipe);
                    produced.addAll(recipe.outputs().keySet());
                    if (recipes.size() <= 6 && recipe.outputs().size() == 1)
                        multipleUnits |= recipe.outputs().values().iterator().next() > 1;
                } else {
                    if (waves != null) { phase = 1; return false; }
                // Preserve recovery contracts and partial region scouts.
                    if (!triedPeriod && region.cyclic() && !regionScout &&
                            seedCredits.isEmpty() && recipes.size() > 1 && recipes.size() <= 1024 &&
                            (recipes.size() > 6 || multipleUnits && !stock.isEmpty())) {
                        triedPeriod = true;
                        countsStarted = currentWork();
                        period = new UniqueRegionPeriod<>(recipes, byId, demand, stock, external, target,
                                amount, preserve, forceTarget, budget).cyclicComponent()
                                .parallel(catalystPolicy, catalystStock).ratesOnly(recipes.size() <= 6);
                        return false;
                    }
                    if (region.cyclic() && recipes.size() > 6) {
                        countsStarted = currentWork();
                        counts = new RegionCounts<>(recipes, demand, stock, external, target, amount, forceTarget, preserve, budget)
                                .seedCredits(seedCredits).scoutRegions(regionScout);
                        phase = 10;
                        return false;
                    }
                    if (region.cyclic() && recipes.size() > 2) {
                        ordering = new RegionOrder<>(recipes, produced, stock, external, budget);
                        phase = 9;
                    } else phase = 1;
                }
            }
            case 1 -> {
                children = new ArrayList<>();
                unitProduced = BigInteger.ZERO;
                scaled = false;
                workingCopies = 1;
                index = 0;
                phase = 2;
            }
            case 2 -> {
                if (index < recipes.size()) {
                    int trial = order - (preferredOrder == null ? 0 : 1);
                    GraphRecipe<K> recipe = trial < 0 ? preferredOrder.get(index) : trial < recipes.size() ?
                            recipes.get((index - trial + recipes.size()) % recipes.size()) : permutations.get(trial - recipes.size()).get(index);
                    long coefficient = recipes.size() <= 6 ? 1 + ((variant >>> (2 * index)) & 3) : 1;
                    children.add(new PlanStep.Batch(recipe.id(), coefficient));
                    unitProduced = unitProduced.add(BigInteger.valueOf(recipe.executionOutputs().getOrDefault(target, 0L))
                            .multiply(BigInteger.valueOf(coefficient)));
                    index++;
                } else {
                    body = children.size() == 1 ? children.get(0) : new PlanStep.Sequence(children);
                    // Net production is independent of execution order. Test
                    // it before computing exact prefix and peak inventories.
                    if (region.cyclic() && recipes.size() <= 6 && !ratioCanAdvance()) {
                        nextTrial();
                        return complete();
                    }
                    computation = SummaryComputation.borrowed(body, byId, budget);
                    phase = 3;
                }
            }
            case 3 -> {
                if (computation.step()) {
                    summary = computation.result();
                    if (!scaled) unitSummary = summary;
                    if (!scaled && region.cyclic()) {
                        scaled = true;
                        workingCopies = (int) Math.min(catalystPolicy.parallelism(), amount);
                        for (K key : produced) if (summary.required(key).signum() > 0) {
                            int allowance = waves == null ? catalystPolicy.maxExtraCopies() : waves.allowance(key);
                            // A closed carrier cannot pay for an extra lane. A
                            // bootstrap excludes these same rows. This limits
                            // the optional grouping, never a growth trial.
                            if (allowance != 0 && startupSources != null && !external.contains(key) &&
                                    summary.delta(key).signum() == 0 && startupSources.onlySourceIn(key, byId)) allowance = 0;
                            workingCopies = (int) Math.min(workingCopies, PlanningInventory.exactAmount(catalystStock, key)
                                    .divide(summary.required(key)).add(BigInteger.valueOf(allowance))
                                    .min(BigInteger.valueOf(Integer.MAX_VALUE)).longValue());
                        }
                        // A productive singleton may spend unreserved copies
                        // during a retry. Its net attempt already priced all
                        // parallel working copies against actual stock.
                        workingCopies = consumeTargetSeed && forceTarget && produced.contains(target) &&
                                recipes.size() == 1 ? 1 : Math.max(1, workingCopies);
                        if (recipes.size() > 1 && workingCopies > 1) {
                            body = parallelBody(workingCopies);
                            computation = SummaryComputation.borrowed(body, byId, budget);
                            return false;
                        }
                    }
                    keys = produced.iterator();
                    count = BigInteger.ZERO;
                    possible = true;
                    needsWork = false;
                    phase = 4;
                }
            }
            case 4 -> {
                if (keys.hasNext()) {
                    K key = keys.next();
                    // Supply covers working inventory and any retained seed.
                    // Forced output is a separate manufacturing obligation.
                    BigInteger gap = external.contains(key) ? BigInteger.ZERO :
                            demand.getOrDefault(key, BigInteger.ZERO).subtract(PlanningInventory.exactAmount(stock, key));
                    needsWork |= gap.signum() > 0;
                    BigInteger gain = unitSummary.delta(key);
                    if (gain.signum() > 0) count = count.max(CheckedAmounts.ceilDiv(gap, gain));
                    else if (gap.signum() > 0 && summary.required(key).signum() == 0) possible = false;
                } else {
                    // Zero iterations cannot supply a remaining regional
                    // demand. Otherwise a lossy conversion cycle wins as an
                    // apparently free plan before its useful direction is tried.
                    if (count.signum() == 0 && needsWork) possible = false;
                    if (forceTarget && produced.contains(target)) {
                        if (unitSummary.delta(target).signum() <= 0 || unitProduced.signum() == 0) possible = false;
                        // Delivery and seeds are covered by the net-balance
                        // bounds above/below. Forced production counts physical
                        // outputs, allowing a productive bootstrap to consume an
                        // initial target seed. The final rewritten witness must
                        // separately pass ForceCraftProof; gross turnover alone
                        // never certifies an executable forced order.
                        // Explicit and automatic seed reserves remain net
                        // constraints even on an opening-stock retry.
                        else count = count.max(CheckedAmounts.ceilDiv(BigInteger.valueOf(amount),
                                external.contains(target) || consumeTargetSeed && (!preserve || recipes.size() == 1)
                                        ? unitProduced : unitSummary.delta(target)));
                    }
                    if (!possible) {
                        nextTrial();
                        return complete();
                    }
                    if (recipes.size() > 1 && count.signum() > 0 && count.compareTo(BigInteger.valueOf(workingCopies)) < 0) {
                        workingCopies = count.intValueExact();
                        body = parallelBody(workingCopies);
                        computation = SummaryComputation.borrowed(body, byId, budget);
                        phase = 3;
                        return false;
                    }
                    reserve = new LinkedHashMap<>();
                    keys = produced.iterator();
                    phase = 5;
                }
            }
            case 5 -> {
                if (count.signum() > 0 && region.cyclic() && preserve && keys.hasNext()) {
                    K key = keys.next();
                    if (summary.delta(key).signum() >= 0 && summary.required(key).signum() > 0) {
                        BigInteger requiredSeed = summary.required(key);
                        if (recipes.size() == 1 && workingCopies > 1)
                            requiredSeed = requiredSeed.multiply(BigInteger.valueOf(workingCopies));
                        if (requiredSeed.compareTo(ExactAmounts.LONG_MAX) > 0) {
                            // Extra parallel working stock is optional. Retry
                            // this order with one copy before trying a different
                            // ratio/order; an oversized proposal is not a limit
                            // on the entire request's exact material ledger.
                            if (workingCopies > 1) {
                                workingCopies = 1;
                                body = children.size() == 1 ? children.get(0) : new PlanStep.Sequence(children);
                                computation.close();
                                computation = SummaryComputation.borrowed(body, byId, budget);
                                phase = 3;
                            } else nextTrial();
                            return complete();
                        }
                        long seed = requiredSeed.longValueExact();
                        reserve.put(key, seed);
                        if (!external.contains(key) && summary.delta(key).signum() > 0) {
                            BigInteger gap = demand.getOrDefault(key, BigInteger.ZERO).add(BigInteger.valueOf(extraSeed(key, seed)))
                                    .subtract(PlanningInventory.exactAmount(stock, key));
                            count = count.max(CheckedAmounts.ceilDiv(gap, unitSummary.delta(key)));
                        }
                    }
                } else {
                    runs = count;
                    if (recipes.size() > 1 && workingCopies > 1) {
                        BigInteger full = runs.divide(BigInteger.valueOf(workingCopies));
                        long tail = runs.remainder(BigInteger.valueOf(workingCopies)).longValueExact();
                        if (tail != 0) {
                            // Parallelism changes grouping, never the required number
                            // of cycles. A partial last wave must not charge a full
                            // wave's raw materials or force an allocation search.
                            List<PlanStep> waves = new ArrayList<>();
                            if (full.signum() > 0) waves.add(PlanStep.repeat(body, full));
                            waves.add(parallelBody(tail));
                            body = new PlanStep.Sequence(waves);
                            computation = SummaryComputation.borrowed(body, byId, budget);
                            runs = BigInteger.ONE;
                            phase = 7;
                            return false;
                        }
                        runs = full;
                    }
                    beginValidation();
                }
            }
            case 6 -> {
                if (keys.hasNext()) {
                    K key = keys.next();
                    BigInteger required = runs.signum() == 0 ? BigInteger.ZERO : summary.required(key)
                            .add(summary.delta(key).negate().max(BigInteger.ZERO).multiply(runs.subtract(BigInteger.ONE)));
                    BigInteger deficit = required.subtract(PlanningInventory.exactAmount(stock, key));
                    if (!external.contains(key) && deficit.signum() > 0) {
                        missing++;
                    }
                } else {
                    var choice = new Choice<>(body, summary, runs, PlanningInventory.orderedCopy(reserve));
                if (waves != null) { best = choice; phase = 8; return true; }
                consider(choice);
                    if (missing == 0) phase = 8;
                    else if (region.cyclic() && recipes.size() > 2 && recipes.size() <= 6 &&
                            !triedReturnCounts && !regionScout && (!preserve || catalystPolicy.maxExtraCopies() == 0) &&
                            produced.stream().anyMatch(k -> stock.getOrDefault(k, 0L) > 0)) {
                        triedReturnCounts = true;
                        countsStarted = currentWork();
                        counts = new RegionCounts<>(recipes, demand, stock, external, target, amount, forceTarget, preserve,
                                budget).seedCredits(seedCredits);
                        phase = 14;
                    }
                    else nextTrial();
                }
            }
            case 7 -> {
                if (computation.step()) {
                    summary = computation.result();
                    beginValidation();
                }
            }
            case 9 -> {
                if (ordering.step()) {
                    preferredOrder = ordering.result();
                    if (preferredOrder == null && recipes.size() <= 6)
                        blockedSupport = ordering.blockedSupport();
                    ordering.close();
                    ordering = null;
                    phase = 1;
                }
            }
            case 10 -> {
                if (!counts.step()) return false;
                best = counts.result();
                counts.close();
                counts = null;
                countWork += currentWork() - countsStarted;
                if (best != null) phase = 8;
                else {
                    ordering = new RegionOrder<>(recipes, produced, stock, external, budget);
                    phase = 9;
                }
            }
            case 11 -> {
                if (index >= recipes.size()) {
                    phase = 8;
                    return complete();
                }
                if (single == null) {
                    GraphRecipe<K> recipe = recipes.get(index);
                    single = new RegionSelection<>(new GraphCompiler.Region<>(List.of(recipe),
                            !Collections.disjoint(recipe.inputs().keySet(), recipe.outputs().keySet())), demand, stock,
                            target, amount, preserve, forceTarget, external, budget, catalystPolicy, catalystStock)
                            .seedCredits(seedCredits).scoutRegions(regionScout);
                }
                if (!single.step()) return false;
                Choice<K> choice = single.result();
                single.close();
                single = null;
                index++;
                if (choice != null && choice.runs().signum() > 0 &&
                        (!forceTarget || !produced.contains(target) || choice.summary().delta(target).signum() > 0) &&
                        produced.stream().allMatch(key -> demand.getOrDefault(key, BigInteger.ZERO).compareTo(PlanningInventory.exactAmount(stock, key)) <= 0 ||
                                choice.summary().delta(key).signum() > 0 || choice.summary().required(key).signum() > 0)) {
                    // A conversion cycle need not run every recipe. A single
                    // direction can be a valid funded preview even when a full
                    // traversal has zero net gain. The caller proves missing
                    // stock independently and verifies the complete program.
                    consider(choice);
                    if (recipes.size() > 6) phase = 8;
                }
            }
            case 12 -> {
                if (!bootstrap.step()) return false;
                best = bootstrap.result();
                bootstrap.close();
                bootstrap = null;
                phase = 8;
            }
            case 14 -> {
                if (!counts.step()) return false;
                Choice<K> choice = counts.result();
                var topUp = counts.topUp();
                boolean demandBlocked = counts.demandBlocked();
                counts.close();
                counts = null;
                countWork += currentWork() - countsStarted;
                if (choice != null && regionFunded(choice, topUp)) {
                    best = choice;
                    phase = 8;
                    return true;
                }
                triedPartialCounts = true;
                // Reordering cannot repair a net deficit in this selection.
                // Keep the existing preview candidate and leave the other
                // source choices and physical checks to the enclosing search.
                if (demandBlocked && best != null) phase = 8;
                else nextTrial();
            }
            case 13 -> {
                if (!counts.step()) return false;
                Choice<K> choice = counts.result();
                counts.close();
                counts = null;
                countWork += currentWork() - countsStarted;
                // Inputs outside this SCC are propagated to their producers
                // afterwards. Prefer closing its internal deficits to asking
                // the player for a craftable intermediate merely because its
                // upstream raw materials are not in stock yet.
                if (choice != null && (best == null || regionFunded(choice))) {
                    best = choice;
                    preference = null;
                }
                phase = 8;
            }
            default -> {
                return true;
            }
        }
        return complete();
    }

    private boolean complete() {
        if (waves != null) return phase == 8;
        if (phase == 8 && (best == null || region.recipes().size() <= 6 && best.runs().signum() > 0) &&
                region.cyclic() && region.recipes().size() > 1 && !triedSingles) {
            triedSingles = true;
            phase = 11;
            index = 0;
        }
        // A small SCC may need only a multi-recipe path through the cycle,
        // or ratios outside the bounded ordering trials. Trying every recipe
        // together and then single recipes misses both cases. Resolve exact
        // counts locally before escalating the entire catalog's source search.
        // Do not replace deliberate extra catalyst copies with a smaller seed
        // contract: their existing bootstrap path must still manufacture them.
        if (phase == 8 && !triedPartialCounts && region.cyclic() && region.recipes().size() > 1 && region.recipes().size() <= 6 &&
                (best == null || !regionFunded(best) && best.seeds().entrySet().stream()
                        .allMatch(e -> external.contains(e.getKey()) || e.getValue() <= stock.getOrDefault(e.getKey(), 0L)))) {
            triedPartialCounts = true;
            countsStarted = currentWork();
            counts = new RegionCounts<>(region.recipes(), demand, stock, external, target, amount, forceTarget, preserve, budget)
                    .seedCredits(seedCredits).scoutRegions(regionScout);
            phase = 13;
        }
        // Keep the ordinary material preference and exact ratio repair first.
        // If their chosen parallel seed loan cannot start, an already funded
        // ordering must survive incomparable upstream-feed costs. That feed is
        // expanded by the enclosing graph; the original seed policy is retained.
        if (phase == 8 && fundedStartup != null && best != null && !regionFunded(best) &&
                best.seeds().entrySet().stream().anyMatch(e ->
                        !external.contains(e.getKey()) && e.getValue() > stock.getOrDefault(e.getKey(), 0L))) {
            best = fundedStartup;
            preference = null;
        }
        // Parallel working copies are a separate, deliberate recovery contract.
        // Only the minimum-startup strategy may shrink its seed set here.
        if (phase == 8 && !triedBootstrap && preserve && catalystPolicy.parallelism() == 1 && best != null && best.runs().signum() > 0 &&
                region.cyclic() && best.seeds().entrySet().stream().anyMatch(e -> !external.contains(e.getKey()) && e.getValue() > stock.getOrDefault(e.getKey(), 0L))) {
            triedBootstrap = true;
            bootstrap = new RegionBootstrap<>(region.recipes(), best, stock, external, budget);
            phase = 12;
        }
        return phase == 8;
    }

    private boolean regionFunded(Choice<K> choice) {
        return regionFunded(choice, Map.of());
    }

    private boolean regionFunded(Choice<K> choice, Map<K, BigInteger> topUp) {
        BigInteger runs = choice.runs(), preceding = runs.subtract(BigInteger.ONE).max(BigInteger.ZERO);
        for (K key : produced) {
            budget.check();
            if (external.contains(key)) continue;
            BigInteger delta = choice.summary().delta(key);
            BigInteger prefix = runs.signum() == 0 ? BigInteger.ZERO : choice.summary().required(key)
                    .add(delta.negate().max(BigInteger.ZERO).multiply(preceding));
            BigInteger goal = demand.getOrDefault(key, BigInteger.ZERO).add(BigInteger.valueOf(extraSeed(key, choice.seeds().getOrDefault(key, 0L))));
            if (prefix.max(goal.subtract(delta.multiply(runs))).compareTo(PlanningInventory.exactAmount(stock, key)
                    .add(topUp.getOrDefault(key, BigInteger.ZERO))) > 0) return false;
        }
        return true;
    }

    private void consider(Choice<K> choice) {
        if (fundedStartup == null && regionFunded(choice)) fundedStartup = choice;
        if (best != null && preference == null) preference = PlanPreference.of(best, produced, demand, stock, external, seedCredits, budget);
        if (preference != null && cannotPreferStartup(choice)) return;
        PlanPreference<K> next = PlanPreference.of(choice, produced, demand, stock, external, seedCredits, budget);
        // When resource vectors are incomparable, retain the existing startup
        // policy: prefer topping up a known catalyst to introducing an absent
        // catalyst type. This is a choice heuristic, never a dominance proof.
        if (best == null || next.preferredTo(preference) || !preference.preferredTo(next) &&
                next.absentRequirements(produced, stock) < preference.absentRequirements(produced, stock)) {
            best = choice;
            preference = next;
        }
    }

    private boolean cannotPreferStartup(Choice<K> choice) {
        int absent = 0;
        boolean largerDeficit = false;
        BigInteger runs = choice.runs(), preceding = runs.subtract(BigInteger.ONE).max(BigInteger.ZERO);
        for (K key : produced) {
            budget.check();
            if (external.contains(key)) continue;
            BigInteger delta = choice.summary().delta(key);
            BigInteger prefix = runs.signum() == 0 ? BigInteger.ZERO : choice.summary().required(key)
                    .add(delta.negate().max(BigInteger.ZERO).multiply(preceding));
            BigInteger goal = demand.getOrDefault(key, BigInteger.ZERO).add(BigInteger.valueOf(extraSeed(key, choice.seeds().getOrDefault(key, 0L))));
            BigInteger deficit = prefix.max(goal.subtract(delta.multiply(runs)))
                    .subtract(PlanningInventory.exactAmount(stock, key)).max(BigInteger.ZERO);
            largerDeficit |= deficit.compareTo(preference.missing(key)) > 0;
            if (deficit.signum() > 0 && stock.getOrDefault(key, 0L) == 0) absent++;
        }
        // One worse deficit already rules out vector improvement. Only the
        // explicit catalyst-startup tie-break can still select this ordering.
        return largerDeficit && absent >= preference.absentRequirements(produced, stock);
    }

    private PlanStep parallelBody(long copies) {
        List<PlanStep> parallel = new ArrayList<>();
        for (PlanStep child : children) {
            PlanStep.Batch batch = (PlanStep.Batch) child;
            parallel.add(new PlanStep.Batch(batch.recipe(), CheckedAmounts.multiply(batch.runs(), copies)));
        }
        return new PlanStep.Sequence(parallel);
    }

    private void beginValidation() {
        keys = produced.iterator();
        missing = 0;
        phase = 6;
    }

    private BigInteger ratioGain(K key) {
        BigInteger value = BigInteger.ZERO;
        for (var child : children) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            var batch = (PlanStep.Batch) child;
            var recipe = byId.get(batch.recipe());
            long delta = recipe.outputs().getOrDefault(key, 0L) - recipe.inputs().getOrDefault(key, 0L);
            value = value.add(BigInteger.valueOf(delta).multiply(BigInteger.valueOf(batch.runs())));
        }
        return value;
    }

    private boolean ratioCanAdvance() {
        if (forceTarget && produced.contains(target) && ratioGain(target).signum() <= 0) return false;
        boolean deficient = false;
        for (K key : produced) {
            budget.operation(PlanningBudget.Operation.SCAN, 1);
            if (demand.getOrDefault(key, BigInteger.ZERO).compareTo(PlanningInventory.exactAmount(stock, key)) <= 0) continue;
            deficient = true;
            if (ratioGain(key).signum() > 0) return true;
        }
        // Otherwise the original trial chooses zero repetitions and rejects
        // the still-outstanding demand. Singles and exact counts stay eligible.
        return !deficient;
    }

    private void nextTrial() {
        if (waves != null) { phase = 8; return; }
        int size = region.recipes().size();
        int rotations = size + (preferredOrder == null ? 0 : 1);
        // Only materialize the extra orders if the preferred order and rotations failed.
        if (++order == rotations && variant == 0 && size > 2 && size <= 6)
            permutations(new ArrayList<>(region.recipes()), 0);
        if (order == rotations + permutations.size()) {
            order = 0;
            // Finish comparing startup bills at this ratio. Changing positive
            // coefficients cannot activate a blocked support. complete() still
            // tries single recipes, exact subsets and startup replenishment.
            if (blockedSupport && best != null) {
                phase = 8;
                return;
            }
            variant++;
        }
        int ratioChoices = region.cyclic() && size <= 6 ? 1 << (2 * size) : 1;
        phase = variant == ratioChoices ? 8 : 1;
    }

    private boolean triedOrder(List<GraphRecipe<K>> values) {
        if (values.equals(preferredOrder)) return true;
        var recipes = region.recipes();
        int start = recipes.indexOf(values.get(0));
        for (int i = 1; i < values.size(); i++)
            if (values.get(i) != recipes.get((start + i) % recipes.size())) return false;
        return true;
    }

    private void permutations(List<GraphRecipe<K>> values, int at) {
        // At most six entries and 128 alternatives: this helper has a fixed bound.
        budget.check();
        if (permutations.size() + region.recipes().size() >= 128) return;
        if (at == values.size()) {
            if (triedOrder(values)) return;
            long bytes = 64L + 8L * values.size();
            budget.reserve(bytes);
            permutationBytes += bytes;
            permutations.add(List.copyOf(values));
            return;
        }
        for (int i = at; i < values.size(); i++) {
            Collections.swap(values, at, i);
            permutations(values, at + 1);
            Collections.swap(values, at, i);
        }
    }

    public Choice<K> result() {
        if (phase != 8) throw new IllegalStateException("Region search is incomplete");
        return best;
    }

    @Override
    public void close() {
        budget.release(permutationBytes);
        permutationBytes = 0;
        permutations.clear();
        if (computation != null) computation.close();
        computation = null;
        if (ordering != null) ordering.close();
        ordering = null;
        if (period != null) period.close();
        period = null;
        if (counts != null) counts.close();
        counts = null;
        if (single != null) single.close();
        single = null;
        if (bootstrap != null) bootstrap.close();
        bootstrap = null;
    }
}
