// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Work-queue integer bound propagation over joint material and branch constraints. */
final class CountBounds implements AutoCloseable {
    private final List<ExactLinearProgram.Constraint> rows;
    private final List<ExactLinearProgram.Constraint> originalRows;
    private final int assumptionStart;
    private final PlanningBudget budget;
    private final BigInteger[] lower, upper;
    private final List<List<Integer>> affected = new ArrayList<>();
    private final ArrayDeque<Integer> queue = new ArrayDeque<>();
    private final BitSet queued = new BitSet();
    private long memory, derivedBytes;
    private boolean complete, blocked, declined;
    private boolean combined;
    private Elimination elimination;
    private long propagated;
    private boolean tryRatios;
    private long ratioMemory;
    private CountRatioForest ratios;
    private CountRatioForest.Proposal proposal, candidate;
    private CountParameterSearch parameters;
    private boolean offerCounts;
    private java.util.function.Consumer<CountParameterSearch> finiteSearch;

    void deferFiniteSearch(java.util.function.Consumer<CountParameterSearch> sink) {
        finiteSearch = sink;
    }
    private int checkedRows;

    void enableCandidates() { offerCounts = true; }
    private final boolean explain;
    private final List<BitSet> rowReasons = new ArrayList<>();
    private final BitSet[] lowerReasons, upperReasons;
    private BitSet conflict;
    private BitSet settled = new BitSet(0);
    private final Set<CountConflict> usedConflicts = new LinkedHashSet<>();
    private final Set<ExactLinearProgram.Constraint> propagatedRows = new HashSet<>();
    private List<CountConflict> checking = List.of();
    private int firstConflict, conflictCursor;

    /** One immutable image per parent. Only the references, never its
     * arrays or derived rows, are copied into pending siblings. */
    private static final class Image {

        final List<ExactLinearProgram.Constraint> globals, assumptions, rows;
        final List<List<Integer>> affected;
        final Set<ExactLinearProgram.Constraint> propagated;
        final List<BitSet> rowReasons;
        final BigInteger[] lower, upper;
        final BitSet[] lowerReasons, upperReasons;
        final List<Integer> pending;
        final long extra;

        Image(CountBounds source) {
            globals = List.copyOf(source.originalRows.subList(0, source.assumptionStart));
            assumptions = List.copyOf(source.originalRows.subList(source.assumptionStart, source.originalRows.size()));
            rows = List.copyOf(source.rows);
            affected = source.affected.stream().map(List::copyOf).toList();
            propagated = Set.copyOf(source.propagatedRows);
            rowReasons = Collections.unmodifiableList(new ArrayList<>(source.rowReasons));
            lower = source.lower.clone();
            upper = source.upper.clone();
            lowerReasons = source.lowerReasons.clone();
            upperReasons = source.upperReasons.clone();
            pending = List.copyOf(source.queue);
            extra = source.derivedBytes;
        }

        boolean compatible(List<ExactLinearProgram.Constraint> next, int start) {
            return start >= 0 && next.size() - start >= assumptions.size() &&
                    next.subList(start, start + assumptions.size()).equals(assumptions) &&
                    new HashSet<>(next.subList(0, start)).containsAll(globals);
        }
    }

    /** All aliases age and retire together. Never touch branch state from
     * a pressure callback: another worker may already be opening a child. */
    static final class Checkpoints implements PlanningBudget.Reclaimable {
        private final Set<Seed> live = new LinkedHashSet<>();

        @Override
        public synchronized void trim(long request, PlanningBudget.Pressure level) {
            if (level != PlanningBudget.Pressure.CACHE) return;
            for (var it = live.iterator(); it.hasNext();) {
                Seed seed = it.next();
                if (seed.budget.shortage(request) == 0) break;
                if (seed.readers != 0) continue;
                it.remove();
                seed.drop();
            }
        }
    }

    static final class Seed implements AutoCloseable {
        private final Checkpoints cache;
        private final PlanningBudget budget;
        private final long bytes;
        private int owners = 1, readers;
        private Image image;

        private Seed(CountBounds source, long bytes, Checkpoints cache) {
            this.budget = source.budget;
            this.bytes = bytes;
            this.cache = cache;
            image = new Image(source);
            synchronized (cache) { cache.live.add(this); }
        }

        Seed retain() {
            synchronized (cache) {
                if (image == null || owners == 0) return null;
                owners++;
                return this;
            }
        }

        private Image acquire() {
            synchronized (cache) {
                if (image == null || owners == 0) return null;
                readers++;
                return image;
            }
        }

        private void drop() {
            image = null;
            budget.release(bytes);
        }

        private void release(boolean reader) {
            synchronized (cache) {
                if (reader) readers--;
                else owners--;
                if (image != null && owners == 0 && readers == 0) {
                    cache.live.remove(this);
                    drop();
                }
            }
        }

        @Override
        public void close() { release(false); }
    }

    // The propagation kernel starts counts at zero. Never import this
    // implicit non-negativity constraint into a signed coordinate system.
    static boolean supports(BigInteger[] lower) {
        for (var bound : lower) if (bound == null || bound.signum() < 0) return false;
        return true;
    }

    CountBounds(int variables, List<ExactLinearProgram.Constraint> rows, PlanningBudget budget) {
        this(variables, rows, budget, -1);
    }

    CountBounds(int variables, List<ExactLinearProgram.Constraint> rows, PlanningBudget budget, int assumptionStart) {
        this(variables, rows, budget, assumptionStart, null);
    }

    CountBounds(int variables, List<ExactLinearProgram.Constraint> rows, PlanningBudget budget, int assumptionStart, Seed seed) {
        this(variables, rows, budget, assumptionStart, seed, true, null, null);
    }

    /** Cheap necessary check; leave consequence generation to the full count search. */
    static CountBounds propagationOnly(int variables, List<ExactLinearProgram.Constraint> rows, PlanningBudget budget) {
        return new CountBounds(variables, rows, budget, -1, null, false, null, null);
    }

    /** Identical columns can be replaced by their sum. The representative
     * carries the proven lower bound for that sum, its aliases are fixed at
     * zero. Used for propagation only, never for recovering a physical word. */
    static CountBounds groupedPropagation(BigInteger[] floors, List<ExactLinearProgram.Constraint> rows,
                                          PlanningBudget budget) {
        var result = propagationOnly(floors.length, rows, budget);
        for (int i = 0; i < floors.length; i++) {
            if (floors[i] == null) result.upper[i] = BigInteger.ZERO;
            else result.lower[i] = floors[i];
        }
        return result;
    }

    // These arrays are owned by the requesting node in this exact domain.
    // Mutate only by sound intersections. A refused allocation leaves the
    // endpoints intact, and an interrupted sweep keeps its completed work.
    // Explanation and conflict learning always start with separate state.
    static CountBounds propagateInto(BigInteger[] low, BigInteger[] high,
                                     List<ExactLinearProgram.Constraint> rows, PlanningBudget budget) {
        return new CountBounds(low.length, rows, budget, -1, null, true, low, high);
    }

    private CountBounds(int variables, List<ExactLinearProgram.Constraint> rows, PlanningBudget budget,
                        int assumptionStart, Seed seed, boolean combine, BigInteger[] low, BigInteger[] high) {
        this.rows = new ArrayList<>(rows);
        originalRows = List.copyOf(rows);
        this.assumptionStart = assumptionStart;
        this.budget = budget;
        combined = !combine;
        explain = assumptionStart >= 0;
        lower = low == null ? new BigInteger[variables] : low;
        upper = high == null ? new BigInteger[variables] : high;
        lowerReasons = explain ? new BitSet[variables] : null;
        upperReasons = explain ? new BitSet[variables] : null;
        if (low == null) Arrays.fill(lower, BigInteger.ZERO);
        long bytes = 128L + 128L * variables + 64L * rows.size();
        long incidences = 0;
        for (var row : rows) incidences += row.terms().size();
        bytes += 128L * incidences + 64L * rows.size();
        if (explain) bytes += (rows.size() + 2L * variables) * (32L + 8L * ((rows.size() - assumptionStart + 63) / 64));
        try {
            // An inherited image has already paid for the parent cursor,
            // not the derived rows retained by this child after eviction.
            // If copying them would displace useful work, start cold.
            if (seed != null && restore(seed, rows, bytes)) return;
            try (var retained = seed == null ? null : budget.retained(seed.cache)) {
                if (!budget.tryReserve(bytes)) {
                    declined = true;
                    complete = true;
                    return;
                }
            }
            memory = bytes;
            Map<ExactLinearProgram.RowKey, Integer> known = new HashMap<>();
            BitSet redundant = new BitSet();
            for (int r = 0; r < rows.size(); r++) {
                BitSet reason = null;
                if (explain && r >= assumptionStart) {
                    reason = new BitSet();
                    reason.set(r - assumptionStart);
                }
                rowReasons.add(reason);
                var row = normalized(rows.get(r));
                this.rows.set(r, row);
                // Root-only inference. Descendants inherit already justified
                // intervals, never an assumption from an unrelated branch.
                if (explain && assumptionStart == rows.size() && !tryRatios && row.terms().size() >= 2)
                    for (var c : row.terms().values()) if (c.abs().compareTo(BigInteger.ONE) > 0) {
                        tryRatios = true;
                        break;
                    }
                var vector = row.key();
                Integer same = known.get(vector);
                if (same != null && this.rows.get(same).upper().compareTo(row.upper()) <= 0) {
                    redundant.set(r);
                    continue;
                }
                if (same != null) redundant.set(same);
                known.put(vector, r);
                Map<Integer, BigInteger> opposite = new HashMap<>();
                row.terms().forEach((key, value) -> opposite.put(key, value.negate()));
                Integer other = known.get(new ExactLinearProgram.RowKey(opposite));
                if (row.terms().isEmpty() && row.upper().signum() < 0 ||
                        other != null && row.upper().add(this.rows.get(other).upper()).signum() < 0) {
                    if (explain) {
                        conflict = reason == null ? new BitSet() : (BitSet) reason.clone();
                        if (other != null) union(conflict, rowReasons.get(other));
                    }
                    finish(true);
                    return;
                }
            }
            for (int i = 0; i < variables; i++) affected.add(new ArrayList<>());
            for (int r = 0; r < this.rows.size(); r++) if (!redundant.get(r)) {
                subscribe(r, this.rows.get(r));
                enqueue(r);
            }
            if (combine) {
                Set<ExactLinearProgram.Constraint> distinct = new HashSet<>(this.rows);
                combinePairs(known, distinct);
                combineSharedDemands(distinct);
                combineCapacityGroups(distinct);
            }
            // Seed the worklist with the narrowest equations. A triangular
            // count chain can then propagate from its fixed boundary in one
            // sweep, instead of repeatedly revisiting long prefix equations.
            var initialOrder = new ArrayList<>(queue);
            initialOrder.sort(Comparator.comparingInt(id -> {
                budget.check();
                return this.rows.get(id).terms().size();
            }));
            queue.clear();
            queue.addAll(initialOrder);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    /** Cancel an entire two-variable form, e.g. a+b<=1 and f-a-b<=0 imply f<=1. */
    private void combinePairs(Map<ExactLinearProgram.RowKey, Integer> known, Set<ExactLinearProgram.Constraint> distinct) {
        int originalSize = rows.size();
        for (int r = 0; r < originalSize; r++) {
            var row = rows.get(r);
            // Target exactly unary and binary consequences here. Wider
            // groups are indexed together in the capacity pass.
            if (row.terms().size() != 3 && row.terms().size() != 4) continue;
            var terms = new ArrayList<>(row.terms().entrySet());
            for (int i = 0; i < terms.size(); i++) for (int j = i + 1; j < terms.size(); j++) {
                budget.check();
                var a = terms.get(i);
                var b = terms.get(j);
                BigInteger gcd = a.getValue().gcd(b.getValue());
                Map<Integer, BigInteger> opposite = Map.of(a.getKey(), a.getValue().negate().divide(gcd),
                        b.getKey(), b.getValue().negate().divide(gcd));
                Integer paired = known.get(new ExactLinearProgram.RowKey(opposite));
                if (paired == null) continue;
                Map<Integer, BigInteger> remaining = new LinkedHashMap<>(row.terms());
                remaining.remove(a.getKey());
                remaining.remove(b.getKey());
                var bound = row.upper().add(rows.get(paired).upper().multiply(gcd));
                BitSet reason = explain ? new BitSet() : null;
                if (explain) {
                    union(reason, rowReasons.get(r));
                    union(reason, rowReasons.get(paired));
                }
                addConsequence(new ExactLinearProgram.Constraint(remaining, bound), reason, distinct);
            }
        }
    }

    /**
     * Keep joint demand visible across alternative output channels. Summing
     * rows with the same sole positive variable can expose a complete negative
     * capacity group that none of the individual rows contains. The following
     * capacity pass then cancels it exactly, e.g. bounding the final recipe by
     * the total shared feedstock instead of treating each channel independently.
     * Only nonnegative row sums are added; no source or trial count is fixed.
     */
    private void combineSharedDemands(Set<ExactLinearProgram.Constraint> known) {
        long bytes = 1024L + 96L * rows.size() + 192L * lower.length;
        if (!budget.tryReserve(bytes)) return;
        try {
            Map<Integer, List<Integer>> groups = new LinkedHashMap<>();
            int initial = rows.size();
            for (int r = 0; r < initial; r++) {
                var row = rows.get(r);
                if (row.terms().size() < 3) continue;
                int positive = -1;
                boolean eligible = true;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    if (term.getValue().signum() > 0) {
                        if (positive >= 0) { eligible = false; break; }
                        positive = term.getKey();
                    }
                }
                if (eligible && positive >= 0) groups.computeIfAbsent(positive, unused -> new ArrayList<>()).add(r);
            }
            int added = 0;
            for (var group : groups.values()) {
                if (group.size() < 2) continue;
                Map<Integer, BigInteger> terms = new LinkedHashMap<>();
                BigInteger bound = BigInteger.ZERO;
                BitSet reason = explain ? new BitSet() : null;
                for (int r : group) {
                    var row = rows.get(r);
                    bound = bound.add(row.upper());
                    if (explain) union(reason, rowReasons.get(r));
                    for (var term : row.terms().entrySet()) {
                        budget.check();
                        terms.merge(term.getKey(), term.getValue(), BigInteger::add);
                    }
                }
                if (bound.bitLength() > 2048 || terms.values().stream().anyMatch(value -> value.bitLength() > 2048)) continue;
                if (addConsequence(new ExactLinearProgram.Constraint(terms, bound), reason, known)) added++;
            }
            if (added > 0) budget.note("count_shared_demand", "joint_rows=" + added + "; exact_nonnegative_sums");
        } finally {
            budget.release(bytes);
        }
    }

    /** Nonnegative resource sums and exact cancellation, with integer rounding. */
    private void combineCapacityGroups(Set<ExactLinearProgram.Constraint> known) {
        List<Integer> capacities = new ArrayList<>();
        int[] parent = IndexForest.singletons(lower.length);
        int initial = rows.size();
        for (int r = 0; r < initial; r++) {
            var row = rows.get(r);
            if (row.terms().size() < 2 || row.upper().signum() < 0 || row.terms().values().stream().anyMatch(v -> v.signum() <= 0)) continue;
            capacities.add(r);
            int first = row.terms().keySet().iterator().next();
            for (int id : row.terms().keySet()) {
                budget.check();
                int a = IndexForest.root(parent, first), b = IndexForest.root(parent, id);
                parent[a] = b;
            }
        }
        propagateCapacityChains(capacities, known, initial);
        Map<Integer, List<Integer>> components = new LinkedHashMap<>();
        for (int r : capacities) components.computeIfAbsent(IndexForest.root(parent, rows.get(r).terms().keySet().iterator().next()), unused -> new ArrayList<>()).add(r);
        for (var component : components.values()) {
            if (component.size() < 2) continue;
            Map<Integer, BigInteger> terms = new LinkedHashMap<>();
            BigInteger bound = BigInteger.ZERO;
            BitSet reason = explain ? new BitSet() : null;
            for (int r : component) {
                var row = rows.get(r);
                bound = bound.add(row.upper());
                if (explain) union(reason, rowReasons.get(r));
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    terms.merge(term.getKey(), term.getValue(), BigInteger::add);
                }
            }
            int id = rows.size();
            if (addConsequence(new ExactLinearProgram.Constraint(terms, bound), reason, known)) capacities.add(id);
        }
        if (capacities.isEmpty()) return;
        // Every coefficient of a cancelling capacity must be present and
        // negative in the source. Index one necessary term, then walk only
        // matching postings in the original descending priority order.
        long bytes = 256L + 4L * lower.length + 5L * capacities.size();
        if (!budget.tryReserve(bytes)) return;
        try {
            int[] head = new int[lower.length], next = new int[capacities.size()];
            for (int c = 0; c < capacities.size(); c++) {
                budget.check();
                int anchor = rows.get(capacities.get(c)).terms().keySet().iterator().next();
                next[c] = head[anchor];
                head[anchor] = c + 1;
            }
            cancelGroups(initial, capacities, known, head, next);
        } finally {
            budget.release(bytes);
        }
    }

    private void cancelGroups(int initial, List<Integer> capacities, Set<ExactLinearProgram.Constraint> known,
                              int[] head, int[] next) {
        BitSet matchesByKey = new BitSet();
        // Replace a proportional negative group by its proved upper bound.
        // This handles f-a-b-c <= 0, a+b+c <= 1 without assuming f=1.
        int added = 0;
        for (int r = 0; r < initial; r++) {
            var source = rows.get(r);
            matchesByKey.clear();
            for (var term : source.terms().entrySet()) if (term.getValue().signum() < 0) {
                budget.check();
                for (int c = head[term.getKey()] - 1; c >= 0; c = next[c] - 1) {
                    budget.check();
                    matchesByKey.set(c);
                }
            }
            if (matchesByKey.isEmpty()) continue;
            Map<Integer, BigInteger> terms = new LinkedHashMap<>(source.terms());
            BigInteger bound = source.upper();
            BitSet reason = explain ? new BitSet() : null;
            if (explain) union(reason, rowReasons.get(r));
            boolean changed = false;
            // Large summed capacities first expose parity/covering bounds;
            // individual private resource rows still handle multiway sources.
            for (int c = matchesByKey.length() - 1; c >= 0; c = matchesByKey.previousSetBit(c - 1)) {
                var cap = rows.get(capacities.get(c));
                BigInteger numerator = null, denominator = null;
                boolean matches = true;
                for (var term : cap.terms().entrySet()) {
                    budget.check();
                    BigInteger value = terms.get(term.getKey());
                    if (value == null || value.signum() >= 0) {
                        matches = false;
                        break;
                    }
                    if (numerator == null) {
                        numerator = value.negate();
                        denominator = term.getValue();
                    } else if (!value.negate().multiply(denominator).equals(term.getValue().multiply(numerator))) {
                        matches = false;
                        break;
                    }
                }
                if (!matches || numerator == null) continue;
                BigInteger gcd = numerator.gcd(denominator);
                BigInteger a = numerator.divide(gcd), b = denominator.divide(gcd);
                if (!b.equals(BigInteger.ONE)) terms.replaceAll((key, value) -> {
                    budget.check();
                    return value.multiply(b);
                });
                cap.terms().keySet().forEach(terms::remove);
                bound = bound.multiply(b).add(cap.upper().multiply(a));
                if (explain) union(reason, rowReasons.get(capacities.get(c)));
                changed = true;
                if (terms.isEmpty()) break;
            }
            if (changed && addConsequence(new ExactLinearProgram.Constraint(terms, bound), reason, known)) added++;
        }
        if (added > 0 && explain && assumptionStart == originalRows.size())
            budget.note("count_capacity", "verified_group_bounds=" + added);
    }

    /** Carry a joint raw-material capacity through private ratio conversions. */
    private void propagateCapacityChains(List<Integer> capacities, Set<ExactLinearProgram.Constraint> known, int initial) {
        if (capacities.isEmpty()) return;
        Map<Integer, Integer> transitions = new HashMap<>();
        Set<Integer> ambiguous = new HashSet<>();
        for (int r = 0; r < initial; r++) {
            var row = rows.get(r);
            if (row.terms().size() != 2 || row.upper().signum() != 0) continue;
            int negative = -1, positive = -1;
            for (var term : row.terms().entrySet()) {
                budget.check();
                if (term.getValue().signum() < 0) negative = term.getKey();
                else if (term.getValue().signum() > 0) positive = term.getKey();
            }
            if (negative < 0 || positive < 0) continue;
            if (transitions.putIfAbsent(negative, r) != null) ambiguous.add(negative);
        }
        ambiguous.forEach(transitions::remove);
        if (transitions.isEmpty()) return;
        int count = capacities.size();
        for (int c = 0; c < count; c++) {
            int sourceId = capacities.get(c);
            var source = rows.get(sourceId);
            Map<Integer, BigInteger> terms = new LinkedHashMap<>(source.terms());
            BigInteger bound = source.upper();
            BitSet reason = explain ? new BitSet() : null;
            if (explain) union(reason, rowReasons.get(sourceId));
            Set<Integer> visited = new HashSet<>();
            while (true) {
                Integer from = null, rowId = null;
                for (int id : terms.keySet()) {
                    budget.check();
                    if (!visited.contains(id) && transitions.containsKey(id)) {
                        from = id;
                        rowId = transitions.get(id);
                        break;
                    }
                }
                if (from == null) break;
                visited.add(from);
                var flow = rows.get(rowId);
                BigInteger consumed = flow.terms().get(from).negate(), coefficient = terms.remove(from);
                BigInteger gcd = consumed.gcd(coefficient), a = consumed.divide(gcd), b = coefficient.divide(gcd);
                if (!a.equals(BigInteger.ONE)) terms.replaceAll((key, value) -> {
                    budget.check();
                    return value.multiply(a);
                });
                bound = bound.multiply(a);
                for (var term : flow.terms().entrySet()) if (!term.getKey().equals(from)) {
                    budget.check();
                    terms.merge(term.getKey(), term.getValue().multiply(b), BigInteger::add);
                }
                if (bound.bitLength() > 2048 || terms.values().stream().anyMatch(value -> value.bitLength() > 2048)) break;
                if (explain) union(reason, rowReasons.get(rowId));
                var normalized = normalized(new ExactLinearProgram.Constraint(terms, bound));
                int next = rows.size();
                if (!known.contains(normalized)) {
                    if (!retainConsequence(normalized, reason == null ? null : (BitSet) reason.clone(), known)) return;
                    capacities.add(next);
                }
                // Continue from the same normalized consequence even if it was already present.
                terms = new LinkedHashMap<>(normalized.terms());
                bound = normalized.upper();
            }
        }
    }

    private boolean addConsequence(ExactLinearProgram.Constraint row, BitSet reason, Set<ExactLinearProgram.Constraint> known) {
        var reduced = normalized(row);
        return !known.contains(reduced) && retainConsequence(reduced, reason, known);
    }

    private boolean retainConsequence(ExactLinearProgram.Constraint reduced, BitSet reason, Set<ExactLinearProgram.Constraint> known) {
        long bytes = 192L + 128L * reduced.terms().size() + (reason == null ? 0 : 32L + reason.size() / 8L);
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        derivedBytes += bytes;
        known.add(reduced);
        appendNormalized(reduced, reason);
        return true;
    }

    private boolean restore(Seed seed, List<ExactLinearProgram.Constraint> input, long bytes) {
        Image saved = seed.acquire();
        if (saved == null) return false;
        try {
            if (lower.length != saved.lower.length || !budget.tryReserveSpare(bytes + saved.extra)) return false;
            memory = bytes + saved.extra;
            if (!saved.compatible(input, assumptionStart)) {
                budget.release(memory);
                memory = 0;
                return false;
            }
            derivedBytes = saved.extra;
            inherit(saved, input);
            return true;
        } finally {
            seed.release(true);
        }
    }

    private void inherit(Image seed, List<ExactLinearProgram.Constraint> input) {
        rows.clear();
        rows.addAll(seed.rows);
        propagatedRows.addAll(seed.propagated);
        rowReasons.addAll(seed.rowReasons);
        System.arraycopy(seed.lower, 0, lower, 0, lower.length);
        System.arraycopy(seed.upper, 0, upper, 0, upper.length);
        System.arraycopy(seed.lowerReasons, 0, lowerReasons, 0, lower.length);
        System.arraycopy(seed.upperReasons, 0, upperReasons, 0, lower.length);
        for (var indices : seed.affected) affected.add(new ArrayList<>(indices));
        seed.pending.forEach(this::enqueue);
        Set<ExactLinearProgram.Constraint> globals = new HashSet<>(seed.globals);
        for (int i = 0; i < assumptionStart; i++) if (!globals.contains(input.get(i))) append(input.get(i), null);
        for (int i = assumptionStart + seed.assumptions.size(); i < input.size(); i++) {
            BitSet reason = new BitSet();
            reason.set(i - assumptionStart);
            append(input.get(i), reason);
        }
        budget.note("count_bounds_reuse", "inherited_rows=" + seed.rows.size() + "; queued=" + queue.size());
    }

    Seed snapshot() {
        return snapshot(new Checkpoints());
    }

    Seed snapshot(Checkpoints cache) {
        if (!explain || blocked || declined || affected.size() != lower.length || rowReasons.size() != rows.size()) return null;
        long entries = originalRows.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 512 + 256L * lower.length + 128L * originalRows.size() + 128L * entries + derivedBytes;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            return new Seed(this, bytes, cache);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    void learn(List<CountConflict> conflicts) {
        if (complete || checking.equals(conflicts)) return;
        // A delivery is an immutable snapshot in the original coordinates.
        // Old clauses that have already yielded rows need no extra copy.
        checking = List.copyOf(conflicts);
        int words = (int) ((checking.size() + 63L) >>> 6);
        long bytes = words * 8L - (settled.size() >>> 3);
        if (bytes > 0 && budget.tryReserveSpare(bytes)) {
            memory += bytes;
            settled = new BitSet(checking.size());
        } else settled.clear();
        firstConflict = conflictCursor = 0;
    }

    Set<CountConflict> usedConflicts() {
        return Set.copyOf(usedConflicts);
    }

    private void append(ExactLinearProgram.Constraint row, BitSet reason) {
        appendNormalized(normalized(row), reason);
    }

    private void appendNormalized(ExactLinearProgram.Constraint normalized, BitSet reason) {
        int id = rows.size();
        rows.add(normalized);
        rowReasons.add(reason);
        subscribe(id, normalized);
        enqueue(id);
    }

    private ExactLinearProgram.Constraint normalized(ExactLinearProgram.Constraint row) {
        for (BigInteger ignored : row.terms().values()) budget.check();
        return CountReduction.normalize(row);
    }

    boolean step() {
        if (complete) {
            budget.checkCancellation();
            return true;
        }
        budget.check();
        if (conflictCursor < checking.size()) {
            int scanned = conflictCursor;
            boolean done = propagateConflict(checking.get(scanned));
            if (blocked) return true;
            if (done && scanned < settled.size()) settled.set(scanned);
            conflictCursor = settled.nextClearBit(scanned + 1);
            if (done && scanned == firstConflict) firstConflict = conflictCursor;
            return false;
        }
        if (queue.isEmpty()) return finish(false);
        if (tryRatios && rows.get(queue.getFirst()).terms().size() >= 2) {
            // All singleton demand and capacity rows precede the first
            // transfer. None of the wider rows have left the work queue.
            tryRatios = false;
            long bytes = CountRatioForest.bytes(lower.length, rows.size());
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                ratioMemory = bytes;
                ratios = new CountRatioForest(lower, upper, rows, budget);
                if (offerCounts) ratios.enableCandidates(originalRows.size());
            }
        }
        if (ratios != null) return advanceRatios();
        // Repeated tightening after the initial sweep signals feedback.
        // Eliminate one pending coordinate per visit. Every original row
        // stays available to the ordinary interval queue and to snapshots.
        if (!combined && lowerCycle != null && propagated >= rows.size()) {
            combined = true;
            long bytes = 512L + 80L * lower.length + 160L * rows.size();
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                elimination = new Elimination(bytes);
            }
        }
        if (elimination != null) {
            if (elimination.advance()) return false;
            budget.release(elimination.bytes);
            memory -= elimination.bytes;
            elimination = null;
        }
        propagated++;
        int id = queue.removeFirst();
        queued.clear(id);
        var row = rows.get(id);
        int unknown = -1;
        if (lowerCycle != null) lowerCycle.beginRow();
        BigInteger finite = BigInteger.ZERO;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int variable = term.getKey();
            BigInteger bound = term.getValue().signum() >= 0 ? lower[variable] : upper[variable];
            if (lowerCycle != null && bound != null && term.getValue().signum() != 0)
                lowerCycle.observe(variable, term.getValue().signum() < 0);
            if (bound != null) finite = addProduct(finite, term.getValue(), bound);
            else if (unknown >= 0) return false; // Every residual still includes an unbounded term.
            else unknown = variable;
        }
        BigInteger rowLimit = row.upper();
        if (unknown >= 0) {
            // Lower bounds are finite. Only this negative term has a
            // finite residual, so a second walk over the row is unnecessary.
            budget.check();
            BigInteger slack = rowLimit.subtract(finite);
            if (slack.signum() >= 0 && lower[unknown].signum() >= 0) return false;
            BigInteger next = lowerQuotient(slack, row.terms().get(unknown));
            if (next.bitLength() > 2048) return finish(false);
            if (next.compareTo(lower[unknown]) > 0) {
                if (explain) lowerReasons[unknown] = reason(id, unknown);
                if (lowerCycle == null && lower[unknown].signum() != 0) watchCycles();
                lower[unknown] = next;
                if (lowerCycle != null && lowerCycle.update(unknown, false, id, propagated)) {
                    if (explain) conflict = lowerCycle.conflict();
                    return finish(true);
                }
                conflictCursor = firstConflict;
                notifyRows(unknown, false);
            }
            return false;
        }
        if (finite.compareTo(rowLimit) > 0) return contradiction(() -> reason(id, -1));

        BigInteger slack = rowLimit.subtract(finite);
        for (var term : row.terms().entrySet()) {
            budget.check();
            int variable = term.getKey();
            BigInteger coefficient = term.getValue();
            BigInteger next = tightenedEnd(slack, coefficient, lower[variable], upper[variable]);
            if (next == null) continue;
            if (next.bitLength() > 2048) return finish(false);
            boolean positive = coefficient.signum() > 0;
            if (lowerCycle == null && propagated > rows.size() && (positive ? upper[variable] != null : lower[variable].signum() != 0))
                watchCycles();
            if (positive) {
                if (explain) upperReasons[variable] = reason(id, variable);
                upper[variable] = next;
            } else {
                if (explain) lowerReasons[variable] = reason(id, variable);
                lower[variable] = next;
            }
            conflictCursor = firstConflict;
            notifyRows(variable, positive);
            if (lowerCycle != null && lowerCycle.update(variable, positive, id, propagated)) {
                if (explain) conflict = lowerCycle.conflict();
                return finish(true);
            }
            if (upper[variable] != null && lower[variable].compareTo(upper[variable]) > 0) {
                if (explain) {
                    conflict = new BitSet();
                    union(conflict, lowerReasons[variable]);
                    union(conflict, upperReasons[variable]);
                }
                return finish(true);
            }
        }
        return false;
    }

    private boolean advanceRatios() {
        if (candidate != null) {
            // A complete count witness can skip slow fixed-point waves.
            // Retain the queue in the snapshot. An invalid candidate
            // leaves the entire queue for ordinary propagation.
            if (checkedRows == rows.size() || holds(rows.get(checkedRows), candidate.counts(), budget)) {
                if (checkedRows < rows.size() && ++checkedRows < rows.size()) return false;
                proposal = candidate;
                budget.note("count_parameter_witness", "rows=" + checkedRows);
                return finish(false);
            }
        } else if (parameters != null) {
            if (!parameters.step()) return false;
            candidate = parameters.result();
            if (candidate != null) return false;
        } else {
            if (!ratios.advance()) return false;
            if (ratios.blocked()) {
                conflict = new BitSet();
                return finish(true);
            }
            var endpoint = ratios.publish(lower, upper);
            if (endpoint != null) {
                conflictCursor = firstConflict;
                if (ratios.hasEqualities()) proposal = endpoint;
                if (offerCounts) {
                    parameters = ratios.candidate(endpoint);
                    // A finite box can reach the ordinary propagation fixed
                    // point without a parameter witness. Its view owner can
                    // interleave this proposal with the other count searches.
                    if (parameters != null && finiteSearch != null) {
                        budget.operations(PlanningBudget.Operation.SCAN, 0, upper.length);
                        if (!Arrays.asList(upper).contains(null)) {
                            finiteSearch.accept(parameters);
                            parameters = null;
                        }
                    }
                    if (parameters != null) return false;
                }
            }
        }
        if (parameters != null) parameters.close();
        parameters = null;
        candidate = null;
        ratios = null;
        budget.release(ratioMemory);
        memory -= ratioMemory;
        ratioMemory = 0;
        return false;
    }

    CountRatioForest.Proposal proposal() { return proposal; }

    static boolean holds(ExactLinearProgram.Constraint row, BigInteger[] point, PlanningBudget budget) {
        var sum = BigInteger.ZERO;
        for (var term : row.terms().entrySet()) {
            budget.check();
            sum = CountBounds.addProduct(sum, term.getValue(), point[term.getKey()]);
        }
        return sum.compareTo(row.upper()) <= 0;
    }

    static BigInteger addProduct(BigInteger sum, BigInteger coefficient, BigInteger bound) {
        return ExactAmounts.addProduct(sum, coefficient, bound);
    }

    /**
     * With a finite minimizing corner, each count can move floor(slack/|a|)
     * from its corner before violating the row. The opposite endpoint is
     * unchanged when that distance spans its whole domain. For a negative
     * coefficient this requires a finite upper bound at the corner.
     */
    static BigInteger tightenedEnd(BigInteger slack, BigInteger a, BigInteger lo, BigInteger hi) {
        if (a.signum() == 0 || lo.equals(hi)) return null;
        boolean positive = a.signum() > 0;
        if (slack.signum() == 0) return positive ? lo : hi;
        if (slack.bitLength() <= 63 && lo.bitLength() <= 63 && (hi == null || hi.bitLength() <= 63)) {
            long c = a.longValue();
            long distance = a.bitLength() > 63 || c == Long.MIN_VALUE ? 0 : slack.longValue() / Math.abs(c);
            // A signed interval can span the full unsigned width. Once
            // strictly inside it, moving either endpoint fits in a long.
            if (hi != null && Long.compareUnsigned(distance, hi.longValue() - lo.longValue()) >= 0) return null;
            if (!positive) return BigInteger.valueOf(hi.longValue() - distance);
            if (lo.longValue() <= Long.MAX_VALUE - distance) return BigInteger.valueOf(lo.longValue() + distance);
            return lo.add(BigInteger.valueOf(distance));
        }
        BigInteger divisor = a.abs();
        BigInteger distance = divisor.equals(BigInteger.ONE) ? slack : slack.divide(divisor);
        BigInteger next = positive ? lo.add(distance) : hi.subtract(distance);
        return (positive ? hi != null && next.compareTo(hi) >= 0 : next.compareTo(lo) <= 0) ? null : next;
    }

    /** For a negative coefficient the floor is ceil(limit / coefficient).
     *  The caller intersects it with the current, possibly signed interval. */
    static BigInteger lowerQuotient(BigInteger limit, BigInteger coefficient) {
        // For a nonpositive quotient, truncation toward zero is ceiling.
        if (limit.signum() >= 0) return limit.divide(coefficient);
        if (limit.bitLength() <= 63 && coefficient.bitLength() <= 63) {
            long n = limit.longValue(), d = coefficient.longValue(), quotient = n / d;
            // MIN_VALUE / -1 is the only overflowing signed division. Keep
            // MIN_VALUE operands otherwise: negating either would overflow.
            if (quotient >= 0) return BigInteger.valueOf(quotient + (n % d == 0 ? 0 : 1));
        }
        return CheckedAmounts.ceilDiv(limit.negate(), coefficient.negate());
    }

    /**
     * Bounds only tighten. A false singleton stays false, and a forced
     * complement remains on the ordinary row queue with its premises.
     * Ambiguous clauses and refused rows must remain eligible for later
     * tightening. This decision is local to one propagation workspace.
     */
    private boolean propagateConflict(CountConflict learned) {
        var consequence = learned.propagate(lower, upper, budget);
        if (consequence == null) return learned.assumptions().size() == 1;
        usedConflicts.add(learned);
        if (consequence.row() == null) {
            contradiction(() -> support(consequence));
            return true;
        }
        var row = consequence.row();
        if (propagatedRows.contains(row)) return true;
        return install(row, explain ? support(consequence) : null);
    }

    /** Certified for this entire physical model. Directly attaching the
     * row keeps the current premises separate and avoids copying every
     * global inequality into the child's LP. */
    void learnGlobal(List<ExactLinearProgram.Constraint> globals) {
        if (complete) return;
        for (var row : globals) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (!propagatedRows.contains(row)) install(row, null);
        }
    }

    private boolean install(ExactLinearProgram.Constraint row, BitSet reason) {
        long bytes = 192L + CountConflictPool.rowBytes(row, budget);
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        derivedBytes += bytes;
        propagatedRows.add(row);
        append(row, reason);
        return true;
    }

    private BitSet support(CountConflict.Propagation consequence) {
        var reason = new BitSet();
        for (var premise : consequence.premises()) for (var term : premise.terms().entrySet()) {
            budget.check();
            union(reason, term.getValue().signum() > 0 ? upperReasons[term.getKey()] : lowerReasons[term.getKey()]);
        }
        return reason;
    }

    // A lower bound only raises the minimum of rows with positive
    // coefficients. An upper bound can only affect negative coefficients.
    // Preserve incidence order, including in suspended branch seeds.
    private void subscribe(int id, ExactLinearProgram.Constraint row) {
        for (var term : row.terms().entrySet())
            affected.get(term.getKey()).add(term.getValue().signum() < 0 ? ~id : id);
    }

    private void notifyRows(int variable, boolean upperChanged) {
        for (int edge : affected.get(variable)) {
            if ((edge < 0) == upperChanged) enqueue(edge < 0 ? ~edge : edge);
        }
    }

    private CountLowerCycle lowerCycle;

    private void watchCycles() {
        long bytes = CountLowerCycle.bytes(lower.length);
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        var reasons = explain && assumptionStart < originalRows.size()
                ? new CountLowerCycle.Reasons(rowReasons, lowerReasons, upperReasons) : null;
        lowerCycle = new CountLowerCycle(rows, lower, upper, budget, budget::check, reasons);
    }

    private void enqueue(int row) {
        if (!queued.get(row)) {
            queued.set(row);
            queue.addLast(row);
        }
    }

    /**
     * Exact nonnegative combinations on the feedback frontier. Retire
     * incident rows only from this auxiliary projection. Replacing their
     * opposite pairs cannot increase the projected row count or the
     * largest support. Skipping a dense pivot proves nothing.
     */
    private final class Elimination {
        final long bytes;
        private final BitSet retired = new BitSet();
        private final Set<ExactLinearProgram.Constraint> known = new HashSet<>(rows);
        private final Iterator<Integer> pending;

        Elimination(long bytes) {
            this.bytes = bytes;
            Set<Integer> variables = new LinkedHashSet<>();
            for (int row : queue) for (int variable : rows.get(row).terms().keySet()) {
                budget.check();
                variables.add(variable);
            }
            pending = variables.iterator();
        }

        boolean advance() {
            if (!pending.hasNext()) return false;
            int variable = pending.next();
            List<Integer> positive = new ArrayList<>(), negative = new ArrayList<>();
            for (int edge : affected.get(variable)) {
                budget.check();
                int row = edge < 0 ? ~edge : edge;
                if (retired.get(row) || rows.get(row).terms().size() < 2) continue;
                (edge < 0 ? negative : positive).add(row);
            }
            if ((long) positive.size() * negative.size() > (long) positive.size() + negative.size()) return true;
            for (int first : positive) for (int second : negative) {
                budget.check();
                var consequence = combine(rows.get(first), rows.get(second), variable);
                if (consequence == null || known.contains(consequence)) continue;
                BitSet reason = null;
                if (explain) {
                    reason = new BitSet();
                    union(reason, rowReasons.get(first));
                    union(reason, rowReasons.get(second));
                }
                if (!retainConsequence(consequence, reason, known)) return false;
            }
            positive.forEach(retired::set);
            negative.forEach(retired::set);
            return true;
        }
    }

    private ExactLinearProgram.Constraint combine(ExactLinearProgram.Constraint first,
                                                  ExactLinearProgram.Constraint second, int variable) {
        BigInteger a = first.terms().get(variable), b = second.terms().get(variable).negate();
        BigInteger gcd = a.gcd(b);
        a = a.divide(gcd);
        b = b.divide(gcd);
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        for (var term : first.terms().entrySet()) {
            budget.check();
            terms.put(term.getKey(), term.getValue().multiply(b));
        }
        for (var term : second.terms().entrySet()) {
            budget.check();
            terms.merge(term.getKey(), term.getValue().multiply(a), BigInteger::add);
        }
        terms.values().removeIf(value -> value.signum() == 0);
        if (terms.size() > Math.max(first.terms().size(), second.terms().size())) return null;
        BigInteger upper = first.upper().multiply(b).add(second.upper().multiply(a));
        gcd = BigInteger.ZERO;
        for (BigInteger value : terms.values()) {
            if (value.bitLength() > 2048) return null;
            gcd = gcd.gcd(value);
        }
        if (upper.bitLength() > 2048) return null;
        if (gcd.signum() > 0) {
            BigInteger divisor = gcd;
            terms.replaceAll((key, value) -> value.divide(divisor));
            BigInteger[] division = upper.divideAndRemainder(divisor);
            upper = division[0];
            if (division[1].signum() < 0) upper = upper.subtract(BigInteger.ONE);
        }
        return new ExactLinearProgram.Constraint(terms, upper);
    }

    List<ExactLinearProgram.Constraint> tightened() {
        var result = new ArrayList<ExactLinearProgram.Constraint>();
        for (int i = 0; i < lower.length; i++) {
            if (lower[i].signum() > 0) result.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
            if (upper[i] != null) result.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), upper[i]));
        }
        return result;
    }

    boolean blocked() {
        return blocked;
    }

    boolean declined() { return declined; }

    /** A candidate only; callers must check every row after a work cutoff. */
    BigInteger[] lowerBounds() {
        return lower.clone();
    }

    BigInteger[] upperBounds() {
        return upper.clone();
    }

    /** Only branch assumptions used in a proof, never an interrupted search. */
    BitSet conflictingAssumptions() {
        return blocked && conflict != null ? (BitSet) conflict.clone() : null;
    }

    // Only a *proved* contradiction can use this path. Minimizing
    // its support is optional. On exhaustion retain every local premise,
    // never turn a branch proof into a global cut.
    private boolean contradiction(java.util.function.Supplier<BitSet> support) {
        if (explain) {
            try {
                conflict = support.get();
            } catch (PlanningBudget.Exhausted interrupted) {
                int size = originalRows.size() - assumptionStart;
                conflict = new BitSet(size);
                conflict.set(0, size);
            }
        }
        return finish(true);
    }

    private BitSet reason(int row, int except) {
        // All rows are global at the root. No ancestor in a compatible
        // seed can have assumed a local bound. Bound reasons can remain
        // implicit, but a root contradiction still needs the empty clause.
        if (assumptionStart == originalRows.size()) return except < 0 ? new BitSet() : null;
        BitSet result = new BitSet();
        union(result, rowReasons.get(row));
        for (var term : rows.get(row).terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            if (id != except) union(result, term.getValue().signum() >= 0 ? lowerReasons[id] : upperReasons[id]);
        }
        return result;
    }

    private static void union(BitSet into, BitSet from) {
        if (from != null) into.or(from);
    }

    private boolean finish(boolean value) {
        complete = true;
        blocked = value;
        close();
        return true;
    }

    @Override
    public void close() {
        if (parameters != null) parameters.close();
        parameters = null;
        candidate = null;
        ratios = null;
        budget.release(memory);
        memory = 0;
    }
}
