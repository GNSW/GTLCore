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
    private boolean stockUnresolved, mixedComponents;
    record Offer(BigInteger price, BigInteger units, BigInteger width) {
        boolean cheaperThan(Offer other) {
            return other == null || price.multiply(other.units).compareTo(other.price.multiply(units)) < 0;
        }
    }

    java.util.function.BiFunction<K, BigInteger, Offer> prices;
    private int next;
    private long memory, indexBytes;
    private String declined;
    private java.util.function.IntUnaryOperator stockSlot;
    private List<Integer> deficit;

    CapturedStackMatching(Map<K, BigInteger> left, PlanningBudget budget) {
        this.left = left;
        this.budget = budget;
    }

    boolean add(Collection<K> choices, BigInteger size, BigInteger need, Map<K, BigInteger> assigned) {
        return add(choices, size, need, assigned, null);
    }

    boolean add(Collection<K> choices, BigInteger size, BigInteger need, Map<K, BigInteger> assigned,
                Map<K, BigInteger> quantities) {
        if (need.signum() == 0) return true;
        if (choices.isEmpty() || size.signum() <= 0 || need.signum() < 0) throw new IllegalArgumentException("Invalid stack row");
        if (byKey == null && (quantities != null || !rows.isEmpty() && !rows.get(0).size.equals(size))) {
            byKey = new HashMap<>();
            for (var row : rows) if (!index(row)) return false;
        }
        var row = new Row<>(quantities == null ? choices : quantities.keySet(), size, need, assigned, quantities);
        rows.add(row);
        return byKey == null || index(row);
    }

    private boolean index(Row<K> row) {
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
        mixedComponents |= !groups.isEmpty();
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

    boolean step() {
        if (declined != null || deficit != null) return true;
        if (byKey != null) partition();
        if (counts == null && !components.isEmpty()) {
            counts = new CapturedEdgeCounts<>(components.removeFirst(), left, budget);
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
            budget.check();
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
                budget.check();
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
                    budget.check();
                    if (owner != start && previous.putIfAbsent(owner, key) == null) queue.addLast(owner);
                }
            }
        }
        if (stockSlot != null && best.signum() <= 0) {
            // A later augmenting path can reroute earlier assignments, but
            // cannot increase stock available to a previously exhausted set.
            // Never insert a purchase into the residual graph.
            // No augmenting path. Every reached key is exhausted, and
            // all its assigned copies belong to reached rows. Report the
            // original slot labels only after finishing the entire scan.
            var cut = new ArrayList<Integer>();
            for (int i = 0; i < rows.size(); i++) {
                budget.check();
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
            budget.check();
            take = take.min(row.assigned.get(previous.get(row)));
        }
        for (K key = end; key != null; ) {
            budget.check();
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
                budget.check();
                if (left.get(key).compareTo(threshold) >= 0) keys.add(key);
            }
            if (start.need.compareTo(BigInteger.valueOf(keys.size())) < 0) {
                long comparisons = (long) keys.size() * (32 - Integer.numberOfLeadingZeros(keys.size()));
                budget.charge(comparisons);
                keys.sort((a, b) -> left.get(b).compareTo(left.get(a)));
            }
            for (K key : keys) {
                budget.check();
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

    String declined() { return declined; }

    boolean stockUnresolved() { return stockUnresolved; }

    /**
     * The multiset of paid stacks is a feasible flow. For any alternative
     * terminal source, reverse residual paths from that source to a debt
     * shift the payment and preserve every intervening key. Repeated integral
     * pushes collect an endpoint even when no single row holds enough of it.
     * Different-sized stacks on the same key require the general integer
     * solver. This cursor proposes witnesses only, never a negative result.
     */
    final class Exchanges {
        private final K origin;
        private final Map<K, BigInteger> bill;
        private BigInteger remaining;
        private Iterator<Row<K>> incident;
        private Iterator<K> edges;
        private Row<K> row;
        private K current;
        private final Map<K, List<Row<K>>> inputs = new LinkedHashMap<>();
        private final Map<Map<K, BigInteger>, Map<K, BigInteger>> saved = new IdentityHashMap<>();
        private final ArrayDeque<K> queue = new ArrayDeque<>();
        private final Map<K, Row<K>> via = new HashMap<>();
        private final Map<Row<K>, K> nextKey = new IdentityHashMap<>();
        private Iterator<K> goals;
        private K goal, endpoint;
        private long splitBytes;
        private Iterator<Map.Entry<Map<K, BigInteger>, Map<K, BigInteger>>> undo;

        Exchanges(K origin, Map<K, BigInteger> missing) {
            bill = missing;
            this.origin = origin;
            reserve(1024L + memory + 192L * missing.size());
            inputs.put(origin, new ArrayList<>());
            queue.addLast(origin);
        }

        private void reserve(long bytes) {
            budget.reserve(bytes);
            memory += bytes;
        }

        /** Pay up to a whole stack at the destination. The verifier
         * reprices the exact physical deficit against the original stock. */
        Map<K, BigInteger> bill() {
            budget.compilationCharge(bill.size());
            var paid = new LinkedHashMap<>(bill);
            if (remaining.signum() <= 0) paid.remove(origin);
            else paid.put(origin, remaining);
            paid.merge(endpoint, bill.get(origin).subtract(remaining), BigInteger::add);
            return paid;
        }
        boolean changed(Map<K, BigInteger> row) { return saved.containsKey(row); }
        boolean done() { return goals != null && goal == null && !goals.hasNext(); }

        /** First follow the paid assignments outwards to index reachable
         * offers. Then trace a reverse path for each destination. The row
         * and option cursors survive a scheduler yield at either fanout. */
        private void visit(boolean reverse) {
            do {
                if (edges != null && edges.hasNext()) {
                    budget.check();
                    var key = edges.next();
                    if (!reverse) {
                        var list = inputs.get(key);
                        if (list == null) {
                            reserve(512);
                            inputs.put(key, list = new ArrayList<>());
                            queue.addLast(key);
                        }
                        list.add(row);
                    } else if (!key.equals(goal) && via.putIfAbsent(key, row) == null) {
                        if (key.equals(origin)) {
                            shift(key, row.size);
                            queue.clear();
                            incident = null;
                            edges = null;
                            if (remaining.signum() > 0) queue.addLast(goal);
                            via.clear();
                            nextKey.clear();
                            return;
                        }
                        queue.addLast(key);
                    }
                } else if (incident.hasNext()) {
                    budget.check();
                    row = incident.next();
                    if (nextKey.putIfAbsent(row, current) == null) {
                        if (!reverse) reserve(224L + 24L * row.choices.size());
                        edges = (reverse ? row.assigned.keySet() : row.choices).iterator();
                    }
                } else {
                    incident = null;
                    edges = null;
                    return;
                }
            } while (!budget.yieldRequested());
        }

        private void shift(K key, BigInteger size) {
            var stacks = CheckedAmounts.ceilDiv(remaining, size);
            var at = key;
            while (!at.equals(goal)) {
                budget.check();
                var row = via.get(at);
                stacks = stacks.min(row.assigned.get(at));
                at = nextKey.get(row);
            }
            remaining = remaining.subtract(stacks.multiply(size));
            while (!key.equals(goal)) {
                budget.check();
                var row = via.get(key);
                var map = row.assigned;
                if (!saved.containsKey(map)) {
                    budget.charge(map.size());
                    saved.put(map, new LinkedHashMap<>(map));
                }
                var left = map.get(key).subtract(stacks);
                if (left.signum() == 0) map.remove(key);
                else map.put(key, left);
                key = nextKey.get(row);
                if (left.signum() > 0 && !map.containsKey(key)) {
                    reserve(192);
                    splitBytes += 192;
                }
                map.merge(key, stacks, BigInteger::add);
            }
        }

        /** Stop with an assignment exposed until the caller resumes. */
        boolean step() {
            if (incident == null && !queue.isEmpty()) {
                current = queue.removeFirst();
                incident = goals == null ? owners.getOrDefault(current, Set.of()).iterator() : inputs.get(current).iterator();
            }
            if (incident != null) {
                visit(goals != null);
            } else if (goals == null) {
                goals = inputs.keySet().iterator();
                goals.next(); // Skip the original debt itself.
                owners.clear();
                nextKey.clear();
            } else if (goal == null) {
                if (undo == null) undo = saved.entrySet().iterator();
                while (undo.hasNext()) {
                    var entry = undo.next();
                    budget.charge(1L + entry.getValue().size());
                    entry.getKey().clear();
                    entry.getKey().putAll(entry.getValue());
                    if (budget.yieldRequested()) return false;
                }
                undo = null;
                saved.clear();
                budget.release(splitBytes);
                memory -= splitBytes;
                splitBytes = 0;
                remaining = bill.get(origin);
                goal = goals.next();
                queue.addLast(goal);
            } else {
                via.clear();
                nextKey.clear();
                endpoint = goal;
                goal = null;
                return !saved.isEmpty();
            }
            return false;
        }
    }

    boolean exchangeable() { return !mixedComponents && !rows.isEmpty(); }

    /** One variable payment can be transferred directly. Joint invoices
     * need the general allocation search, including independent choices. */
    Exchanges exchanges(Map<K, BigInteger> missing) {
        K debt = null;
        for (K key : missing.keySet()) {
            budget.compilationCheck();
            if (owners.containsKey(key)) {
                if (debt != null) return null;
                debt = key;
            }
        }
        return debt == null ? null : new Exchanges(debt, missing);
    }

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
