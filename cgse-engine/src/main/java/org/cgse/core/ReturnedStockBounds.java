// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * A set of materials is a trap if every firing consuming from the set also
 * returns to the set. Look at the last such firing. At least its returned
 * amount must still be present. With no such firing the opening stock remains.
 * This strengthens net balances without assuming any particular firing order.
 *
 * Only the temporary bound propagation sees these rows. Their right sides
 * depend on the opening inventory and cannot be cached as catalog facts.
 */
final class ReturnedStockBounds<K> implements AutoCloseable {
    private static final class Item {
        final List<Integer> sources = new ArrayList<>();
        boolean live = true;
        Item parent = this;
        int size = 1;
        long retained = Long.MAX_VALUE;
        int preferred = -1;
        int first = -1, other = -1;
        BigInteger opening = BigInteger.ZERO;
        Map<Integer, BigInteger> terms;

        Item root() {
            var item = this;
            while (item.parent != item) {
                item.parent = item.parent.parent;
                item = item.parent;
            }
            return item;
        }

        void join(Item other) {
            var a = root();
            var b = other.root();
            if (a == b) return;
            if (a.size < b.size) { var tmp = a; a = b; b = tmp; }
            b.parent = a;
            a.size += b.size;
        }
    }

    private final RecipeCountModel<K> model;
    private final PlanningBudget budget;
    private final Map<K, Item> items = new HashMap<>();
    private final ArrayDeque<Integer> drains = new ArrayDeque<>();
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final List<K> representatives = new ArrayList<>();
    private final List<Item> pairs = new ArrayList<>();
    private int pair;
    private ReturnPrefixBound<K> prefix;
    private boolean blocked;
    private final ArrayDeque<Item> removed = new ArrayDeque<>();
    private final int[] returned;
    private long memory;
    private int phase, index;
    private Item retiring;
    private int port;

    ReturnedStockBounds(RecipeCountModel<K> model) {
        this.model = model;
        budget = model.budget;
        returned = reserve(512L + 384L * model.keys.size() + 32L * model.recipes.size())
                ? new int[model.recipes.size()] : null;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) { phase = -1; return false; }
        memory += bytes;
        return true;
    }

    boolean step() {
        if (phase < 0) return true;
        budget.check();
        int n = model.recipes.size();
        switch (phase) {
            case 0 -> {
                if (index < model.rowKeys.size()) {
                    var key = model.rowKeys.get(index++);
                    if (model.goal(key).signum() == 0) items.put(key, new Item());
                } else { index = 0; phase++; }
            }
            case 1 -> {
                if (index < n) {
                    var outputs = model.recipes.get(index).executionOutputs();
                    if (!reserve(48L * outputs.size())) return true;
                    for (K key : outputs.keySet()) {
                        budget.operation(SCAN, 0);
                        var item = items.get(key);
                        if (item == null) continue;
                        item.sources.add(index);
                        returned[index]++;
                    }
                    if (returned[index] == 0) drains.addLast(index);
                    index++;
                } else { index = 0; phase++; }
            }
            case 2 -> {
                // Remove materials with a way to drain the pool. Each
                // incidence is visited at most once during this fixed point.
                if (retiring != null) {
                    if (port == retiring.sources.size()) retiring = null;
                    else {
                        int source = retiring.sources.get(port++);
                        if (--returned[source] == 0) drains.addLast(source);
                    }
                } else if (!removed.isEmpty()) {
                    retiring = removed.removeFirst();
                    port = 0;
                } else if (drains.isEmpty()) phase++;
                else {
                    var r = model.recipes.get(drains.removeFirst());
                    for (var in : r.inputs().entrySet()) {
                        budget.operation(SCAN, 0);
                        var item = items.get(in.getKey());
                        if (item == null || !item.live || in.getValue().equals(r.configurationInputs().get(in.getKey()))) continue;
                        item.live = false;
                        if (!item.sources.isEmpty()) removed.addLast(item);
                    }
                }
            }
            case 3 -> {
                if (index < n) connect(model.recipes.get(index++));
                else { index = 0; phase++; }
            }
            case 4 -> {
                if (index < model.rowKeys.size()) accumulate(index++);
                else { index = 0; phase++; }
            }
            case 5 -> {
                if (index == model.rowKeys.size()) return true;
                var pool = items.get(model.rowKeys.get(index++));
                if (pool != null && pool.parent == pool && pool.terms != null && pool.opening.signum() > 0) {
                    budget.operations(SCAN, 0, pool.terms.size() * 2);
                    pool.terms.values().removeIf(v -> v.signum() == 0);
                    if (pool.terms.values().stream().anyMatch(v -> v.signum() > 0)) {
                        var keep = pool.opening.min(BigInteger.valueOf(pool.retained));
                        cuts.add(new ExactLinearProgram.Constraint(pool.terms, pool.opening.subtract(keep)));
                        representatives.add(model.rowKeys.get(pool.preferred));
                    }
                }
            }
        }
        return false;
    }

    // Choose one surviving return per consumed input, preferring a direct
    // return. Extra outputs can only increase the resulting lower bound.
    private void connect(GraphRecipe<K> r) {
        Item first = null;
        long amount = 0;
        for (var out : r.executionOutputs().entrySet()) {
            budget.operation(SCAN, 0);
            first = items.get(out.getKey());
            if (first != null && first.live) { amount = out.getValue(); break; }
        }
        for (var in : r.inputs().entrySet()) {
            budget.operation(SCAN, 0);
            var key = in.getKey();
            var item = items.get(key);
            if (item == null || !item.live || in.getValue().equals(r.configurationInputs().get(key))) continue;
            if (first == null) throw new IllegalStateException("Unclosed return component");
            long self = r.executionOutputs().getOrDefault(key, 0L);
            if (self == 0) item.join(first);
            item.retained = Math.min(item.retained, self == 0 ? amount : self);
        }
    }

    private void accumulate(int i) {
        var item = items.get(model.rowKeys.get(i));
        if (item == null || !item.live) return;
        var row = model.constraints.get(i);
        var pool = item.root();
        pool.retained = Math.min(pool.retained, item.retained);
        pool.opening = pool.opening.add(row.upper());
        if (pool.size == 1) {
            if (pool.opening.signum() <= 0) return;
            budget.operations(SCAN, 0, row.terms().size());
            if (row.terms().values().stream().anyMatch(v -> v.signum() > 0)) {
                cuts.add(new ExactLinearProgram.Constraint(row.terms(),
                        pool.opening.subtract(pool.opening.min(BigInteger.valueOf(pool.retained)))));
                representatives.add(model.rowKeys.get(i));
            }
        } else {
            if (pool.size == 2) {
                if (pool.first < 0) pool.first = i;
                else { pool.other = i; pairs.add(pool); }
            }
            if (pool.preferred < 0 || row.upper().compareTo(model.constraints.get(pool.preferred).upper()) > 0)
                pool.preferred = i;
            if (!reserve(200L * row.terms().size())) return;
            if (pool.terms == null) pool.terms = new LinkedHashMap<>();
            for (var term : row.terms().entrySet()) {
                budget.operation(SCAN, 0);
                pool.terms.merge(term.getKey(), term.getValue(), BigInteger::add);
            }
        }
    }

    List<ExactLinearProgram.Constraint> cuts() { return phase < 0 ? List.of() : cuts; }

    // After ordinary propagation, solve both extreme exchange rates on
    // two-material pools. Optional scratch is reused across the two sweeps.
    boolean prefixStep(BigInteger[] low) {
        if (phase < 0 || pair / 2 >= pairs.size()) return true;
        if (prefix == null) {
            var pool = pairs.get(pair / 2);
            int left = (pair & 1) == 0 ? pool.preferred :
                    (pool.preferred == pool.first ? pool.other : pool.first);
            int right = left == pool.first ? pool.other : pool.first;
            long entries = (long) model.constraints.get(left).terms().size()
                    + model.constraints.get(right).terms().size();
            if ((pair & 1) == 0 && !reserve(768 + 320 * entries)) return true;
            prefix = new ReturnPrefixBound<>(model, low, left, right);
        }
        if (!prefix.step()) return false;
        if (prefix.blocked()) { blocked = true; return true; }
        prefix = null;
        pair++;
        return pair / 2 >= pairs.size();
    }

    boolean prefixBlocked() { return blocked; }

    // The bound is on the sum, not on the representative's identity. A
    // scheduling trial may try topping up a stocked member. It must still
    // replay the physical prefix and bill the original inventory.
    Map<K, BigInteger> shortfalls(BigInteger[] lower, BigInteger[] upper) {
        if (phase < 0) return Map.of();
        Map<K, BigInteger> proposal = new LinkedHashMap<>();
        row: for (int i = 0; i < cuts.size(); i++) {
            var cut = cuts.get(i);
            BigInteger gap = cut.upper().negate();
            for (var term : cut.terms().entrySet()) {
                budget.check();
                var bound = (term.getValue().signum() > 0 ? lower : upper)[term.getKey()];
                if (bound == null) continue row;
                gap = gap.add(bound.multiply(term.getValue()));
            }
            if (gap.signum() > 0) proposal.put(representatives.get(i), gap);
        }
        return proposal;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
