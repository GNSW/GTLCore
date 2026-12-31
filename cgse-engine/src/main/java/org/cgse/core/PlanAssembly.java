// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Derive inventory and commitments for exactly the supplied program.
 * Source, count, batch and ordering choices belong to the search owner. */
final class PlanAssembly<K> implements AutoCloseable {

    private final K target;
    private final long amount, started;
    private final boolean preserve;
    private final GraphMode mode;
    private final PlanStep steps;
    private final Map<String, GraphRecipe<K>> recipes;
    private Collection<GraphRecipe<K>> startupRecipes;
    private Set<String> startupExcluded = Set.of();
    private final Map<K, Long> seeds, stock;
    private final Set<K> external;
    private final GraphCompiler.Compiled<K> graph;
    private final PlanningBudget budget;
    private final SummaryComputation<K> computation;
    private PlanCountComputation counting;
    private final Map<K, BigInteger> initial = new LinkedHashMap<>(), missing = new LinkedHashMap<>();
    private SequenceSummary<K> summary;
    private Iterator<K> keys;
    private Iterator<Map.Entry<K, Long>> amounts;
    private Map<String, BigInteger> times;
    private Iterator<GraphRecipe<K>> workingRecipes;
    private GraphRecipe<K> current;
    private int phase, regionIndex, recipeIndex;
    private boolean missingSeed;
    private boolean deferMissingStartup;
    private GraphPlan<K> result;
    private boolean forcedInputs;
    private SeedStartupGuard<K> startup;
    private Map<K, Long> startupLoans = Map.of();
    private final CatalystPolicy catalystPolicy;

    PlanAssembly(K target, long amount, boolean preserve, PlanStep steps, Map<String, GraphRecipe<K>> recipes,
                 Map<K, Long> seeds, Map<K, Long> stock, Set<K> external, GraphCompiler.Compiled<K> graph, PlanningBudget budget, long started, CatalystPolicy catalystPolicy) {
        this(target, amount, preserve, steps, recipes, seeds, stock, external, graph, budget, started, catalystPolicy, GraphMode.FULL);
    }

    PlanAssembly(K target, long amount, boolean preserve, PlanStep steps, Map<String, GraphRecipe<K>> recipes,
                 Map<K, Long> seeds, Map<K, Long> stock, Set<K> external, GraphCompiler.Compiled<K> graph, PlanningBudget budget, long started, CatalystPolicy catalystPolicy, GraphMode mode) {
        try (var costs = budget.trace(PlanningCostTrace.Stage.ASSEMBLE)) {
            this.mode = mode;
            forcedInputs = mode == GraphMode.FULL;
            this.target = target;
            this.amount = amount;
            this.preserve = preserve;
            this.steps = steps;
            this.recipes = recipes;
            startupRecipes = recipes.values();
            this.seeds = new LinkedHashMap<>(seeds);
            this.stock = stock;
            this.external = external;
            this.graph = graph;
            this.budget = budget;
            this.started = started;
            this.catalystPolicy = catalystPolicy;
            computation = new SummaryComputation<>(this.steps, recipes, budget, true);
        }
    }

    /** A projected word may omit a producer while the real catalog still
     * needs its startup. Keep that validation domain separate from bindings. */
    PlanAssembly<K> startupCatalog(Collection<GraphRecipe<K>> available, Set<String> excluded) {
        if (phase != 0) throw new IllegalStateException("Assembly already started");
        startupRecipes = available; startupExcluded = excluded;
        return this;
    }

    /** A private positive-only scout may refine existing deficits before
     * testing preservation. Feasible words and published previews still check it. */
    PlanAssembly<K> deferMissingStartup(boolean defer) {
        if (phase != 0) throw new IllegalStateException("Assembly already started");
        deferMissingStartup = defer; return this;
    }

    // A physical fold retains a delta entry even for inputs returned in
    // full. Share its iterator unless the contract adds unvisited keys.
    static <K> Iterator<K> fundingKeys(SequenceSummary<K> summary, K target, Map<K, Long> seeds) {
        var touched = summary.delta().keySet();
        if (seeds.isEmpty() && touched.contains(target)) return touched.iterator();
        var all = new LinkedHashSet<>(touched);
        all.add(target);
        all.addAll(seeds.keySet());
        return all.iterator();
    }

    // Every prefix and delivery requirement has been priced. The full-domain
    // startup check can still discover a missing loan, so this is only a
    // scheduling hint for the current word.
    boolean fundedStartupPending() {
        return startup != null && missing.isEmpty();
    }

    boolean step() {
        if (result != null) { budget.checkCancellation(); return true; }
        try (var costs = budget.trace(PlanningCostTrace.Stage.ASSEMBLE)) {
            return stepMeasured();
        }
    }

    private boolean stepMeasured() {
        // Summary, startup and execution counts each own their work.
        // Charge this frame only when it visits a material or a region.
        switch (phase) {
            case 0 -> {
                if (!computation.step()) return false;
                summary = computation.result();
                keys = fundingKeys(summary, target, seeds);
                phase = 1;
            }
            case 1 -> {
                if (!keys.hasNext()) {
                    phase = 2;
                    return false;
                }
                budget.check();
                K key = keys.next();
                BigInteger goal = BigInteger.valueOf(seeds.getOrDefault(key, 0L));
                if (key.equals(target)) goal = goal.add(BigInteger.valueOf(amount));
                BigInteger required = summary.required(key).max(goal.subtract(summary.delta(key)));
                if (required.signum() > 0) {
                    initial.put(key, required);
                    if (!external.contains(key)) {
                        budget.check();
                        var deficit = required.subtract(PlanningInventory.exactAmount(stock, key));
                        if (deficit.signum() > 0) {
                            missing.put(key, deficit);
                            if (forcedInputs && (!(startupRecipes instanceof GraphRecipeCatalog<?> index) ||
                            !index.producerIndexAvailable() || index.hasProducer(key)))
                                forcedInputs = false;
                        }
                    }
                }
            }
            case 2 -> {
                if (missing.isEmpty() || regionIndex == graph.regions().size()) {
                    phase = 3;
                    return false;
                }
                budget.check();
                var region = graph.regions().get(regionIndex);
                if (forcedInputs && !uniqueOutput(region)) forcedInputs = false;
                if (!region.cyclic() || recipeIndex == region.recipes().size()) {
                    regionIndex++;
                    recipeIndex = 0;
                    keys = null;
                    return false;
                }
                current = region.recipes().get(recipeIndex);
                if (keys == null) keys = current.outputs().keySet().iterator();
                if (keys.hasNext()) {
                    K key = keys.next();
                    if (missing.containsKey(key) && (current.inputs().getOrDefault(key, 0L) > stock.getOrDefault(key, 0L) ||
                            region.recipes().size() > 1 && stock.getOrDefault(key, 0L) == 0))
                        missingSeed = true;
                } else {
                    recipeIndex++;
                    keys = null;
                }
            }
            case 3 -> {
                if (mode == GraphMode.FULL && preserve && (!deferMissingStartup || missing.isEmpty())) {
                    if (startup == null) startup = new SeedStartupGuard<>(startupRecipes, startupExcluded, summary, stock, seeds,
                            external, target, amount, budget);
                    if (!startup.step()) return false;
                    startupLoans = java.util.Collections.unmodifiableMap(startup.lost());
                    for (var loan : startup.lost().entrySet()) {
                        budget.check();
                        seeds.merge(loan.getKey(), loan.getValue(), Math::max);
                        BigInteger goal = BigInteger.valueOf(seeds.get(loan.getKey()));
                        if (loan.getKey().equals(target)) goal = goal.add(BigInteger.valueOf(amount));
                        BigInteger need = summary.required(loan.getKey()).max(goal.subtract(summary.delta(loan.getKey())));
                        initial.merge(loan.getKey(), need, BigInteger::max);
                        BigInteger deficit = need.subtract(PlanningInventory.exactAmount(stock, loan.getKey()));
                        if (!external.contains(loan.getKey()) && deficit.signum() > 0) {
                            missing.merge(loan.getKey(), deficit, BigInteger::max);
                            missingSeed = true;
                        }
                    }
                    startup.close(); startup = null;
                }
                // A refill may prepend new consumers to this word. Only its
                // exact prefix requirements may cross that boundary. Extra
                // working copies from stock are a throughput optimization
                // for funded execution, never a debt for an earlier recipe.
                if (missing.isEmpty() && computation.batchCounts() == null) {
                    counting = new PlanCountComputation(steps);
                    phase = 4;
                } else phase = 6;
            }
            case 4 -> {
                if (counting.step(budget)) {
                    times = counting.result();
                    workingRecipes = recipes.values().iterator();
                    phase = 5;
                }
            }
            case 5 -> {
                if (amounts != null && amounts.hasNext()) {
                    budget.check();
                    var input = amounts.next();
                    if (!current.configurationInputs().containsKey(input.getKey()) &&
                            current.outputs().getOrDefault(input.getKey(), 0L) >= input.getValue()) {
                        long working = Math.min(stock.getOrDefault(input.getKey(), 0L),
                                ExactAmounts.capped(BigInteger.valueOf(input.getValue()).multiply(times.getOrDefault(current.id(), BigInteger.ZERO).min(BigInteger.valueOf(catalystPolicy.parallelism())))));
                        // Optional working stock must not add avoidable pressure
                        // to the current CPU's physical inventory representation.
                        working = Math.min(working, ExactAmounts.capped(ExactAmounts.LONG_MAX.subtract(summary.peak(input.getKey())).max(BigInteger.ZERO)));
                        if (working != 0) initial.merge(input.getKey(), BigInteger.valueOf(working), BigInteger::max);
                    }
                } else if (workingRecipes.hasNext()) {
                    // Shared returned tools can join several recipes into one
                    // region. Their verified count program still benefits from
                    // working stock even when it only needs one startup seed.
                    budget.check();
                    current = workingRecipes.next();
                    if (current.hasInputReturns() && times.containsKey(current.id())) {
                        amounts = current.inputs().entrySet().iterator();
                    }
                } else {
                    phase = 6;
                }
            }
            case 6 -> {
                result = new GraphPlan<>(target, amount, preserve, steps, recipes, initial, seeds, missing,
                        missing.isEmpty() ? GraphPlan.Result.FEASIBLE : missingSeed ? GraphPlan.Result.MISSING_SEED : GraphPlan.Result.MISSING_INPUT,
                        budget.nodes(), System.nanoTime() - started);
                if (counting != null) result.retainCounts(counting);
                else result.retainBatches(computation, recipes);
                phase = 7;
            }
            default -> {
                return true;
            }
        }
        return result != null;
    }

    GraphPlan<K> result() {
        if (result == null) throw new IllegalStateException("Plan assembly incomplete");
        return result;
    }

    // Consumer-first demand fixes every count on a single-output DAG with
    // no alternate producer: at least ceil((demand-stock)/yield) lots. Check
    // the premise on the existing missing-seed walk, against original bindings.
    private boolean uniqueOutput(GraphCompiler.Region<K> region) {
        if (region.cyclic() || region.recipes().size() != 1 ||
                !(startupRecipes instanceof GraphRecipeCatalog<?> index)) return false;
        var recipe = region.recipes().get(0);
        // Planning reserves enough to survive one-run grants. A larger
        // physical push can spend fewer configuration items and therefore
        // fewer inputs upstream. That reserve is not a necessity proof.
        return recipe.outputs().size() == 1 && !recipe.hasInputReturns() && !recipe.batchSensitiveInputs() &&
                index.soleProducer(recipe.outputs().keySet().iterator().next(), recipe);
    }

    boolean forcedInputs() {
        return forcedInputs && !missing.isEmpty() && regionIndex == graph.regions().size() &&
                seeds.isEmpty() && startupLoans.isEmpty() && external.isEmpty() && startupExcluded.isEmpty();
    }

    SequenceSummary<K> completedSummary() {
        return result != null && result.steps() == steps ? summary : null;
    }

    Map<K, Long> startupLoans() { return startupLoans; }

    @Override
    public void close() {
        computation.close();
        if (startup != null) startup.close();
        startup = null;
    }
}
