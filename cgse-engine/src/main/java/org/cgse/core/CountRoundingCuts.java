// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Rank-one Chvatal-Gomory separation from connected single rows,
 * pairs and triples. Each proposal is checked in original coordinates.
 */
final class CountRoundingCuts implements AutoCloseable {
    private final PlanningBudget budget;
    private final BigInteger[] lower;
    private final ExactRational[] point;
    private final List<ExactLinearProgram.Constraint> rows;
    private final List<ExactLinearProgram.Constraint> selected = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final Set<ExactLinearProgram.Constraint> known = new HashSet<>();
    private final Map<ExactLinearProgram.Constraint, ExactRational> slack = new HashMap<>();
    private final Map<Integer, List<Integer>> postings = new HashMap<>();
    private final BitSet neighbours = new BitSet(), extension = new BitSet();
    private long memory, attempts;
    private int index, arity, first, second = -1, third = -1;
    private boolean complete;

    CountRoundingCuts(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower,
                      ExactRational[] point, PlanningBudget budget) {
        this.budget = budget;
        this.lower = lower;
        this.point = point;
        this.rows = rows;
        long entries = rows.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 4096L + 512L * lower.length + 256L * rows.size() + 48L * entries;
        if (!budget.tryReserve(bytes)) complete = true;
        else memory = bytes;
    }

    boolean step() {
        if (complete) return true;
        try {
            budget.check();
            if (index < rows.size()) {
                var row = rows.get(index++);
                if (!known.add(row) || row.terms().size() < 2) return false;
                var scale = row.terms().values().stream().map(BigInteger::abs).max(BigInteger::compareTo).orElseThrow();
                if (scale.signum() == 0) return false;
                var gap = ExactRational.of(row.upper()).subtract(activity(row));
                slack.put(row, gap.divide(ExactRational.of(scale)));
                selected.add(row);
                return false;
            }
            if (arity == 0) {
                selected.sort((a, b) -> {
                    budget.check();
                    return slack.get(a).compareTo(slack.get(b));
                });
                slack.clear();
                for (int i = 0; i < selected.size(); i++) for (int id : selected.get(i).terms().keySet()) {
                    budget.check();
                    // A shared coordinate at its lower bound contributes
                    // zero after translation. At this point separate sums
                    // dominate joining two rows through that term alone.
                    if (!point[id].equals(ExactRational.of(lower[id])))
                        postings.computeIfAbsent(id, unused -> new ArrayList<>()).add(i);
                }
                arity = 1;
            }
            if (first == selected.size()) {
                // Let the LP consume a separated family before trying
                // longer sums on the same fractional point.
                if (!cuts.isEmpty() || arity == 3 || arity >= selected.size()) return finish();
                arity++;
                first = 0;
            }
            if (arity == 1) return separate(first++);
            if (second < 0) {
                neighbours.clear();
                incident(first, neighbours);
                second = neighbours.nextSetBit(first + 1);
                if (second < 0) {
                    first++;
                    return false;
                }
            }
            int partner = second;
            if (arity == 2) {
                int root = first;
                advancePair();
                return separate(root, partner);
            }
            if (third < 0) {
                extension.clear();
                extension.or(neighbours);
                incident(partner, extension);
                extension.clear(partner);
                third = extension.nextSetBit(first + 1);
            }
            // The lower indexed neighbour owns a triangle. A path may
            // have its central vertex after both ends in the input.
            while (third >= 0 && third < partner && neighbours.get(third)) {
                budget.check();
                third = extension.nextSetBit(third + 1);
            }
            if (third < 0) {
                advancePair();
                return false;
            }
            int last = third;
            third = extension.nextSetBit(last + 1);
            int root = first;
            if (third < 0) advancePair();
            return separate(root, partner, last);
        } catch (ExactRational.PrecisionLimit stop) {
            return finish();
        }
    }

    private void advancePair() {
        second = neighbours.nextSetBit(second + 1);
        if (second < 0) first++;
    }

    private void incident(int id, BitSet result) {
        for (int column : selected.get(id).terms().keySet()) {
            for (int candidate : postings.getOrDefault(column, List.of())) {
                budget.check();
                result.set(candidate);
            }
        }
    }

    private boolean separate(int... combination) {
        attempts++;
        Map<Integer, BigInteger> sum = new TreeMap<>();
        BigInteger bound = BigInteger.ZERO;
        for (int id : combination) {
            var row = selected.get(id);
            bound = bound.add(row.upper());
            for (var term : row.terms().entrySet()) {
                budget.check();
                sum.merge(term.getKey(), term.getValue(), BigInteger::add);
            }
        }
        BigInteger shifted = bound;
        for (var term : sum.entrySet()) {
            budget.check();
            shifted = shifted.subtract(term.getValue().multiply(lower[term.getKey()]));
        }
        Set<BigInteger> divisors = new LinkedHashSet<>(List.of(BigInteger.TWO, BigInteger.valueOf(3), BigInteger.valueOf(5), BigInteger.valueOf(7)));
        BigInteger gcd = BigInteger.ZERO;
        for (var value : sum.values()) gcd = gcd.gcd(value);
        if (gcd.compareTo(BigInteger.ONE) > 0) divisors.add(gcd);
        sum.values().stream().map(BigInteger::abs).filter(v -> v.compareTo(BigInteger.ONE) > 0)
                .distinct().sorted().forEach(divisors::add);
        for (var divisor : divisors) {
            Map<Integer, BigInteger> terms = new TreeMap<>();
            BigInteger rhs = IntegerBounds.floor(shifted, divisor);
            for (var term : sum.entrySet()) {
                budget.check();
                BigInteger coefficient = IntegerBounds.floor(term.getValue(), divisor);
                if (coefficient.signum() != 0) terms.put(term.getKey(), coefficient);
                rhs = rhs.add(coefficient.multiply(lower[term.getKey()]));
            }
            var cut = new ExactLinearProgram.Constraint(terms, rhs);
            if (known.contains(cut) || activity(cut).compareTo(ExactRational.of(rhs)) <= 0) continue;
            var axioms = new ArrayList<CountProof.Row>();
            var multipliers = new ArrayList<BigInteger>();
            for (int id : combination) {
                var row = selected.get(id);
                axioms.add(new CountProof.Row(row.terms(), row.upper()));
                multipliers.add(BigInteger.ONE);
            }
            for (int i = 0; i < lower.length; i++) {
                budget.check();
                axioms.add(new CountProof.Row(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
                multipliers.add(BigInteger.ZERO);
            }
            var proof = new CountProof.Rounding("aggregated_integer_rounding", lower.length, axioms, multipliers, divisor,
                    Arrays.asList(lower), new CountProof.Row(terms, rhs));
            if (CountProof.replay(proof, budget, CountProof::verify) != CountProof.Verdict.VERIFIED) continue;
            long bytes = 256L + 128L * terms.size();
            if (!budget.tryReserve(bytes)) return finish();
            memory += bytes;
            cuts.add(cut);
            known.add(cut);
            budget.exportProof(sink -> sink.add(proof));
        }
        return false;
    }

    private ExactRational activity(ExactLinearProgram.Constraint row) {
        ExactRational value = ExactRational.ZERO;
        for (var term : row.terms().entrySet()) {
            budget.check();
            value = value.add(point[term.getKey()].multiply(ExactRational.of(term.getValue())));
        }
        return value;
    }

    private boolean finish() {
        complete = true;
        if (!cuts.isEmpty()) budget.note("count_rounding_cuts", "verified_cuts=" + cuts.size() + "; combinations=" + attempts);
        return true;
    }

    List<ExactLinearProgram.Constraint> cuts() {
        return List.copyOf(cuts);
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
