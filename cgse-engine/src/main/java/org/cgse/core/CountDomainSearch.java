// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Small finite integer domains encoded by ordered bound literals x >= lower+k,
 * as in CP/SAT order encodings. Either the full encoding fits the Boolean
 * backend or the unchanged integer model goes to lazy bound propagation.
 */
final class CountDomainSearch implements CountContinuation.WithProof {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private int[] start, width, owner;
    private Encoding encoding;
    private final CountMapping.Archive learned;
    private CountCdcl search;
    private CountLcg lazy;
    private CountSymmetry symmetry;
    private boolean symmetryAttempted;
    private BigInteger[] counts;
    private long memory, work;
    private boolean complete, infeasible;

    CountDomainSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                      PlanningBudget budget) {
        this(rows, lower, upper, budget, CountCdcl.Branching.ACTIVITY);
    }

    CountDomainSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                      PlanningBudget budget, CountCdcl.Branching branching) {
        original = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        learned = new CountMapping.Archive(budget);
        // The source map exists even if most columns are fixed. The order
        // encoding itself is priced using its nonzero widths, below.
        long index = 64L + 16L * lower.length;
        if (!budget.tryReserve(index)) { complete = true; return; }
        memory = index;
        long before = budget.threadSearchTicks();
        try {
            start = new int[lower.length];
            width = new int[lower.length];
            int variables = 0, links = 0;
            for (int i = 0; i < lower.length; i++) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                start[i] = variables;
                if (lower[i].equals(upper[i])) continue;
                BigInteger span = upper[i] == null ? null : upper[i].subtract(lower[i]);
                if (span != null && span.signum() < 0) {
                    complete = true;
                    return;
                }
                if (span == null || span.bitLength() > 31 || span.intValue() > Integer.MAX_VALUE - variables) {
                    compact();
                    return;
                }
                width[i] = span.intValueExact();
                variables += width[i];
                links += width[i] - 1;
            }
            // Every adjacent pair of ordered literals adds one two-term row.
            // Size and price the matrix actually handed to the PB solver.
            if (links > Integer.MAX_VALUE - 8L - rows.size()) { compact(); return; }
            int encodedRows = rows.size() + links;
            if (!CountCdcl.supportsShape(variables, encodedRows, 0)) {
                compact();
                return;
            }
            long terms = 2L * links;
            for (var row : rows) for (int id : row.terms().keySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                terms += width[id];
            }
            long pb = CountCdcl.workspace(variables, encodedRows, terms);
            long bytes = 2048 + 256L * variables + 192L * encodedRows;
            if (pb == Long.MAX_VALUE || terms > (Long.MAX_VALUE - bytes) / 128L) { compact(); return; }
            bytes += 128L * terms;
            // A fitting matrix alone is useless if it crowds out its own
            // solver. Keep the original domain available for lazy bounds.
            if (pb > budget.availableBytes() - bytes || !budget.tryReserveSpare(bytes)) {
                compact();
                return;
            }
            memory += bytes;
            owner = new int[variables];
            encoding = new Encoding(branching, encodedRows);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        } finally { work += charges.addSearch(budget, before); }
    }

    private void compact() {
        start = width = null;
        budget.release(memory);
        memory = 0;
        lazy = new CountLcg(original, lower, upper, budget);
    }

    // A single variable can expand into thousands of bound literals.
    // Retain both the implication cursor and the partially translated row.
    private final class Encoding {
        final CountCdcl.Branching branching;
        final List<ExactLinearProgram.Constraint> rows;
        int column, row, offset;
        BigInteger bound;
        Map<Integer, BigInteger> entries;
        Iterator<Map.Entry<Integer, BigInteger>> terms;
        Map.Entry<Integer, BigInteger> term;

        Encoding(CountCdcl.Branching branching, int rowCount) {
            this.branching = branching;
            rows = new ArrayList<>(rowCount);
        }

        void advance() {
            while (column < width.length) {
                if (offset == width[column]) { offset = 0; column++; continue; }
                budget.check();
                int id = start[column] + offset++;
                owner[id] = column;
                if (offset > 1) rows.add(new ExactLinearProgram.Constraint(Map.of(
                        id, BigInteger.ONE, id - 1, BigInteger.ONE.negate()), BigInteger.ZERO));
                if (budget.yieldRequested()) return;
            }
            while (row < original.size()) {
                if (terms == null) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    terms = original.get(row).terms().entrySet().iterator();
                    bound = original.get(row).upper();
                    entries = new LinkedHashMap<>();
                }
                while (term != null || terms.hasNext()) {
                    if (term == null) {
                        term = terms.next();
                        budget.check();
                        bound = bound.subtract(term.getValue().multiply(lower[term.getKey()]));
                    }
                    int id = term.getKey();
                    while (offset < width[id]) {
                        budget.check();
                        entries.put(start[id] + offset++, term.getValue());
                        if (budget.yieldRequested()) return;
                    }
                    offset = 0;
                    term = null;
                    if (budget.yieldRequested()) return;
                }
                rows.add(new ExactLinearProgram.Constraint(entries, bound));
                terms = null;
                entries = null;
                row++;
                if (budget.yieldRequested()) return;
            }
            var low = new BigInteger[owner.length];
            var high = new BigInteger[owner.length];
            Arrays.fill(low, BigInteger.ZERO);
            Arrays.fill(high, BigInteger.ONE);
            search = new CountCdcl(rows, low, high, budget, branching);
            symmetryAttempted = branching != CountCdcl.Branching.ACTIVITY;
            encoding = null;
        }
    }

    public boolean step() {
        if (complete) return true;
        long before = budget.threadSearchTicks();
        try (var scope = budget.retained(learned)) { return advance(); }
        finally { work += charges.addSearch(budget, before); }
    }

    private boolean advance() {
        if (encoding != null) { encoding.advance(); return false; }
        if (symmetry != null) {
            if (!symmetry.step()) return false;
            counts = symmetry.counts();
            infeasible = symmetry.infeasible();
            symmetry.close();
            symmetry = null;
            complete = true;
            // Clauses using lex leaders are scoped to the canonical view.
            // They must never enter the original execution-conflict pool.
            return true;
        }
        if (lazy != null) {
            if (!lazy.step()) return false;
            counts = lazy.counts();
            infeasible = lazy.infeasible();
            if (counts == null && !infeasible && !learned.collect(lazy, lazy::learnedConflicts, null)) return false;
            lazy.close();
            lazy = null;
            complete = true;
            return true;
        }
        if (!search.step()) return false;
        var binary = search.counts();
        infeasible = search.infeasible();
        if (binary != null) {
            var decoded = lower.clone();
            for (int i = 0; i < lower.length; i++) for (int k = 0; k < width[i]; k++) {
                budget.check();
                if (k > 0 && binary[start[i] + k].compareTo(binary[start[i] + k - 1]) > 0) throw new IllegalStateException("Nonmonotone order encoding");
                decoded[i] = decoded[i].add(binary[start[i] + k]);
            }
            for (int i = 0; i < decoded.length; i++) if (decoded[i].compareTo(lower[i]) < 0 || upper[i] != null && decoded[i].compareTo(upper[i]) > 0)
                throw new IllegalStateException("Integer encoding violates original domain");
            for (var row : original) {
                BigInteger sum = BigInteger.ZERO;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    sum = sum.add(term.getValue().multiply(decoded[term.getKey()]));
                }
                if (sum.compareTo(row.upper()) > 0) throw new IllegalStateException("Integer encoding violates original row");
            }
            counts = decoded;
        }
        // Learned clauses are for continuing an unresolved search. Once
        // a checked point is available, yield it before optional mapping.
        if (counts == null && !infeasible &&
                !learned.literals(search, search::learnedConflicts, this::decode)) return false;
        if (counts == null && !infeasible && !symmetryAttempted && owner.length == lower.length) {
            symmetryAttempted = true;
            search.close();
            search = null;
            symmetry = new CountSymmetry(original, lower, upper, budget);
            return false;
        }
        complete = true;
        budget.note("count_order_encoding", "variables=" + lower.length + "->" + owner.length + "; trial=false; witness=" + (counts != null) + "; proven_infeasible=" + infeasible);
        return true;
    }

    private CountConflict decode(CountConflict conflict) {
        var assumptions = new ArrayList<ExactLinearProgram.Constraint>();
        for (var row : conflict.assumptions()) {
            budget.check();
            if (row.terms().size() != 1) return null;
            var term = row.terms().entrySet().iterator().next();
            int literal = term.getKey(), id = owner[literal];
            boolean minimum = term.getValue().signum() < 0;
            if (!term.getValue().abs().equals(BigInteger.ONE) ||
                    !row.upper().equals(minimum ? BigInteger.ONE.negate() : BigInteger.ZERO)) return null;
            BigInteger bound = lower[id].add(BigInteger.valueOf(literal - start[id] + (minimum ? 1L : 0L)));
            assumptions.add(CountConflict.bound(id, bound, minimum));
        }
        return new CountConflict(assumptions);
    }

    public BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public boolean infeasible() {
        return infeasible;
    }

    List<CountConflict> learnedConflicts() {
        return learned.snapshot();
    }

    public long work() { return work; }
    public long progress() { return lazy != null ? lazy.progress() : search != null ? search.progress() : 0; }
    public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original.equals(rows) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override
    public void close() {
        complete = true;
        encoding = null;
        start = width = owner = null;
        if (symmetry != null) symmetry.close();
        symmetry = null;
        if (search != null) search.close();
        if (lazy != null) lazy.close();
        lazy = null;
        search = null;
        learned.close();
        budget.release(memory);
        memory = 0;
    }
}
