package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshot;
import org.gtlcore.gtlcore.integration.ae2.InventorySnapshotVersion;
import org.gtlcore.gtlcore.integration.ae2.crafting.ManualCraftingInventoryLock;
import org.gtlcore.gtlcore.integration.ae2.storage.TerminalCraftables;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageReadCheck;

import com.gregtechceu.gtceu.api.item.IGTTool;

import net.minecraft.world.level.Level;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.pattern.AEProcessingPattern;
import appeng.me.service.CraftingService;
import org.cgse.core.CapturedRecipe;
import org.cgse.core.GraphPlan;
import org.cgse.core.PlanningBudget;
import org.cgse.core.PlanningFailure;
import org.cgse.core.PlanningInventory;
import org.cgse.core.StateReturn;

import java.lang.ref.WeakReference;
import java.util.*;
import java.util.function.LongConsumer;

/** Snapshot creation and pattern methods run on the server thread, never the solver thread. */
public final class GtlPatternCatalog {

    private static final int MAX_CAPTURE_STATES = 100_000;
    private static final Set<GtlPatternCatalog> CATALOGS = Collections.newSetFromMap(new WeakHashMap<>());

    public GtlPatternCatalog() {
        CATALOGS.add(this);
    }

    /** Server-thread retention boundary. Active requests keep their immutable snapshots. */
    static void trimRetainedCaches() {
        long limit = ConfigHolder.INSTANCE.ae.ae2GraphCacheMemoryMiB * (1L << 20);
        if (limit <= 0) {
            for (var owner : CATALOGS) owner.clearRetention();
            return;
        }
        record Cached(GtlPatternCatalog owner, Roots roots, Structure structure) {}
        List<Cached> entries = new ArrayList<>();
        long bytes = 0;
        for (var owner : CATALOGS) for (var entry : owner.cache.entrySet()) {
            entries.add(new Cached(owner, entry.getKey(), entry.getValue()));
            bytes += entry.getValue().catalog().retainedBytes() + 128L * entry.getValue().resources().size();
        }
        if (bytes <= limit) return;
        entries.sort(Comparator.comparingLong(entry -> entry.structure().catalog().lastAccess()));
        for (var entry : entries) {
            entry.owner().cache.remove(entry.roots(), entry.structure());
            bytes -= entry.structure().catalog().retainedBytes() + 128L * entry.structure().resources().size();
            if (bytes <= limit) break;
        }
    }

    private record Roots(AEKey target, Set<AEKey> recovery, boolean discoverByproducts) {}

    public record Signature(PatternFingerprint.Values values, int priority) {}

    private final Map<Roots, Structure> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Roots, Object> writers = new HashMap<>();
    private final Set<CapturedPatternCatalog> published = Collections.newSetFromMap(new WeakHashMap<>());
    private long bindingRevision;
    private Object recipeManager;
    private CraftingService registry;
    private static long dataGeneration;
    private long cachedDataGeneration = -1;
    private ByproductPatternIndex byproducts;
    private long byproductRevision = -1;

    private void clearRetention() {
        cache.clear();
        writers.clear();
        byproducts = null;
    }

    /** A failed execution preflight disproves the cached catalog, even without a provider event. */
    public void invalidateBinding(String binding) {
        bindingRevision++;
        // Active requests may still hold a catalog evicted by the shared LRU.
        for (var catalog : published) if (catalog.mayContainBinding(binding)) catalog.invalidate();
        cache.values().removeIf(structure -> structure.catalog().stale());
        byproducts = null;
    }

    public Snapshot capture(IGrid grid, CraftingService service, Level level, IActionSource source, AEKey target, PlanningBudget budget) {
        try (var capture = begin(grid, service, level, source, target, budget)) {
            while (!capture.step()) { /* Explicit synchronous utility; production uses the tick-budgeted queue. */ }
            return capture.result();
        }
    }

    public static void dataReloaded() {
        dataGeneration++;
    }

    public Capture begin(IGrid grid, CraftingService service, Level level, IActionSource source, AEKey target, PlanningBudget budget) {
        return begin(grid, service, level, source, target, Set.of(), budget);
    }

    public Capture begin(IGrid grid, CraftingService service, Level level, IActionSource source, AEKey target,
                         Set<AEKey> recovery, PlanningBudget budget) {
        return begin(grid, service, level, source, target, recovery, budget, Set.of());
    }

    /** Older callers may still request a refresh. Physical availability is always sampled for this order. */
    public Capture begin(IGrid grid, CraftingService service, Level level, IActionSource source, AEKey target,
                         Set<AEKey> recovery, PlanningBudget budget, boolean refreshInventory) {
        return begin(grid, service, level, source, target, recovery, budget, Set.of());
    }

    public Capture begin(IGrid grid, CraftingService service, Level level, IActionSource source, AEKey target,
                         Set<AEKey> recovery, PlanningBudget budget, boolean refreshInventory, Set<AEKey> discoveryOnly) {
        return begin(grid, service, level, source, target, recovery, budget, discoveryOnly);
    }

    /** Additional identities are already owned or owed by a job. Never credit their quantities as ME stock. */
    Capture begin(IGrid grid, CraftingService service, Level level, IActionSource source, AEKey target,
                  Set<AEKey> recovery, PlanningBudget budget, Set<AEKey> discoveryOnly) {
        return new Capture(grid, service, level, source,
                new Roots(target, Set.copyOf(recovery), ConfigHolder.INSTANCE.ae.ae2GraphDiscoverByproducts),
                budget, discoveryOnly);
    }

    /** World access is split between ticks; each request keeps its frontier and captured bindings. */
    public final class Capture implements GraphSnapshots.Task, AutoCloseable {

        private final Set<AEKey> discoveryOnly;
        private Attempt attempt;
        private int retries;
        private boolean closed;

        Capture(IGrid grid, CraftingService service, Level level, IActionSource source, Roots roots, PlanningBudget budget,
                Set<AEKey> discoveryOnly) {
            if (discoveryOnly.size() > MAX_CAPTURE_STATES)
                throw new PlanningBudget.Exhausted(PlanningBudget.Limit.GRAPH_LIMIT, "job_discovery_keys");
            this.discoveryOnly = Set.copyOf(discoveryOnly);
            attempt = new Attempt(grid, service, level, source, roots, budget, this.discoveryOnly);
        }

        public boolean step() {
            return step(Long.MAX_VALUE);
        }

        @Override
        public boolean step(long deadline) {
            if (closed) throw new IllegalStateException("Closed graph capture");
            Attempt current = attempt;
            return current.inventoryContext.callWithOwner(() -> {
                try {
                    return current.stepWithInventoryOwner(deadline);
                } catch (RuntimeException | Error failure) {
                    current.close();
                    if (!(failure instanceof GraphSnapshotChanged changed) || retries >= 2)
                        throw failure;
                    current.budget.note("snapshot_retry", "attempt=" + ++retries + "; reason=" + changed.getMessage());
                    attempt = new Attempt(current.grid, current.service, current.level, current.source, current.roots,
                            current.budget, discoveryOnly);
                    return false;
                }
            });
        }

        @Override
        public Snapshot result() {
            return attempt.result();
        }

        @Override
        public String progress() {
            return attempt.progress() + "; retries=" + retries;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            attempt.close();
        }
    }

    private final class Attempt {

        private final IGrid grid;
        private final CraftingService service;
        private final IStorageService storage;
        private final Level level;
        private final IActionSource source;
        private final Roots roots;
        private final PlanningBudget budget;
        private final long bindingStart = bindingRevision;
        private final Object writer = new Object();
        private long transientBytes, capturedBytes;
        private final ManualCraftingInventoryLock.AvailabilityContext inventoryContext;
        private KeyCounter available;
        private final InventorySnapshot discoveryInventory;
        private InventorySnapshot checkedInventory;
        private Iterator<AEKey> emitterCandidates;
        private boolean emittersScanned;
        private long validationRevision;
        private int providerPasses, inventoryPasses;
        private final KeyCounter additionalDiscovery = new KeyCounter();
        private final Iterator<AEKey> discoveryKeys;
        private long revision;
        private final long dataRevision;
        private final Map<AEKey, List<Signature>> dependencies = new LinkedHashMap<>();
        private final Set<AEKey> seen = new LinkedHashSet<>();
        // IGNORE_ALL fuzzy scans use only the primary key. Cache one representative
        // instead of revisiting thousands of NBT variants on every warm request.
        private final Map<Object, AEKey> templates = new LinkedHashMap<>();
        private final Set<IPatternDetails> seenPatterns = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Deque<AEKey> pending = new ArrayDeque<>();
        private final List<CapturedPatternCatalog.Entry> entries = new ArrayList<>();
        // Candidate discovery is deliberately separate from physical inventory.
        private final KeyCounter potential = new KeyCounter();
        private int potentialCount, freezing;
        private boolean discoveryStarted;
        private InventorySnapshot.Families inventoryFamilies;
        private FuzzyScan fuzzyScan;
        private final Deque<AEKey> pendingFamilies = new ArrayDeque<>();
        private AEKey activeTemplate;
        private Iterator<IPatternDetails> familyProducers;
        private Iterator<? extends it.unimi.dsi.fastutil.objects.Object2LongMap.Entry<AEKey>> additionalCandidates;
        private final Map<IPatternDetails, CandidateCapture> captures = new IdentityHashMap<>();
        private final Map<IPatternDetails, Signature> capturedSignatures = new IdentityHashMap<>();
        private final List<IPatternDetails> captureOrder = new ArrayList<>();
        private final Map<Object, List<IPatternDetails>> watchers = new HashMap<>();
        private final Deque<IPatternDetails> recaptures = new ArrayDeque<>();
        private final Set<IPatternDetails> queuedCaptures = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<Object> flexible = new HashSet<>(), expandedFamilies = new HashSet<>();
        private final Map<Object, List<AEKey>> searchedFamilies = new HashMap<>();
        private int recipeCount;
        private final Map<AEKey, Number> stock = new LinkedHashMap<>();
        private final Set<AEKey> impreciseStock = new LinkedHashSet<>();
        private ExactInventoryRead exactInventory;
        private AEKey exactInventoryKey;
        private final Set<AEKey> emitted = new LinkedHashSet<>(), fuzzy = new HashSet<>();
        private final Set<AEKey> providerEmitted = new HashSet<>();
        private Structure structure;
        private boolean hit, bounded;
        private int phase;
        private Iterator<AEKey> keys;
        private Iterator<IPatternDetails> patterns;
        private AEKey key;
        private List<Signature> versions;
        private Snapshot result;
        private CandidateCapture normalizing;
        private ByproductPatternIndex sourceIndex;
        private ByproductPatternIndex validationIndex;
        private boolean dependenciesValidated;
        private ByproductPatternIndex.Build indexing;
        private long indexingRevision = -1;

        Attempt(IGrid grid, CraftingService service, Level level, IActionSource source, Roots roots, PlanningBudget budget,
                Set<AEKey> discoveryOnly) {
            if (!level.getServer().isSameThread()) throw new IllegalStateException("Graph snapshot requires server thread");
            this.grid = grid;
            this.service = service;
            this.storage = grid.getStorageService();
            this.level = level;
            this.source = source;
            this.roots = roots;
            this.budget = budget;
            this.inventoryContext = ManualCraftingInventoryLock.captureAvailabilityContext();
            discoveryKeys = discoveryOnly.iterator();
            available = source == null ? new KeyCounter() : storage.getCachedInventory();
            // AE mutates its cached counter between tick slices. Pin an immutable
            // version for discovery; physical quantities are still read in phase 3.
            discoveryInventory = source == null ? InventorySnapshot.EMPTY :
                    storage instanceof InventorySnapshotVersion version ? version.gtlcore$inventorySnapshot() :
                            InventorySnapshot.copyOf(available);
            checkedInventory = discoveryInventory;
            revision = ((GraphRequestTracker) service).gtlcore$graphPlanningGeneration();
            dataRevision = dataGeneration;
            boolean retain = ConfigHolder.INSTANCE.ae.ae2GraphCacheMemoryMiB > 0;
            if (!retain || registry != service || recipeManager != level.getRecipeManager() || cachedDataGeneration != dataRevision) {
                clearRetention();
                registry = service;
                recipeManager = level.getRecipeManager();
                cachedDataGeneration = dataRevision;
            }
            structure = retain ? cache.get(roots) : null;
            if (structure != null) {
                sourceIndex = ((GraphRequestTracker) service).gtlcore$patternSources();
                // A new provider index may reuse the previous generation number.
                if (structure.catalog().registry() != (sourceIndex == null ? null : sourceIndex.changes)) {
                    cache.remove(roots);
                    structure = null;
                }
            }
            if (structure != null) {
                structure.catalog().touch();
                hit = true;
                for (AEKey template : structure.inputTemplates()) flexible.add(template.getPrimaryKey());
                if (structure.providerRevision() == revision || unchangedSources(sourceIndex, structure.providerRevision(), revision)) {
                    phase = 2;
                    keys = structure.inputTemplates().iterator();
                } else {
                    keys = structure.dependencies().keySet().iterator();
                    if (!flexible.isEmpty()) emitterCandidates = terminalCandidates();
                }
            } else resetBuild();
            if (retain) writers.put(roots, writer);
        }

        private boolean unchangedSources(ByproductPatternIndex index, long previous, long current) {
            return index != null && index.changes != null &&
                    !index.changes.mayAffect(previous, current, structure.resources(), flexible);
        }

        private boolean sameBucket(ByproductPatternIndex index, long previous, long current) {
            if (!CapturedPatternCatalog.sameMembers(versions, structure.dependencies().get(key))) return false;
            for (var signature : versions) {
                if (signature.values().type().equals(AEProcessingPattern.class.getName())) continue;
                // A custom input can keep getPossibleInputs() unchanged and
                // alter isValid() or the return rule for an undeclared key.
                // An edit to this bucket must recapture that domain.
                Object family = key.getPrimaryKey();
                return index.changes != null && !index.changes.mayAffect(previous, current, Set.of(key),
                        flexible.contains(family) ? Set.of(family) : Set.of());
            }
            return true;
        }

        private boolean stepWithInventoryOwner(long deadline) {
            if (!level.getServer().isSameThread()) throw new IllegalStateException("Graph snapshot escaped server thread");
            budget.compilationCheck();
            budget.phase(PlanningBudget.Phase.SNAPSHOT);
            if (!prepareSources()) return false;
            if (discoveryKeys.hasNext()) {
                reserveTemporary(96);
                additionalDiscovery.add(discoveryKeys.next(), 1);
                return false;
            }
            if (emitterCandidates != null) {
                if (emitterCandidates.hasNext()) {
                    AEKey candidate = emitterCandidates.next();
                    if (service.canEmitFor(candidate)) {
                        if (phase == 7) checkCoverage(candidate);
                        else if (!hit) offerPotential(candidate);
                        else {
                            reserveTemporary(96);
                            additionalDiscovery.add(candidate, 1);
                        }
                    }
                    return false;
                }
                emitterCandidates = null;
                emittersScanned = true;
            }
            if (!hit && phase == 1 && !prepareFamilies()) return false;
            switch (phase) {
                case 0 -> { // Revalidate only this target's dependency signatures after a provider edit.
                    if (patterns != null && patterns.hasNext()) {
                        versions.add(signature(patterns.next()));
                        return false;
                    }
                    if (patterns != null) {
                        patterns = null;
                        if (!sameBucket(sourceIndex, structure.providerRevision(), revision)) {
                            resetBuild();
                            return false;
                        }
                    }
                    if (keys.hasNext()) {
                        key = keys.next();
                        versions = new ArrayList<>();
                        patterns = sources(key).iterator();
                    } else {
                        phase = 2;
                        keys = structure.inputTemplates().iterator();
                    }
                }
                case 1 -> {
                    if (normalizing != null) {
                        if (!normalizing.step()) return false;
                        AEKey dependency = normalizing.dependencies.pollFirst();
                        if (dependency != null) {
                            pending.add(dependency);
                            return false;
                        }
                        AEKey returned = normalizing.returns.pollFirst();
                        if (returned != null) {
                            offerPotential(returned);
                            return false;
                        }
                        normalizing = null;
                    }
                    if (!recaptures.isEmpty()) {
                        IPatternDetails pattern = recaptures.removeFirst();
                        queuedCaptures.remove(pattern);
                        normalizing = captures.get(pattern);
                        return false;
                    }
                    if (patterns != null && patterns.hasNext()) {
                        IPatternDetails pattern = patterns.next();
                        Signature signature = signature(pattern);
                        versions.add(signature);
                        if (!seenPatterns.add(pattern)) return false;
                        reserveCaptured(64);
                        normalizing = new CandidateCapture(pattern, signature.values(), potential, level, budget,
                                this::reserveCaptured, this::reserveTemporary);
                        captures.put(pattern, normalizing);
                        capturedSignatures.put(pattern, signature);
                        captureOrder.add(pattern);
                        Set<Object> watched = new HashSet<>();
                        for (int slot = 0; slot < signature.values().inputs().size(); slot++) {
                            for (var possible : signature.values().inputs().get(slot).choices()) {
                                if (!normalizing.exactInputs[slot]) {
                                    AEKey template = possible.stack().what();
                                    registerTemplate(template);
                                    if (watched.add(template.getPrimaryKey()))
                                        watchers.computeIfAbsent(template.getPrimaryKey(), ignored -> new ArrayList<>()).add(pattern);
                                }
                                pending.add(possible.stack().what());
                            }
                        }
                        return false;
                    }
                    if (patterns != null) {
                        dependencies.put(key, List.copyOf(versions));
                        patterns = null;
                    }
                    if (pending.isEmpty()) {
                        // The last consumer has finished discovery. Its candidates
                        // are owned by potential; no later phase reads this overlay.
                        releaseFamilyScans();
                        phase = 5;
                        return false;
                    }
                    key = pending.removeFirst();
                    if (!seen.add(key)) return false;
                    if (seen.size() > 100_000) throw new PlanningBudget.Exhausted(PlanningBudget.Limit.GRAPH_LIMIT);
                    reserveCaptured(96);
                    Object family = key.getPrimaryKey();
                    if (flexible.contains(family) && !expandedFamilies.add(family)) return false;
                    searchedFamilies.computeIfAbsent(family, ignored -> new ArrayList<>()).add(key);
                    versions = new ArrayList<>();
                    patterns = sources(key).iterator();
                }
                case 5 -> {
                    if (freezing < captureOrder.size()) {
                        IPatternDetails pattern = captureOrder.get(freezing++);
                        CapturedPattern captured = captures.get(pattern).result();
                        Signature signature = capturedSignatures.get(pattern);
                        bounded |= captured.captureBounded();
                        recipeCount = Math.addExact(recipeCount, captured.structuralSize());
                        if (freezing > MAX_CAPTURE_STATES)
                            throw new PlanningBudget.Exhausted(PlanningBudget.Limit.GRAPH_LIMIT);
                        entries.add(new CapturedPatternCatalog.Entry(pattern, signature.values(), signature.priority(), captured));
                    } else {
                        phase = 2;
                        keys = templates.values().iterator();
                    }
                }
                case 2 -> {
                    // Cold coverage describes exactly the identities offered to slot
                    // validation. A cache hit checks its frozen stock and extra keys
                    // directly, without collecting and comparing another whole set.
                    if (fuzzyScan == null) fuzzyScan = new FuzzyScan(keys, hit ? discoveryInventory : null,
                            hit ? additionalDiscovery : potential, flexible, budget);
                    if (!fuzzyScan.step()) {
                        AEKey variant = fuzzyScan.key;
                        if (variant != null) {
                            if (!hit) fuzzy.add(variant);
                            else if (!structure.fuzzyKeys().contains(variant)) {
                                releaseFamilyScans();
                                resetBuild();
                            }
                        }
                        return false;
                    }
                    releaseFamilyScans();
                    if (!hit) {
                        // Ownership transfers here. This Capture never mutates
                        // these collections after graph discovery; later phases
                        // only validate their contents. Avoid rebuilding a large
                        // hash table in one unsliceable server-thread operation.
                        structure = new Structure(new CapturedPatternCatalog(entries, recipeCount, sourceIndex.changes), Collections.unmodifiableSet(seen),
                                Set.copyOf(templates.values()), Collections.unmodifiableSet(fuzzy), bounded,
                                Collections.unmodifiableMap(dependencies), revision);
                        published.add(structure.catalog());
                        if (bindingStart != bindingRevision) structure.catalog().invalidate();
                    } else if (structure.providerRevision() != revision) structure = new Structure(structure.catalog(),
                            structure.resources(), structure.inputTemplates(), structure.fuzzyKeys(), structure.boundedAlternatives(),
                            structure.dependencies(), revision);
                    keys = structure.resources().iterator();
                    phase = 3;
                    if (source != null) available = storage.getCachedInventory();
                }
                case 3 -> {
                    if (exactInventory != null) {
                        try {
                            if (!exactInventory.step()) return false;
                            stock.put(exactInventoryKey, exactInventory.amount());
                            if (exactInventory.unlimited()) {
                                emitted.add(exactInventoryKey);
                                // A generator has no finite stock to protect.
                                inventoryContext.reserveAvailable(storage.getInventory(), exactInventoryKey, 0, source);
                            } else if (!exactInventory.exact()) impreciseStock.add(exactInventoryKey);
                        } catch (RuntimeException | Error failure) {
                            exactInventory.close();
                            exactInventory = null;
                            throw failure;
                        }
                        exactInventory.close();
                        exactInventory = null;
                    }
                    // Amortize state-machine/phase bookkeeping over a bounded
                    // stock scan. World calls stay on the server thread; every
                    // key still checks cancellation and the shared tick deadline.
                    int scanned = 0;
                    while (keys.hasNext() && scanned < 32) {
                        if (scanned > 0) {
                            if (deadline != Long.MAX_VALUE && System.nanoTime() - deadline >= 0) return false;
                            budget.compilationCheck();
                        }
                        scanned++;
                        AEKey resource = keys.next();
                        if (source != null) {
                            boolean saturated = available.get(resource) == Long.MAX_VALUE;
                            // Cached counts may be stale or imprecise. Ask the live network for the full
                            // extractable quantity without moving items, even for a currently empty key.
                            long count = storage.getInventory().extract(resource, Long.MAX_VALUE, Actionable.SIMULATE, source);
                            // ORIGINAL orders publish ownership in the same
                            // server slice as the read. No captured finite stock
                            // can be consumed while the solver is using it.
                            count = inventoryContext.reserveAvailable(storage.getInventory(), resource, Math.max(0, count), source);
                            if (count > 0) stock.put(resource, count);
                            if (saturated || count == Long.MAX_VALUE) {
                                exactInventoryKey = resource;
                                exactInventory = new ExactInventoryRead(storage.getInventory(), resource, source, budget);
                            }
                        }
                        if (service.canEmitFor(resource)) {
                            emitted.add(resource);
                            providerEmitted.add(resource);
                        }
                        if (exactInventory != null) return false;
                    }
                    if (!keys.hasNext()) {
                        if (dataRevision != dataGeneration) throw new GraphSnapshotChanged("GRAPH_DATA_CHANGED_DURING_SNAPSHOT");
                        if (grid.getCraftingService() != service || grid.getStorageService() != storage || registry != service)
                            throw new GraphSnapshotChanged("GRAPH_NETWORK_CHANGED_DURING_SNAPSHOT");
                        long latest = ((GraphRequestTracker) service).gtlcore$graphPlanningGeneration();
                        if (revision != latest && unchangedSources(sourceIndex, revision, latest)) revision = latest;
                        if (!dependenciesValidated && revision != latest) {
                            // Check edits during validation, including previously empty buckets.
                            providerPasses++;
                            validationRevision = latest;
                            if (!flexible.isEmpty()) emitterCandidates = terminalCandidates();
                            validationIndex = ((GraphRequestTracker) service).gtlcore$patternSources();
                            if (validationIndex == null)
                                throw new GraphSnapshotChanged("GRAPH_PATTERN_CHANGED_DURING_SNAPSHOT");
                            phase = 7;
                            keys = structure.dependencies().keySet().iterator();
                            patterns = null;
                            return false;
                        }
                        // Quantities are request-local physical samples. Only a previously
                        // unseen input identity can make the captured recipe domain stale.
                        if (inventoryPasses == 0 && source != null && !flexible.isEmpty()) {
                            inventoryPasses++;
                            if (uncoveredHistory()) {
                                phase = 9;
                                // Never keep the mutable AE counter's iterator across ticks.
                                InventorySnapshot pinned = storage instanceof InventorySnapshotVersion ? checkedInventory :
                                        InventorySnapshot.copyOf(available);
                                fuzzyScan = new FuzzyScan(structure.inputTemplates().iterator(), pinned, null, flexible, budget);
                                return false;
                            }
                            if (checkedInventory != discoveryInventory) {
                                phase = 10;
                                return false;
                            }
                        }
                        if (structure.providerRevision() != revision) structure = new Structure(structure.catalog(), structure.resources(),
                                structure.inputTemplates(), structure.fuzzyKeys(), structure.boundedAlternatives(), structure.dependencies(), revision);
                        retainStructure();
                        // Phase 4 is terminal; no mutable owner escapes alongside
                        // these read-only views. Subsequent requests own new maps.
                        StorageReadCheck check = source != null && storage instanceof InventorySnapshotVersion versions ?
                                versions.gtlcore$physicalCheck() : StorageReadCheck.NONE;
                        result = new Snapshot(structure, PlanningInventory.exactSnapshot(stock), Collections.unmodifiableSet(emitted),
                                revision, hit, Set.copyOf(impreciseStock), new ReadSet(dataRevision, discoveryInventory, Collections.unmodifiableSet(flexible),
                                        source != null, source != null && ManualCraftingInventoryLock.hasReservations(storage.getInventory()),
                                        new WeakReference<>(storage), Collections.unmodifiableSet(providerEmitted),
                                        requiresProbe(check, structure, flexible, true),
                                        !flexible.isEmpty() && requiresProbe(check, structure, flexible, false)));
                        budget.note("snapshot_next", "cache_hit=" + hit + "; checked_keys=" + (source == null ? 0 : structure.resources().size()) +
                                "; covered_variants=" + structure.fuzzyKeys().size() + "; provider_passes=" + providerPasses +
                                "; inventory_passes=" + inventoryPasses + "; registry=" + revision);
                        phase = 4;
                    }
                }
                case 7 -> {
                    if (patterns != null && patterns.hasNext()) {
                        versions.add(signature(patterns.next()));
                        return false;
                    }
                    if (patterns != null) {
                        patterns = null;
                        if (!sameBucket(validationIndex, revision, validationRevision))
                            throw new GraphSnapshotChanged("GRAPH_PATTERN_CHANGED_DURING_SNAPSHOT: " + key);
                    }
                    if (keys.hasNext()) {
                        key = keys.next();
                        versions = new ArrayList<>();
                        patterns = sources(key, validationIndex).iterator();
                    } else {
                        phase = 8;
                        keys = structure.resources().iterator();
                    }
                }
                case 8 -> {
                    if (keys.hasNext()) {
                        AEKey resource = keys.next();
                        if (service.canEmitFor(resource) != providerEmitted.contains(resource))
                            throw new GraphSnapshotChanged("GRAPH_EMITTER_CHANGED_DURING_SNAPSHOT: " + resource);
                    } else {
                        // Close over the view we actually checked. If a provider
                        // changed during validation, take one closing read. A busy
                        // unrelated bucket must not require global quiescence.
                        // Never stamp the catalog with a newer unchecked epoch.
                        revision = validationRevision;
                        dependenciesValidated = providerPasses > 1;
                        phase = 3;
                    }
                }
                case 9 -> {
                    if (!fuzzyScan.step()) {
                        if (fuzzyScan.key != null) checkCoverage(fuzzyScan.key);
                        return false;
                    }
                    releaseFamilyScans();
                    phase = 10;
                }
                case 10 -> {
                    // Catch small late additions even during a full family scan.
                    // A compaction during that scan leaves the original watermark
                    // dirty for publication, without restarting physical sampling.
                    uncoveredHistory();
                    phase = 3;
                }
                default -> {
                    return true;
                }
            }
            return result != null;
        }

        private Iterator<AEKey> terminalCandidates() {
            return ((TerminalCraftables) service).gtlcore$emittableSnapshot().iterator();
        }

        private void reserveCaptured(long bytes) {
            budget.reserve(bytes);
            capturedBytes += bytes;
        }

        private void reserveTemporary(long bytes) {
            budget.reserve(bytes);
            transientBytes += bytes;
        }

        private void retainStructure() {
            if (ConfigHolder.INSTANCE.ae.ae2GraphCacheMemoryMiB <= 0) {
                clearRetention();
                return;
            }
            // Same-target captures can finish out of order. Only the latest
            // can publish, even if its entry has already been evicted.
            if (!writers.remove(roots, writer) || structure.catalog().stale()) return;
            cache.put(roots, structure);
            trimRetainedCaches();
            long weight = cache.values().stream().mapToLong(value -> value.resources().size() + value.catalog().size()).sum();
            // The newest alone may exceed the per-network weight target.
            while (cache.size() > 1 && (cache.size() > 32 || weight > 65_536)) {
                Structure removed = cache.remove(cache.keySet().iterator().next());
                weight -= removed.resources().size() + removed.catalog().size();
            }
        }

        private void close() {
            writers.remove(roots, writer);
            releaseFamilyScans();
            if (indexing != null) {
                indexing.close();
                indexing = null;
            }
            if (exactInventory != null) {
                exactInventory.close();
                exactInventory = null;
            }
            // Only the completed immutable snapshot survives the attempt.
            long release = transientBytes + (result == null ? capturedBytes : 0);
            transientBytes = capturedBytes = 0;
            if (release != 0) budget.release(release);
        }

        private void releaseFamilyScans() {
            if (inventoryFamilies != null) {
                inventoryFamilies.release(budget::release);
                inventoryFamilies = null;
            }
            if (fuzzyScan != null) {
                fuzzyScan.close();
                fuzzyScan = null;
            }
        }

        private void checkCoverage(AEKey candidate) {
            if (flexible.contains(candidate.getPrimaryKey()) && !structure.fuzzyKeys().contains(candidate))
                throw new GraphSnapshotChanged("GRAPH_NEW_INPUT_VARIANT");
        }

        /** Check short deltas directly. A compacted or long history needs one scoped family scan. */
        private boolean uncoveredHistory() {
            available = storage.getCachedInventory();
            if (!(storage instanceof InventorySnapshotVersion versions)) return true;
            InventorySnapshot previous = checkedInventory;
            checkedInventory = versions.gtlcore$inventorySnapshot();
            return checkedInventory.mayHaveChangesSince(previous, changed -> {
                if (flexible.contains(changed.getPrimaryKey()) && !structure.fuzzyKeys().contains(changed) &&
                        available.get(changed) > 0)
                    checkCoverage(changed);
                return false;
            });
        }

        private boolean prepareSources() {
            if (dataRevision != dataGeneration) throw new GraphSnapshotChanged("GRAPH_DATA_CHANGED_DURING_SNAPSHOT");
            // Pin the request's immutable registry view. Looking up a fresh view
            // every step couples unrelated provider edits to this request.
            if (sourceIndex != null) return true;
            var registered = ((GraphRequestTracker) service).gtlcore$patternSources();
            if (registered != null) {
                sourceIndex = registered;
                return true;
            }
            long latest = ((GraphRequestTracker) service).gtlcore$graphProviderGeneration();
            if (byproducts != null && byproductRevision == latest && ConfigHolder.INSTANCE.ae.ae2GraphCacheMemoryMiB > 0) {
                sourceIndex = byproducts;
                if (indexing != null) indexing.close();
                indexing = null;
                return true;
            }
            // Provider updates may occur between tick slices. Discard the
            // partial index before touching its live registry iterator again.
            if (indexing == null || indexingRevision != latest) {
                if (indexing != null) indexing.close();
                indexingRevision = latest;
                indexing = new ByproductPatternIndex.Build(((GraphRequestTracker) service).gtlcore$registeredGraphPatterns());
            }
            if (!indexing.step(budget)) return false;
            sourceIndex = indexing.result();
            if (writers.get(roots) == writer && ConfigHolder.INSTANCE.ae.ae2GraphCacheMemoryMiB > 0) {
                byproducts = sourceIndex;
                byproductRevision = latest;
            }
            // Keep the index charged until this attempt stops using it.
            return true;
        }

        private List<IPatternDetails> sources(AEKey resource) {
            return sources(resource, sourceIndex);
        }

        private List<IPatternDetails> sources(AEKey resource, ByproductPatternIndex index) {
            var primary = service.getCraftingFor(resource);
            if (flexible.contains(resource.getPrimaryKey()))
                return index.fuzzySources(resource, primary, roots.discoverByproducts());
            return roots.discoverByproducts() ? index.sources(resource, primary) : index.primarySources(resource, primary);
        }

        /** Only flexible slots need identities from the network. Exact inputs use physical reads directly. */
        private boolean prepareFamilies() {
            if (!discoveryStarted) {
                discoveryStarted = true;
                additionalCandidates = additionalDiscovery.iterator();
            }
            if (additionalCandidates != null && additionalCandidates.hasNext()) {
                offerPotential(additionalCandidates.next().getKey());
                return false;
            }
            additionalCandidates = null;
            if (activeTemplate == null && pendingFamilies.isEmpty()) return true;
            if (inventoryFamilies == null) inventoryFamilies = discoveryInventory.families();
            if (!inventoryFamilies.prepare(budget::reserve)) return false;
            if (activeTemplate == null) {
                activeTemplate = pendingFamilies.removeFirst();
                inventoryFamilies.begin(activeTemplate);
                familyProducers = sourceIndex.familyCandidates(activeTemplate, roots.discoverByproducts());
            }
            if (familyProducers.hasNext()) {
                IPatternDetails pattern = familyProducers.next();
                if (pattern.getOutputs().length > 256) throw new PlanningBudget.Exhausted(PlanningBudget.Limit.GRAPH_LIMIT);
                if (!roots.discoverByproducts()) offerPotential(pattern.getPrimaryOutput().what());
                else {
                    for (var output : pattern.getOutputs())
                        if (output.amount() > 0 && activeTemplate.getPrimaryKey().equals(output.what().getPrimaryKey()))
                            offerPotential(output.what());
                }
                return false;
            }
            if (!inventoryFamilies.step((identity, count) -> offerPotential(identity))) return false;
            activeTemplate = null;
            return pendingFamilies.isEmpty();
        }

        private void offerPotential(AEKey key) {
            if (potential.get(key) > 0) return;
            // Only reachable resources and admitted slot candidates consume graph limits.
            reserveTemporary(96);
            potentialCount++;
            potential.add(key, 1);
            for (IPatternDetails pattern : watchers.getOrDefault(key.getPrimaryKey(), List.of())) {
                if (captures.get(pattern).offer(key) && queuedCaptures.add(pattern)) recaptures.addLast(pattern);
            }
        }

        private void registerTemplate(AEKey key) {
            Object family = key.getPrimaryKey();
            templates.putIfAbsent(family, key);
            if (!flexible.add(family)) return;
            pendingFamilies.addLast(key);
            if (!emittersScanned && emitterCandidates == null) emitterCandidates = terminalCandidates();
            // A family first encountered as an exact root must be revisited once
            // a flexible consumer makes its other producer variants relevant.
            for (AEKey previous : searchedFamilies.getOrDefault(family, List.of())) {
                dependencies.remove(previous);
                seen.remove(previous);
                pending.addLast(previous);
            }
        }

        private Signature signature(IPatternDetails pattern) {
            if (pattern.getInputs().length > 256 || pattern.getOutputs().length > 256)
                throw new PlanningBudget.Exhausted(PlanningBudget.Limit.GRAPH_LIMIT);
            int priority = Integer.MIN_VALUE;
            for (var provider : service.getProviders(pattern)) priority = Math.max(priority, provider.getPatternPriority());
            return new Signature(PatternFingerprint.capture(pattern), priority);
        }

        private void resetBuild() {
            hit = false;
            structure = null;
            phase = 1;
            patterns = null;
            fuzzy.clear();
            flexible.clear();
            expandedFamilies.clear();
            searchedFamilies.clear();
            pending.add(roots.target());
            pending.addAll(roots.recovery());
        }

        public Snapshot result() {
            if (result == null) throw new IllegalStateException("Snapshot incomplete");
            return result;
        }

        String progress() {
            String stage = switch (phase) {
                case 0 -> "cached_dependencies";
                case 1 -> "candidate_discovery";
                case 2 -> "fuzzy_inventory";
                case 3 -> "physical_inventory";
                case 4 -> "complete";
                case 5 -> "freeze_patterns";
                case 7 -> "validate_dependencies";
                case 8 -> "validate_emitters";
                case 9 -> "validate_families";
                case 10 -> "validate_counts";
                default -> "unknown";
            };
            return "target=" + roots.target() + "; stage=" + stage + "; patterns=" + captureOrder.size() +
                    "; dependencies=" + (structure == null ? dependencies.size() : structure.dependencies().size()) +
                    "; stock_keys=" + stock.size() + "; candidates=" + potentialCount +
                    "; registry=" + revision + "; current_registry=" + ((GraphRequestTracker) service).gtlcore$graphPlanningGeneration();
        }
    }

    /**
     * One representative per primary key. Both the inventory and the private
     * discovery counter (if any) are frozen for the duration of this scan.
     */
    static final class FuzzyScan implements AutoCloseable {

        private final Iterator<AEKey> templates;
        private final InventorySnapshot.Families families;
        private final KeyCounter candidates;
        private final PlanningBudget budget;
        private Iterator<? extends it.unimi.dsi.fastutil.objects.Object2LongMap.Entry<AEKey>> entries;
        private boolean readingStock;
        AEKey key;

        FuzzyScan(Iterator<AEKey> templates, InventorySnapshot inventory, KeyCounter candidates,
                  Set<Object> flexible, PlanningBudget budget) {
            this.templates = templates;
            this.families = inventory == null ? null : inventory.families(flexible::contains);
            this.candidates = candidates;
            this.budget = budget;
        }

        @Override
        public void close() {
            if (families != null) families.release(budget::release);
        }

        /** At most one update, identity or bucket transition per capture step. */
        boolean step() {
            key = null;
            if (readingStock) {
                if (families.step((identity, count) -> key = identity)) readingStock = false;
                return false;
            }
            if (entries != null && entries.hasNext()) {
                var entry = entries.next();
                if (entry.getLongValue() > 0) key = entry.getKey();
                return false;
            }
            if (!templates.hasNext()) return true;
            if (families != null && !families.prepare(budget::reserve)) return false;
            AEKey template = templates.next();
            if (families != null) {
                families.begin(template);
                readingStock = true;
            }
            if (candidates != null) entries = candidates.findFuzzy(template, FuzzyMode.IGNORE_ALL).iterator();
            return false;
        }
    }

    static final class CandidateCapture {

        final IPatternDetails pattern;
        final PatternFingerprint.Values values;
        final KeyCounter available;
        final Level level;
        final PlanningBudget budget;
        private final LongConsumer capture, temporary;
        final IPatternDetails.IInput[] inputs;
        final boolean[] exactInputs;
        final InputDomain[] domains;
        final Deque<AEKey> dependencies = new ArrayDeque<>(), returns = new ArrayDeque<>();
        final CapturedRecipe.InputMode mode;
        int inputSlot;
        boolean bounded, done;
        CapturedPattern result;

        CandidateCapture(IPatternDetails pattern, PatternFingerprint.Values values, KeyCounter available, Level level, PlanningBudget budget) {
            this(pattern, values, available, level, budget, budget::reserve, budget::reserve);
        }

        private CandidateCapture(IPatternDetails pattern, PatternFingerprint.Values values, KeyCounter available, Level level,
                                 PlanningBudget budget, LongConsumer capture, LongConsumer temporary) {
            this.pattern = pattern;
            this.values = values;
            this.available = available;
            this.level = level;
            this.budget = budget;
            this.capture = capture;
            this.temporary = temporary;
            inputs = pattern.getInputs();
            if (inputs.length > 256 || values.outputs().size() > 256) throw new PlanningBudget.Exhausted(PlanningBudget.Limit.GRAPH_LIMIT);
            capture.accept(96L + 40L * (inputs.length + values.outputs().size()));
            exactInputs = new boolean[inputs.length];
            domains = new InputDomain[inputs.length];
            for (int slot = 0; slot < inputs.length; slot++)
                exactInputs[slot] = inputs[slot].getClass().getName().equals("appeng.crafting.pattern.AEProcessingPattern$Input");
            mode = independentExternal(pattern) ? CapturedRecipe.InputMode.MIXED : CapturedRecipe.InputMode.LEGACY;
        }

        private static boolean independentExternal(IPatternDetails pattern) {
            if (!pattern.supportsPushInputsToExternalInventory()) return false;
            try {
                return pattern.getClass().getMethod("pushInputsToExternalInventory", KeyCounter[].class,
                        IPatternDetails.PatternInputSink.class).getDeclaringClass() == IPatternDetails.class;
            } catch (ReflectiveOperationException e) {
                return false;
            }
        }

        /** Add a newly discovered physical key to relevant domains, never to stock. */
        boolean offer(AEKey key) {
            boolean changed = false;
            for (int slot = 0; slot < domains.length; slot++) {
                InputDomain domain = domains[slot];
                if (domain != null && !exactInputs[slot]) changed |= domain.offer(key);
            }
            if (changed) {
                inputSlot = 0;
                done = false;
                result = null;
            }
            return changed;
        }

        boolean step() {
            budget.compilationCheck();
            if (done) return true;
            if (inputSlot == inputs.length) {
                done = true;
                return true;
            }
            InputDomain domain = domains[inputSlot];
            if (domain == null) domains[inputSlot] = domain = new InputDomain(inputSlot);
            if (domain.step()) inputSlot++;
            return false;
        }

        CapturedPattern result() {
            if (!done) throw new IllegalStateException("Candidate capture incomplete");
            if (result == null) {
                List<CapturedPattern.Input> captured = new ArrayList<>();
                Map<Integer, Map<AEKey, StateReturn<AEKey>>> additionalReturns = null;
                for (int slot = 0; slot < domains.length; slot++) {
                    InputDomain domain = domains[slot];
                    captured.add(new CapturedPattern.Input(values.inputs().get(slot).multiplier(),
                            new ArrayList<>(domain.candidates.values()), mode));
                    if (domain.additionalReturns != null) {
                        if (additionalReturns == null) additionalReturns = new HashMap<>();
                        additionalReturns.put(slot, Map.copyOf(domain.additionalReturns));
                    }
                }
                result = new CapturedPattern(captured, values.outputs(), values.external(), bounded,
                        additionalReturns == null ? Map.of() : additionalReturns);
            }
            return result;
        }

        final class InputDomain {

            final int slot;
            final IPatternDetails.IInput input;
            final Map<Object, GenericStack> families = new LinkedHashMap<>();
            final Map<AEKey, PatternFingerprint.Choice> declared = new HashMap<>();
            // Allocated only for declarations with conflicting unit weights.
            Set<Object> ambiguousFamilies;
            Set<AEKey> ambiguousKeys;
            final Set<AEKey> offered = new HashSet<>();
            final Deque<GenericStack> pending = new ArrayDeque<>();
            final Map<AEKey, CapturedPattern.Candidate> candidates = new LinkedHashMap<>();
            Map<AEKey, StateReturn<AEKey>> additionalReturns;
            final Iterator<PatternFingerprint.Choice> choices;
            Iterator<GenericStack> templates;
            Iterator<? extends it.unimi.dsi.fastutil.objects.Object2LongMap.Entry<AEKey>> fuzzy;
            GenericStack template;
            boolean seeded;

            InputDomain(int slot) {
                this.slot = slot;
                input = inputs[slot];
                choices = values.inputs().get(slot).choices().iterator();
            }

            boolean offer(AEKey key) {
                if (ambiguousFamilies != null && ambiguousFamilies.contains(key.getPrimaryKey())) return false;
                GenericStack family = families.get(key.getPrimaryKey());
                return family != null && enqueue(new GenericStack(key, family.amount()));
            }

            private boolean enqueue(GenericStack stack) {
                if (offered.contains(stack.what())) return false;
                if (offered.size() >= MAX_CAPTURE_STATES)
                    throw new PlanningBudget.Exhausted(PlanningBudget.Limit.GRAPH_LIMIT, "incomplete_input_candidates");
                temporary.accept(96);
                offered.add(stack.what());
                pending.addLast(stack);
                return true;
            }

            boolean step() {
                // Native processing inputs have exactly one identity and no
                // implicit remainder. Preserve their allocation-light path.
                if (!seeded && exactInputs[slot] && values.inputs().get(slot).choices().size() == 1) {
                    seeded = true;
                    var choice = values.inputs().get(slot).choices().get(0);
                    capture(choice.stack(), choice);
                    return true;
                }
                if (!seeded) {
                    if (choices.hasNext()) {
                        var choice = choices.next();
                        var key = choice.stack().what();
                        var prior = declared.putIfAbsent(key, choice);
                        if (prior != null && prior.stack().amount() != choice.stack().amount()) {
                            if (ambiguousKeys == null) ambiguousKeys = new HashSet<>();
                            ambiguousKeys.add(key);
                            bounded = true;
                        }
                        GenericStack previous = families.putIfAbsent(key.getPrimaryKey(), choice.stack());
                        // A third, undeclared variant cannot inherit a weight
                        // from the first of two differently weighted templates.
                        if (previous != null && previous.amount() != choice.stack().amount() && !exactInputs[slot]) {
                            if (ambiguousFamilies == null) ambiguousFamilies = new HashSet<>();
                            ambiguousFamilies.add(key.getPrimaryKey());
                            bounded = true;
                        }
                        enqueue(choice.stack());
                        return false;
                    }
                    if (!exactInputs[slot]) {
                        if (fuzzy != null && fuzzy.hasNext()) {
                            var entry = fuzzy.next();
                            if (entry.getLongValue() > 0) enqueue(new GenericStack(entry.getKey(), template.amount()));
                            return false;
                        }
                        fuzzy = null;
                        if (templates == null) templates = families.values().iterator();
                        if (templates.hasNext()) {
                            template = templates.next();
                            if (ambiguousFamilies != null && ambiguousFamilies.contains(template.what().getPrimaryKey()))
                                return false;
                            fuzzy = available.findFuzzy(template.what(), FuzzyMode.IGNORE_ALL).iterator();
                            return false;
                        }
                    }
                    seeded = true;
                }
                if (pending.isEmpty()) return true;
                GenericStack candidate = pending.removeFirst();
                if (ambiguousKeys != null && ambiguousKeys.contains(candidate.what())) return false;
                // An output discovery can offer this key before the slot's
                // own declaration is read. Never let a template override it.
                var declaration = declared.get(candidate.what());
                if (declaration != null) candidate = declaration.stack();
                else if (ambiguousFamilies != null && ambiguousFamilies.contains(candidate.what().getPrimaryKey()))
                    return false;
                capture(candidate, declaration);
                return false;
            }

            private void capture(GenericStack candidate, PatternFingerprint.Choice declaration) {
                if (!input.isValid(candidate.what(), level)) return;
                GtlStateReturns.Capture returned = declaration == null ? GtlStateReturns.capture(pattern, input, candidate.what()) :
                        new GtlStateReturns.Capture(declaration.contract(), declaration.remaining(), !declaration.contract().deterministic());
                if (!returned.contract().complete()) throw new PlanningFailure(GraphPlan.Result.UNSUPPORTED_PATTERN_SEMANTICS,
                        "input_return_contract_incomplete; slot=" + slot + "; semantics=" + returned.contract().semantics());
                bounded |= returned.uncertain();
                if (values.external() && mode == CapturedRecipe.InputMode.LEGACY &&
                        values.inputs().get(slot).multiplier() > 1 && candidates.size() > 0)
                    bounded = true;
                capture.accept(64);
                // Declared contracts live in the fingerprint. An accepted
                // fuzzy key can have a different tool rule and outcomes not
                // represented by its nominal one-use return.
                if (declaration == null && !GtlStateReturns.STATIC.equals(returned.contract().semantics())) {
                    capture.accept(128L + 112L * returned.contract().outcomes().size());
                    if (additionalReturns == null) additionalReturns = new HashMap<>();
                    additionalReturns.put(candidate.what(), returned.contract());
                }
                var stateFamily = GtlStateReturns.family(pattern, input, candidate.what());
                candidates.put(candidate.what(), new CapturedPattern.Candidate(candidate, returned.nominal(),
                        values.external() && GtlDispatchPolicy.configuration(candidate.what()),
                        values.external() && GtlDispatchPolicy.reusable(candidate.what()), stateFamily));
                dependencies.addLast(candidate.what());
                boolean tool = !exactInputs[slot] && candidate.what() instanceof AEItemKey item && item.getItem() instanceof IGTTool;
                // Tool durability/charge is a symbolic capacity domain. Do not
                // enumerate thousands or billions of unused future tool states.
                if (tool) {
                    if (stateFamily == null && returned.nominal() != null && !returned.nominal().equals(candidate.what())) bounded = true;
                } else for (AEKey successor : returned.contract().successors()) {
                    returns.addLast(successor);
                    if (!exactInputs[slot]) offer(successor);
                }
            }
        }
    }

    public record Structure(CapturedPatternCatalog catalog, Set<AEKey> resources,
                            Set<AEKey> inputTemplates, Set<AEKey> fuzzyKeys, boolean boundedAlternatives,
                            Map<AEKey, List<Signature>> dependencies, long providerRevision) {

        boolean coversFuzzyKeys(Set<AEKey> current) {
            // These keys describe captured input alternatives, not current
            // quantities. A vanished alternative remains a valid recipe with
            // zero stock; retaining it also covers its later return. Never
            // shrink this coverage on a cache hit. A genuinely new key must
            // still recapture its validity, remainder and producer dependencies.
            return fuzzyKeys.containsAll(current);
        }
    }

    private static boolean relevant(AEKey key, Structure structure, Set<Object> families, boolean quantities) {
        return (quantities && structure.resources().contains(key)) ||
                (families.contains(key.getPrimaryKey()) && !structure.fuzzyKeys().contains(key));
    }

    private static boolean requiresProbe(StorageReadCheck check, Structure structure, Set<Object> families, boolean quantities) {
        if (check.incomplete() || check.keys().size() > 512) return true;
        for (AEKey key : check.keys()) if (relevant(key, structure, families, quantities)) return true;
        return false;
    }

    /** Server-side validity evidence for this request only. Never stored with a reusable structure. */
    public record ReadSet(long data, InventorySnapshot inventory, Set<Object> families,
                          boolean physical, boolean reserved, WeakReference<IStorageService> storage,
                          Set<AEKey> providerEmitted, boolean requiresProbe, boolean requiresSourceProbe) {

        public ReadSet(long data, InventorySnapshot inventory, Set<Object> families, boolean physical, boolean reserved) {
            this(data, inventory, families, physical, reserved, null, Set.of(), false, false);
        }
    }

    public record Snapshot(Structure structure, Map<AEKey, Long> stock, Set<AEKey> emitable, long epoch, boolean cacheHit,
                           Set<AEKey> impreciseStock, ReadSet readSet) {

        public Snapshot(Structure structure, Map<AEKey, Long> stock, Set<AEKey> emitable, long epoch, boolean cacheHit,
                        Set<AEKey> impreciseStock) {
            this(structure, stock, emitable, epoch, cacheHit, impreciseStock, null);
        }

        /** A storage generator is not evidence of an AE emitter. */
        public Set<AEKey> providerEmitted() {
            return readSet == null ? Set.of() : readSet.providerEmitted();
        }

        /** Only the server thread may compare world versions. New sources include formerly empty buckets. */
        boolean needsReview(IGrid grid, CraftingService service) {
            return needsReview(grid, service, true);
        }

        /** A conditional bill can outlive a quantity change, but not a new input domain. */
        boolean sourcesNeedReview(IGrid grid, CraftingService service) {
            return needsReview(grid, service, false);
        }

        private boolean needsReview(IGrid grid, CraftingService service, boolean quantities) {
            // Binding invalidation alone need not increment the provider revision.
            if (structure.catalog().stale()) return true;
            if (readSet == null) return false;
            if (readSet.data() != dataGeneration || grid.getCraftingService() != service) return true;
            var tracker = (GraphRequestTracker) service;
            long current = tracker.gtlcore$graphPlanningGeneration();
            if (structure.catalog().registry() != null) {
                var index = tracker.gtlcore$patternSources();
                if (index == null || index.changes != structure.catalog().registry() ||
                        (epoch != current && index.changes.mayAffect(epoch, current, structure.resources(), readSet.families())))
                    return true;
            } else if (current != epoch) return true;
            if (!readSet.physical() || (!quantities && readSet.families().isEmpty())) return false;
            IStorageService storage = grid.getStorageService();
            if (readSet.storage() != null && readSet.storage().get() != storage) return true;
            if (!(storage instanceof InventorySnapshotVersion versions)) return true;
            if (quantities && (readSet.reserved() || !impreciseStock.isEmpty() ||
                    ManualCraftingInventoryLock.hasReservations(storage.getInventory())))
                return true;
            if ((quantities ? readSet.requiresProbe() : readSet.requiresSourceProbe()) ||
                    requiresProbe(versions.gtlcore$physicalCheck(), structure, readSet.families(), quantities))
                return true;
            return versions.gtlcore$inventorySnapshot().mayHaveChangesSince(readSet.inventory(),
                    key -> relevant(key, structure, readSet.families(), quantities));
        }

        boolean sameSources(Snapshot other) {
            if (!emitable.equals(other.emitable) || !providerEmitted().equals(other.providerEmitted())) return false;
            // Generation and registry identity trigger a fresh observation.
            // Once both have been captured, compare the actual domains.
            return structure.boundedAlternatives() == other.structure.boundedAlternatives() &&
                    structure.resources().equals(other.structure.resources()) &&
                    structure.catalog().sameSources(other.structure.catalog());
        }

        /** A previously unfunded alternative can become usable even if its key was already present. */
        boolean affectsPreview(Snapshot other, GraphPlan<AEKey> plan) {
            if (plan == null || plan.result() == GraphPlan.Result.INFEASIBLE) return !sameStock(other);
            if (gainedSupply(other)) return true;
            for (var input : plan.initialExact().entrySet()) {
                AEKey key = input.getKey();
                if (emitable.contains(key)) continue;
                var need = input.getValue();
                if (!PlanningInventory.exactAmount(stock, key).min(need)
                        .equals(PlanningInventory.exactAmount(other.stock, key).min(need)))
                    return true;
                if (plan.missingExact().containsKey(key) &&
                        impreciseStock.contains(key) != other.impreciseStock.contains(key))
                    return true;
            }
            return false;
        }

        private boolean gainedSupply(Snapshot other) {
            for (var entry : other.stock.entrySet()) {
                AEKey key = entry.getKey();
                long before = stock.getOrDefault(key, 0L), after = entry.getValue();
                if (after < before || (after == before && after != Long.MAX_VALUE)) continue;
                // Two routes may share a material but require different amounts.
                // Even a fully funded slot in this bill can unlock the other route.
                if (!structure.resources().contains(key) || emitable.contains(key)) continue;
                // Equal saturated long views can still hide a real quantity increase.
                if (after > before || PlanningInventory.exactAmount(other.stock, key)
                        .compareTo(PlanningInventory.exactAmount(stock, key)) > 0)
                    return true;
            }
            return false;
        }

        boolean sameStock(Snapshot other) {
            if (!impreciseStock.equals(other.impreciseStock) || !stock.equals(other.stock)) return false;
            if (!PlanningInventory.hasWideAmounts(stock) && !PlanningInventory.hasWideAmounts(other.stock)) return true;
            for (AEKey key : stock.keySet()) {
                if (!PlanningInventory.exactAmount(stock, key).equals(PlanningInventory.exactAmount(other.stock, key)))
                    return false;
            }
            return true;
        }

        public Snapshot(Structure structure, Map<AEKey, Long> stock, Set<AEKey> emitable, long epoch, boolean cacheHit) {
            this(structure, stock, emitable, epoch, cacheHit, Set.of());
        }
    }
}
