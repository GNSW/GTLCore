package org.gtlcore.gtlcore.integration.ae2.graph;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEKey;
import org.cgse.core.CapturedCatalog;
import org.cgse.core.GraphCompiler;
import org.cgse.core.GraphRecipe;
import org.cgse.core.PlanningBudget;
import org.cgse.core.PlanningScheduler;
import org.cgse.core.PreparedCatalog;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Frozen pattern values. Handles stay opaque: no provider, world or pattern callbacks. */
public final class CapturedPatternCatalog {

    public record Recipe(List<GraphRecipe.Slot<AEKey>> slots, Map<AEKey, Long> outputs) {

        public Recipe {
            slots = List.copyOf(slots);
            outputs = Collections.unmodifiableMap(new LinkedHashMap<>(outputs));
        }

        GraphRecipe<AEKey> encode(String binding, PatternFingerprint.Context fingerprints) {
            StringBuilder identity = new StringBuilder(binding);
            for (var slot : slots) identity.append('|').append(slot.inputSlot()).append(':')
                    .append(fingerprints.key(slot.key())).append(':').append(slot.amount());
            return new GraphRecipe<>(fingerprints.hash(identity.toString()), binding, slots, outputs);
        }
    }

    public record Entry(IPatternDetails handle, PatternFingerprint.Values values, int priority, CapturedPattern pattern) {}

    /** NEXT keeps multi-choice sources symbolic. A concrete index is only needed for singleton catalogs. */
    public record Prepared(GraphCompiler<AEKey> compiler, Map<String, IPatternDetails> bindings,
                           CapturedCatalog<AEKey> candidates) {}

    private volatile List<Entry> entries;
    private final int size;
    private volatile Prepared prepared;
    private volatile boolean invalidated;
    private volatile long retainedBytes;
    private long lastAccess = System.nanoTime();

    public CapturedPatternCatalog(List<Entry> entries, int size) {
        this.entries = List.copyOf(entries);
        this.size = size;
        retainedBytes = 256L * (size + (long) entries.size());
    }

    public int size() {
        return size;
    }

    public boolean mayContainBinding(String binding) {
        Prepared current = prepared;
        return current == null || current.bindings().containsKey(binding);
    }

    void invalidate() {
        invalidated = true;
    }

    void checkValid() {
        if (invalidated) throw new GraphSnapshotChanged("GRAPH_BINDING_INVALIDATED_DURING_SNAPSHOT");
    }

    public Build build(PlanningBudget budget) {
        return new Build(budget);
    }

    long retainedBytes() {
        return retainedBytes;
    }

    long lastAccess() {
        return lastAccess;
    }

    void touch() {
        lastAccess = System.nanoTime();
    }

    /** Worker-side accounting; server eviction only reads the published estimate. */
    void refreshRetainedBytes() {
        Prepared current = prepared;
        if (current == null) return;
        long bytes = 256L * (size + (long) current.bindings().size());
        if (current.compiler() != null) bytes += current.compiler().cacheMetrics().estimatedBytes();
        if (current.candidates() != null) {
            bytes += current.candidates().retainedCacheBytes();
        }
        retainedBytes = bytes;
    }

    public final class Build implements PlanningScheduler.Work<Prepared> {

        private final PlanningBudget budget;
        private final List<Entry> capturedEntries;
        private final PatternFingerprint.Context fingerprints = new PatternFingerprint.Context();
        private final Map<String, IPatternDetails> bindings = new LinkedHashMap<>();
        private final Map<String, Integer> priorities = new HashMap<>();
        private final Set<String> seen = new HashSet<>();
        private final List<GraphRecipe<AEKey>> recipes = new ArrayList<>();
        private final List<CapturedCatalog.Entry<AEKey>> domains = new ArrayList<>();
        private final Set<String> domainBindings = new HashSet<>();
        private boolean domainRequired;
        private int cursor, singleton;
        private String binding;
        private CapturedPattern.Expansion variants;
        private CompletableFuture<List<List<Encoded>>> parallel;
        private Iterator<List<Encoded>> batches;
        private Iterator<Encoded> encoded;
        private Iterator<GraphRecipe<AEKey>> merging;
        private long parallelActiveNanos;
        private int parallelBatches;
        private PreparedCatalog<AEKey>.Build indexing;
        private Prepared result;

        private Build(PlanningBudget budget) {
            this.budget = budget;
            capturedEntries = entries;
        }

        @Override
        public boolean advance(PlanningScheduler.Slice slice) {
            checkValid();
            if (prepared != null) {
                result = prepared;
                return true;
            }
            budget.phase(PlanningBudget.Phase.BUILD);
            while (indexing == null && slice.nextCompilation()) {
                budget.compilationCheck();
                if (budget.nextEnabled()) {
                    if (cursor < capturedEntries.size()) {
                        Entry entry = capturedEntries.get(cursor++);
                        binding = fingerprints.of(entry.values());
                        bindings.putIfAbsent(binding, entry.handle());
                        priorities.put(binding, entry.priority());
                        domain(entry, binding);
                        domainRequired |= entry.pattern().size() != 1;
                    } else if (domainRequired) {
                        // No expansion on either the collector or its parallel workers.
                        // The planner sees the exact candidate domain, including empty slots.
                        return publish(null);
                    } else if (singleton < domains.size()) {
                        // Preserve the reusable index and plan-refresh path for exact catalogs.
                        var entry = domains.get(singleton++);
                        try (var input = entry.recipe().domain(budget)) {
                            var resolved = input.next();
                            recipes.add(new Recipe(resolved.slots(), resolved.outputs()).encode(entry.binding(), fingerprints));
                        }
                    } else indexing = new PreparedCatalog<>(recipes, priorities).build(budget);
                    continue;
                } else if (parallel != null) {
                    if (!parallel.isDone()) return false;
                    batches = parallel.join().iterator();
                    parallel = null;
                }
                if (merging != null && merging.hasNext()) {
                    GraphRecipe<AEKey> recipe = merging.next();
                    if (seen.add(recipe.id())) recipes.add(recipe);
                } else if (encoded != null && encoded.hasNext()) {
                    Encoded entry = encoded.next();
                    bindings.putIfAbsent(entry.binding(), entry.entry().handle());
                    priorities.put(entry.binding(), entry.entry().priority());
                    domain(entry.entry(), entry.binding());
                    merging = entry.recipes().iterator();
                    parallelActiveNanos += entry.nanos();
                } else if (batches != null && batches.hasNext()) encoded = batches.next().iterator();
                else if (variants != null && variants.hasNext()) {
                    GraphRecipe<AEKey> recipe = variants.next().encode(binding, fingerprints);
                    if (seen.add(recipe.id())) recipes.add(recipe);
                } else if (cursor < capturedEntries.size()) {
                    if (size >= 512 && slice.parallelism() > 1) {
                        List<Supplier<List<Encoded>>> partitions = new ArrayList<>();
                        // Bounded waves, never a task for every pattern. Workers
                        // own their hash contexts and buffers; only this ordered
                        // continuation changes bindings, priorities and indexes.
                        for (int part = 0; part < slice.parallelism() && cursor < capturedEntries.size(); part++) {
                            int start = cursor, count = 0;
                            while (cursor < capturedEntries.size() && cursor - start < 64) {
                                int next = capturedEntries.get(cursor).pattern().size();
                                if (cursor > start && count + next > 256) break;
                                count += next;
                                cursor++;
                            }
                            int end = cursor;
                            partitions.add(() -> encode(start, end));
                        }
                        parallelBatches += partitions.size();
                        parallel = slice.fork(partitions);
                        return false;
                    }
                    Entry entry = capturedEntries.get(cursor++);
                    binding = fingerprints.of(entry.values());
                    bindings.putIfAbsent(binding, entry.handle());
                    priorities.put(binding, entry.priority());
                    domain(entry, binding);
                    variants = entry.pattern().expand(budget);
                } else indexing = new PreparedCatalog<>(recipes, priorities).build(budget);
            }
            if (indexing == null || !indexing.advance(slice)) return false;
            return publish(indexing.result());
        }

        private boolean publish(GraphCompiler<AEKey> compiler) {
            // Full captured inputs survive preparation when a concrete window is
            // incomplete; ordinary exact catalogs keep their established warm path.
            domains.sort(Comparator.comparingInt((CapturedCatalog.Entry<AEKey> entry) -> priorities.getOrDefault(entry.binding(), 0)).reversed());
            Prepared complete = new Prepared(compiler, Collections.unmodifiableMap(new LinkedHashMap<>(bindings)),
                    domainRequired ? new CapturedCatalog<>(domains, true) : null);
            synchronized (CapturedPatternCatalog.this) {
                if (prepared == null) {
                    prepared = complete;
                    // The compiled recipes now own their values. Do not retain a
                    // second set of variant maps for the lifetime of this cache.
                    // Active builders keep their own immutable list reference.
                    entries = List.of();
                }
                result = prepared;
            }
            return true;
        }

        private void domain(Entry entry, String binding) {
            if (domainBindings.add(binding)) domains.add(new CapturedCatalog.Entry<>(binding, binding, entry.pattern().core()));
            domainRequired |= entry.pattern().bounded();
        }

        private List<Encoded> encode(int start, int end) {
            var context = new PatternFingerprint.Context();
            List<Encoded> result = new ArrayList<>(end - start);
            for (int index = start; index < end; index++) {
                budget.compilationCheck();
                long began = System.nanoTime();
                Entry entry = capturedEntries.get(index);
                String binding = context.of(entry.values());
                List<GraphRecipe<AEKey>> expanded = new ArrayList<>(entry.pattern().size());
                var expansion = entry.pattern().expand(budget);
                while (expansion.hasNext()) expanded.add(expansion.next().encode(binding, context));
                result.add(new Encoded(entry, binding, expanded, System.nanoTime() - began));
            }
            return result;
        }

        @Override
        public CompletableFuture<?> waitingFor() {
            return parallel;
        }

        public long parallelActiveNanos() {
            return parallelActiveNanos;
        }

        public int parallelBatches() {
            return parallelBatches;
        }

        @Override
        public Prepared result() {
            if (result == null) throw new IllegalStateException("Captured catalog preparation incomplete");
            return result;
        }
    }

    private record Encoded(Entry entry, String binding, List<GraphRecipe<AEKey>> recipes, long nanos) {}
}
