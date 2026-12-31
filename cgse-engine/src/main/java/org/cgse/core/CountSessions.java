// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Persistent assumptions/learned cores owned by one immutable recipe catalog. */
final class CountSessions {

    private static final long RESIDENT_BYTES = 4L << 20, PREPARATION_BYTES = 4L << 20;

    private record Column(int source, String recipe) {}
    private record Entry(List<Column> columns, List<ExactLinearProgram.Constraint> assumptions,
                         List<CountConflict> conflicts, long terms, long bytes) {}
    private record Snapshot(List<Entry> entries, long terms, long bytes) {}
    private record Matched(List<ExactLinearProgram.Constraint> assumptions, List<CountConflict> conflicts) {}

    /** Most hot proofs keep their coordinates and need only one or two material rows. */
    private static final class Matching {
        final RecipeCountModel<?> model;
        final java.util.function.LongConsumer charge;
        Map<String, Integer> ids;
        Map<Map<Integer, BigInteger>, BigInteger> bounds;
        int scanned;

        Matching(RecipeCountModel<?> model, java.util.function.LongConsumer charge) {
            this.model = model; this.charge = charge;
        }

        Matched match(Entry entry) {
            boolean identity = true;
            for (var column : entry.columns) {
                charge.accept(1);
                if (column.source >= model.recipes.size() || !column.recipe.equals(model.recipes.get(column.source).id())) {
                    identity = false; break;
                }
            }
            if (identity) return new Matched(entry.assumptions, entry.conflicts);
            if (ids == null) {
                charge.accept(model.recipes.size());
                ids = new HashMap<>();
                for (int i = 0; i < model.recipes.size(); i++)
                    if (ids.put(model.recipes.get(i).id(), i) != null) { ids.clear(); break; }
            }
            Map<Integer, Integer> coordinates = new HashMap<>();
            for (var column : entry.columns) {
                charge.accept(1);
                Integer id = ids.get(column.recipe);
                if (id == null) return null;
                coordinates.put(column.source, id);
            }
            List<ExactLinearProgram.Constraint> assumptions = new ArrayList<>();
            for (var row : entry.assumptions) assumptions.add(remap(row, coordinates, charge));
            List<CountConflict> conflicts = new ArrayList<>();
            for (var conflict : entry.conflicts) {
                List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
                for (var row : conflict.assumptions()) rows.add(remap(row, coordinates, charge));
                conflicts.add(new CountConflict(rows));
            }
            return new Matched(List.copyOf(assumptions), List.copyOf(conflicts));
        }

        boolean implies(List<ExactLinearProgram.Constraint> assumptions) {
            if (bounds == null) bounds = new HashMap<>();
            for (var row : assumptions) {
                charge.accept(1L + row.terms().size());
                while (true) {
                    var current = bounds.get(row.terms());
                    if (current != null && current.compareTo(row.upper()) <= 0) break;
                    if (scanned == model.constraints.size()) return false;
                    var next = model.constraints.get(scanned++);
                    charge.accept(1L + next.terms().size());
                    bounds.merge(next.terms(), next.upper(), BigInteger::min);
                }
            }
            return true;
        }
    }

    private volatile Snapshot retained = new Snapshot(List.of(), 0, 0);
    private boolean preparing;
    private long hits, misses, evictions;

    private static final class Stop extends RuntimeException {
        Stop() { super(null, null, false, false); }
    }

    private static void retainCharge(PlanningBudget budget, long units) {
        if (!budget.tryCacheCharge(units)) throw new Stop();
    }

    synchronized GraphCompiler.CacheEntry cacheMetrics() {
        var snapshot = retained;
        return new GraphCompiler.CacheEntry(snapshot.entries.size(), snapshot.terms,
                snapshot.bytes + (preparing ? PREPARATION_BYTES : 0), hits, misses, evictions);
    }

    <K> List<CountConflict> reuse(RecipeCountModel<K> model, PlanningBudget budget) {
        var snapshot = retained;
        List<CountConflict> result = List.of();
        // A reader may finish an immutable snapshot after a writer evicts it.
        // Charge that pinned lifetime to this request, never resurrect the entry.
        long bytes = snapshot.bytes + 512L + 128L * (model.recipes.size() + (long) model.constraints.size());
        if (!snapshot.entries.isEmpty() && budget.tryReserveSpare(bytes)) {
            try { result = reuseChecked(snapshot, model, budget); }
            finally { budget.release(bytes); }
        }
        synchronized (this) {
            if (result.isEmpty()) misses++; else hits++;
        }
        return result;
    }

    private <K> List<CountConflict> reuseChecked(Snapshot snapshot, RecipeCountModel<K> model, PlanningBudget budget) {
        var matching = new Matching(model, budget::charge);
        var stale = new ArrayList<List<CountConflict>>();
        for (var entry : snapshot.entries) {
            var matched = matching.match(entry);
            if (matched == null) continue;
            if (!matching.implies(matched.assumptions)) {
                stale.add(matched.conflicts);
                continue;
            }
            // Every retained parent matches a COMPLETE current row. A new
            // producer changes that row's left side and cannot be ignored.
            budget.exportProof(sink -> sink.addCertificate("reused_count_support", model.recipes.size(),
                    matched.assumptions, matched.conflicts, null, false));
            budget.note("count_session", "reused_cores=" + matched.conflicts.size() + "; assumptions_rechecked; support=" + entry.columns.size());
            return matched.conflicts;
        }
        // Changed models can sometimes prove the same exclusions. Try that
        // only after all direct hits, so a stale entry cannot crowd one out.
        // This is a fresh optional certificate with complete current rows.
        if (!stale.isEmpty()) {
            try { return revalidate(model, stale, budget); }
            catch (Stop declined) { /* optional cache account exhausted */ }
        }
        return List.of();
    }

    private static List<CountConflict> revalidate(RecipeCountModel<?> model, List<List<CountConflict>> stale,
                                                   PlanningBudget budget) {
        long bytes = workspace(model, budget);
        if (!budget.tryReserveSpare(bytes)) return List.of();
        try {
            for (var row : model.constraints) retainCharge(budget, row.terms().size());
            var rows = model.constraints.stream().map(CountProof::row).toList();
            for (var conflicts : stale) {
                var proof = certificate("revalidated_count_assumptions", model.recipes.size(), rows, conflicts, budget);
                if (!valid(proof, budget)) continue;
                budget.exportProof(sink -> sink.add(proof));
                budget.note("count_session", "revalidated_cores=" + conflicts.size() + "; current_model_certificate");
                return conflicts;
            }
            return List.of();
        } finally {
            budget.release(bytes);
        }
    }

    <K> void remember(RecipeCountModel<K> model, List<CountConflict> conflicts, PlanningBudget budget) {
        if (conflicts.isEmpty() || !prepare()) return;
        try {
            // Preparation is owned by the compiler. Check the actual
            // dimensions before constructing replay indices or certificates.
            long bytes = workspace(model, budget);
            if (bytes > PREPARATION_BYTES) return;
            Set<String> ids = new HashSet<>();
            for (var recipe : model.recipes) if (!ids.add(recipe.id())) return;
            var proposed = new ArrayList<CountConflict>();
            candidates: for (var conflict : conflicts) {
                retainCharge(budget, 1L + conflict.assumptions().size());
                long cost = 256L;
                for (var row : conflict.assumptions()) cost += 512L * (1L + row.terms().size());
                if (cost > PREPARATION_BYTES - bytes) continue;
                // Execution or support indicators have no persistent model
                // coordinate. Do not materialize an untrusted BitSet index.
                for (var row : conflict.assumptions()) {
                    retainCharge(budget, row.terms().size());
                    for (int id : row.terms().keySet())
                        if (id < 0 || id >= model.recipes.size()) continue candidates;
                }
                bytes += cost;
                proposed.add(conflict);
            }
            if (proposed.isEmpty() || duplicate(model, proposed, budget)) return;

            var previous = retained;
            retainCharge(budget, 1L + previous.entries.size());
            var entry = prove(model, proposed, budget);
            if (entry == null || entry.bytes > RESIDENT_BYTES) return;
            List<Entry> entries = new ArrayList<>();
            entries.add(entry);
            long totalTerms = entry.terms, totalBytes = entry.bytes, removed = 0;
            boolean full = false;
            for (var old : previous.entries) {
                if (old.columns.equals(entry.columns) && old.assumptions.equals(entry.assumptions) &&
                        entry.conflicts.containsAll(old.conflicts)) continue;
                if (full || totalBytes + old.bytes > RESIDENT_BYTES) {
                    full = true;
                    removed++;
                    continue;
                }
                entries.add(old); totalTerms += old.terms; totalBytes += old.bytes;
            }
            var next = new Snapshot(List.copyOf(entries), totalTerms, totalBytes);
            budget.checkpoint();
            synchronized (this) {
                retained = next;
                evictions += removed;
            }
        } catch (Stop ignored) {
            // Unadmitted optional writes leave older immutable entries intact.
        } finally {
            synchronized (this) { preparing = false; }
        }
    }

    private static long workspace(RecipeCountModel<?> model, PlanningBudget budget) {
        retainCharge(budget, model.recipes.size() + (long) model.constraints.size());
        long terms = 0;
        for (var row : model.constraints) terms += row.terms().size();
        return 1024L + 128L * model.recipes.size() + 256L * model.constraints.size() + 256L * terms;
    }
    private synchronized boolean prepare() {
        if (preparing) return false;
        preparing = true;
        return true;
    }

    private boolean duplicate(RecipeCountModel<?> model, List<CountConflict> conflicts, PlanningBudget budget) {
        var snapshot = retained;
        if (snapshot.entries.isEmpty()) return false;
        var matching = new Matching(model, units -> retainCharge(budget, units));
        retainCharge(budget, conflicts.size());
        for (var entry : snapshot.entries) {
            var matched = matching.match(entry);
            if (matched == null) continue;
            retainCharge(budget, conflicts.size());
            if (!matched.conflicts.containsAll(conflicts)) continue;
            if (matching.implies(matched.assumptions)) return true;
        }
        return false;
    }

    private static Entry prove(RecipeCountModel<?> model, List<CountConflict> proposed, PlanningBudget budget) {
        int variables = model.recipes.size();
        BitSet involved = new BitSet(variables);
        for (var conflict : proposed) for (var row : conflict.assumptions())
            for (int id : row.terms().keySet()) involved.set(id);
        // Start with the cheap material rows incident on a proposed
        // exclusion. They are sufficient only if independent replay agrees.
        var support = model.constraints;
        List<ExactLinearProgram.Constraint> adjacent = new ArrayList<>();
        if (!involved.isEmpty()) for (var row : support) {
            retainCharge(budget, row.terms().size());
            if (row.terms().keySet().stream().anyMatch(involved::get)) adjacent.add(row);
        }
        if (!adjacent.isEmpty() && adjacent.size() < support.size() &&
                certifies(variables, adjacent, proposed, budget)) {
            support = adjacent;
        } else if (!certifies(variables, support, proposed, budget)) {
            // Scheduling-only exclusions may accompany arithmetic facts.
            // Keep a verified prefix and test the next exclusion against it.
            List<CountConflict> accepted = new ArrayList<>();
            var rows = support.stream().map(CountProof::row).toList();
            for (var conflict : proposed) {
                accepted.add(conflict);
                if (!valid(certificate("persistent_count_assumptions", variables, rows, accepted, budget), budget))
                    accepted.remove(accepted.size() - 1);
            }
            if (accepted.isEmpty()) return null;
            proposed = accepted;
        }
        // Prepay the upper bound for capture before optional minimization.
        // An interruption here must not erase a usable verified support.
        for (var row : support) retainCharge(budget, 1L + 2L * row.terms().size());
        for (var conflict : proposed) for (var row : conflict.assumptions())
            retainCharge(budget, 1L + 2L * row.terms().size());
        try {
            for (int at = support.size() - 1; at >= 0; at--) {
                retainCharge(budget, support.size());
                var trial = new ArrayList<>(support);
                trial.remove(at);
                if (certifies(variables, trial, proposed, budget)) support = trial;
            }
        } catch (Stop exhausted) {
            // The last independently verified support is still valid.
        }
        return capture(model, support, proposed);
    }

    private static boolean certifies(int variables, List<ExactLinearProgram.Constraint> rows,
                                     List<CountConflict> conflicts, PlanningBudget budget) {
        for (var row : rows) retainCharge(budget, 1L + row.terms().size());
        return valid(certificate("retained_support_check", variables, rows.stream().map(CountProof::row).toList(),
                conflicts, budget), budget);
    }

    private static boolean valid(CountProof.Certificate proof, PlanningBudget budget) {
        return CountProof.verify(proof, budget.remainingCachePreparationWork(), units -> retainCharge(budget, units))
                == CountProof.Verdict.VERIFIED;
    }

    private static Entry capture(RecipeCountModel<?> model, List<ExactLinearProgram.Constraint> support,
                                 List<CountConflict> conflicts) {
        BitSet used = new BitSet(model.recipes.size());
        for (var row : support) {
            for (int id : row.terms().keySet()) used.set(id);
        }
        for (var conflict : conflicts) for (var row : conflict.assumptions()) {
            for (int id : row.terms().keySet()) used.set(id);
        }
        List<Column> columns = new ArrayList<>();
        for (int id = used.nextSetBit(0); id >= 0; id = used.nextSetBit(id + 1)) {
            columns.add(new Column(id, model.recipes.get(id).id()));
        }
        long terms = support.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 512L * (terms + columns.size()) + 256L * (support.size() + 1);
        for (var column : columns) bytes += 2L * column.recipe.length();
        for (var row : support) bytes += magnitudes(row);
        for (var conflict : conflicts) for (var row : conflict.assumptions())
            bytes += 512L * (1L + row.terms().size()) + magnitudes(row);
        return new Entry(List.copyOf(columns), List.copyOf(support), List.copyOf(conflicts), terms, bytes);
    }

    private static long magnitudes(ExactLinearProgram.Constraint row) {
        long bytes = (row.upper().bitLength() + 7L) / 8;
        for (var a : row.terms().values()) bytes += (a.bitLength() + 7L) / 8;
        return bytes;
    }

    private static ExactLinearProgram.Constraint remap(ExactLinearProgram.Constraint row, Map<Integer, Integer> coordinates,
                                                       java.util.function.LongConsumer charge) {
        charge.accept(1L + row.terms().size());
        Map<Integer, BigInteger> terms = new TreeMap<>();
        for (var term : row.terms().entrySet()) {
            int id = coordinates.get(term.getKey());
            terms.put(id, term.getValue());
        }
        return new ExactLinearProgram.Constraint(terms, row.upper());
    }

    private static CountProof.Certificate certificate(String scope, int variables, List<CountProof.Row> rows,
                                                       List<CountConflict> conflicts, PlanningBudget budget) {
        retainCharge(budget, 1L + variables + conflicts.size());
        for (var conflict : conflicts) for (var row : conflict.assumptions())
            retainCharge(budget, 1L + row.terms().size());
        return new CountProof.Certificate(scope, variables, rows,
                conflicts.stream().map(c -> c.assumptions().stream().map(CountProof::row).toList()).toList(), List.of(), false);
    }
}
