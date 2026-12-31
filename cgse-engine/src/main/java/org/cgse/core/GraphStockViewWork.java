// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Positive-only demand refinement over request-local compiled graphs. */
final class GraphStockViewWork<K> implements AutoCloseable {

    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount, started;
    private final Map<K, Long> stock;
    private Map<K, Long> seeds;
    private final Set<K> external;
    private final Set<String> baseExcluded, excluded = new LinkedHashSet<>();
    // All views share the immutable inventory. A view owns only the stock
    // leaves it has opened after actually observing a shortfall.
    private final Set<K> opened = new HashSet<>();
    private final Map<K, Set<String>> triedSources = new LinkedHashMap<>();
    private final Map<K, GraphRecipe<K>> sourceHints = new LinkedHashMap<>();
    private final boolean preserve, force;
    private final CatalystPolicy policy;
    private final PlanningBudget budget;
    private GraphSourceRanking<K> ranking;
    private final java.util.function.Supplier<GraphSourceRanking<K>> rankingFactory;
    private GraphCompilation<K> compiling;
    // Immutable non-default source ordinals shared with the compiler.
    // A forced workspace trim can rewind just this round, once, without
    // repeating source selection or dropping any completed repair.
    private Map<K, Integer> route;
    private GraphSourceAssignment<K> assignment;
    private boolean compacted;
    private GraphCompiler.Compiled<K> graph;
    private GraphSolve<K> solving;
    private GraphPlan<K> result;
    private GraphPlan<K> repairCandidate;
    private Map<K, Long> startupLoans = Map.of();
    private long startupLoanMemory;
    private GraphSeedEntries<K> entryRepair;
    private GraphStockViewWork<K> fork;
    private boolean forkTried;
    private long memory, graphMemory, compileMemory;
    private final int variant;
    private boolean multipleSources;
    private int rounds;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private long completedWork, roundCost;
    private int missingKeys = -1, stalledRounds;
    private boolean unresolvedRound;
    private boolean initialized, done, closed, validationRejected, triedTargetSeedConsumption;
    private GraphSupportNeighborhood<K> neighborhood;

    GraphStockViewWork<K> neighborhood(GraphSupportNeighborhood<K> neighborhood) {
        this.neighborhood = neighborhood;
        return this;
    }

    GraphStockViewWork(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                       Set<K> external, Map<K, Long> seeds, Set<String> excluded,
                       boolean preserve, boolean force, CatalystPolicy policy, PlanningBudget budget, long started,
                       int variant, java.util.function.Supplier<GraphSourceRanking<K>> rankingFactory) {
        this.compiler = compiler;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.external = external;
        this.seeds = seeds;
        this.baseExcluded = excluded;
        this.preserve = preserve;
        this.force = force;
        this.policy = policy;
        this.budget = budget;
        this.started = started;
        this.variant = variant;
        this.rankingFactory = rankingFactory;
    }

    private long usedWork() {
        return service.search();
    }

    private void check() {
        budget.check();
    }

    private void reserve(long bytes) {
        if (!budget.tryReserve(bytes)) throw Stopped.INSTANCE;
        memory += bytes;
    }

    private boolean stockLeaf(K key) {
        return !(force && target.equals(key)) && stock.getOrDefault(key, 0L) > 0 && !opened.contains(key);
    }

    boolean step() {
        try (var costs = budget.trace(compilationActive() ? PlanningCostTrace.Stage.PREPARE : PlanningCostTrace.Stage.SEARCH)) {
            return stepMeasured();
        }
    }

    private boolean stepMeasured() {
        String previousFailure = budget.failureDetail();
        try (var visit = service.enter(budget)) {
            if (done) return true;
            if (compiling == null && assignment == null) check();
            if (!initialized) {
                reserve(1024L + 96L * seeds.size() + 128L * baseExcluded.size());
                seeds = new LinkedHashMap<>(seeds);
                for (String id : baseExcluded) {
                    check();
                    excluded.add(id);
                }
                if (variant != 0) {
                    ranking = rankingFactory.get();
                    if (ranking == null) throw Stopped.INSTANCE;
                }
                initialized = true;
            }
            if (ranking != null && !ranking.step()) return false;
            return advance();
        } catch (Stopped ignored) {
            done = true;
            return true;
        } catch (PlanningBudget.Exhausted failure) {
            if (failure.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw failure;
            // Optional view admission cannot discard the retained full search.
            budget.failureDetail(previousFailure);
            budget.note("stock_view", "workspace_declined; original_frontier_retained");
            done = true;
            return true;
        }
    }

    private boolean advance() {
        if (validationRejected) {
            validationRejected = false;
            clearStartupLoans();
            // A final-validator rejection belongs to this witness. Keep the
            // compiled graph for a different execution policy before changing
            // its sources; identical counts do not imply identical execution.
            if (compiler.mode() == GraphMode.FULL && !triedTargetSeedConsumption && force && !external.contains(target) &&
                    GraphSolve.canUseOpening(graph, target, stock, seeds, preserve)) {
                triedTargetSeedConsumption = true;
                solving = new GraphSolve<>(graph, target, amount, stock, external, seeds, preserve, force,
                        budget, started, policy, stock, compiler.mode()).program(compiler.demandProgram(graph, budget))
                        .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), baseExcluded)
                        .scoutRegions().deferMissingStartup().allowTargetSeedConsumption(true);
                budget.note("stock_view", "retry_rejected_witness; same_sources; variant=" + variant);
                return false;
            }
            boolean refined = changeSources(java.util.List.of(target), true);
            if (!refined) refined = changeSources(graph.selected().keySet(), true);
            budget.release(graphMemory);
            graphMemory = 0;
            graph = null;
            if (!refined) return done = true;
        }
        if (compiling != null) {
            if (!compiling.step()) return false;
            graph = compiling.result();
            compiling.close();
            compiling = null;
            budget.release(compileMemory);
            compileMemory = 0;
            long bytes = graph.estimatedBytes();
            if (!budget.tryReserve(bytes)) throw Stopped.INSTANCE;
            graphMemory = bytes;
            triedTargetSeedConsumption = false;
            solving = new GraphSolve<>(graph, target, amount, stock, external, seeds, preserve, force,
                    budget, started, policy, stock, compiler.mode()).program(compiler.demandProgram(graph, budget))
                    .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), baseExcluded).scoutRegions().deferMissingStartup();
            return false;
        }
        if (compacted && solving == null && graph == null && route != null) {
            beginCompilation();
            budget.note("stock_view", "resume_checkpoint; round=" + rounds + "; variant=" + variant);
            return false;
        }
        GraphCompiler.Region<K> unresolved = null;
        GraphPlan<K> candidate = repairCandidate;
        repairCandidate = null;
        boolean entryChecked = entryRepair != null, entryRefined = false;
        if (entryRepair != null) {
            if (!entryRepair.step()) {
                repairCandidate = candidate;
                return false;
            }
            for (var entry : entryRepair.entries()) {
                check();
                K key = entry.key();
                if (!sourceHints.containsKey(key)) reserve(160);
                sourceHints.put(key, entry.recipe());
                var tried = triedSources.get(key);
                if (tried == null) {
                    reserve(160);
                    tried = new HashSet<>();
                    triedSources.put(key, tried);
                }
                String previous = graph.selected().get(key).id();
                if (!tried.contains(previous)) {
                    reserve(96);
                    tried.add(previous);
                }
                entryRefined = true;
            }
            if (entryRefined) budget.note("stock_view", "funded_seed_entries; sources=" + entryRepair.entries().size());
            entryRepair.close();
            entryRepair = null;
        }
        if (solving != null) {
            if (!solving.step()) return false;
            candidate = solving.result();
            startupLoans = solving.startupLoans();
            startupLoanMemory = 96L * startupLoans.size();
            reserve(startupLoanMemory);
            unresolved = solving.unresolvedRegion();
            solving.close();
            solving = null;
            releaseRoute();
            long spent = Math.max(1, usedWork() - completedWork);
            completedWork = usedWork();
            roundCost = roundCost == 0 ? spent : (3 * roundCost + spent) / 4;
            unresolvedRound = candidate.result() == GraphPlan.Result.UNKNOWN;
            if (unresolvedRound) {
                // Keep the last measured deficit for the next round's trend,
                // but do not score this inconclusive graph as if that old
                // preview still applied. Fair turns can continue its search.
                stalledRounds = Math.min(8, stalledRounds + 1);
            } else {
                int missing = candidate.missingExact().size();
                stalledRounds = missingKeys >= 0 && missing >= missingKeys ? stalledRounds + 1 : 0;
                missingKeys = missing;
            }
            budget.note("stock_view", "round=" + rounds + "; variant=" + variant + "; recipes=" + graph.recipes().size() +
                    "; result=" + candidate.result() + "; missing_keys=" + candidate.missingExact().size());
            if (neighborhood != null) neighborhood.offer(compiler, graph, candidate);
            if (candidate.feasible()) {
                result = candidate;
                budget.note("stock_view", "witness; rounds=" + rounds + "; recipes=" + graph.recipes().size() +
                        "; variant=" + variant + "; work=" + usedWork());
                done = true;
                return true;
            }
        }
        if (candidate != null) {
            // UNKNOWN has no missing-material preview. Keep the failed region
            // as a local diversification hint instead of retiring this view.
            // Other selected sources stay intact; the full catalog is unchanged.
            boolean refined = entryRefined || unresolved != null && changeRegionSource(unresolved);
            for (K key : candidate.missingExact().keySet()) {
                check();
                if (!compiler.producers(key).isEmpty() && stockLeaf(key)) {
                    reserve(96);
                    opened.add(key);
                    refined = true;
                    // A stock cut may have hidden the producer of the last
                    // startup token. Expand its leaf and carry the newly
                    // verified reserve into this view's demand, rather than
                    // repeatedly proposing the same exhausting word.
                    // Region working catalysts belong to the discarded word;
                    // they must not become obligations for its replacement.
                    if (preserve && startupLoans.containsKey(key)) {
                        if (!seeds.containsKey(key)) reserve(96);
                        seeds.merge(key, startupLoans.get(key), Math::max);
                    }
                }
            }
            if (!refined && (candidate.result() == GraphPlan.Result.MISSING_INPUT ||
                    candidate.result() == GraphPlan.Result.MISSING_SEED) && (variant < 6 || variant >= 8)) {
                if (compiler.mode() == GraphMode.FULL && variant == 9 && !entryChecked) {
                    entryRepair = new GraphSeedEntries<>(compiler, graph, candidate.missingExact().keySet(), stock,
                            external, excluded, triedSources, budget);
                    repairCandidate = candidate;
                    return false;
                }
                if ((variant == 1 || variant == 2) && !forkTried) {
                    forkTried = true;
                    fork = forkConsumerRepair(candidate);
                }
                refined = changeMissingSources(candidate);
                if (!refined && fork != null) {
                    // No alternative producer: both children would take the
                    // same consumer repair, so keep only the existing view.
                    fork.close();
                    fork = null;
                    forkTried = false;
                }
            }
            if (!refined) {
                // A missing input only rejects this heuristic view. Trying a
                // different consumer never contributes a full-catalog nogood.
                for (var recipe : graph.recipes().values()) {
                    check();
                    if (excluded.contains(recipe.id())) continue;
                    if (recipe.executionOutputs().containsKey(target)) {
                        boolean alternative = false;
                        for (var source : compiler.producers(target)) {
                            check();
                            if (source != recipe && !excluded.contains(source.id())) {
                                alternative = true;
                                break;
                            }
                        }
                        if (!alternative) continue;
                    }
                    for (K key : recipe.inputs().keySet()) {
                        check();
                        if (candidate.missingExact().containsKey(key)) {
                            reserve(96);
                            refined |= excluded.add(recipe.id());
                            break;
                        }
                    }
                }
            }
            budget.release(graphMemory);
            graphMemory = 0;
            graph = null;
            clearStartupLoans();
            if (!refined) {
                done = true;
                return true;
            }
        }
        if (assignment == null) assignment = new GraphSourceAssignment<>(compiler, target, amount, stock,
                seeds.keySet(), seeds, key -> stockLeaf(key) || external.contains(key), excluded, triedSources,
                sourceHints, force, variant == 2 || variant == 4 || variant == 6 || variant == 9, variant == 3, budget);
        boolean ready = assignment.step(ranking);
        multipleSources |= assignment.multipleSources();
        if (!ready) return false;
        var choices = assignment.result();
        if (choices == null) throw Stopped.INSTANCE;
        reserve(160L * choices.size());
        route = Map.copyOf(choices);
        assignment.close();
        assignment = null;
        compacted = false;
        beginCompilation();
        rounds++;
        return false;
    }

    private void beginCompilation() {
        // The owner cannot change opened until this round has completed.
        long bytes = 512L + 96L * excluded.size();
        if (!budget.tryReserve(bytes)) throw Stopped.INSTANCE;
        compileMemory = bytes;
        compiling = new GraphCompilation<>(compiler, target, seeds.keySet(), route, excluded, this::stockLeaf, budget);
    }

    private void releaseRoute() {
        if (route == null) return;
        long bytes = 160L * route.size();
        budget.release(bytes);
        memory -= bytes;
        route = null;
    }

    boolean uses(GraphSourceRanking<K> index) { return ranking == index; }

    long discardableBytes() {
        return done || result != null || repairCandidate != null || validationRejected ? 0 :
                memory + graphMemory + compileMemory + (assignment == null ? 0 : assignment.bytes());
    }

    void detach(GraphSourceRanking<K> index) {
        if (ranking == index) ranking = null;
    }

    boolean compact() {
        // No proposal awaiting validation, no retry of a different execution
        // policy and no completed evidence is ever a checkpoint victim.
        if (route == null || compacted || done || solving == null && compiling == null) return false;
        if (compiling != null) compiling.close();
        if (solving != null) solving.close();
        compiling = null;
        solving = null;
        graph = null;
        budget.release(compileMemory + graphMemory);
        graphMemory = compileMemory = 0;
        compacted = true;
        return true;
    }

    /** Keep both repair choices without repeating their common expansion. */
    private GraphStockViewWork<K> forkConsumerRepair(GraphPlan<K> candidate) {
        var branch = new GraphStockViewWork<>(compiler, target, amount, stock, external, seeds, baseExcluded,
                preserve, force, policy, budget, started, variant == 2 ? 6 : 7, rankingFactory).neighborhood(neighborhood);
        try {
            branch.reserve(1024L + 96L * (opened.size() + (long) seeds.size()) + 128L * excluded.size());
            branch.seeds = new LinkedHashMap<>(seeds);
            branch.startupLoans = startupLoans;
            branch.startupLoanMemory = startupLoanMemory;
            branch.reserve(startupLoanMemory);
            long copiedEntries = (long) opened.size() + excluded.size() + seeds.size();
            branch.opened.addAll(opened);
            branch.excluded.addAll(excluded);
            branch.reserve(160L * sourceHints.size());
            branch.sourceHints.putAll(sourceHints);
            for (var entry : triedSources.entrySet()) {
                check();
                branch.reserve(160L + 96L * entry.getValue().size());
                branch.triedSources.put(entry.getKey(), new HashSet<>(entry.getValue()));
                copiedEntries += entry.getValue().size();
            }
            // SCAN's second argument is bit width, not an element count. Merge
            // the quarter-unit copy cost into one charge, plus constant work
            // for retaining the immutable graph and repair metadata below.
            budget.charge(1 + (copiedEntries + 3) / 4);
            long bytes = graph.estimatedBytes();
            if (!budget.tryReserve(bytes)) throw Stopped.INSTANCE;
            branch.graphMemory = bytes;
            branch.graph = graph;
            branch.repairCandidate = candidate;
            branch.ranking = ranking;
            branch.initialized = true;
            branch.rounds = rounds;
            branch.roundCost = roundCost;
            branch.missingKeys = missingKeys;
            branch.stalledRounds = stalledRounds;
            branch.unresolvedRound = unresolvedRound;
            budget.note("stock_view", "fork_consumer_repair; round=" + rounds + "; reused_recipes=" + graph.recipes().size());
            return branch;
        } catch (Stopped ignored) {
            branch.close();
            return null;
        } catch (RuntimeException | Error failure) {
            branch.close();
            throw failure;
        }
    }

    GraphStockViewWork<K> takeFork() {
        var next = fork;
        fork = null;
        return next;
    }

    private void clearStartupLoans() {
        budget.release(startupLoanMemory); memory -= startupLoanMemory;
        startupLoanMemory = 0; startupLoans = Map.of();
    }

    private boolean changeMissingSources(GraphPlan<K> candidate) {
        return changeSources(candidate.missingExact().keySet(), false);
    }

    private boolean changeRegionSource(GraphCompiler.Region<K> region) {
        for (var recipe : region.recipes()) {
            for (K output : recipe.executionOutputs().keySet()) {
                check();
                if (graph.selected().get(output) == recipe && changeSources(java.util.List.of(output), true)) {
                    budget.note("stock_view", "repair_unresolved_region; recipes=" + region.recipes().size() + "; variant=" + variant);
                    return true;
                }
            }
        }
        return false;
    }

    private boolean changeSources(Iterable<K> keys, boolean firstOnly) {
        boolean changed = false;
        for (K key : keys) {
            check();
            var source = graph.selected().get(key);
            if (source == null) continue;
            Set<String> tried = triedSources.get(key);
            if (tried != null && tried.contains(source.id())) continue;
            for (var other : compiler.producers(key)) {
                check();
                if (other == source || excluded.contains(other.id()) || tried != null && tried.contains(other.id())) continue;
                if (tried == null) {
                    reserve(160);
                    tried = new HashSet<>();
                    triedSources.put(key, tried);
                }
                if (!tried.contains(source.id())) {
                    reserve(96);
                    tried.add(source.id());
                }
                sourceHints.remove(key);
                changed = true;
                if (firstOnly) return true;
                break;
            }
        }
        // An unfunded producer can be the wrong source, even when its consumers
        // are necessary. These per-key preferences belong only to this view;
        // they neither ban a recipe globally nor justify a catalog conflict.
        // A seed can have an alternative producer too. Keep the consumer-repair
        // fork: changing a producer is a proposal, not a proof against the old
        // producer or any other source combination.
        return changed;
    }

    GraphPlan<K> result() {
        return result;
    }

    void validationTicks(long ticks) { service.includeSearchTicks(ticks); }

    void feedback(CandidateFeedback feedback) {
        if (closed || result == null || !done) throw new IllegalStateException("No stock-view candidate awaiting validation");
        if (feedback == CandidateFeedback.ACCEPTED) {
            close();
            return;
        }
        // Both a rejected witness and an inconclusive proof may try another
        // source locally. Neither enters the full model's learned conflicts.
        result = null;
        done = false;
        validationRejected = true;
    }

    boolean fundedStartupPending() {
        return solving != null && solving.fundedStartupPending();
    }

    boolean compilationActive() {
        return compiling != null;
    }

    boolean refined() {
        return rounds > 1;
    }

    /** A pure chain has one route under every ranking. A failed attempt
     * can still open another stock leaf or require entry-seed repair. */
    boolean rankingUseful() {
        return multipleSources || roundCost != 0;
    }

    double estimatedRepairCost() {
        if (unresolvedRound || missingKeys < 0 || roundCost == 0) return Double.POSITIVE_INFINITY;
        long outstanding = Math.max(32_768, Math.max(roundCost, usedWork() - completedWork));
        return outstanding * (1.0 + missingKeys) * (1.0 + Math.min(8, stalledRounds));
    }

    private static final class Stopped extends RuntimeException {

        private static final Stopped INSTANCE = new Stopped();

        private Stopped() {
            super(null, null, false, false);
        }
    }

    @Override
    public void close() {
        closed = true;
        if (fork != null) fork.close();
        fork = null;
        repairCandidate = null;
        if (entryRepair != null) entryRepair.close();
        entryRepair = null;
        if (compiling != null) compiling.close();
        compiling = null;
        ranking = null;
        if (assignment != null) assignment.close();
        assignment = null;
        budget.release(graphMemory + memory + compileMemory);
        graphMemory = memory = compileMemory = 0;
        startupLoanMemory = 0; startupLoans = Map.of();
        route = null;
        seeds = Map.of();
        graph = null;
        if (solving != null) solving.close();
        solving = null;
        opened.clear();
        excluded.clear();
        triedSources.clear();
        sourceHints.clear();
        done = true;
    }
}
