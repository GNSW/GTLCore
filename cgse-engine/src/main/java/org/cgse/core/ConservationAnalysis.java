// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optimistic integer supply bounds and independently checked, exact resource certificates. */
final class ConservationAnalysis<K> implements AutoCloseable {
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();

    private final GraphCompiler<K> compiler;
    private final Set<String> excluded;
    private final long allowance;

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
    private final List<BigInteger[]> basis = new ArrayList<>();
    private List<K> keys;
    private int[] waiting, pivots;
    private static final int BASIS_LIMIT = 16;
    private BigInteger[][] matrix;
    private int phase, index, rank, column, row, free;
    private boolean blocked, coproduct;
    private BigInteger largestOutput = BigInteger.ZERO;

    private boolean probing;
    private long memory, eliminationWork, probeMemory;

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
        allowance = Math.min(1_000_000, budget.remainingWork() / 4);
        this.stock = stock;
        this.external = external;
        this.budget = budget;
        goals = new LinkedHashMap<>(required);
        // Keep delivery separate from a same-key seed, without long addition.
        this.target = target;
        this.amount = BigInteger.valueOf(amount);
        ids.put(target, 0);
        waiting = new int[recipes.size()];
        reserve(128L + 40L * recipes.size());
    }

    boolean step() {
        if (phase == 6) return true;
        long before = budget.threadTicks();
        // A failed optional donor must leave the original elimination's local
        // allowance intact. Its actual inference work still charges the order.
        boolean eliminating = phase >= 2 && phase <= 5 && !probing;
        try {
            if (eliminating && eliminationWork >= allowance) return finish(false);
            return advance();
        } finally {
            if (eliminating) eliminationWork += charges.add(budget, before);
        }
    }

    private boolean advance() {
        budget.check();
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
                if (budget.tryReserve(bytes)) {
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
            // Dense exact elimination is only a bounded aid for small coupled
            // regions. A skipped/exhausted aid never proves infeasibility.
            if (keys.size() > 192 || recipes.size() > 192) return finish(false);
            var kernel = compiler.conservationBasis(target, excluded);
            if (kernel != null && kernel.sameOrder(keys)) return restore(kernel, false);
            var donor = compiler.conservationDonor(excluded);
            if (donor != null && donor.canProbe(ids, budget, allowance)) return restore(donor, true);
            return beginElimination();
        }
        if (phase == 2) {
            if (matrix == null && !tryWorkspace()) return finish(false);
            if (index < recipes.size()) {
                BigInteger[] values = matrix[index];
                Arrays.fill(values, BigInteger.ZERO);
                GraphRecipe<K> recipe = recipes.get(index++);
                recipe.outputs().forEach((k, n) -> values[ids.get(k)] = BigInteger.valueOf(n));
                recipe.inputs().forEach((k, n) -> values[ids.get(k)] = values[ids.get(k)].subtract(BigInteger.valueOf(n - recipe.configurationInputs().getOrDefault(k, 0L))));
                return false;
            }
            row = -1;
            phase = 3;
        }
        if (phase == 3) {
            if (row >= 0 && row < matrix.length) {
                BigInteger[] values = matrix[row++], pivot = matrix[rank];
                BigInteger factor = values[column];
                if (factor.signum() == 0) return false;
                BigInteger divisor = pivot[column], gcd = BigInteger.ZERO;
                for (int j = column; j < keys.size(); j++) {
                    budget.check();
                    values[j] = values[j].multiply(divisor).subtract(pivot[j].multiply(factor));
                    if (values[j].bitLength() > 4096) return finish(false);
                    // Once coprime, later coefficients cannot change the GCD.
                    if (!gcd.equals(BigInteger.ONE)) gcd = gcd.gcd(values[j]);
                }
                if (gcd.compareTo(BigInteger.ONE) > 0)
                    for (int j = column; j < keys.size(); j++) values[j] = values[j].divide(gcd);
                return false;
            }
            if (row >= 0) {
                pivots[rank++] = column++;
                row = -1;
            }
            if (column >= keys.size() || rank == matrix.length) {
                if (keys.size() - rank > BASIS_LIMIT) return finish(false);
                phase = 4;
                return false;
            }
            int found = rank;
            while (found < matrix.length && matrix[found][column].signum() == 0) found++;
            if (found == matrix.length) column++;
            else {
                BigInteger[] swap = matrix[rank];
                matrix[rank] = matrix[found];
                matrix[found] = swap;
                row = rank + 1;
            }
            return false;
        }
        if (phase == 4) {
            if (free < keys.size()) {
                int choice = free++;
                for (int i = 0; i < rank; i++) if (pivots[i] == choice) return false;
                BigInteger[] vector = new BigInteger[keys.size()];
                Arrays.fill(vector, BigInteger.ZERO);
                vector[choice] = BigInteger.ONE;
                for (int i = rank - 1; i >= 0; i--) {
                    int pivot = pivots[i];
                    BigInteger sum = BigInteger.ZERO;
                    for (int j = pivot + 1; j < keys.size(); j++) {
                        budget.check();
                        sum = sum.add(matrix[i][j].multiply(vector[j]));
                    }
                    BigInteger common = matrix[i][pivot].gcd(sum);
                    BigInteger scale = matrix[i][pivot].abs().divide(common);
                    for (int j = 0; j < vector.length; j++) {
                        if (!scale.equals(BigInteger.ONE)) vector[j] = vector[j].multiply(scale);
                        if (vector[j].bitLength() > 4096) return finish(false);
                    }
                    // common divides sum exactly, and scale = abs(pivot)/common.
                    // Cancel before forming the otherwise redundant large product.
                    vector[pivot] = common.equals(BigInteger.ONE) ? sum : sum.divide(common);
                    if (matrix[i][pivot].signum() > 0) vector[pivot] = vector[pivot].negate();
                }
                basis.add(vector);
                return false;
            }
            compiler.rememberConservationBasis(target, excluded, keys, basis, budget);
            phase = 5;
            index = 0;
        }
        if (phase == 5) {
            if (index == basis.size()) {
                if (!probing) return finish(false);
                // A donor's rays are only a short probe. Failure to find a
                // deficit cannot replace this target's original basis search.
                basis.clear();
                budget.release(probeMemory);
                memory -= probeMemory;
                probeMemory = 0;
                probing = false;
                return beginElimination();
            }
            BigInteger[] vector = basis.get(index++).clone();
            if (vector[ids.get(target)].signum() < 0) for (int i = 0; i < vector.length; i++) vector[i] = vector[i].negate();
            // Positive conservation rays can repair negative catalyst weights
            // without invalidating already nonnegative coordinates.
            for (int i = 0; i < vector.length; i++) if (vector[i].signum() < 0) {
                for (BigInteger[] ray : basis) if (ray[i].signum() > 0 && Arrays.stream(ray).allMatch(v -> v.signum() >= 0)) {
                    BigInteger copies = CheckedAmounts.ceilDiv(vector[i].negate(), ray[i]);
                    for (int j = 0; j < vector.length; j++) {
                        vector[j] = vector[j].add(ray[j].multiply(copies));
                        if (vector[j].bitLength() > 4096) return false;
                    }
                    break;
                }
            }
            if (certificate(vector)) {
                PlanRetention.optional(budget, "conservation_cache", () -> {
                    Map<K, BigInteger> weights = new LinkedHashMap<>();
                    for (int i = 0; i < keys.size(); i++) if (vector[i].signum() > 0) weights.put(keys.get(i), vector[i]);
                    compiler.rememberQuantityCertificate(excluded, weights);
                });
                return finish(true);
            }
            return false;
        }
        return true;
    }

    private boolean beginElimination() {
        // Rank cannot exceed the number of reactions. Even a full-row-rank
        // matrix can therefore exceed the basis limit. Check after cache
        // and donor reuse, before allocating or reducing a single row.
        if (keys.size() - recipes.size() > BASIS_LIMIT) return finish(false);
        index = 0;
        phase = 2;
        return false;
    }

    long workspaceBytes() {
        return 576L * keys.size() * (recipes.size() + 16L);
    }

    // A parked analysis has not touched or reserved a dense row yet.
    private boolean tryWorkspace() {
        long workspace = workspaceBytes();
        if (!budget.tryReserve(workspace)) return false;
        memory += workspace;
        matrix = new BigInteger[recipes.size()][keys.size()];
        pivots = new int[Math.min(keys.size(), recipes.size())];
        return true;
    }

    private boolean restore(ConservationKernel<K> kernel, boolean probe) {
        if (!budget.tryReserve(kernel.bytes)) return probe ? beginElimination() : finish(false);
        memory += kernel.bytes;
        probeMemory = probe ? kernel.bytes : 0;
        kernel.restore(basis, ids, probe, budget);
        probing = probe;
        phase = 5;
        index = 0;
        return false;
    }

    private boolean certificate(BigInteger[] weights) {
        BigInteger available = BigInteger.ZERO, required = BigInteger.ZERO;
        for (int i = 0; i < keys.size(); i++) {
            budget.check();
            K key = keys.get(i);
            BigInteger weight = weights[i];
            if (weight.signum() < 0 || external.contains(key) && weight.signum() != 0) return false;
            available = available.add(weight.multiply(PlanningInventory.exactAmount(stock, key)));
            required = required.add(weight.multiply(goal(key)));
        }
        if (available.compareTo(required) >= 0) return false;
        // Verify against every allowed original recipe, not the transformed
        // matrix or a single selected source graph. Never use floating point.
        for (GraphRecipe<K> recipe : recipes) {
            BigInteger delta = BigInteger.ZERO;
            for (var output : recipe.outputs().entrySet()) {
                budget.check();
                delta = delta.add(weights[ids.get(output.getKey())].multiply(BigInteger.valueOf(output.getValue())));
            }
            for (var input : recipe.inputs().entrySet()) {
                budget.check();
                delta = delta.subtract(weights[ids.get(input.getKey())].multiply(BigInteger.valueOf(input.getValue() - recipe.configurationInputs().getOrDefault(input.getKey(), 0L))));
            }
            if (delta.signum() > 0) return false;
        }
        return true;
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
        long bytes = 512L + 192L * ids.size() + 400L * (activated.size() + exits.size());
        if (!budget.tryReserve(bytes)) return null;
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
        budget.release(memory);
        memory = 0;
    }

    // A finite target bound gets its normal priority. More reactions than
    // material balances guarantee a nontrivial right nullspace, not feasible
    // counts. Give sparse propagation a turn before dense elimination when
    // activation bounded some inputs but left the target open. If no
    // finite input bound propagated, keep conservation first.
    boolean deferForCountBounds() {
        return phase == 2 && matrix == null && !external.contains(target) &&
                !upper.isEmpty() && !upper.containsKey(target) && recipes.size() > keys.size() &&
                budget.availableBytes() >= workspaceBytes() + RecipeCountModel.BASE_WORKSPACE;
    }

    boolean blocked() {
        if (phase != 6) throw new IllegalStateException("Quantity analysis is incomplete");
        return blocked;
    }
}
