// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Necessary opening credit before the first strictly productive target
 * firing. Every earlier occurrence can only spend target tokens. Work
 * backwards in net units for those inputs that have a unique replenisher.
 * Repeated contributions to a single need add; requirements for co-products
 * of the same firing share a common count and therefore take a maximum.
 * Virtual read arcs are relaxed on both sides. Other inputs and outputs
 * keep their net contribution. No proposed price or truncated pass can
 * itself certify sufficiency or any particular firing order.
 */
final class SeedLaunch {
    private SeedLaunch() {}

    static <K> BigInteger floor(
            List<GraphRecipe<K>> actions, K target, Map<K, BigInteger> supply, Set<K> external, PlanningBudget budget) {
        if (external.contains(target)) return BigInteger.ZERO;
        long bytes = 1792L + 256L * actions.size();
        for (var r : actions) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (r.batchSensitiveInputs()) return BigInteger.ZERO;
            bytes += 288L * r.inputs().size() + 224L * r.outputs().size();
        }
        if (!budget.tryReserveSpare(bytes)) return BigInteger.ZERO;
        try {
            var bound = propagate(actions, target, supply, external, budget);
            var have = supply.getOrDefault(target, BigInteger.ZERO);
            if (bound.signum() > 0 && bound.compareTo(have) >= 0) return bound;
            return bound.max(price(actions, target, supply, external, budget));
        } finally {
            budget.release(bytes);
        }
    }

    private static <K> BigInteger propagate(
            List<GraphRecipe<K>> actions, K target, Map<K, BigInteger> supply, Set<K> external, PlanningBudget budget) {
        var unique = new HashMap<K, GraphRecipe<K>>();
        GraphRecipe<K> first = null;
        long fuel = 0;
        for (var r : actions) {
            budget.check();
            long before = r.inputs().getOrDefault(target, 0L);
            if (r.outputs().getOrDefault(target, 0L) > before) {
                if (first != null) return BigInteger.ZERO;
                first = r;
            } else {
                for (var credit : r.outputs().entrySet()) {
                    budget.check();
                    K key = credit.getKey();
                    if (external.contains(key) || credit.getValue() <= r.inputs().getOrDefault(key, 0L)) continue;
                    unique.put(key, unique.containsKey(key) ? null : r);
                }
            }
            fuel += 1L + r.inputs().size() + r.outputs().size();
        }
        if (first == null) return BigInteger.ZERO;
        var due = new HashMap<K, BigInteger>();
        var queue = new LinkedHashSet<K>();
        for (var item : first.inputs().entrySet()) {
            budget.check();
            K key = item.getKey();
            due.put(key, BigInteger.valueOf(item.getValue() - first.reusableInputs().getOrDefault(key, 0L)));
            if (unique.get(key) != null) queue.add(key);
        }
        var counts = new IdentityHashMap<GraphRecipe<K>, BigInteger>();
        long last = Long.MAX_VALUE;
        // Each partial propagation is valid. Stop after a linear amount of
        // incidence work even when a feedback loop keeps increasing counts.
        while (fuel > 0 && !queue.isEmpty()) {
            budget.check();
            var it = queue.iterator();
            K key = it.next();
            it.remove();
            var r = unique.get(key);
            fuel -= 1L + r.inputs().size();
            var gap = due.get(key).subtract(supply.getOrDefault(key, BigInteger.ZERO));
            if (gap.signum() <= 0) continue;
            long gain = r.outputs().get(key) - r.inputs().getOrDefault(key, 0L);
            var next = CheckedAmounts.ceilDiv(gap, BigInteger.valueOf(gain)).min(ExactAmounts.LONG_MAX);
            var old = counts.getOrDefault(r, BigInteger.ZERO);
            if (next.compareTo(old) <= 0) continue;
            counts.put(r, next);
            var increment = next.subtract(old);
            for (var debit : r.inputs().entrySet()) {
                budget.check();
                K input = debit.getKey();
                long refund = r.outputs().getOrDefault(input, 0L);
                long loss = debit.getValue() - refund;
                if (loss <= 0) continue;
                due.merge(input, increment.multiply(BigInteger.valueOf(loss)), BigInteger::add);
                if (target.equals(input))
                    last = Math.min(last, r.executionOutputs().getOrDefault(input, 0L));
                else if (unique.get(input) != null)
                    queue.add(input);
            }
        }
        // Immediately after the last of the mandatory target-debit
        // firings its returned units must exist as well. Further losses
        // cannot lower the cost of reaching that prefix.
        long before = first.inputs().getOrDefault(target, 0L) - first.reusableInputs().getOrDefault(target, 0L);
        long extra = last > before && last != Long.MAX_VALUE ? last - before : 0;
        return due.getOrDefault(target, BigInteger.ZERO).add(BigInteger.valueOf(extra));
    }

    // When a material has several routes, counting a single producer is
    // not valid. Instead price the resource before any target gain. A
    // price proposal that fails even one inequality is discarded.
    private static <K> BigInteger price(
            List<GraphRecipe<K>> actions, K target, Map<K, BigInteger> supply, Set<K> external, PlanningBudget budget) {
        var units = BigInteger.ONE.shiftLeft(Long.SIZE);
        var prices = new HashMap<K, BigInteger>();
        prices.put(target, units);
        // Extra sweeps only improve a proposal. Two passes let an
        // intermediate price flow against the insertion order as well.
        for (int pass = 0; pass < 2; pass++) {
            for (int i = actions.size() - 1; i >= 0; --i) {
                var r = actions.get(i);
                budget.check();
                K head = null;
                long rate = 0;
                for (var entry : r.outputs().entrySet()) {
                    budget.check();
                    K key = entry.getKey();
                    long gain = entry.getValue() - r.inputs().getOrDefault(key, 0L);
                    if (gain <= 0 || external.contains(key)) continue;
                    if (head != null || key.equals(target)) {
                        head = null;
                        break;
                    }
                    head = key;
                    rate = gain;
                }
                if (head == null) continue;
                var value = BigInteger.ZERO;
                for (var entry : r.inputs().entrySet()) {
                    budget.check();
                    K key = entry.getKey();
                    long cost = entry.getValue() - r.outputs().getOrDefault(key, 0L);
                    if (cost > 0 && prices.containsKey(key))
                        value = value.add(prices.get(key).multiply(BigInteger.valueOf(cost)));
                }
                if (value.signum() == 0) continue;
                var proposed = value.divide(BigInteger.valueOf(rate));
                if (proposed.bitLength() <= 2 * Long.SIZE) prices.merge(head, proposed, BigInteger::min);
            }
        }
        // Verify the separator from scratch, including all side credits.
        // Every prelude firing is non-increasing in weighted stock.
        // The first gain must pay its physical inputs simultaneously.
        BigInteger least = null;
        for (var r : actions) {
            budget.check();
            var cost = dot(r.inputs(), prices, budget);
            if (r.outputs().getOrDefault(target, 0L) > r.inputs().getOrDefault(target, 0L)) {
                cost = cost.subtract(dot(r.reusableInputs(), prices, budget));
                least = least == null ? cost : least.min(cost);
            } else if (dot(r.outputs(), prices, budget).compareTo(cost) > 0)
                return BigInteger.ZERO;
        }
        if (least == null) return BigInteger.ZERO;
        for (var p : prices.entrySet()) {
            budget.check();
            if (!target.equals(p.getKey()))
                least = least.subtract(supply.getOrDefault(p.getKey(), BigInteger.ZERO).multiply(p.getValue()));
        }
        return least.signum() > 0 ? CheckedAmounts.ceilDiv(least, units) : BigInteger.ZERO;
    }

    private static <K> BigInteger dot(Map<K, Long> ports, Map<K, BigInteger> prices, PlanningBudget budget) {
        var value = BigInteger.ZERO;
        for (var p : ports.entrySet()) {
            budget.check();
            var rate = prices.get(p.getKey());
            if (rate != null) value = value.add(rate.multiply(BigInteger.valueOf(p.getValue())));
        }
        return value;
    }
}
