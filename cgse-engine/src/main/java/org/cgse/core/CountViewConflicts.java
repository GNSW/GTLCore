// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Predicate;

/** Guarded nogoods owned by one immutable count model. */
final class CountViewConflicts extends CountViewFacts {

    // These bounds belong only to the persisted CountAffineConflictProof format.
    private static final int ARCHIVE_ATOMS = 16;

    private record Fact(Object origin, CountConflict conflict, CountProof.Certificate source, List<CountProof.Row> mapping) {}

    private final List<Fact> facts = new ArrayList<>();
    private final Set<CountConflict> known = new HashSet<>();
    private CountViewConflicts(PlanningBudget budget, CountModelViews.View original) {
        super(budget, original);
    }

    static CountViewConflicts create(PlanningBudget budget, CountModelViews.View original) {
        Objects.requireNonNull(original);
        return budget.tryReserveAfterCache(OWNER_BYTES) ? new CountViewConflicts(budget, original) : null;
    }

    int version() {
        return facts.size();
    }

    /** The caller must establish view ownership and that the engine uses exactly view.rows(). */
    void publish(CountModelViews.View view, BigInteger[] lower, BigInteger[] upper,
                 List<CountConflict> learned, int from, Object origin) {
        publish(view, lower, upper, learned, new CountFactCursor(from), origin);
    }

    void publish(CountModelViews.View view, BigInteger[] lower, BigInteger[] upper,
                 List<CountConflict> learned, CountFactCursor cursor, Object origin) {
        cursor.bind(this, view, origin, true);
        if (!cursor.ready(learned.size(), budget)) return;
        var journal = budget.proofJournal();
        if (!exportable(view) || lower.length != view.lower().length || upper.length != lower.length ||
                journal != null && !archivable(view)) {
            cursor.next = learned.size();
            return;
        }
        Coordinate[] lift = view.substitution() == null ? null : lift(view, cursor);
        if (view.substitution() != null && lift == null) return;
        List<ExactLinearProgram.Constraint> guards = new ArrayList<>();
        try (var premises = new Visit(cursor)) {
            // Only bounds stronger than the declared domain are additional premises.
            if (lower != view.lower() || upper != view.upper()) {
                long bytes = 0;
                for (int i = 0; i < lower.length; i++) {
                    budget.check();
                    if (lower[i].compareTo(view.lower()[i]) > 0) {
                        if (!premises.workspace(bytes += 448L + words(lower[i]))) return;
                        guards.add(bound(i, true, lower[i]));
                    }
                    if (upper[i] != null && (view.upper()[i] == null || upper[i].compareTo(view.upper()[i]) < 0)) {
                        if (!premises.workspace(bytes += 448L + words(upper[i]))) return;
                        guards.add(bound(i, false, upper[i]));
                    }
                }
            }
            int before = facts.size(), start = cursor.next;
            for (; cursor.next < learned.size(); cursor.advance()) {
                budget.check();
                if (cursor.next != start && budget.yieldRequested()) break;
                var assumptions = learned.get(cursor.next).assumptions();
                long count = (long) assumptions.size() + guards.size();
                if (count > Integer.MAX_VALUE - 8L) continue;
                try (var visit = new Visit(cursor)) {
                    long workspace = 256L + 1024L * count;
                    if (!visit.workspace(workspace)) break;
                    List<ExactLinearProgram.Constraint> guarded = new ArrayList<>((int) count);
                    guarded.addAll(guards);
                    guarded.addAll(assumptions);
                    CountConflict source = canonical(guarded, lower.length);
                    if (source == null || journal != null && source.assumptions().size() > ARCHIVE_ATOMS) continue;
                    CountConflict value = source;
                    if (lift != null) {
                        value = translate(source, lift, view.substitution().coordinates().size(), visit, workspace);
                        if (cursor.waiting()) break;
                    }
                    if (value == null || known.contains(value)) continue;
                    long bytes = 256L + 512L * value.assumptions().size();
                    for (var row : value.assumptions()) bytes += words(row.upper());
                    if (journal != null) bytes += proofBytes(view);
                    if (!visit.retain(bytes)) break;
                    var proof = journal == null ? null : CountAffineConflictProof.clause(lower.length,
                            CountAffineProof.axioms(view), source.assumptions().stream().map(CountProof::row).toList());
                    facts.add(new Fact(origin, value, proof, proof == null ? List.of() : CountAffineProof.mapping(view)));
                    known.add(value);
                }
            }
            if (facts.size() > before)
                budget.note("count_view_conflicts", "origin=" + view.name() + "; published=" + (facts.size() - before) +
                        "; guards=" + guards.size() + "; version=" + facts.size() + "; scope=owned_count_model");
        }
    }

    private boolean archivable(CountModelViews.View view) {
        if (view.lower().length > 1024) return false;
        long axioms = view.rows().size() + (long) view.lower().length;
        for (int i = 0; i < view.lower().length; i++) {
            budget.check();
            if (view.lower()[i].signum() < 0) return false;
            if (view.upper()[i] != null) axioms++;
        }
        return axioms <= 4096;
    }

    private CountConflict translate(CountConflict source, Coordinate[] lift, int variables, Visit visit, long bytes) {
        var mapped = new ArrayList<ExactLinearProgram.Constraint>();
        for (var row : source.assumptions()) {
            budget.check();
            var term = row.terms().entrySet().iterator().next();
            Coordinate coordinate = lift[term.getKey()];
            if (coordinate == null) return null;
            bytes += words(coordinate.scale()) + words(coordinate.offset()) + words(row.upper());
            if (!visit.workspace(bytes)) return null;
            var sign = term.getValue().multiply(BigInteger.valueOf(coordinate.scale().signum()));
            var rhs = coordinate.scale().abs().multiply(row.upper()).add(sign.multiply(coordinate.offset()));
            mapped.add(new ExactLinearProgram.Constraint(Map.of(coordinate.original(), sign), rhs));
        }
        return canonical(mapped, variables);
    }

    int transfer(CountModelViews.View view, int after, Object consumer, Predicate<CountConflict> accept) {
        return transfer(view, new CountFactCursor(after), consumer, accept);
    }

    int transfer(CountModelViews.View view, CountFactCursor cursor, Object consumer,
                 Predicate<CountConflict> accept) {
        cursor.bind(this, view, consumer, false);
        var journal = budget.proofJournal();
        if (!cursor.ready(facts.size(), budget)) return 0;
        if (!exportable(view)) { cursor.next = facts.size(); return 0; }
        int after = cursor.next;
        int imported = 0;
        for (; cursor.next < facts.size(); cursor.advance()) {
            budget.check();
            if (cursor.next != after && budget.yieldRequested()) break;
            Fact fact = facts.get(cursor.next);
            if (fact.origin == consumer) continue;
            try (var visit = new Visit(cursor)) {
                CountConflict value = fact.conflict;
                if (view.substitution() != null) {
                    long bytes = 256L + 512L * value.assumptions().size();
                    for (var atom : value.assumptions()) {
                        long mapped = mappedBytes(view, atom);
                        if (mapped < 0) { bytes = -1; break; }
                        bytes += mapped;
                    }
                    if (bytes < 0) continue;
                    if (!visit.workspace(bytes)) break;
                    value = canonical(view.substitution().conflict(value, budget).assumptions(), view.lower().length);
                    if (value == null) continue;
                }
                if (journal != null && !cursor.recorded(journal)) {
                    if (fact.source == null || !archivable(original) || !archivable(view)
                            || value.assumptions().size() > ARCHIVE_ATOMS) continue;
                    if (!visit.workspace(proofBytes(original) + proofBytes(view))) break;
                    var proof = new CountAffineConflictProof.Certificate(original.lower().length, CountAffineProof.axioms(original),
                            fact.source, fact.mapping, fact.conflict.assumptions().stream().map(CountProof::row).toList(),
                            view.lower().length, CountAffineProof.axioms(view), CountAffineProof.mapping(view),
                            value.assumptions().stream().map(CountProof::row).toList());
                    var verdict = CountProof.replay(proof, budget, CountAffineConflictProof::verify);
                    if (verdict != CountProof.Verdict.VERIFIED || !new CountProof.Export(journal, budget).add(proof)) continue;
                    cursor.recordedAt(journal);
                }
                if (accept.test(value)) imported++;
                if (cursor.waiting()) break;
            }
        }
        return imported;
    }

    /** null means unsupported or an impossible conjunction, neither of which excludes any solution. */
    private CountConflict canonical(List<ExactLinearProgram.Constraint> assumptions, int variables) {
        Map<Integer, ExactLinearProgram.Constraint> rows = new TreeMap<>();
        for (var input : assumptions) {
            budget.check();
            if (input.terms().size() > 1) return null;
            var row = CountReduction.normalize(input);
            if (row.terms().isEmpty()) {
                if (row.upper().signum() < 0) return null;
                continue;
            }
            var term = row.terms().entrySet().iterator().next();
            int id = term.getKey();
            if (id < 0 || id >= variables) return null;
            int key = 2 * id + (term.getValue().signum() > 0 ? 1 : 0);
            var old = rows.get(key);
            if (old == null || row.upper().compareTo(old.upper()) < 0) rows.put(key, row);
        }
        for (var entry : rows.entrySet()) if ((entry.getKey() & 1) == 0) {
            var upper = rows.get(entry.getKey() + 1);
            if (upper != null && entry.getValue().upper().negate().compareTo(upper.upper()) > 0) return null;
        }
        return new CountConflict(new ArrayList<>(rows.values()));
    }

    private static ExactLinearProgram.Constraint bound(int variable, boolean minimum, BigInteger value) {
        return new ExactLinearProgram.Constraint(Map.of(variable, minimum ? BigInteger.ONE.negate() : BigInteger.ONE), minimum ? value.negate() : value);
    }

    @Override
    public void close() {
        facts.clear();
        known.clear();
        super.close();
    }
}
