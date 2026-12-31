// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Predicate;

/** Exact linear consequences, certified before crossing a model's coordinate boundary. */
final class CountViewCuts extends CountViewFacts {

    private record Fact(Object origin, ExactLinearProgram.Constraint row, CountProof.Derivation source, List<CountProof.Row> mapping) {}

    private final List<Fact> facts = new ArrayList<>();
    private final Set<ExactLinearProgram.Constraint> known = new HashSet<>();
    private CountViewCuts(PlanningBudget budget, CountModelViews.View original) {
        super(budget, original);
    }

    static CountViewCuts create(PlanningBudget budget, CountModelViews.View original) {
        Objects.requireNonNull(original);
        return budget.tryReserveAfterCache(OWNER_BYTES) ? new CountViewCuts(budget, original) : null;
    }

    int version() {
        return facts.size();
    }

    void publish(CountModelViews.View view, List<CountLpLearning.Cut> cuts, int from, Object origin) {
        publish(view, cuts, new CountFactCursor(from), origin);
    }

    void publish(CountModelViews.View view, List<CountLpLearning.Cut> cuts, CountFactCursor cursor, Object origin) {
        cursor.bind(this, view, origin, true);
        if (!cursor.ready(cuts.size(), budget)) return;
        if (view.semantics() != CountModelViews.Semantics.EQUIVALENT || !exportable(view)) {
            cursor.next = cuts.size();
            return;
        }
        int from = cursor.next;
        var journal = budget.proofJournal();
        for (; cursor.next < cuts.size(); cursor.advance()) {
            budget.check();
            if (cursor.next != from && budget.yieldRequested()) break;
            var cut = cuts.get(cursor.next);
            try (var visit = new Visit(cursor)) {
                if (!certified(view.rows(), cut, visit)) {
                    if (cursor.waiting()) break;
                    continue;
                }
                var row = view.substitution() == null ? cut.row() : lift(view, cut.row(), cursor, visit);
                if (cursor.waiting()) break;
                if (row == null) continue;
                row = CountReduction.normalize(row);
                if (row.terms().isEmpty() && row.upper().signum() >= 0 || known.contains(row)) continue;
                long bytes = 256L + 512L * row.terms().size() + words(row.upper());
                for (var coefficient : row.terms().values()) bytes += words(coefficient);
                if (journal != null) bytes += proofBytes(view) + 128L * cut.parents().size();
                if (!visit.retain(bytes)) break;
                known.add(row);
                CountProof.Derivation proof = journal == null ? null : new CountProof.Derivation("affine_cut:" + view.name(),
                        view.lower().length, view.rows().stream().map(CountProof::row).toList(),
                        List.of(new CountProof.Combination(cut.parents(), cut.divisor(), CountProof.row(cut.row()))));
                facts.add(new Fact(origin, row, proof, proof == null ? List.of() : CountAffineProof.mapping(view)));
            }
        }
    }

    /** The proposal is not trusted: independently rebuild its nonnegative integer combination. */
    private boolean certified(List<ExactLinearProgram.Constraint> source, CountLpLearning.Cut cut, Visit visit) {
        if (cut.parents().isEmpty() || cut.divisor().signum() <= 0) return false;
        Map<Integer, BigInteger> sum = new TreeMap<>();
        BigInteger upper = BigInteger.ZERO;
        long live = 512L + words(cut.divisor());
        if (!visit.workspace(live)) return false;
        for (var parent : cut.parents().entrySet()) {
            budget.check();
            int id = parent.getKey();
            BigInteger weight = parent.getValue();
            if (id < 0 || id >= source.size() || weight.signum() < 0) return false;
            if (weight.signum() == 0) continue;
            var row = source.get(id);
            long before = words(upper);
            if (!visit.workspace(live + 256 + words(row.upper()) + words(weight))) return false;
            upper = upper.add(row.upper().multiply(weight));
            live += words(upper) - before;
            for (var term : row.terms().entrySet()) {
                budget.check();
                BigInteger old = sum.get(term.getKey());
                if (!visit.workspace(live + 512 + words(term.getValue()) + words(weight))) return false;
                var value = term.getValue().multiply(weight);
                if (old != null) {
                    live -= 256 + words(old);
                    value = value.add(old);
                }
                if (value.signum() == 0) sum.remove(term.getKey());
                else {
                    live += 256 + words(value);
                    sum.put(term.getKey(), value);
                }
            }
        }
        if (sum.size() != cut.row().terms().size()) return false;
        for (var term : sum.entrySet()) {
            budget.check();
            var qr = term.getValue().divideAndRemainder(cut.divisor());
            if (qr[1].signum() != 0 || !qr[0].equals(cut.row().terms().get(term.getKey()))) return false;
        }
        return IntegerBounds.floor(upper, cut.divisor()).equals(cut.row().upper()) &&
                visit.workspace(512L * sum.size() + live);
    }

    /** Clear all denominators with a positive multiplier; negative affine scales retain their sign. */
    private ExactLinearProgram.Constraint lift(CountModelViews.View view, ExactLinearProgram.Constraint row,
                                               CountFactCursor cursor, Visit visit) {
        Coordinate[] coordinates = lift(view, cursor);
        if (coordinates == null) return null;
        long live = 512L + words(row.upper()) + 512L * row.terms().size();
        BigInteger multiplier = BigInteger.ONE;
        for (int id : row.terms().keySet()) {
            budget.check();
            if (id < 0 || id >= coordinates.length || coordinates[id] == null) return null;
            BigInteger divisor = coordinates[id].scale().abs();
            if (!visit.workspace(live + 4 * (words(multiplier) + words(divisor)))) return null;
            multiplier = multiplier.divide(multiplier.gcd(divisor)).multiply(divisor);
        }
        BigInteger upper = row.upper().multiply(multiplier);
        Map<Integer, BigInteger> terms = new TreeMap<>();
        for (var term : row.terms().entrySet()) {
            budget.check();
            Coordinate c = coordinates[term.getKey()];
            live += words(term.getValue()) + words(multiplier);
            if (!visit.workspace(live + words(upper) + words(c.offset()))) return null;
            BigInteger coefficient = term.getValue().multiply(multiplier.divide(c.scale()));
            upper = upper.add(coefficient.multiply(c.offset()));
            terms.merge(c.original(), coefficient, BigInteger::add);
        }
        return new ExactLinearProgram.Constraint(terms, upper);
    }

    int transfer(CountModelViews.View view, int after, Object consumer, Predicate<ExactLinearProgram.Constraint> accept) {
        return transfer(view, new CountFactCursor(after), consumer, accept);
    }

    int transfer(CountModelViews.View view, CountFactCursor cursor, Object consumer,
                 Predicate<ExactLinearProgram.Constraint> accept) {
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
                var row = fact.row;
                if (view.substitution() != null) {
                    long mapped = mappedBytes(view, row);
                    if (mapped < 0) continue;
                    if (!visit.workspace(mapped)) break;
                    row = CountReduction.normalize(view.substitution().row(row, budget));
                }
                if (journal != null && !cursor.recorded(journal)) {
                    if (fact.source == null ||
                            Arrays.stream(original.lower()).anyMatch(v -> v.signum() < 0) ||
                            Arrays.stream(view.lower()).anyMatch(v -> v.signum() < 0)) continue;
                    if (!visit.workspace(proofBytes(original) + proofBytes(view))) break;
                    var proof = new CountAffineProof.Certificate(original.lower().length, CountAffineProof.axioms(original),
                            fact.source, fact.mapping, CountProof.row(fact.row), view.lower().length,
                            CountAffineProof.axioms(view), CountAffineProof.mapping(view), CountProof.row(row));
                    var verdict = CountProof.replay(proof, budget, CountAffineProof::verify);
                    if (verdict != CountProof.Verdict.VERIFIED || !new CountProof.Export(journal, budget).add(proof)) continue;
                    cursor.recordedAt(journal);
                }
                if (accept.test(row)) imported++;
                if (cursor.waiting()) break;
            }
        }
        return imported;
    }

    @Override
    public void close() {
        facts.clear();
        known.clear();
        super.close();
    }
}
