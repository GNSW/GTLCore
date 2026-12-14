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
        BigInteger limit;
        BigInteger used = ZERO;
        Edge(Slot slot, Stock stock, int column, BigInteger limit) {
            this.slot = slot;
            this.stock = stock;
            this.column = column;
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
        var edge = new Edge(slot, stock, column, limit);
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
