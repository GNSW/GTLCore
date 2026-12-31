// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.AbstractSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

    // Distinct from discovery order, which controls coverage and allocation.
    // Iteration is always in original provider order, even after a cache hit.
    private static Set<Integer> ordered(BitSet selected, int size) {
        return new AbstractSet<>() {
            @Override public int size() { return size; }
            @Override public Iterator<Integer> iterator() { return selected.stream().iterator(); }
            @Override public boolean contains(Object key) {
                return key instanceof Integer id && id >= 0 && selected.get(id);
            }
        };
    }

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
        stateSupports = families ? new CapturedSupportCache<>() : null;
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
            if (!recipe.hasRemaining()) continue;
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

    /** A rejection belongs to one physical word. Keep walking its siblings,
     * including after the original primary fails. Only the immutable checked
     * prefix may escape to a reader or survive an interruption. */
    static final class CheckedChoices<K> {
        private final GraphPlan<K> source;
        private final PlanChannel<K> channel;
        private int index;
        private GraphPlan<K> current, checked;
        private GraphPlan<K> prior;
        private PlanningBudget budget;
        private ReceiptOptions<K> alternatives = ReceiptOptions.empty();

        CheckedChoices(GraphPlan<K> source, PlanChannel<K> channel) {
            this.source = current = source;
            this.channel = channel;
        }

        CheckedChoices<K> retain(GraphPlan<K> prior, PlanningBudget budget) {
            this.prior = prior;
            this.budget = budget;
            return this;
        }

        private void publish(boolean primary) {
            if (channel == null) return;
            if (prior != null && !checked.feasible())
                channel.selectArchive(RefillPublication.interrupted(prior, checked, budget), false);
            else if (primary) channel.witness(checked, false);
            else channel.selectArchive(checked, false);
        }

        GraphPlan<K> current() { return current; }
        GraphPlan<K> result() { return checked; }

        boolean advance(GraphPlan<K> verified) {
            if (PlanRetention.usable(verified)) {
                var word = verified.alternatives().isEmpty() ? verified : verified.withAlternatives(List.of());
                if (checked == null || word.feasible() && !checked.feasible()) {
                    checked = source.alternativesLimited() ? word.withLimitedAlternatives() : word;
                    alternatives = ReceiptOptions.empty();
                    publish(true);
                } else if (word.feasible() == checked.feasible()) {
                    alternatives = alternatives.append(word);
                    checked = source.alternativesCompared() ? checked.comparedAlternatives(alternatives) :
                            checked.withAlternatives(alternatives);
                    publish(false);
                }
            }
            if (index >= source.alternatives().size()) return true;
            current = source.alternatives().get(index++);
            return false;
        }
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
        private Set<Integer> sourceOrder;
        private final Deque<K> pendingKeys = new ArrayDeque<>();
        private final Set<K> discovered = new HashSet<>();
        private int inventoryKeys;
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
        private RefillPublication<K> recoveryChoices;
        private GraphPlan<K> refillCandidate;
        private CapturedStartupVerification<K> startupVerification;
        private CheckedChoices<K> startupChoices;
        private GraphPlan<K> accountedStartup;
        private GraphPlan.Result startupReason;
        private boolean limitedHandoff;
        private CapturedStateSupport<K> stateSupport;
        private CapturedStockProjection<K> stateStock;
        private List<Entry<K>> stateSources;
        private List<Integer> stateSourceIndices;
        private boolean fullStateTried, stateRecoveryTried, stateHintsTried, stateHintTrial;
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
        private boolean expandAllocations;
        private GraphPlan<K> reuseCandidate;
        private boolean allowRebind;
        private CapturedPlanReuse<K> replay;
        private PlanReuseVerification.Race replayRace;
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
            this.external = PlanningInventory.externalSnapshot(external, target);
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

        /** Explore additional integer splits among compatible concrete
         * sources. Subject and coverage remain those of this capture. */
        public Work exploreRefillAllocations() {
            requireConfigurable();
            expandAllocations = true;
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
                boolean retained = inventoryProof || certification != null && PlanRetention.usable(publication.result().plan()) ||
                        symbolic != null && (symbolic.savedPreview != null || symbolic.verified != null || symbolic.supportReceipt != null) ||
                        startupChoices != null && startupChoices.result() != null || refillCandidate != null ||
                        !preserve && reachable != null && reachable.result() != null;
                if (!retained || PlanRetention.inFlight(waitingFor())) throw limit;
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

        /** A nested model can translate an exhausted domain into a terminal
         * result. Its parent must not start another search on that account.
         * The witness path below still harvests already-paid physical words. */
        boolean stepAuxiliary() {
            boolean settled = step();
            if (budget.workRejected() && !PlanRetention.inFlight(waitingFor())) {
                budget.checkCancellation();
                throw new PlanningBudget.Exhausted(PlanningBudget.Limit.SEARCH_LIMIT);
            }
            return settled;
        }

        /** The finite state view only exports one physically verified
         * word. No bindings report, negative conclusion or optimality
         * proof from this subcatalog is needed by its owner. */
        private boolean forwardSampled;

        boolean stepForWitness() {
            // The finite state owner already ran the stock-forward pass
            // over these exact transitions. Try the other frontiers first.
            forwardSampled = true;
            try {
                if (stepAuxiliary()) return true;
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
            var terminal = symbolic == null ? null : symbolic.terminal;
            if (terminal == null || !terminal.parked()) return advanceStage(slice);
            try (var parked = budget.retained(terminal)) {
                return advanceStage(slice);
            }
        }

        private boolean advanceStage(PlanningScheduler.Slice slice) {
            if (result != null) return true;
            budget.checkpoint();
            if (certification != null) {
                budget.phase(PlanningBudget.Phase.VERIFY);
                boolean done = certification.step();
                publishPaid(certification);
                if (!done) return false;
                if (symbolic != null && symbolic.priceResume != null) {
                    certification.close();
                    certification = null;
                    symbolic.resumePriced(publication.result().plan());
                    return false;
                }
                settlePublication();
                return true;
            }
            if (startupVerification != null) {
                if (!verifyStartup()) return false;
                var checked = startupChoices.result();
                var attempted = startupChoices.source;
                startupChoices = null;
                if (checked != null) {
                    // A recovered word competes with the old bills only after
                    // each has passed the full catalogue's startup guard.
                    if (phase == 11 && attempted != refillCandidate && !checked.feasible() &&
                            !checked.alternatives().isEmpty()) joinRecovery(checked, checked);
                    else completeVerified(checked, startupReason);
                } else if (phase == 11 && attempted.feasible() && refillCandidate != null) {
                    // A failed finite-state substitution says nothing about
                    // the original bill. It still owes its own startup check.
                    finish(refillCandidate, GraphPlan.Result.INCOMPLETE_MODEL);
                } else if (symbolic != null) {
                    phase = 13;
                    symbolic.reject("startup");
                } else if (phase == 8) nextStateTrial();
                else finishUnchecked(empty(GraphPlan.Result.UNKNOWN), GraphPlan.Result.UNKNOWN);
                return result != null;
            }
            if (replay != null && waitingFor() == null) {
                if (replayRace == null && !replay.expanded()) return replayOne();
                var current = latest().plan();
                if (inventoryProof || current != null && current.feasible()) dropReplay();
                else {
                    if (replayRace == null) replayRace = new PlanReuseVerification.Race(budget, this::dropReplay);
                    return replayRace.step(this::replayOne, () -> searchOne(slice));
                }
            }
            return searchOne(slice);
        }

        private void dropReplay() {
            if (replay != null) replay.close();
            replay = null;
            replayRace = null;
        }

        private boolean replayOne() {
            if (!replay.step()) return false;
            var checked = replay.result();
            if (checked != null) {
                coverage = new Coverage(++revision, replay.domains(), false);
                // Prior bounds concern the other physical word.
                publication = null;
            }
            dropReplay();
            // A rejected proposal has no bearing on discovery or proof scope.
            if (checked == null) return false;
            allocationView = true;
            finishUnchecked(checked, GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL);
            budget.exportProof(sink -> sink.markIncomplete());
            return true;
        }

        private boolean searchOne(PlanningScheduler.Slice slice) {
            if (phase != 3) budget.phase(PlanningBudget.Phase.BUILD);
            if (phase == 13) {
                if (symbolic.supportChecks != null) symbolic.checkSupport();
                else {
                    var proposed = symbolic.step(slice);
                    if (proposed != null) consider(proposed);
                }
                return result != null;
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
                        if (view == null) nextStateTrial();
                        else {
                            budget.note("candidate_fixed_tools", "stocked; negative_proofs=false");
                            statePlanning = new CapturedStatePlanning<>(view, target, amount, stock, external, requiredSeeds,
                                    preserve, forceCraft, budget, catalystPolicy);
                        }
                    }
                    return false;
                }
                if (statePlanning.step()) {
                    var plan = statePlanning.result(); statePlanning.close(); statePlanning = null;
                    if (plan != null) {
                        rememberStockKeys = stateStock == null;
                        closeStateStock();
                        allocationView = true;
                        finish(plan, GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL);
                    } else nextStateTrial();
                }
            } else if (phase == 9) {
                if (stateSupport.step()) {
                    stateSourceIndices = sharedProducers ? stateSupport.retainedIndices() : null;
                    boolean probe = stateHintTrial || stateSupport.unindexed();
                    var selected = stateSupport.result(); stateSupport.close(); stateSupport = null;
                    if (selected != null && sharedProducers) stateSupports.retain(target, requiredSeeds.keySet(), selected, budget);
                    if (selected == null && probe && beginStateRecovery()) return false;
                    beginStatePlanning(selected == null ? entries : selected);
                }
            } else if (phase == 10) {
                if (stateStock.step()) {
                    var projected = stateStock.result();
                    if (projected == null) retryFullStock();
                    else {
                        budget.note("candidate_state_stock", "projected=" + projected.size() + "; inventory=" + stock.size() +
                                "; negative_proofs=false");
                        startStatePlanning(projected);
                    }
                }
            } else if (phase == 11) {
                if (recoveryChoices != null) {
                    if (recoveryChoices.step()) completeRecovery();
                } else if (refillRecovery.step()) {
                    var recovered = refillRecovery.result(); refillRecovery.close(); refillRecovery = null;
                    finishRecovery(recovered);
                }
            } else {
                if (stepSolver(slice)) acceptSolve(solving.result());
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
            if (!preserve) publishRecovery(plan);
            refillRecovery = new CapturedRefillRecovery<>(CapturedCatalog.this, entries, plan, stock, external,
                    requiredSeeds, forceCraft, catalystPolicy, budget);
            if (!preserve) refillRecovery.publishTo(this::publishRecovery);
            phase = 11;
        }

        private void publishRecovery(GraphPlan<K> checked) {
            // Repricing a second binding is not a comparison with the first.
            // Match the owner's interrupted merge until dominance is known.
            var prior = symbolic == null ? null : symbolic.savedPreview;
            outcomes.selectArchive(prior != null && !checked.feasible()
                    ? RefillPublication.interrupted(prior, checked, budget) : checked, false);
        }

        private void finishRecovery(GraphPlan<K> recovered) {
            var plan = recovered == null ? refillCandidate : recovered;
            if (recovered != null && !recovered.feasible()) {
                if (!preserve || coverage.complete() && !allocationView) {
                    joinRecovery(refillCandidate, recovered);
                    return;
                }
                // Until startup is checked, even equivalent bill maps may
                // stand for different words. Do not discard either path.
                var pending = ReceiptOptions.<K>empty().append(RefillFrontier.flat(refillCandidate))
                        .concat(ReceiptOptions.copy(refillCandidate.alternatives()));
                plan = recovered.withAlternatives(pending);
                if (refillCandidate.alternativesLimited()) plan = plan.withLimitedAlternatives();
            }
            finish(plan, plan.feasible() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.INCOMPLETE_MODEL);
        }

        private void joinRecovery(GraphPlan<K> previous, GraphPlan<K> approved) {
            if (limitedHandoff) {
                completeVerified(RefillPublication.combine(approved, previous, budget), GraphPlan.Result.INCOMPLETE_MODEL);
                return;
            }
            recoveryChoices = RefillPublication.merge(previous, approved, approved, budget);
        }

        private void completeRecovery() {
            var plan = recoveryChoices.result();
            recoveryChoices.close();
            recoveryChoices = null;
            if (accountedStartup != null && !PlanRetention.sameWitness(plan, accountedStartup)) accountedStartup = null;
            completeVerified(plan, GraphPlan.Result.INCOMPLETE_MODEL);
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
                    var hint = stateSupports == null ? null : stateSupports.select(target, requiredSeeds.keySet(), budget);
                    if (hint != null) {
                        budget.note("candidate_state_support", "reused; selected=" + hint.sources().size() + "; catalog=" + entries.size() + "; negative_proofs=false");
                        beginStatePlanning(hint.sources(), hint.stockKeys()); return;
                    }
                    stateSupport = CapturedStateSupport.create(entries, producers, target, requiredSeeds.keySet(), budget,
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
                // The immutable capture already classified all alternatives,
                // including candidates beyond the concrete expansion window.
                if (output == recipe.outputs().size() && !recipe.hasRemaining()) nextIndexEntry();
            } else if (recipe.hasRemaining() && input < recipe.inputs().size()) {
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
            if (fullStateTried) return false;
            if (!stateHintsTried) {
                stateHintsTried = true;
                var hints = sharedProducers && stateSourceHints != null ? stateSourceHints.get(entries, budget) : null;
                stateSupport = CapturedStateSupport.recoverHints(entries, producers, target, requiredSeeds.keySet(), budget,
                        sharedProducers ? stateProducers : null, hints);
                if (stateSupport != null) {
                    stateHintTrial = true;
                    budget.note("candidate_state_source_hints", "start; sources=" + hints.size() + "; negative_proofs=false");
                    phase = 9; return true;
                }
            }
            if (stateRecoveryTried) return false;
            stateRecoveryTried = true;
            stateSupport = CapturedStateSupport.recover(entries, producers, target, requiredSeeds.keySet(), budget,
                    sharedProducers ? stateProducers : null);
            if (stateSupport == null) return false;
            budget.note("candidate_state_support_recovery", "start; negative_proofs=false");
            phase = 9; return true;
        }

        private void beginStatePlanning(List<Entry<K>> sources, List<K> stockKeys) {
            stateSources = sources;
            fullStateTried = sources == entries;
            if (fullStateTried) stateSourceIndices = null;
            if (fullStateTried && phase == 8)
                budget.note("candidate_state_support", "retry_full_state; negative_transfer=false");
            // Check live captured stock before replaying a previous order's key subset.
            // A new fixed point may have arrived since that order consumed a finite tool.
            if (fixedToolChoices && !fixedToolsTried && !stateHintTrial) {
                fixedToolsTried = true;
                fixedTools = new CapturedFixedTools<>(sources, stock, external, budget);
                savedStockKeys = stockKeys;
                phase = 8;
                return;
            }
            beginStateStock(stockKeys);
        }

        // Every private state miss, including a rejected physical startup,
        // returns to the same source frontier under the request budget.
        private void nextStateTrial() {
            if (fixedTools != null) {
                fixedTools.close();
                fixedTools = null;
                allocationView = false;
                beginStateStock(savedStockKeys);
                savedStockKeys = null;
            } else if (stateStock != null) retryFullStock();
            else if (!beginStateRecovery()) {
                if (!fullStateTried) beginStatePlanning(entries);
                else phase = 1;
            }
        }

        private void beginStateStock(List<K> stockKeys) {
            stateStock = CapturedStockProjection.create(stockKeys, stock, budget);
            if (stateStock != null) phase = 10;
            else startStatePlanning(stock);
        }

        private void startStatePlanning(Map<K, Long> view) {
            statePlanning = new CapturedStatePlanning<>(stateSources, target, amount, view, external, requiredSeeds,
                    preserve, forceCraft, budget, catalystPolicy);
            phase = 8;
        }

        private void retryFullStock() {
            if (statePlanning != null) statePlanning.close();
            statePlanning = null; closeStateStock();
            budget.note("candidate_state_stock", "retry_full_stock; negative_transfer=false");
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
                values = new ArrayList<>(1);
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
            // Keep every emitter in the physical graph. It does not
            // require a packed balance in the demand projection.
            if (!external.contains(key)) inventoryKeys++;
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
                // Only now is the density known. The activation reservation
                // includes an ordered-set node per source. When a bitmap fits
                // in one word per source it is both smaller and linear to walk.
                int words = (int) ((entries.size() + 63L) >>> 6);
                BitSet bits = words <= active.size() ? new BitSet(entries.size()) : null;
                if (bits == null) sourceOrder = new TreeSet<>();
                else budget.compilationCharge(words + (long) active.size());
                for (var state : active.values()) {
                    budget.compilationCheck();
                    if (bits != null) bits.set(state.index);
                    else {
                        budget.compilationCharge(32 - Integer.numberOfLeadingZeros(sourceOrder.size() + 1));
                        sourceOrder.add(state.index);
                    }
                    if (state.fixed != null) materialized++;
                    fullyExpanded &= !state.domain.hasNext();
                    scopes.add(new DomainCoverage(entries.get(state.index).id(), state.domain.coveredPrefix(),
                            state.domain.size(), List.copyOf(state.additional), state.domain.captureComplete()));
                }
                if (bits != null) sourceOrder = ordered(bits, active.size());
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
            private enum Stage { TERMINAL, EXCHANGE, STOCK, FLOW, STOCK_CHECK, RESTORE, CHECK_DOMAIN, VERIFY, STARTUP, RESUME_STOCK, RESUME_SUPPORT, DELIVER }
            private Stage stage;
            private GraphPlan<K> verified;
            private GraphPlan.Result verdict;
            private Iterator<DomainState> recording;
            private List<DomainCoverage> scopes;
            private int retained;
            private CapturedBindingTrial<K> trial;
            private CapturedTerminalMatching<K> terminal;
            private RefillFrontier<K> exchanges;
            private Map<String, GraphRecipe<K>> originals;
            private CapturedFlowAllocation<K> counts;
            private CapturedFlowWitness<K> witness;
            private CapturedStartupPath<K> startup;
            private CapturedDemandClosure<K> demand;
            private enum Source { DEMAND, BALANCE, COUNTS, FORWARD, SUPPORT, PRICE }
            private AnytimeQueue producersQueue;
            private AnytimeQueue.Ticket source, supportTicket;
            private boolean attained, pressure;
            private long demandBytes;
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
            private boolean stockRejected, stockUnresolved = true, forwardTried, supplying;
            private boolean coldFlow, advancing, relaxFirst, paidRejected;
            // A verified preview owns its exact bindings until a fully
            // checked, stock-funded plan can replace it.
            private GraphPlan<K> savedPreview;
            private boolean challenged;
            private CapturedCertification<K> stockCheck;
            private final List<CapturedBindingTrial<K>> savedBindings = new ArrayList<>();
            private CapturedBindingTrial<K> supportTrial;
            private CapturedRecipeDomain<K>.Endpoints endpoints;
            private RefillPublication<K> merged;
            private RefillPreviewSelection.Display<K> display;
            private int challenge = -1;
            private GraphPlan<K> repriced;
            private CapturedBounds.Floor<K> priceFloor;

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
                producersQueue = new AnytimeQueue(budget);
                if (!forwardSampled && hasTransition && canProbeStartup() && !forwardTried)
                    producersQueue.add(Source.FORWARD);
                if (previews && canProbeStartup() && captureComplete && forceCraft && !external.contains(target) &&
                        requiredSeeds.isEmpty() && inventoryKeys <= CapturedDemandClosure.MAX_LANES)
                    producersQueue.add(Source.DEMAND);
                if ((coProducts || feedChoices) && canProbeStartup() && forceCraft && captureComplete && requiredSeeds.isEmpty())
                    producersQueue.add(Source.BALANCE);
                producersQueue.add(Source.COUNTS);
                stage = Stage.STOCK;
            }

            private boolean from(Source kind) {
                return source != null && source.key() == kind;
            }

            private void releaseDemand() {
                if (demand != null) demand.close();
                demand = null;
                if (demandBytes != 0) {
                    budget.release(demandBytes);
                    demandBytes = 0;
                }
            }

            // A proposal keeps its source while the bindings and startup
            // contract are checked. Other cursors remain parked, with their
            // own work clocks. No unsuccessful source has proof authority.
            private void retireSource() {
                switch ((Source) source.key()) {
                    case DEMAND -> {
                        pressure |= demand != null && demand.pressured();
                        releaseDemand();
                    }
                    case BALANCE -> { balance.close(); balance = null; }
                    case FORWARD -> {
                        closeReachable();
                        if (supportTicket != null) supportTicket.ready(true);
                    }
                    case SUPPORT -> {
                        if (supportTrial != null) supportTrial.close();
                        supportTrial = null;
                    }
                    case COUNTS -> { if (counts != null) counts.close(); counts = null; }
                    case PRICE -> { pendingPrice.close(); pendingPrice = null; }
                }
                source.finish();
                source = null;
                stage = Stage.STOCK;
            }

            private GraphPlan<K> stockStep(PlanningScheduler.Slice slice) {
                source = producersQueue.select();
                if (source == null) {
                    producersQueue = null;
                    if (supplying) unknown();
                    else if (canSupply()) startSupply();
                    else openAlternatives(false);
                    return null;
                }
                var parked = !from(Source.DEMAND) && demand != null && demand.parkable() ? demand : null;
                var prior = parked == null ? null : budget.parked(parked);
                try (var turn = source.begin()) {
                    if (!supplying && savedPreview != null && certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE) &&
                            (from(Source.FORWARD) || from(Source.COUNTS))) {
                        retireSource();
                        return null;
                    }
                    switch ((Source) source.key()) {
                        case PRICE -> {
                            budget.phase(PlanningBudget.Phase.VERIFY);
                            boolean done;
                            try {
                                done = pendingPrice.step();
                            } finally {
                                // Retain completed claims even when a later
                                // optional projection hits a resource limit.
                                var previous = publication.result().plan();
                                publishPaid(pendingPrice);
                                if (savedPreview == previous) savedPreview = publication.result().plan();
                            }
                            if (done) retireSource();
                        }
                        case FORWARD -> {
                            if (reachable == null) openReachable();
                            return forward();
                        }
                        case DEMAND -> {
                            if (demand == null)
                                demand = new CapturedDemandClosure<>(entries, sourceOrder, producers, stock, external,
                                        target, amount, budget);
                            if (!demand.step(turn)) return null;
                            if (demand.path().isEmpty()) retireSource();
                            else {
                                var path = demand.path();
                                var gaps = demand.loans();
                                attained = demand.attained();
                                demandBytes = demand.detachCandidate();
                                if (demandBytes != 0) demand = null;
                                restore(path, gaps);
                            }
                        }
                        case BALANCE -> {
                            if (balance == null)
                                balance = new BalancedFlow<>(null, entries, producers, target, amount, stock, external, previews, budget);
                            boolean done = balance.step();
                            if (balance.relaxFirst()) relaxFirst = true;
                            if (!done) return null;
                            if (balance.success()) restore(balance.variants(), balance.gaps());
                            else retireSource();
                        }
                        case SUPPORT -> { return supportProposal(slice); }
                        case COUNTS -> {
                            if (counts == null) {
                                counts = supplying ? allocationModel().symbolicSupply(relaxFirst) :
                                        allocationModel();
                                if (canSupply() && canProbeStartup() && captureComplete && active.size() == entries.size())
                                    counts.openFrontier(discovered);
                            }
                            if (relaxFirst) counts.preferRelaxation();
                            advanceCounts();
                        }
                    }
                    if (stage != Stage.STOCK) turn.progress();
                    return null;
                } finally {
                    if (parked != null) budget.parked(prior);
                }
            }

            private CapturedFlowAllocation<K> allocationModel() {
                return new CapturedFlowAllocation<>(graphMode, entries, producers, target, amount, stock, external, requiredSeeds,
                        forceCraft, budget);
            }

            private boolean canSupply() {
                return previews && !supplying && savedPreview == null;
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
                openAlternatives(true);
            }

            // Concrete support and symbolic credit are complementary proposals.
            // Neither owns the rest of the budget or disproves the other.
            private void openAlternatives(boolean credit) {
                supplying = true;
                producersQueue = new AnytimeQueue(budget);
                boolean forward = graphMode == GraphMode.FULL && !forwardTried && !inventoryProof && stockUnresolved;
                if (forward) producersQueue.add(Source.FORWARD);
                if (credit) producersQueue.add(Source.COUNTS);
                supportTicket = producersQueue.add(Source.SUPPORT);
                // A declined reservation already exposed pressure. Defer
                // the second graph until the stock walk frees its bindings.
                if (forward && pressure) supportTicket.ready(false);
                stage = Stage.STOCK;
            }

            private boolean canProbeStartup() {
                return graphMode == GraphMode.FULL && !stateFamilies;
            }

            private void advanceCounts() {
                if (!counts.step()) {
                    // Restoring a selected point is a candidate handoff.
                    // Keep it contiguous with verification, yielding normally
                    // to the request between steps.
                    if (source != null) stage = counts.restoring() ? Stage.FLOW : Stage.STOCK;
                    // A complete local relaxation has ruled out a stock point.
                    // Once a paid word exists, this walk need not search for a
                    // second bill. Siblings and capture proofs remain independent.
                    if (savedPreview != null && counts.stockConflict() && !counts.stockUnresolved()) {
                        stockUnresolved = false;
                        retireSource();
                        return;
                    }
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

            private void endFlow() {
                if (!supplying) {
                    relaxFirst |= counts.relaxFirst();
                    stockUnresolved = !inventoryProof && counts.stockUnresolved();
                    coldFlow = counts.unreachable();
                    if (!stockRejected && stockUnresolved && !coldFlow && canSupply() && counts.tryDirectStock()) {
                        stage = Stage.STOCK;
                        return;
                    }
                    retireSource();
                    return;
                }
                if (advancing) {
                    counts.close();
                    counts = null;
                    openCredit();
                } else retireSource();
            }

            GraphPlan<K> step(PlanningScheduler.Slice slice) {
                if (merged != null) {
                    if (!merged.step()) return null;
                    var archive = merged.result();
                    // An early stock closure need not have a price vector.
                    // Prefer a provably minimal terminal purchase among paid
                    // single-key receipts without comparing unlike quantities.
                    if (stockCheck != null && !archive.alternatives().isEmpty() &&
                            archive.missingExact().size() == 1 && challenge < archive.alternatives().size()) {
                        var option = challenge < 0 ? archive : archive.alternatives().get(challenge);
                        if (option.missingExact().size() == 1 &&
                                !producers.containsKey(option.missingExact().keySet().iterator().next()) &&
                                stockCheck.tightSingle(option.missingExact())) {
                            completeMerge(RefillPreviewSelection.promote(archive, challenge));
                        } else challenge++;
                        return null;
                    }
                    if (display == null && publication != null && publication.facts().floor() != null &&
                            !certified(CapturedProof.Claim.SEED_TYPES) && !certified(CapturedProof.Claim.SEED_PARETO) &&
                            !archive.alternatives().isEmpty() && archive.missingExact().size() > 1) {
                        priceFloor = publication.facts().floor();
                        display = new RefillPreviewSelection.Display<>(archive, producers::containsKey, stock, budget, priceFloor);
                    }
                    if (display == null || display.step()) completeMerge();
                    return null;
                }
                if (stage == Stage.RESUME_SUPPORT) {
                    if (terminal != null && terminal.beginExchanges()) {
                        originals = savedPreview.recipes();
                        exchanges = new RefillFrontier<>(savedPreview, budget);
                        stage = Stage.EXCHANGE;
                        return null;
                    }
                    if (terminal != null) {
                        terminal.close();
                        terminal = null;
                    } else if (source != null) retireSource();
                    if (supportTicket == null) {
                        stockUnresolved = false;
                        openAlternatives(false);
                    } else stage = Stage.STOCK;
                }
                if (stage == Stage.RESUME_STOCK) resumeStock();
                switch (stage) {
                    case EXCHANGE -> {
                        if (!exchanges.step()) return null;
                        if (savedPreview != exchanges.result()) {
                            savedPreview = exchanges.result();
                            outcomes.selectArchive(savedPreview, false);
                        }
                        if (!terminal.exchange()) return null;
                        if (terminal.hasExchange()) restore(terminal.results(), terminal.missing());
                        else {
                            if ("storage".equals(terminal.declined())) requestStop = PlanningBudget.Limit.MEMORY_LIMIT;
                            if (terminal.declined() != null) savedPreview = savedPreview.withLimitedAlternatives();
                            approved(savedPreview, GraphPlan.Result.INCOMPLETE_MODEL);
                        }
                    }
                    case TERMINAL -> {
                        if (admitting.hasNext() && terminal.declined() == null) {
                            terminal.admissionCheck();
                            int index = admitting.next();
                            terminal.addSource(index, entries.get(index).recipe(), active.get(index).domain);
                            return null;
                        }
                        if (!terminal.step()) return null;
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
                    case STOCK -> { return stockStep(slice); }
                    case FLOW -> advanceCounts();
                    case STOCK_CHECK -> {
                        budget.phase(PlanningBudget.Phase.VERIFY);
                        if (!stockCheck.step()) return null;
                        var facts = stockCheck.paid();
                        if (!facts.has(CapturedProof.Claim.ORIGINAL_INFEASIBLE)) {
                            stockCheck.close();
                            stockCheck = null;
                            stage = Stage.STOCK;
                            return null;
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
                            stage = Stage.STOCK;
                        } else endFlow();
                    }
                    case RESTORE -> {
                        if (at < selected.size()) {
                            var v = selected.get(at++);
                            var state = active.get(v.entry());
                            if (state == null) { reject("outside_capture"); return null; }
                            if (v.width() != 0) trial.beginPeriod(v.width(), v.firings());
                            add(state, v.ordinal(), v.firings());
                        } else {
                            long fingerprint = trial.fingerprint();
                            if (haveFingerprint && previousFingerprint == fingerprint) repeatedFingerprints++;
                            previousFingerprint = fingerprint;
                            haveFingerprint = true;
                            if (graphMode == GraphMode.ACYCLIC) stage = Stage.CHECK_DOMAIN;
                            else if (supplying && coldFlow && loans.isEmpty() && canProbeStartup()) {
                                // The optimistic stock closure did not reach the
                                // target. A net-balanced assignment can still owe
                                // its first return. Ask once per binding trial,
                                // before scheduling those counts without credit.
                                startup = new CapturedStartupPath<>(trial.recipes().iterator(), trial.size(), stock,
                                        external, target, budget);
                                stage = Stage.STARTUP;
                            } else verify();
                        }
                    }
                    case CHECK_DOMAIN -> {
                        if (!trial.advanceDomain(target, requiredSeeds.keySet())) return null;
                        if (trial.admitted()) verify();
                        else reject("cyclic_support");
                    }
                    case VERIFY -> {
                        if (!witness.step()) return null;
                        var plan = witness.result();
                        boolean orderRejected = witness.orderRejected();
                        witness.close();
                        witness = null;
                        if (plan != null && !loans.isEmpty()) plan = trial.bill(plan, stock, external, loans);
                        if (plan == null) reject(orderRejected ? "physical_order" : "inconclusive", orderRejected);
                        // Reserve the outstanding stock turn before handing the
                        // proposed bill to the capture owner. A terminal bound
                        // can include zero, or a flow can omit fixed ports.
                        else if (!plan.feasible() && savedPreview != null && !supplying && exchanges == null)
                            stage = Stage.RESUME_STOCK;
                        else if (!plan.feasible() && savedPreview == null && !inventoryProof &&
                                (terminal != null ? terminal.stockUnresolved() : !supplying || stockUnresolved) &&
                                !(from(Source.DEMAND) && attained) &&
                                !(captureComplete && (source == null || from(Source.COUNTS)) && counts != null && counts.coveredStock()))
                            stage = Stage.RESUME_STOCK;
                        // A tight price for one binding does not close other supply sources.
                        else if (previews && !plan.feasible() && savedPreview == null)
                            stage = Stage.RESUME_SUPPORT;
                        return plan;
                    }
                    case STARTUP -> {
                        if (!startup.step()) return null;
                        var proposed = startup.loan(trial != null);
                        startup.close();
                        startup = null;
                        if (trial == null) {
                            if (proposed.isEmpty()) openCredit();
                            else {
                                advancing = true;
                                counts = allocationModel().symbolicStartup(proposed);
                                stage = Stage.FLOW;
                            }
                        } else {
                            loans = proposed;
                            if (!loans.isEmpty()) budget.note("candidate_refill", "checking one circulating input");
                            verify();
                        }
                    }
                    case DELIVER -> {
                        if (recording.hasNext()) {
                            recordOne(recording.next());
                        } else deliver();
                    }
                }
                return null;
            }

            private void restore(List<CapturedFlowAllocation.Variant> variants, Map<K, BigInteger> bill) {
                selected = variants;
                loans = bill;
                trial = new CapturedBindingTrial<>(budget);
                if (from(Source.DEMAND) || (source == null || from(Source.COUNTS)) && counts != null && counts.hasPhysicalOrder() ||
                        terminal != null) trial.retainOrder();
                trials++;
                at = 0;
                stage = Stage.RESTORE;
            }

            private GraphRecipe<K> add(DomainState state, BigInteger ordinal, BigInteger n) {
                var owner = from(Source.SUPPORT) ? supportTrial : trial;
                GraphRecipe<K> recipe;
                try {
                    var entry = entries.get(state.index);
                    var fixed = state.fixed;
                    if (exchanges != null && fixed == null) fixed = originals.get(entry.id() + "#" + ordinal);
                    recipe = owner.add(state.index, entry, state.domain, ordinal, n, fixed);
                } catch (CapturedBindingTrial.BindingOverflow overflow) {
                    // Mixing individually legal alternatives can overflow one
                    // exact-key aggregate. Only this physical binding failed.
                    if (from(Source.SUPPORT)) budget.note("candidate_rejected", "unrepresentable_support_binding");
                    else reject("unrepresentable_binding");
                    return null;
                }
                if (from(Source.BALANCE) && recipe != null) balance.resolved(state.index, recipe.id());
                if (recipe != null && !state.singleton()) resolutions++;
                peakBindings = Math.max(peakBindings, owner.size());
                peakBytes = Math.max(peakBytes, owner.bytes());
                return recipe;
            }

            private void verify() {
                var funded = trial.funded(stock, loans, target, requiredSeeds.keySet());
                peakBytes = Math.max(peakBytes, trial.bytes());
                witness = new CapturedFlowWitness<>(trial.recipes(), trial.counts(), target, amount, funded, external,
                        requiredSeeds, preserve, forceCraft, budget, graphMode, trial.order(), !loans.isEmpty(),
                        relaxFirst || counts != null && counts.relaxFirst());
                if (from(Source.BALANCE)) witness.lotQuotas(balance.quotas());
                stage = Stage.VERIFY;
            }

            void reject(String cause) { reject(cause, false); }

            private void reject(String cause, boolean orderRejected) {
                // Only the published proposal was declined. Its owner may
                // still find a different word on the same support.
                if (from(Source.SUPPORT) && solving != null) return;
                // A rejected startup returns the trial to its producing arm.
                if (stage == Stage.RESUME_STOCK || stage == Stage.RESUME_SUPPORT) stage = Stage.VERIFY;
                if (orderRejected && from(Source.BALANCE) && !loans.isEmpty()) paidRejected = true;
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
                if (exchanges != null) stage = Stage.EXCHANGE;
                else if (terminal != null) startFlow();
                else if (source != null && !from(Source.COUNTS)) {
                    if (from(Source.BALANCE) && stage == Stage.VERIFY) {
                        if (graphMode == GraphMode.FULL && balance.rescale()) {
                            stage = Stage.STOCK;
                            return;
                        }
                        relaxFirst = true;
                    }
                    retireSource();
                } else if (counts != null) {
                    if (!supplying) stockRejected = true;
                    if (!advancing && counts.retry(orderRejected)) {
                        retries++;
                        stage = source == null ? Stage.FLOW : Stage.STOCK;
                    } else endFlow();
                } else unknown();
            }

            private void openReachable() {
                forwardTried = true;
                reachable = new CapturedReachableWitness<>(entries, producers, target, amount, stock, external,
                        requiredSeeds, preserve, forceCraft, budget);
                if (!preserve) reachable.publishTo(outcomes);
            }

            private GraphPlan<K> forward() {
                if (!reachable.step()) return null;
                var plan = reachable.result();
                if (plan == null) { retireSource(); return null; }
                var variants = reachable.variants();
                for (var variant : variants) {
                    budget.compilationCheck();
                    var state = active.get(variant.entry());
                    if (state == null) { retireSource(); return null; }
                    if (!state.singleton()) {
                        reserve(128L + variant.ordinal().bitLength() / 8);
                        state.additional.add(variant.ordinal());
                    }
                }
                resolutions += variants.size();
                peakBindings = Math.max(peakBindings, variants.size());
                return plan;
            }

            private void closeReachable() {
                if (reachable != null) {
                    reachable.close(); reachable = null;
                    for (var state : active.values()) state.additional.clear();
                }
            }

            private GraphPlan<K> supportSample, supportReceipt;

            private GraphPlan<K> supportProposal(PlanningScheduler.Slice slice) {
                if (solving != null) {
                    boolean settled = stepSolver(slice);
                    if (result != null) return null;
                    if (!settled) {
                        if (!previews || savedPreview != null || stateFamilies) return null;
                        var word = solving.latest().plan();
                        if (!PlanRetention.preview(word) || word.amount() != amount ||
                                PlanRetention.sameWitness(supportSample, word)) return null;
                        // Only the physical proposal crosses domains. Reuse the
                        // normal bill and startup gates while the owner is live.
                        // Its archive and proof still belong to the support.
                        supportSample = word.restrictedChoice();
                        return supportSample;
                    }
                    var plan = solving.result();
                    var stop = solving.domainStop();
                    solving.close();
                    solving = null;
                    if (!plan.feasible() && (!previews || plan.missingExact().isEmpty())) {
                        if (stop == null) retireSource();
                        else {
                            requestStop = stop;
                            interrupted(new PlanningBudget.Exhausted(stop), null);
                        }
                        return null;
                    }
                    claimSupport();
                    if (!plan.feasible() && (reachable != null || counts != null && counts.solving()))
                        stage = Stage.RESUME_STOCK;
                    return plan;
                }
                if (indexing != null) freeze();
                else if (supportTrial == null) beginSupport();
                else support();
                return null;
            }

            private void claimSupport() {
                if (trial != null) trial.close();
                trial = supportTrial;
                supportTrial = null;
            }

            private void beginSupport() {
                supportTrial = new CapturedBindingTrial<>(budget);
                trials++;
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

            private boolean constrained(K key) {
                return !external.contains(key) && (producers.containsKey(key) ||
                        stock.getOrDefault(key, 0L) <= 0 || savedPreview != null && savedPreview.missingExact().containsKey(key));
            }

            private void support() {
                if (endpoints != null) {
                    if (endpoints.collecting()) endpoints.step();
                    else {
                        var ordinal = endpoints.next();
                        if (ordinal != null) supportBinding(allocating, ordinal);
                        else {
                            endpoints.close();
                            endpoints = null;
                            allocating = null;
                        }
                    }
                    return;
                }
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
                    var base = allocated.isEmpty() ? null : allocated.get(0);
                    if (base == null) {
                        var recipe = entries.get(allocating.index).recipe();
                        // A stronger stock hint can delay the first conditional result.
                        // Spend on it only after retention or for a stock-only request.
                        base = CapturedBindingChoice.select(recipe, allocating.domain.encoder(), stock, external, graphMode,
                                budget, producers::containsKey, !previews || savedPreview != null);
                        if (base != null) supportBinding(allocating, base);
                    }
                    if (previews && base != null) endpoints = allocating.domain.new Endpoints(base, stock, this::constrained);
                    else allocating = null;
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
                        // A certificate for the order says nothing about the
                        // stock available to a single upstream recipe. Keep the
                        // same endpoint base regardless of which ticket won.
                        allocation = new CapturedInputAllocation<>(state.source, state.domain, stock, external, budget);
                    }
                    return;
                }
                if (!pendingKeys.isEmpty()) {
                    budget.compilationCheck();
                    providers = producers.get(pendingKeys.removeFirst());
                    provider = 0;
                    return;
                }
                if (supportTrial.size() == 0) { retireSource(); return; }
                indexing = new CatalogIndex<>(supportTrial.recipes());
            }

            private void unknown() {
                if (savedPreview != null) {
                    ready(savedPreview, GraphPlan.Result.INCOMPLETE_MODEL);
                    return;
                }
                budget.failureDetail("SYMBOLIC_ASSIGNMENT_INCONCLUSIVE: mode=" + graphMode + "; no verified physical witness");
                certify(empty(GraphPlan.Result.UNKNOWN), GraphPlan.Result.UNKNOWN);
            }

            // A producer absent from the selected support is not evidence of
            // a raw input. Keep physical startup and explicit reserve deficits,
            // but allow target credit only for a physically paid prefix or
            // reserve when the selected word manufactures the full request.
            private GraphPlan<K> checkedBill(GraphPlan<K> plan) {
                // Physical funding and forbidden-key checks are mandatory for
                // every debt. Source labels are optional and scoped to this
                // support, so never pass through the trial's labels on refusal.
                int debts = plan.missingExact().size();
                if (debts == 0) return null;
                long bytes = 128L * debts;
                // In-flight reports are provisional. Build source metadata
                // only for the settled archive, without retaining a fresh
                // annotation map for every intermediate improvement.
                boolean explain = solving == null && budget.tryReserve(bytes);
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

            private CheckedChoices<K> supportChecks;

            private boolean checkSupport(GraphPlan<K> plan) {
                if (!from(Source.SUPPORT)) return false;
                supportChecks = new CheckedChoices<>(plan, preserve ? null : outcomes).retain(savedPreview, budget);
                checkSupport();
                return true;
            }

            private void checkSupport() {
                var word = supportChecks.current();
                if (supportChecks.index > 0) budget.compilationCheck();
                boolean done = supportChecks.advance(word.feasible() ? word : checkedBill(word));
                var checked = supportChecks.result();
                // Original stock has been reconciled for this prefix.
                // Preserving orders still owe the full startup check.
                // A live support keeps its own binding session and receipt.
                // A projection in progress can change owners on the next
                // turn. Do not also release it through state recovery,
                // which has no reference to those physical bindings.
                if (!preserve && solving == null) refillCandidate = checked;
                if (!done) return;
                supportChecks = null;
                if (checked == null) reject("unfunded_support");
                else checkedProposal(checked, GraphPlan.Result.INCOMPLETE_MODEL);
            }

            void ready(GraphPlan<K> plan, GraphPlan.Result reason) {
                if (from(Source.SUPPORT) && solving != null && !limitedHandoff) {
                    // Keep this fallback separate from savedPreview. A pending
                    // support does not settle the other payment producers.
                    supportReceipt = plan.restrictedChoice();
                    outcomes.improve(supportReceipt, false);
                    return;
                }
                if (exchanges != null && trial != null && !plan.feasible() && plan != savedPreview) {
                    // Reused recipe objects stay owned by the first trial. Retain the
                    // changed bindings and the receipt, not its transient funded stock.
                    for (var item : selected) {
                        var state = active.get(item.entry());
                        if (!state.singleton()) state.additional.add(item.ordinal());
                    }
                    memory += trial.retainReceipt(plan);
                    trial.close();
                    trial = null;
                    selected = List.of();
                    loans = Map.of();
                    var offered = plan.restrictedChoice();
                    savedPreview = RefillPublication.interrupted(savedPreview, offered, budget);
                    if (!limitedHandoff) {
                        exchanges.offer(offered);
                        stage = Stage.EXCHANGE;
                        phase = 13;
                        return;
                    }
                    plan = savedPreview;
                }
                if (savedPreview != null && !plan.feasible() && plan != savedPreview) {
                    merged = RefillPublication.merge(savedPreview, plan.restrictedArchive(), savedPreview, budget);
                    phase = 13;
                    if (limitedHandoff) completeMerge();
                    return;
                }
                approved(plan, reason);
            }

            private void completeMerge() {
                var plan = display == null ? merged.result() : display.result();
                if (plan != merged.result()) repriced = plan;
                completeMerge(plan);
            }

            private void completeMerge(GraphPlan<K> plan) {
                challenge = -1;
                display = null;
                merged.close();
                merged = null;
                if (accountedStartup != null && !PlanRetention.sameWitness(plan, accountedStartup)) accountedStartup = null;
                approved(plan, GraphPlan.Result.INCOMPLETE_MODEL);
            }

            private Stage priceResume;
            private CapturedCertification<K> pendingPrice;

            private void resumeStock() {
                if (terminal != null) startFlow();
                else if (source != null) retireSource();
                else endFlow();
            }

            private void resumePriced(GraphPlan<K> plan) {
                stage = priceResume;
                priceResume = null;
                verified = null;
                retain(plan);
                if (stage == Stage.RESUME_STOCK) {
                    resumeStock();
                    producersQueue.add(Source.PRICE);
                }
            }

            private void retain(GraphPlan<K> plan) {
                savedPreview = plan;
                if (trial != null) savedBindings.add(trial);
                trial = null;
                selected = List.of();
                loans = Map.of();
                refillCandidate = null;
                budget.note("candidate_refill", "retained verified preview; checking further sources");
            }

            private void approved(GraphPlan<K> plan, GraphPlan.Result reason) {
                outcomes.selectArchive(plan, false);
                phase = 13;
                // Do not let a potentially wide optional support take the work
                // needed to prove the primary on the original closed catalogue.
                priceResume = (stage == Stage.RESUME_SUPPORT ||
                        stage == Stage.RESUME_STOCK && !supplying && savedPreview == null) &&
                        !limitedHandoff && !plan.feasible() && canProbeStartup() && captureComplete &&
                        (plan.missingExact().size() > 1 || !plan.missingExact().containsKey(target)) ? stage : null;
                if ((stage == Stage.RESUME_STOCK || stage == Stage.RESUME_SUPPORT) &&
                        !limitedHandoff && !plan.feasible() && priceResume == null) {
                    retain(plan);
                    return;
                }
                retained = 0;
                verified = plan;
                verdict = reason;
                recording = active.values().iterator();
                scopes = new ArrayList<>(active.size());
                stage = Stage.DELIVER;
                budget.note("candidate_symbolic", "verified; mode=" + graphMode + "; result=" + reason +
                        "; missing_keys=" + plan.missingExact().size());
            }

            private void recordOne(DomainState state) {
                List<BigInteger> resolved;
                if (exchanges != null) resolved = List.copyOf(state.additional);
                else if (verified == savedPreview) resolved = List.of();
                else resolved = trial == null ? List.copyOf(state.additional) : trial.selected(state.index);
                if (!verified.feasible() && !savedBindings.isEmpty()) {
                    var all = new LinkedHashSet<BigInteger>();
                    for (var prior : savedBindings) all.addAll(prior.selected(state.index));
                    all.addAll(resolved);
                    resolved = List.copyOf(all);
                }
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
                if (priceResume == Stage.RESUME_STOCK && certification != null) {
                    // A paid plan is provisional. Give its proof a fair turn
                    // beside attempts to recover a real stock-only delivery.
                    pendingPrice = certification;
                    certification = null;
                    resumePriced(publication.result().plan());
                }
            }

            void report() {
                // Includes the final exact per-key bill as well as the binding
                // reservation measured before entering physical verification.
                long current = trial == null ? 0 : trial.bytes();
                for (var prior : savedBindings) current += prior.bytes();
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
                releaseDemand();
                if (balance != null) balance.close();
                if (startup != null) startup.close();
                if (counts != null) counts.close();
                if (trial != null) trial.close();
                for (var prior : savedBindings) prior.close();
                if (merged != null) merged.close();
                if (endpoints != null) endpoints.close();
                if (supportTrial != null) supportTrial.close();
                if (stockCheck != null) stockCheck.close();
                if (pendingPrice != null) pendingPrice.close();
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
                        .missingPreview(symbolic != null ? symbolic.previews :
                                canPreview());
                if (expandAllocations) solving.exploreRefillAllocations();
                attachSolver();
                indexing = null;
                if (symbolic == null) phase = 3;
            }
        }

        // A complete canonical model may issue a funded bill without opting in
        // to previews of a restricted domain. The same rule applies on a stop.
        private boolean canPreview() {
            return !allocationView && (coverage.complete() || conditionalPreviews);
        }

        // freeze() creates this child from freshly bound entries under the
        // same immutable inventory, exclusions, target and seed requirements.
        boolean refillingSupport(GraphPlanningWork<K> child) {
            return !closed && child != null && child == solving && symbolic != null && symbolic.from(Symbolic.Source.SUPPORT) &&
                    graphMode == GraphMode.FULL && captureComplete && !stateFamilies &&
                    symbolic.savedPreview != null && certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE);
        }

        private void attachSolver() {
            // Symbolic loans, bindings and full-network startup obligations
            // must be settled locally before the parent can observe anything.
            if (symbolic != null) {
                solving.refineCapturedReceipt(this);
                return;
            }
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

        // A child can seal a witness on a rejected debit. Apply the
        // same handoff to both concrete and symbolic support trials,
        // before releasing the child or starting a paid proof pass.
        private boolean stepSolver(PlanningScheduler.Slice slice) {
            boolean done = solving.stepAdmitted(slice);
            if (!budget.workRejected() || PlanRetention.inFlight(solving.waitingFor())) return done;
            requestStop = PlanningBudget.Limit.SEARCH_LIMIT;
            interrupted(new PlanningBudget.Exhausted(requestStop), null);
            return false;
        }

        private void acceptSolve(GraphPlan<K> plan) {
            recordInventoryProof();
            var terminalStop = solving.domainStop();
            solving.close();
            solving = null;
            consider(plan);
            // A restricted domain can own the terminal stop without owning a
            // proof. Ignore optional trials which only scheduled another step.
            if (result != null) requestStop = terminalStop;
        }

        // Both the symbolic producer and its concrete support trial return
        // here. Only the capture owner can authorize a dynamic-state retry.
        private void consider(GraphPlan<K> plan) {
            var reason = plan.result();
            if (symbolic != null && !plan.feasible()) {
                if (!conditionalPreviews || plan.missingExact().isEmpty()) {
                    // A trial cannot prove a capture negative. A hard stop is
                    // still a hard stop, exactly as in Work.limited().
                    if (symbolic.savedPreview == null && switch (reason) {
                        case TIMEOUT, SEARCH_LIMIT, MEMORY_LIMIT, GRAPH_LIMIT, QUEUE_LIMIT,
                                AMOUNT_LIMIT, UNSUPPORTED_PATTERN_SEMANTICS -> true;
                        default -> false;
                    }) finishUnchecked(plan, reason);
                    else symbolic.unknown();
                    return;
                }
                if (symbolic.checkSupport(plan)) return;
                reason = GraphPlan.Result.INCOMPLETE_MODEL;
            } else if (!coverage.complete() && negative(reason)) {
                reason = conditionalPreviews && !plan.missingExact().isEmpty() ?
                        GraphPlan.Result.INCOMPLETE_MODEL : GraphPlan.Result.UNKNOWN;
            }
            checkedProposal(plan, reason);
        }

        private void checkedProposal(GraphPlan<K> plan, GraphPlan.Result reason) {
            if (plan.feasible()) deliverFeasible(plan);
            else if (stateFamilies && graphMode == GraphMode.FULL && conditionalPreviews &&
                    reason == GraphPlan.Result.INCOMPLETE_MODEL && !plan.missingExact().isEmpty()) beginRecovery(plan);
            else finish(plan, reason);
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
                    finishUnchecked(empty(GraphPlan.Result.UNKNOWN), GraphPlan.Result.UNKNOWN);
                } else {
                    startupChoices = new CheckedChoices<>(plan, outcomes)
                            .retain(symbolic == null ? null : symbolic.savedPreview, budget);
                    startupReason = reason;
                    accountedStartup = null;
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

        // Report one checked prefix. A rejection is local feedback for the
        // producing arm, not a request to start another solver or a proof.
        private boolean verifyStartup() {
            if (!startupVerification.step()) return false;
            boolean accepted = startupVerification.accepted();
            String why = startupVerification.reason();
            var word = startupChoices.current();
            if (accepted && (startupChoices.result() == null || word.feasible() && !startupChoices.result().feasible())) {
                accountedStartup = startupVerification.seedsAccounted() ? word : null;
                if (word != startupChoices.source)
                    startupReason = word.feasible() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.INCOMPLETE_MODEL;
            }
            startupVerification.close();
            startupVerification = null;
            if (!accepted && word == startupChoices.source)
                budget.note("candidate_startup", "proposal_declined; reason=" + why + "; negative_proof=false");
            if (startupChoices.advance(accepted ? word : null)) return true;
            startupVerification = new CapturedStartupVerification<>(entries, producers,
                    startupChoices.current(), stock, external, budget, stateFamilies, this::fixedSource);
            return false;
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
            return plan.restrictedArchive().reportedInDomain(reason, budget.nodes(), System.nanoTime() - started);
        }

        private void certify(GraphPlan<K> plan, GraphPlan.Result reason) {
            // Never promote an incumbent from a restricted projection. Only
            // a checked bound on the entire order can be joined with a bill.
            if (symbolic != null && publication != null && PlanRetention.preview(publication.result().plan())) {
                if (PlanRetention.sameWitness(plan, publication.result().plan())) {
                    publishBound(restrict(plan, reason), publication.facts());
                    settlePublication();
                    return;
                }
                // The previous count/quantity proofs belong to a particular
                // word. Only the original-stock result applies to a replacement.
                if (certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE)) {
                    var bill = CapturedProof.refillBill(plan.missingExact(), target);
                    var facts = publication.facts().inventory().funded(bill);
                    if (!bill.isEmpty() && PlanRetention.sameWitness(symbolic.repriced, plan))
                        facts = facts.tight(symbolic.priceFloor);
                    publishBound(restrict(plan, reason), facts);
                    settlePublication();
                    return;
                }
            }
            if (certified(CapturedProof.Claim.ORIGINAL_INFEASIBLE)) {
                var receipt = restrict(plan, reason);
                var bill = CapturedProof.refillBill(receipt.missingExact(), target);
                publishBound(receipt, publication.facts().funded(bill));
                if (limitedHandoff || bill.isEmpty()) {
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

        private void publishPaid(CapturedCertification<K> check) {
            var paid = check.paid();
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
            GraphPlan<K> answer;
            if (full) answer = plan.reportedInDomain(reason, budget.nodes(), System.nanoTime() - started);
            else if (preview) answer = restrict(plan, reason);
            else answer = empty(reason);
            if (conditional) {
                budget.failureDetail("CONDITIONAL_REFILL: verified when supplied; omitted alternatives may need less or no refill");
                budget.note("candidate_refill", "verified; missing_keys=" + answer.missingExact().size() + "; infeasibility_proven=false");
            }
            // Every handoff, including symbolic support and certification, must
            // observe cancellation that arrived while collecting the paid receipt.
            if (limitedHandoff) budget.checkCancellation();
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
            if (symbolic != null && symbolic.exchanges != null && symbolic.verified == null)
                symbolic.savedPreview = symbolic.savedPreview.withLimitedAlternatives();
            if (certification != null) {
                publishPaid(certification);
                if (!PlanRetention.usable(publication.result().plan()) && !inventoryProof) {
                    if (fault != null) {
                        budget.checkCancellation();
                        throw fault;
                    }
                    var empty = publication.result().plan();
                    finishUnchecked(empty, GraphPlan.Result.valueOf(limit.limit().name()));
                } else settlePublication();
                return result;
            }
            if (symbolic != null && symbolic.merged != null) {
                symbolic.completeMerge();
                symbolic.deliver();
                return result;
            }
            if (symbolic != null && symbolic.verified != null) {
                symbolic.deliver();
                return result;
            }
            if (recoveryChoices != null) {
                completeRecovery();
                return result;
            }
            if (startupChoices != null && startupChoices.result() != null) {
                completeVerified(startupChoices.result(), startupReason);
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
            var support = symbolic == null ? null : symbolic.supportReceipt;
            if (refillCandidate != null && (saved == null || !preserve)) {
                // accept() publishes only after fully recomputing the
                // original-stock deficits. Source annotations are optional.
                finishRecovery(refillRecovery == null ? null : refillRecovery.finishTransfer());
                return result;
            }
            // A completed support is preferred to a paid projection bill
            // only after the full request contract has been checked. A pending
            // original-network startup guard cannot run on an exhausted budget.
            GraphPlan<K> retained = null;
            if (solving != null && (saved == null && support == null || !preserve)) {
                try { retained = fault == null ? solving.limited(limit) : solving.afterFailure(fault); }
                catch (RuntimeException failed) {
                    if (saved == null && support == null) throw failed;
                    PlanRetention.secondaryFailure(budget, "capture_refinement", failed);
                }
            }
            recordInventoryProof();
            if (symbolic == null && !PlanRetention.usable(retained) && latest().plan() != null)
                retained = latest().plan();
            if (retained != null && retained.feasible()) {
                if (symbolic != null && symbolic.supportTrial != null) symbolic.claimSupport();
                deliverFeasible(retained);
            }
            else if (saved != null) completeVerified(saved, GraphPlan.Result.INCOMPLETE_MODEL);
            else if (support != null) {
                if (symbolic.supportTrial != null) symbolic.claimSupport();
                completeVerified(support, GraphPlan.Result.INCOMPLETE_MODEL);
            }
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
                if (fault != null) {
                    budget.checkCancellation();
                    throw fault;
                }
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
            var state = new DomainState(index);
            active.put(index, state);
            coProducts |= entries.get(index).recipe().outputs().size() > 1;
            return state;
        }

        @Override
        public void close() {
            outcomes.retire();
            if (closed) return;
            closed = true;
            reuseCandidate = null;
            dropReplay();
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
            if (recoveryChoices != null) recoveryChoices.close();
            recoveryChoices = null;
            if (refillRecovery != null) refillRecovery.close();
            refillRecovery = null; refillCandidate = null;
            if (startupVerification != null) startupVerification.close();
            startupVerification = null; startupChoices = null; accountedStartup = null;
            if (stateSupport != null) stateSupport.close();
            stateSupport = null;
            closeStateStock(); stateSources = null;
            allocating = null;
            allocated = List.of();
            expanding = null;
            for (var state : active.values()) state.domain.close();
            active.clear();
            sourceOrder = null; flattenSources = null;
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
