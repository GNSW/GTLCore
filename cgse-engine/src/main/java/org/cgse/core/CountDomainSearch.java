// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Small finite integer domains encoded by ordered bound literals x >= lower+k,
 * as in CP/SAT order encodings. Long domains are never enumerated. An optional
 * lower-bound face of a wide domain can yield a witness but cannot export a
 * negative conclusion or a learned clause about the unrestricted model.
 */
final class CountDomainSearch implements CountContinuation.WithProof {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final List<ExactLinearProgram.Constraint> original;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final int[] start, width;
    private final List<Integer> owner = new ArrayList<>(), threshold = new ArrayList<>();
    private final List<CountConflict> learned = new ArrayList<>();
    private CountCdcl search;
    private CountLcg lazy;
    private CountSymmetry symmetry;
    private boolean symmetryAttempted;
    private BigInteger[] counts;
    private long memory, work;
    private boolean retaining, paused;
    private boolean trial, complete, infeasible;

    CountDomainSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                      PlanningBudget budget, long allowance) {
        this(rows, lower, upper, budget, allowance, CountCdcl.Branching.ACTIVITY);
    }

    CountDomainSearch(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                      PlanningBudget budget, long allowance, CountCdcl.Branching branching) {
        original = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        // Fixed columns have width zero. They shift the RHS but contribute
        // no literals. Keep the raw matrix within normal indexing limits,
        // and test the PB limits on its exact order encoding below.
        boolean projected = !CountCdcl.supportsShape(lower.length, rows.size(), 0);
        if (projected) {
            long bytes = 64L + 16L * lower.length;
            if (!CountCdcl.supportsShape(0, rows.size(), 0) ||
                    !CountModelViews.admissible(lower.length, rows.size(),
                            rows.stream().mapToLong(r -> r.terms().size()).sum(), budget) ||
                    !budget.tryReserve(bytes)) {
                start = width = null;
                complete = true;
                return;
            }
            memory = bytes;
        }
        long before = budget.threadSearchTicks();
        try {
            start = new int[lower.length];
            width = new int[lower.length];
            int variables = 0, links = 0;
            for (int i = 0; i < lower.length; i++) {
                if (projected) budget.operation(PlanningBudget.Operation.SCAN, 0);
                start[i] = variables;
                if (lower[i].equals(upper[i])) continue;
                BigInteger span = upper[i] == null ? null : upper[i].subtract(lower[i]);
                if (span == null || span.compareTo(BigInteger.valueOf(32)) > 0) {
                    compact(allowance);
                    return;
                }
                if (span.signum() < 0) {
                    complete = true;
                    return;
                }
                width[i] = span.intValueExact();
                variables += width[i];
                links += width[i] - 1;
                if (projected && !CountCdcl.supportsShape(variables, rows.size() + links, 0)) {
                    complete = true;
                    return;
                }
            }
            // Every adjacent pair of ordered literals adds one two-term row.
            // Size and price the matrix actually handed to the PB solver.
            int encodedRows = rows.size() + links;
            if (!CountCdcl.supportsShape(variables, encodedRows, 0)) {
                compact(allowance);
                return;
            }
            long terms = 2L * links;
            for (var row : rows) for (int id : row.terms().keySet()) {
                if (projected) budget.operation(PlanningBudget.Operation.SCAN, 0);
                terms += width[id];
                if (!CountCdcl.supportsShape(variables, encodedRows, terms)) {
                    compact(allowance);
                    return;
                }
            }
            long bytes = 2048 + 256L * variables + 192L * encodedRows + 128L * terms;
            if (!budget.tryReserve(bytes)) {
                complete = true;
                return;
            }
            memory += bytes;
            List<ExactLinearProgram.Constraint> encoded = new ArrayList<>();
            for (int i = 0; i < lower.length; i++) for (int k = 1; k <= width[i]; k++) {
                budget.check();
                int id = start[i] + k - 1;
                owner.add(i);
                threshold.add(k);
                if (k > 1) encoded.add(new ExactLinearProgram.Constraint(Map.of(id, BigInteger.ONE, id - 1, BigInteger.ONE.negate()), BigInteger.ZERO));
            }
            for (var row : rows) {
                BigInteger bound = row.upper();
                Map<Integer, BigInteger> entries = new LinkedHashMap<>();
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    int id = term.getKey();
                    bound = bound.subtract(term.getValue().multiply(lower[id]));
                    for (int k = 0; k < width[id]; k++) {
                        budget.check();
                        entries.put(start[id] + k, term.getValue());
                    }
                }
                encoded.add(new ExactLinearProgram.Constraint(entries, bound));
            }
            BigInteger[] low = new BigInteger[variables], high = new BigInteger[variables];
            Arrays.fill(low, BigInteger.ZERO);
            Arrays.fill(high, BigInteger.ONE);
            // Encoding can expose many threshold decisions from few original
            // variables. Give that expanded representation a short first try,
            // preserving time for the compact LP and arithmetic representations.
            int columns = projected ? variables - links : lower.length;
            long work = variables > 128 && variables > 2L * columns ? Math.min(65536, allowance) : allowance;
            search = new CountCdcl(encoded, low, high, budget, work, branching);
            symmetryAttempted = branching != CountCdcl.Branching.ACTIVITY;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        } finally { work += charges.addSearch(budget, before); }
    }

    private void compact(long allowance) {
        // A newly admitted fixed-column projection is only an encoding
        // opportunity. Do not restart the large original LCG model here.
        if (!CountCdcl.supportsShape(lower.length, original.size(), 0)) complete = true;
        else lazy = new CountLcg(original, lower, upper, budget, Math.min(65536, allowance));
    }

    public boolean step() {
        if (complete || paused) return true;
        long before = budget.threadSearchTicks();
        try { return advance(); }
        finally { work += charges.addSearch(budget, before); }
    }

    private boolean advance() {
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
            if (retaining && lazy.paused()) return paused = true;
            counts = lazy.counts();
            infeasible = lazy.infeasible();
            if (counts == null && !infeasible) memory += CountMapping.retain(learned, lazy.learnedConflicts(), budget);
            lazy.close();
            lazy = null;
            complete = true;
            return true;
        }
        if (!search.step()) return false;
        if (retaining && search.paused()) return paused = true;
        var binary = search.counts();
        infeasible = search.infeasible() && !trial;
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
        if (counts == null && !trial && !infeasible) for (var conflict : search.learnedConflicts()) {
            // Long threshold clauses are valuable inside the encoded search,
            // but can flood the small cross-strategy pool with nearly identical
            // interval combinations. Export short implications in that case.
            if (owner.size() > 2L * lower.length && conflict.assumptions().size() > 2) continue;
            var assumptions = new ArrayList<ExactLinearProgram.Constraint>();
            for (var row : conflict.assumptions()) {
                budget.check();
                var term = row.terms().entrySet().iterator().next();
                int literal = term.getKey(), id = owner.get(literal);
                boolean minimum = term.getValue().signum() < 0;
                BigInteger bound = lower[id].add(BigInteger.valueOf(threshold.get(literal) - (minimum ? 0L : 1L)));
                assumptions.add(new ExactLinearProgram.Constraint(Map.of(id, minimum ? BigInteger.ONE.negate() : BigInteger.ONE), minimum ? bound.negate() : bound));
            }
            long bytes = 128L + 144L * assumptions.size();
            if (!budget.tryReserve(bytes)) break;
            memory += bytes;
            learned.add(new CountConflict(assumptions));
        }
        if (counts == null && !infeasible && !symmetryAttempted && owner.size() == lower.length && owner.size() >= 8) {
            symmetryAttempted = true;
            search.close();
            search = null;
            symmetry = new CountSymmetry(original, lower, upper, budget, 262144);
            return false;
        }
        complete = true;
        budget.note("count_order_encoding", "variables=" + lower.length + "->" + owner.size() + "; trial=" + trial + "; witness=" + (counts != null) + "; proven_infeasible=" + infeasible);
        return true;
    }

    public BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public boolean infeasible() {
        return infeasible;
    }

    List<CountConflict> learnedConflicts() {
        return List.copyOf(learned);
    }

    CountDomainSearch retained() {
        retaining = true;
        if (search != null) search.retained();
        return this;
    }
    public boolean paused() { return paused; }
    public long work() { return work; }
    public long progress() { return lazy != null ? lazy.progress() : search != null ? search.progress() : 0; }
    public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return original.equals(rows) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    public void resume(long quantum) {
        if (!paused || complete) throw new IllegalStateException("Domain search is not paused");
        CountContinuation.deadline(work, quantum, budget);
        if (lazy != null) lazy.resume(quantum);
        else search.resume(quantum);
        paused = false;
    }

    @Override
    public void close() {
        complete = true;
        paused = false;
        if (symmetry != null) symmetry.close();
        symmetry = null;
        if (search != null) search.close();
        if (lazy != null) lazy.close();
        lazy = null;
        search = null;
        budget.release(memory);
        memory = 0;
    }
}
