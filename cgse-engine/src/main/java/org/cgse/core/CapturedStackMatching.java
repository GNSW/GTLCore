// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Match a fixed number of whole stacks to exact keys. Amounts in stock
 * are items, amounts on edges are stacks. Components with a common size
 * admit alternating paths. All other components use integer edge counts.
 */
final class CapturedStackMatching<K> implements AutoCloseable {
    static final class Row<K> {
        final Collection<K> choices;
        final Iterator<K> direct;
        final Map<K, BigInteger> assigned;
        final BigInteger size;
        final Map<K, BigInteger> quantities;
        BigInteger need;
        private Row<K> parent = this;
        private int rank;
        private boolean mixedSizes;

        Row(Collection<K> choices, BigInteger size, BigInteger need, Map<K, BigInteger> assigned,
            Map<K, BigInteger> quantities) {
            this.quantities = quantities;
            mixedSizes = quantities != null;
            this.choices = choices;
            this.direct = choices.iterator();
            this.size = size;
            this.need = need;
            this.assigned = assigned;
        }

        private Row<K> root() {
            if (parent != this) parent = parent.root();
            return parent;
        }

        private void join(Row<K> other) {
            var a = root();
            var b = other.root();
            if (a == b) return;
            if (a.rank < b.rank) { var tmp = a; a = b; b = tmp; }
            b.parent = a;
            if (a.rank == b.rank) a.rank++;
            a.mixedSizes |= b.mixedSizes || !a.size.equals(b.size);
        }
    }

    private final PlanningBudget budget;
    private final Map<K, BigInteger> left;
    private final List<Row<K>> rows = new ArrayList<>();
    private final Map<K, Set<Row<K>>> owners = new HashMap<>();
    private Map<K, Row<K>> byKey;
    private final ArrayDeque<List<Row<K>>> components = new ArrayDeque<>();
    private CapturedEdgeCounts<K> counts, previous;
    private boolean stockUnresolved;
    private final long work;
    private final PlanningBudget.Meter parent;
    private PlanningBudget.Meter mixed;
    record Offer(BigInteger price, BigInteger units, BigInteger width) {
        boolean cheaperThan(Offer other) {
            return other == null || price.multiply(other.units).compareTo(other.price.multiply(units)) < 0;
        }
    }

    java.util.function.BiFunction<K, BigInteger, Offer> prices;
    private int next;
    private long allowance, memory, indexBytes;
    private long componentLimit = -1;
    private String declined;
    private java.util.function.IntUnaryOperator stockSlot;
    private List<Integer> deficit;

    CapturedStackMatching(Map<K, BigInteger> left, PlanningBudget budget) {
        this(left, budget, null, budget.remainingWork() / 8);
    }

    CapturedStackMatching(Map<K, BigInteger> left, PlanningBudget budget, long started, long work) {
        // Debit any setup already billed by the caller once. A suspended
        // component must never retain a global start as its service clock.
        this(left, budget, null, work - (budget.nodes() - started));
        allowance = work;
    }

    CapturedStackMatching(Map<K, BigInteger> left, PlanningBudget budget, PlanningBudget.Meter parent, long work) {
        this.left = left;
        this.budget = budget;
        this.parent = parent;
        this.work = allowance = work;
    }

    boolean add(Collection<K> choices, BigInteger size, BigInteger need, Map<K, BigInteger> assigned) {
        return add(choices, size, need, assigned, null);
    }

    boolean add(Collection<K> choices, BigInteger size, BigInteger need, Map<K, BigInteger> assigned,
                Map<K, BigInteger> quantities) {
        if (need.signum() == 0) return true;
        if (choices.isEmpty() || size.signum() <= 0 || need.signum() < 0) throw new IllegalArgumentException("Invalid stack row");
        if (byKey == null && (quantities != null || !rows.isEmpty() && !rows.get(0).size.equals(size))) {
            if (parent == null) mixed = new PlanningBudget.Meter();
            byKey = new HashMap<>();
            for (var row : rows) if (!index(row)) return false;
        }
        var row = new Row<>(quantities == null ? choices : quantities.keySet(), size, need, assigned, quantities);
        rows.add(row);
        return byKey == null || index(row);
    }

    private boolean index(Row<K> row) {
        try (var turn = mixed == null ? null : mixed.enter(budget)) { return link(row); }
    }

    private boolean link(Row<K> row) {
        for (K key : row.choices) {
            budget.compilationCheck();
            var other = byKey.get(key);
            if (other != null) row.join(other);
            else {
                if (!budget.tryReserve(80)) { declined = "storage"; return false; }
                indexBytes += 80;
                byKey.put(key, row);
            }
        }
        return true;
    }

    private void partition() {
        var groups = new LinkedHashMap<Row<K>, List<Row<K>>>();
        rows.removeIf(row -> {
            budget.compilationCheck();
            if (!row.root().mixedSizes) return false;
            groups.computeIfAbsent(row.root(), k -> new ArrayList<>()).add(row);
            return true;
        });
        components.addAll(groups.values());
        clearIndex();
    }

    private void clearIndex() {
        byKey = null;
        budget.release(indexBytes);
        indexBytes = 0;
    }

    // Only a fixed number of interchangeable, normalized whole copies.
    // A depleted key has no priced continuation in this mode.
    void requireStock(java.util.function.IntUnaryOperator slot) {
        if (next != 0 || prices != null || byKey != null || rows.isEmpty() ||
                !BigInteger.ONE.equals(rows.get(0).size)) throw new IllegalStateException();
        stockSlot = Objects.requireNonNull(slot);
    }

    List<Integer> deficit() { return deficit; }

    private BigInteger balance(K key) {
        return stockSlot == null ? left.get(key) : left.getOrDefault(key, BigInteger.ZERO);
    }

    boolean step(long remaining) {
        allowance = Math.min(allowance, remaining);
        return step();
    }

    long remainingWork() { return allowance; }

    boolean step() {
        try (var turn = mixed == null ? null : mixed.enter(budget)) { return advance(); }
    }

    private boolean advance() {
        if (declined != null || deficit != null) return true;
        if (byKey != null) partition();
        if (counts == null && !components.isEmpty()) {
            // The terminal owner includes its own source scan and all previous
            // components. Standalone mixed stacks meter indexing and steps here.
            long remaining = work - (parent == null ? mixed : parent).work();
            var group = components.removeFirst();
            if (componentLimit < 0) componentLimit = remaining / 2;
            // Do not geometrically shrink the slice for later components.
            long slice = Math.min(componentLimit, remaining);
            counts = new CapturedEdgeCounts<>(group, left, budget, slice);
            // No other consumer can spend the terminal owner's unused share.
            // Nested matching still uses its caller's local allowance.
            if (parent != null && components.isEmpty() && next == rows.size())
                counts.allowStockWork(remaining - slice);
        }
        if (counts != null) {
            boolean done = counts.step(previous);
            previous = null;
            if (!done) return false;
            declined = counts.declined();
            stockUnresolved |= counts.stockUnresolved();
            memory += counts.transferAssignments();
            if (declined == null && !components.isEmpty() && counts.settled()) {
                previous = counts;
            } else counts.close();
            counts = null;
            return declined != null || components.isEmpty() && next == rows.size();
        }
        if (next == rows.size()) return true;
        var start = rows.get(next);
        // Capacities only decrease. A row can exhaust its direct choices
        // with one scan, even for billions of firings split across many keys.
        while (start.direct.hasNext()) {
            if (!charge()) return true;
            K key = start.direct.next();
            var available = balance(key);
            if (available.compareTo(start.size) < 0) continue;
            var take = start.need.min(available.divide(start.size));
            if (!assign(start, key, take)) return true;
            spend(start, key, take);
            return false;
        }
        augment(start);
        return declined != null || deficit != null;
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
        Offer cheapest = null;
        BigInteger best = BigInteger.valueOf(-1), exchange = BigInteger.ONE;
        search: while (!queue.isEmpty()) {
            var row = queue.removeFirst();
            for (K key : row.choices) {
                if (!charge()) return;
                if (incoming.putIfAbsent(key, row) != null) continue;
                var balance = balance(key);
                var available = balance.max(BigInteger.ZERO);
                if (prices != null && balance.signum() <= 0) {
                    var offer = prices.apply(key, balance.negate());
                    if (offer.cheaperThan(cheapest)) {
                        cheapest = offer;
                        end = key;
                        best = BigInteger.ZERO;
                    }
                }
                if (row != start) exchange = exchange.max(available);
                if (available.compareTo(best) > 0) {
                    best = available;
                    end = key;
                    if (best.compareTo(start.size) >= 0) { cheapest = null; break search; }
                }
                for (var owner : owners.getOrDefault(key, Set.of())) {
                    if (!charge()) return;
                    if (owner != start && previous.putIfAbsent(owner, key) == null) queue.addLast(owner);
                }
            }
        }
        if (stockSlot != null && best.signum() <= 0) {
            // No augmenting path. Every reached key is exhausted, and
            // all its assigned copies belong to reached rows. Report the
            // original slot labels only after finishing the entire scan.
            var cut = new ArrayList<Integer>();
            for (int i = 0; i < rows.size(); i++) {
                if (!charge()) return;
                var row = rows.get(i);
                if (row == start || previous.containsKey(row)) cut.add(stockSlot.applyAsInt(i));
            }
            deficit = cut;
            return;
        }
        if (best.signum() > 0 && best.compareTo(start.size) < 0 && incoming.get(end) == start &&
                start.need.compareTo(BigInteger.ONE) > 0) {
            takeRemainders(start, exchange);
            return;
        }
        // Push a whole interval of identical choices. Only a positive
        // residue smaller than a stack has a one-stack marginal price.
        var take = best.signum() == 0 ? start.need : start.need.min(best.divide(start.size).max(BigInteger.ONE));
        if (cheapest != null && cheapest.width() != null) take = take.min(cheapest.width());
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

    boolean stockUnresolved() { return stockUnresolved; }

    void finishMatching() {
        rows.clear();
        owners.clear();
        clearIndex();
        components.clear();
        if (previous != null) { previous.close(); previous = null; }
        if (counts != null) { counts.close(); counts = null; }
    }

    @Override public void close() {
        finishMatching();
        budget.release(memory);
        memory = 0;
    }
}
