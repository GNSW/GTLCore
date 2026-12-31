// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * Project a one-output integer covering row onto one input. For a fixed price
 * ceiling the attainable output is monotone. A feasible integer lot and the
 * continuous ratio bound bracket each independent feed, then the same cost
 * oracle handles both the inverse queries and the residual direct query.
 *
 * The optimum is conditional on the other feeds' balances. Only a one-feed
 * projection can be propagated as a componentwise minimum upstream.
 */
final class InputLotCover<K> implements AutoCloseable {
    private enum Stage { GROUP, BOUNDS, PRICE, ADD, SEARCH, MEASURE, TAKE }
    private static final class Feed {
        final ArrayList<Integer> slots = new ArrayList<>();
    }
    private static final class Lot {
        final BigInteger output, cost;
        BigInteger runs = ZERO;
        Lot(BigInteger output, BigInteger cost) { this.output = output; this.cost = cost; }
    }

    private final PlanningBudget budget;
    private final Function<K, BigInteger> balance;
    private final Map<K, Feed> groups = new LinkedHashMap<>();
    private final ArrayList<Lot> lots = new ArrayList<>();
    private K priced;
    private Iterator<Map.Entry<K, Feed>> inputs;
    private BigInteger need, funds, low, high, goal, cost, units;
    private BatchCoverSearch query;
    private Stage stage = Stage.GROUP;
    private Feed group;
    private int at, best;
    private long memory;
    private boolean complete, improved;

    InputLotCover(BigInteger need, K priced, Function<K, BigInteger> balance, PlanningBudget budget) {
        this.need = need;
        this.priced = priced;
        this.balance = balance;
        this.budget = budget;
    }

    boolean add(K key, BigInteger output, BigInteger cost) {
        long bytes = 544L + (output.bitLength() + (long) cost.bitLength() + need.bitLength()) / 4;
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        if (priced == null) priced = key;
        groups.computeIfAbsent(key, k -> new Feed()).slots.add(lots.size());
        lots.add(new Lot(output, cost));
        return true;
    }

    boolean multiple() { return groups.size() > 1; }
    boolean complete() { return complete; }
    boolean improved() { return improved; }
    BigInteger count(int i) { return lots.get(i).runs; }
    private Lot lot(int i) { return lots.get(group.slots.get(i)); }

    boolean step() {
        budget.check();
        switch (stage) {
            case GROUP -> {
                if (inputs == null) {
                    if (!groups.containsKey(priced)) return true;
                    inputs = groups.entrySet().iterator();
                }
                at = 0;
                if (inputs.hasNext()) {
                    var next = inputs.next();
                    if (priced.equals(next.getKey())) return false;
                    funds = balance.apply(next.getKey());
                    if (funds.signum() <= 0) return false;
                    group = next.getValue();
                    low = high = ZERO;
                    best = -1;
                    stage = Stage.BOUNDS;
                } else {
                    funds = null;
                    group = groups.get(priced);
                    goal = need;
                    start();
                }
            }
            case BOUNDS -> {
                var x = lot(at);
                var runs = funds.divide(x.cost).min(CheckedAmounts.ceilDiv(need, x.output));
                var made = runs.multiply(x.output).min(need);
                if (made.compareTo(low) > 0) {
                    if (best >= 0) lot(best).runs = ZERO;
                    best = at;
                    x.runs = runs;
                    low = made;
                }
                high = high.max(funds.multiply(x.output).divide(x.cost).min(need));
                if (++at == group.slots.size()) {
                    if (group.slots.size() == 1) high = low;
                    stage = Stage.PRICE;
                }
            }
            case PRICE -> {
                if (low.equals(high)) {
                    need = need.subtract(low);
                    if (need.signum() == 0) return complete = true;
                    stage = Stage.GROUP;
                } else {
                    goal = low.add(high).add(ONE).shiftRight(1);
                    start();
                }
            }
            case ADD -> {
                var x = lot(at++);
                query.add(x.output, x.cost);
                if (at == group.slots.size()) stage = Stage.SEARCH;
            }
            case SEARCH -> {
                if (!query.step()) return false;
                if (!query.complete()) return true;
                at = 0;
                if (funds == null) {
                    improved = query.improved();
                    stage = Stage.TAKE;
                } else {
                    cost = units = ZERO;
                    stage = Stage.MEASURE;
                }
            }
            case MEASURE -> {
                var runs = query.count(at);
                var x = lot(at++);
                cost = cost.add(runs.multiply(x.cost));
                units = units.add(runs.multiply(x.output));
                if (cost.compareTo(funds) > 0) {
                    query.close();
                    query = null;
                    high = goal.subtract(ONE);
                    stage = Stage.PRICE;
                } else if (at == group.slots.size()) {
                    low = units.min(need);
                    at = 0;
                    stage = Stage.TAKE;
                }
            }
            case TAKE -> {
                lot(at).runs = query.count(at);
                if (++at == group.slots.size()) {
                    query.close();
                    query = null;
                    if (funds == null) return complete = true;
                    stage = Stage.PRICE;
                }
            }
        }
        return false;
    }

    private void start() {
        query = new BatchCoverSearch(goal, budget);
        at = 0;
        stage = Stage.ADD;
    }

    @Override public void close() {
        if (query != null) { query.close(); query = null; }
        budget.release(memory);
        memory = 0;
    }
}
