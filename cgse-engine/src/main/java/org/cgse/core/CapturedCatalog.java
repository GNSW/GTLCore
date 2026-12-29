// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;

/**
 * A catalog retaining captured input domains instead of only their first 256
 * combinations. Entries are in host priority order. The host must capture all
 * providers (including providers for later alternatives) before submitting it;
 * no worker calls back into the live recipe registry.
 */
public final class CapturedCatalog<K> {

    public record Entry<K>(String id, String binding, CapturedRecipe<K> recipe) {
        public Entry {
            Objects.requireNonNull(id);
            Objects.requireNonNull(binding);
            Objects.requireNonNull(recipe);
        }
    }

    /** expanded is a contiguous prefix; additional contains instantiated ordinals beyond it. */
    public record DomainCoverage(String id, BigInteger expanded, BigInteger total, List<BigInteger> additional, boolean captureComplete) {
        public DomainCoverage { additional = List.copyOf(additional); }
    }

    /** Revision is local to this Work; it is not a cache key shared by different captures. */
    public record Coverage(long revision, List<DomainCoverage> domains, boolean complete) {
        public Coverage { domains = List.copyOf(domains); }
    }

    public record Result<K>(GraphPlan<K> plan, Coverage coverage) {}

    private final List<Entry<K>> entries;
    private final boolean captureComplete;
    private final boolean stateFamilies;
    private final boolean fixedToolChoices;
    private static final long MAX_PRODUCER_CACHE_BYTES = 8L << 20;
    /** Storage is transferred only after its final insertion; published lists are read-only. */
    private record Producers<K>(Map<K, List<Integer>> storage, Map<K, List<Integer>> view,
                                long references, long bytes) {}
    private volatile Producers<K> retainedProducers;
    private final Map<Integer, GraphRecipe<K>> fixedBindings = new HashMap<>();
    private volatile long bindingBytes;
    private long producerHits, producerMisses;
    private final CapturedSupportCache<K> stateSupports;
    private final CapturedStateProducers<K> stateProducers;
    private final CapturedStateSources<K> stateSourceHints;

    CapturedStateSources.Metrics stateSourceMetrics() {
        return stateSourceHints == null ? new CapturedStateSources.Metrics(0, 0, 0) : stateSourceHints.metrics();
    }

    CapturedStateProducers.Metrics stateProducerMetrics() {
        return stateProducers == null ? new CapturedStateProducers.Metrics(0, 0, 0, 0) : stateProducers.metrics();
    }

    /** Source/key hints only, scoped to this capture and exact target/seed-key set. */
    public record StateSupportCacheMetrics(long hits, long misses, int entries, long estimatedBytes, long maximumBytes) {}

    public StateSupportCacheMetrics stateSupportMetrics() {
        if (stateSupports == null) return new StateSupportCacheMetrics(0, 0, 0, 0, CapturedSupportCache.MAX_BYTES);
        var values = stateSupports.metrics();
        return new StateSupportCacheMetrics(values.hits(), values.misses(), values.entries(), values.bytes(), values.maximumBytes());
    }

    /** Logical retained auxiliary caches, independent of a request's workspace reservation. */
    public long retainedCacheBytes() {
        return stateSupportMetrics().estimatedBytes() + producerIndexMetrics().estimatedBytes() +
                stateProducerMetrics().bytes() + stateSourceMetrics().bytes() + bindingBytes;
    }

    /** Structural containers only; stock, coverage and solver results are never retained here. */
    public record ProducerCacheMetrics(long hits, long misses, int keys, long references,
                                       long estimatedBytes, long maximumBytes) {}

    public synchronized ProducerCacheMetrics producerIndexMetrics() {
        var saved = retainedProducers;
        return new ProducerCacheMetrics(producerHits, producerMisses, saved == null ? 0 : saved.view.size(),
                saved == null ? 0 : saved.references, saved == null ? 0 : saved.bytes, MAX_PRODUCER_CACHE_BYTES);
    }

    private synchronized Producers<K> cachedProducers() {
        if (retainedProducers == null) { if (producerMisses < Long.MAX_VALUE) producerMisses++; }
        else if (producerHits < Long.MAX_VALUE) producerHits++;
        return retainedProducers;
    }

    private Producers<K> retainProducers(Map<K, List<Integer>> completed, long bytes, long references, PlanningBudget budget) {
        synchronized (this) {
            if (retainedProducers != null) return retainedProducers;
            // One-off auxiliary catalogs keep their original request-owned lifetime.
            if (producerMisses < 2 || bytes == 0 || bytes > MAX_PRODUCER_CACHE_BYTES - 128) return null;
        }
        // Transfer completed storage without cloning it. No host callback or
        // budget checkpoint runs while holding the catalog publication monitor.
        if (!budget.tryCacheCharge(1)) return null;
        synchronized (this) {
            if (retainedProducers == null)
                retainedProducers = new Producers<>(completed, Collections.unmodifiableMap(completed), references, bytes + 128);
            return retainedProducers;
        }
    }

    // The index and its fully decoded singleton entries share a cap.
    // Never keep a domain cursor, a selected alternative or inventory.
    private synchronized GraphRecipe<K> cachedBinding(int index) {
        return fixedBindings.get(index);
    }

    private void cacheBinding(int index, GraphRecipe<K> recipe, long bytes, PlanningBudget budget) {
        long room = MAX_PRODUCER_CACHE_BYTES - retainedProducers.bytes;
        if (bytes > room - bindingBytes || !budget.tryCacheScan(1)) return;
        synchronized (this) {
            if (bytes <= room - bindingBytes && fixedBindings.putIfAbsent(index, recipe) == null)
                bindingBytes += bytes;
        }
    }

    public CapturedCatalog(List<Entry<K>> entries) { this(entries, true); }

    /** complete=false also covers omitted providers, not just truncated input alternatives. */
    public CapturedCatalog(List<Entry<K>> entries, boolean complete) {
        this.entries = List.copyOf(entries);
        Set<String> ids = new HashSet<>();
        boolean families = false, fixedTools = false;
        for (var entry : this.entries) {
            if (!ids.add(entry.id())) throw new IllegalArgumentException("Duplicate captured recipe id: " + entry.id());
            complete &= !entry.recipe().captureBounded();
            for (var input : entry.recipe().inputs()) for (var candidate : input.candidates()) {
                families |= candidate.family() != null;
                fixedTools |= CapturedFixedTools.possible(input, candidate);
            }
        }
        captureComplete = complete;
        stateFamilies = families;
        fixedToolChoices = fixedTools;
        stateSupports = families && this.entries.size() > 128 ? new CapturedSupportCache<>() : null;
        stateProducers = stateSupports == null ? null : new CapturedStateProducers<>();
        stateSourceHints = stateSupports == null ? null : new CapturedStateSources<>();
    }

    /** Same potential-output scope as Work's index, including unexpanded returns. */
    boolean hasPotentialProducer(K target) {
        var saved = retainedProducers;
        if (saved != null) return saved.view.containsKey(target);
        for (var entry : entries) {
            var recipe = entry.recipe();
            if (recipe.size() == 0) continue;
            for (var output : recipe.outputs())
                if (output.amount() > 0 && target.equals(output.what())) return true;
            for (var input : recipe.inputs())
                for (var candidate : input.candidates())
                    if (target.equals(candidate.remaining())) return true;
        }
        return false;
    }

    public Work begin(K target, long amount, Map<K, Long> stock, boolean preserve, boolean forceCraft, PlanningBudget budget) {
        return begin(target, amount, stock, Set.of(), Map.of(), preserve, forceCraft, budget);
    }

    public Work begin(K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> requiredSeeds,
                      boolean preserve, boolean forceCraft, PlanningBudget budget) {
        return new Work(target, amount, stock, external, requiredSeeds, preserve, forceCraft, budget);
    }

    public Result<K> plan(K target, long amount, Map<K, Long> stock, boolean preserve, boolean forceCraft, PlanningBudget budget) {
        Work work = begin(target, amount, stock, preserve, forceCraft, budget);
        return PlanRetention.solve(work, budget);
    }

    public final class Work implements PlanningScheduler.Work<Result<K>>, AutoCloseable {

        private final K target;
        private final PlanChannel<K> outcomes;

        /** Read the last admitted evidence without driving or finishing the search. */
        public PlanningSnapshot<K> latest() { return outcomes.latest(); }

        /** Observe this channel without retaining the mutable search or its resources. */
        public PlanningSnapshot.Source<K> updates() { return outcomes; }

        void forward(PlanChannel<K> owner, PlanChannel.Scope scope) {
            outcomes.forward(owner, scope);
        }

        private final long amount, started = System.nanoTime();
        private final Map<K, Long> stock, requiredSeeds;
        private final Set<K> external;
        private final boolean preserve, forceCraft;
        private final PlanningBudget budget;
        private Map<K, List<Integer>> producers = new HashMap<>();
        private boolean producerLookup, sharedProducers;
        private long producerMemory, producerReferences;
        private final Map<Integer, DomainState> active = new LinkedHashMap<>();
        private final Set<Integer> sourceOrder = new TreeSet<>();
        private final Deque<K> pendingKeys = new ArrayDeque<>();
        private final Set<K> discovered = new HashSet<>();
        private final Deque<DomainState> pendingDomains = new ArrayDeque<>();
        private DomainState allocating;
        private CapturedInputAllocation<K> allocation;
        private List<BigInteger> allocated = List.of();
        private int allocatedIndex;
        private Symbolic symbolic;
        private long candidateEdges;
        private CapturedReachableWitness<K> reachable;
        private CapturedStatePlanning<K> statePlanning;
        private CapturedFixedTools<K> fixedTools;
        private List<K> savedStockKeys;
        private boolean fixedToolsTried;
        private CapturedRefillRecovery<K> refillRecovery;
        private GraphPlan<K> refillCandidate;
        private CapturedStartupVerification<K> startupVerification;
        private GraphPlan<K> startupPlan, accountedStartup;
        private GraphPlan.Result startupReason;
        private final List<GraphPlan<K>> startupAlternatives = new ArrayList<>();
        private int startupAlternative = -1;
        private boolean limitedHandoff;
        private boolean startupPrimaryVerified;
        private CapturedStateSupport<K> stateSupport;
        private CapturedStockProjection<K> stateStock;
        private List<Entry<K>> stateSources;
        private List<Integer> stateSourceIndices;
        private boolean fullStateTried, stateRecoveryTried, stateHintsTried, stateHintTrial;
        private long stateStarted, stateAllowance, stockTrialStarted, stockTrialAllowance;
        private long hintTrialStarted, hintTrialAllowance;
        private DomainState expanding;
        private List<Integer> providers = List.of();
        private int provider;
        private int entry, output, input, candidate;
        private int phase; // 0 index, 1 discover, 2 freeze, 3 solve, 8 state capacity, 9 state support, 10 stock projection, 11 refill, 13 symbolic
        private Iterator<Integer> flattenSources;
        private List<GraphRecipe<K>> concrete = new ArrayList<>();
        private boolean allocationView, coProducts, feedChoices;
        private CatalogIndex<K> indexing;
        private GraphPlanningWork<K> solving;
        private GraphPlan<K> reuseCandidate;
        private boolean allowRebind;
        private CapturedPlanReuse<K> replay;
        private boolean inventoryProof;
        private CapturedCertification<K> certification;
        // One release publishes the exact word, its bindings, and the bounds
        // checked for it. An exporter never joins two generations.
        private record Publication<K>(Result<K> result, CapturedBounds.Facts<K> facts) {}
        private volatile Publication<K> publication;

        boolean originalProofComplete() {
            return inventoryProof && result != null && !result.plan().feasible() &&
                    (result.coverage().complete() || certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE));
        }

        private PlanningBudget.Limit requestStop;

        PlanningBudget.Limit requestStop() { return requestStop; }

        private void recordInventoryProof() {
            // A negative answer in a support trial or incomplete binding
            // projection cannot certify the inventory of the whole capture.
            if (solving != null && graphMode == GraphMode.FULL && coverage.complete() && !allocationView) {
                inventoryProof |= solving.originalProofComplete();
                requestStop = solving.domainStop();
            }
        }
        private GraphMode graphMode = GraphMode.FULL;
        private CatalystPolicy catalystPolicy = CatalystPolicy.STOCK;
        private Coverage coverage = new Coverage(0, List.of(), false);
        private volatile Result<K> result;
        private long memory, revision;
        private boolean closed;

        private Work(K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> requiredSeeds,
                     boolean preserve, boolean forceCraft, PlanningBudget budget) {
            if (amount <= 0) throw new IllegalArgumentException("Non-positive order");
            this.target = Objects.requireNonNull(target);
            this.amount = amount;
            this.outcomes = new PlanChannel<>(amount);
            this.stock = PlanningInventory.snapshot(stock);
            this.external = Set.copyOf(external);
            this.requiredSeeds = PlanningInventory.seeds(requiredSeeds);
            this.preserve = preserve;
            this.forceCraft = forceCraft;
            this.budget = budget;
            bindSubject();
        }

        private void bindSubject() {
            if (!stateFamilies)
                outcomes.capture(new CapturedProof.Subject<>(entries, captureComplete, order(), preserve, graphMode));
        }

        private void requireConfigurable() {
            if (closed || producerLookup || entry != 0 || phase != 0 || result != null)
                throw new IllegalStateException("Planning already started");
        }

        public Work graphMode(GraphMode mode) {
            requireConfigurable();
            graphMode = Objects.requireNonNull(mode);
            bindSubject();
            if (mode == GraphMode.ACYCLIC) catalystPolicy = CatalystPolicy.MINIMAL;
            return this;
        }

        public Work catalysts(CatalystPolicy policy) {
            requireConfigurable();
            catalystPolicy = graphMode == GraphMode.ACYCLIC ? CatalystPolicy.MINIMAL : Objects.requireNonNull(policy);
            return this;
        }

        public Coverage coverage() { return coverage; }

        Work reuseCandidate(GraphPlan<K> previous) {
            return reuseCandidate(previous, false);
        }

        Work reuseCandidate(GraphPlan<K> previous, boolean allowRebind) {
            requireConfigurable();
            reuseCandidate = previous;
            this.allowRebind = allowRebind;
            return this;
        }

        private boolean conditionalPreviews, previewConfigured;

        /** Request owners may retain a verified refill witness after domain search. */
        Work conditionalPreviews(boolean enabled) {
            requireConfigurable();
            conditionalPreviews = enabled;
            previewConfigured = true;
            return this;
        }

        /** Freeze a trusted subject directly from the request, independently of the answer. */
        public CapturedProof.Target proofTarget(long maximumWork, long maximumBytes) {
            var base = export(null, CapturedBounds.Facts.empty(), maximumWork, maximumBytes);
            return new CapturedProof.Target(base.snapshot(), base.request(), graphMode);
        }

        /** During certification and after close the published word and each
         * completed bound are exportable with a separate caller-supplied budget. */
        public CapturedProof.Certificate certificate(long maximumWork, long maximumBytes) {
            var finished = result;
            var version = publication;
            if (finished == null) {
                var snapshot = latest();
                var receipt = snapshot.receipt() != null ? snapshot.receipt() : snapshot.originalReceipt();
                if (receipt != null) return receipt.certificate(maximumWork, maximumBytes);
                if (version == null) throw new IllegalStateException("No exportable result");
                finished = version.result();
            }
            return export(finished, version == null ? CapturedBounds.Facts.empty() : version.facts(), maximumWork, maximumBytes);
        }

        private CapturedProof.Certificate export(Result<K> selected, CapturedBounds.Facts<K> facts,
                                                  long maximumWork, long maximumBytes) {
            if (stateFamilies) throw new UnsupportedOperationException("Dynamic states are not a closed finite capture");
            return CapturedProof.capture(entries, captureComplete, target, amount, stock, external, requiredSeeds,
                    preserve, forceCraft, graphMode, selected, facts, maximumWork, maximumBytes);
        }

        PlanningBudget ownerBudget() { return budget; }

        @Override
        public boolean advance(PlanningScheduler.Slice slice) {
            if (result != null) return true;
            if (closed) throw new IllegalStateException("Closed captured planning work");
            try {
                if (slice == null) return step(null);
                while (slice.nextUncharged()) {
                    if (step(slice)) return true;
                    if (waitingFor() != null) return false;
                }
                return false;
            } catch (PlanningBudget.Exhausted limit) {
                // Direct step users have the same guarantee as the scheduler:
                // a cut in the optional verifier cannot erase a paid result.
                if (!inventoryProof && (certification == null || !PlanRetention.usable(publication.result().plan())))
                    throw limit;
                requestStop = limit.limit();
                interrupted(limit, null);
                return true;
            } catch (RuntimeException failure) {
                PlanRetention.checkSignal(failure);
                if (PlanRetention.inFlight(waitingFor())) throw failure;
                var stop = PlanRetention.exhaustion(failure);
                var saved = interrupted(stop, stop == null ? failure : null);
                if (stop == null) {
                    if (!PlanRetention.published(this, saved)) {
                        result = null;
                        throw failure;
                    }
                    PlanRetention.secondaryFailure(budget, "capture_refinement", failure);
                }
                return true;
            }
        }

        public boolean step() { return advance(null); }

        /** The finite state view only exports one physically verified
         * word. No bindings report, negative conclusion or optimality
         * proof from this subcatalog is needed by its owner. */
        private boolean forwardSampled;

        boolean stepForWitness() {
            // The finite state owner already ran the stock-forward pass
            // over these exact transitions. Try the other frontiers first.
            forwardSampled = true;
            try {
                if (step()) return true;
            } catch (PlanningBudget.Exhausted limit) {
                // A physical replay may precede a binding-report charge.
                // Harvest through the same startup gate as a public cut.
                if (PlanRetention.inFlight(waitingFor()) || !limited(limit).plan().feasible()) throw limit;
                return true;
            }
            var word = latest().plan();
            if (word == null || !word.feasible() || PlanRetention.inFlight(waitingFor())) return false;
            allocationView = true;
            finishUnchecked(word.alternatives().isEmpty() ? word : word.withAlternatives(List.of()),
                    GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL);
            return true;
        }

        private boolean step(PlanningScheduler.Slice slice) {
            if (result != null) return true;
            budget.checkpoint();
            if (certification != null) {
                budget.phase(PlanningBudget.Phase.VERIFY);
                boolean done = certification.step();
                publishPaid();
                if (done) settlePublication();
                return done;
            }
            if (startupVerification != null) {
                verifyStartup();
                return result != null;
            }
            if (replay != null) {
                if (!replay.step()) return false;
                var checked = replay.result();
                if (checked != null) coverage = new Coverage(++revision, replay.domains(), false);
                replay.close();
                replay = null;
                // A failed proposal leaves discovery and all domain cursors untouched.
                if (checked == null) return false;
                allocationView = true;
                finishUnchecked(checked, GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL);
                budget.exportProof(sink -> sink.markIncomplete());
                return true;
            }
            if (phase != 3) budget.phase(PlanningBudget.Phase.BUILD);
            if (phase == 13) { symbolic.step(); return result != null; }
            if (stateHintTrial && (phase == 8 || phase == 9) && budget.nodes() - hintTrialStarted >= hintTrialAllowance) {
                if (stateSupport != null) stateSupport.close();
                stateSupport = null;
                if (statePlanning != null) statePlanning.close();
                statePlanning = null; closeStateStock();
                budget.note("candidate_state_source_hints", "limited; remaining=" + stateRemaining() + "; negative_transfer=false");
                if (!beginStateRecovery()) {
                    if (!fullStateTried) beginStatePlanning(entries);
                    else phase = 1;
                }
                return false;
            }
            if (phase == 0) {
                indexPotentialProducer();
            } else if (phase == 1) {
                expandOrDiscover();
            } else if (phase == 2) {
                freeze();
            } else if (phase == 8) {
                if (fixedTools != null && statePlanning == null) {
                    if (fixedTools.step()) {
                        var view = fixedTools.result();
                        if (view == null) resumeStateSources();
                        else {
                            budget.note("candidate_fixed_tools", "stocked; negative_proofs=false");
                            statePlanning = new CapturedStatePlanning<>(view, target, amount, stock, external, requiredSeeds,
                                    preserve, forceCraft, budget, fixedTools.remaining(), catalystPolicy);
                        }
                    }
                    return false;
                }
                if (stateStock != null && budget.nodes() - stockTrialStarted >= stockTrialAllowance) {
                    retryFullStock(); return false;
                }
                if (statePlanning.step()) {
                    var plan = statePlanning.result(); statePlanning.close(); statePlanning = null;
                    if (plan != null) {
                        rememberStockKeys = stateStock == null;
                        closeStateStock();
                        allocationView = true;
                        finish(plan, GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL);
                    } else if (fixedTools != null) resumeStateSources();
                    else if (stateStock != null) retryFullStock();
                    else if (beginStateRecovery()) { /* Continue the same arm with additional source support. */ }
                    else if (!fullStateTried) beginStatePlanning(entries);
                    else phase = 1;
                }
            } else if (phase == 9) {
                if (stateSupport.step()) {
                    stateSourceIndices = sharedProducers ? stateSupport.retainedIndices() : null;
                    var selected = stateSupport.result(); stateSupport.close(); stateSupport = null;
                    if (selected != null && sharedProducers) stateSupports.retain(target, requiredSeeds.keySet(), selected, budget);
                    if (selected == null && beginStateRecovery()) return false;
                    beginStatePlanning(selected == null ? entries : selected);
                }
            } else if (phase == 10) {
                if (budget.nodes() - stockTrialStarted >= stockTrialAllowance) retryFullStock();
                else if (stateStock.step()) {
                    var projected = stateStock.result();
                    if (projected == null) retryFullStock();
                    else {
                        budget.note("candidate_state_stock", "projected=" + projected.size() + "; inventory=" + stock.size() +
                                "; trial_allowance=" + stockTrialAllowance + "; negative_proofs=false");
                        startStatePlanning(projected);
                    }
                }
            } else if (phase == 11) {
                if (refillRecovery.step()) {
                    var recovered = refillRecovery.result(); refillRecovery.close(); refillRecovery = null;
                    finishRecovery(recovered);
                }
            } else {
                if (solving.stepAdmitted(slice)) acceptSolve(solving.result());
            }
            return result != null;
        }

        // State restoration and force checks have finished. Publishing
        // structural hints for future requests cannot revoke this witness.
        // Cancellation stays exceptional and finish() still owns startup.
        private boolean rememberStockKeys;

        private void rememberState(GraphPlan<K> plan) {
            if (!sharedProducers || stateSupports == null) return;
            PlanRetention.optional(budget, "candidate_state_retention", () -> {
                stateSourceHints.retain(entries, stateSourceIndices, budget);
                if ((stateRecoveryTried || stateHintsTried) && stateSources != entries)
                    stateSupports.retainExpanded(target, requiredSeeds.keySet(), stateSources, budget);
                if (rememberStockKeys)
                    stateSupports.retainStockKeys(target, requiredSeeds.keySet(), stateSources,
                            plan.initialExact().keySet(), stock.size(), budget);
            });
        }

        private void beginRecovery(GraphPlan<K> plan) {
            // The loan must be repriced against this inventory. A restricted
            // startup check (if needed) also gates the pre-recovery word.
            refillCandidate = plan;
            if (!preserve) outcomes.selectPrimary(plan);
            refillRecovery = new CapturedRefillRecovery<>(CapturedCatalog.this, entries, plan, stock, external,
                    requiredSeeds, forceCraft, catalystPolicy, budget);
            if (!preserve) refillRecovery.publishTo(outcomes);
            phase = 11;
        }

        private void finishRecovery(GraphPlan<K> recovered) {
            var plan = recovered == null ? refillCandidate : recovered;
            finish(plan, plan.feasible() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.INCOMPLETE_MODEL);
        }

        private void indexPotentialProducer() {
            budget.compilationCheck();
            if (!producerLookup) {
                producerLookup = true;
                var cached = cachedProducers();
                if (cached != null) {
                    producers = cached.view; sharedProducers = true; entry = entries.size();
                    budget.note("candidate_index", "hit; keys=" + producers.size() + "; references=" + cached.references);
                }
            }
            if (entry == entries.size()) {
                if (!sharedProducers) {
                    var saved = retainProducers(producers, producerMemory, producerReferences, budget);
                    if (saved != null) {
                        // Another request may have published first. Release only
                        // this request's duplicate storage, never the shared map.
                        if (saved.storage != producers) producers.clear();
                        producers = saved.view; sharedProducers = true;
                        budget.release(producerMemory); memory -= producerMemory; producerMemory = 0;
                        budget.note("candidate_index", "retained; keys=" + producers.size() + "; bytes=" + saved.bytes);
                    }
                }
                discover(target);
                for (K key : requiredSeeds.keySet()) discover(key);
                if (reuseCandidate != null) {
                    // Dynamic state plans do not carry stable capture ordinals.
                    if (!stateFamilies && graphMode == GraphMode.FULL)
                        replay = new CapturedPlanReuse<>(reuseCandidate, entries, producers, order(), preserve, budget, started, allowRebind);
                    else budget.note("plan_reuse", "declined; reason=captured_scope");
                    reuseCandidate = null;
                }
                if (stateFamilies && graphMode == GraphMode.FULL) {
                    stateStarted = budget.nodes(); stateAllowance = budget.remainingWork() / 2;
                    var hint = stateSupports == null ? null : stateSupports.select(target, requiredSeeds.keySet(), budget);
                    if (hint != null) {
                        budget.note("candidate_state_support", "reused; selected=" + hint.sources().size() + "; catalog=" + entries.size() + "; negative_proofs=false");
                        beginStatePlanning(hint.sources(), hint.stockKeys()); return;
                    }
                    if (entries.size() > 128) stateSupport = CapturedStateSupport.create(entries, producers, target, requiredSeeds.keySet(), budget,
                            sharedProducers ? stateProducers : null);
                    if (stateSupport != null) phase = 9;
                    else beginStatePlanning(entries);
                } else phase = 1;
                return;
            }
            var recipe = entries.get(entry).recipe();
            if (recipe.size() == 0) {
                nextIndexEntry();
            } else if (output < recipe.outputs().size()) {
                // Advance after the complete key + reference debit. Resuming
                // a paused public Work must never publish a partial index.
                var value = recipe.outputs().get(output);
                if (value.amount() > 0) producer(value.what());
                output++;
            } else if (input < recipe.inputs().size()) {
                var choices = recipe.inputs().get(input).candidates();
                if (candidate < choices.size()) {
                    var value = choices.get(candidate);
                    // Actual container returns can introduce a later producer.
                    // Virtual reusable self-returns never manufacture stock.
                    if (value.remaining() != null) producer(value.remaining());
                    candidate++;
                } else {
                    input++;
                    candidate = 0;
                }
            } else nextIndexEntry();
        }

        private void nextIndexEntry() {
            entry++;
            output = input = candidate = 0;
        }

        private void beginStatePlanning(List<Entry<K>> sources) {
            beginStatePlanning(sources, null);
        }

        private boolean beginStateRecovery() {
            stateHintTrial = false;
            if (entries.size() <= 128) return false;
            if (!stateHintsTried) {
                stateHintsTried = true;
                var hints = sharedProducers && stateSourceHints != null ? stateSourceHints.get(entries, budget) : null;
                stateSupport = CapturedStateSupport.recoverHints(entries, producers, target, requiredSeeds.keySet(), budget,
                        sharedProducers ? stateProducers : null, stateRemaining(), hints);
                if (stateSupport != null) {
                    stateHintTrial = true; hintTrialStarted = budget.nodes();
                    hintTrialAllowance = Math.min(65_536, stateRemaining() / 4);
                    budget.note("candidate_state_source_hints", "start; sources=" + hints.size() + "; remaining=" + stateRemaining() +
                            "; allowance=" + hintTrialAllowance + "; negative_proofs=false");
                    phase = 9; return true;
                }
            }
            if (stateRecoveryTried) return false;
            stateRecoveryTried = true;
            stateSupport = CapturedStateSupport.recover(entries, producers, target, requiredSeeds.keySet(), budget,
                    sharedProducers ? stateProducers : null, stateRemaining());
            if (stateSupport == null) return false;
            budget.note("candidate_state_support_recovery", "start; remaining=" + stateRemaining() + "; negative_proofs=false");
            phase = 9; return true;
        }

        private void beginStatePlanning(List<Entry<K>> sources, List<K> stockKeys) {
            stateSources = sources;
            fullStateTried = sources == entries;
            if (fullStateTried) stateSourceIndices = null;
            long remaining = stateRemaining();
            if (fullStateTried && phase == 8) budget.note("candidate_state_support", "retry_full_state; remaining=" + remaining +
                    "; shared_allowance=" + stateAllowance + "; negative_transfer=false");
            // Check live captured stock before replaying a previous order's key subset.
            // A new fixed point may have arrived since that order consumed a finite tool.
            if (fixedToolChoices && !fixedToolsTried && !stateHintTrial && remaining >= 4096) {
                fixedToolsTried = true;
                fixedTools = new CapturedFixedTools<>(sources, stock, external, budget, remaining / 4);
                savedStockKeys = stockKeys;
                phase = 8;
                return;
            }
            beginStateStock(stockKeys);
        }

        private void resumeStateSources() {
            fixedTools.close();
            fixedTools = null;
            allocationView = false;
            beginStateStock(savedStockKeys);
            savedStockKeys = null;
        }

        private void beginStateStock(List<K> stockKeys) {
            long remaining = stateRemaining();
            if (remaining >= 2048) stateStock = CapturedStockProjection.create(stockKeys, stock, budget);
            if (stateStock != null) {
                stockTrialStarted = budget.nodes(); stockTrialAllowance = remaining / 2;
                phase = 10;
            } else startStatePlanning(stock);
        }

        private long stateRemaining() { return Math.max(0, stateAllowance - (budget.nodes() - stateStarted)); }

        private void startStatePlanning(Map<K, Long> view) {
            // Selection, the small positive attempt and original state attempt
            // share one lifetime allowance. A private miss cannot exclude sources.
            // The outer stock trial owns its deadline; do not halve the nested
            // recovery admission again before it has performed any actual work.
            long remaining = stateRemaining();
            if (stateHintTrial) remaining = Math.min(remaining, Math.max(0, hintTrialAllowance - (budget.nodes() - hintTrialStarted)));
            statePlanning = new CapturedStatePlanning<>(stateSources, target, amount, view, external, requiredSeeds,
                    preserve, forceCraft, budget, remaining, catalystPolicy);
            phase = 8;
        }

        private void retryFullStock() {
            if (statePlanning != null) statePlanning.close();
            statePlanning = null; closeStateStock();
            budget.note("candidate_state_stock", "retry_full_stock; remaining=" + stateRemaining() +
                    "; shared_allowance=" + stateAllowance + "; negative_transfer=false");
            startStatePlanning(stock);
        }

        private void closeStateStock() {
            if (stateStock != null) stateStock.close();
            stateStock = null;
        }

        private void producer(K key) {
            var values = producers.get(key);
            if (values == null) {
                reserve(144);
                producerMemory += 144;
                values = new ArrayList<>();
                producers.put(key, values);
            }
            if (values.isEmpty() || values.get(values.size() - 1) != entry) {
                reserve(16);
                producerMemory += 16; producerReferences++;
                values.add(entry);
            }
        }

        private void discover(K key) {
            budget.compilationCheck();
            if (discovered.contains(key)) return;
            reserve(112);
            discovered.add(key);
            pendingKeys.addLast(key);
        }

        private void expandOrDiscover() {
            budget.compilationCheck();
            if (expanding != null) {
                if (expanding.discoverEdges()) expanding = null;
            } else if (!pendingDomains.isEmpty()) {
                expanding = pendingDomains.removeFirst();
            } else if (provider < providers.size()) {
                int index = providers.get(provider++);
                if (!active.containsKey(index)) {
                    var state = activate(index);
                    pendingDomains.addLast(state);
                }
            } else if (!pendingKeys.isEmpty()) {
                providers = producers.getOrDefault(pendingKeys.removeFirst(), List.of());
                provider = 0;
            } else {
                boolean fullyExpanded = true;
                long materialized = 0;
                var scopes = new ArrayList<DomainCoverage>();
                for (var state : active.values()) {
                    budget.compilationCheck();
                    if (state.fixed != null) materialized++;
                    fullyExpanded &= !state.domain.hasNext();
                    scopes.add(new DomainCoverage(entries.get(state.index).id(), state.domain.coveredPrefix(),
                            state.domain.size(), List.copyOf(state.additional), state.domain.captureComplete()));
                }
                coverage = new Coverage(++revision, scopes, fullyExpanded && captureComplete);
                // Existing portable journals certify their concrete count model.
                // Until they also carry capture domains, explicitly prevent the
                // archive being presented as a complete full-catalog proof.
                if (!coverage.complete()) budget.exportProof(sink -> sink.markIncomplete());
                budget.note("candidate_coverage", "revision=" + revision + "; domains=" + scopes.size() +
                        "; complete=" + coverage.complete() + "; materialized=" + materialized);
                // A rejected state proposal cannot narrow the canonical view.
                allocationView = !fullyExpanded;
                if (allocationView) {
                    symbolic = new Symbolic();
                    symbolic.start();
                } else phase = 2;
            }
        }

        /**
         * Owns all speculative bindings for the current NEXT attempt. Discovery
         * visits candidate edges once. Only an actual assignment crosses from
         * the immutable domains into a disposable physical verification trial.
         */
        private final class Symbolic implements AutoCloseable {
            private enum Stage { TERMINAL, DEMAND, BALANCE, FLOW, STOCK_CHECK, RESTORE, CHECK_DOMAIN, VERIFY, STARTUP, FORWARD, SUPPORT, DELIVER }
            private Stage stage;
            private GraphPlan<K> verified;
            private GraphPlan.Result verdict;
            private Iterator<DomainState> recording;
            private List<DomainCoverage> scopes;
            private int retained;
            private CapturedBindingTrial<K> trial;
            private CapturedTerminalMatching<K> terminal;
            private CapturedFlowAllocation<K> counts;
            private CapturedFlowWitness<K> witness;
            private CapturedStartupPath<K> startup;
            private CapturedDemandClosure<K> demand;
            private CapturedDemandClosure<K> suspended;
            private boolean continuingDemand;
            private BalancedFlow<K> balance;
            private List<CapturedFlowAllocation.Variant> selected = List.of();
            private Map<K, BigInteger> loans = Map.of();
            private int at;
            private long resolutions, discarded, peakBytes, trials, retries;
            private int peakBindings;
            private Iterator<Integer> admitting;
            private long previousFingerprint, repeatedFingerprints;
            private boolean haveFingerprint;
            private final boolean previews = conditionalPreviews || !previewConfigured && captureComplete;
            private boolean stockRejected, stockUnresolved, forwardTried, supplying;
            private boolean coldFlow, startupTried, advancing, relaxFirst, paidRejected;
            // A verified preview owns its exact bindings until a fully
            // checked, stock-funded plan can replace it.
            private GraphPlan<K> savedPreview;
            private boolean challenged;
            private CapturedCertification<K> stockCheck;
            private CapturedBindingTrial<K> savedBindings;

            void start() {
                phase = 13;
                // Direct planning against a complete capture supports refills.
                // A nested funded retry explicitly disables further loans.
                conditionalPreviews = previews;
                // Reserve space for the final immutable coverage now. The
                // handoff must succeed even if the next charge hits a limit.
                reserve(448L + 160L * active.size());
                allocationView = true;
                if (producers.getOrDefault(target, List.of()).size() == 1) {
                    terminal = new CapturedTerminalMatching<>(stock, requiredSeeds, producers, external,
                            target, amount, forceCraft, graphMode, budget);
                    admitting = sourceOrder.iterator();
                    stage = Stage.TERMINAL;
                } else startFlow();
            }

            private void startFlow() {
                if (terminal != null) terminal.close();
                terminal = null;
                // With changing input states the next accessible transition
                // is often forced by the inventory. Run that existing frontier
                // once, before constructing a variable per state. Failure
                // resumes all ordinary symbolic paths.
                if (!forwardSampled && hasTransition && graphMode == GraphMode.FULL && !stateFamilies && !forwardTried) {
                    beforeCounts = true;
                    startForward();
                    return;
                }
                if (previews && canProbeStartup() && captureComplete && forceCraft && !external.contains(target) &&
                        requiredSeeds.isEmpty() && discovered.size() <= Long.SIZE / 2) {
                    demand = new CapturedDemandClosure<>(entries, sourceOrder, producers, stock, external, target, amount, budget);
                    stage = Stage.DEMAND;
                    return;
                }
                startCounts();
            }

            private void startCounts() {
                if (demand != null) {
                    if (continuingDemand) {
                        demand.close();
                        demand = null;
                        continuingDemand = false;
                        if (canSupply()) startSupply();
                        else startForward();
                        return;
                    }
                    // Keep the antichain only across a cold count admission.
                    // A live integer or balance search owns its full window.
                    if (demand.parkable() && canSupply() && !coProducts && !feedChoices &&
                            CapturedFlowAllocation.coldCountGrant(budget) != 0) {
                        suspended = demand;
                    } else demand.close();
                    demand = null;
                }
                if (balance != null) {
                    balance.close();
                    balance = null;
                } else if ((coProducts || feedChoices) && canProbeStartup() && forceCraft &&
                        captureComplete && requiredSeeds.isEmpty()) {
                    balance = new BalancedFlow<>(null, entries, producers, target, amount, stock, external, previews, budget);
                    stage = Stage.BALANCE;
                    return;
                }
                if (counts == null) counts = allocationModel().symbolic(graphMode, false);
                if (canSupply() && canProbeStartup() && captureComplete && active.size() == entries.size())
                    counts.openFrontier(discovered);
                stage = Stage.FLOW;
            }

            private CapturedFlowAllocation<K> allocationModel() {
                return new CapturedFlowAllocation<>(entries, producers, target, amount, stock, external, requiredSeeds,
                        forceCraft, budget);
            }

            private boolean canSupply() {
                return previews && !supplying && savedPreview == null && budget.remainingWork() > 0;
            }

            private void startSupply() {
                supplying = true;
                // A cold flow can have no first firing despite a balanced
                // return chain. Try a single advance before opening raw credit.
                // Only fixed bindings are known at this point. Keep the later
                // selected-binding pass for routes involving substitutions.
                if (coldFlow && canProbeStartup()) {
                    var fixed = sourceOrder.stream().map(index -> {
                        var state = active.get(index);
                        return state.fixed;
                    });
                    startup = new CapturedStartupPath<>(fixed.iterator(), sourceOrder.size(), stock, external, target, budget);
                    stage = Stage.STARTUP;
                } else openCredit();
            }

            private void openCredit() {
                advancing = false;
                counts = allocationModel().symbolicSupply(graphMode, relaxFirst);
                stage = Stage.FLOW;
            }

            private boolean canProbeStartup() {
                return graphMode == GraphMode.FULL && !stateFamilies;
            }

            private void releaseSuspended() {
                if (suspended != null) suspended.close();
                suspended = null;
            }

            private void endFlow() {
                if (!supplying) {
                    relaxFirst = counts.relaxFirst();
                    stockUnresolved = !inventoryProof && counts.stockUnresolved();
                    coldFlow = counts.unreachable();
                    if (suspended == null && !stockRejected && stockUnresolved && !coldFlow &&
                            canSupply() && counts.tryUnclaimedStock()) return;
                }
                counts.close();
                counts = null;
                if (suspended != null) {
                    if (!stockRejected && stockUnresolved && !coldFlow && canSupply() &&
                            suspended.resume(CapturedFlowAllocation.coldCountGrant(budget))) {
                        demand = suspended;
                        suspended = null;
                        continuingDemand = true;
                        stage = Stage.DEMAND;
                        return;
                    }
                    releaseSuspended();
                }
                if (advancing) {
                    openCredit();
                    return;
                }
                // A failed physical pairing says nothing about other orders.
                // Finish stock-only retries and try one forward execution before
                // introducing credit. Ordinary shortages go straight to supply.
                if (!stockRejected && canSupply()) startSupply();
                else startForward();
            }

            void step() {
                switch (stage) {
                    case TERMINAL -> {
                        if (admitting.hasNext() && terminal.declined() == null) {
                            terminal.admissionCheck();
                            int index = admitting.next();
                            terminal.addSource(index, entries.get(index).recipe(), active.get(index).domain);
                            return;
                        }
                        if (!terminal.step()) return;
                        var values = terminal.results();
                        if (terminal.declined() != null || values.isEmpty() || !previews && !terminal.missing().isEmpty()) {
                            budget.note("candidate_terminal", "declined=" + terminal.declined() + "; added=0");
                            startFlow();
                        } else {
                            budget.note("candidate_terminal", "bindings=" + values.size() +
                                    "; refill_keys=" + terminal.missing().size());
                            restore(values, terminal.missing());
                        }
                    }
                    case FLOW -> {
                        boolean finished = counts.step();
                        if (suspended != null && !counts.countTurnUnclaimed()) releaseSuspended();
                        if (!finished) {
                            if (!challenged && counts.stockConflict() && canSupply() && captureComplete &&
                                    canProbeStartup() && active.size() == entries.size()) {
                                challenged = true;
                                stockCheck = new CapturedCertification<>(entries, order(), null, budget);
                                stage = Stage.STOCK_CHECK;
                            }
                            return;
                        }
                        var values = counts.results();
                        if (values.isEmpty()) endFlow();
                        else restore(values, counts.refill());
                    }
                    case STOCK_CHECK -> {
                        budget.phase(PlanningBudget.Phase.VERIFY);
                        if (!stockCheck.step()) return;
                        var facts = stockCheck.paid();
                        if (!facts.has(CapturedProof.Claim.ORIGINAL_INFEASIBLE)) {
                            stockCheck.close();
                            stockCheck = null;
                            stage = Stage.FLOW;
                            return;
                        }
                        publication = new Publication<>(new Result<>(empty(GraphPlan.Result.INFEASIBLE), coverage), facts);
                        inventoryProof = true;
                        outcomes.publish(publication.result(), facts);
                        // Keep the physical walk after an order rejection, including
                        // a priced projection which failed to start. The published
                        // stock proof lets this walk rank terminal payments over
                        // the full order. It says nothing about the proposed bill.
                        budget.note("candidate_stock", "original shortage certified; opening credit");
                        if (stockRejected || paidRejected) {
                            counts.afterStockProof();
                            stage = Stage.FLOW;
                        } else endFlow();
                    }
                    case BALANCE -> {
                        if (!balance.step()) return;
                        if (balance.paused()) {
                            counts = allocationModel().symbolic(graphMode, false);
                            balance.resume(counts);
                        } else if (balance.success()) restore(balance.variants(), balance.gaps());
                        else startCounts();
                    }
                    case DEMAND -> {
                        if (!demand.step()) return;
                        if (demand.path().isEmpty()) startCounts();
                        else restore(demand.path(), demand.loans());
                    }
                    case RESTORE -> {
                        if (at < selected.size()) {
                            var v = selected.get(at++);
                            var state = active.get(v.entry());
                            if (state == null) { reject("outside_capture"); return; }
                            if (v.width() != 0) trial.beginPeriod(v.width(), v.firings());
                            add(state, v.ordinal(), v.firings());
                        } else {
                            long fingerprint = trial.fingerprint();
                            if (haveFingerprint && previousFingerprint == fingerprint) repeatedFingerprints++;
                            previousFingerprint = fingerprint;
                            haveFingerprint = true;
                            if (graphMode == GraphMode.ACYCLIC) stage = Stage.CHECK_DOMAIN;
                            else verify();
                        }
                    }
                    case CHECK_DOMAIN -> {
                        if (!trial.advanceDomain(target, requiredSeeds.keySet())) return;
                        if (trial.admitted()) verify();
                        else reject("cyclic_support");
                    }
                    case VERIFY -> {
                        if (!witness.step()) return;
                        var plan = witness.result();
                        boolean orderRejected = witness.orderRejected();
                        witness.close();
                        witness = null;
                        if (orderRejected && supplying && coldFlow && !startupTried && loans.isEmpty() &&
                                canProbeStartup()) {
                            startupTried = true;
                            startup = new CapturedStartupPath<>(trial.recipes().iterator(), trial.size(), stock,
                                    external, target, budget);
                            stage = Stage.STARTUP;
                            return;
                        }
                        if (plan != null && !loans.isEmpty()) plan = trial.bill(plan, stock, external, loans);
                        if (plan == null) reject(orderRejected ? "physical_order" : "inconclusive", orderRejected);
                        else publish(plan);
                    }
                    case STARTUP -> {
                        if (!startup.step()) return;
                        var proposed = startup.loan();
                        startup.close();
                        startup = null;
                        if (trial == null) {
                            if (proposed.isEmpty()) openCredit();
                            else {
                                advancing = true;
                                counts = allocationModel().symbolicStartup(proposed);
                                stage = Stage.FLOW;
                            }
                        } else if (proposed.isEmpty()) reject("physical_order", true);
                        else {
                            loans = proposed;
                            budget.note("candidate_refill", "checking one circulating input");
                            verify();
                        }
                    }
                    case FORWARD -> forward();
                    case SUPPORT -> support();
                    case DELIVER -> {
                        if (recording.hasNext()) {
                            recordOne(recording.next());
                        } else deliver();
                    }
                }
            }

            private void restore(List<CapturedFlowAllocation.Variant> variants, Map<K, BigInteger> bill) {
                selected = variants;
                loans = bill;
                trial = new CapturedBindingTrial<>(budget);
                if (demand != null || counts != null && counts.hasPhysicalOrder() ||
                        terminal != null) trial.retainOrder();
                trials++;
                at = 0;
                stage = Stage.RESTORE;
            }

            private GraphRecipe<K> add(DomainState state, BigInteger ordinal, BigInteger n) {
                var recipe = trial.add(state.index, entries.get(state.index), state.domain, ordinal, n,
                        state.fixed);
                if (balance != null && recipe != null) balance.resolved(state.index, recipe.id());
                if (recipe != null && !state.singleton()) resolutions++;
                peakBindings = Math.max(peakBindings, trial.size());
                peakBytes = Math.max(peakBytes, trial.bytes());
                return recipe;
            }

            private void verify() {
                var funded = trial.funded(stock, loans, target, requiredSeeds.keySet());
                peakBytes = Math.max(peakBytes, trial.bytes());
                witness = new CapturedFlowWitness<>(trial.recipes(), trial.counts(), target, amount, funded, external,
                        requiredSeeds, preserve, forceCraft, budget, graphMode, trial.order(), !loans.isEmpty(),
                        counts != null && counts.relaxFirst());
                if (balance != null) witness.lotQuotas(balance.quotas());
                stage = Stage.VERIFY;
            }

            void reject(String cause) { reject(cause, false); }

            private void reject(String cause, boolean orderRejected) {
                if (orderRejected && balance != null && !loans.isEmpty()) paidRejected = true;
                int rejected = trial == null ? 0 : trial.size();
                if (trial != null) {
                    peakBytes = Math.max(peakBytes, trial.bytes());
                    discarded += rejected;
                    trial.close();
                    trial = null;
                }
                selected = List.of();
                loans = Map.of();
                budget.note("candidate_rejected", "mode=" + graphMode + "; cause=" + cause +
                        "; bindings=" + rejected + "; negative_transfer=false");
                if (balance != null && stage == Stage.VERIFY && graphMode == GraphMode.FULL && balance.rescale())
                    stage = Stage.BALANCE;
                else if (demand != null || balance != null) {
                    boolean rejectedBalance = balance != null && stage == Stage.VERIFY;
                    startCounts();
                    // The projected supplier mix failed replay. Let the
                    // unfixed rows choose the next mix before branching.
                    if (rejectedBalance) counts.preferRelaxation();
                } else if (terminal != null) startFlow();
                else if (counts != null) {
                    if (!supplying) stockRejected = true;
                    if (!advancing && counts.retry(orderRejected)) {
                        retries++;
                        stage = Stage.FLOW;
                    } else endFlow();
                } else if (stage == Stage.FORWARD) endForward();
                else unknown();
            }

            private boolean beforeCounts;

            private void startForward() {
                if (graphMode == GraphMode.FULL && !forwardTried && !inventoryProof) {
                    forwardTried = true;
                    reachable = new CapturedReachableWitness<>(entries, producers, target, amount, stock, external,
                            requiredSeeds, preserve, forceCraft, budget);
                    if (!preserve) reachable.publishTo(outcomes);
                    stage = Stage.FORWARD;
                } else endForward();
            }

            private void forward() {
                if (!reachable.step()) return;
                var plan = reachable.result();
                if (plan == null) { endForward(); return; }
                var variants = reachable.variants();
                for (var variant : variants) {
                    budget.compilationCheck();
                    var state = active.get(variant.entry());
                    if (state == null) { endForward(); return; }
                    if (!state.singleton()) {
                        reserve(128L + variant.ordinal().bitLength() / 8);
                        state.additional.add(variant.ordinal());
                    }
                }
                resolutions += variants.size();
                peakBindings = Math.max(peakBindings, variants.size());
                publish(plan);
            }

            private void endForward() {
                if (reachable != null) {
                    reachable.close(); reachable = null;
                    for (var state : active.values()) state.additional.clear();
                }
                if (beforeCounts) {
                    beforeCounts = false;
                    startFlow();
                    return;
                }
                if (canSupply()) {
                    startSupply();
                    return;
                }
                // A locally funded assignment or an explicit producer hint
                // can be checked by the ordinary planner for state returns,
                // startup and other non-additive contracts.
                stage = Stage.SUPPORT;
                trial = new CapturedBindingTrial<>(budget);
                trials++;
                // Reuse the exhausted discovery queue for the actual support.
                // Follow only the inputs of bindings selected in this trial.
                discovered.clear();
                supportKey(target);
                for (K key : requiredSeeds.keySet()) supportKey(key);
            }

            private void supportKey(K key) {
                budget.compilationCheck();
                if (producers.containsKey(key) && discovered.add(key)) pendingKeys.addLast(key);
            }

            private void supportBinding(DomainState state, BigInteger ordinal) {
                var recipe = add(state, ordinal, null);
                if (recipe != null) for (K key : recipe.inputs().keySet()) supportKey(key);
            }

            private void support() {
                if (allocation != null) {
                    if (!allocation.step()) return;
                    allocated = allocation.results();
                    allocation.close();
                    allocation = null;
                    allocatedIndex = 0;
                    return;
                }
                if (allocatedIndex < allocated.size()) {
                    supportBinding(allocating, allocated.get(allocatedIndex++));
                    return;
                }
                if (allocating != null) {
                    if (allocated.isEmpty()) {
                        var recipe = entries.get(allocating.index).recipe();
                        // A stronger stock hint can delay the first conditional result.
                        // Spend on it only after retention or for a stock-only request.
                        var ordinal = CapturedBindingChoice.select(recipe, allocating.domain.encoder(), stock, external, graphMode,
                                budget, producers::containsKey, !previews || savedPreview != null);
                        if (ordinal != null) supportBinding(allocating, ordinal);
                    }
                    allocating = null;
                    allocated = List.of();
                    allocatedIndex = 0;
                    return;
                }
                if (provider < providers.size()) {
                    budget.compilationCheck();
                    var state = active.get(providers.get(provider++));
                    if (state == null || state.supported) return;
                    state.supported = true;
                    if (state.singleton()) supportBinding(state, BigInteger.ZERO);
                    else {
                        allocating = state;
                        var recipe = entries.get(state.index).recipe();
                        allocation = new CapturedInputAllocation<>(recipe, state.domain, stock, external, budget);
                    }
                    return;
                }
                if (!pendingKeys.isEmpty()) {
                    budget.compilationCheck();
                    providers = producers.get(pendingKeys.removeFirst());
                    provider = 0;
                    return;
                }
                if (trial.size() == 0) { unknown(); return; }
                indexing = new CatalogIndex<>(trial.recipes());
                phase = 2;
            }

            private void unknown() {
                if (savedPreview != null) {
                    ready(savedPreview, GraphPlan.Result.INCOMPLETE_MODEL);
                    return;
                }
                budget.failureDetail("SYMBOLIC_ASSIGNMENT_INCONCLUSIVE: mode=" + graphMode + "; no verified physical witness");
                certify(empty(GraphPlan.Result.UNKNOWN), GraphPlan.Result.UNKNOWN);
            }

            private void publish(GraphPlan<K> plan) {
                if (plan.feasible()) finish(plan, GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL);
                else if (previews && savedPreview == null && !plan.missingExact().isEmpty()) {
                    if (stage == Stage.SUPPORT) {
                        plan = checkedPreview(plan);
                        if (plan == null) { reject("unfunded_support"); return; }
                        if (plan.feasible()) { finish(plan, GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL); return; }
                    }
                    if (graphMode == GraphMode.FULL && stateFamilies) {
                        beginRecovery(plan);
                    } else finish(plan, GraphPlan.Result.INCOMPLETE_MODEL);
                } else if (savedPreview == null && switch (plan.result()) {
                    case TIMEOUT, SEARCH_LIMIT, MEMORY_LIMIT, GRAPH_LIMIT, QUEUE_LIMIT,
                            AMOUNT_LIMIT, UNSUPPORTED_PATTERN_SEMANTICS -> true;
                    default -> false;
                }) {
                    // A trial cannot prove a capture negative. A hard stop is
                    // still a hard stop, exactly as in Work.limited().
                    finishUnchecked(plan, plan.result());
                } else unknown();
            }

            // A producer absent from the selected support is not evidence of
            // a raw input. Keep physical startup and explicit reserve deficits,
            // but allow target credit only for a physically paid prefix or
            // reserve when the selected word manufactures the full request.
            private GraphPlan<K> checkedBill(GraphPlan<K> plan) {
                // Physical funding and forbidden-key checks are mandatory for
                // every debt. Source labels are optional and scoped to this
                // support, so never pass through the trial's labels on refusal.
                // A partial invoice cannot be handed off. Decline that
                // optional pass before exhausting the stock proof's owner.
                int debts = plan.missingExact().size();
                if (debts == 0 || budget.remainingCompilationWork() < debts) return null;
                long bytes = 128L * debts;
                boolean explain = budget.tryReserve(bytes);
                var sources = new LinkedHashMap<K, GraphPlan.MissingSource>();
                boolean accepted = false;
                try {
                    for (var item : plan.missingExact().entrySet()) {
                        budget.compilationCheck();
                        K key = item.getKey();
                        if (external.contains(key) || key.equals(target) && !plan.targetAdvanceVerified()) return null;
                        var need = plan.initialExact().getOrDefault(key, BigInteger.ZERO);
                        if (!need.subtract(PlanningInventory.exactAmount(stock, key)).equals(item.getValue())) return null;
                        if (explain) {
                            var source = plan.missingBoundary(key).source();
                            if (producers.containsKey(key) && source == GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE)
                                source = GraphPlan.MissingSource.EXCLUDED_SOURCES;
                            sources.put(key, source);
                        }
                    }
                    accepted = true;
                } finally {
                    if (explain) {
                        if (accepted) memory += bytes;
                        else budget.release(bytes);
                    }
                }
                return plan.withMissingSources(GraphPlan.MissingSource.UNASSESSED, sources);
            }

            private GraphPlan<K> checkedPreview(GraphPlan<K> plan) {
                var checked = checkedBill(plan);
                if (plan.alternatives().isEmpty()) return checked;
                var alternatives = new ArrayList<GraphPlan<K>>();
                try {
                    for (var option : plan.alternatives()) {
                        if (budget.remainingCompilationWork() == 0) break;
                        budget.compilationCheck();
                        var local = option.withAlternatives(List.of());
                        if (!local.feasible()) local = checkedBill(local);
                        if (local == null) continue;
                        // The preferred loan may fail this support's contract
                        // without invalidating an independently funded option.
                        if (checked == null) {
                            if (local.feasible()) return local;
                            checked = local;
                        } else alternatives.add(local);
                    }
                } catch (RuntimeException failure) {
                    PlanRetention.checkSignal(failure);
                    // The primary has passed physical replay, original-stock
                    // reconciliation and the support loan checks. Only completed
                    // options may follow it through the normal startup guard.
                    if (checked != null) refillCandidate = checked.withAlternatives(alternatives);
                    throw failure;
                }
                return checked == null ? null : checked.withAlternatives(alternatives);
            }

            // This checkpoint comes after physical verification and the
            // optional full-capture startup guard, before metadata assembly.
            void ready(GraphPlan<K> plan, GraphPlan.Result reason) {
                outcomes.selectArchive(plan, false);
                // The terminal integer bound may still include zero. A flow
                // projection can also omit configuration or reusable inputs.
                // In either case keep the validated bill through work limits,
                // and give the ordinary stock-only path its remaining chance.
                if (!inventoryProof && !limitedHandoff && savedPreview == null && stage == Stage.VERIFY && !plan.feasible() &&
                        (terminal != null ? terminal.stockUnresolved() : stockUnresolved) &&
                        !(captureComplete && counts != null && counts.coveredStock())) {
                    savedPreview = plan;
                    savedBindings = trial;
                    trial = null;
                    selected = List.of();
                    loans = Map.of();
                    refillCandidate = null;
                    phase = 13;
                    budget.note("candidate_refill", "retained verified preview; checking original stock");
                    if (terminal != null) startFlow();
                    else {
                        counts.close();
                        counts = null;
                        startForward();
                    }
                    return;
                }
                verified = plan;
                verdict = reason;
                recording = active.values().iterator();
                scopes = new ArrayList<>(active.size());
                stage = Stage.DELIVER;
                phase = 13;
                budget.note("candidate_symbolic", "verified; mode=" + graphMode + "; result=" + reason +
                        "; missing_keys=" + plan.missingExact().size());
            }

            private CapturedBindingTrial<K> publishedBindings() {
                return savedPreview != null && verified == savedPreview ? savedBindings : trial;
            }

            private void recordOne(DomainState state) {
                var bindings = publishedBindings();
                var resolved = bindings == null ? List.copyOf(state.additional) : bindings.selected(state.index);
                retained += resolved.size();
                var domain = state.domain;
                scopes.add(new DomainCoverage(entries.get(state.index).id(), domain.coveredPrefix(),
                        domain.size(), resolved, domain.captureComplete()));
            }

            void deliver() {
                // Only the limit handoff can reach here with unfinished rows.
                // Capacity was reserved before solving, with no new search.
                while (recording.hasNext()) recordOne(recording.next());
                coverage = new Coverage(++revision, scopes, false);
                scopes = null;
                certify(verified, verdict);
            }

            void report() {
                // Includes the final exact per-key bill as well as the binding
                // reservation measured before entering physical verification.
                var bindings = publishedBindings();
                long current = bindings == null ? 0 : bindings.bytes();
                peakBytes = Math.max(peakBytes, current);
                budget.note("candidate_symbolic", "mode=" + graphMode + "; edges=" + candidateEdges +
                        "; prefix=0; resolved=" + resolutions + "; retained=" + retained + "; trials=" + trials +
                        "; discarded=" + discarded + "; retries=" + retries + "; repeat_fingerprints=" + repeatedFingerprints +
                        "; active_bytes=" + current + "; peak_bindings=" + peakBindings +
                        "; peak_binding_bytes=" + peakBytes + "; capture_complete=" + captureComplete +
                        "; negative_proof=" + certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE));
            }

            @Override public void close() {
                if (terminal != null) terminal.close();
                if (witness != null) witness.close();
                if (demand != null) demand.close();
                releaseSuspended();
                if (balance != null) balance.close();
                if (startup != null) startup.close();
                if (counts != null) counts.close();
                if (trial != null) trial.close();
                if (savedBindings != null) savedBindings.close();
                if (stockCheck != null) stockCheck.close();
            }
        }

        private void freeze() {
            budget.compilationCheck();
            if (indexing == null) {
                if (flattenSources == null) flattenSources = sourceOrder.iterator();
                if (flattenSources.hasNext()) {
                    var recipe = active.get(flattenSources.next()).fixed;
                    if (recipe != null) concrete.add(recipe);
                } else {
                    indexing = new CatalogIndex<>(concrete);
                    concrete = new ArrayList<>();
                }
            } else if (indexing.step(budget)) {
                // A new immutable compiler owns this exact coverage. Never import
                // restricted negative clauses, closures or sessions into the next one.
                solving = new GraphPlanningWork<>(indexing.result(), target, amount, stock, external, requiredSeeds,
                        preserve, forceCraft, budget, graphMode).catalysts(catalystPolicy)
                        .missingPreview(symbolic != null ? symbolic.previews && symbolic.savedPreview == null :
                                canPreview());
                attachSolver();
                indexing = null;
                phase = 3;
            }
        }

        // A complete canonical model may issue a funded bill without opting in
        // to previews of a restricted domain. The same rule applies on a stop.
        private boolean canPreview() {
            return !allocationView && (coverage.complete() || conditionalPreviews);
        }

        private void attachSolver() {
            // Symbolic loans, bindings and full-network startup obligations
            // must be settled locally before the parent can observe anything.
            if (symbolic != null) return;
            boolean full = coverage.complete() && !allocationView;
            if (!full && graphMode == GraphMode.FULL && preserve) return;
            solving.forward(outcomes, full && graphMode == GraphMode.FULL ? PlanChannel.Scope.EXACT :
                    canPreview() ? PlanChannel.Scope.SUBSET : PlanChannel.Scope.DELIVERY_ONLY);
        }

        private void deliverFeasible(GraphPlan<K> plan) {
            // The graph owner already classified its own interruption.
            // Only a reduction in domain coverage weakens its receipt here.
            finish(plan, coverage.complete() && !allocationView ?
                    plan.result() : GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL);
        }

        private void acceptSolve(GraphPlan<K> plan) {
            recordInventoryProof();
            var terminalStop = solving.domainStop();
            solving.close();
            solving = null;
            if (symbolic != null) {
                symbolic.publish(plan);
            } else if (plan.feasible()) {
                deliverFeasible(plan);
            } else {
                var reason = plan.result();
                if (!coverage.complete() && negative(reason)) reason = conditionalPreviews && !plan.missingExact().isEmpty() ?
                        GraphPlan.Result.INCOMPLETE_MODEL : GraphPlan.Result.UNKNOWN;
                if (graphMode == GraphMode.FULL && conditionalPreviews && reason == GraphPlan.Result.INCOMPLETE_MODEL &&
                        stateFamilies && !plan.missingExact().isEmpty() && budget.remainingWork() >= 4096) {
                    beginRecovery(plan);
                } else finish(plan, reason);
            }
            // A restricted domain can own the terminal stop without owning a
            // proof. Ignore optional trials which only scheduled another step.
            if (result != null) requestStop = terminalStop;
        }

        private GraphRecipe<K> fixedSource(int index) {
            var state = active.get(index);
            return state == null ? null : state.fixed;
        }

        private boolean negative(GraphPlan.Result reason) {
            return reason == GraphPlan.Result.INFEASIBLE || reason == GraphPlan.Result.MISSING_INPUT || reason == GraphPlan.Result.MISSING_SEED;
        }

        private void finish(GraphPlan<K> plan, GraphPlan.Result reason) {
            boolean conditional = conditionalPreviews && reason == GraphPlan.Result.INCOMPLETE_MODEL && !plan.missingExact().isEmpty();
            if (graphMode == GraphMode.FULL && preserve && (plan.feasible() || conditional || coverage.complete() && !plan.missingExact().isEmpty()) &&
                    (allocationView || !coverage.complete())) {
                if (limitedHandoff) {
                    finishUnchecked(new GraphPlan<>(target, amount, preserve, new PlanStep.Sequence(List.of()), Map.of(), Map.of(),
                            Map.of(), Map.of(), GraphPlan.Result.UNKNOWN, budget.nodes(), System.nanoTime() - started), GraphPlan.Result.UNKNOWN);
                } else {
                    startupPlan = plan; startupReason = reason; startupAlternative = -1; startupAlternatives.clear(); startupPrimaryVerified = false;
                    startupVerification = new CapturedStartupVerification<>(entries, producers, plan, stock, external, budget, stateFamilies, this::fixedSource);
                }
                return;
            }
            completeVerified(plan, reason);
        }

        private void completeVerified(GraphPlan<K> plan, GraphPlan.Result reason) {
            if (limitedHandoff && reachable != null && plan == reachable.result()) {
                // Normal coverage enumeration may have stopped anywhere, including
                // before an upstream producer beyond the prefix was activated.
                coverage = reachable.witnessCoverage(++revision, index -> {
                    var state = active.get(index);
                    return state == null ? BigInteger.ZERO : state.domain.coveredPrefix();
                });
                finishUnchecked(plan, reason);
            } else if (symbolic == null || !plan.feasible() && plan.missingExact().isEmpty()) certify(plan, reason);
            else {
                symbolic.ready(plan, reason);
                if (limitedHandoff) symbolic.deliver();
            }
        }

        private void verifyStartup() {
            if (!startupVerification.step()) return;
            boolean accepted = startupVerification.accepted(); String why = startupVerification.reason();
            if (startupAlternative < 0)
                accountedStartup = startupVerification.seedsAccounted() ? startupPlan : null;
            startupVerification.close(); startupVerification = null;
            if (!accepted && startupAlternative < 0) {
                budget.note("candidate_startup", "proposal_declined; reason=" + why + "; negative_proof=false");
                boolean rejectedRetry = phase == 11 && refillCandidate != null && startupPlan != refillCandidate;
                startupPlan = null; startupAlternatives.clear();
                if (rejectedRetry) finish(refillCandidate, GraphPlan.Result.INCOMPLETE_MODEL);
                else if (symbolic != null) { phase = 13; symbolic.reject("startup"); }
                else if (phase == 8 && fixedTools != null) {
                    resumeStateSources();
                } else if (phase == 8) {
                    if (!beginStateRecovery()) {
                        if (!fullStateTried) beginStatePlanning(entries);
                        else phase = 1;
                    }
                } else {
                    finishUnchecked(new GraphPlan<>(target, amount, preserve, new PlanStep.Sequence(List.of()), Map.of(), Map.of(),
                            Map.of(), Map.of(), GraphPlan.Result.UNKNOWN, budget.nodes(), System.nanoTime() - started), GraphPlan.Result.UNKNOWN);
                }
                return;
            }
            if (accepted && startupAlternative >= 0) {
                startupAlternatives.add(startupPlan.alternatives().get(startupAlternative).withAlternatives(List.of()));
                outcomes.selectArchive(startupPlan.withAlternatives(startupAlternatives), false);
            }
            if (accepted && startupAlternative < 0) {
                startupPrimaryVerified = true;
                outcomes.witness(startupPlan, false);
            }
            if (++startupAlternative < startupPlan.alternatives().size()) {
                startupVerification = new CapturedStartupVerification<>(entries, producers,
                        startupPlan.alternatives().get(startupAlternative), stock, external, budget, stateFamilies, this::fixedSource);
            } else {
                var checked = startupPlan.withAlternatives(startupAlternatives);
                startupPlan = null; startupAlternatives.clear();
                completeVerified(checked, startupReason);
            }
        }

        private boolean certified(CapturedProof.Claim claim) {
            var snapshot = publication;
            return snapshot != null && snapshot.facts().has(claim);
        }

        private GraphPlan<K> empty(GraphPlan.Result reason) {
            return new GraphPlan<>(target, amount, preserve, new PlanStep.Sequence(List.of()), Map.of(), Map.of(),
                    Map.of(), Map.of(), reason, budget.nodes(), System.nanoTime() - started);
        }

        private CapturedBounds.Order<K> order() {
            return new CapturedBounds.Order<>(target, amount, stock, external, requiredSeeds, forceCraft);
        }

        private GraphPlan<K> restrict(GraphPlan<K> plan, GraphPlan.Result reason) {
            var restricted = plan.reported(reason, budget.nodes(), System.nanoTime() - started);
            if (!plan.alternatives().isEmpty()) restricted = restricted.withAlternatives(
                    plan.alternatives().stream().map(GraphPlan::restrictedChoice).toList());
            return restricted;
        }

        private void certify(GraphPlan<K> plan, GraphPlan.Result reason) {
            // Never promote an incumbent from a restricted projection. Only
            // a checked bound on the entire order can be joined with a bill.
            if (certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE)) {
                var receipt = restrict(plan, reason);
                var bill = CapturedProof.refillBill(receipt.missingExact(), target);
                publishBound(receipt, publication.facts().funded(bill));
                if (limitedHandoff || bill.isEmpty() || budget.remainingWork() == 0) {
                    settlePublication();
                } else {
                    certification = symbolic.stockCheck;
                    symbolic.stockCheck = null;
                    certification.attach(publication.result().plan(), publication.facts());
                    certification.startup(accountedStartup);
                }
                return;
            }
            if (limitedHandoff || graphMode != GraphMode.FULL || !captureComplete || stateFamilies ||
                    budget.remainingWork() == 0 ||
                    plan.feasible() && (!preserve || plan.seeds().isEmpty()) ||
                    !PlanRetention.usable(plan) && reason != GraphPlan.Result.UNKNOWN && reason != GraphPlan.Result.INFEASIBLE) {
                finishUnchecked(plan, reason);
                return;
            }
            boolean full = coverage.complete() && !allocationView;
            plan = full ? plan.reportedInDomain(reason, budget.nodes(), System.nanoTime() - started) : restrict(plan, reason);
            publication = new Publication<>(new Result<>(plan, coverage), CapturedBounds.Facts.empty());
            outcomes.publish(publication.result(), publication.facts());
            if (full && (inventoryProof || reason == GraphPlan.Result.INFEASIBLE)) {
                inventoryProof = true;
                outcomes.proveOriginal();
            }
            certification = new CapturedCertification<>(entries, order(), plan, budget);
            certification.startup(accountedStartup);
        }

        private void publishPaid() {
            var paid = certification.paid();
            if (paid != publication.facts()) publishBound(publication.result().plan(), paid);
        }

        private void publishBound(GraphPlan<K> plan, CapturedBounds.Facts<K> facts) {
            var reason = plan.result();
            if (facts.has(CapturedProof.Claim.ORIGINAL_INFEASIBLE)) {
                if (plan.feasible()) throw new PlanChannel.Conflict();
                reason = plan.missingExact().isEmpty() ? GraphPlan.Result.INFEASIBLE : GraphPlan.Result.MISSING_INPUT;
            }
            boolean types = facts.has(CapturedProof.Claim.REFILL_TYPES);
            boolean quantities = facts.has(CapturedProof.Claim.REFILL_PARETO);
            if (types || quantities) plan = plan.withRefillOptimality(new GraphPlan.RefillOptimality(types, quantities));
            types = facts.has(CapturedProof.Claim.SEED_TYPES);
            quantities = facts.has(CapturedProof.Claim.SEED_PARETO);
            if (types || quantities) {
                var prior = plan.seedOptimality();
                long lower = requiredSeeds.size();
                if (prior != null) {
                    lower = Math.max(lower, prior.lowerTypeBound());
                    types |= prior.cardinalityProven();
                    quantities |= prior.quantitiesParetoProven();
                }
                plan = plan.withSeedOptimality(new GraphPlan.SeedOptimality(types ? plan.seeds().size() : (int) lower,
                        plan.seeds().size(), types, quantities, !plan.feasible(), prior != null && prior.baseMaterialTradeoff()));
            }
            plan = plan.reportedInDomain(reason, budget.nodes(), System.nanoTime() - started);
            publication = new Publication<>(new Result<>(plan, coverage), facts);
            if (facts.has(CapturedProof.Claim.ORIGINAL_INFEASIBLE)) inventoryProof = true;
            outcomes.publish(publication.result(), facts);
            if (facts.has(CapturedProof.Claim.ORIGINAL_INFEASIBLE))
                budget.failureDetail("PROVEN_INFEASIBLE: finite captured stock; claims=" + facts.claims());
        }

        private void settlePublication() {
            var plan = publication.result().plan();
            finishUnchecked(plan, plan.result());
        }

        private void finishUnchecked(GraphPlan<K> plan, GraphPlan.Result reason) {
            if (graphMode == GraphMode.ACYCLIC && (plan.feasible() || negative(reason))) reason = plan.feasible() ?
                    GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.INCOMPLETE_MODEL;
            boolean proven = certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE);
            if (proven) {
                if (plan.feasible()) throw new PlanChannel.Conflict();
                reason = plan.missingExact().isEmpty() ? GraphPlan.Result.INFEASIBLE : GraphPlan.Result.MISSING_INPUT;
                budget.failureDetail("PROVEN_INFEASIBLE: finite captured stock; claims=" + publication.facts().claims());
            }
            if (!proven && (graphMode == GraphMode.ACYCLIC || !coverage.complete() || allocationView) && budget.failureDetail().startsWith("PROVEN_INFEASIBLE:"))
                budget.failureDetail("RESTRICTED_PROOF_NOT_TRANSFERRED: result=" + reason);
            // A funded refill witness is useful even when omitted candidates
            // prevent an infeasibility proof. Keep that scope explicit and never
            // transfer seed optimality or negative conclusions from the view.
            boolean conditional = conditionalPreviews && reason == GraphPlan.Result.INCOMPLETE_MODEL && !plan.missingExact().isEmpty();
            boolean preview = proven || coverage.complete() || plan.feasible() || conditional;
            boolean full = graphMode == GraphMode.FULL && (coverage.complete() && !allocationView ||
                    publication != null && !publication.facts().claims().isEmpty());
            long elapsed = System.nanoTime() - started;
            GraphPlan<K> answer;
            if (full) answer = plan.reportedInDomain(reason, budget.nodes(), elapsed);
            else if (preview) answer = plan.reported(reason, budget.nodes(), elapsed);
            else answer = new GraphPlan<>(target, amount, preserve, new PlanStep.Sequence(List.of()), Map.of(), Map.of(),
                    Map.of(), Map.of(), reason, budget.nodes(), elapsed);
            if (!full && preview && !plan.alternatives().isEmpty()) {
                // Each verified word came from this same immutable projection.
                // No option inherits a broader proof or a recursive archive.
                answer = answer.withAlternatives(plan.alternatives().stream()
                        .filter(p -> p.feasible() || !p.missingExact().isEmpty())
                        .map(GraphPlan::restrictedChoice).toList());
            }
            if (conditional) {
                budget.failureDetail("CONDITIONAL_REFILL: verified when supplied; omitted alternatives may need less or no refill");
                budget.note("candidate_refill", "verified; missing_keys=" + answer.missingExact().size() + "; infeasibility_proven=false");
            }
            if (full && (inventoryProof || reason == GraphPlan.Result.INFEASIBLE)) outcomes.proveOriginal();
            result = new Result<>(outcomes.settle(answer), coverage);
            if (symbolic != null) PlanRetention.optional(budget, "symbolic_report", symbolic::report);
            budget.phase(PlanningBudget.Phase.COMPLETE);
            // Only learn from an accepted state plan. The original-network
            // startup guard and the delivery slot precede optional cache work.
            if (phase == 8 && answer.feasible()) rememberState(answer);
        }

        @Override
        public CompletableFuture<?> waitingFor() {
            return refillRecovery != null ? refillRecovery.waitingFor() :
                    statePlanning != null ? statePlanning.waitingFor() : solving == null ? null : solving.waitingFor();
        }

        @Override
        public Result<K> result() {
            if (result == null) throw new IllegalStateException("Captured planning is incomplete");
            return result;
        }

        @Override
        public Result<K> limited(PlanningBudget.Exhausted limit) {
            return interrupted(limit, null);
        }

        private Result<K> interrupted(PlanningBudget.Exhausted limit, RuntimeException fault) {
            if (result != null) return result;
            if (closed) throw new IllegalStateException("Closed captured planning work");
            budget.checkCancellation();
            limitedHandoff = true;
            if (certification != null) {
                publishPaid();
                if (!PlanRetention.usable(publication.result().plan()) && !inventoryProof) {
                    if (fault != null) throw fault;
                    var empty = publication.result().plan();
                    finishUnchecked(empty, GraphPlan.Result.valueOf(limit.limit().name()));
                } else settlePublication();
                return result;
            }
            if (symbolic != null && symbolic.verified != null) {
                symbolic.deliver();
                return result;
            }
            if (startupPlan != null && startupPrimaryVerified) {
                completeVerified(startupPlan.withAlternatives(startupAlternatives), startupReason);
                return result;
            }
            // A stock-funded forward proof outranks a previous bill. With
            // preservation enabled it still needs the original startup guard.
            if (!preserve && reachable != null && reachable.result() != null) {
                allocationView = true;
                finish(reachable.result(), GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL);
                return result;
            }
            var saved = symbolic == null ? null : symbolic.savedPreview;
            if (refillCandidate != null && saved == null) {
                // accept() publishes only after fully recomputing the
                // original-stock deficits. Source annotations are optional.
                finishRecovery(refillRecovery == null ? null : refillRecovery.finishTransfer());
                return result;
            }
            // A completed support is preferred to a paid projection bill
            // only after the full request contract has been checked. A pending
            // original-network startup guard cannot run on an exhausted budget.
            GraphPlan<K> retained = null;
            if (solving != null && (saved == null || !preserve)) {
                try { retained = fault == null ? solving.limited(limit) : solving.afterFailure(fault); }
                catch (RuntimeException failed) {
                    if (saved == null) throw failed;
                    PlanRetention.secondaryFailure(budget, "capture_refinement", failed);
                }
            }
            recordInventoryProof();
            budget.checkCancellation();
            if (symbolic == null && !PlanRetention.usable(retained) && latest().plan() != null)
                retained = latest().plan();
            if (retained != null && retained.feasible()) deliverFeasible(retained);
            else if (saved != null) completeVerified(saved, GraphPlan.Result.INCOMPLETE_MODEL);
            else if (canPreview() && PlanRetention.preview(retained))
                finish(retained, coverage.complete() ? retained.result() : GraphPlan.Result.INCOMPLETE_MODEL);
            // Only the canonical model with complete relevant capture coverage
            // can close the order. A completed root proof must survive the same
            // budget handoff as a verified witness; restricted support/prefix
            // failures and ordinary missing previews carry no such authority.
            else if (certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE)) settlePublication();
            else if (retained != null && retained.result() == GraphPlan.Result.INFEASIBLE &&
                    coverage.complete() && !allocationView) finish(retained, GraphPlan.Result.INFEASIBLE);
            else {
                if (fault != null) throw fault;
                var reason = GraphPlan.Result.valueOf(limit.limit().name());
                var empty = new GraphPlan<K>(target, amount, preserve, new PlanStep.Sequence(List.of()), Map.of(), Map.of(),
                        Map.of(), Map.of(), reason, budget.nodes(), System.nanoTime() - started);
                finish(empty, reason);
            }
            return result;
        }

        private void reserve(long bytes) {
            budget.reserve(bytes);
            memory += bytes;
        }

        private DomainState activate(int index) {
            reserve(224);
            // Discovery order still controls allocation and coverage. The small
            // ordered set only skips inactive sources while freezing canonical
            // variants, preserving their exact original catalog priority.
            budget.compilationCharge(32 - Integer.numberOfLeadingZeros(active.size() + 1));
            var state = new DomainState(index);
            active.put(index, state); sourceOrder.add(index);
            coProducts |= entries.get(index).recipe().outputs().size() > 1;
            return state;
        }

        @Override
        public void close() {
            outcomes.retire();
            if (closed) return;
            closed = true;
            reuseCandidate = null;
            if (replay != null) replay.close();
            replay = null;
            if (certification != null) certification.close();
            certification = null;
            if (solving != null) solving.close();
            solving = null;
            indexing = null;
            if (allocation != null) allocation.close();
            allocation = null;
            if (symbolic != null) symbolic.close();
            symbolic = null;
            if (reachable != null) reachable.close();
            reachable = null;
            if (statePlanning != null) statePlanning.close();
            statePlanning = null;
            if (fixedTools != null) fixedTools.close();
            fixedTools = null; savedStockKeys = null;
            if (refillRecovery != null) refillRecovery.close();
            refillRecovery = null; refillCandidate = null;
            if (startupVerification != null) startupVerification.close();
            startupVerification = null; startupPlan = null; accountedStartup = null; startupAlternatives.clear();
            if (stateSupport != null) stateSupport.close();
            stateSupport = null;
            closeStateStock(); stateSources = null;
            allocating = null;
            allocated = List.of();
            expanding = null;
            for (var state : active.values()) state.domain.close();
            active.clear();
            sourceOrder.clear(); flattenSources = null;
            pendingDomains.clear();
            pendingKeys.clear();
            discovered.clear();
            if (!sharedProducers) producers.clear();
            producers = Map.of();
            providers = List.of();
            concrete.clear();
            budget.release(memory);
            memory = 0;
        }

        private boolean hasTransition;

        private final class DomainState {
            final int index;
            final CapturedRecipeDomain<K> domain;
            GraphRecipe<K> fixed;
            final Set<BigInteger> additional = new java.util.LinkedHashSet<>();
            final CapturedRecipe<K> source;
            private int slot, option;
            boolean supported;
            boolean singleton() { return domain.size().equals(BigInteger.ONE); }

            DomainState(int index) {
                this.index = index;
                source = entries.get(index).recipe();
                domain = source.domain(budget);
            }

            private boolean possibleFeed;

            // Fixed sources keep their direct binding. A multi-choice source
            // only exposes edges, including upstreams hidden by the first key.
            boolean discoverEdges() {
                if (singleton()) {
                    // State projections already own an independent reusable
                    // producer index. Do not pin a second concrete projection.
                    boolean cache = sharedProducers && !stateFamilies;
                    GraphRecipe<K> recipe = cache ? cachedBinding(index) : null;
                    if (recipe == null) {
                        var entry = entries.get(index);
                        recipe = domain.bind(BigInteger.ZERO, entry.id() + "#0", entry.binding());
                        if (cache) cacheBinding(index, recipe, 144L + 2L * entry.id().length() +
                                domain.resolvedBytes(recipe.slots().size()), budget);
                    }
                    domain.useSingleton();
                    fixed = recipe;
                    for (var input : recipe.slots()) discover(input.key());
                    return true;
                }
                if (slot == source.inputs().size()) return true;
                var row = source.inputs().get(slot).candidates();
                if (option == row.size()) {
                    feedChoices |= possibleFeed;
                    slot++;
                    option = 0;
                    return false;
                }
                if (option == 0) possibleFeed = !feedChoices && !coProducts && row.size() > 1;
                var choice = row.get(option++);
                var key = choice.stack().what();
                if (!hasTransition && row.size() > 1 && !choice.configuration() && choice.remaining() != null &&
                        !choice.remaining().equals(key) && stock.getOrDefault(key, 0L) > 0) hasTransition = true;
                candidateEdges++;
                var sources = producers.get(key);
                if (sources != null) discover(key);
                // Cheap admission hint while visiting each edge. Projection
                // itself checks every producer and every overlapping demand.
                if (possibleFeed && (sources == null || sources.isEmpty() || external.contains(key) ||
                        !CapturedFeedProjection.unary(entries.get(sources.get(0)).recipe()) ||
                        PlanningInventory.exactAmount(stock, key).signum() != 0)) possibleFeed = false;
                return false;
            }
        }
    }
}
