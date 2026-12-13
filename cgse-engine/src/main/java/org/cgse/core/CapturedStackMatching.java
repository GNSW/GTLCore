// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Match a fixed number of whole stacks to exact keys. Overlapping rows must
 * agree on stack size. Amounts in stock are items, amounts on edges are stacks.
 * Only the final key of an alternating path spends more stock.
 */
final class CapturedStackMatching<K> implements AutoCloseable {
    private static final class Row<K> {
        final Collection<K> choices;
        final Iterator<K> direct;
        final Map<K, BigInteger> assigned;
        final BigInteger size;
        BigInteger need;

        Row(Collection<K> choices, BigInteger size, BigInteger need, Map<K, BigInteger> assigned) {
            this.choices = choices;
            this.direct = choices.iterator();
            this.size = size;
            this.need = need;
            this.assigned = assigned;
        }
    }

    private final PlanningBudget budget;
    private final Map<K, BigInteger> left;
    private final List<Row<K>> rows = new ArrayList<>();
    private final Map<K, Set<Row<K>>> owners = new HashMap<>();
    private Map<K, BigInteger> sizes;
    private int next;
    private long allowance, memory;
    private String declined;

    CapturedStackMatching(Map<K, BigInteger> left, PlanningBudget budget) {
        this.left = left;
        this.budget = budget;
        allowance = budget.remainingWork() / 8;
    }

    boolean add(Collection<K> choices, BigInteger size, BigInteger need, Map<K, BigInteger> assigned) {
        if (need.signum() == 0) return true;
        if (choices.isEmpty() || size.signum() <= 0 || need.signum() < 0) throw new IllegalArgumentException("Invalid stack row");
        // Equal sizes need no per-edge compatibility index. Only build
        // one if different sizes might overlap in the same component.
        if (sizes == null && !rows.isEmpty() && !rows.get(0).size.equals(size)) {
            sizes = new HashMap<>();
            for (var row : rows) if (!index(row.choices, row.size)) return false;
        }
        if (sizes != null && !index(choices, size)) return false;
        rows.add(new Row<>(choices, size, need, assigned));
        return true;
    }

    private boolean index(Collection<K> choices, BigInteger size) {
        for (K key : choices) {
            budget.compilationCheck();
            var other = sizes.putIfAbsent(key, size);
            if (other != null && !size.equals(other)) {
                declined = "heterogeneous";
                return false;
            }
        }
        return true;
    }

    boolean step() {
        if (declined != null || next == rows.size()) return true;
        var start = rows.get(next);
        // Capacities only decrease. A row can exhaust its direct choices
        // with one scan, even for billions of firings split across many keys.
        while (start.direct.hasNext()) {
            if (!charge()) return true;
            K key = start.direct.next();
            var available = left.get(key);
            if (available.compareTo(start.size) < 0) continue;
            var take = start.need.min(available.divide(start.size));
            if (!assign(start, key, take)) return true;
            spend(start, key, take);
            return false;
        }
        augment(start);
        return declined != null;
    }

    private void spend(Row<K> start, K key, BigInteger take) {
        left.put(key, left.get(key).subtract(take.multiply(start.size)));
        start.need = start.need.subtract(take);
        if (start.need.signum() == 0) next++;
    }

    // Each key offers free whole stacks, then at most one discounted stack
    // using its own residue, then full-price stacks. Find the cheapest
    // reachable endpoint, including exchanges through earlier assignments.
    private void augment(Row<K> start) {
        var incoming = new HashMap<K, Row<K>>();
        var previous = new IdentityHashMap<Row<K>, K>();
        var queue = new ArrayDeque<Row<K>>();
        queue.add(start);
        K end = null;
        BigInteger best = BigInteger.valueOf(-1), exchange = BigInteger.ONE;
        search: while (!queue.isEmpty()) {
            var row = queue.removeFirst();
            for (K key : row.choices) {
                if (!charge()) return;
                if (incoming.putIfAbsent(key, row) != null) continue;
                var available = left.get(key).max(BigInteger.ZERO);
                if (row != start) exchange = exchange.max(available);
                if (available.compareTo(best) > 0) {
                    best = available;
                    end = key;
                    if (best.compareTo(start.size) >= 0) break search;
                }
                for (var owner : owners.getOrDefault(key, Set.of())) {
                    if (!charge()) return;
                    if (owner != start && previous.putIfAbsent(owner, key) == null) queue.addLast(owner);
                }
            }
        }
        if (best.signum() > 0 && best.compareTo(start.size) < 0 && incoming.get(end) == start &&
                start.need.compareTo(BigInteger.ONE) > 0) {
            takeRemainders(start, exchange);
            return;
        }
        // Push a whole interval of identical choices. Only a positive
        // residue smaller than a stack has a one-stack marginal price.
        var take = best.signum() == 0 ? start.need : start.need.min(best.divide(start.size).max(BigInteger.ONE));
        for (var row = incoming.get(end); row != start; row = incoming.get(previous.get(row))) {
            if (!charge()) return;
            take = take.min(row.assigned.get(previous.get(row)));
        }
        for (K key = end; key != null; ) {
            if (!charge()) return;
            var row = incoming.get(key);
            if (!assign(row, key, take)) return;
            key = previous.get(row);
            if (key != null) {
                var remaining = row.assigned.get(key).subtract(take);
                if (remaining.signum() > 0) row.assigned.put(key, remaining);
                else {
                    row.assigned.remove(key);
                    owners.get(key).remove(row);
                    budget.release(256);
                    memory -= 256;
                }
            }
        }
        spend(start, end, take);
    }

    // Spending a direct remainder adds only a reverse edge to the start.
    // It cannot expose new owners. Take all direct discounts at least as
    // good as the best exchange before running another alternating search.
    private void takeRemainders(Row<K> start, BigInteger threshold) {
        long bytes = 128L + 16L * start.choices.size();
        if (!budget.tryReserve(bytes)) { declined = "storage"; return; }
        try {
            var keys = new ArrayList<K>(start.choices.size());
            for (K key : start.choices) {
                if (!charge()) return;
                if (left.get(key).compareTo(threshold) >= 0) keys.add(key);
            }
            if (start.need.compareTo(BigInteger.valueOf(keys.size())) < 0) {
                long comparisons = (long) keys.size() * (32 - Integer.numberOfLeadingZeros(keys.size()));
                if (comparisons > allowance) { declined = "work"; return; }
                allowance -= comparisons;
                budget.charge(comparisons);
                keys.sort((a, b) -> left.get(b).compareTo(left.get(a)));
            }
            for (K key : keys) {
                if (!charge()) return;
                if (left.get(key).signum() <= 0) continue; // Duplicate capture of the same exact key.
                if (!assign(start, key, BigInteger.ONE)) return;
                spend(start, key, BigInteger.ONE);
                if (start.need.signum() == 0) break;
            }
        } finally {
            budget.release(bytes);
        }
    }

    private boolean assign(Row<K> row, K key, BigInteger take) {
        if (!row.assigned.containsKey(key)) {
            if (!budget.tryReserve(256)) { declined = "storage"; return false; }
            memory += 256;
            owners.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(row);
        }
        row.assigned.merge(key, take, BigInteger::add);
        return true;
    }

    private boolean charge() {
        if (--allowance < 0) { declined = "work"; return false; }
        budget.check();
        return true;
    }

    String declined() { return declined; }

    void finishMatching() {
        rows.clear();
        owners.clear();
        sizes = null;
    }

    @Override public void close() {
        finishMatching();
        budget.release(memory);
        memory = 0;
    }
}
