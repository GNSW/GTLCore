// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optimistic integer supply bounds and independently checked, exact resource certificates. */
final class ConservationAnalysis<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final Set<String> excluded;

    private final List<GraphRecipe<K>> recipes;
    private final Map<K, Long> stock, goals;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final K target;
    private final BigInteger amount;
    private final Map<K, Integer> ids = new LinkedHashMap<>(), producers = new HashMap<>();
    private final Map<K, List<Integer>> consumers = new HashMap<>();
    private final Map<K, BigInteger> upper = new HashMap<>(), produced = new HashMap<>();
    private final ArrayDeque<Integer> ready = new ArrayDeque<>();
    private List<SupplySchedule.Source<K>> activated;
    private long sourceBytes;
    private int remaining, start;
    private List<BigInteger[]> basis;
    private List<K> keys;
    private final int[] waiting;
    private BigInteger[][] matrix, positive;
    private ConservationElimination elimination;
    private BigInteger[] vector, ray;
    private BigInteger copies, deficit;
    private int phase, index, coordinate, entry, balanceAt, recipeAt;
    private long growth, scratch;
    private boolean blocked, coproduct;
    private BigInteger largestOutput = BigInteger.ZERO;

    private boolean probing;
    private long memory, probeMemory;

    /** A stock view can select only one sole-output producer per key.
     * This is local to those views. A mixture can still fund the request. */
    boolean needsMultipleSources(boolean forceCraft) {
        if (coproduct || !upper.containsKey(target) || !produced.containsKey(target)) return false;
        BigInteger demand = goal(target).subtract(PlanningInventory.exactAmount(stock, target));
        return largestOutput.compareTo(forceCraft ? demand.max(amount) : demand) < 0;
    }

    ConservationAnalysis(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                         Map<K, Long> required, Set<String> excluded, PlanningBudget budget) {
        this(compiler, target, amount, stock, external, required, excluded, budget,
                excluded.isEmpty() ? compiler.catalog() :
                        compiler.catalog().stream().filter(r -> !excluded.contains(r.id())).toList());
    }

    ConservationAnalysis(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                         Map<K, Long> required, Set<String> excluded, PlanningBudget budget, List<GraphRecipe<K>> domain) {
        recipes = domain;
        this.compiler = compiler;
        this.excluded = excluded;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
        goals = new LinkedHashMap<>(required);
        // Keep delivery separate from a same-key seed, without long addition.
        this.target = target;
        this.amount = BigInteger.valueOf(amount);
        ids.put(target, 0);
        reserve(128L + 40L * recipes.size());
        waiting = new int[recipes.size()];
    }

    boolean step() {
        if (phase == 6) return true;
        if (phase < 3) budget.check();
        else budget.checkpoint();
        if (phase == 0) {
            if (index < recipes.size()) {
                int id = index++;
                GraphRecipe<K> recipe = recipes.get(id);
                for (K key : recipe.outputs().keySet()) {
                    budget.check();
                    ids.computeIfAbsent(key, k -> ids.size());
                    producers.merge(key, 1, Integer::sum);
                    reserve(96);
                }
                for (var input : recipe.inputs().entrySet()) {
                    budget.check();
                    ids.computeIfAbsent(input.getKey(), k -> ids.size());
                    if (input.getValue().longValue() == recipe.configurationInputs().getOrDefault(input.getKey(), 0L)) continue;
                    waiting[id]++;
                    consumers.computeIfAbsent(input.getKey(), k -> new ArrayList<>()).add(id);
                    reserve(96);
                }
                return false;
            }
            keys = new ArrayList<>(ids.keySet());
            // A required key can be absent from every recipe. It must
            // still be supplied, but is not a column of the cached kernel.
            for (K key : goals.keySet()) if (!ids.containsKey(key) && !external.contains(key)
                    && PlanningInventory.exactAmount(stock, key).compareTo(goal(key)) < 0) return finish(true);
            for (K key : keys) if (!producers.containsKey(key) && !external.contains(key)
                    && publish(key, PlanningInventory.exactAmount(stock, key))) return finish(true);
            // The activation trace is optional. A missing trace may only
            // decline the schedule proposal, never the upper bound itself.
            if (!ready.isEmpty() && goals.isEmpty()) {
                long bytes = 128L + 96L * recipes.size();
                if (budget.tryReserveSpare(bytes)) {
                    sourceBytes = bytes;
                    activated = new ArrayList<>();
                }
            }
            phase = 1;
            return false;
        }
        if (phase == 1) {
            if (!ready.isEmpty()) {
                if (activated != null && remaining == 0) {
                    remaining = ready.size();
                    start = activated.size();
                }
                if (activated != null) remaining--;
                GraphRecipe<K> recipe = recipes.get(ready.removeFirst());
                BigInteger runs = null;
                for (var input : recipe.inputs().entrySet()) {
                    budget.check();
                    long consumed = input.getValue() - recipe.configurationInputs().getOrDefault(input.getKey(), 0L);
                    if (consumed == 0) continue;
                    BigInteger bound = upper.get(input.getKey()).divide(BigInteger.valueOf(consumed));
                    runs = runs == null ? bound : runs.min(bound);
                }
                // No consumed inputs means unbounded production in this relaxation.
                if (runs == null) return false;
                if (activated != null && runs.signum() > 0 && recipe.configurationInputs().isEmpty())
                    activated.add(new SupplySchedule.Source<>(recipe, runs, start));
                for (var output : recipe.outputs().entrySet()) {
                    budget.check();
                    K key = output.getKey();
                    BigInteger bound = runs.multiply(BigInteger.valueOf(output.getValue()));
                    produced.merge(key, bound, BigInteger::add);
                    if (key.equals(target)) {
                        largestOutput = largestOutput.max(bound);
                        coproduct |= recipe.outputs().size() != 1;
                    }
                    if (producers.merge(key, -1, Integer::sum) == 0 && !external.contains(key)
                            && publish(key, produced.get(key).add(PlanningInventory.exactAmount(stock, key))))
                        return finish(true);
                }
                return false;
            }
            releaseSources();
            var kernel = compiler.conservationBasis(target, excluded);
            if (kernel != null && kernel.sameOrder(keys, budget)) return restore(kernel, false);
            var donor = compiler.conservationDonor(excluded);
            if (donor != null && donor.canProbe(ids, budget)) return restore(donor, true);
            return beginElimination();
        }
        if (phase == 2) {
            if (matrix == null && !tryWorkspace()) return finish(false);
            if (index < recipes.size()) {
                budget.operations(PlanningBudget.Operation.SCAN, 0, keys.size());
                BigInteger[] values = matrix[index] = new BigInteger[keys.size()];
                Arrays.fill(values, BigInteger.ZERO);
                GraphRecipe<K> recipe = recipes.get(index++);
                for (K key : recipe.outputs().keySet()) {
                    budget.check();
                    values[ids.get(key)] = RecipeCountModel.delta(recipe, key);
                }
                for (K key : recipe.inputs().keySet()) {
                    budget.check();
                    values[ids.get(key)] = RecipeCountModel.delta(recipe, key);
                }
                return false;
            }
            elimination = new ConservationElimination(matrix, keys.size(), budget);
            phase = 3;
        }
        if (phase == 3) {
            if (!elimination.step()) return false;
            basis = elimination.basis();
            if (basis == null) return finish(false);
            compiler.rememberConservationBasis(target, excluded, keys, basis, budget);
            beginValidation();
        }
        if (phase == 4) {
            // Index each nonnegative ray once, preserving original basis order.
            if (index < basis.size()) {
                BigInteger[] candidate = basis.get(index++);
                budget.operations(PlanningBudget.Operation.SCAN, 0, candidate.length);
                for (BigInteger value : candidate) if (value.signum() < 0) return false;
                budget.operations(PlanningBudget.Operation.SCAN, 0, candidate.length);
                for (int i = 0; i < candidate.length; i++)
                    if (positive[i] == null && candidate[i].signum() > 0) positive[i] = candidate;
                return false;
            }
            phase = 5;
            index = 0;
        }
        return validate();
    }

    private boolean beginElimination() {
        index = 0;
        phase = 2;
        return false;
    }

    private long validationBytes() {
        return 32L + 8L * keys.size() + ConservationElimination.vectorBytes(keys.size());
    }

    long workspaceBytes() {
        long rows = recipes.size();
        long fixed = 128L + 8L * rows + 4L * Math.min(rows, keys.size()) + validationBytes();
        long rowBytes = ConservationElimination.vectorBytes(keys.size());
        if (rows > (Long.MAX_VALUE - fixed) / rowBytes) return Long.MAX_VALUE;
        return fixed + rows * rowBytes;
    }

    // A parked analysis has not touched or reserved a dense row yet.
    private boolean tryWorkspace() {
        long workspace = workspaceBytes();
        if (!budget.tryReserveSpare(workspace)) return false;
        memory += workspace;
        matrix = new BigInteger[recipes.size()][];
        return true;
    }

    private boolean restore(ConservationKernel<K> kernel, boolean probe) {
        long bytes = kernel.bytes + validationBytes();
        if (!budget.tryReserveSpare(bytes)) return beginElimination();
        memory += bytes;
        probeMemory = probe ? bytes : 0;
        basis = new ArrayList<>();
        kernel.restore(basis, ids, probe, budget);
        probing = probe;
        beginValidation();
        return false;
    }

    private void beginValidation() {
        positive = new BigInteger[keys.size()][];
        phase = 4;
        index = 0;
    }

    private boolean validate() {
        if (vector == null) {
            if (index == basis.size()) {
                if (!probing) return finish(false);
                // A donor can only prove a deficit. An unsuccessful probe
                // must still allow elimination in the current column order.
                basis = null;
                positive = null;
                budget.release(probeMemory);
                memory -= probeMemory;
                probeMemory = 0;
                probing = false;
                return beginElimination();
            }
            budget.operations(PlanningBudget.Operation.SCAN, 0, keys.size());
            vector = basis.get(index++).clone();
            boolean negate = vector[ids.get(target)].signum() < 0;
            growth = 0;
            for (int i = 0; i < vector.length; i++) {
                if (negate) vector[i] = vector[i].negate();
                growth += ConservationElimination.extra(vector[i]);
            }
            if (!fitVector()) return skip();
            coordinate = entry = balanceAt = recipeAt = 0;
            deficit = BigInteger.ZERO;
        }
        // Once a coordinate is nonnegative, no nonnegative repair can
        // decrease it. The complete deficit is evaluated after all repairs.
        while (coordinate < vector.length) {
            if (ray == null) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (vector[coordinate].signum() >= 0) {
                    coordinate++;
                    if (budget.yieldRequested()) return false;
                    continue;
                }
                ray = positive[coordinate];
                if (ray == null) return skip();
                copies = CheckedAmounts.ceilDiv(vector[coordinate].negate(), ray[coordinate]);
                entry = 0;
            }
            while (entry < vector.length) {
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(copies.bitLength(), ray[entry].bitLength()));
                BigInteger old = vector[entry];
                BigInteger value = old.add(ray[entry].multiply(copies));
                growth += ConservationElimination.extra(value) - ConservationElimination.extra(old);
                if (!fitVector()) return skip();
                vector[entry++] = value;
                if (budget.yieldRequested()) return false;
            }
            ray = null;
            coordinate++;
        }
        while (balanceAt < vector.length) {
            int i = balanceAt++;
            BigInteger weight = vector[i];
            budget.operation(PlanningBudget.Operation.INTEGER, weight.bitLength());
            K key = keys.get(i);
            if (weight.signum() < 0 || weight.signum() > 0 && external.contains(key)) return skip();
            deficit = deficit.add(weight.multiply(goal(key).subtract(PlanningInventory.exactAmount(stock, key))));
            if (budget.yieldRequested()) return false;
        }
        if (deficit.signum() <= 0) return skip();
        // Check every allowed original recipe, independently of the reduced
        // matrix and of the compiler's cached basis. A reusable input's
        // virtual return cannot increase the physical resource balance.
        while (recipeAt < recipes.size()) {
            GraphRecipe<K> recipe = recipes.get(recipeAt++);
            BigInteger delta = BigInteger.ZERO;
            for (var output : recipe.outputs().entrySet()) {
                budget.check();
                delta = delta.add(vector[ids.get(output.getKey())].multiply(BigInteger.valueOf(output.getValue())));
            }
            for (var input : recipe.inputs().entrySet()) {
                budget.check();
                K key = input.getKey();
                long consumed = input.getValue() - recipe.configurationInputs().getOrDefault(key, 0L)
                        + recipe.reusableInputs().getOrDefault(key, 0L);
                delta = delta.subtract(vector[ids.get(key)].multiply(BigInteger.valueOf(consumed)));
            }
            if (delta.signum() > 0) return skip();
            if (budget.yieldRequested()) return false;
        }
        PlanRetention.optional(budget, "conservation_cache", () -> {
            if (!budget.tryCacheScan(keys.size())) return;
            Map<K, BigInteger> weights = new LinkedHashMap<>();
            for (int i = 0; i < keys.size(); i++) if (vector[i].signum() > 0) weights.put(keys.get(i), vector[i]);
            compiler.rememberQuantityCertificate(excluded, weights);
        });
        return finish(true);
    }

    private boolean fitVector() {
        if (growth <= scratch) return true;
        if (!budget.tryReserveSpare(growth - scratch)) return false;
        memory += growth - scratch;
        scratch = growth;
        return true;
    }

    private boolean skip() {
        vector = ray = null;
        return false;
    }

    private BigInteger goal(K key) {
        BigInteger value = BigInteger.valueOf(goals.getOrDefault(key, 0L));
        return key.equals(target) ? value.add(amount) : value;
    }

    // A finite upper bound is usable as soon as every producer
    // contributed. Later consumers cannot increase that supply.
    private boolean publish(K key, BigInteger value) {
        if (value.compareTo(goal(key)) < 0) return true;
        upper.put(key, value);
        for (int consumer : consumers.getOrDefault(key, List.of())) if (--waiting[consumer] == 0) ready.add(consumer);
        return false;
    }

    SupplySchedule<K> takeProposal(boolean forceCraft) {
        if (activated == null || phase != 1 || !ready.isEmpty() || activated.isEmpty()) return null;
        // A finite prefix can feed a terminal whose other producers
        // remain unbounded. This is a candidate, never a proof of capacity.
        List<GraphRecipe<K>> exits = upper.containsKey(target) || produced.containsKey(target)
                ? List.of() : compiler.producers(target);
        if (activated.size() + exits.size() < 2) return null;
        long bytes = 512L + 192L * ids.size() + 400L * ((long) activated.size() + exits.size());
        if (!budget.tryReserveSpare(bytes)) return null;
        BigInteger required = forceCraft ? amount.add(PlanningInventory.exactAmount(stock, target)) : amount;
        var schedule = new SupplySchedule<>(activated, upper, produced, exits, excluded,
                stock, target, required, budget, bytes + sourceBytes);
        sourceBytes = 0;
        activated = null;
        return schedule;
    }

    private void releaseSources() {
        activated = null;
        budget.release(sourceBytes);
        sourceBytes = 0;
    }

    private void reserve(long bytes) {
        budget.reserve(bytes);
        memory += bytes;
    }

    private boolean finish(boolean value) {
        blocked = value;
        phase = 6;
        close();
        return true;
    }

    @Override
    public void close() {
        releaseSources();
        if (elimination != null) elimination.close();
        elimination = null;
        matrix = positive = null;
        basis = null;
        vector = ray = null;
        budget.release(memory);
        memory = 0;
    }

    boolean eliminating() {
        // A deferred elimination cannot hold back the sparse bounds.
        // Wake a competing search only once this pass entered the matrix.
        return phase == 2 && matrix != null || phase == 3;
    }

    boolean readyForElimination() {
        return phase == 1 && ready.isEmpty();
    }

    // A finite target bound gets its normal priority. More reactions than
    // material balances guarantee a nontrivial right nullspace, not feasible
    // counts. Give sparse propagation a turn before dense elimination when
    // activation bounded some inputs but left the target open. If no
    // finite input bound propagated, keep conservation first.
    boolean deferForCountBounds() {
        return phase == 2 && matrix == null && !external.contains(target) &&
                !upper.isEmpty() && !upper.containsKey(target) && recipes.size() > keys.size() &&
                budget.availableBytes() - RecipeCountModel.BASE_WORKSPACE >= workspaceBytes();
    }

    boolean blocked() {
        if (phase != 6) throw new IllegalStateException("Quantity analysis is incomplete");
        return blocked;
    }
}
