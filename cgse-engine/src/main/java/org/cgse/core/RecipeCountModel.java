// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Sparse state equation of a bounded backward closure, including every source. */
final class RecipeCountModel<K> extends CountScheduleInput<K> {
    static final long BASE_WORKSPACE = 512L * 1024;

    List<GraphRecipe<K>> verificationRecipes;
    Set<String> verificationExcluded = Set.of();
    final Map<K, Integer> ids;
    final Map<K, BigInteger> productionGoals = new LinkedHashMap<>();
    final List<ExactLinearProgram.Constraint> constraints = new ArrayList<>();
    final List<K> rowKeys = new ArrayList<>();
    CountRecoveryTemplates<K> recoveryTemplates;
    CountRowTemplates rowTemplates;

    GraphCompiler<K> derivedCompiler(List<GraphRecipe<K>> recipes) {
        return new GraphCompiler<>(recipes, graphMode, verificationRecipes == null ? recipes : verificationRecipes);
    }

    private void attach(GraphCompiler<K> compiler, Set<String> excluded) {
        verificationRecipes = compiler.verificationCatalog();
        graphMode = compiler.mode();
        verificationExcluded = excluded;
        recoveryTemplates = compiler.recoveryTemplates;
        rowTemplates = compiler.rowTemplates;
    }

    static <K> RecipeCountModel<K> create(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                          Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean force,
                                          PlanningBudget budget) {
        // Sparse preprocessing is sized by incidences, independently of the
        // much smaller dense-simplex limits in the integer branch strategy.
        return create(compiler, target, amount, stock, seeds, external, excluded, force, budget, 8192, 8192);
    }

    static <K> RecipeCountModel<K> forBounds(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                             Map<K, Long> seeds, Set<K> external, Set<String> excluded, PlanningBudget budget) {
        return create(compiler, target, amount, stock, seeds, external, excluded, false, budget, 8192, 8192);
    }

    static <K> RecipeCountModel<K> forProofs(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                             Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean force,
                                             PlanningBudget budget) {
        return create(compiler, target, amount, stock, seeds, external, excluded, force, budget, 8192, 8192);
    }

    private static <K> RecipeCountModel<K> create(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                                  Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean force,
                                                  PlanningBudget budget, int maxKeys, int maxRecipes) {
        // Limits apply to this aid, never to the engine's large compiled DAGs.
        long workspace = BASE_WORKSPACE;
        if (!budget.tryReserve(workspace)) {
            budget.note("count_model", "skipped; workspace_bytes=" + workspace + "; insufficient memory");
            return null;
        }
        try {
            CountCatalog<K> cached = null;
            try {
                cached = compiler.countCatalog(target, seeds.keySet(), excluded, external);
            } catch (RuntimeException failure) {
                PlanRetention.secondaryFailure(budget, "count_lookup", failure);
            }
            if (cached != null && (cached.keys.size() > maxKeys || cached.recipes.size() > maxRecipes))
                cached = null;
            if (cached != null) budget.check();
            var closure = cached != null ? cached.closure() :
                    compiler.countClosure(target, seeds.keySet(), excluded, maxKeys, maxRecipes, budget);
            if (closure == null) return null;
            var recipes = closure.recipes();
            var keys = closure.keys();
            // The overlay borrows external in both paths. Its immutable cache
            // key is charged to the catalog, never to the sparse workspace.
            long sparseBytes = 128L * closure.weight();
            var goals = goals(target, amount, seeds);
            if (force) sparseBytes += productionBytes(recipes.size(), PlanningInventory.exactAmount(stock, target),
                    amount, goals.get(target), external.contains(target));
            if (!budget.tryReserve(sparseBytes)) {
                budget.note("count_model", "skipped; sparse_bytes=" + sparseBytes + "; insufficient memory");
                return null;
            }
            workspace += sparseBytes;
            var model = cached != null ? new RecipeCountModel<>(cached, stock, external, budget, goals) :
                    new RecipeCountModel<>(recipes, keys, stock, external, budget, goals,
                            compiler.catalogIndex(), compiler.reuseCountCatalogs() ? compiler : null);
            model.attach(compiler, excluded);
            if (force) model.requireProduction(target, amount);
            if (cached != null) {
                budget.note("count_catalog", "reused; recipes=" + recipes.size() + "; materials=" + keys.size());
            } else if (compiler.reuseCountCatalogs() && GraphCompiler.cacheableCountCatalog(
                    closure.weight() + external.size(), seeds.size(), excluded.size(), external.size())) {
                try {
                    compiler.rememberCountCatalog(target, seeds.keySet(), excluded, external,
                            new CountCatalog<>(model, closure.incidences(), budget));
                } catch (RuntimeException failure) {
                    PlanRetention.secondaryFailure(budget, "count_publish", failure);
                }
            }
            model.memory = workspace;
            workspace = 0;
            return model;
        } finally {
            budget.release(workspace);
        }
    }

    private static final int REGION_ROWS = 256;

    /** Selected region only: upstream inputs are left for backward propagation. */
    static <K> RecipeCountModel<K> region(List<GraphRecipe<K>> recipes, Map<K, BigInteger> goals,
                                          Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        return region(recipes, goals, stock, external, budget, false);
    }

    static <K> RecipeCountModel<K> region(List<GraphRecipe<K>> recipes, Map<K, BigInteger> goals,
                                          Map<K, Long> stock, Set<K> external, PlanningBudget budget,
                                          boolean projectSurplus) {
        if (recipes.size() > 192) return null;
        Set<K> keys = new LinkedHashSet<>(), produced = new LinkedHashSet<>();
        long entries = 0;
        boolean coProducts = false;
        for (GraphRecipe<K> recipe : recipes) {
            budget.check();
            keys.addAll(recipe.inputs().keySet());
            keys.addAll(recipe.outputs().keySet());
            produced.addAll(recipe.outputs().keySet());
            coProducts |= recipe.outputs().size() > 1;
            entries += recipe.inputs().size() + recipe.outputs().size();
        }
        // Upstream-only inputs are supplied by the enclosing demand solve and
        // contribute no rows to this local count problem. Limit its constrained
        // coordinates, not those boundary ports. They remain in the model and
        // the original recipes for scheduling and exact demand restoration.
        long bytes = (512L << 10) + 128L * entries;
        if (!budget.tryReserve(bytes)) return null;
        try {
            Set<K> supplied = new LinkedHashSet<>(keys);
            supplied.removeAll(produced);
            supplied.addAll(external);
            // In a demand solve a never-consumed output with no positive goal
            // contributes only -sum(output * runs) <= opening. The physical
            // keys and external supply set are unchanged for scheduling.
            Set<K> active = projectSurplus && coProducts ? new HashSet<>() : null;
            int constrained = 0;
            for (K key : produced) {
                budget.check();
                if (supplied.contains(key)) continue;
                if (active != null) {
                    if (goals.getOrDefault(key, BigInteger.ZERO).signum() <= 0) continue;
                    active.add(key);
                }
                if (++constrained > REGION_ROWS) return null;
            }
            if (active != null) for (var recipe : recipes) for (K key : recipe.inputs().keySet()) {
                budget.check();
                if (!supplied.contains(key) && active.add(key) && ++constrained > REGION_ROWS) return null;
            }
            var model = new RecipeCountModel<>(recipes, List.copyOf(keys), stock, Set.copyOf(supplied), budget, goals,
                    null, null, active);
            model.memory = bytes;
            bytes = 0;
            return model;
        } finally {
            budget.release(bytes);
        }
    }

    private static <K> Map<K, BigInteger> goals(K target, long amount, Map<K, Long> seeds) {
        Map<K, BigInteger> goals = new LinkedHashMap<>();
        if (PlanningInventory.hasWideAmounts(seeds)) goals.putAll(PlanningInventory.exactAmounts(seeds));
        else seeds.forEach((key, value) -> goals.put(key, BigInteger.valueOf(value)));
        goals.merge(target, BigInteger.valueOf(amount), BigInteger::add);
        return goals;
    }

    /** Optional suffix view; the caller checks restored counts and the original execution. */
    static <K> RecipeCountModel<K> forShell(List<GraphRecipe<K>> recipes, Map<K, BigInteger> goals,
                                            Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        Set<K> keys = new LinkedHashSet<>(goals.keySet());
        long entries = 0;
        for (var recipe : recipes) {
            budget.check();
            keys.addAll(recipe.inputs().keySet());
            keys.addAll(recipe.outputs().keySet());
            entries += recipe.inputs().size() + recipe.outputs().size();
        }
        long bytes = 1024L + 256L * entries + 256L * (keys.size() + recipes.size());
        for (BigInteger goal : goals.values()) bytes += 64L + (goal.bitLength() + 7L) / 8;
        if (!budget.tryReserve(bytes)) return null;
        try {
            var result = new RecipeCountModel<>(List.copyOf(recipes), List.copyOf(keys), stock, external, budget, goals);
            result.memory = bytes;
            bytes = 0;
            return result;
        } finally {
            budget.release(bytes);
        }
    }

    /**
     * Necessary production bound, not permission to execute a turnover loop.
     * Target stock may fund startup, so retaining all of it in the final goal
     * would incorrectly prove valid recycling orders impossible. Every count
     * witness still passes the independent scheduling and candidate checks.
     */
    void requireProduction(K target, long amount) {
        // An emitter can fund startup but supplies no manufacturing
        // credit. Its material balance row alone cannot require any gain.
        boolean positiveGain = external.contains(target) || PlanningInventory.exactAmount(stock, target).compareTo(goal(target)) >= 0;
        // Unit flows decompose into paths and cycles. Omit cycles, paths that
        // export existing target stock into optional products, and matching
        // surplus target paths: the same target gain then needs only that many
        // fresh outputs. All read arcs are fixed funded tools and no second
        // flow goal may require an exported target token. This is not true for
        // general startup/growth recipes; check the complete model's sources.
        boolean requireNet = amount > 1 && stock.getOrDefault(target, 0L) > 0 &&
                CountUnitFlow.requiresNetProduction(this, target);
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        Map<Integer, BigInteger> gain = positiveGain || requireNet ? new LinkedHashMap<>() : null;
        for (int i = 0; i < recipes.size(); i++) {
            budget.check();
            long output = recipes.get(i).executionOutputs().getOrDefault(target, 0L);
            if (output != 0) terms.put(i, BigInteger.valueOf(output).negate());
            if (gain != null) {
                budget.check();
                // Match the final ForceCraftProof's strictly positive gain.
                // delta() deliberately omits per-push configuration charges:
                // this remains a necessary bound when pushes combine runs.
                BigInteger coefficient = delta(recipes.get(i), target).negate();
                if (coefficient.signum() != 0) gain.put(i, coefficient);
            }
        }
        productionGoals.put(target, BigInteger.valueOf(amount));
        constraints.add(new ExactLinearProgram.Constraint(terms, BigInteger.valueOf(amount).negate()));
        // If stock is below the final goal, the material row already requires
        // positive gain. Otherwise reject unproductive turnover here instead
        // of enumerating counts that candidate verification always rejects.
        if (gain != null) constraints.add(new ExactLinearProgram.Constraint(gain,
                requireNet ? BigInteger.valueOf(amount).negate() : BigInteger.ONE.negate()));
    }

    private static long productionBytes(int recipes, BigInteger stock, long amount, BigInteger goal, boolean emitted) {
        boolean gainRow = emitted || stock.compareTo(goal) >= 0 || amount > 1 && stock.signum() > 0;
        return (128L + 96L * recipes) * (gainRow ? 2 : 1);
    }

    private RecipeCountModel(List<GraphRecipe<K>> recipes, List<K> keys, Map<K, Long> stock,
                             Set<K> external, PlanningBudget budget, Map<K, BigInteger> goals) {
        this(recipes, keys, stock, external, budget, goals, null, null);
    }

    private RecipeCountModel(List<GraphRecipe<K>> recipes, List<K> keys, Map<K, Long> stock,
                             Set<K> external, PlanningBudget budget, Map<K, BigInteger> goals,
                             GraphCatalogIndex<K> index, GraphCompiler<K> rowOwner) {
        this(recipes, keys, stock, external, budget, goals, index, rowOwner, null);
    }

    private RecipeCountModel(List<GraphRecipe<K>> recipes, List<K> keys, Map<K, Long> stock,
                             Set<K> external, PlanningBudget budget, Map<K, BigInteger> goals,
                             GraphCatalogIndex<K> index, GraphCompiler<K> rowOwner, Set<K> active) {
        super(recipes, keys, stock, external, budget, goals);
        var indices = new LinkedHashMap<K, Integer>();
        for (K key : keys) indices.put(key, indices.size());
        ids = Collections.unmodifiableMap(indices);
        var donor = rowOwner == null ? null : rowOwner.countRowDonor();
        if (donor != null) {
            var shared = donor.unchangedRows(recipes, keys, external, budget);
            rowOwner.countOverlap(!shared.isEmpty());
            if (!shared.isEmpty()) {
                for (K key : keys) {
                    budget.check();
                    if (external.contains(key)) continue;
                    var terms = shared.get(key);
                    if (terms == null) {
                        terms = new LinkedHashMap<>();
                        for (int i = 0; i < recipes.size(); i++) {
                            budget.check();
                            BigInteger value = coefficient(recipes.get(i), key);
                            if (value.signum() != 0) terms.put(i, value);
                        }
                    }
                    constraints.add(new ExactLinearProgram.Constraint(terms,
                            PlanningInventory.exactAmount(stock, key).subtract(goal(key))));
                    rowKeys.add(key);
                }
                return;
            }
        }
        Map<K, ExactLinearProgram.RowBuilder> rows = new LinkedHashMap<>();
        for (K key : keys) if (!external.contains(key) && (active == null || active.contains(key)))
            rows.put(key, new ExactLinearProgram.RowBuilder());
        // Cold construction and unshared regions keep the original sparse
        // incidence pass. A completed request may lend its immutable row terms
        // to the catalog cache; no second matrix is constructed for that cache.
        for (int i = 0; i < recipes.size(); i++) {
            GraphRecipe<K> recipe = recipes.get(i);
            var ports = index == null ? null : index.ports(recipe);
            if (ports != null) {
                for (int p = 0; p < ports.changed().length; p++) {
                    budget.check();
                    var terms = rows.get(index.resource(ports.changed()[p]));
                    if (terms != null) terms.add(i, ports.changes()[p].negate());
                }
                continue;
            }
            Set<K> used = new LinkedHashSet<>(recipe.inputs().keySet());
            used.addAll(recipe.outputs().keySet());
            for (K key : used) {
                budget.check();
                var terms = rows.get(key);
                if (terms == null) continue;
                BigInteger value = coefficient(recipe, key);
                if (value.signum() != 0) terms.add(i, value);
            }
        }
        for (var row : rows.entrySet()) {
            K key = row.getKey();
            constraints.add(row.getValue().build(PlanningInventory.exactAmount(stock, key).subtract(goal(key))));
            rowKeys.add(key);
        }
    }

    private RecipeCountModel(RecipeCountModel<K> source, Set<K> relaxed) {
        super(source.recipes, source.keys, source.stock, relaxed, source.budget, source.goals);
        ids = source.ids;
        graphMode = source.graphMode;
        verificationRecipes = source.verificationRecipes;
        verificationExcluded = source.verificationExcluded;
        recoveryTemplates = source.recoveryTemplates;
        rowTemplates = source.rowTemplates;
        productionGoals.putAll(source.productionGoals);
        for (int i = 0; i < source.constraints.size(); i++) {
            budget.check();
            if (i < source.rowKeys.size()) {
                K key = source.rowKeys.get(i);
                if (relaxed.contains(key)) continue;
                rowKeys.add(key);
            }
            constraints.add(source.constraints.get(i));
        }
    }

    RecipeCountModel<K> terminalView(Set<K> supply) {
        long bytes = 512L + 32L * constraints.size() + 128L * (goals.size() + productionGoals.size());
        if (!budget.tryReserve(bytes)) return null;
        try {
            var view = new RecipeCountModel<>(this, supply);
            view.memory = bytes;
            bytes = 0;
            return view;
        } finally { budget.release(bytes); }
    }

    private RecipeCountModel(CountCatalog<K> structure, Map<K, Long> stock,
                             Set<K> external, PlanningBudget budget, Map<K, BigInteger> goals) {
        super(structure.recipes, structure.keys, stock, external, budget, goals);
        ids = structure.ids;
        for (int i = 0; i < keys.size(); i++) {
            K key = keys.get(i);
            if (external.contains(key)) continue;
            budget.charge(1L + (structure.terms.get(i).size() + 3L) / 4);
            constraints.add(new ExactLinearProgram.Constraint(structure.terms.get(i), PlanningInventory.exactAmount(stock, key).subtract(goal(key))));
            rowKeys.add(key);
        }
    }

    static <K> BigInteger delta(GraphRecipe<K> recipe, K key) {
        return BigInteger.valueOf(change(recipe, key));
    }

    static <K> BigInteger coefficient(GraphRecipe<K> recipe, K key) {
        return BigInteger.valueOf(-change(recipe, key));
    }

    static <K> long change(GraphRecipe<K> recipe, K key) {
        // Configurations are charged per real push, so omitting their consumption
        // is a safe relaxation for impossibility proofs. Witnesses retain them.
        // GraphRecipe validates 0 <= reusable <= configuration <= input <= MAX.
        // Thus consumed and output are nonnegative longs; their difference and
        // its negation fit a long even when either side equals Long.MAX_VALUE.
        long consumed = recipe.inputs().getOrDefault(key, 0L) - recipe.configurationInputs().getOrDefault(key, 0L) +
                recipe.reusableInputs().getOrDefault(key, 0L);
        return recipe.outputs().getOrDefault(key, 0L) - consumed;
    }

    BigInteger[] objective(boolean minimize) {
        BigInteger[] result = new BigInteger[recipes.size()];
        Arrays.fill(result, minimize ? BigInteger.ONE.negate() : BigInteger.ZERO);
        return result;
    }

    Map<K, BigInteger> certificate(ExactRational[] values) {
        // A physical-production row is not a conserved material and cannot be
        // published as a resource-weight certificate for another request.
        if (values.length != rowKeys.size()) return Map.of();
        BigInteger scale = BigInteger.ONE;
        for (ExactRational value : values) {
            scale = scale.divide(scale.gcd(value.denominator())).multiply(value.denominator());
            if (scale.bitLength() > 2048) return Map.of();
        }
        Map<K, BigInteger> weights = new LinkedHashMap<>();
        BigInteger common = BigInteger.ZERO;
        for (int i = 0; i < values.length; i++) {
            BigInteger value = values[i].numerator().multiply(scale.divide(values[i].denominator()));
            if (value.signum() != 0) weights.put(rowKeys.get(i), value);
            common = common.gcd(value);
        }
        BigInteger divisor = common;
        if (divisor.signum() > 0) weights.replaceAll((key, value) -> value.divide(divisor));
        return weights;
    }
}
