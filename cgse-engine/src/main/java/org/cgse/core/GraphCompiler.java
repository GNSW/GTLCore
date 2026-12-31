// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.IdentityHashMap;
import java.util.concurrent.CancellationException;

/** Immutable catalog index. Inventory changes do not invalidate the compiled structure. */
public final class GraphCompiler<K> {

    private final GraphRecipeCatalog<K> catalog;
    private final GraphMode mode;
    private final List<GraphRecipe<K>> verificationCatalog;
    private final Map<K, List<GraphRecipe<K>>> producers;
    private final Map<CacheKey<K>, CachedGraph<K>> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<CountKey<K>, CountCatalog<K>> countCatalogs = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<ClosureKey<K>, CountClosure<K>> countClosures = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<ClosureKey<K>, ClosureSize> countClosureLimits = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<GraphTopology<K>, List<Region<K>>> topologies = new LinkedHashMap<>(16, 0.75f, true);
    private long compiledWeight, topologyWeight;
    private long countClosureWeight;
    private long countCatalogWeight;
    private boolean countCatalogRequested, countCatalogReusable;
    private GraphCatalogIndex<K> catalogIndex;
    private GraphSourceIndex<K> sourceIndex;
    private boolean catalogIndexRequested, catalogIndexReusable;
    private final List<QuantityCertificate<K>> quantityCertificates = new ArrayList<>();
    private final Map<ConservationKey<K>, ConservationEntry<K>> conservationBases = new LinkedHashMap<>(16, 0.75f, true);
    private boolean preparingConservation;
    final CountSessions countSessions = new CountSessions();
    final CountRowTemplates rowTemplates = new CountRowTemplates();
    final CountRecoveryTemplates<K> recoveryTemplates = new CountRecoveryTemplates<>();
    private final List<DemandEntry<K>> demandPrograms = new ArrayList<>();
    private static final long DEMAND_CACHE_BYTES = 8L << 20;
    private boolean preparingDemand;
    private final Map<String, long[]> cacheCounters = new LinkedHashMap<>();
    private long activeSearches;

    /** Logical residency estimates, not an object census or a JVM heap limit. */
    public record CacheEntry(long entries, long weight, long estimatedBytes, long hits, long misses, long evictions) {
        CacheEntry plus(CacheEntry other) {
            return new CacheEntry(sum(entries, other.entries), sum(weight, other.weight), sum(estimatedBytes, other.estimatedBytes),
                    sum(hits, other.hits), sum(misses, other.misses), sum(evictions, other.evictions));
        }
    }

    /** Includes retained macro compilers once by identity. Concurrent observations are not atomic across compilers. */
    public record CacheMetrics(int compilers, long activeSearches, Map<String, CacheEntry> caches) {
        public CacheMetrics { caches = Map.copyOf(caches); }
        public long estimatedBytes() {
            return caches.values().stream().mapToLong(CacheEntry::estimatedBytes).reduce(0, GraphCompiler::sum);
        }
    }

    private static long sum(long a, long b) { return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b; }

    private <T> T lookup(String name, T value) {
        long[] counters = cacheCounters.computeIfAbsent(name, ignored -> new long[3]);
        int at = value == null ? 1 : 0;
        counters[at] = sum(counters[at], 1);
        return value;
    }

    // Under the compiler lock an expired order's material keys may
    // already be unusable. Unlink by iterator, without hashing them again.
    private <T, V> Map.Entry<T, V> evictOldest(Map<T, V> entries, String name) {
        var iter = entries.entrySet().iterator();
        var first = Map.Entry.copyOf(iter.next());
        iter.remove();
        evicted(name);
        return first;
    }

    private void evicted(String name) {
        long[] counters = cacheCounters.computeIfAbsent(name, ignored -> new long[3]);
        counters[2] = sum(counters[2], 1);
    }

    private CacheEntry entry(String name, long entries, long weight, long bytes) {
        long[] counters = cacheCounters.get(name);
        return new CacheEntry(entries, weight, bytes, counters == null ? 0 : counters[0],
                counters == null ? 0 : counters[1], counters == null ? 0 : counters[2]);
    }

    synchronized void searchOpened() { activeSearches++; }
    synchronized void searchClosed() {
        if (activeSearches == 0) throw new IllegalStateException("Unbalanced compiler search lifetime");
        activeSearches--;
    }

    private synchronized CacheMetrics localCacheMetrics() {
        Map<String, CacheEntry> values = new LinkedHashMap<>();
        long graphBytes = 0;
        for (var entry : cache.values()) graphBytes += entry.estimatedBytes();
        values.put("compiled", entry("compiled", cache.size(), compiledWeight, graphBytes));
        values.put("topology", entry("topology", topologies.size(), topologyWeight, 64L * topologyWeight));
        // Port-equivalent reuse borrows the existing bounded topology cache.
        values.put("topology_ports", entry("topology_ports", 0, 0, 0));
        values.put("count_catalog", entry("count_catalog", countCatalogs.size(), countCatalogWeight, 128L * countCatalogWeight));
        // Overlap reuse borrows existing count catalogs; it owns no extra cache.
        values.put("count_overlap", entry("count_overlap", 0, 0, 0));
        values.put("count_closure", entry("count_closure", countClosures.size(), countClosureWeight, 64L * countClosureWeight));
        long cutoffWeight = countClosureLimits.keySet().stream().mapToLong(k -> 1L + k.additional.size() + k.excluded.size()).sum();
        values.put("closure_cutoff", entry("closure_cutoff", countClosureLimits.size(), cutoffWeight, 128L * cutoffWeight));
        values.put("source_index", entry("source_index", sourceIndex == null ? 0 : 1,
                sourceIndex == null ? 0 : sourceIndex.recipes.size(), sourceIndex == null ? 0 : sourceIndex.bytes));
        long packedBytes = catalogIndex == null ? 0 : catalogIndex.estimatedBytes();
        values.put("catalog_index", entry("catalog_index", catalogIndex == null ? 0 : 1,
                catalogIndex == null ? 0 : catalogIndex.resourceCount(), packedBytes));
        values.put("startup_index", catalog.startupMetrics());
        long demandWeight = 0, demandBytes = 0;
        for (var demand : demandPrograms) {
            demandWeight += demand.weight();
            demandBytes += demand.bytes();
        }
        values.put("demand_program", entry("demand_program", demandPrograms.size(), demandWeight, demandBytes));
        values.put("demand_preparation", entry("demand_preparation", preparingDemand ? 1 : 0,
                0, preparingDemand ? GraphDemandProgram.MAX_BYTES : 0));
        long certificateWeight = quantityCertificates.stream().mapToLong(c -> c.weights.size() + c.excluded.size()).sum();
        values.put("quantity_certificate", entry("quantity_certificate", quantityCertificates.size(), certificateWeight, 192L * certificateWeight));
        long conservationWeight = 0, conservationBytes = 0;
        for (var item : conservationBases.entrySet()) {
            var kernel = item.getValue().kernel;
            conservationWeight += 1L + item.getKey().excluded.size() + (kernel == null ? 0 : kernel.weight);
            conservationBytes += conservationBytes(item.getKey(), item.getValue());
        }
        values.put("conservation_basis", entry("conservation_basis", conservationBases.size(), conservationWeight, conservationBytes));
        values.put("conservation_overlap", entry("conservation_overlap", 0, 0, 0));
        values.put("conservation_preparation", entry("conservation_preparation", preparingConservation ? 1 : 0,
                0, preparingConservation ? ConservationKernel.MAX_BYTES : 0));
        // Catalog recipes and user keys are shared immutable inputs. Count the
        // index containers here, not arbitrary host objects reachable from them.
        long catalogWeight = catalog.size() + producers.size() + producers.values().stream().mapToLong(List::size).sum();
        values.put("catalog", new CacheEntry(1, catalogWeight, 64L * catalogWeight, 0, 0, 0));
        return new CacheMetrics(1, activeSearches, values);
    }

    public CacheMetrics cacheMetrics() {
        Map<String, CacheEntry> aggregate = new LinkedHashMap<>();
        var seen = new IdentityHashMap<GraphCompiler<?>, Boolean>();
        var pending = new ArrayDeque<GraphCompiler<?>>();
        pending.add(this);
        long active = 0;
        while (!pending.isEmpty()) {
            var compiler = pending.removeFirst();
            if (seen.put(compiler, true) != null) continue;
            // Never hold a parent cache monitor while entering a child compiler.
            var local = compiler.localCacheMetrics();
            active = sum(active, local.activeSearches);
            local.caches.forEach((name, value) -> aggregate.merge(name, value, CacheEntry::plus));
            aggregate.merge("count_session", compiler.countSessions.cacheMetrics(), CacheEntry::plus);
            aggregate.merge("count_row_template", compiler.rowTemplates.cacheMetrics(), CacheEntry::plus);
            var recovery = compiler.recoveryTemplates.cacheMetrics();
            aggregate.merge("recovery_template", recovery.entry(), CacheEntry::plus);
            aggregate.merge("recovery_preparation", recovery.preparation(), CacheEntry::plus);
            pending.addAll(recovery.compilers());
        }
        return new CacheMetrics(seen.size(), active, aggregate);
    }

    // Retain the immutable partition, not a request's selected-source map. The
    // same port program can serve all compiled views with this exact partition.
    private static final class DemandEntry<K> {
        final List<Region<K>> regions;
        final int recipes;
        GraphDemandProgram<K> program;
        GraphDemandProgram.Preparation<K> pending;
        boolean unsupported;

        DemandEntry(Compiled<K> graph) {
            regions = graph.regions();
            recipes = graph.recipes().size();
        }

        long weight() { return recipes + (program != null ? program.weight : pending != null ? pending.weight : 0); }
        long bytes() {
            return 256L + 72L * recipes + 64L * regions.size() +
                    (program != null ? program.bytes : pending != null ? pending.bytes : 0);
        }
    }

    /** Only a complete program can be consumed by a solver. Lease unfinished
     * work outside the lock. An optional refusal cannot poison a later request. */
    GraphDemandProgram<K> demandProgram(Compiled<K> graph, PlanningBudget budget) {
        if (graph.regions().isEmpty() || graph.regions().size() > 8192 ||
                256L + 72L * graph.recipes().size() + 64L * graph.regions().size() > DEMAND_CACHE_BYTES) return null;
        DemandEntry<K> entry;
        GraphDemandProgram.Preparation<K> preparation;
        synchronized (this) {
            int found = -1;
            for (int i = 0; i < demandPrograms.size(); i++) if (demandPrograms.get(i).regions == graph.regions()) {
                found = i;
                break;
            }
            if (found < 0) {
                lookup("demand_program", null);
                demandPrograms.add(0, new DemandEntry<>(graph));
                trimDemandPrograms();
                return null;
            }
            entry = demandPrograms.remove(found);
            demandPrograms.add(0, entry);
            if (lookup("demand_program", entry.program) != null) return entry.program;
            if (preparingDemand) return null;
            if (entry.unsupported) preparation = null;
            else {
                preparation = entry.pending == null ? new GraphDemandProgram.Preparation<>(entry.regions) : entry.pending;
                entry.pending = null;
                preparingDemand = true;
            }
        }
        if (preparation == null) {
            budget.checkpoint();
            return null;
        }
        GraphDemandProgram<K> program = null;
        boolean paused = false;
        try {
            program = preparation.resume(budget);
            paused = program == null && !preparation.unsupported;
        } catch (PlanningBudget.Exhausted | CancellationException interrupted) {
            // Checkpoints precede cursor advances. Preserve earlier orders'
            // work on the immutable catalog, and propagate this order's stop.
            paused = true;
            throw interrupted;
        } finally {
            synchronized (this) {
                preparingDemand = false;
                if (demandPrograms.contains(entry)) {
                    entry.program = program;
                    entry.unsupported = preparation.unsupported;
                    if (paused) entry.pending = preparation;
                    trimDemandPrograms();
                }
            }
        }
        if (program != null)
            budget.note("demand_program", "compiled; regions=" + graph.regions().size() + "; weight=" + program.weight);
        return program;
    }

    private void trimDemandPrograms() {
        long weight = 0, bytes = 0;
        for (var entry : demandPrograms) {
            weight += entry.weight();
            bytes += entry.bytes();
        }
        while (!demandPrograms.isEmpty() && (demandPrograms.size() > 8 || weight > 65536 || bytes > DEMAND_CACHE_BYTES)) {
            var removed = demandPrograms.remove(demandPrograms.size() - 1);
            evicted("demand_program");
            weight -= removed.weight();
            bytes -= removed.bytes();
        }
    }

    public GraphCompiler(List<GraphRecipe<K>> catalog) {
        this(catalog, GraphMode.FULL, null);
    }

    /** Derived search catalogs keep their parent's scope and physical verification model. */
    GraphCompiler(List<GraphRecipe<K>> catalog, GraphMode mode, List<GraphRecipe<K>> verificationCatalog) {
        this.catalog = new GraphRecipeCatalog<>(catalog);
        this.mode = java.util.Objects.requireNonNull(mode);
        this.verificationCatalog = verificationCatalog == null ? this.catalog : verificationCatalog;
        this.producers = new LinkedHashMap<>();
        Set<String> ids = new HashSet<>();
        for (GraphRecipe<K> recipe : this.catalog) {
            if (!ids.add(recipe.id())) throw new IllegalArgumentException("Duplicate recipe ID: " + recipe.id());
            for (K output : recipe.executionOutputs().keySet()) producers.computeIfAbsent(output, key -> new ArrayList<>()).add(recipe);
        }
        producers.replaceAll((key, values) -> List.copyOf(values));
        this.catalog.producerIndex(producers);
    }

    GraphCompiler(List<GraphRecipe<K>> catalog, Map<K, List<GraphRecipe<K>>> producers) {
        this(catalog, producers, GraphMode.FULL, null);
    }

    GraphCompiler(List<GraphRecipe<K>> catalog, Map<K, List<GraphRecipe<K>>> producers,
                  List<GraphRecipe<K>> verificationCatalog) {
        this(catalog, producers, GraphMode.ACYCLIC, verificationCatalog);
    }

    /** Borrow an already frozen producer index without rebuilding it. */
    GraphCompiler(List<GraphRecipe<K>> catalog, Map<K, List<GraphRecipe<K>>> producers,
                  GraphMode mode, List<GraphRecipe<K>> verificationCatalog) {
        this.catalog = new GraphRecipeCatalog<>(catalog);
        this.producers = producers;
        this.mode = java.util.Objects.requireNonNull(mode);
        this.verificationCatalog = verificationCatalog == null ? this.catalog : verificationCatalog;
        this.catalog.producerIndex(producers);
    }

    public GraphMode mode() { return mode; }

    /** Original physical model, for preservation verification only. */
    public List<GraphRecipe<K>> verificationCatalog() { return verificationCatalog; }

    /** Whether original physical producer membership has its immutable O(1) index.
     * Unknown foreign verification lists must remain UNASSESSED at boundaries. */
    public boolean verificationProducerIndexAvailable() {
        return verificationCatalog instanceof GraphRecipeCatalog<?> indexed && indexed.producerIndexAvailable();
    }

    /** O(1) original-model membership; check index availability before treating
     * a false result as evidence that a resource is a terminal raw input. */
    public boolean hasVerificationProducer(K key) {
        return verificationCatalog instanceof GraphRecipeCatalog<?> indexed && indexed.hasProducer(key);
    }

    // Restricting a domain may remove every producer of the target. It
    // cannot turn a manufacturing request into an order for direct supply.
    boolean hasRegisteredProducer(K key) {
        return !producers(key).isEmpty() || mode == GraphMode.ACYCLIC && hasVerificationProducer(key);
    }

    public GraphDomainCompilation<K> beginDomain(K target, Set<K> additional,
                                                GraphMode mode, PlanningBudget budget) {
        return new GraphDomainCompilation<>(this, target, additional, mode, budget);
    }

    /** Borrow frozen request inputs for this solve only. Never cache the orientation. */
    GraphDomainCompilation<K> beginDomain(K target, long amount, Map<K, Long> stock, Set<K> external,
                                          Map<K, Long> requiredSeeds, boolean forceCraft,
                                          GraphMode mode, PlanningBudget budget) {
        return new GraphDomainCompilation<>(this, target, amount, stock, external, requiredSeeds, forceCraft, mode, budget);
    }

    int productCount() { return producers.size(); }

    public List<GraphRecipe<K>> producers(K key) {
        return producers.getOrDefault(key, List.of());
    }

    // Retained receipts must not pin the producer or startup indexes.
    List<GraphRecipe<K>> fixedRecipes() { return catalog.fixedRecipes(); }

    public List<GraphRecipe<K>> catalog() {
        return catalog;
    }

    synchronized List<Region<K>> topology(GraphTopology<K> key) {
        return lookup("topology", topologies.get(key));
    }

    record TopologyDonor<K>(GraphTopology<K> topology, List<Region<K>> regions) {}

    /** One recent same-size donor, not a scan of every graph's ports under the
     * compiler monitor. Matching and rebinding happen in the compilation. */
    synchronized TopologyDonor<K> topologyDonor(GraphTopology<K> key) {
        TopologyDonor<K> donor = null;
        for (var entry : topologies.entrySet()) if (entry.getKey().recipes.size() == key.recipes.size())
            donor = new TopologyDonor<>(entry.getKey(), entry.getValue());
        return donor;
    }

    synchronized void topologyRebound(boolean reused) {
        lookup("topology_ports", reused ? Boolean.TRUE : null);
    }

    synchronized void rememberTopology(GraphTopology<K> key, List<Region<K>> regions) {
        if (key == null) return;
        var previous = topologies.put(key, regions);
        if (previous != null) topologyWeight -= key.recipes.size() + previous.size();
        topologyWeight += key.recipes.size() + regions.size();
        while (topologies.size() > 16 || topologyWeight > 32768) {
            var first = evictOldest(topologies, "topology");
            topologyWeight -= first.getKey().recipes.size() + first.getValue().size();
        }
    }

    // Borrow existing catalog coordinates without requesting a new index
    // or changing cache preparation policy. A null answer means unknown.
    synchronized int[] knownConsumers(K key) {
        if (catalogIndex != null) return catalogIndex.consumers(key);
        if (sourceIndex == null) return null;
        return sourceIndex.consumers.getOrDefault(key, NO_CONSUMERS);
    }

    private static final int[] NO_CONSUMERS = {};

    synchronized GraphSourceIndex<K> sourceIndex() {
        return lookup("source_index", sourceIndex);
    }

    synchronized void rememberSourceIndex(GraphSourceIndex<K> index) {
        if (sourceIndex == null && index.recipes == catalog) sourceIndex = index;
    }

    /**
     * Inventory-independent backward closure, in the same source order as a cold
     * traversal. A structural size cutoff only declines this optional model; it
     * is never a missing-material result or an infeasibility certificate.
     */
    CountClosure<K> countClosure(K target, Set<K> additional, Set<String> excluded,
                                 int maxKeys, int maxRecipes, PlanningBudget budget) {
        var scope = new ClosureKey<>(target, List.copyOf(additional), Set.copyOf(excluded));
        boolean cacheable = additional.size() <= 256 && excluded.size() <= 256;
        CountClosure<K> known = null;
        ClosureSize limit = null;
        if (cacheable) synchronized (this) {
            known = lookup("count_closure", countClosures.get(scope));
            limit = lookup("closure_cutoff", countClosureLimits.get(scope));
        }
        if (known != null) {
            budget.compilationCheck();
            if (known.keys().size() > maxKeys || known.recipes().size() > maxRecipes) return null;
            budget.note("count_closure", "reused; recipes=" + known.recipes().size() + "; materials=" + known.keys().size());
            return known;
        }
        if (limit != null && (limit.keys() > maxKeys || limit.recipes() > maxRecipes)) {
            budget.compilationCheck();
            budget.note("count_closure", "known structural cutoff; recipes_at_least=" + limit.recipes() + "; materials_at_least=" + limit.keys());
            return null;
        }
        var found = new LinkedHashMap<String, GraphRecipe<K>>();
        var keys = new LinkedHashSet<K>();
        var queued = new LinkedHashSet<K>();
        var pending = new ArrayDeque<K>();
        queued.add(target);
        pending.add(target);
        for (K key : additional) if (queued.add(key)) pending.addLast(key);
        long incidences = 0;
        while (!pending.isEmpty()) {
            budget.compilationCheck();
            K key = pending.removeFirst();
            keys.add(key);
            if (keys.size() > maxKeys) {
                rememberClosureLimit(scope, cacheable, keys.size(), found.size());
                budget.note("count_model", "skipped; closure_keys=" + keys.size() + "; local_limit=" + maxKeys);
                return null;
            }
            var alternatives = producers(key);
            // The index has at most one entry for a product per recipe.
            // Even if all excluded ids are here, this row alone can make
            // the closure too wide. No cross-product overlap assumption.
            int atLeast = alternatives.size() - excluded.size();
            if (atLeast > maxRecipes) {
                rememberClosureLimit(scope, cacheable, keys.size(), atLeast);
                budget.note("count_model", "skipped; closure_recipes=" + atLeast + "; local_limit=" + maxRecipes);
                return null;
            }
            for (var recipe : alternatives) {
                budget.compilationCheck();
                if (excluded.contains(recipe.id()) || found.putIfAbsent(recipe.id(), recipe) != null) continue;
                if (found.size() > maxRecipes) {
                    rememberClosureLimit(scope, cacheable, keys.size(), found.size());
                    budget.note("count_model", "skipped; closure_recipes=" + found.size() + "; local_limit=" + maxRecipes);
                    return null;
                }
                incidences += recipe.inputs().size() + recipe.outputs().size();
                for (K input : recipe.inputs().keySet()) if (queued.add(input)) pending.addLast(input);
            }
        }
        var result = new CountClosure<K>(List.copyOf(found.values()), List.copyOf(keys), incidences);
        long weight = incidences + keys.size() + found.size();
        if (cacheable && weight <= 32_768) synchronized (this) {
            var previous = countClosures.put(scope, result);
            countClosureWeight += weight - (previous == null ? 0 : previous.weight());
            while (countClosures.size() > 16 || countClosureWeight > 32_768) {
                countClosureWeight -= evictOldest(countClosures, "count_closure").getValue().weight();
            }
            countClosureLimits.remove(scope);
        }
        return result;
    }

    private synchronized void rememberClosureLimit(ClosureKey<K> scope, boolean cacheable, int keys, int recipes) {
        if (!cacheable) return;
        var previous = countClosureLimits.get(scope);
        countClosureLimits.put(scope, new ClosureSize(Math.max(keys, previous == null ? 0 : previous.keys()),
                Math.max(recipes, previous == null ? 0 : previous.recipes())));
        while (countClosureLimits.size() > 32) {
            evictOldest(countClosureLimits, "closure_cutoff");
        }
    }

    record CountClosure<K>(List<GraphRecipe<K>> recipes, List<K> keys, long incidences) {

        long weight() {
            return incidences + recipes.size() + keys.size();
        }
    }

    private record ClosureKey<K>(K target, List<K> additional, Set<String> excluded) {}

    private record ClosureSize(int keys, int recipes) {}

    synchronized GraphCatalogIndex<K> catalogIndex() {
        catalogIndexReusable |= catalogIndexRequested;
        catalogIndexRequested = true;
        return lookup("catalog_index", catalogIndex);
    }

    synchronized boolean reuseCatalogIndex() {
        return catalogIndexReusable;
    }

    synchronized void rememberCatalogIndex(GraphCatalogIndex<K> index) {
        // Only immutable structure is retained. Inventory, active exclusions
        // and reachability conclusions always belong to the current analysis.
        if (catalogIndex == null && index.belongsTo(catalog)) catalogIndex = index;
    }

    synchronized CountCatalog<K> countCatalog(K target, Set<K> seeds, Set<String> excluded, Set<K> external) {
        if (!cacheableCountCatalog(0, seeds.size(), excluded.size(), external.size())) return null;
        countCatalogReusable |= countCatalogRequested;
        countCatalogRequested = true;
        // Preserve seed traversal order as well as membership: recipe ordering
        // affects bounded heuristics even when the feasible set is unchanged.
        return lookup("count_catalog", countCatalogs.get(new CountKey<>(target, List.copyOf(seeds), excluded, external)));
    }

    synchronized boolean reuseCountCatalogs() {
        // A one-shot compiler should pay only for its original sparse model.
        // Retain structural rows after observing reuse of this catalog, not
        // speculatively on its very first count-model request.
        return countCatalogReusable;
    }

    synchronized void rememberCountCatalog(K target, Set<K> seeds, Set<String> excluded, Set<K> external, CountCatalog<K> structure) {
        long weight = structure.weight();
        // This cache belongs to the immutable effective catalog, not the JVM.
        // Bound retained incidences as well as entry count, independently of
        // the request's transient memory reservation.
        if (!cacheableCountCatalog(weight, seeds.size(), excluded.size(), external.size())) return;
        var key = new CountKey<>(target, List.copyOf(seeds), Set.copyOf(excluded), Set.copyOf(external));
        var previous = countCatalogs.put(key, structure);
        countCatalogWeight += weight - (previous == null ? 0 : previous.weight());
        while (countCatalogs.size() > 32 || countCatalogWeight > 32_768) {
            countCatalogWeight -= evictOldest(countCatalogs, "count_catalog").getValue().weight();
        }
    }

    static boolean cacheableCountCatalog(long weight, int seeds, int excluded, int external) {
        return weight <= 32_768 && seeds <= 256 && excluded <= 256 && external <= 256;
    }

    /** Snapshot the newest retained donor; matching host keys happens outside the monitor. */
    synchronized CountCatalog<K> countRowDonor() {
        CountCatalog<K> donor = null;
        for (var entry : countCatalogs.values()) donor = entry;
        return donor;
    }

    synchronized void countOverlap(boolean reused) {
        lookup("count_overlap", reused ? Boolean.TRUE : null);
    }

    synchronized List<QuantityCertificate<K>> quantityCertificates(Set<String> excluded) {
        var matches = quantityCertificates.stream().filter(certificate -> certificate.excluded().equals(excluded)).toList();
        lookup("quantity_certificate", matches.isEmpty() ? null : matches);
        return matches;
    }

    synchronized void rememberQuantityCertificate(Set<String> excluded, Map<K, BigInteger> weights) {
        // This compiler owns one immutable effective catalog. A replacement
        // pattern/multiplier creates another compiler and cannot inherit proofs.
        if (weights.size() > 128 || excluded.size() > 192) return;
        var entry = new QuantityCertificate<K>(Set.copyOf(excluded), Map.copyOf(weights));
        quantityCertificates.remove(entry);
        quantityCertificates.add(0, entry);
        while (quantityCertificates.size() > 16) {
            quantityCertificates.remove(quantityCertificates.size() - 1);
            evicted("quantity_certificate");
        }
    }

    record QuantityCertificate<K>(Set<String> excluded, Map<K, BigInteger> weights) {}

    private record ConservationKey<K>(K target, Set<String> excluded) {}

    private static final class ConservationEntry<K> {
        boolean repeated;
        ConservationKernel<K> kernel;
    }

    synchronized ConservationKernel<K> conservationBasis(K target, Set<String> excluded) {
        if (excluded.size() > 192) return null;
        var key = new ConservationKey<>(target, excluded);
        var entry = conservationBases.get(key);
        if (entry == null) {
            entry = new ConservationEntry<>();
            conservationBases.put(new ConservationKey<>(target, Set.copyOf(excluded)), entry);
            trimConservationBases();
        } else entry.repeated = true;
        return lookup("conservation_basis", entry.kernel);
    }

    synchronized ConservationKernel<K> conservationDonor(Set<String> excluded) {
        ConservationKey<K> donor = null;
        for (var item : conservationBases.entrySet()) if (item.getKey().excluded.equals(excluded) && item.getValue().kernel != null)
            donor = item.getKey();
        return lookup("conservation_overlap", donor == null ? null : conservationBases.get(donor).kernel);
    }

    void rememberConservationBasis(K target, Set<String> excluded, List<K> keys, List<BigInteger[]> basis, PlanningBudget budget) {
        var key = new ConservationKey<>(target, excluded);
        synchronized (this) {
            var entry = conservationBases.get(key);
            if (entry == null || !entry.repeated || entry.kernel != null || preparingConservation) return;
            preparingConservation = true;
            trimConservationBases();
        }
        // One optional preparation per compiler, with memory reserved against
        // the cache cap. Other orders continue without waiting for a clone.
        // Cancellation callbacks never run while holding the compiler monitor.
        ConservationKernel<K> kernel = null;
        try {
            kernel = ConservationKernel.capture(keys, basis, budget);
        } finally {
            synchronized (this) {
                preparingConservation = false;
                var entry = conservationBases.get(key);
                if (kernel != null && entry != null && entry.kernel == null) entry.kernel = kernel;
                trimConservationBases();
            }
        }
    }

    private static long conservationBytes(ConservationKey<?> key, ConservationEntry<?> entry) {
        return 96L + 32L * key.excluded.size() + (entry.kernel == null ? 0 : entry.kernel.bytes);
    }

    private void trimConservationBases() {
        long bytes = preparingConservation ? ConservationKernel.MAX_BYTES : 0;
        for (var entry : conservationBases.entrySet()) bytes += conservationBytes(entry.getKey(), entry.getValue());
        while (conservationBases.size() > 8 || bytes > (1L << 20)) {
            var first = evictOldest(conservationBases, "conservation_basis");
            bytes -= conservationBytes(first.getKey(), first.getValue());
        }
    }

    public Compiled<K> compile(K target, Map<K, Integer> choices, Set<String> excluded, PlanningBudget budget) {
        // Freeze once before the first callback. Lookup, construction and
        // publication must describe the same selection, including a hit.
        choices = Map.copyOf(choices);
        excluded = Set.copyOf(excluded);
        budget.checkpoint();
        Compiled<K> cached = cachedOwned(target, Set.of(), choices, excluded, Set.of(), budget);
        if (cached != null) return cached;
        GraphCompilation<K> work = begin(target, choices, excluded, budget);
        try {
            while (!work.step()) { /* Same continuation, without an executor for synchronous callers. */ }
            publishOwned(target, Set.of(), choices, excluded, Set.of(), work.result(), budget);
            return work.result();
        } finally {
            work.close();
        }
    }

    public GraphCompilation<K> begin(K target, Map<K, Integer> choices, Set<String> excluded, PlanningBudget budget) {
        return begin(target, Set.of(), choices, excluded, budget);
    }

    public GraphCompilation<K> begin(K target, Set<K> additional, Map<K, Integer> choices, Set<String> excluded, PlanningBudget budget) {
        return new GraphCompilation<>(this, target, additional, choices, excluded, budget);
    }

    /**
     * Positive-witness proposal only. Stock leaves are request-local assumptions:
     * an insufficient leaf must be reopened, and a failure says nothing about
     * the full catalog. These views never enter the inventory-independent cache.
     */
    GraphCompilation<K> beginStockView(K target, Set<K> additional, Map<K, Integer> choices, Set<String> excluded,
                                       Set<K> stockLeaves, PlanningBudget budget) {
        return new GraphCompilation<>(this, target, additional, choices, excluded, stockLeaves, budget);
    }

    public Compiled<K> cached(K target, Map<K, Integer> choices, Set<String> excluded) {
        return cached(target, Set.of(), choices, excluded);
    }

    public Compiled<K> cached(K target, Set<K> additional, Map<K, Integer> choices, Set<String> excluded) {
        return compiled(snapshotKey(target, additional, choices, excluded, Set.of()), false);
    }

    // Internal lookups borrow immutable request inputs only for this probe.
    Compiled<K> cachedOwned(K target, Set<K> additional, Map<K, Integer> choices,
                            Set<String> excluded, Set<K> supplied, PlanningBudget budget) {
        try {
            return compiled(new CacheKey<>(target, List.copyOf(additional), choices, excluded, supplied), true);
        } catch (RuntimeException failure) {
            PlanRetention.secondaryFailure(budget, "compiled_cache_read", failure);
            return null;
        }
    }

    private synchronized Compiled<K> compiled(CacheKey<K> key, boolean requireOwned) {
        var entry = cache.get(key);
        return lookup("compiled", entry == null || requireOwned && !entry.owned() ? null : entry.graph());
    }

    public void publish(K target, Map<K, Integer> choices, Set<String> excluded, Compiled<K> result) {
        publish(target, Set.of(), choices, excluded, result);
    }

    /**
     * Public views remain retrievable via cached(). A detached view carries
     * no proof of its catalog, domain or selection, so it cannot authorize a
     * recipe in a solve. Compile on the first internal lookup instead.
     */
    public void publish(K target, Set<K> additional, Map<K, Integer> choices, Set<String> excluded, Compiled<K> result) {
        var key = snapshotKey(target, additional, choices, excluded, Set.of());
        var snapshot = new Compiled<>(Collections.unmodifiableMap(new LinkedHashMap<>(result.recipes())),
                Collections.unmodifiableMap(new LinkedHashMap<>(result.selected())), List.copyOf(result.regions()));
        retain(key, snapshot, false);
    }

    // GraphCompilation transfers private, frozen containers. Keep their
    // encounter order and identity without copying the graph twice.
    void publishOwned(K target, Set<K> additional, Map<K, Integer> choices, Set<String> excluded,
                      Set<K> supplied, Compiled<K> result, PlanningBudget budget) {
        try {
            retain(snapshotKey(target, additional, choices, excluded, supplied), result, true);
        } catch (RuntimeException failure) {
            PlanRetention.secondaryFailure(budget, "compiled_cache_write", failure);
        }
    }

    private CacheKey<K> snapshotKey(K target, Set<K> additional, Map<K, Integer> choices,
                                    Set<String> excluded, Set<K> supplied) {
        return new CacheKey<>(target, List.copyOf(additional), Map.copyOf(choices), Set.copyOf(excluded), Set.copyOf(supplied));
    }

    private synchronized void retain(CacheKey<K> key, Compiled<K> graph, boolean owned) {
        // The key can dwarf a small selected graph. Account for frozen
        // preferences and exclusions on both replacement and LRU eviction.
        long keySize = 1L + key.additional().size() + key.choices().size() + key.excluded().size() + key.supplied().size();
        var entry = new CachedGraph<>(graph, owned, keySize);
        var previous = cache.put(key, entry);
        compiledWeight += entry.weight() - (previous == null ? 0 : previous.weight());
        // Keep the newest entry on its own if it exceeds the normal allowance.
        while (cache.size() > 1 && (cache.size() > 128 || compiledWeight > 32_768)) {
            compiledWeight -= evictOldest(cache, "compiled").getValue().weight();
        }
    }

    private record CachedGraph<K>(Compiled<K> graph, boolean owned, long keySize) {
        long weight() { return keySize + graph.recipes().size() + graph.selected().size() + graph.regions().size(); }
        long estimatedBytes() { return graph.estimatedBytes() + 64L * keySize; }
    }

    public record Region<K>(List<GraphRecipe<K>> recipes, boolean cyclic) {
        public Region { recipes = List.copyOf(recipes); }
    }

    /** Regions are consumers first, for backward requirement propagation. */
    public record Compiled<K>(Map<String, GraphRecipe<K>> recipes, Map<K, GraphRecipe<K>> selected,
                              List<Region<K>> regions) {

        /** Recipe objects belong to the catalog; this view owns only indexes and region lists. */
        public long estimatedBytes() {
            return 256L + 72L * recipes.size() + 64L * selected.size() + 64L * regions.size();
        }
    }

    private record CacheKey<K>(K target, List<K> additional, Map<K, Integer> choices,
                               Set<String> excluded, Set<K> supplied) {}

    private record CountKey<K>(K target, List<K> seeds, Set<String> excluded, Set<K> external) {}
}
