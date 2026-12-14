// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Function;

import static java.math.BigInteger.ZERO;

/**
 * Sparse capacitated matching for one firing. A mixed slot requests copies,
 * an indivisible slot requests one whole stack. Each edge is bounded by the
 * corresponding marginal in the count solution. Increasing stock preserves
 * the partial flow. Each augment moves a whole bottleneck quantity.
 */
final class CapturedFiringMatch<K> {
    record Cut<K>(BigInteger demand, BigInteger shortfall, Map<K, BigInteger> units, List<Integer> outside) {}

    private final class Slot {
        final BigInteger demand;
        final List<Edge> edges = new ArrayList<>();
        BigInteger unpaid;
        Edge via;
        long seen;
        Slot(BigInteger demand) {
            this.demand = unpaid = demand;
        }
    }

    private final class Stock {
        final List<Edge> edges = new ArrayList<>();
        BigInteger unit, room, paid = ZERO;
        Edge via;
        long seen;
    }

    private final class Edge {
        final Slot slot;
        final Stock stock;
        final int column;
        final BigInteger price;
        BigInteger limit;
        BigInteger used = ZERO;
        Edge(Slot slot, Stock stock, int column, BigInteger price, BigInteger limit) {
            this.slot = slot;
            this.stock = stock;
            this.column = column;
            this.price = price;
            this.limit = limit;
        }
    }

    private final PlanningBudget budget;
    private final List<Slot> slots = new ArrayList<>();
    private final Map<K, Stock> stocks = new LinkedHashMap<>();
    private final List<Slot> queue = new ArrayList<>();
    private boolean complete;
    private long visit;
    private boolean uniform = true;

    CapturedFiringMatch(PlanningBudget budget) { this.budget = budget; }

    /**
     * One physical firing with no prescribed marginals. A null balance
     * covers all candidate debits for that key. Keep candidate indices
     * local to their slot, including equal keys with different returns.
     * No cut from this probe is exported to the integer model.
     */
    List<Map<Integer, Long>> binding(CapturedRecipe<K> recipe, Map<CapturedRecipe.Input<K>, List<Integer>> groups,
                                    Map<K, BigInteger> balances) {
        var capacity = new LinkedHashMap<K, BigInteger>();
        for (var group : groups.entrySet()) {
            budget.check();
            var input = group.getKey();
            boolean mixed = recipe.mixed(input);
            var copies = BigInteger.valueOf(input.multiplier());
            var demand = BigInteger.valueOf(group.getValue().size());
            if (mixed) demand = demand.multiply(copies);
            slot(demand);
            for (int i = 0; i < input.candidates().size(); i++) {
                budget.check();
                var stack = input.candidates().get(i).stack();
                K key = stack.what();
                var balance = balances.get(key);
                var unit = BigInteger.valueOf(stack.amount());
                if (!mixed) unit = unit.multiply(copies);
                if (unit.bitLength() > 63) continue;
                if (balance == null) {
                    capacity.merge(key, demand, BigInteger::add);
                    edge(key, BigInteger.ONE, i, demand);
                } else {
                    if (balance.compareTo(unit) < 0) continue;
                    capacity.put(key, balance);
                    edge(key, unit, i, demand.min(balance.divide(unit)));
                }
            }
            if (slots.get(slots.size() - 1).edges.isEmpty()) return null;
        }
        if (match(capacity::get) != null) return null;
        // The flow is exact for equal prices on each key. Otherwise it
        // may spend the price of a single item on an indivisible stack.
        if (!uniform && !paid(capacity)) return null;
        // Split the integral flow back into physical slots. Consume whole
        // intervals, including groups whose total copies exceed long.
        var allocation = new ArrayList<Map<Integer, Long>>(Collections.nCopies(recipe.inputs().size(), null));
        int index = 0;
        for (var group : groups.entrySet()) {
            var input = group.getKey();
            boolean mixed = recipe.mixed(input);
            var edges = slots.get(index++).edges;
            int next = 0;
            for (int position : group.getValue()) {
                budget.check();
                var picks = new LinkedHashMap<Integer, Long>();
                var need = mixed ? BigInteger.valueOf(input.multiplier()) : BigInteger.ONE;
                while (need.signum() > 0) {
                    budget.check();
                    var edge = edges.get(next);
                    if (edge.used.signum() == 0) { next++; continue; }
                    var take = need.min(edge.used);
                    picks.put(edge.column, mixed ? take.longValueExact() : input.multiplier());
                    edge.used = edge.used.subtract(take);
                    need = need.subtract(take);
                }
                allocation.set(position, picks);
            }
        }
        return allocation;
    }

    private boolean paid(Map<K, BigInteger> capacity) {
        for (var entry : stocks.entrySet()) {
            var left = capacity.get(entry.getKey());
            for (var edge : entry.getValue().edges) {
                budget.check();
                left = left.subtract(edge.price.multiply(edge.used));
                if (left.signum() < 0) return false;
            }
        }
        return true;
    }

    // On a null binding, distinguish an overdrawn but full relaxed match
    // from a failed flow. An incomplete flow cannot improve at real prices.
    boolean needsPrices() { return complete && !uniform; }

    void slot(BigInteger demand) {
        slots.add(new Slot(demand));
    }

    void edge(K key, BigInteger price, int column, BigInteger limit) {
        var slot = slots.get(slots.size() - 1);
        var stock = stocks.computeIfAbsent(key, ignored -> new Stock());
        // With different stack sizes, the cheapest price gives an upper
        // bound on copies. Only use this relaxation for negative separation.
        if (stock.unit != null && !stock.unit.equals(price)) uniform = false;
        stock.unit = stock.unit == null ? price : stock.unit.min(price);
        var edge = new Edge(slot, stock, column, price, limit);
        slot.edges.add(edge);
        stock.edges.add(edge);
    }

    Cut<K> match(Function<K, BigInteger> available) {
        for (var entry : stocks.entrySet()) {
            budget.check();
            var stock = entry.getValue();
            stock.room = available.apply(entry.getKey()).max(ZERO).divide(stock.unit).subtract(stock.paid);
        }
        // Fill cheap direct edges first. A failed residual search must
        // start from *all* unpaid slots: stopping at the first one can
        // learn only a tiny prefix of the actual supply requirement.
        complete = true;
        for (var slot : slots) {
            budget.check();
            if (slot.unpaid.signum() == 0) continue;
            for (var edge : slot.edges) {
                budget.check();
                var delta = slot.unpaid.min(edge.stock.room).min(edge.limit.subtract(edge.used));
                if (delta.signum() == 0) continue;
                slot.unpaid = slot.unpaid.subtract(delta);
                edge.used = edge.used.add(delta);
                edge.stock.room = edge.stock.room.subtract(delta);
                edge.stock.paid = edge.stock.paid.add(delta);
                if (slot.unpaid.signum() == 0) break;
            }
            if (slot.unpaid.signum() > 0) complete = false;
        }
        while (!complete) {
            var end = path();
            if (end == null) {
                if (!queue.isEmpty()) return cut();
                complete = true;
            } else augment(end);
        }
        return null;
    }

    private Stock path() {
        visit++;
        queue.clear();
        for (var slot : slots) {
            budget.check();
            if (slot.unpaid.signum() == 0) continue;
            queue.add(slot);
            slot.seen = visit;
            slot.via = null;
        }
        for (int i = 0; i < queue.size(); i++) {
            for (var edge : queue.get(i).edges) {
                budget.check();
                var stock = edge.stock;
                if (stock.seen == visit || edge.used.equals(edge.limit)) continue;
                stock.seen = visit;
                stock.via = edge;
                if (stock.room.signum() > 0) return stock;
                for (var reverse : stock.edges) {
                    budget.check();
                    var slot = reverse.slot;
                    if (slot.seen == visit || reverse.used.signum() == 0) continue;
                    slot.seen = visit;
                    slot.via = reverse;
                    queue.add(slot);
                }
            }
        }
        return null;
    }

    private void augment(Stock end) {
        var delta = end.room;
        for (var edge = end.via; ; ) {
            budget.check();
            delta = delta.min(edge.limit.subtract(edge.used));
            var reverse = edge.slot.via;
            if (reverse == null) {
                delta = delta.min(edge.slot.unpaid);
                edge.slot.unpaid = edge.slot.unpaid.subtract(delta);
                break;
            }
            delta = delta.min(reverse.used);
            edge = reverse.stock.via;
        }
        end.room = end.room.subtract(delta);
        end.paid = end.paid.add(delta);
        for (var edge = end.via; ; ) {
            budget.check();
            edge.used = edge.used.add(delta);
            var reverse = edge.slot.via;
            if (reverse == null) break;
            reverse.used = reverse.used.subtract(delta);
            edge = reverse.stock.via;
        }
    }

    // Residual reachability gives a Hall inequality. The reached slots
    // must draw from the reached stock, saturated outgoing marginals, or
    // a currently unused alternative. Keep all three escape routes.
    private Cut<K> cut() {
        var units = new LinkedHashMap<K, BigInteger>();
        var outside = new ArrayList<Integer>();
        var demand = ZERO;
        var shortfall = ZERO;
        // Tied cuts: prefer a saturated material over its equally tight
        // incoming marginals. This bound survives reallocation across slots.
        for (var stock : stocks.values()) {
            budget.check();
            if (stock.seen == visit || stock.room.signum() != 0 || stock.paid.signum() == 0) continue;
            boolean inside = true;
            for (var edge : stock.edges) {
                budget.check();
                if (edge.used.signum() > 0 && edge.slot.seen != visit) { inside = false; break; }
            }
            if (inside) stock.seen = visit;
        }
        for (var slot : queue) {
            budget.check();
            demand = demand.add(slot.demand);
            shortfall = shortfall.add(slot.unpaid);
            for (var edge : slot.edges) {
                budget.check();
                if (edge.stock.seen != visit) outside.add(edge.column);
            }
        }
        for (var entry : stocks.entrySet()) {
            budget.check();
            if (entry.getValue().seen == visit) units.put(entry.getKey(), entry.getValue().unit);
        }
        return new Cut<>(demand, shortfall, units, outside);
    }

    // Forget the proposed mix while retaining the funded flow. Inactive
    // external choices stay on the boundary: their stock is not measurable.
    Cut<K> relax(Set<K> external, Function<K, BigInteger> available) {
        for (var entry : stocks.entrySet()) {
            budget.check();
            if (external.contains(entry.getKey())) continue;
            for (var edge : entry.getValue().edges) {
                budget.check();
                edge.limit = edge.slot.demand;
            }
        }
        return match(available);
    }

    // Shift only the displaced copies within each slot.
    boolean reassign(BigInteger[] candidate) {
        if (!uniform || !complete) return false;
        for (var slot : slots) {
            var moved = ZERO;
            for (var edge : slot.edges) {
                budget.check();
                var old = candidate[edge.column];
                if (old.compareTo(edge.used) >= 0) continue;
                moved = moved.add(edge.used.subtract(old));
                candidate[edge.column] = edge.used;
            }
            for (var edge : slot.edges) {
                budget.check();
                if (moved.signum() == 0) break;
                var old = candidate[edge.column];
                var back = old.subtract(edge.used).min(moved);
                candidate[edge.column] = old.subtract(back);
                moved = moved.subtract(back);
            }
        }
        return true;
    }

    void writeBatch(Map<Integer, Long> copies) {
        if (!uniform || !complete) return;
        for (var slot : slots) for (var edge : slot.edges) {
            budget.check();
            if (edge.used.signum() == 0) copies.remove(edge.column);
            else copies.put(edge.column, edge.used.longValueExact());
        }
    }
}
