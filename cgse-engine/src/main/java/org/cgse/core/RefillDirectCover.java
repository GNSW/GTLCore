// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Improve one retained purchase without assigning prices to other
 * materials. Only direct ordinary producers with terminal inputs qualify.
 */
final class RefillDirectCover<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> retained;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final Set<String> excluded;
    private final PlanningBudget budget;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final boolean force;
    private final K purchase, target;
    private final BigInteger demand, credit, incumbent;
    private final Iterator<GraphRecipe<K>> producers;
    private final Map<K, BigInteger> capacities = new HashMap<>();
    private final Map<K, BigInteger> goals = new LinkedHashMap<>(), gaps = new LinkedHashMap<>();
    private final long allowance;
    private final String failure;
    private Iterator<Map.Entry<K, Long>> seeds;
    private BigInteger price, output, quantum = BigInteger.ZERO, others = BigInteger.ZERO;
    private MissingMaterialExpansion<K> trial;
    private GraphPlan<K> result;
    private Map<K, Long> mandatory = Map.of();
    private int covered;

    RefillDirectCover<K> require(Map<K, Long> mandatory) {
        this.mandatory = mandatory;
        return this;
    }
    private long memory;

    RefillDirectCover(GraphCompiler<K> compiler, GraphPlan<K> retained, Map<K, Long> stock,
                      Set<K> external, Set<String> excluded, boolean force, PlanningBudget budget) {
        this.compiler = compiler; this.retained = retained; this.stock = stock;
        this.external = external; this.excluded = excluded; this.force = force; this.budget = budget;
        purchase = retained.missingExact().keySet().iterator().next();
        incumbent = retained.missingExact().get(purchase);
        target = retained.target(); producers = compiler.producers(target).iterator();
        var amount = BigInteger.valueOf(retained.amount());
        credit = force ? amount : BigInteger.ZERO;
        demand = amount.add(reserve(target)).subtract(PlanningInventory.exactAmount(stock, target)).max(credit);
        allowance = budget.remainingWork() / 8; failure = budget.failureDetail();
    }

    private BigInteger reserve(K key) { return BigInteger.valueOf(retained.seeds().getOrDefault(key, 0L)); }

    private boolean inspect(GraphRecipe<K> recipe) {
        if (excluded.contains(recipe.id())) return true;
        if (!RefillBatchCounts.ordinary(recipe, target)) return false;
        var port = recipe.inputs().entrySet().iterator().next();
        K input = port.getKey();
        if (external.contains(input) || !compiler.producers(input).isEmpty()) return false;
        var c = BigInteger.valueOf(port.getValue());
        var a = BigInteger.valueOf(recipe.outputs().get(target));
        if (purchase.equals(input)) {
            quantum = quantum.gcd(c);
            if (price == null || c.multiply(output).compareTo(price.multiply(a)) < 0) {
                price = c; output = a;
            }
        } else {
            // A group shares one inventory. Its best fractional exchange
            // rate bounds the entire group's output, not just this recipe.
            var free = PlanningInventory.exactAmount(stock, input).subtract(reserve(input)).max(BigInteger.ZERO);
            var capacity = free.multiply(a).divide(c);
            var old = capacities.getOrDefault(input, BigInteger.ZERO);
            if (capacity.compareTo(old) > 0) {
                capacities.put(input, capacity);
                others = others.add(capacity.subtract(old));
            }
        }
        return true;
    }

    private boolean canImprove() {
        if (price == null) return false;
        // With all other inputs at their fractional upper bounds, the
        // remaining demand costs at least this many whole input quanta.
        var residual = demand.subtract(others).max(BigInteger.ZERO);
        var units = CheckedAmounts.ceilDiv(residual.multiply(price), output.multiply(quantum));
        var lower = units.multiply(quantum).add(reserve(purchase)).subtract(PlanningInventory.exactAmount(stock, purchase));
        return lower.compareTo(incumbent) < 0;
    }

    boolean step() {
        try (var visit = service.enter(budget)) {
            budget.checkpoint();
            if (service.work() >= allowance || demand.signum() == 0) return true;
            if (trial != null) {
                if (!trial.step()) return false;
                var plan = trial.result();
                if (plan == null || trial.prefixProduction().compareTo(credit) < 0) return true;
                if (plan.feasible()) result = plan;
                else if (plan.missingExact().size() == 1 &&
                        plan.missingExact().getOrDefault(purchase, incumbent).compareTo(incumbent) < 0)
                    result = plan.withMissingSourcesFrom(retained);
                return true;
            }
            if (memory == 0) {
                long bytes = 1024L + 192L * compiler.producers(target).size() + 384L * retained.seeds().size();
                if (bytes > budget.availableBytes() / 4 || !budget.tryReserve(bytes)) return true;
                memory = bytes;
            }
            for (int i = 0; i < 32; i++) {
                budget.check();
                if (seeds == null) {
                    if (producers.hasNext()) {
                        if (!inspect(producers.next())) return true;
                    } else {
                        if (!canImprove()) return true;
                        seeds = retained.seeds().entrySet().iterator();
                    }
                } else if (seeds.hasNext()) {
                    var seed = seeds.next();
                    var floor = mandatory.get(seed.getKey());
                    if (floor != null && seed.getValue() >= floor) covered++;
                    var quantity = BigInteger.valueOf(seed.getValue());
                    goals.put(seed.getKey(), quantity);
                    var gap = quantity.subtract(PlanningInventory.exactAmount(stock, seed.getKey()));
                    if (gap.signum() > 0 && !external.contains(seed.getKey())) {
                        // No extra seed-production graph belongs to this trial.
                        if (!seed.getKey().equals(target) && !seed.getKey().equals(purchase)) return true;
                        gaps.put(seed.getKey(), gap);
                    }
                } else {
                    if (covered != mandatory.size()) return true;
                    goals.merge(target, BigInteger.valueOf(retained.amount()), BigInteger::add);
                    gaps.put(target, demand);
                    var boundary = GraphPlan.ownedRefill(retained, new PlanStep.Sequence(List.of()), Map.of(),
                            goals, gaps, retained.result(), budget.nodes());
                    trial = MissingMaterialExpansion.sourceAlternative(compiler, boundary, stock, external, excluded,
                            force, false, budget, null, credit, Map.of()).refillInput(purchase);
                    return false;
                }
            }
            return false;
        } catch (PlanningBudget.Exhausted limit) {
            budget.failureDetail(failure);
            return true;
        }
    }

    GraphPlan<K> result() { return result; }
    @Override public void close() {
        if (trial != null) { trial.close(); trial = null; }
        budget.release(memory); memory = 0;
    }
}
