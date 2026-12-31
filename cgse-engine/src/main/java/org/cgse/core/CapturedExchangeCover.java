// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.valueOf;
import static org.cgse.core.PlanningBudget.Operation.SCAN;
import static org.cgse.core.PlanningBudget.Operation.INTEGER;

/**
 * Quotient strongly connected unit conversions into fungible pools. All
 * internal transformations must be non-expanding. Every import must be a
 * lot priced in the same raw material for its pool. A single sink binding
 * must attain all componentwise minima. These conditions make summing
 * minimum lot costs exact, including for pools sharing a single raw input.
 * Reconstruct directed exchange paths and original slot ordinals before
 * passing the complete word to the same physical verifier as other routes.
 */
final class CapturedExchangeCover<K> implements AutoCloseable {
    private record Edge(int entry, int ordinal) {}
    private record Offer(Edge edge, int output, long cost, long size) {}
    private static final class Pool {
        final List<Offer> offers = new ArrayList<>();
        int raw = -1;
        long members;
    }
    private final List<CapturedDemandClosure.Action> actions;
    private final int width, n, sink;
    private final long mask, ones, guard, raw;
    private final long[] unit, reachable;
    private final Map<K, Long> stock;
    private final List<K> keys;
    private final PlanningBudget budget;
    private final List<CapturedFlowAllocation.Variant> path = new ArrayList<>();
    private final Map<K, BigInteger> loans = new LinkedHashMap<>();
    private final Edge[][] arcs;
    private final int[][] via;
    private final Pool[] sectors;
    private final int[] group;
    private final BigInteger[] balance;
    private final long[] minimum;
    private final long amount;
    private long memory, chosen, deliver;
    private int index, goal, sinks, payer;
    private BatchCoverSearch cover;
    private enum Stage { LINKS, CLOSE, GROUP, COST, BIND, BUY, IMPORTS, SOLVE, OUTPUT, EXCHANGE, FAILED }
    private Stage stage = Stage.LINKS;

    CapturedExchangeCover(List<CapturedDemandClosure.Action> actions, int width, long mask, long ones, long guard,
                          long raw, long[] unit, List<K> keys, int sink, long amount, Map<K, Long> stock,
                          PlanningBudget budget) {
        this.actions = actions;
        this.width = width;
        this.n = keys.size();
        this.mask = mask;
        this.ones = ones;
        this.guard = guard;
        this.raw = raw;
        this.sink = sink;
        this.amount = amount;
        this.stock = stock;
        this.unit = unit;
        this.keys = keys;
        this.budget = budget;
        sectors = new Pool[n];
        reachable = new long[n];
        group = new int[n];
        minimum = new long[n];
        balance = new BigInteger[n];
        arcs = new Edge[n][n];
        via = new int[n][n];
        for (int i = 0; i < n; i++) {
            reachable[i] = bit(i);
            balance[i] = i == sink ? ZERO : PlanningInventory.exactAmount(stock, keys.get(i)).divide(valueOf(unit[i]));
        }
    }

    private long bit(int i) { return (mask + 1) << (width * i); }
    private long qty(long w, int i) { return (w >>> (width * i)) & mask; }
    private long bits(long w) { return (w + (guard - ones)) & guard; }
    private int lane(long b) { return Long.numberOfTrailingZeros(b) / width; }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    private boolean fail() { stage = Stage.FAILED; return true; }

    boolean step() {
        budget.operation(SCAN, 0);
        switch (stage) {
            case LINKS -> {
                if (index < actions.size()) {
                    if (!link(actions.get(index++))) return fail();
                } else { index = 0; stage = Stage.CLOSE; }
            }
            case CLOSE -> {
                // Store the first physical edge of each path. Each row is at
                // most one machine word, and only newly set bits need a hop.
                int k = index++;
                budget.operations(SCAN, 0, n);
                for (int i = 0; i < n; i++) if ((reachable[i] & bit(k)) != 0) {
                    long discovered = reachable[k] & ~reachable[i];
                    for (long b = discovered; b != 0; b &= b - 1) {
                        budget.operation(SCAN, 0);
                        int j = lane(b);
                        via[i][j] = via[i][k];
                    }
                    reachable[i] |= discovered;
                }
                if (index == n) { index = 0; stage = Stage.GROUP; }
            }
            case GROUP -> {
                // Zero means unassigned. A representative is stored plus one.
                int i = index++;
                if (i != sink && group[i] == 0) {
                    Pool p = new Pool();
                    sectors[i] = p;
                    budget.operations(SCAN, 0, n);
                    for (long b = reachable[i]; b != 0; b &= b - 1) {
                        int j = lane(b);
                        if ((reachable[j] & bit(i)) != 0) {
                            p.members |= bit(j);
                            group[j] = i + 1;
                        }
                    }
                    if ((raw & bit(i)) != 0) p.raw = i;
                }
                if (index == n) { index = 0; stage = Stage.COST; }
            }
            case COST -> {
                if (index < actions.size()) {
                    var a = actions.get(index++);
                    if (bits(a.output) == bit(sink)) {
                        if (!sink(a, false)) return fail();
                    } else if (!source(a)) return fail();
                } else { index = 0; stage = Stage.BIND; }
            }
            case BIND -> {
                if (index == actions.size()) return fail();
                var a = actions.get(index++);
                if (bits(a.output) == bit(sink) && sink(a, true)) {
                    goal = a.entry;
                    index = 0;
                    stage = Stage.BUY;
                }
            }
            case BUY -> {
                if (index == n) { index = 0; stage = Stage.EXCHANGE; return false; }
                int i = index++;
                Pool p = sectors[i];
                if (p == null || (raw & bit(i)) != 0) return false;
                BigInteger total = ZERO;
                for (long b = p.members; b != 0; b &= b - 1) {
                    budget.operation(SCAN, 0);
                    total = total.add(balance[lane(b)]);
                }
                if (total.signum() >= 0) return false;
                int m = p.offers.size();
                if (m == 0 || !reserve(1536L + 352L * m)) return fail();
                cover = new BatchCoverSearch(total.negate(), budget, budget.availableBytes());
                payer = 0;
                stage = Stage.IMPORTS;
            }
            case IMPORTS -> {
                var offers = sectors[index - 1].offers;
                Offer offer = offers.get(payer++);
                budget.operation(INTEGER, 128);
                cover.add(valueOf(offer.size()), valueOf(offer.cost()));
                if (payer == offers.size()) stage = Stage.SOLVE;
            }
            case SOLVE -> {
                budget.operation(INTEGER, 128);
                if (!cover.step()) return false;
                if (!cover.complete()) return fail();
                stage = Stage.OUTPUT;
                payer = 0;
            }
            case OUTPUT -> {
                Pool p = sectors[index - 1];
                if (payer < p.offers.size()) {
                    BigInteger times = cover.count(payer);
                    Offer o = p.offers.get(payer++);
                    if (times.signum() > 0) {
                        if (!emit(o.edge(), times)) return fail();
                        balance[o.output()] = balance[o.output()].add(times.multiply(valueOf(o.size())));
                        balance[p.raw] = balance[p.raw].subtract(times.multiply(valueOf(o.cost())));
                    }
                } else {
                    cover.close();
                    cover = null;
                    stage = Stage.BUY;
                }
            }
            case EXCHANGE -> {
                // Imports are already paid. Move only the shortfall over
                // a directed path from a surplus lane in this component.
                if (index == n) {
                    if (!reserve(192)) return fail();
                    path.add(new CapturedFlowAllocation.Variant(goal, valueOf(chosen), valueOf(deliver)));
                    return true;
                }
                int dest = index;
                if (balance[dest].signum() >= 0) { index++; return false; }
                if ((raw & bit(dest)) != 0) {
                    K key = keys.get(dest);
                    BigInteger remainder = PlanningInventory.exactAmount(stock, key).remainder(valueOf(unit[dest]));
                    loans.put(key, balance[dest].negate().multiply(valueOf(unit[dest])).subtract(remainder));
                    index++;
                    return false;
                }
                for (long b = sectors[group[dest] - 1].members; b != 0; b &= b - 1) {
                    budget.operation(SCAN, 0);
                    int from = lane(b);
                    if (balance[from].signum() <= 0) continue;
                    BigInteger moved = balance[from].min(balance[dest].negate());
                    balance[from] = balance[from].subtract(moved);
                    balance[dest] = balance[dest].add(moved);
                    while (from != dest) {
                        budget.operation(SCAN, 0);
                        int to = via[from][dest];
                        if (!emit(arcs[from][to], moved)) return fail();
                        from = to;
                    }
                    return false;
                }
                return fail();
            }
            case FAILED -> { return true; }
        }
        return false;
    }

    private boolean emit(Edge edge, BigInteger times) {
        if (!reserve(192)) return false;
        path.add(new CapturedFlowAllocation.Variant(edge.entry(), valueOf(edge.ordinal()), times));
        return true;
    }

    private boolean link(CapturedDemandClosure.Action a) {
        long output = bits(a.output);
        if (Long.bitCount(output) != 1) return false;
        int to = lane(output);
        if (to == sink) return true;
        if (a.slots.size() > 1 || (a.slots.isEmpty() ? Long.bitCount(bits(a.fixed)) != 1 : a.fixed != 0)) return false;
        if (qty(a.output, to) != 1) return true;
        if (a.slots.isEmpty()) arc(a, to, 0, a.fixed);
        else {
            long[] choices = a.slots.get(0);
            for (int j = 0; j < choices.length; j++) {
                budget.operation(SCAN, 0);
                arc(a, to, j, choices[j]);
            }
        }
        return true;
    }

    private void arc(CapturedDemandClosure.Action a, int to, int j, long cost) {
        if (cost == 0) return;
        int from = lane(bits(cost));
        if (qty(cost, from) != 1 || (raw & bit(from)) != 0 || from == to || arcs[from][to] != null) return;
        arcs[from][to] = new Edge(a.entry, j);
        via[from][to] = to;
        reachable[from] |= bit(to);
    }

    private boolean source(CapturedDemandClosure.Action a) {
        int to = lane(bits(a.output));
        if (a.slots.isEmpty()) return offer(a, to, 0, a.fixed);
        long[] options = a.slots.get(0);
        for (int j = 0; j < options.length; j++) {
            budget.operation(SCAN, 0);
            if (!offer(a, to, j, options[j])) return false;
        }
        return true;
    }

    private boolean offer(CapturedDemandClosure.Action a, int to, int ordinal, long cost) {
        if (cost == 0) return false;
        int from = lane(bits(cost));
        Pool p = sectors[group[to] - 1];
        long made = qty(a.output, to), spent = qty(cost, from);
        if ((p.members & bit(from)) != 0) return made <= spent;
        if ((raw & bit(from)) == 0 || p.raw >= 0 && p.raw != from || !reserve(128)) return false;
        p.raw = from;
        p.offers.add(new Offer(new Edge(a.entry, ordinal), to, spent, made));
        return true;
    }

    // If every sink requires the same number of runs, even mixing them
    // cannot use fewer. A binding attaining each pool's separate minimum
    // therefore attains their joint lower bound without mixing slots.
    private boolean sink(CapturedDemandClosure.Action a, boolean bind) {
        long amountPer = qty(a.output, sink);
        long times = 1 + (amount - 1) / unit[sink] / amountPer;
        if (deliver != 0 && deliver != times) return false;
        deliver = times;
        long[] amounts = new long[n];
        budget.operations(SCAN, 0, n);
        for (long b = bits(a.fixed); b != 0; b &= b - 1) amounts[lane(b)] = qty(a.fixed, lane(b));
        long ordinal = 0;
        for (var options : a.slots) {
            int sector = 0, which = -1, key = -1;
            long best = Long.MAX_VALUE;
            for (int j = 0; j < options.length; j++) {
                budget.operation(SCAN, 0);
                long word = options[j];
                if (word == 0) return false;
                int i = lane(bits(word));
                if (sector != 0 && sector != group[i]) return false;
                sector = group[i];
                long q = qty(word, i);
                if (q < best) { key = i; best = q; which = j; }
            }
            amounts[key] += best;
            ordinal = ordinal * options.length + which;
        }
        for (int i = 0; i < n; i++) if (sectors[i] != null) {
            long total = 0;
            for (long b = sectors[i].members; b != 0; b &= b - 1) total += amounts[lane(b)];
            if (bind && total != minimum[i]) return false;
            if (!bind && (sinks == 0 || total < minimum[i])) minimum[i] = total;
        }
        sinks++;
        if (bind) {
            chosen = ordinal;
            for (int i = 0; i < n; i++) if (amounts[i] != 0)
                balance[i] = balance[i].subtract(valueOf(amounts[i]).multiply(valueOf(times)));
        }
        return true;
    }

    List<CapturedFlowAllocation.Variant> path() { return stage == Stage.FAILED ? List.of() : path; }
    Map<K, BigInteger> loans() { return loans; }

    @Override public void close() {
        if (cover != null) cover.close();
        budget.release(memory);
        memory = 0;
    }
}
