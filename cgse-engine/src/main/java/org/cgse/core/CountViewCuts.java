// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Predicate;

/** Bounded exact linear consequences, certified before crossing a model's coordinate boundary. */
final class CountViewCuts implements AutoCloseable {

    private static final int MAX_FACTS = 64, MAX_TERMS = 512, MAX_BITS = 2048;
    private static final int MAX_WIDE_FACTS = 4, MAX_PARENT_TERMS = 16384;

    private record Fact(Object origin, ExactLinearProgram.Constraint row, CountProof.Derivation source, List<CountProof.Row> mapping) {}

    private record Coordinate(int original, BigInteger scale, BigInteger offset) {}

    private final PlanningBudget budget;
    private final CountModelViews.View original;
    private final List<Fact> facts = new ArrayList<>();
    private final Set<ExactLinearProgram.Constraint> known = new HashSet<>();
    private final Map<CountModelViews.View, Coordinate[]> lifts = new IdentityHashMap<>();
    private long memory;
    private long started, allowance;
    private int wideFacts;

    private static final class Stop extends RuntimeException {

        Stop() {
            super(null, null, false, false);
        }
    }

    private void start() {
        started = budget.threadTicks();
        allowance = Math.min(65536, budget.remainingWork() / 32);
    }

    private void check() {
        if (budget.workSince(started) >= allowance) throw new Stop();
        budget.check();
    }

    private CountViewCuts(PlanningBudget budget, long bytes, CountModelViews.View original) {
        this.budget = budget;
        memory = bytes;
        this.original = original;
    }

    static CountViewCuts create(PlanningBudget budget) {
        return create(budget, null);
    }

    static CountViewCuts create(PlanningBudget budget, CountModelViews.View original) {
        long bytes = 262144; // Bounded certificate accumulation and affine lift scratch.
        return bytes <= budget.availableBytes() / 8 && budget.tryReserve(bytes) ? new CountViewCuts(budget, bytes, original) : null;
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
        if (view.semantics() != CountModelViews.Semantics.EQUIVALENT ||
                view.substitution() != null && !view.substitution().unconditional() || facts.size() >= MAX_FACTS) {
            cursor.next = cuts.size();
            return;
        }
        start();
        int from = cursor.next;
        int prepared = lifts.size();
        try {
            publishChecked(view, cuts, cursor, origin);
        } catch (Stop ignored) {
            // A complete fresh allowance could not check even one cut.
            // A newly prepared lift can make it cheaper on the next visit.
            if (from == cursor.next && prepared == lifts.size()) cursor.advance();
        }
    }

    private void publishChecked(CountModelViews.View view, List<CountLpLearning.Cut> cuts,
                                CountFactCursor cursor, Object origin) {
        var journal = budget.proofJournal();
        for (; cursor.next < cuts.size() && facts.size() < MAX_FACTS; cursor.advance()) {
            check();
            var cut = cuts.get(cursor.next);
            if (!certified(view.rows(), cut)) continue;
            var row = view.substitution() == null ? cut.row() : lift(view, cut.row(), cursor);
            if (cursor.waiting()) return;
            if (row == null || !bounded(row)) continue;
            row = CountReduction.normalize(row);
            if (row.terms().isEmpty() && row.upper().signum() >= 0 || known.contains(row)) continue;
            boolean wide = row.terms().size() > 64;
            if (wide && wideFacts >= MAX_WIDE_FACTS) continue;
            long bytes = 256L + 512L * row.terms().size() + (row.upper().bitLength() + 7L) / 8;
            if (journal != null) bytes += 512L + 192L * view.rows().size() + 384L * view.shape().terms() +
                    (view.substitution() == null ? 0 : 512L * view.substitution().coordinates().size());
            if (!cursor.reserve(budget, bytes, 8)) break;
            memory += bytes;
            known.add(row);
            CountProof.Derivation proof = journal == null ? null : new CountProof.Derivation("affine_cut:" + view.name(),
                    view.lower().length, view.rows().stream().map(CountProof::row).toList(),
                    List.of(new CountProof.Combination(cut.parents(), cut.divisor(), CountProof.row(cut.row()))));
            facts.add(new Fact(origin, row, proof, proof == null ? List.of() : CountAffineProof.mapping(view)));
            if (wide) wideFacts++;
        }
    }

    /** The proposal is not trusted: independently rebuild its nonnegative integer combination. */
    private boolean certified(List<ExactLinearProgram.Constraint> source, CountLpLearning.Cut cut) {
        if (cut.parents().isEmpty() || cut.parents().size() > 128 || cut.divisor().signum() <= 0 ||
                cut.divisor().bitLength() > MAX_BITS || !bounded(cut.row()))
            return false;
        Map<Integer, BigInteger> sum = new TreeMap<>();
        BigInteger upper = BigInteger.ZERO;
        int terms = 0;
        for (var parent : cut.parents().entrySet()) {
            check();
            int id = parent.getKey();
            BigInteger weight = parent.getValue();
            if (id < 0 || id >= source.size() || weight.signum() < 0 || weight.bitLength() > MAX_BITS) return false;
            var row = source.get(id);
            terms += row.terms().size();
            if (terms > MAX_PARENT_TERMS) return false;
            if (!bounded(row)) return false;
            upper = upper.add(row.upper().multiply(weight));
            if (upper.bitLength() > MAX_BITS) return false;
            for (var term : row.terms().entrySet()) {
                check();
                BigInteger value = sum.getOrDefault(term.getKey(), BigInteger.ZERO).add(term.getValue().multiply(weight));
                if (value.bitLength() > MAX_BITS) return false;
                if (value.signum() == 0) sum.remove(term.getKey());
                else sum.put(term.getKey(), value);
                // The scratch reservation covers at most this many live
                // coefficients, including terms cancelled by later parents.
                if (sum.size() > MAX_TERMS) return false;
            }
        }
        for (var term : sum.entrySet()) {
            check();
            var qr = term.getValue().divideAndRemainder(cut.divisor());
            if (qr[1].signum() != 0) return false;
            term.setValue(qr[0]);
        }
        return sum.equals(cut.row().terms()) && IntegerBounds.floor(upper, cut.divisor()).equals(cut.row().upper());
    }

    /** Clear all denominators with a positive multiplier; negative affine scales retain their sign. */
    private ExactLinearProgram.Constraint lift(CountModelViews.View view, ExactLinearProgram.Constraint row,
                                                CountFactCursor cursor) {
        Coordinate[] coordinates = lifts.get(view);
        if (coordinates == null) {
            long bytes = 256L + 96L * view.lower().length;
            if (!cursor.reserve(budget, bytes, 1)) return null;
            try {
                coordinates = new Coordinate[view.lower().length];
                var expressions = view.substitution().coordinates();
                for (int i = 0; i < expressions.size(); i++) {
                    check();
                    var expression = expressions.get(i);
                    if (expression.terms().size() != 1 || expression.constant().bitLength() > MAX_BITS) continue;
                    var term = expression.terms().entrySet().iterator().next();
                    int id = term.getKey();
                    if (id < 0 || id >= coordinates.length || term.getValue().signum() == 0 || term.getValue().bitLength() > MAX_BITS) continue;
                    if (coordinates[id] == null || term.getValue().abs().compareTo(coordinates[id].scale.abs()) < 0)
                        coordinates[id] = new Coordinate(i, term.getValue(), expression.constant());
                }
                lifts.put(view, coordinates);
                memory += bytes;
                bytes = 0;
            } finally {
                if (bytes != 0) budget.release(bytes);
            }
        }
        BigInteger multiplier = BigInteger.ONE;
        for (int id : row.terms().keySet()) {
            check();
            if (id < 0 || id >= coordinates.length || coordinates[id] == null) return null;
            BigInteger divisor = coordinates[id].scale.abs();
            multiplier = multiplier.divide(multiplier.gcd(divisor)).multiply(divisor);
            if (multiplier.bitLength() > MAX_BITS) return null;
        }
        BigInteger upper = row.upper().multiply(multiplier);
        Map<Integer, BigInteger> terms = new TreeMap<>();
        for (var term : row.terms().entrySet()) {
            check();
            Coordinate c = coordinates[term.getKey()];
            BigInteger coefficient = term.getValue().multiply(multiplier.divide(c.scale));
            upper = upper.add(coefficient.multiply(c.offset));
            terms.merge(c.original, coefficient, BigInteger::add);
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
        int after = cursor.next;
        int imported = 0;
        start();
        try {
            for (; cursor.next < facts.size(); cursor.advance()) {
                check();
                Fact fact = facts.get(cursor.next);
                if (fact.origin == consumer) continue;
                var row = view.substitution() == null ? fact.row : view.substitution().row(fact.row, budget);
                if (!bounded(row)) continue;
                row = CountReduction.normalize(row);
                if (journal != null && !cursor.recorded(journal)) {
                    if (original == null || fact.source == null || Arrays.stream(original.lower()).anyMatch(v -> v.signum() < 0) ||
                            Arrays.stream(view.lower()).anyMatch(v -> v.signum() < 0))
                        continue;
                    var proof = new CountAffineProof.Certificate(original.lower().length, CountAffineProof.axioms(original),
                            fact.source, fact.mapping, CountProof.row(fact.row), view.lower().length,
                            CountAffineProof.axioms(view), CountAffineProof.mapping(view), CountProof.row(row));
                    long left = Math.max(0, allowance - (budget.workSince(started)));
                    if (left <= 0) throw new Stop();
                    var verdict = CountAffineProof.verify(proof, left, budget::charge);
                    if (verdict == CountProof.Verdict.INCOMPLETE) throw new Stop();
                    if (verdict != CountProof.Verdict.VERIFIED || !new CountProof.Export(journal, budget).add(proof)) continue;
                    cursor.recordedAt(journal);
                }
                if (accept.test(row)) imported++;
                if (cursor.waiting()) break;
            }
        } catch (Stop ignored) {
            if (cursor.next == after) cursor.advance();
        }
        return imported;
    }

    private boolean bounded(ExactLinearProgram.Constraint row) {
        if (row.terms().size() > MAX_TERMS || row.upper().bitLength() > MAX_BITS) return false;
        for (var coefficient : row.terms().values()) {
            check();
            if (coefficient.bitLength() > MAX_BITS) return false;
        }
        return true;
    }

    @Override
    public void close() {
        facts.clear();
        known.clear();
        lifts.clear();
        wideFacts = 0;
        budget.release(memory);
        memory = 0;
    }
}
