// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.List;

/** A necessary execution condition: using a recipe implies a material inequality. */
record CountGuard(int recipe, ExactLinearProgram.Constraint required) {

    CountGuard {
        required = CountReduction.normalize(required);
    }

    boolean violated(ExactRational[] point, PlanningBudget budget) {
        return point[recipe].signum() != 0 && exceeds(required, point, budget);
    }

    static boolean exceeds(ExactLinearProgram.Constraint required, ExactRational[] point, PlanningBudget budget) {
        ExactRational value = ExactRational.ZERO;
        for (var term : required.terms().entrySet()) {
            budget.check();
            value = value.add(point[term.getKey()].multiply(ExactRational.of(term.getValue())));
        }
        return value.compareTo(ExactRational.of(required.upper())) > 0;
    }

    CountConflict conflict() {
        return new CountConflict(List.of(CountConflict.bound(recipe, BigInteger.ONE, true),
                CountConflict.opposite(required)));
    }
}
