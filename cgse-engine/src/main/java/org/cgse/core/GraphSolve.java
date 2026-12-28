// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Retains demand propagation and the current region's search across work slices. */
final class GraphSolve<K> implements AutoCloseable {

    private final GraphCompiler.Compiled<K> graph;
    private Collection<GraphRecipe<K>> startupRecipes;
    private Set<String> startupExcluded = Set.of();
    private final K target;
    private final long amount, started;
    private final Map<K, Long> stock;
    private final Map<K, Long> catalystStock;
    private final Map<K, Long> requiredSeeds;
    private final Set<K> external;
    private final boolean preserve, forceCraft;
    private final GraphMode mode;
    private final PlanningBudget budget;
    private final Map<K, BigInteger> demand = new LinkedHashMap<>();
    private final Map<K, Long> seeds = new LinkedHashMap<>();
    private final List<PlanStep> reversed = new ArrayList<>();
    private boolean targetProduced;
    private boolean consumeTargetSeed;
    private boolean regionScout;
    private boolean deferMissingStartup;
    private int regionIndex;
    private RegionSelection<K> selection;
    private RegionSelection.Choice<K> selected;
    private GraphRecipe<K> ordinary;
    private Iterator<Map.Entry<K, Long>> ordinaryEntries;
    private BigInteger ordinaryCount;
    private int ordinaryPhase;
    private GraphDemandProgram<K> demandProgram;
    private GraphDemandProgram.Ports<K> ordinaryPorts;
    private int ordinaryPort;
    private Iterator<K> applying;
    private PlanAssembly<K> assembly;
    private GraphPlan<K> result;
    private SequenceSummary<K> assembled;
    private boolean forcedInputs;
    private boolean orderedBatches = true;

    boolean forcedInputs() { return forcedInputs; }
    private Map<K, Long> startupLoans = Map.of();
    private GraphCompiler.Region<K> unresolvedRegion;
    private final CatalystPolicy catalystPolicy;

    GraphSolve(GraphCompiler.Compiled<K> graph, K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> requiredSeeds,
               boolean preserve, boolean forceCraft, PlanningBudget budget, long started, CatalystPolicy catalystPolicy, Map<K, Long> catalystStock) {
        this(graph, target, amount, stock, external, requiredSeeds, preserve, forceCraft, budget, started, catalystPolicy, catalystStock, GraphMode.FULL);
    }

    GraphSolve(GraphCompiler.Compiled<K> graph, K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> requiredSeeds,
               boolean preserve, boolean forceCraft, PlanningBudget budget, long started, CatalystPolicy catalystPolicy, Map<K, Long> catalystStock, GraphMode mode) {
        this.mode = mode;
        this.graph = graph;
        startupRecipes = graph.recipes().values();
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.catalystStock = catalystStock;
        this.requiredSeeds = requiredSeeds;
        this.external = external;
        this.preserve = preserve;
        this.forceCraft = forceCraft;
        this.budget = budget;
        this.started = started;
        this.catalystPolicy = catalystPolicy;
        targetProduced = !forceCraft;
        if (requiresProduction(target)) demand.put(target, BigInteger.valueOf(amount));
        requiredSeeds.forEach((key, count) -> {
            // Emission can maintain reserves even at a forced root.
            // PlanAssembly still bills every physical opening requirement.
            if (!external.contains(key)) demand.merge(key, BigInteger.valueOf(count), BigInteger::add);
        });
        seeds.putAll(requiredSeeds);
    }

    private CatalystWaves<K> waves;

    void regroup(CatalystWaves<K> waves) { this.waves = waves; }

    GraphSolve<K> startupCatalog(Collection<GraphRecipe<K>> available, Set<String> excluded) {
        if (regionIndex != 0) throw new IllegalStateException("Graph solve already started");
        startupRecipes = available; startupExcluded = excluded;
        return this;
    }

    /** Optional stock views scout complex regions; the full graph retains its normal quotas. */
    GraphSolve<K> scoutRegions() {
        if (regionIndex != 0) throw new IllegalStateException("Graph solve already started");
        regionScout = true;
        return this;
    }

    GraphSolve<K> deferMissingStartup() {
        if (regionIndex != 0) throw new IllegalStateException("Graph solve already started");
        deferMissingStartup = true; return this;
    }

    Map<K, Long> startupLoans() { return startupLoans; }

    /** Retry the same binding against the gross-output lower bound only
     * after the net-output attempt. A singleton needs real opening stock:
     * a hypothetical purchase cannot contribute to forced production. */
    static <K> boolean canUseOpening(GraphCompiler.Compiled<K> graph, K target, Map<K, Long> stock,
                                     Map<K, Long> seeds, boolean preserve) {
        for (var region : graph.regions()) {
            if (!region.cyclic()) continue;
            if (region.recipes().size() > 1) {
                if (!preserve && region.recipes().stream().anyMatch(r -> r.executionOutputs().containsKey(target)))
                    return true;
            } else {
                var recipe = region.recipes().get(0);
                long need = recipe.inputs().getOrDefault(target, 0L);
                if (need == 0 || recipe.outputs().getOrDefault(target, 0L) <= need) continue;
                var have = PlanningInventory.exactAmount(stock, target);
                long reserve = Math.max(seeds.getOrDefault(target, 0L), preserve ? need : 0L);
                if (have.compareTo(BigInteger.valueOf(need)) >= 0 &&
                        have.compareTo(BigInteger.valueOf(reserve)) > 0) return true;
            }
        }
        return false;
    }

    GraphSolve<K> allowTargetSeedConsumption(boolean allow) {
        if (regionIndex != 0) throw new IllegalStateException("Graph solve already started");
        consumeTargetSeed = allow;
        return this;
    }

    GraphSolve<K> program(GraphDemandProgram<K> program) {
        if (program != null && program.topology != graph.regions()) throw new IllegalArgumentException("Foreign demand program");
        if (regionIndex != 0) throw new IllegalStateException("Graph solve already started");
        demandProgram = program;
        return this;
    }

    boolean step() {
        if (result != null) { budget.checkCancellation(); return true; }
        budget.phase(PlanningBudget.Phase.SOLVE);
        if (assembly != null) {
            if (assembly.step()) {
                result = assembly.result();
                startupLoans = assembly.startupLoans();
                assembled = assembly.completedSummary();
                forcedInputs = assembly.forcedInputs();
                assembly.close();
                assembly = null;
            }
            return result != null;
        }
        if (ordinary != null) {
            // Like MAX_FAST's compiled ordinary-node path, advance a small batch
            // of deterministic arithmetic without re-entering the whole planner
            // for every input/output. Keep the frontier and per-operation limits.
            for (int operation = 0; operation < 32 && ordinary != null; operation++) {
                budget.check();
                ordinaryStep();
            }
            return false;
        }
        if (applying != null) {
            budget.check();
            if (applying.hasNext()) {
                K key = applying.next();
                if (!requiresProduction(key)) return false;
                BigInteger runs = selected.runs();
                BigInteger change = selected.summary().delta(key);
                BigInteger required = selected.summary().required(key).add(change.negate().max(BigInteger.ZERO).multiply(runs.subtract(BigInteger.ONE)));
                long additionalSeed = Math.max(0, selected.seeds().getOrDefault(key, 0L) - requiredSeeds.getOrDefault(key, 0L));
                BigInteger goal = demand.getOrDefault(key, BigInteger.ZERO).add(BigInteger.valueOf(additionalSeed));
                demand.put(key, required.max(goal.subtract(change.multiply(runs))).max(BigInteger.ZERO));
                return false;
            }
            if (selected.body() instanceof PlanStep.Batch batch) reversed.add(PlanStep.batch(batch.recipe(), selected.runs().multiply(BigInteger.valueOf(batch.runs()))));
            else reversed.add(PlanStep.repeat(selected.body(), selected.runs()));
            applying = null;
            selected = null;
            return false;
        }
        if (selection != null) {
            if (!selection.step()) return false;
            orderedBatches = false;
            selected = selection.result();
            selection.close();
            selection = null;
            if (selected == null) {
                var region = graph.regions().get(regionIndex - 1);
                unresolvedRegion = region;
                budget.note("region", "no_witness; index=" + (regionIndex - 1) + "; recipes=" + region.recipes().size() +
                        "; cyclic=" + region.cyclic() + "; ids=" + region.recipes().stream().limit(6).map(GraphRecipe::id).toList());
                result = failure(GraphPlan.Result.UNKNOWN);
                return true;
            }
            if (selected.runs().signum() == 0) {
                selected = null;
                return false;
            }
            if (selected.summary().delta(target).signum() > 0) targetProduced = true;
            selected.seeds().forEach((key, count) -> seeds.merge(key, count, Math::max));
            applying = selected.summary().delta().keySet().iterator();
            return false;
        }
        budget.check();
        if (regionIndex < graph.regions().size()) {
            var region = graph.regions().get(regionIndex++);
            if (mode == GraphMode.ACYCLIC && region.cyclic())
                throw new IllegalArgumentException("ACYCLIC solve cannot execute a production cycle");
            if (!region.cyclic() && region.recipes().size() == 1 &&
                    !region.recipes().get(0).hasInputReturns()) {
                ordinary = region.recipes().get(0);
                ordinaryPorts = demandProgram == null ? null : demandProgram.region(regionIndex - 1);
                ordinaryPort = 0;
                ordinaryEntries = ordinaryPorts == null ? ordinary.outputs().entrySet().iterator() : null;
                ordinaryCount = BigInteger.ZERO;
                ordinaryPhase = 0;
            } else {
                selection = new RegionSelection<>(region, demand, stock, target, amount,
                    preserve && mode == GraphMode.FULL, forceCraft && !targetProduced, external, budget, catalystPolicy, catalystStock)
                    .allowTargetSeedConsumption(consumeTargetSeed).seedCredits(requiredSeeds).scoutRegions(regionScout);
                if (startupRecipes instanceof GraphRecipeCatalog<?> catalog) selection.startupSources(catalog);
                if (waves != null && region.cyclic()) selection.regroup(waves);
            }
        } else if (!targetProduced) {
            budget.note("selected_graph", "target_not_produced; target=" + target + "; recipes=" + graph.recipes().size() + "; force_craft=" + forceCraft);
            result = failure(GraphPlan.Result.UNKNOWN);
        } else {
            Collections.reverse(reversed);
            assembly = new PlanAssembly<>(target, amount, preserve, new PlanStep.Sequence(reversed), graph.recipes(),
                    seeds, stock, external, graph, budget, started, catalystPolicy, mode,
                    orderedBatches && reversed.size() > 1).startupCatalog(startupRecipes, startupExcluded)
                    .deferMissingStartup(deferMissingStartup);
        }
        return result != null;
    }

    /** Exact one-recipe DAG propagation; the final serial witness is still independently verified. */
    private void ordinaryStep() {
        if (ordinaryPorts != null) {
            boolean input = ordinaryPhase == 1;
            int at = input ? ordinaryPort : ordinaryPorts.inputs() + ordinaryPort;
            int end = input ? ordinaryPorts.inputs() : ordinaryPorts.amounts().length;
            if (at < end) {
                ordinaryValue(ordinaryPorts.keys().get(at), ordinaryPorts.amounts()[at]);
                ordinaryPort++;
                return;
            }
        } else if (ordinaryEntries.hasNext()) {
            var entry = ordinaryEntries.next();
            ordinaryValue(entry.getKey(), BigInteger.valueOf(entry.getValue()));
            return;
        }
        ordinaryPort = 0;
        if (ordinaryPhase == 0) {
            if (ordinaryCount.signum() == 0) {
                ordinary = null;
                return;
            }
            if (ordinaryPorts == null) ordinaryEntries = ordinary.inputs().entrySet().iterator();
            ordinaryPhase = 1;
        } else if (ordinaryPhase == 1 && ordinary.outputs().size() > 1) {
            if (ordinaryPorts == null) ordinaryEntries = ordinary.outputs().entrySet().iterator();
            ordinaryPhase = 2;
        } else {
            if (ordinary.outputs().containsKey(target)) targetProduced = true;
            var step = PlanStep.batch(ordinary.id(), ordinaryCount);
            orderedBatches &= ordinary.outputs().size() == 1 && step instanceof PlanStep.Batch;
            reversed.add(step);
            ordinary = null;
        }
    }

    // An external key can still appear as a co-product in this branch.
    // Keep the physical ports for assembly, not an upstream production goal.
    private boolean requiresProduction(K key) {
        return external.isEmpty() || !external.contains(key) || forceCraft && key.equals(target);
    }

    private void ordinaryValue(K key, BigInteger quantity) {
        if (!requiresProduction(key)) return;
        if (ordinaryPhase == 1) {
            demand.merge(key, scaled(quantity), BigInteger::add);
            return;
        }
        var need = demand.getOrDefault(key, BigInteger.ZERO);
        if (ordinaryPhase == 0) {
            var gap = need.subtract(PlanningInventory.exactAmount(stock, key));
            if (forceCraft && !targetProduced && key.equals(target)) gap = gap.max(BigInteger.valueOf(amount));
            if (gap.signum() > 0)
                ordinaryCount = ordinaryCount.max(quantity.equals(BigInteger.ONE) ? gap : CheckedAmounts.ceilDiv(gap, quantity));
            // One output fixes the lot count. Disjoint inputs cannot alter its
            // demand, so settle it now. Co-products need the final maximum.
            if (ordinary.outputs().size() > 1 || ordinaryCount.signum() == 0) return;
        }
        demand.put(key, need.subtract(scaled(quantity)).max(BigInteger.ZERO));
    }

    private BigInteger scaled(BigInteger quantity) {
        return quantity.equals(BigInteger.ONE) ? ordinaryCount : quantity.multiply(ordinaryCount);
    }

    private GraphPlan<K> failure(GraphPlan.Result reason) {
        return new GraphPlan<>(target, amount, preserve, new PlanStep.Sequence(List.of()), Map.of(), Map.of(), Map.of(), Map.of(), reason,
                budget.nodes(), System.nanoTime() - started);
    }

    /** A local cutoff identifies a repair boundary, never a forbidden source set. */
    GraphCompiler.Region<K> unresolvedRegion() {
        return unresolvedRegion;
    }

    GraphPlan<K> result() {
        if (result == null) throw new IllegalStateException("Solve incomplete");
        return result;
    }

    PlanVerification.Fold<K> retainAssembly() {
        if (assembled == null) return null;
        long bytes = PlanVerification.Fold.bytesOf(assembled);
        return budget.tryReserve(bytes) ? new PlanVerification.Fold<>(result.steps(), result.recipes(), assembled, bytes) : null;
    }

    @Override
    public void close() {
        assembled = null;
        if (selection != null) selection.close();
        selection = null;
        if (assembly != null) assembly.close();
        assembly = null;
    }
}
