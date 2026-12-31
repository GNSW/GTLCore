// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * Exact knapsack separation on unit-width integer domains. Shift each term
 * to its cheapest endpoint, leaving a nonnegative literal. Terms outside
 * the cover retain their original constraints and domains.
 */
final class CountCoverCuts implements AutoCloseable {
    private record Literal(int id, int sign, BigInteger weight, BigInteger offset,
                           ExactRational value, ExactRational ratio) {}

    private static final Comparator<Literal> BY_WEIGHT = Comparator.comparing(Literal::weight);
    private static final List<Comparator<Literal>> ORDERS = List.of(
            Comparator.comparing(Literal::ratio).thenComparingInt(Literal::id),
            Comparator.comparing(Literal::value).reversed().thenComparingInt(Literal::id),
            BY_WEIGHT.reversed().thenComparingInt(Literal::id));

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final ExactRational[] point;
    private final PlanningBudget budget;
    private final Set<ExactLinearProgram.Constraint> cuts = new LinkedHashSet<>();
    private final Set<ExactLinearProgram.Constraint> lifted = new HashSet<>();
    private long memory, scratch;
    private int cursor, order;
    private boolean complete, uniform;
    private ExactLinearProgram.Constraint source;
    private List<Literal> literals;
    private BigInteger capacity;
    private Map<Integer, BigInteger> terms;
    private BigInteger[] minimum;
    private BigInteger bound;
    private ExactRational violation;
    private int extra;
    private boolean changed;

    CountCoverCuts(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                   ExactRational[] point, PlanningBudget budget) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.point = point;
        this.budget = budget;
        budget.checkpoint();
    }

    boolean step() {
        if (complete) return true;
        budget.checkpoint();
        try {
            if (source == null) {
                if (cursor == rows.size()) return finish();
                if (!open(rows.get(cursor++))) releaseRow();
            } else if (terms == null) {
                separate();
            } else if (extra < literals.size()) {
                lift(literals.get(extra++));
            } else {
                if (violation.signum() > 0) offer();
                terms = null;
                minimum = null;
                if (uniform || ++order == ORDERS.size()) releaseRow();
            }
        } catch (ExactRational.PrecisionLimit declined) {
            // A wide activity can defeat this optional separation, never
            // the original row or its integer assignments.
            releaseRow();
        }
        return false;
    }

    private boolean open(ExactLinearProgram.Constraint row) {
        budget.check();
        int size = row.terms().size();
        if (size < 2) return false;
        long bytes = 1024L + 640L * size;
        if (!budget.tryReserveSpare(bytes)) return false;
        scratch = bytes;
        source = row;
        literals = new ArrayList<>(size);
        capacity = row.upper();
        BigInteger sum = BigInteger.ZERO;
        uniform = true;
        order = 0;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey(), sign = term.getValue().signum();
            if (sign == 0) continue;
            BigInteger endpoint = sign > 0 ? lower[id] : upper[id];
            if (endpoint == null) return false;
            capacity = capacity.subtract(term.getValue().multiply(endpoint));
            if (upper[id] == null || !upper[id].subtract(lower[id]).equals(BigInteger.ONE)) continue;
            BigInteger offset = sign > 0 ? lower[id].negate() : upper[id];
            ExactRational value = (sign > 0 ? point[id] : point[id].negate()).add(ExactRational.of(offset));
            if (value.signum() < 0 || value.compareTo(ExactRational.ONE) > 0) return false;
            var weight = term.getValue().abs();
            if (!literals.isEmpty()) uniform &= weight.equals(literals.get(0).weight());
            var ratio = ExactRational.ONE.subtract(value).divide(ExactRational.of(weight));
            literals.add(new Literal(id, sign, weight, offset, value, ratio));
            // Zero-valued literals cannot cause today's violation, but
            // lifting them can exclude additional integer assignments.
            if (value.signum() > 0) sum = sum.add(weight);
        }
        return capacity.signum() >= 0 && sum.compareTo(capacity) > 0;
    }

    private void sort(List<Literal> list, Comparator<Literal> by) {
        list.sort((a, b) -> {
            budget.operation(SCAN, 0);
            return by.compare(a, b);
        });
    }

    private void separate() {
        if (!uniform) sort(literals, ORDERS.get(order));
        List<Literal> cover = new ArrayList<>();
        BigInteger weight = BigInteger.ZERO;
        for (Literal literal : literals) {
            budget.check();
            cover.add(literal);
            weight = weight.add(literal.weight());
            if (weight.compareTo(capacity) > 0) break;
        }
        // Discard the least active removable literals. Compact in place
        // so deleting a long prefix is linear in the cover size.
        if (!uniform) {
            sort(cover, Comparator.comparing(Literal::value).thenComparing(BY_WEIGHT));
            int kept = 0;
            for (Literal literal : cover) {
                budget.check();
                BigInteger rest = weight.subtract(literal.weight());
                if (rest.compareTo(capacity) > 0) weight = rest;
                else cover.set(kept++, literal);
            }
            cover.subList(kept, cover.size()).clear();
            sort(cover, BY_WEIGHT);
        }
        int rhs = cover.size() - 1;
        terms = new LinkedHashMap<>();
        bound = BigInteger.valueOf(rhs);
        violation = ExactRational.of(bound).negate();
        changed = false;
        // minimum[p] is the cheapest weight attaining at least p units
        // of cut activity. Initially this is a prefix of sorted unit items.
        minimum = new BigInteger[cover.size()];
        minimum[0] = BigInteger.ZERO;
        int used = 0;
        for (Literal literal : cover) {
            budget.check();
            include(literal, BigInteger.ONE);
            if (used < rhs) {
                minimum[used + 1] = minimum[used].add(literal.weight());
                used++;
            }
        }
        extra = cover.size() == literals.size() ? literals.size() : 0;
    }

    private void include(Literal literal, BigInteger profit) {
        terms.put(literal.id(), literal.sign() > 0 ? profit : profit.negate());
        bound = bound.subtract(literal.offset().multiply(profit));
        violation = violation.add(literal.value().multiply(ExactRational.of(profit)));
    }

    /** The table is monotone. Keep only activities through rhs, since the
     * previous cut already proves that no feasible subset can exceed it. */
    private void lift(Literal literal) {
        budget.check();
        if (terms.containsKey(literal.id())) return;
        if (uniform) {
            // Every additional item consumes one slot in the same cover.
            include(literal, BigInteger.ONE);
            changed = true;
            return;
        }
        int rhs = minimum.length - 1;
        int maximum = -1, high = rhs + 1;
        BigInteger remaining = capacity.subtract(literal.weight());
        while (maximum + 1 < high) {
            budget.operation(SCAN, 0);
            int middle = (maximum + high) >>> 1;
            if (minimum[middle].compareTo(remaining) <= 0) maximum = middle;
            else high = middle;
        }
        int profit = rhs - maximum;
        if (profit == 0) return;
        include(literal, BigInteger.valueOf(profit));
        changed = true;
        // An individually impossible item has profit rhs+1 and can
        // never improve the table.
        if (maximum < 0 || extra == literals.size()) return;
        for (int p = rhs; p > 0; p--) {
            budget.check();
            var candidate = minimum[Math.max(0, p - profit)].add(literal.weight());
            if (candidate.compareTo(minimum[p]) < 0) minimum[p] = candidate;
        }
    }

    private void offer() {
        budget.operations(SCAN, 0, terms.size());
        var cut = new ExactLinearProgram.Constraint(terms, bound);
        if (source.equals(cut) || cuts.contains(cut)) return;
        long bytes = 320L + 128L * terms.size();
        if (!budget.tryReserveSpare(bytes)) return;
        memory += bytes;
        cuts.add(cut);
        if (changed) {
            lifted.add(cut);
            budget.exportProof(sink -> {
                long scans = 2L * lower.length + source.terms().size() + cut.terms().size();
                if (!sink.prepare(scans, 128L + 16L * scans)) return;
                sink.add(new CountProof.Knapsack("sequential_cover_lifting", lower.length,
                        CountProof.row(source), Arrays.asList(lower), Arrays.asList(upper), CountProof.row(cut)));
            });
        }
    }

    private boolean finish() {
        complete = true;
        if (!cuts.isEmpty()) {
            if (lifted.size() != cuts.size() && budget.proofJournal() != null)
                CountProof.exportCuts(budget, "knapsack_cover", rows, lower, upper, cuts(), lifted);
            budget.note("count_cover_cuts", "violated_covers=" + cuts.size() + "; lifted=" + lifted.size());
        }
        return true;
    }

    List<ExactLinearProgram.Constraint> cuts() {
        return List.copyOf(cuts);
    }

    private void releaseRow() {
        source = null;
        terms = null;
        minimum = null;
        literals = null;
        budget.release(scratch);
        scratch = 0;
    }

    @Override
    public void close() {
        complete = true;
        releaseRow();
        budget.release(memory);
        memory = 0;
    }
}
