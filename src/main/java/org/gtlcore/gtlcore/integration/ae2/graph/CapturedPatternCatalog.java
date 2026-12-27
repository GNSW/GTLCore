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
        private final List<GraphRecipe<AEKey>> recipes = new ArrayList<>();
        private final List<CapturedCatalog.Entry<AEKey>> domains = new ArrayList<>();
        private boolean domainRequired;
        private int cursor, singleton;
        private PreparedCatalog<AEKey>.Build indexing;
        private Prepared result;

        private Build(PlanningBudget budget) {
            this.budget = budget;
            capturedEntries = entries;
        }

        @Override
        public boolean advance(PlanningScheduler.Slice slice) {
            checkValid();
            budget.checkpoint();
            if (prepared != null) {
                result = prepared;
                return true;
            }
            budget.phase(PlanningBudget.Phase.BUILD);
            // Slice admission checks cancellation and fairness. Charge the
            // compilation step once, to the account owning this builder.
            while (indexing == null && slice.nextUncharged()) {
                budget.compilationCheck();
                if (cursor < capturedEntries.size()) {
                    Entry entry = capturedEntries.get(cursor++);
                    String binding = fingerprints.of(entry.values());
                    if (priorities.put(binding, entry.priority()) == null)
                        domains.add(new CapturedCatalog.Entry<>(binding, binding, entry.pattern().core()));
                    bindings.putIfAbsent(binding, entry.handle());
                    domainRequired |= entry.pattern().bounded() || entry.pattern().size() != 1;
                } else if (domainRequired) {
                    // Preserve every candidate, including empty slots, without enumerating combinations.
                    return publish(null);
                } else if (singleton < domains.size()) {
                    var entry = domains.get(singleton++);
                    try (var input = entry.recipe().domain(budget)) {
                        var resolved = input.next();
                        recipes.add(new Recipe(resolved.slots(), resolved.outputs()).encode(entry.binding(), fingerprints));
                    }
                } else indexing = new PreparedCatalog<>(recipes, priorities).build(budget);
            }
            if (indexing == null || !indexing.advance(slice)) return false;
            return publish(indexing.result());
        }

        private boolean publish(GraphCompiler<AEKey> compiler) {
            // Singleton catalogs retain the reusable concrete index. Source priority orders symbolic entries.
            if (domainRequired) domains.sort(Comparator.comparingInt((CapturedCatalog.Entry<AEKey> entry) -> priorities.getOrDefault(entry.binding(), 0)).reversed());
            Prepared complete = new Prepared(compiler, Collections.unmodifiableMap(new LinkedHashMap<>(bindings)),
                    domainRequired ? new CapturedCatalog<>(domains, true) : null);
            synchronized (CapturedPatternCatalog.this) {
                checkValid();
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

        @Override
        public Prepared result() {
            if (result == null) throw new IllegalStateException("Captured catalog preparation incomplete");
            return result;
        }
    }
}
