// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Inventory-scoped certificates. The owner alone publishes and takes
 * immutable snapshots. Cache pressure may discard redundant aliases first. */
final class CountConflictPool implements AutoCloseable, PlanningBudget.Reclaimable {
    // A settled fact does not depend on the lifetime of the optional index.
    private static final List<CountConflict> ROOT = List.of(new CountConflict(List.of()));

    private static final class Entry {
        final CountConflict conflict;
        final Map<ExactLinearProgram.RowKey, BigInteger> rows = new LinkedHashMap<>();
        final long bytes, signature;
        long revision;
        long activity;

        Entry(CountConflict conflict, long bytes) {
            this.conflict = conflict;
            this.bytes = bytes;
            long bits = 0;
            for (var row : conflict.assumptions()) {
                var key = row.key();
                rows.put(key, row.upper());
                bits |= 1L << key.hashCode();
            }
            signature = bits;
        }

        /** This forbidden conjunction excludes every point excluded by other. */
        boolean subsumes(Entry other, PlanningBudget budget) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (rows.size() > other.rows.size() || (signature & other.signature) != signature) return false;
            for (var row : rows.entrySet()) {
                budget.operation(PlanningBudget.Operation.INTEGER, row.getValue().bitLength());
                BigInteger bound = other.rows.get(row.getKey());
                // Hashes only reject impossible matches. Every retained
                // implication uses equal coefficients and an exact bound.
                if (bound == null || bound.compareTo(row.getValue()) > 0) return false;
            }
            return true;
        }
    }

    private final Map<CountConflict, Entry> entries = new LinkedHashMap<>();
    private final Map<ExactLinearProgram.RowKey, Set<Entry>> index = new HashMap<>();
    private final Map<CountConflict, Long> aliases = new LinkedHashMap<>();
    private final PlanningBudget budget;
    private List<CountConflict> cached = List.of();
    private long memory, learned, reused, evicted, subsumed, revision;

    CountConflictPool(PlanningBudget budget) {
        this.budget = budget;
    }

    void add(Collection<CountConflict> proofs) { admit(proofs); }

    /** Zero if settled, otherwise retry when this much room is available. */
    long admit(Collection<CountConflict> proofs) {
        if (proofs.isEmpty() || cached == ROOT) return 0;
        budget.checkpoint();
        // No allocation or comparison pass may hide a finished proof.
        for (var conflict : proofs) if (conflict.assumptions().isEmpty()) {
            clear();
            cached = ROOT;
            learned++;
            revision++;
            return 0;
        }
        long retry = 0;
        for (var conflict : proofs) {
            budget.checkpoint();
            if (entries.containsKey(conflict) || aliases.containsKey(conflict)) continue;
            long bytes = retainedBytes(conflict);
            if (!budget.tryReserveSpare(bytes)) {
                if (retry == 0 || bytes < retry) retry = bytes;
                continue;
            }
            boolean retained = false;
            try {
                Entry next = new Entry(conflict, bytes);
                // A nonempty covering conjunction must share at least one row.
                // Conversely a covered conjunction must contain even the rarest
                // new row. Choose postings or a full scan by actual incidence.
                Set<Entry> rarest = null;
                long visits = 0;
                for (var key : next.rows.keySet()) {
                    Set<Entry> hits = index.getOrDefault(key, Set.of());
                    if (rarest == null || hits.size() < rarest.size()) rarest = hits;
                    visits += hits.size();
                }
                if (covered(next, visits)) {
                    long indexBytes = 256L * conflict.assumptions().size();
                    aliases.put(conflict, bytes - indexBytes);
                    budget.release(indexBytes);
                    memory += bytes - indexBytes;
                    retained = true;
                    subsumed++;
                    continue;
                }
                var redundant = new ArrayList<Entry>();
                for (Entry old : rarest) if (next.subsumes(old, budget)) redundant.add(old);

                // Finish all charged comparisons before publishing replacements.
                // Existing aliases remain covered by transitivity.
                for (Entry old : redundant) {
                    entries.remove(old.conflict);
                    unlink(old);
                    subsumed++;
                }
                for (var key : next.rows.keySet())
                    index.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(next);
                entries.put(conflict, next);
                memory += bytes;
                retained = true;
                cached = null;
                next.revision = ++revision;
                learned++;
            } finally {
                if (!retained) budget.release(bytes);
            }
        }
        return retry;
    }

    private boolean covered(Entry next, long visits) {
        if (visits >= entries.size()) {
            for (Entry old : entries.values()) if (old.subsumes(next, budget)) return true;
        } else {
            for (var key : next.rows.keySet())
                for (Entry old : index.getOrDefault(key, Set.of()))
                    if (old.subsumes(next, budget)) return true;
        }
        return false;
    }

    long evictions() { return evicted; }

    List<CountConflict> since(long version) {
        if (version == revision) return List.of();
        if (version <= 0 || cached == ROOT) return snapshot();
        var result = new ArrayList<CountConflict>();
        for (var value : snapshot()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (entries.get(value).revision > version) result.add(value);
        }
        return result;
    }

    private long retainedBytes(CountConflict conflict) {
        long bytes = 384;
        for (var row : conflict.assumptions()) bytes += 448 + rowBytes(row, budget);
        return bytes;
    }

    static long rowBytes(ExactLinearProgram.Constraint row, PlanningBudget budget) {
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        long bytes = integerBytes(row.upper());
        for (BigInteger value : row.terms().values()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            bytes += 128 + integerBytes(value);
        }
        return bytes;
    }

    private static long integerBytes(BigInteger value) {
        return 64L + 4L * ((value.bitLength() + 31L) / 32);
    }

    private void unlink(Entry entry) {
        for (var key : entry.rows.keySet()) {
            var hits = index.get(key);
            hits.remove(entry);
            if (hits.isEmpty()) index.remove(key);
        }
        memory -= entry.bytes;
        budget.release(entry.bytes);
        cached = null;
    }

    void used(Collection<CountConflict> conflicts) {
        budget.checkpoint();
        for (var conflict : conflicts) {
            var entry = entries.get(conflict);
            if (entry != null) {
                if (entry.activity != Long.MAX_VALUE) entry.activity++;
                reused++;
                cached = null;
            }
        }
    }

    List<CountConflict> snapshot() {
        budget.checkpoint();
        if (cached == null) {
            var ordered = new ArrayList<>(entries.values());
            ordered.sort(Comparator.<Entry>comparingLong(e -> e.activity).reversed());
            var result = new ArrayList<CountConflict>(ordered.size());
            for (Entry value : ordered) result.add(value.conflict);
            cached = List.copyOf(result);
        }
        return cached;
    }

    boolean isEmpty() { return cached != ROOT && entries.isEmpty(); }
    long revision() { return revision; }

    @Override
    public void trim(long request, PlanningBudget.Pressure level) {
        if (level != PlanningBudget.Pressure.CACHE || memory == 0) return;
        for (var it = aliases.values().iterator(); it.hasNext() && budget.shortage(request) > 0;) {
            long bytes = it.next();
            it.remove();
            budget.release(bytes);
            memory -= bytes;
        }
        if (!aliases.isEmpty()) return;
        // All aliases are gone before withdrawing any covering proof.
        // Deletion invalidates both incremental consumers and prefix indices.
        for (var it = entries.values().iterator(); it.hasNext() && budget.shortage(request) > 0;) {
            Entry old = it.next();
            it.remove();
            unlink(old);
            evicted++;
            revision++;
        }
    }

    void report() {
        if (learned > 0) budget.note("count_conflict_pool", "learned=" + learned + "; used=" + reused +
                "; retained=" + entries.size() + "; evicted=" + evicted + "; subsumed=" + subsumed +
                "; aliases=" + aliases.size() + "; bytes=" + memory);
    }

    private void clear() {
        entries.clear();
        index.clear();
        aliases.clear();
        cached = List.of();
        budget.release(memory);
        memory = 0;
    }

    @Override
    public void close() {
        if (!isEmpty()) revision++;
        clear();
    }
}
