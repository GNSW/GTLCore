// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/** Exact pairs only, for proof engines that declined the ambient shape. */
final class CountEqualityPairs {
    final Set<ExactLinearProgram.Constraint> known = new HashSet<>();
    final List<ExactLinearProgram.Constraint> equations = new ArrayList<>();
    final List<CountProof.Row> axioms = new ArrayList<>();
    final SortedSet<Integer> active = new TreeSet<>();
    long ticks, memory;

    // This is only a rejection hint. Appending Hall or Hermite cuts makes
    // the hint stale, so fall back to inspecting the actual rows in that case.
    static final class Compiled extends ArrayList<ExactLinearProgram.Constraint> {
        private static final long serialVersionUID = 1;
        private int indexed = -1, positives, negatives;
        private long positive, negative;

        void lead(int column, int width, int sign) {
            long bit = signature(column, width);
            if (sign > 0) { positives++; positive |= bit; }
            if (sign < 0) { negatives++; negative |= bit; }
        }

        void seal() { indexed = modCount; }
        boolean fresh() { return indexed == modCount; }
        @Override public ExactLinearProgram.Constraint set(int i, ExactLinearProgram.Constraint row) {
            indexed = -1;
            return super.set(i, row);
        }
    }

    private static long signature(int id, int length) {
        return 1L << ((id ^ (id >>> 6) ^ (length * 17)) & 63);
    }

    // On success the caller takes over the reservation and includes the scan
    // in its local allowance. Every other exit leaves no retained storage.
    static CountEqualityPairs select(List<ExactLinearProgram.Constraint> rows, int variables,
                                     int maxColumns, int maxEquations, PlanningBudget budget, long allowance) {
        long limit = Math.min(4096, allowance / 4) * PlanningBudget.WORK_SCALE;
        if (variables < 2 || variables > 16384 || rows.size() > 8192 || rows.size() < 4 ||
                (long) rows.size() * PlanningBudget.Operation.SCAN.ticks > limit) return null;
        var pairs = new CountEqualityPairs();
        boolean keep = false;
        try {
            keep = pairs.collect(rows, variables, maxColumns, maxEquations, budget, limit);
            return keep ? pairs : null;
        } finally {
            if (!keep) budget.release(pairs.memory);
        }
    }

    private boolean collect(List<ExactLinearProgram.Constraint> rows, int variables, int maxColumns,
                            int maxEquations, PlanningBudget budget, long limit) {
        // Do not allocate an index for a large collection of bounds or
        // one-sided rows. Two exact pairs need two leads of each sign.
        long bytes = 4096L + 112L * rows.size() + 192L * Math.min(variables, maxColumns);
        if (budget.availableBytes() < bytes) return false;
        long potential = -1L;
        if (rows instanceof Compiled compiled && compiled.fresh()) {
            potential = compiled.positive & compiled.negative;
            if (potential == 0 || compiled.positives < 2 || compiled.negatives < 2) return false;
        } else {
            int plus = 0, minus = 0;
            long positiveLeads = 0, negativeLeads = 0;
            for (var row : rows) {
                if (!scan(budget, 1, limit)) return false;
                int size = row.terms().size();
                if (size < 2 || size > maxColumns) continue;
                var first = row.terms().entrySet().iterator().next();
                // Colliding columns can only cause an extra exact lookup.
                long bit = signature(first.getKey(), size);
                int sign = first.getValue().signum();
                if (sign > 0) { plus++; positiveLeads |= bit; }
                if (sign < 0) { minus++; negativeLeads |= bit; }
                if (plus >= 2 && minus >= 2 && (positiveLeads & negativeLeads) != 0) break;
            }
            if (plus < 2 || minus < 2 || (positiveLeads & negativeLeads) == 0) return false;
        }
        if (!reserve(budget, bytes)) return false;
        // Constraint iteration is in original column order. Only the positive
        // leading row needs an opposite lookup, and only if its lead occurs
        // with a negative sign. Neither test by itself establishes equality.
        var positive = new ArrayList<ExactLinearProgram.Constraint>();
        var negative = new BitSet(variables);
        int negatives = 0;
        outer: for (var row : rows) {
            int size = row.terms().size();
            if (!scan(budget, 1, limit)) return false;
            if (size > maxColumns || row.upper().bitLength() > 512) continue;
            if (!scan(budget, size, limit)) return false;
            for (var term : row.terms().entrySet())
                if (term.getKey() < 0 || term.getKey() >= variables || term.getValue().bitLength() > 512)
                    continue outer;
            if (!known.add(row) || size < 2) continue;
            var first = row.terms().entrySet().iterator().next();
            if ((potential & signature(first.getKey(), size)) == 0) continue;
            if (first.getValue().signum() > 0) positive.add(row);
            else if (first.getValue().signum() < 0) {
                negative.set(first.getKey());
                negatives++;
            }
        }
        if (negatives < 2 || positive.size() < 2) return false;
        for (var row : positive) {
            if (!scan(budget, 1, limit)) return false;
            if (!negative.get(row.terms().keySet().iterator().next())) continue;
            int size = row.terms().size();
            if (!scan(budget, 2 * size + 1, limit)) return false;
            var opposite = new ExactLinearProgram.RowBuilder();
            row.terms().forEach((id, value) -> opposite.add(id, value.negate()));
            var reverse = opposite.build(row.upper().negate());
            if (!known.contains(reverse)) continue;
            if (equations.size() == maxEquations || !scan(budget, 3 * size, limit) ||
                    !reserve(budget, 384L + 320L * size)) return false;
            active.addAll(row.terms().keySet());
            if (active.size() > maxColumns) return false;
            equations.add(row);
            axioms.add(CountProof.row(row));
            axioms.add(CountProof.row(reverse));
        }
        return equations.size() >= 2;
    }

    private boolean scan(PlanningBudget budget, int count, long limit) {
        if (ticks + (long) count * PlanningBudget.Operation.SCAN.ticks > limit) return false;
        ticks += budget.operations(PlanningBudget.Operation.SCAN, 0, count);
        return true;
    }

    private boolean reserve(PlanningBudget budget, long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }
}
