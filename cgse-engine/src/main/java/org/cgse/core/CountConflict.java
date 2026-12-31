// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** A proven forbidden conjunction, shared only within one immutable order model. */
record CountConflict(List<ExactLinearProgram.Constraint> assumptions) {

    CountConflict {
        Map<ExactLinearProgram.RowKey, ExactLinearProgram.Constraint> strongest = new LinkedHashMap<>();
        for (var input : assumptions) {
            var row = CountReduction.normalize(input);
            var old = strongest.get(row.key());
            if (old == null || row.upper().compareTo(old.upper()) < 0) strongest.put(row.key(), row);
        }
        assumptions = List.copyOf(strongest.values());
    }

    static ExactLinearProgram.Constraint bound(int variable, BigInteger value, boolean lower) {
        return new ExactLinearProgram.Constraint(Map.of(variable, lower ? BigInteger.ONE.negate() : BigInteger.ONE), lower ? value.negate() : value);
    }

    boolean impliedBy(BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        for (var row : assumptions) {
            BigInteger maximum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                BigInteger bound = term.getValue().signum() > 0 ? upper[term.getKey()] : lower[term.getKey()];
                if (bound == null) return false;
                maximum = maximum.add(term.getValue().multiply(bound));
            }
            if (maximum.compareTo(row.upper()) > 0) return false;
        }
        return true;
    }

    record Propagation(ExactLinearProgram.Constraint row, List<ExactLinearProgram.Constraint> premises) {}

    /** All but one forbidden assumption hold: the last one must be false. */
    Propagation propagate(BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        ExactLinearProgram.Constraint unresolved = null;
        for (var row : assumptions) {
            BigInteger minimum = BigInteger.ZERO, maximum = BigInteger.ZERO;
            for (var term : row.terms().entrySet()) {
                budget.check();
                int id = term.getKey();
                BigInteger low = term.getValue().signum() > 0 ? lower[id] : upper[id];
                BigInteger high = term.getValue().signum() > 0 ? upper[id] : lower[id];
                minimum = minimum == null || low == null ? null : minimum.add(term.getValue().multiply(low));
                maximum = maximum == null || high == null ? null : maximum.add(term.getValue().multiply(high));
            }
            if (minimum != null && minimum.compareTo(row.upper()) > 0) return null;
            if (maximum == null || maximum.compareTo(row.upper()) > 0) {
                if (unresolved != null) return null;
                unresolved = row;
            }
        }
        if (unresolved == null) return new Propagation(null, assumptions);
        // Most inspected clauses cannot propagate. Keep their hot path free of
        // a temporary premise list, without changing the certificate order.
        List<ExactLinearProgram.Constraint> premises = new ArrayList<>(assumptions.size() - 1);
        for (var row : assumptions) if (row != unresolved) premises.add(row);
        return new Propagation(opposite(unresolved), premises);
    }

    /** Complement in integer coordinates, including a nonprimitive row. */
    static ExactLinearProgram.Constraint opposite(ExactLinearProgram.Constraint row) {
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        row.terms().forEach((key, value) -> terms.put(key, value.negate()));
        return new ExactLinearProgram.Constraint(terms, row.upper().negate().subtract(BigInteger.ONE));
    }
}
