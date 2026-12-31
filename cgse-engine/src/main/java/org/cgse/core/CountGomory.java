// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Retained rank-one separation for a single optimal tableau. The owner
 * keeps the basis alive. A certified violation invalidates this LP point,
 * so return it immediately and let the owner price the new face.
 */
final class CountGomory implements AutoCloseable {
    private final ExactLinearProgram.Basis basis;
    private final ExactRational[] point;
    private final PlanningBudget budget;
    private final int[] basic;
    private int cursor, position, source, fractionIndex;
    private int[] positions;
    private List<Map<Integer, ExactRational>> columns;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private ExactSparseFactor factor;
    private ExactSparseFactor.Application transpose;
    private ExactRational[] fractions;
    private final BitSet contributing = new BitSet();
    private BigInteger divisor;
    private ExactLinearProgram.Constraint cut;
    private long memory, rowMemory;
    private boolean complete, served;

    CountGomory(ExactLinearProgram.Basis basis, ExactRational[] point, PlanningBudget budget) {
        this.basis = basis;
        this.point = point;
        this.budget = budget;
        basic = basis.revised == null ? basis.basic : basis.revised;
        complete = point == null || point.length != basis.variables || basic == null ||
                basis.revised == null && basis.table == null;
    }

    ExactLinearProgram.Constraint cut() { return cut; }

    boolean step() {
        if (complete) return true;
        served = false;
        try {
            while (cursor < basic.length && !fractional(cursor)) {
                if (!pay()) return false;
                cursor++;
            }
            if (cursor == basic.length) return complete = true;
            if (memory == 0 && !reserve(2048L + 1280L * (basis.variables + (long) basis.constraints.size())))
                return complete = true;
            if (basis.revised != null && !prepareFactor()) return complete;
            if (fractions == null) {
                fractions = new ExactRational[basis.constraints.size()];
                Arrays.fill(fractions, ExactRational.ZERO);
                if (factor != null) {
                    fractions[cursor] = ExactRational.ONE;
                    transpose = factor.new Application(fractions, true);
                }
                divisor = BigInteger.ONE;
                fractionIndex = 0;
            }
            if (transpose != null) {
                if (!transpose.advance(this::pay, this::pay)) return false;
                transpose = null;
            }
            if (!collectFractions()) return complete;
            if (served && budget.yieldRequested()) return false;
            if (!divisor.equals(BigInteger.ONE)) cut = separate();
        } catch (ExactRational.PrecisionLimit unsupported) {
            // A failed factorization affects this basis. An expensive
            // tableau row does not invalidate any other basic variable.
            if (fractions == null) return complete = true;
        }
        transpose = null;
        fractions = null;
        contributing.clear();
        budget.release(rowMemory);
        rowMemory = 0;
        cursor++;
        return complete = cut != null || cursor == basic.length;
    }

    private boolean fractional(int r) {
        int id = basic[r];
        return id >= 0 && (basis.revised == null ? !basis.table[r][basis.variables + 1].integral() :
                id < basis.variables && !point[id].integral());
    }

    private boolean pay() {
        if (served && budget.yieldRequested()) return false;
        served = true;
        budget.check();
        return true;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) { complete = true; return false; }
        memory += bytes;
        return true;
    }

    private boolean prepareFactor() {
        if (factor == null) {
            if (columns == null) {
                columns = new ArrayList<>();
                positions = new int[basis.variables];
                Arrays.fill(positions, -1);
            }
            while (position < basic.length) {
                if (!pay()) return false;
                int id = basic[position];
                if (id < basis.variables) {
                    positions[id] = position;
                    columns.add(new LinkedHashMap<>());
                } else columns.add(Map.of(id - basis.variables, ExactRational.ONE));
                position++;
            }
            while (source < basis.constraints.size()) {
                if (terms == null) {
                    if (!pay()) return false;
                    var row = basis.constraints.get(source);
                    if (!reserve(128L * row.terms().size())) return false;
                    terms = row.terms().entrySet().iterator();
                }
                while (terms.hasNext()) {
                    if (!pay()) return false;
                    var term = terms.next();
                    int column = positions[term.getKey()];
                    if (column >= 0) columns.get(column).put(source, ExactRational.of(term.getValue()));
                }
                terms = null;
                source++;
            }
            factor = new ExactSparseFactor(columns, budget);
            columns = null;
            positions = null;
        }
        if (!factor.advance(this::pay)) return false;
        if (!factor.ready()) complete = true;
        return !complete;
    }

    // B^-T e_r gives the original slack coefficients. Keep just their
    // fractional parts, including zero for every integral basic slack.
    private boolean collectFractions() {
        int length = factor == null ? basis.nonbasic.length : fractions.length;
        while (fractionIndex < length) {
            if (!pay()) return false;
            int i = fractionIndex++;
            int id = factor == null ? basis.nonbasic[i] - basis.variables : i;
            if (id < 0) continue;
            var value = factor == null ? basis.table[cursor][i] : fractions[i];
            value = value.subtract(ExactRational.of(value.floor()));
            fractions[id] = value;
            if (value.signum() == 0) continue;
            contributing.set(id);
            divisor = divisor.multiply(value.denominator().divide(divisor.gcd(value.denominator())));
            // The common denominator can exceed an individual rational.
            // Account for its actual words in scaled weights and both maps.
            long words = (divisor.bitLength() + 63L) >>> 6;
            long needed = words * (16L * fractions.length + 64L * basis.variables);
            if (needed > rowMemory) {
                if (!budget.tryReserveSpare(needed - rowMemory)) { complete = true; return false; }
                rowMemory = needed;
            }
        }
        return true;
    }

    private ExactLinearProgram.Constraint separate() {
        var active = new ArrayList<ExactLinearProgram.Constraint>();
        var weights = new ArrayList<BigInteger>();
        var sum = new TreeMap<Integer, BigInteger>();
        BigInteger bound = BigInteger.ZERO;
        for (int i = contributing.nextSetBit(0); i >= 0; i = contributing.nextSetBit(i + 1)) {
            budget.check();
            var value = fractions[i];
            var row = basis.constraints.get(i);
            var weight = value.numerator().multiply(divisor.divide(value.denominator()));
            active.add(row);
            weights.add(weight);
            bound = bound.add(row.upper().multiply(weight));
            for (var term : row.terms().entrySet()) {
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(weight.bitLength(), term.getValue().bitLength()));
                sum.merge(term.getKey(), term.getValue().multiply(weight), BigInteger::add);
            }
        }
        var result = CountMirCuts.tableau(active, weights, sum, bound, divisor, budget::check);
        var kind = CountProof.RoundingKind.TABLEAU;
        if (result == null) {
            var terms = new ExactLinearProgram.RowBuilder();
            for (var term : sum.entrySet()) {
                budget.check();
                var value = IntegerBounds.floor(term.getValue(), divisor);
                if (value.signum() != 0) terms.add(term.getKey(), value);
            }
            result = terms.build(IntegerBounds.floor(bound, divisor));
            kind = CountProof.RoundingKind.FLOOR;
        }
        var activity = ExactRational.ZERO;
        for (var term : result.terms().entrySet()) {
            budget.check();
            activity = activity.add(point[term.getKey()].multiply(ExactRational.of(term.getValue())));
        }
        if (activity.compareTo(ExactRational.of(result.upper())) <= 0) return null;
        var axioms = new ArrayList<CountProof.Row>();
        for (var source : active) { budget.check(); axioms.add(CountProof.row(source)); }
        for (int i = 0; i < basis.variables; i++) {
            budget.check();
            axioms.add(new CountProof.Row(Map.of(i, BigInteger.ONE.negate()), BigInteger.ZERO));
            weights.add(BigInteger.ZERO);
        }
        var proof = new CountProof.Rounding("tableau_gomory", basis.variables, axioms, weights, divisor,
                Collections.nCopies(basis.variables, BigInteger.ZERO), CountProof.row(result), kind);
        if (CountProof.replay(proof, budget, CountProof::verify) != CountProof.Verdict.VERIFIED) return null;
        budget.exportProof(sink -> sink.add(proof));
        return result;
    }

    @Override public void close() {
        if (factor != null) factor.close();
        factor = null;
        budget.release(memory + rowMemory);
        memory = rowMemory = 0;
    }
}
