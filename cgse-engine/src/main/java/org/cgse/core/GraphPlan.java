// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class GraphPlan<K> {

    private final K target;
    private final long amount, searchNodes, planningNanos;
    private final boolean preserveSeeds;
    private final PlanStep steps;
    private final Map<String, GraphRecipe<K>> recipes;
    private final Map<K, BigInteger> initial, missing;
    private final Map<K, Long> seeds;
    private final Result result;
    private final SeedOptimality seedOptimality;
    private final RefillOptimality refillOptimality;
    private volatile boolean netProductionVerified;
    private volatile boolean netPrefixVerified, targetAdvanceVerified, loansListed;
    // This instance only. Never read from a save, inherited by a copy,
    // or inferred from the planner's net production or refill proofs.
    private volatile boolean fundingChecked;
    private volatile boolean allBindingsUsed;
    private MissingSource defaultMissingSource = MissingSource.UNASSESSED;
    private Map<K, MissingSource> missingSources = Map.of();
    private java.util.List<java.util.List<GraphRecipe<K>>> refillCycles = java.util.List.of();
    private ReceiptOptions<K> alternatives = ReceiptOptions.empty();
    private boolean alternativesLimited;
    private boolean alternativesCompared;
    private volatile Map<K, Long> initialView, missingView;
    private volatile Map<String, BigInteger> exactTimes;
    private volatile ExecutionDependencies<K> executionDependencies;
    private volatile JitExecutionGraph<K> jitGraph;
    private volatile JitExecutionGraph.Shape shape;

    JitExecutionGraph.Shape executionShape() { return shape; }

    /** Existing, immutable first-use index. Callers with sliced work must
     * build a missing index cooperatively instead of blocking here. */
    Map<String, BigInteger> knownPatternTimes() { return exactTimes; }

    // Positive occurrences only. Other binding tables may include
    // dormant recipes. Do not build a missing index for this query.
    java.util.Set<String> activeBindings() {
        var counts = exactTimes;
        return counts != null ? counts.keySet() : allBindingsUsed ? recipes.keySet() : null;
    }

    void retainBatches(SummaryComputation<K> fold) {
        retainBatches(fold, recipes);
    }

    /** The creating owner passes the same bindings it just froze into
     * this plan. Never import a sibling word's counts or graph shape. */
    void retainBatches(SummaryComputation<K> fold, Map<String, GraphRecipe<K>> frozenFrom) {
        if (!fold.indexes(steps, frozenFrom)) return;
        exactTimes = fold.batchCounts();
        shape = fold.executionShape();
    }

    void retainCounts(PlanCountComputation counts) {
        if (counts.counts(steps)) exactTimes = counts.result();
    }

    JitExecutionGraph<K> executionGraph() {
        var graph = jitGraph;
        if (graph == null) jitGraph = graph = JitExecutionGraph.compile(this, null);
        return graph;
    }

    /** Prepare only the selected plan. A cache miss cannot discard a verified answer. */
    void prepareExecutionGraph(PlanningBudget budget) {
        if (jitGraph != null || !feasible()) return;
        long reserved = 0;
        try {
            if (exactTimes == null) {
                var counts = new PlanCountComputation(steps);
                do {
                    if (!budget.tryCacheScan(32) || !budget.tryReserve(32 * 96)) return;
                    reserved += 32 * 96;
                } while (!counts.step(null));
                exactTimes = counts.result();
            }
            var compiled = JitExecutionGraph.compile(this, budget);
            if (compiled != null) jitGraph = compiled;
        } catch (PlanningBudget.Exhausted exhausted) {
            // The runtime can reconstruct the graph from the saved plan.
        } finally {
            if (reserved != 0) budget.release(reserved);
        }
    }

    ExecutionDependencies<K> executionDependencies() {
        ExecutionDependencies<K> dependencies = executionDependencies;
        if (dependencies == null) executionDependencies = dependencies = new ExecutionDependencies<>(this);
        return dependencies;
    }

    public K target() {
        return target;
    }

    public long amount() {
        return amount;
    }

    public boolean preserveSeeds() {
        return preserveSeeds;
    }

    public PlanStep steps() {
        return steps;
    }

    public Map<String, GraphRecipe<K>> recipes() {
        return recipes;
    }

    public Map<K, BigInteger> initialExact() {
        return initial;
    }

    public Map<K, BigInteger> missingExact() {
        return missing;
    }

    /** Facts about the captured source boundary, not material necessity or optimality proofs. */
    public enum MissingSource {
        /** Optional diagnostics were not completed for this key. */
        UNASSESSED,
        /** No producer exists in the catalog supplied to this planning view. */
        TERMINAL_UNDER_CURRENT_COVERAGE,
        /** Completed support analysis found a cycle containing this material. */
        CYCLE_BOUNDARY,
        /** All captured producers were excluded from this planning view. */
        EXCLUDED_SOURCES,
        /** Captured producers exist; no stronger explanation was established. */
        UNEXPANDED_SOURCE
    }

    /** A final seed obligation is independent of the source boundary and may coexist with a cycle. */
    public record MissingBoundary(MissingSource source, boolean explicitFinalSeed) {}

    /**
     * Optional explanation for a displayed deficit, or null if the key is not missing.
     * Coverage is always the input catalog of this planning view, including for
     * conditional previews. A terminal boundary never proves that the host has
     * no omitted producer. UNASSESSED is a valid result after diagnostic limits.
     */
    public MissingBoundary missingBoundary(K key) {
        return missing.containsKey(key) ? new MissingBoundary(missingSources.getOrDefault(key, defaultMissingSource),
                seeds.containsKey(key)) : null;
    }

    /** Transfer a private diagnostic map without retaining the compiler or support graph. */
    GraphPlan<K> withMissingSources(MissingSource fallback, Map<K, MissingSource> sources) {
        GraphPlan<K> copy = new GraphPlan<>(this);
        copy.defaultMissingSource = fallback;
        copy.missingSources = Collections.unmodifiableMap(sources);
        return copy;
    }

    /** Complete source cycles for display only; never part of the executable recipe set. */
    java.util.List<java.util.List<GraphRecipe<K>>> refillCycles() { return refillCycles; }

    /** Transfer private, completed paths without copying or retaining the support graph. */
    GraphPlan<K> withRefillCycles(java.util.List<java.util.List<GraphRecipe<K>>> cycles) {
        GraphPlan<K> copy = new GraphPlan<>(this);
        copy.refillCycles = Collections.unmodifiableList(cycles);
        return copy;
    }

    /** Only on unpublished copies retaining the same deficit keys and planning scope. */
    GraphPlan<K> withMissingSourcesFrom(GraphPlan<K> original) {
        if (defaultMissingSource == original.defaultMissingSource && missingSources == original.missingSources &&
                refillCycles == original.refillCycles) return this;
        return new GraphPlan<>(this).initializeSources(original);
    }

    // Only called on unpublished instances constructed here. Older snapshots
    // may still refer to the source plan while diagnostics are being attached.
    private GraphPlan<K> initializeSources(GraphPlan<K> original) {
        defaultMissingSource = original.defaultMissingSource;
        missingSources = original.missingSources;
        refillCycles = original.refillCycles;
        return this;
    }

    private GraphPlan(GraphPlan<K> original) {
        this(original, original.seedOptimality);
    }

    private GraphPlan(GraphPlan<K> original, SeedOptimality proof) {
        this(original, proof, original.result, original.searchNodes, original.planningNanos);
    }

    private GraphPlan(GraphPlan<K> original, SeedOptimality proof, Result status, long work, long nanos) {
        this(original, proof, original.refillOptimality, status, work, nanos);
    }

    private GraphPlan(GraphPlan<K> original, SeedOptimality proof, RefillOptimality refill, Result status,
                      long work, long nanos) {
        refillOptimality = refill;
        target = original.target; amount = original.amount; preserveSeeds = original.preserveSeeds;
        steps = original.steps; recipes = original.recipes; initial = original.initial;
        seeds = original.seeds; missing = original.missing; result = status;
        searchNodes = work; planningNanos = nanos;
        seedOptimality = proof; alternatives = original.alternatives;
        alternativesLimited = original.alternativesLimited;
        alternativesCompared = original.alternativesCompared;
        netProductionVerified = original.netProductionVerified;
        netPrefixVerified = original.netPrefixVerified;
        loansListed = original.loansListed;
        targetAdvanceVerified = original.targetAdvanceVerified;
        initialView = original.initialView; missingView = original.missingView; exactTimes = original.exactTimes;
        shape = original.shape;
        allBindingsUsed = original.allBindingsUsed;
        executionDependencies = original.executionDependencies;
        jitGraph = original.jitGraph;
        initializeSources(original);
    }

    /** Bounded compatibility views; accounting uses initialExact/missingExact. */
    public Map<K, Long> initial() {
        Map<K, Long> view = initialView;
        if (view == null) initialView = view = ExactAmounts.longView(initial);
        return view;
    }

    public Map<K, Long> missing() {
        Map<K, Long> view = missingView;
        if (view == null) missingView = view = ExactAmounts.longView(missing);
        return view;
    }

    public Map<K, Long> seeds() {
        return seeds;
    }

    public Result result() {
        return result;
    }

    /** Number of distinct purchased keys, and nondominance under componentwise
     * comparison. Neither flag asserts a sum or a common unit for unlike keys. */
    public record RefillOptimality(boolean cardinalityProven, boolean quantitiesParetoProven) {}

    public RefillOptimality refillOptimality() { return refillOptimality; }

    GraphPlan<K> withRefillOptimality(RefillOptimality proof) {
        if (proof == null || proof.equals(refillOptimality)) return this;
        if (missing.isEmpty()) throw new IllegalStateException("Empty refill objective");
        if (refillOptimality != null) {
            proof = new RefillOptimality(proof.cardinalityProven() || refillOptimality.cardinalityProven(),
                    proof.quantitiesParetoProven() || refillOptimality.quantitiesParetoProven());
            if (proof.equals(refillOptimality)) return this;
        }
        return new GraphPlan<>(this, seedOptimality, proof, result, searchNodes, planningNanos);
    }

    /** Other material/operation objectives may remain unproven even when this is certified. */
    public record SeedOptimality(int lowerTypeBound, int types, boolean cardinalityProven,
                                 boolean quantitiesParetoProven, boolean fundedPreview, boolean baseMaterialTradeoff) {

        public SeedOptimality(int lowerTypeBound, int types, boolean cardinalityProven,
                              boolean quantitiesParetoProven, boolean fundedPreview) {
            this(lowerTypeBound, types, cardinalityProven, quantitiesParetoProven, fundedPreview, false);
        }

        public SeedOptimality {
            if (lowerTypeBound < 0 || lowerTypeBound > types) throw new IllegalArgumentException("Invalid seed bound");
        }
    }

    public SeedOptimality seedOptimality() {
        return seedOptimality;
    }

    public GraphPlan<K> withSeedOptimality(SeedOptimality proof) {
        if (proof == null) return this;
        return new GraphPlan<>(this, proof);
    }

    /** Additional verified material/seed choices. The search may be unfinished,
     * including a pending dominance comparison. A proof on this word is not
     * evidence of coverage of the entire Pareto frontier. Entries are flat. */
    public java.util.List<GraphPlan<K>> alternatives() {
        return alternatives;
    }

    GraphPlan<K> withAlternatives(java.util.List<GraphPlan<K>> options) {
        GraphPlan<K> copy = new GraphPlan<>(this);
        copy.alternatives = ReceiptOptions.copy(options);
        if (copy.alternatives != alternatives) copy.alternativesCompared = false;
        return copy;
    }

    /** True only for a singleton or a completed dominance sweep over this
     * archive. This is a property of the retained set, not an optimality proof. */
    public boolean alternativesCompared() { return alternatives.isEmpty() || alternativesCompared; }

    GraphPlan<K> comparedAlternatives(ReceiptOptions<K> options) {
        var copy = withAlternatives(options);
        copy.alternativesCompared = true;
        return copy;
    }

    /** True if the archive explicitly had to shed options for lack of space.
     * False does not assert complete enumeration of the feasible set. */
    public boolean alternativesLimited() { return alternativesLimited; }

    GraphPlan<K> withLimitedAlternatives() {
        if (alternativesLimited) return this;
        GraphPlan<K> copy = new GraphPlan<>(this);
        copy.alternativesLimited = true;
        return copy;
    }

    /** Shallow immutable copy of one checked word, without full-domain conclusions. */
    GraphPlan<K> restrictedChoice() {
        return ownedRefill(this, steps, recipes, initial, missing,
                feasible() ? Result.FEASIBLE_NOT_PROVEN_OPTIMAL : Result.INCOMPLETE_MODEL, searchNodes)
                .initializeSources(this);
    }

    // A blanket terminal label summarizes one producer index. When
    // crossing catalogues carry only per-key explanations whose keys
    // were visited, never the default inferred for the old domain.
    GraphPlan<K> projectedChoice() {
        var copy = restrictedChoice();
        copy.defaultMissingSource = MissingSource.UNASSESSED;
        return copy;
    }

    GraphPlan<K> restrictedArchive() {
        var primary = projectedChoice();
        if (alternatives.isEmpty()) return primary;
        var view = ReceiptOptions.restricted(alternatives);
        return alternativesCompared ? primary.comparedAlternatives(view) : primary.withAlternatives(view);
    }

    /**
     * Drop global claims and other routes without rebuilding an execution.
     * The caller must check the selected bindings and funding before use.
     * A bill and its diagnostics continue to describe the original snapshot,
     * never a proof of shortage in the new inventory.
     */
    public GraphPlan<K> witnessOnly() {
        if (!PlanRetention.usable(this)) throw new IllegalStateException("No execution witness");
        return restrictedChoice();
    }

    public long searchNodes() {
        return searchNodes;
    }

    public long planningNanos() {
        return planningNanos;
    }

    public enum Result {
        FEASIBLE,
        FEASIBLE_NOT_PROVEN_OPTIMAL,
        MISSING_INPUT,
        MISSING_SEED,
        TIMEOUT,
        SEARCH_LIMIT,
        MEMORY_LIMIT,
        GRAPH_LIMIT,
        QUEUE_LIMIT,
        UNKNOWN,
        /** Captured alternatives are incomplete; a restricted failure is not a full-model proof. */
        INCOMPLETE_MODEL,
        UNSUPPORTED_PATTERN_SEMANTICS,
        AMOUNT_LIMIT,
        /** The captured order is impossible; no verified refill program is available. */
        INFEASIBLE
    }

    public GraphPlan(K target, long amount, boolean preserveSeeds, PlanStep steps,
                     Map<String, GraphRecipe<K>> recipes, Map<K, ? extends Number> initial,
                     Map<K, Long> seeds, Map<K, ? extends Number> missing, Result result,
                     long searchNodes, long planningNanos) {
        if (amount <= 0) throw new IllegalArgumentException("Non-positive request");
        this.target = target;
        this.amount = amount;
        this.preserveSeeds = preserveSeeds;
        this.steps = steps;
        this.recipes = Collections.unmodifiableMap(new LinkedHashMap<>(recipes));
        boolean receipt = !missing.isEmpty();
        this.initial = ExactAmounts.copy(initial, receipt);
        this.seeds = GraphRecipe.amounts(seeds, receipt);
        this.missing = ExactAmounts.copy(missing, receipt);
        this.result = result;
        this.seedOptimality = null;
        this.refillOptimality = null;
        this.searchNodes = searchNodes;
        this.planningNanos = planningNanos;
    }

    public boolean feasible() {
        return result == Result.FEASIBLE || result == Result.FEASIBLE_NOT_PROVEN_OPTIMAL;
    }

    /** Hypothetical supply for a private physical check. Keep the exact
     * immutable bindings, but do not publish this as an executable order. */
    GraphPlan<K> fundedForVerification() {
        return ownedRefill(this, steps, recipes, initial, Map.of(), Result.FEASIBLE, searchNodes);
    }

    /** Transfer validated private refill builders. Callers must never mutate
     * them again; the public constructor retains its defensive copies and
     * amount validation. Metadata proofs from the old word are not inherited. */
    static <K> GraphPlan<K> ownedRefill(GraphPlan<K> original, PlanStep steps,
                                      Map<String, GraphRecipe<K>> recipes, Map<K, BigInteger> initial,
                                      Map<K, BigInteger> missing, Result result, long searchNodes) {
        return new GraphPlan<>(original, steps, recipes, initial, missing, result, searchNodes, original.planningNanos);
    }

    /** Same word and bindings after a fresh stock, seed, startup and force
     * check. Keep immutable execution indices only. A prior order's supply
     * boundaries, options and optimality claims have no authority here. */
    GraphPlan<K> replayed(PlanVerification<K> verification, long work, long nanos) {
        if (!verification.verified(this)) throw new IllegalStateException("Missing replay verification");
        var copy = new GraphPlan<>(this, steps, recipes, initial, Map.of(),
                Result.FEASIBLE_NOT_PROVEN_OPTIMAL, work, nanos);
        copy.netProductionVerified = verification.verifiedDelta(target).compareTo(BigInteger.valueOf(amount)) >= 0;
        return copy;
    }

    /** Publish the same validated physical word with request-level statistics.
     * The caller owns the result scope, alternatives and optimality claim. */
    GraphPlan<K> reported(Result result, long work, long nanos) {
        return new GraphPlan<>(this, steps, recipes, initial, missing, result, work, nanos).initializeSources(this);
    }

    /** Only the status and counters change. A narrower domain must use
     *  reported/restrictedChoice and establish its own proof and alternative scope. */
    GraphPlan<K> reportedInDomain(Result status, long work, long nanos) {
        return new GraphPlan<>(this, seedOptimality, status, work, nanos);
    }

    private GraphPlan(GraphPlan<K> original, PlanStep steps, Map<String, GraphRecipe<K>> recipes,
                      Map<K, BigInteger> initial, Map<K, BigInteger> missing, Result result, long searchNodes, long nanos) {
        this.target = original.target;
        this.amount = original.amount;
        this.preserveSeeds = original.preserveSeeds;
        this.steps = steps;
        this.recipes = recipes == original.recipes ? recipes : Collections.unmodifiableMap(recipes);
        this.initial = initial == original.initial ? initial : ReceiptAmounts.freeze(initial);
        this.seeds = original.seeds;
        this.alternativesLimited = original.alternativesLimited;
        this.missing = missing == original.missing ? missing : ReceiptAmounts.freeze(missing);
        this.result = result;
        this.seedOptimality = null;
        this.refillOptimality = null;
        this.searchNodes = searchNodes;
        this.planningNanos = nanos;
        // Only a pure result/deficit annotation keeps the physical proof.
        // A changed word, bindings or funded prefix must be checked anew.
        boolean sameProgram = steps == original.steps && recipes == original.recipes && initial == original.initial;
        this.netProductionVerified = sameProgram && original.netProductionVerified;
        this.netPrefixVerified = sameProgram && original.netPrefixVerified;
        this.loansListed = sameProgram && original.loansListed;
        this.targetAdvanceVerified = sameProgram && original.targetAdvanceVerified;
        if (steps == original.steps) {
            exactTimes = original.exactTimes;
            if (recipes == original.recipes) {
                executionDependencies = original.executionDependencies;
                jitGraph = original.jitGraph;
                shape = original.shape;
                allBindingsUsed = original.allBindingsUsed;
            }
        }
    }

    /** Owner-only certificate after funded physical/startup verification and
     * summary.delta(target) >= amount. It certifies this main word, not options. */
    // Unlike a net delta from assembly this also covers every inventory
    // prefix, delivery and retained seed. It says nothing about whether
    // the current request can supply the initial stock or use these bindings.
    void retainNetPrefix(PlanVerification<K> replay) {
        if (replay.provesNetPrefix(this)) {
            netPrefixVerified = true;
            if (replay.exactTarget()) targetAdvanceVerified = true;
            if (replay.loansListed()) loansListed = true;
        }
    }

    boolean loansListed() { return loansListed; }
    boolean netPrefixVerified() { return netPrefixVerified; }

    // A target advance must equal max(prefix, final goal - gain). Mere
    // feasibility tolerates surplus inventory and cannot authorize a debt.
    boolean targetAdvanceVerified() { return targetAdvanceVerified; }

    void markNetProductionVerified(PlanVerification<K> paid) {
        if (!paid.provesNetPrefix(this)) return;
        netProductionVerified = netPrefixVerified = true;
        if (paid.loansListed()) loansListed = true;
        if (paid.exactTarget()) targetAdvanceVerified = true;
    }

    void retainNetAssembly(AllocationSearch.Candidate<K> paid) {
        // This assembly priced every input from the exact same summary.
        if (paid.proposed != this || paid.witness != steps)
            throw new IllegalArgumentException("Different physical assembly");
        allBindingsUsed = paid.allBindingsUsed();
        if (paid.summary.delta(target).compareTo(BigInteger.valueOf(amount)) >= 0)
            netProductionVerified = targetAdvanceVerified = true;
    }

    void verifyFunding(boolean allowReuse) {
        if (allowReuse && fundingChecked) return;
        PlanVerifier.checkFunding(this);
        fundingChecked = true;
    }

    void markNetProductionVerified() { netProductionVerified = true; }
    boolean netProductionVerified() { return netProductionVerified; }

    /**
     * Verified execution after supplying this plan's deficits, without a proof
     * that omitted alternatives cannot fulfill the original order. Never a
     * currently executable plan or a necessary/minimal-material certificate.
     */
    public boolean conditionalPreview() {
        return result == Result.INCOMPLETE_MODEL && !missing.isEmpty();
    }

    public Map<String, Long> patternTimes() {
        return ExactAmounts.longView(patternTimesExact());
    }

    public Map<String, BigInteger> patternTimesExact() {
        Map<String, BigInteger> cached = exactTimes;
        if (cached != null) return cached;
        exactTimes = PlanCountComputation.of(steps);
        return exactTimes;
    }
}
