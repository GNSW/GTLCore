// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongPredicate;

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
        BigInteger unit, room, balance, paid = ZERO;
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
     * One physical firing without prescribed marginals. Pool only identical
     * slots, then restore their original positions. The pricing callback can
     * observe every relevant balance before a periodic word is extrapolated.
     */
    final class Binding {
        private record Group<K>(CapturedRecipe.Input<K> input, List<Integer> positions) {}
        private final CapturedRecipe<K> recipe;
        private final Map<K, BigInteger> balances;
        private final BiFunction<K, BigInteger, BigInteger> price;
        private final LongPredicate reserve;
        private final Map<CapturedRecipe.Input<K>, Group<K>> index = new LinkedHashMap<>();
        private final List<Group<K>> groups = new ArrayList<>();
        private final Map<K, BigInteger> capacity = new LinkedHashMap<>();
        private final List<Map<Integer, Long>> picks = new ArrayList<>();
        private int position, group, option, edgeIndex;
        private Iterator<Map.Entry<K, BigInteger>> keys;
        private Flow flow;
        private BigInteger need;
        private boolean bound, checked, overdrawn, success;

        Binding(CapturedRecipe<K> recipe, Map<K, BigInteger> balances,
                BiFunction<K, BigInteger, BigInteger> price, LongPredicate reserve) {
            this.recipe = recipe;
            this.balances = balances;
            this.price = price;
            this.reserve = reserve;
        }

        boolean step() {
            budget.check();
            if (position < recipe.inputs().size()) {
                var input = recipe.inputs().get(position);
                budget.operations(PlanningBudget.Operation.SCAN, 0, input.candidates().size());
                var g = index.get(input);
                if (g == null) {
                    if (!reserve.test(640L * input.candidates().size())) return true;
                    g = new Group<>(input, new ArrayList<>());
                    index.put(input, g);
                    groups.add(g);
                }
                g.positions().add(position++);
                picks.add(null);
                return false;
            }
            if (!bound) {
                if (group < groups.size()) return scan(groups.get(group));
                if (keys == null) keys = balances.entrySet().iterator();
                if (keys.hasNext()) {
                    var key = keys.next();
                    var maximum = key.getValue();
                    var value = price.apply(key.getKey(), maximum);
                    // A balance covering every potential debit acts as unlimited.
                    key.setValue(value == null || value.compareTo(maximum) >= 0 ? null : value);
                    return false;
                }
                bound = true;
                group = 0;
            }
            if (flow == null) {
                if (group < groups.size()) return scan(groups.get(group));
                flow = new Flow(capacity::get);
                group = 0;
            }
            if (!flow.step()) return false;
            if (!complete) return true;
            if (!uniform && !checked) {
                if (group < slots.size()) {
                    var edges = slots.get(group).edges;
                    if (edgeIndex < edges.size()) {
                        var edge = edges.get(edgeIndex++);
                        edge.stock.balance = edge.stock.balance.subtract(edge.price.multiply(edge.used));
                        if (edge.stock.balance.signum() < 0) return overdrawn = true;
                    } else { group++; edgeIndex = 0; }
                    return false;
                }
                group = edgeIndex = 0;
                checked = true;
            }
            if (group == groups.size()) return success = true;
            unpack(groups.get(group));
            return false;
        }

        private boolean scan(Group<K> g) {
            var input = g.input();
            boolean mixed = recipe.mixed(input);
            var copies = BigInteger.valueOf(input.multiplier());
            var count = BigInteger.valueOf(g.positions().size());
            var demand = mixed ? count.multiply(copies) : count;
            if (bound && option == 0) slot(demand);
            if (option == input.candidates().size()) {
                group++;
                option = 0;
                return bound && slots.get(group - 1).edges.isEmpty();
            }
            int i = option++;
            var stack = input.candidates().get(i).stack();
            if (stack.amount() <= 0) return true;
            var unit = BigInteger.valueOf(stack.amount());
            if (!mixed) unit = unit.multiply(copies);
            K key = stack.what();
            if (!bound) balances.merge(key, unit.multiply(demand), BigInteger::add);
            else if (unit.bitLength() <= 63) {
                var balance = balances.get(key);
                if (balance == null) {
                    capacity.merge(key, demand, BigInteger::add);
                    edge(key, BigInteger.ONE, i, demand);
                } else if (balance.compareTo(unit) >= 0) {
                    capacity.put(key, balance);
                    edge(key, unit, i, demand.min(balance.divide(unit)));
                }
            }
            return false;
        }

        // Split whole intervals, even when pooled copies exceed long.
        private void unpack(Group<K> g) {
            var input = g.input();
            boolean mixed = recipe.mixed(input);
            int at = g.positions().get(option);
            if (need == null) {
                need = mixed ? BigInteger.valueOf(input.multiplier()) : BigInteger.ONE;
                picks.set(at, new LinkedHashMap<>());
            }
            var edge = slots.get(group).edges.get(edgeIndex);
            if (edge.used.signum() == 0) { edgeIndex++; return; }
            var take = need.min(edge.used);
            picks.get(at).put(edge.column, mixed ? take.longValueExact() : input.multiplier());
            edge.used = edge.used.subtract(take);
            need = need.subtract(take);
            if (need.signum() == 0) {
                need = null;
                if (++option == g.positions().size()) { group++; option = edgeIndex = 0; }
            }
        }

        List<Map<Integer, Long>> result() { return success ? picks : null; }
        boolean needsPrices() { return overdrawn; }
    }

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
        var flow = new Flow(available);
        while (!flow.step()) { /* The startup separator needs a complete residual cut. */ }
        return complete ? null : cut();
    }

    /** The same augmenting paths serve a resumable binding and the synchronous separator. */
    private final class Flow {
        private final Function<K, BigInteger> available;
        private final Iterator<Map.Entry<K, Stock>> entries = stocks.entrySet().iterator();
        private int direct, seed, head, column, back;
        private Stock reverse, end;
        private Edge path;
        private BigInteger delta;
        private boolean unpaid, applying, finished;

        Flow(Function<K, BigInteger> available) {
            this.available = available;
            complete = false;
        }

        boolean step() {
            if (finished) return true;
            budget.check();
            if (entries.hasNext()) {
                var entry = entries.next();
                var stock = entry.getValue();
                stock.balance = available.apply(entry.getKey()).max(ZERO);
                stock.room = stock.balance.divide(stock.unit).subtract(stock.paid);
                return false;
            }
            if (direct < slots.size()) {
                var slot = slots.get(direct);
                if (slot.unpaid.signum() == 0 || column == slot.edges.size()) {
                    unpaid |= slot.unpaid.signum() > 0;
                    column = 0;
                    if (++direct == slots.size() && unpaid) restart();
                } else {
                    var edge = slot.edges.get(column++);
                    var delta = slot.unpaid.min(edge.stock.room).min(edge.limit.subtract(edge.used));
                    if (delta.signum() > 0) {
                        slot.unpaid = slot.unpaid.subtract(delta);
                        edge.used = edge.used.add(delta);
                        edge.stock.room = edge.stock.room.subtract(delta);
                        edge.stock.paid = edge.stock.paid.add(delta);
                    }
                }
                return false;
            }
            if (path != null) {
                augment();
                return false;
            }
            // Seed with *all* unpaid slots, so a failed search retains the full cut.
            if (unpaid && seed < slots.size()) {
                var slot = slots.get(seed++);
                if (slot.unpaid.signum() > 0) {
                    queue.add(slot);
                    slot.seen = visit;
                    slot.via = null;
                }
            } else if (!unpaid || head == queue.size()) {
                complete = !unpaid || queue.isEmpty();
                finished = true;
            } else if (reverse != null) {
                if (back == reverse.edges.size()) { reverse = null; return false; }
                var edge = reverse.edges.get(back++);
                if (edge.slot.seen != visit && edge.used.signum() > 0) {
                    edge.slot.seen = visit;
                    edge.slot.via = edge;
                    queue.add(edge.slot);
                }
            } else {
                var edges = queue.get(head).edges;
                if (column == edges.size()) { head++; column = 0; return false; }
                var edge = edges.get(column++);
                var stock = edge.stock;
                if (stock.seen == visit || edge.used.equals(edge.limit)) return false;
                stock.seen = visit;
                stock.via = edge;
                if (stock.room.signum() > 0) {
                    end = stock;
                    path = stock.via;
                    delta = stock.room;
                } else {
                    reverse = stock;
                    back = 0;
                }
            }
            return finished;
        }

        // Trace back once for the bottleneck, then transfer one edge per step.
        private void augment() {
            var previous = path.slot.via;
            if (!applying) {
                delta = delta.min(path.limit.subtract(path.used));
                if (previous != null) {
                    delta = delta.min(previous.used);
                    path = previous.stock.via;
                    return;
                }
                delta = delta.min(path.slot.unpaid);
                path.slot.unpaid = path.slot.unpaid.subtract(delta);
                end.room = end.room.subtract(delta);
                end.paid = end.paid.add(delta);
                path = end.via;
                applying = true;
                return;
            }
            path.used = path.used.add(delta);
            if (previous != null) {
                previous.used = previous.used.subtract(delta);
                path = previous.stock.via;
            } else {
                path = null;
                applying = false;
                restart();
            }
        }

        private void restart() {
            visit++;
            queue.clear();
            seed = head = column = 0;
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

    java.util.function.BooleanSupplier startFill(Function<K, BigInteger> available) {
        return new Flow(available)::step;
    }

    boolean fill(BigInteger[] point) {
        if (!uniform || !complete) return false;
        for (var slot : slots) for (var edge : slot.edges) {
            budget.check();
            point[edge.column] = edge.used;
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
