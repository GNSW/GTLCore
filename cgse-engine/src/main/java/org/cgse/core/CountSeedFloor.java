// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * A necessary end balance for an initially stocked, self-growing material.
 * A complete drain spends the material, but no net producer can start from
 * zero. Exclude neutral conversions by requiring a singleton growth SCC:
 * none of the other inputs can depend on this material. The strictly
 * positive self-gain then rules out a conserved conversion weight.
 *
 * Scan the union of upstream closures once. A material visited from another
 * root is conservatively omitted. Neither a chosen schedule nor its reported
 * startup loans are a lower bound. The physical startup check still runs.
 */
final class CountSeedFloor<K> implements AutoCloseable {
    private final RecipeCountModel<K> model;
    private final List<BalancedFlow.Material<K>> returned;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final GraphCompiler<K> compiler;
    private final PlanningBudget budget;
    private final BitSet roots = new BitSet();
    private final Set<K> upstream = new HashSet<>();
    private final Deque<K> pending = new ArrayDeque<>();
    private Iterator<GraphRecipe<K>> producers;
    private Iterator<K> inputs;
    private K key;
    private int row, applying;
    private boolean exploring;
    private long memory;

    CountSeedFloor(RecipeCountModel<K> model, GraphCompiler<K> compiler, PlanningBudget budget) {
        this(model, null, model.stock, model.external, compiler, budget);
    }

    CountSeedFloor(List<BalancedFlow.Material<K>> returned, Map<K, Long> stock, Set<K> external,
                   GraphCompiler<K> compiler, PlanningBudget budget) {
        this(null, returned, stock, external, compiler, budget);
    }

    private CountSeedFloor(RecipeCountModel<K> model, List<BalancedFlow.Material<K>> returned,
                           Map<K, Long> stock, Set<K> external, GraphCompiler<K> compiler, PlanningBudget budget) {
        this.model = model;
        this.returned = returned;
        this.stock = stock;
        this.external = external;
        this.compiler = compiler;
        this.budget = budget;
    }

    private K keyAt(int i) {
        return model != null ? model.rowKeys.get(i) : returned.get(i).key;
    }

    static boolean applicable(GraphCompiler<?> compiler) {
        return compiler != null && compiler.mode() == GraphMode.FULL
                && compiler.catalog() == compiler.verificationCatalog();
    }

    boolean step() {
        if (!applicable(compiler)) return true;
        int size = model != null ? model.rowKeys.size() : returned.size();
        if (memory == 0 && !reserve(512L + size / 4)) return true;
        for (int i = 0; i < 64; i++) {
            budget.check();
            if (inputs != null && inputs.hasNext()) {
                K input = inputs.next();
                // Match the actual startup check. Manufactured and emitted
                // copies of the same input do not form a finite currency.
                if (!input.equals(key) && !external.contains(input) && upstream.add(input)) {
                    if (!reserve(112)) return true;
                    pending.addLast(input);
                }
            } else if (producers != null && producers.hasNext()) {
                var recipe = producers.next();
                if (RecipeCountModel.change(recipe, key) <= 0) continue;
                if (!exploring) {
                    if (!recipe.inputs().containsKey(key) || recipe.configurationInputs().containsKey(key)) {
                        roots.clear(row - 1);
                        producers = null;
                        continue;
                    }
                    roots.set(row - 1);
                }
                inputs = recipe.inputs().keySet().iterator();
            } else if (row < size) {
                key = keyAt(row++);
                if (external.contains(key) || model != null && model.goals.containsKey(key)) continue;
                if (stock.getOrDefault(key, 0L) <= 0 || upstream.contains(key)) continue;
                var sources = compiler.producers(key);
                if (model == null && sources.size() != 1) continue;
                producers = sources.iterator();
            } else if (roots.isEmpty()) return true;
            else if (!pending.isEmpty()) {
                exploring = true;
                key = pending.removeFirst();
                producers = compiler.producers(key).iterator();
            } else {
                int r = roots.nextSetBit(applying);
                if (r < 0) return true;
                applying = r + 1;
                K retained = keyAt(r);
                if (upstream.contains(retained)) continue;
                if (model == null) {
                    // This path requires exactly one physical source. The
                    // same self-loop is the only possible opening debit.
                    returned.get(r).retainLot = true;
                    continue;
                }
                var old = model.constraints.get(r);
                long bytes = 256L + 144L * old.terms().size();
                if (!budget.tryReserve(bytes)) return true;
                model.memory += bytes;
                model.constraints.set(r,
                        new ExactLinearProgram.Constraint(old.terms(), old.upper().subtract(BigInteger.ONE)));
                model.goals.put(retained, BigInteger.ONE);
            }
        }
        return false;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
