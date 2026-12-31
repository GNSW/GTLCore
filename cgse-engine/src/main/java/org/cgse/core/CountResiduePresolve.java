// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Exact equality residues tighten intervals without changing count coordinates. */
final class CountResiduePresolve implements AutoCloseable {

    private final List<ExactLinearProgram.Constraint> source;
    private final PlanningBudget budget;
    private final BigInteger[] initialLower, initialUpper, lower, upper, modulus, residue;
    private final List<ExactLinearProgram.Constraint> equations = new ArrayList<>(), cuts = new ArrayList<>();
    private final BitSet touched = new BitSet();
    private final Map<Map<Integer, BigInteger>, ExactLinearProgram.Constraint> known = new LinkedHashMap<>();
    private final List<List<Integer>> incident = new ArrayList<>();
    private final Deque<Integer> pending = new ArrayDeque<>();
    private final BitSet queued = new BitSet();
    private Iterator<ExactLinearProgram.Constraint> pairs;
    private long memory, work;
    private int cursor, tightened, merged;
    private boolean indexed, complete, blocked;

    CountResiduePresolve(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high, PlanningBudget budget) {
        source = rows;
        this.budget = budget;
        initialLower = low.clone();
        initialUpper = high.clone();
        lower = low.clone();
        upper = high.clone();
        modulus = new BigInteger[low.length];
        residue = new BigInteger[low.length];
        Arrays.fill(modulus, BigInteger.ONE);
        Arrays.fill(residue, BigInteger.ZERO);
        long terms = rows.stream().mapToLong(row -> row.terms().size()).sum();
        long bytes = 1024L + 768L * low.length + 192L * rows.size() + 160L * terms;
        if (!budget.tryReserve(bytes)) complete = true;
        else {
            memory = bytes;
            for (int i = 0; i < low.length; i++) incident.add(new ArrayList<>());
        }
    }

    boolean step() {
        if (complete) return true;
        charge();
        if (!indexed) {
            if (cursor < source.size()) {
                index(source.get(cursor++));
                return false;
            }
            if (pairs == null) pairs = known.values().iterator();
            if (pairs.hasNext()) {
                pair(pairs.next());
                return false;
            }
            pairs = null;
            known.clear();
            indexed = true;
        }
        if (pending.isEmpty()) return finish();
        int id = pending.removeFirst();
        queued.clear(id);
        propagate(equations.get(id));
        return blocked || pending.isEmpty() ? finish() : false;
    }

    private void index(ExactLinearProgram.Constraint row) {
        if (row.terms().isEmpty() || row.upper().bitLength() > 512) return;
        for (var coefficient : row.terms().values()) {
            charge();
            if (coefficient.bitLength() > 512) return;
        }
        var normalized = CountReduction.normalize(row);
        var previous = known.get(normalized.terms());
        if (previous == null || normalized.upper().compareTo(previous.upper()) < 0)
            known.put(normalized.terms(), normalized);
    }

    private void pair(ExactLinearProgram.Constraint row) {
        // Normalize the orientation by the least column, independently of map order.
        int lead = Integer.MAX_VALUE;
        for (int id : row.terms().keySet()) lead = Math.min(lead, id);
        if (lead == Integer.MAX_VALUE || row.terms().get(lead).signum() <= 0) return;
        var opposite = new LinkedHashMap<Integer, BigInteger>();
        for (var term : row.terms().entrySet()) {
            charge();
            opposite.put(term.getKey(), term.getValue().negate());
        }
        var reverse = known.get(opposite);
        if (reverse == null || !row.upper().negate().equals(reverse.upper())) return;
        int next = equations.size();
        equations.add(row);
        enqueue(next);
        for (int id : row.terms().keySet()) incident.get(id).add(next);
    }

    private void enqueue(int id) {
        if (!queued.get(id)) {
            queued.set(id);
            pending.addLast(id);
        }
    }

    private void propagate(ExactLinearProgram.Constraint row) {
        List<Integer> ids = new ArrayList<>();
        List<BigInteger> coefficients = new ArrayList<>();
        BigInteger rhs = row.upper();
        for (var term : row.terms().entrySet()) {
            charge();
            int id = term.getKey();
            if (lower[id].equals(upper[id])) rhs = rhs.subtract(term.getValue().multiply(lower[id]));
            else if (term.getValue().signum() != 0) {
                ids.add(id);
                coefficients.add(term.getValue());
            }
        }
        if (ids.isEmpty()) {
            blocked = rhs.signum() != 0;
            return;
        }
        int n = ids.size();
        BigInteger[] prefix = new BigInteger[n + 1], suffix = new BigInteger[n + 1];
        prefix[0] = suffix[n] = BigInteger.ZERO;
        for (int i = 0; i < n; i++) {
            charge();
            prefix[i + 1] = prefix[i].gcd(coefficients.get(i));
            suffix[n - i - 1] = suffix[n - i].gcd(coefficients.get(n - i - 1));
        }
        for (int i = 0; i < n; i++) {
            charge();
            int id = ids.get(i);
            BigInteger a = coefficients.get(i), g = prefix[i].gcd(suffix[i + 1]);
            if (g.signum() == 0) {
                BigInteger[] qr = rhs.divideAndRemainder(a);
                if (qr[1].signum() != 0 || qr[0].compareTo(lower[id]) < 0 || upper[id] != null && qr[0].compareTo(upper[id]) > 0 ||
                        !qr[0].subtract(residue[id]).mod(modulus[id]).equals(BigInteger.ZERO)) {
                    blocked = true;
                    return;
                }
                tighten(id, qr[0], qr[0]);
                continue;
            }
            BigInteger d = a.gcd(g);
            if (rhs.remainder(d).signum() != 0) {
                blocked = true;
                return;
            }
            BigInteger m = g.divide(d);
            if (m.equals(BigInteger.ONE)) continue;
            BigInteger r = coprimeResidue(a.divide(d), rhs.divide(d), m);
            merge(id, m, r);
            if (blocked) return;
        }
    }

    /** The coefficient and modulus have already been divided by their gcd. */
    static BigInteger coprimeResidue(BigInteger coefficient, BigInteger rhs, BigInteger modulus) {
        return rhs.multiply(coefficient.mod(modulus).modInverse(modulus)).mod(modulus);
    }

    private void merge(int id, BigInteger nextModulus, BigInteger nextResidue) {
        BigInteger old = modulus[id], gcd = old.gcd(nextModulus), difference = nextResidue.subtract(residue[id]);
        if (difference.remainder(gcd).signum() != 0) {
            blocked = true;
            return;
        }
        BigInteger quotient = nextModulus.divide(gcd), combined = old.multiply(quotient);
        if (combined.bitLength() > 512) return;
        if (!quotient.equals(BigInteger.ONE)) {
            BigInteger multiplier = coprimeResidue(old.divide(gcd), difference.divide(gcd), quotient);
            residue[id] = residue[id].add(old.multiply(multiplier)).mod(combined);
            modulus[id] = combined;
            merged++;
        }
        BigInteger lo = lower[id].add(residue[id].subtract(lower[id]).mod(combined));
        BigInteger hi = upper[id] == null ? null : upper[id].subtract(upper[id].subtract(residue[id]).mod(combined));
        if (hi != null && lo.compareTo(hi) > 0) blocked = true;
        else tighten(id, lo, hi);
    }

    private void tighten(int id, BigInteger lo, BigInteger hi) {
        if (!lo.equals(lower[id]) || !Objects.equals(hi, upper[id])) {
            lower[id] = lo;
            upper[id] = hi;
            // Propagation uses only coefficients and columns already fixed.
            // A new singleton is the only change to another equation's input.
            if (lo.equals(hi)) for (int row : incident.get(id)) {
                charge();
                enqueue(row);
            }
            tightened++;
            touched.set(id);
        }
    }

    private void charge() {
        budget.check();
        work++;
    }

    private boolean finish() {
        complete = true;
        if (blocked) cuts.add(new ExactLinearProgram.Constraint(Map.of(), BigInteger.ONE.negate()));
        else for (int i = touched.nextSetBit(0); i >= 0; i = touched.nextSetBit(i + 1)) {
            budget.check();
            if (lower[i].compareTo(initialLower[i]) > 0) cuts.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE.negate()), lower[i].negate()));
            if (upper[i] != null && (initialUpper[i] == null || upper[i].compareTo(initialUpper[i]) < 0))
                cuts.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), upper[i]));
        }
        if (!cuts.isEmpty()) {
            CountProof.exportCuts(budget, "equality_residue_bounds", source, initialLower, initialUpper, cuts, java.util.Set.of());
            budget.note("count_residue", "equations=" + equations.size() + "; merged=" + merged + "; tightened=" + tightened +
                    "; blocked=" + blocked + "; work=" + work);
        }
        return true;
    }

    List<ExactLinearProgram.Constraint> cuts() {
        return List.copyOf(cuts);
    }

    BigInteger[] lower() {
        return lower.clone();
    }

    BigInteger[] upper() {
        return upper.clone();
    }

    boolean hasStrides() {
        return complete && !blocked && merged > 0;
    }

    int variables() {
        return lower.length;
    }

    BigInteger[] moduli() {
        return modulus.clone();
    }

    BigInteger[] residues() {
        return residue.clone();
    }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
