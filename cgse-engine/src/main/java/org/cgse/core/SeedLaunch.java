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
    private final PlanningBudget budget;
    private long wider;

    private SeedLaunch(PlanningBudget budget) {
        this.budget = budget;
    }

    // The ordinary incidence allocation includes two-word values.
    // Charge the extra limbs for a larger debit and its implied count.
    private boolean arithmetic(BigInteger sum, BigInteger units, long rate) {
        long bits = 1L + Math.max(sum.bitLength(), (long) units.bitLength() + Long.SIZE - Long.numberOfLeadingZeros(rate));
        if (bits <= 2 * Long.SIZE) return true;
        if (bits >= Integer.MAX_VALUE) return false;
        budget.operations(PlanningBudget.Operation.INTEGER, (int) bits, 2);
        long bytes = 8L * ((bits + 31) >>> 5);
        if (!budget.tryReserveSpare(bytes)) return false;
        wider += bytes;
        return true;
    }

    // Traverse the reachable dependencies once, backwards for forced
    // quantities and forwards for price proposals. At a cycle use the
    // debit or price already known. A missed increase can only weaken
    // a quantity bound. Every price is separately checked below.
    private final class Order<T> {
        final Map<T, Long> pending;
        final List<T> reached = new ArrayList<>();
        final Deque<T> ready = new ArrayDeque<>();
        int cursor;

        Order(T first, Map<T, Long> pending) {
            this.pending = pending;
            pending.put(first, 0L);
            reached.add(first);
            ready.add(first);
        }

        void await(T next) {
            if (pending.putIfAbsent(next, 0L) == null) reached.add(next);
            pending.merge(next, 1L, Long::sum);
        }

        void advance(T next) {
            if (pending.containsKey(next) && pending.merge(next, -1L, Long::sum) == 0) ready.addLast(next);
        }

        T next() {
            budget.check();
            while (ready.isEmpty()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                var node = reached.get(cursor++);
                if (pending.containsKey(node)) ready.add(node);
            }
            T node = ready.removeFirst();
            pending.remove(node);
            return node;
        }
    }

    static <K> BigInteger floor(
            List<GraphRecipe<K>> actions, K target, Map<K, BigInteger> supply, Set<K> external, PlanningBudget budget) {
        if (external.contains(target)) return BigInteger.ZERO;
        long bytes = 1792L + 448L * actions.size();
        for (var r : actions) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (r.batchSensitiveInputs()) return BigInteger.ZERO;
            bytes += 288L * r.inputs().size() + 224L * r.outputs().size();
        }
        var launch = new SeedLaunch(budget);
        if (!budget.tryReserveSpare(bytes)) return BigInteger.ZERO;
        try {
            var bound = launch.propagate(actions, target, supply, external);
            var have = supply.getOrDefault(target, BigInteger.ZERO);
            if (bound.signum() > 0 && bound.compareTo(have) >= 0) return bound;
            return bound.max(launch.price(actions, target, supply, external));
        } finally {
            budget.release(bytes + launch.wider);
        }
    }

    private <K> BigInteger propagate(
            List<GraphRecipe<K>> actions, K target, Map<K, BigInteger> supply, Set<K> external) {
        var unique = new HashMap<K, GraphRecipe<K>>();
        GraphRecipe<K> first = null;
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
        }
        if (first == null) return BigInteger.ZERO;
        // Count the consumers of each forced prelude firing. Once all
        // their debits are known, one maximum over its co-products is
        // enough. Replaying a shared chain per slot can miss late debits
        // in a bounded sweep and can fail to terminate around a cycle.
        var order = new Order<>(first, new IdentityHashMap<>());
        for (int i = 0; i < order.reached.size(); i++) {
            var r = order.reached.get(i);
            var refund = r == first ? r.reusableInputs() : r.outputs();
            for (var entry : r.inputs().entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                K key = entry.getKey();
                var producer = unique.get(key);
                if (producer == null || entry.getValue() <= refund.getOrDefault(key, 0L)) continue;
                order.await(producer);
            }
        }
        var due = new HashMap<K, BigInteger>();
        var counts = new IdentityHashMap<GraphRecipe<K>, BigInteger>();
        counts.put(first, BigInteger.ONE);
        long last = Long.MAX_VALUE;
        while (!order.pending.isEmpty()) {
            var r = order.next();
            var times = counts.getOrDefault(r, BigInteger.ZERO);
            var refund = r == first ? r.reusableInputs() : r.outputs();
            for (var debit : r.inputs().entrySet()) {
                budget.check();
                K input = debit.getKey();
                long loss = debit.getValue() - refund.getOrDefault(input, 0L);
                if (loss <= 0) continue;
                var paid = due.getOrDefault(input, BigInteger.ZERO);
                if (!arithmetic(paid, times, loss)) return BigInteger.ZERO;
                var need = paid.add(times.multiply(BigInteger.valueOf(loss)));
                due.put(input, need);
                if (input.equals(target) && r != first && times.signum() > 0)
                    last = Math.min(last, r.executionOutputs().getOrDefault(input, 0L));
                var source = unique.get(input);
                if (source == null || !order.pending.containsKey(source)) continue;
                var gap = need.subtract(supply.getOrDefault(input, BigInteger.ZERO));
                if (gap.signum() > 0) {
                    long gain = source.outputs().get(input) - source.inputs().getOrDefault(input, 0L);
                    var runs = CheckedAmounts.ceilDiv(gap, BigInteger.valueOf(gain));
                    counts.merge(source, runs, BigInteger::max);
                }
                order.advance(source);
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
    private <K> BigInteger price(
            List<GraphRecipe<K>> actions, K target, Map<K, BigInteger> supply, Set<K> external) {
        var units = BigInteger.ONE.shiftLeft(Long.SIZE);
        var prices = new HashMap<K, BigInteger>();
        prices.put(target, units);
        var consumers = new HashMap<K, List<K>>();
        var routes = new HashMap<K, List<GraphRecipe<K>>>();
        for (var r : actions) {
            budget.check();
            K head = null;
            for (var entry : r.outputs().entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                K key = entry.getKey();
                if (entry.getValue() <= r.inputs().getOrDefault(key, 0L) || external.contains(key)) continue;
                if (head != null || key.equals(target)) {
                    head = null;
                    break;
                }
                head = key;
            }
            if (head == null) continue;
            routes.computeIfAbsent(head, k -> new ArrayList<>()).add(r);
            for (var entry : r.inputs().entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (entry.getValue() > r.outputs().getOrDefault(entry.getKey(), 0L))
                    consumers.computeIfAbsent(entry.getKey(), k -> new ArrayList<>()).add(head);
            }
        }
        var order = new Order<>(target, new HashMap<>());
        for (int i = 0; i < order.reached.size(); i++) {
            for (K next : consumers.getOrDefault(order.reached.get(i), List.of())) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                order.await(next);
            }
        }
        while (!order.pending.isEmpty()) {
            K head = order.next();
            for (var r : routes.getOrDefault(head, List.of())) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                var value = BigInteger.ZERO;
                for (var entry : r.inputs().entrySet()) {
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    K key = entry.getKey();
                    long cost = entry.getValue() - r.outputs().getOrDefault(key, 0L);
                    var unitsPaid = prices.get(key);
                    if (cost <= 0 || unitsPaid == null) continue;
                    if (!arithmetic(value, unitsPaid, cost)) return BigInteger.ZERO;
                    value = value.add(unitsPaid.multiply(BigInteger.valueOf(cost)));
                }
                if (value.signum() == 0) continue;
                long gain = r.outputs().get(head) - r.inputs().getOrDefault(head, 0L);
                prices.merge(head, value.divide(BigInteger.valueOf(gain)), BigInteger::min);
            }
            for (K next : consumers.getOrDefault(head, List.of())) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                order.advance(next);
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
