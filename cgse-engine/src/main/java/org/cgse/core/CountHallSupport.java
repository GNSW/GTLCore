// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Select complete Boolean demand and capacity rows in original coordinates. */
final class CountHallSupport {
    private final List<ExactLinearProgram.Constraint> source, capacities = new ArrayList<>();
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final BitSet demands = new BitSet();
    private int index, capacity;
    final BitSet variables = new BitSet();
    final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();

    CountHallSupport(List<ExactLinearProgram.Constraint> source, BigInteger[] lower, BigInteger[] upper,
                     PlanningBudget budget) {
        this.source = source;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
    }

    boolean step() {
        if (index < source.size()) {
            var row = source.get(index++);
            budget.check();
            if (row.terms().size() < 2 || !row.upper().abs().equals(BigInteger.ONE)) return false;
            if (row.upper().signum() > 0) capacities.add(row);
            else if (eligible(row)) {
                rows.add(row);
                row.terms().keySet().forEach(id -> {
                    demands.set(id);
                    variables.set(id);
                });
            }
            return false;
        }
        if (demands.isEmpty() || capacity == capacities.size()) return true;
        var row = capacities.get(capacity++);
        budget.check();
        if (eligible(row)) {
            rows.add(row);
            row.terms().keySet().forEach(variables::set);
        }
        return false;
    }

    private boolean eligible(ExactLinearProgram.Constraint row) {
        boolean relevant = row.upper().signum() < 0;
        for (var term : row.terms().entrySet()) {
            budget.check();
            int id = term.getKey();
            if (!term.getValue().equals(row.upper()) || lower[id].signum() < 0 ||
                    upper[id] == null || upper[id].compareTo(BigInteger.ONE) > 0 ||
                    upper[id].compareTo(lower[id]) < 0) return false;
            relevant |= demands.get(id);
        }
        return relevant;
    }
}
