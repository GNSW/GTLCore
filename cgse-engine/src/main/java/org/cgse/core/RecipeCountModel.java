// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Sparse state equation of a backward closure, including every source. */
final class RecipeCountModel<K> extends CountScheduleInput<K> {
    // Model shell and collection headers. Closure traversal and live sparse
    // rows are charged separately, on both fresh and cached models.
    static final long BASE_WORKSPACE = 1024L;

    // Producer ordinals belong to this exact ordered source catalog. A
    // terminal, regional or funded projection has no authority to export them.
    List<GraphRecipe<K>> sourceCatalog;
    List<GraphRecipe<K>> verificationRecipes;
    Set<String> verificationExcluded = Set.of();
    final Map<K, Integer> ids;
    final Map<K, BigInteger> productionGoals = new LinkedHashMap<>();
    // Count both sides of a returned input, even when its net row cancels.
    // The closure already paid for this pass. Branches must not rescan it.
    final long incidences;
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
        return create(compiler, target, amount, stock, seeds, external, excluded, force, budget, false);
    }

    static <K> RecipeCountModel<K> forBounds(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                             Map<K, Long> seeds, Set<K> external, Set<String> excluded, PlanningBudget budget) {
        return create(compiler, target, amount, stock, seeds, external, excluded, false, budget);
    }

    static <K> RecipeCountModel<K> forProofs(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                             Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean force,
                                             PlanningBudget budget) {
        return create(compiler, target, amount, stock, seeds, external, excluded, force, budget);
    }

    /** Positive-only terminal proposal over the original physical bindings.
     * Supplied inputs terminate discovery but do not replace target production. */
    static <K> RecipeCountModel<K> terminalProposal(GraphCompiler<K> compiler, K target, long amount,
                                                   Map<K, Long> stock, Map<K, Long> seeds, Set<K> supplied,
                                                   Set<String> excluded, boolean force, PlanningBudget budget) {
        return create(compiler, target, amount, stock, seeds, supplied, excluded, force, budget, true);
    }

    private static <K> RecipeCountModel<K> create(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                                  Map<K, Long> seeds, Set<K> external, Set<String> excluded, boolean force,
                                                  PlanningBudget budget, boolean terminal) {
        long workspace = 0;
        try {
            CountCatalog<K> cached = null;
            if (!terminal) try {
                cached = compiler.countCatalog(target, seeds.keySet(), excluded, external);
            } catch (RuntimeException failure) {
                PlanRetention.secondaryFailure(budget, "count_lookup", failure);
            }
            if (cached != null) budget.check();
            var closure = cached != null ? cached.closure() :
                    compiler.countClosure(target, seeds.keySet(), excluded, budget,
                            terminal ? external : Set.of());
            if (closure == null) return null;
            var recipes = closure.recipes();
            var keys = closure.keys();
            // The overlay borrows external in both paths. Its immutable cache
            // key is charged to the catalog, never to the sparse workspace.
            // Reserve the complete sparse model even if some immutable rows
            // are shared. A concurrent cache eviction must not shrink the
            // active request's memory charge or change its admission.
            long fixed = BASE_WORKSPACE + 96L * (1L + seeds.size()) + 24L * recipes.size() + 384L * keys.size();
            if (closure.incidences() > (Long.MAX_VALUE - fixed) / 128L) return null;
            long sparseBytes = fixed + 128L * closure.incidences();
            if (force) {
                BigInteger goal = PlanningInventory.exactAmount(seeds, target).add(BigInteger.valueOf(amount));
                long extra = productionBytes(recipes.size(), PlanningInventory.exactAmount(stock, target),
                        amount, goal, external.contains(target));
                if (sparseBytes > Long.MAX_VALUE - extra) return null;
                sparseBytes += extra;
            }
            if (!budget.tryReserve(sparseBytes)) {
                budget.note("count_model", "skipped; sparse_bytes=" + sparseBytes + "; insufficient memory");
                return null;
            }
            workspace += sparseBytes;
            var goals = goals(target, amount, seeds);
            var model = cached != null ? new RecipeCountModel<>(cached, stock, external, budget, goals) :
                    new RecipeCountModel<>(recipes, keys, stock, external, budget, goals, closure.incidences(),
                            compiler.catalogIndex(), !terminal && compiler.reuseCountCatalogs() ? compiler : null);
            model.attach(compiler, excluded);
            if (!terminal) model.sourceCatalog = compiler.catalog();
            if (force) model.requireProduction(target, amount);
            if (cached != null) {
                budget.note("count_catalog", "reused; recipes=" + recipes.size() + "; materials=" + keys.size());
            } else if (!terminal && compiler.reuseCountCatalogs() && GraphCompiler.cacheableCountCatalog(
                    closure.weight() + external.size(), seeds.size(), excluded.size(), external.size())) {
                try {
                    var snapshot = CountCatalog.snapshot(model, closure.incidences(), budget);
                    if (snapshot != null) compiler.rememberCountCatalog(target, seeds.keySet(), excluded, external, snapshot);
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

    /** A selected region is a local relaxation. Keep upstream ports and projected
     * co-products in the physical key table. Materialize only constrained rows,
     * in their original order. A declined allocation yields no proof. */
    static final class Region<K> implements AutoCloseable {
        private final List<GraphRecipe<K>> recipes;
        private final Map<K, BigInteger> goals;
        private final Map<K, Long> stock;
        private final Set<K> external;
        private final PlanningBudget budget;
        private final Map<K, Integer> ids = new LinkedHashMap<>();
        private final List<K> keys = new ArrayList<>();
        private final Set<K> supplied = new LinkedHashSet<>();
        private final BitSet produced = new BitSet(), consumed = new BitSet();
        private final List<ExactLinearProgram.RowBuilder> rows = new ArrayList<>();
        // Index ports, open rows, append coefficients, freeze. Each cursor
        // owns its iteration state so migration never restarts a large row.
        private int phase, position;
        private Iterator<K> ports;
        private boolean outputs;
        private long bytes, entries;
        private RecipeCountModel<K> result;
        private boolean finiteInputs;
        private BigInteger residual = BigInteger.ZERO, cost = BigInteger.ZERO;
        private boolean conserved = true;

        // The sum of the active balance rows is itself a valid row.
        // If no nonnegative firing can raise this sum of resources,
        // their total shortfall cannot be repaired within this opening.
        // Accumulate while visiting the original sparse terms. Dropped
        // rows (including external supply) must not enter either sum.
        boolean aggregateConflict() {
            return result != null && finiteInputs && conserved && residual.signum() < 0;
        }

        /** A funded region has an explicit opening box. Raw ports are
         * constrained too, except those explicitly supplied by the host. */
        Region<K> retainInputBounds() {
            if (phase != 0) throw new IllegalStateException("Region already indexed");
            finiteInputs = true;
            return this;
        }

        Region(List<GraphRecipe<K>> recipes, Map<K, BigInteger> goals, Map<K, Long> stock,
               Set<K> external, PlanningBudget budget) {
            this.recipes = recipes;
            this.goals = goals;
            this.stock = stock;
            this.external = external;
            this.budget = budget;
        }

        boolean step() {
            if (phase == 0) {
                if (!allocate(1024L + 96L * (goals.size() + (long) external.size()))) return true;
                supplied.addAll(external);
                phase = 1;
            }
            do {
                if (phase == 1 || phase == 3) {
                    if (position == recipes.size()) {
                        if (phase == 3) result = new RecipeCountModel<>(this);
                        phase++;
                        position = 0;
                        continue;
                    }
                    var recipe = recipes.get(position);
                    if (ports == null) {
                        budget.check();
                        if (phase == 1) entries += recipe.inputs().size() + (long) recipe.outputs().size();
                        ports = recipe.inputs().keySet().iterator();
                    }
                    if (!outputs && !ports.hasNext()) {
                        outputs = true;
                        ports = recipe.outputs().keySet().iterator();
                    }
                    if (ports.hasNext()) {
                        K key = ports.next();
                        if (phase == 1) {
                            if (!index(key, outputs ? produced : consumed)) return true;
                        } else if ((!outputs || !recipe.inputs().containsKey(key)) && !add(recipe, key)) return true;
                        continue;
                    }
                    if (finiteInputs && phase == 3 && conserved) {
                        conserved = cost.signum() >= 0;
                        cost = BigInteger.ZERO;
                    }
                    ports = null;
                    outputs = false;
                } else {
                    if (position == keys.size()) {
                        if (phase == 4) return true;
                        phase++;
                        position = 0;
                        continue;
                    }
                    K key = keys.get(position);
                    budget.check();
                    if (phase == 2) {
                        if (!finiteInputs && !produced.get(position)) supplied.add(key);
                        boolean active = !supplied.contains(key) && (consumed.get(position)
                                || goals.getOrDefault(key, BigInteger.ZERO).signum() > 0);
                        if (active && !allocate(224)) return true;
                        rows.add(active ? new ExactLinearProgram.RowBuilder() : null);
                    } else if (rows.get(position) != null) {
                        var available = PlanningInventory.exactAmount(stock, key).subtract(result.goal(key));
                        result.constraints.add(rows.get(position).build(available));
                        if (finiteInputs && conserved) residual = residual.add(available);
                        result.rowKeys.add(key);
                    }
                }
                position++;
            } while (!budget.yieldRequested());
            return false;
        }

        private boolean allocate(long amount) {
            if (!budget.tryReserve(amount)) return false;
            bytes += amount;
            return true;
        }

        private boolean index(K key, BitSet seen) {
            budget.check();
            Integer index = ids.get(key);
            if (index == null) {
                // Ordered id, physical key, optional boundary set and index bits.
                if (!allocate(160)) return false;
                ids.put(key, index = keys.size());
                keys.add(key);
            }
            seen.set(index);
            return true;
        }

        private boolean add(GraphRecipe<K> recipe, K key) {
            budget.check();
            var row = rows.get(ids.get(key));
            if (row == null) return true;
            BigInteger value = coefficient(recipe, key);
            if (value.signum() != 0) {
                if (!allocate(128)) return false;
                if (finiteInputs && conserved) cost = cost.add(value);
                row.add(position, value);
            }
            return true;
        }

        RecipeCountModel<K> take() {
            if (result == null) return null;
            if (position != keys.size() || phase != 4) throw new IllegalStateException("Unfinished region");
            var model = result;
            result = null;
            model.memory = bytes;
            bytes = 0;
            return model;
        }

        @Override
        public void close() {
            budget.release(bytes);
            bytes = 0;
        }
    }

    private RecipeCountModel(Region<K> region) {
        super(region.recipes, Collections.unmodifiableList(region.keys), region.stock,
                Collections.unmodifiableSet(region.supplied), region.budget, region.goals);
        incidences = region.entries;
        ids = Collections.unmodifiableMap(region.ids);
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
            var result = new RecipeCountModel<>(List.copyOf(recipes), List.copyOf(keys), stock, external, budget, goals,
                    entries, null, null);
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
                             Set<K> external, PlanningBudget budget, Map<K, BigInteger> goals, long incidences,
                             GraphCatalogIndex<K> index, GraphCompiler<K> rowOwner) {
        super(recipes, keys, stock, external, budget, goals);
        this.incidences = incidences;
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
                            // A new goal or a previously supplied material can
                            // lack a donor row. Inspect both ports before any
                            // configuration arithmetic or exact term allocation.
                            var recipe = recipes.get(i);
                            budget.operations(PlanningBudget.Operation.SCAN, 0, 2);
                            if (!recipe.inputs().containsKey(key) && !recipe.outputs().containsKey(key)) continue;
                            budget.check();
                            BigInteger value = coefficient(recipe, key);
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
        for (K key : keys) if (!external.contains(key))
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
        incidences = source.incidences;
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
        incidences = structure.incidences;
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
