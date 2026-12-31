// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * Count minimal lots for a consumer-first DAG with one product per action.
 * After all consumers have been decided, none of an output in excess of its
 * residual demand can help. For each producer try at most ceil(need / lot)
 * batches. The last producer just fills the remainder. Trimming extra batches
 * cannot increase a raw deficit. No production order or input cartesian
 * product is materialized.
 */
final class CountTerminalLots<K> {
    private record Debit(int index, BigInteger quantity) {}
    private final List<BalancedFlow.Material<K>> materials;
    private final PlanningBudget budget;
    private final BigInteger[] need, lot, selected, limit, volume;
    private final int[] product, order;
    private final int[] rank;
    private final boolean[] terminal;
    private final List<List<Debit>> inputs;
    private final BigInteger[] initial;
    private final BigInteger lower;
    private final BigInteger[] prices, loss;
    private BigInteger bound;
    private BigInteger[] best;
    private BigInteger bill = ZERO, ceiling;
    private int row, index, last;
    private boolean search, back, skipped;
    private long paths = 1;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final boolean priced;
    private boolean large;
    private final BigInteger[] stride;
    private int raw, build = -1, window;
    private List<List<Cut>> cuts;
    private List<List<Floor>> floors;
    private Map<Integer, Rate> suffix = Map.of();

    CountTerminalLots(List<BalancedFlow.Material<K>> materials, BigInteger amount,
                      int columns, CountTerminalPrices physical, CountTerminalPrices rates, PlanningBudget budget) {
        this.materials = materials;
        initial = physical.demand;
        this.budget = budget;
        prices = physical.price;
        loss = physical.loss;
        priced = rates.balanced();
        bound = physical.value();
        lower = rates.bill().max(bound).max(ZERO);
        stride = new BigInteger[materials.size()];
        Arrays.fill(stride, ZERO);
        volume = new BigInteger[materials.size()];
        Arrays.fill(volume, ZERO);
        volume[0] = amount;
        need = volume.clone();
        lot = new BigInteger[columns];
        selected = new BigInteger[columns];
        limit = new BigInteger[columns];
        product = new int[columns];
        order = new int[columns];
        rank = new int[materials.size()];
        terminal = new boolean[materials.size()];
        inputs = new ArrayList<>(columns);
        for (int j = 0; j < columns; j++) inputs.add(new ArrayList<>());
    }

    private static BigInteger ceil(BigInteger n, BigInteger k) {
        return n.signum() <= 0 ? ZERO : n.subtract(ONE).divide(k).add(ONE);
    }

    private void reorder(int start) {
        for (int i = start + 1; i < last; i++) {
            int j = i;
            while (j > start && loss[order[j-1]].compareTo(loss[order[j]]) < 0) {
                budget.check();
                int x = order[j]; order[j] = order[j-1]; order[j-1] = x;
                j--;
            }
        }
    }

    private boolean load() {
        var m = materials.get(row);
        rank[m.index] = row++;
        terminal[m.index] = m.raw;
        budget.charge(m.terms.size());
        BigInteger min = null;
        int choices = 0;
        int consumer = -1;
        BigInteger needed = ZERO;
        for (var item : m.terms.entrySet()) {
            int j = item.getKey();
            var v = item.getValue();
            if (v.signum() < 0) {
                if (lot[j] == null) return skipped = true;
                inputs.get(j).add(new Debit(m.index, v.negate()));
                // The columns of a downstream product share one demand.
                // In any minimal cover it consumes at most that many
                // minimum-sized lots times the largest debit for this key.
                if (!m.raw) {
                    if (product[j] != consumer) {
                        consumer = product[j];
                        needed = ZERO;
                    }
                    if (v.negate().compareTo(needed) > 0) {
                        volume[m.index] = volume[m.index].add(v.negate().subtract(needed).multiply(volume[consumer]));
                        needed = v.negate();
                    }
                }
            } else if (v.signum() > 0) {
                if (lot[j] != null || m.raw) return skipped = true;
                order[last++] = j;
                product[j] = m.index;
                lot[j] = v;
                min = min == null ? v : min.min(v);
                choices++;
            }
        }
        if (m.index != 0) {
            need[m.index] = initial[m.index];
            volume[m.index] = volume[m.index].add(need[m.index]).max(ZERO);
        }
        if (!m.raw && choices == 0) return skipped = true;
        if (min != null) volume[m.index] = ceil(volume[m.index], min);
        if (m.raw) raw++;
        if (choices > 1) {
            reorder(last - choices);
            BigInteger batches = volume[m.index];
            large |= batches.bitLength() > 31;
            for (int i = 1; !large && i < choices; i++) {
                paths = paths * (batches.longValue() + i) / i;
                large = paths > Math.min(CountPortfolioPolicy.MAX_QUANTUM, budget.remainingWork() / 8);
            }
        }
        if (row == materials.size()) {
            if (last != lot.length) return skipped = true;
            search = true;
            if (large && priced) return skipped = true;
            if (large || paths > lot.length) {
                cuts = lists(lot.length);
                floors = lists(need.length);
                build = lot.length;
                window = raw;
                ceiling = lower.add(valueOf(window + 1L));
            }
        }
        return false;
    }

    private int owner(int pos) { return product[order[pos]]; }

    private void change(BigInteger n) {
        if (n.signum() == 0) return;
        var p = owner(index);
        var old = need[p];
        need[p] = old.subtract(lot[order[index]].multiply(n));
        bound = bound.add(loss[order[index]].multiply(n)).add(old.min(ZERO).subtract(need[p].min(ZERO)).multiply(prices[p]));
        budget.charge(inputs.get(order[index]).size());
        for (var d : inputs.get(order[index])) {
            var before = need[d.index];
            var after = before.add(d.quantity.multiply(n));
            need[d.index] = after;
            if (terminal[d.index]) bill = bill.add(after.max(ZERO).subtract(before.max(ZERO)));
        }
    }

    private record Rate(BigInteger cost, BigInteger size) {
        Rate min(Rate other) {
            return cost.multiply(other.size).compareTo(other.cost.multiply(size)) < 0 ? this : other;
        }
    }
    private record Cut(int key, BigInteger slope, Rate tail) {}
    private record Floor(int owner, Rate rate) {}
    private static final Rate FREE = new Rate(ZERO, ONE);

    private static <V> List<List<V>> lists(int size) {
        var result = new ArrayList<List<V>>(size);
        for (int i = 0; i < size; ++i) result.add(new ArrayList<>());
        return result;
    }

    // Scan a product's offers backwards. A key absent in even one offer
    // has minimum cost zero. Each raw incidence enters at most two cuts.
    private void coefficients() {
        int i = --build, j = order[i];
        boolean tail = i + 1 < order.length && owner(i) == owner(i + 1);
        stride[owner(i)] = stride[owner(i)].gcd(lot[j]);
        var next = new HashMap<Integer, Rate>();
        budget.charge(1 + inputs.get(j).size() + suffix.size());
        for (var d : inputs.get(j)) if (terminal[d.index]) {
            stride[d.index] = stride[d.index].gcd(d.quantity);
            var r = new Rate(d.quantity, lot[j]);
            var old = tail ? suffix.remove(d.index) : null;
            if (!tail) next.put(d.index, r);
            else {
                if (old != null) next.put(d.index, r.min(old));
                else old = FREE;
                cuts.get(i).add(new Cut(d.index, r.cost.multiply(old.size).subtract(old.cost.multiply(r.size)), old));
            }
        }
        if (tail) for (var entry : suffix.entrySet()) {
            var old = entry.getValue();
            cuts.get(i).add(new Cut(entry.getKey(), old.cost.multiply(lot[j]).negate(), old));
        }
        if (i == 0 || owner(i - 1) != owner(i)) {
            next.forEach((k, r) -> floors.get(k).add(new Floor(owner(i), r)));
            next.clear();
        }
        suffix = next;
    }

    private BigInteger round(int owner, BigInteger n) {
        var g = stride[owner];
        return g.equals(ONE) ? n : ceil(n, g).multiply(g);
    }

    // With n remaining outputs and x firings (yield y, debit q), a raw
    // input must cover q*x + (n-y*x)*minTailRate, even if the final firing
    // overshoots n. Also reserve the raw minima of the other open demands.
    // Demand rounds up to producible units. Purchasing power rounds
    // down to full usable input lots. These residues are order-independent.
    private BigInteger lowerLimit(BigInteger n) {
        n = round(owner(index), n);
        var remaining = ceiling.subtract(ONE).subtract(bill);
        BigInteger lo = ZERO, hi = limit[index];
        for (var cut : cuts.get(index)) {
            var space = remaining.subtract(need[cut.key].min(ZERO));
            var size = stride[cut.key];
            if (!size.equals(ONE)) space = space.divide(size).multiply(size);
            budget.check();
            for (var f : floors.get(cut.key)) {
                if (rank[f.owner] <= rank[owner(index)]) break;
                budget.check();
                if (need[f.owner].signum() > 0)
                    space = space.subtract(ceil(round(f.owner, need[f.owner]).multiply(f.rate.cost), f.rate.size));
            }
            var slack = space.multiply(cut.tail.size).subtract(n.multiply(cut.tail.cost));
            if (cut.slope.signum() > 0) {
                if (slack.signum() < 0) return null;
                hi = hi.min(slack.divide(cut.slope));
            } else if (slack.signum() < 0) {
                if (cut.slope.signum() == 0) return null;
                lo = lo.max(ceil(slack.negate(), cut.slope.negate()));
            }
            if (lo.compareTo(hi) > 0) return null;
        }
        limit[index] = hi;
        return lo;
    }

    // A small trial asks whether the bill fits within one unit per
    // raw beyond the floor. Widen only after exhausting that subproblem.
    // Once an incumbent is present, everything pruned costs at least as
    // much. An exhausted trial without a witness has no external verdict.
    private boolean retreat() {
        if (--index >= 0) return false;
        if (best != null || window == 0) return true;
        if (window == raw) {
            window *= raw;
            ceiling = lower.add(valueOf(window + 1L));
        } else {
            if (large) return skipped = true;
            window = 0;
            ceiling = null;
        }
        index = 0;
        back = false;
        return false;
    }

    boolean step() {
        if (!search) return load();
        try (var turn = service.enter(budget)) {
            return advance();
        }
    }

    private boolean advance() {
        if (build > 0) { coefficients(); return false; }
        budget.check();
        if (priced && service.search() >= CountPortfolioPolicy.MIN_QUANTUM) return skipped = true;
        if (!back) {
            int owner = owner(index);
            var max = limit[index] = ceil(need[owner], lot[order[index]]);
            selected[order[index]] = index + 1 == lot.length || owner(index + 1) != owner ? max : ZERO;
            if (ceiling != null && cuts != null && max.signum() > 0 && index + 1 < lot.length && owner(index + 1) == owner) {
                var x = lowerLimit(need[owner]);
                if (x == null) {
                    back = true;
                    return retreat();
                }
                selected[order[index]] = x;
            }
            change(selected[order[index]]);
        } else if (selected[order[index]].compareTo(limit[index]) >= 0 || ceiling != null && bill.max(bound).compareTo(ceiling) >= 0) {
            change(selected[order[index]].negate());
            return retreat();
        } else {
            selected[order[index]] = selected[order[index]].add(ONE);
            change(ONE);
        }
        if (ceiling != null && bill.max(bound).compareTo(ceiling) >= 0) back = true;
        else if (index + 1 == lot.length) {
            budget.charge(selected.length);
            best = selected.clone();
            ceiling = bill;
            assert bill.compareTo(bound) >= 0;
            if (ceiling.compareTo(lower) <= 0) return true;
            back = true;
        } else {
            back = false;
            index++;
        }
        return false;
    }

    boolean skipped() { return skipped; }
    BigInteger[] counts() { return best; }
    BigInteger cost() { return ceiling; }
}
