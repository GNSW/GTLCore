// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Row Hermite reduction: expose integer equalities in the original coordinates. */
final class CountHermite implements AutoCloseable {

    private final PlanningBudget budget;
    private final int variables;
    private final long allowance;
    private final List<CountProof.Row> axioms = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final Set<ExactLinearProgram.Constraint> known;
    private BigInteger[][] matrix, transform;
    private int rank, column, columns;
    private int[] original;
    private long work, memory;
    private boolean complete;

    CountHermite(List<ExactLinearProgram.Constraint> rows, int variables, PlanningBudget budget) {
        this.budget = budget;
        this.variables = variables;
        allowance = Math.min(65536, budget.remainingWork() / 64);
        if (variables > 16384 || allowance < 4096) {
            known = Set.of();
            complete = true;
            return;
        }
        boolean large = variables > 96 || rows.size() > 1024;
        var pairs = large ? CountEqualityPairs.select(rows, variables, 96, 96, budget, allowance) : null;
        if (large && pairs == null) {
            known = Set.of();
            complete = true;
            return;
        }
        known = large ? pairs.known : new HashSet<>(rows);
        try {
            List<ExactLinearProgram.Constraint> equations;
            if (!large) {
                columns = variables;
                equations = collect(rows);
            } else {
                memory += pairs.memory;
                work += PlanningBudget.units(pairs.ticks);
                equations = pairs.equations;
                axioms.addAll(pairs.axioms);
                original = pairs.active.stream().mapToInt(Integer::intValue).toArray();
                columns = original.length;
            }
            long bytes = 4096L + 192L * equations.size() * (columns + equations.size() + 1L);
            if (equations.size() < 2 || equations.size() > 96 || !budget.tryReserve(bytes)) {
                close();
                complete = true;
                return;
            }
            memory += bytes;
            matrix = new BigInteger[equations.size()][columns + 1];
            transform = new BigInteger[equations.size()][equations.size()];
            for (int r = 0; r < matrix.length; r++) {
                Arrays.fill(matrix[r], BigInteger.ZERO);
                Arrays.fill(transform[r], BigInteger.ZERO);
                for (var term : equations.get(r).terms().entrySet()) {
                    charge();
                    int id = original == null ? term.getKey() : Arrays.binarySearch(original, term.getKey());
                    matrix[r][id] = term.getValue();
                }
                matrix[r][columns] = equations.get(r).upper();
                transform[r][r] = BigInteger.ONE;
            }
        } catch (Stop declined) {
            close();
            complete = true;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private List<ExactLinearProgram.Constraint> collect(List<ExactLinearProgram.Constraint> rows) {
        Set<ExactLinearProgram.Constraint> used = new HashSet<>();
        var equations = new ArrayList<ExactLinearProgram.Constraint>();
        for (var row : rows) {
            budget.check();
            if (row.terms().size() < 2 || used.contains(row)) continue;
            var opposite = new TreeMap<Integer, BigInteger>();
            for (var term : row.terms().entrySet()) {
                budget.check();
                opposite.put(term.getKey(), term.getValue().negate());
            }
            var reverse = new ExactLinearProgram.Constraint(opposite, row.upper().negate());
            if (!known.contains(reverse)) continue;
            used.add(row);
            used.add(reverse);
            equations.add(row);
            axioms.add(CountProof.row(row));
            axioms.add(CountProof.row(reverse));
        }
        return equations;
    }

    boolean step() {
        if (complete) return true;
        try {
            return advance();
        } catch (Stop declined) {
            return finish(false);
        }
    }

    private boolean advance() {
        charge();
        if (work >= allowance) return finish(false);
        if (column == columns || rank == matrix.length) return finish(true);
        int selected = -1;
        for (int r = rank; r < matrix.length; r++) {
            charge();
            if (matrix[r][column].signum() != 0 && (selected < 0 || matrix[r][column].abs().compareTo(matrix[selected][column].abs()) < 0)) selected = r;
        }
        if (selected < 0) {
            column++;
            return false;
        }
        swap(rank, selected);
        if (matrix[rank][column].signum() < 0) {
            for (int j = 0; j <= columns; j++) {
                charge();
                matrix[rank][j] = matrix[rank][j].negate();
            }
            for (int j = 0; j < transform.length; j++) {
                charge();
                transform[rank][j] = transform[rank][j].negate();
            }
        }
        for (int r = rank + 1; r < matrix.length; r++) if (matrix[r][column].signum() != 0) {
            BigInteger q = matrix[r][column].divide(matrix[rank][column]);
            if (!subtract(r, rank, q)) return finish(false);
            return false;
        }
        for (int r = 0; r < rank; r++) {
            BigInteger[] qr = matrix[r][column].divideAndRemainder(matrix[rank][column]);
            BigInteger q = qr[1].signum() < 0 ? qr[0].subtract(BigInteger.ONE) : qr[0];
            if (q.signum() != 0 && !subtract(r, rank, q)) return finish(false);
        }
        rank++;
        column++;
        return false;
    }

    private boolean subtract(int target, int source, BigInteger q) {
        boolean bounded = true;
        for (int j = 0; j <= columns; j++) {
            charge();
            matrix[target][j] = matrix[target][j].subtract(q.multiply(matrix[source][j]));
            bounded &= matrix[target][j].bitLength() <= 512;
        }
        for (int j = 0; j < transform.length; j++) {
            charge();
            transform[target][j] = transform[target][j].subtract(q.multiply(transform[source][j]));
            bounded &= transform[target][j].bitLength() <= 512;
        }
        return bounded;
    }

    private void swap(int a, int b) {
        var row = matrix[a];
        matrix[a] = matrix[b];
        matrix[b] = row;
        row = transform[a];
        transform[a] = transform[b];
        transform[b] = row;
    }

    private boolean finish(boolean reduced) {
        complete = true;
        if (reduced) {
            var steps = new ArrayList<CountProof.Combination>();
            var proposed = new ArrayList<ExactLinearProgram.Constraint>();
            source: for (int r = 0; r < matrix.length; r++) for (int sign : new int[] { 1, -1 }) {
                BigInteger gcd = BigInteger.ZERO;
                for (int j = 0; j < columns; j++) {
                    charge();
                    gcd = gcd.gcd(matrix[r][j]);
                }
                if (gcd.signum() == 0) gcd = BigInteger.ONE;
                var terms = new TreeMap<Integer, BigInteger>();
                for (int j = 0; j < columns; j++) if (matrix[r][j].signum() != 0) terms.put(original == null ? j : original[j], matrix[r][j].multiply(BigInteger.valueOf(sign)).divide(gcd));
                var qr = matrix[r][columns].multiply(BigInteger.valueOf(sign)).divideAndRemainder(gcd);
                var cut = new ExactLinearProgram.Constraint(terms, qr[1].signum() < 0 ? qr[0].subtract(BigInteger.ONE) : qr[0]);
                boolean gap = original != null && qr[1].signum() != 0;
                if (!gap && (known.contains(cut) || terms.isEmpty() && cut.upper().signum() >= 0)) continue;
                var parents = new TreeMap<Integer, BigInteger>();
                for (int j = 0; j < transform.length; j++) {
                    charge();
                    BigInteger value = transform[r][j].multiply(BigInteger.valueOf(sign));
                    if (value.signum() != 0) parents.put(2 * j + (value.signum() < 0 ? 1 : 0), value.abs());
                }
                steps.add(new CountProof.Combination(parents, gcd, CountProof.row(cut)));
                proposed.add(cut);
                // Opposite integral roundings of a nonintegral equality
                // sum to 0 <= -1. Replay the two cuts before closing.
                if (gap && sign < 0) {
                    int end = axioms.size() + steps.size();
                    var empty = new ExactLinearProgram.Constraint(Map.of(), BigInteger.ONE.negate());
                    steps.add(new CountProof.Combination(Map.of(end - 2, BigInteger.ONE, end - 1, BigInteger.ONE),
                            BigInteger.ONE, CountProof.row(empty)));
                    proposed.add(empty);
                    break source;
                }
            }
            if (!steps.isEmpty()) {
                var proof = new CountProof.Derivation("row_hermite_original_coordinates", variables, axioms, steps);
                if (verified(proof)) {
                    cuts.addAll(proposed);
                    budget.exportProof(sink -> sink.add(proof));
                }
            }
        }
        budget.note("count_hermite", "rank=" + rank + "; cuts=" + cuts.size() + "; complete=" + reduced + "; work=" + work);
        return true;
    }

    private boolean verified(CountProof.Derivation proof) {
        if (original != null) return CountProof.verify(proof, allowance - work, used -> {
            budget.charge(used);
            work += used;
        }) == CountProof.Verdict.VERIFIED;
        long checks = 1024 + proof.steps().stream().mapToLong(s -> s.parents().keySet().stream()
                .mapToLong(i -> 4L + axioms.get(i).terms().size()).sum()).sum();
        if (checks > allowance - work) return false;
        budget.charge(checks);
        work += checks;
        return CountProof.verify(proof, checks) == CountProof.Verdict.VERIFIED;
    }

    private void charge() {
        if (original != null && work >= allowance) throw new Stop();
        budget.check();
        work++;
    }

    private static final class Stop extends RuntimeException {
        Stop() { super(null, null, false, false); }
    }

    List<ExactLinearProgram.Constraint> cuts() {
        return List.copyOf(cuts);
    }

    boolean projected() { return original != null; }

    // Only the verified cuts and their exact premises need a visit here.
    // Keep the original intervals instead of restarting all unrelated rows.
    boolean intersect(BigInteger[] lower, BigInteger[] upper) {
        try {
            for (var row : cuts)
                if (!meet(row.terms(), row.upper(), lower, upper)) return false;
            for (var row : axioms)
                if (!meet(row.terms(), row.upper(), lower, upper)) return false;
        } catch (Stop limit) {
            // A partial sweep only tightens individual necessary bounds.
        }
        return true;
    }

    private boolean meet(Map<Integer, BigInteger> terms, BigInteger rhs, BigInteger[] low, BigInteger[] high) {
        BigInteger minimum = BigInteger.ZERO;
        int missing = -1;
        for (var term : terms.entrySet()) {
            charge();
            int i = term.getKey();
            BigInteger value = term.getValue().signum() < 0 ? high[i] : low[i];
            if (value == null) {
                if (missing >= 0) return true;
                missing = i;
            } else {
                if (value.bitLength() > 2048) return true;
                minimum = CountBounds.addProduct(minimum, term.getValue(), value);
            }
        }
        BigInteger slack = rhs.subtract(minimum);
        if (missing >= 0) {
            BigInteger next = CountBounds.lowerQuotient(slack, terms.get(missing));
            if (next.bitLength() <= 2048) low[missing] = low[missing].max(next);
            return true;
        }
        if (slack.signum() < 0) return false;
        for (var term : terms.entrySet()) {
            charge();
            int i = term.getKey();
            BigInteger value = term.getValue();
            BigInteger next = CountBounds.tightenedEnd(slack, value, low[i], high[i]);
            if (next == null || next.bitLength() > 2048) continue;
            if (value.signum() > 0) high[i] = next;
            else low[i] = next;
        }
        return true;
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
