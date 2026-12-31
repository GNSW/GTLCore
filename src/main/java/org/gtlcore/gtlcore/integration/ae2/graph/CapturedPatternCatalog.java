package org.gtlcore.gtlcore.integration.ae2.graph;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEKey;
import appeng.crafting.pattern.AEProcessingPattern;
import org.cgse.core.CapturedCatalog;
import org.cgse.core.CapturedRecipe;
import org.cgse.core.GraphCompiler;
import org.cgse.core.GraphRecipe;
import org.cgse.core.PlanningBudget;
import org.cgse.core.PlanningScheduler;
import org.cgse.core.PreparedCatalog;
import org.cgse.core.StateReturn;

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

    public record Entry(IPatternDetails handle, PatternFingerprint.Values values, int priority, CapturedPattern pattern) {

        private Source source() {
            return new Source(values, pattern.captureBounded(), pattern.slots(), pattern.additionalReturns());
        }
    }

    /**
     * Physical evidence for reviewing a freshly captured domain. Priorities and
     * enumeration order steer search only. For a native processing pattern
     * the entire physical contract is encoded in its IO. Unknown pattern
     * implementations must also keep the same definition.
     */
    private record Source(PatternFingerprint.Values values, boolean bounded, List<CapturedRecipe.Input<AEKey>> slots,
                          Map<Integer, Map<AEKey, StateReturn<AEKey>>> additionalReturns) {

        @Override
        public int hashCode() {
            int hash = values.outputs().hashCode();
            for (var input : slots) {
                int choices = 0;
                for (var candidate : input.candidates()) choices += candidate.stack().hashCode();
                hash = 31 * hash + choices;
            }
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Source other) || bounded != other.bounded || slots.size() != other.slots.size() ||
                    !additionalReturns.equals(other.additionalReturns) || !values.type().equals(other.values.type()) ||
                    values.external() != other.values.external() || !values.outputs().equals(other.values.outputs()) ||
                    values.inputs().size() != other.values.inputs().size())
                return false;
            if (!values.type().equals(AEProcessingPattern.class.getName()) &&
                    !values.definition().equals(other.values.definition()))
                return false;
            for (int i = 0; i < values.inputs().size(); i++) {
                var a = values.inputs().get(i);
                var b = other.values.inputs().get(i);
                if (a.multiplier() != b.multiplier() || !sameMembers(a.choices(), b.choices())) return false;
            }
            for (int i = 0; i < slots.size(); i++) {
                var a = slots.get(i);
                var b = other.slots.get(i);
                if (a.multiplier() != b.multiplier() || a.mode() != b.mode() || a.candidates().size() != b.candidates().size()) return false;
                int first = 0;
                while (first < a.candidates().size() && sameCandidate(a.candidates().get(first), b.candidates().get(first))) first++;
                if (first == a.candidates().size()) continue;
                // InputDomain admits at most one candidate per key.
                var pending = new HashMap<AEKey, CapturedRecipe.Candidate<AEKey>>();
                for (var candidate : a.candidates()) pending.put(candidate.stack().what(), candidate);
                for (var right : b.candidates()) {
                    var left = pending.remove(right.stack().what());
                    if (left == null || !sameCandidate(left, right)) return false;
                }
            }
            return true;
        }

        private static boolean sameCandidate(CapturedRecipe.Candidate<AEKey> left, CapturedRecipe.Candidate<AEKey> right) {
            if (!left.stack().equals(right.stack()) || !Objects.equals(left.remaining(), right.remaining()) ||
                    left.configuration() != right.configuration() || left.reusable() != right.reusable())
                return false;
            // GT's ID captures the rule. The exact key fixes initial wear and charge.
            return left.family() == right.family() ||
                    (left.family() instanceof GtlToolStateFamily && right.family() instanceof GtlToolStateFamily &&
                            left.family().id().equals(right.family().id()));
        }
    }

    /** A provider refresh may reorder declarations or alternatives. Keep multiplicities exact. */
    static <T> boolean sameMembers(List<T> actual, List<T> expected) {
        if (actual.equals(expected)) return true;
        if (expected == null || actual.size() != expected.size()) return false;
        var counts = new HashMap<T, Integer>();
        for (var value : expected) counts.merge(value, 1, Integer::sum);
        for (var value : actual) {
            Integer count = counts.get(value);
            if (count == null) return false;
            if (count == 1) counts.remove(value);
            else counts.put(value, count - 1);
        }
        return counts.isEmpty();
    }

    /** NEXT keeps multi-choice sources symbolic. A concrete index is only needed for singleton catalogs. */
    public record Prepared(GraphCompiler<AEKey> compiler, Map<String, IPatternDetails> bindings,
                           CapturedCatalog<AEKey> candidates) {}

    private volatile List<Entry> entries;
    private volatile Set<Source> compiledSources;
    private final int size;
    private final Object registry;
    private volatile Prepared prepared;
    private volatile boolean invalidated;
    private volatile long retainedBytes;
    private long lastAccess = System.nanoTime();

    public CapturedPatternCatalog(List<Entry> entries, int size) {
        this(entries, size, null);
    }

    CapturedPatternCatalog(List<Entry> entries, int size, Object registry) {
        this.entries = List.copyOf(entries);
        this.size = size;
        this.registry = registry;
        retainedBytes = 256L * (size + (long) entries.size());
    }

    Object registry() {
        return registry;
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

    boolean stale() {
        return invalidated;
    }

    /** Worker-side review, independent of registration order and handle identity. */
    boolean sameSources(CapturedPatternCatalog other) {
        if (other.stale()) return false;
        if (this == other) return true;
        return sources().equals(other.sources()) && !other.stale();
    }

    private Set<Source> sources() {
        // Read the old list first. Its replacement is published only after
        // the compiler has frozen the normalized inputs for every binding.
        var pending = entries;
        var ready = compiledSources;
        if (ready != null) return ready;
        var fresh = new HashSet<Source>();
        for (var entry : pending) fresh.add(entry.source());
        return fresh;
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
        private final Set<Source> sources = new HashSet<>();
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
                    if (priorities.put(binding, entry.priority()) == null) {
                        domains.add(new CapturedCatalog.Entry<>(binding, binding, entry.pattern().core()));
                        sources.add(entry.source());
                    }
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
                if (prepared == null) {
                    compiledSources = sources;
                    prepared = complete;
                    // Drop the staging wrappers. The source evidence reuses
                    // the exact immutable slot lists owned by the recipes.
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
