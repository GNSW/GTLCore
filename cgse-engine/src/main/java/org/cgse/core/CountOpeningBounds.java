// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Balance relaxation of a particular set of recipes with a finite opening.
 * A failed lift only rules out that box. In particular the original request
 * can have other suppliers, other loans or a different vector of purchases.
 */
final class CountOpeningBounds<K> implements AutoCloseable {
    private final PlanningBudget budget;
    private RecipeCountModel.Region<K> compile;
    private RecipeCountModel<K> rows;
    private CountSupplyBounds floors;
    private final Set<ExactLinearProgram.Constraint> reductions = new HashSet<>();
    private long memory;
    private boolean aggregate;

    CountOpeningBounds(Collection<GraphRecipe<K>> recipes, Map<K, BigInteger> goals,
                       Map<K, BigInteger> opening, Set<K> external, PlanningBudget budget) {
        this.budget = budget;
        // The quantities themselves are borrowed. The long view, hash
        // entries, wide side table and binding vector belong to this pass.
        long bytes = 384L + 8L * recipes.size() + 160L * opening.size();
        if (!budget.tryReserve(bytes)) return;
        memory = bytes;
        try {
            compile = new RecipeCountModel.Region<>(List.copyOf(recipes), goals,
                    PlanningInventory.exactSnapshot(opening), external, budget).retainInputBounds();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    boolean step() {
        if (compile != null) {
            if (!compile.step()) return false;
            aggregate = compile.aggregateConflict();
            if (!aggregate) rows = compile.take();
            compile.close();
            compile = null;
            if (rows != null) floors = new CountSupplyBounds(rows, budget);
        }
        return floors == null || floors.step() || floors.blocked();
    }

    boolean blocked() { return aggregate || floors != null && floors.blocked(); }
    int size() { return rows == null ? 0 : rows.rowKeys.size(); }
    K key(int row) { return rows.rowKeys.get(row); }
    boolean usedUp(int row) { return floors.usedUp(row); }

    // Only for consumed-only, non-goal resources. At any prefix usage
    // then grows monotonically, so two equal rows at the same funded
    // opening give identical restrictions when lowered by one. Keep
    // every physical key in the model, the bill and the verifier.
    boolean repeatedReduction(int row) {
        var constraint = rows.constraints.get(row);
        budget.wordOperations(0, constraint.terms().size());
        if (reductions.contains(constraint)) return true;
        if (budget.tryReserveSpare(96)) {
            memory += 96;
            reductions.add(constraint);
        }
        return false;
    }

    @Override public void close() {
        if (compile != null) compile.close();
        if (floors != null) floors.close();
        if (rows != null) rows.close();
        compile = null;
        floors = null;
        rows = null;
        reductions.clear();
        budget.release(memory);
        memory = 0;
    }
}
