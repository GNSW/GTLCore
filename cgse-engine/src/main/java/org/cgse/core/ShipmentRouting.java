// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

import static java.lang.Math.*;

/**
 * Assign batches of a common raw input to alternative co-producers. All
 * withdrawals (including other feeds shared across groups) are priced in
 * the same balance. Each group spends its chosen feed once, moves reassign
 * firings within the group. Shared debits are recomputed along with the
 * useful outputs. A candidate may add one extra batch to close every gap.
 *
 * Only varying ports participate in the local score. The cheapest route,
 * its stopping floor and the tabu history are private ranking information.
 * Only independent physical replay can authorize an order or a purchase.
 */
final class ShipmentRouting<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final PlanningBudget budget;
    private final Map<K, Long> stock, seeds;
    final GraphRecipe<K> sink;
    final BigInteger lots;
    final List<GraphRecipe<K>> sources = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final Map<K, Port> ports = new LinkedHashMap<>();
    private final List<Group> groups = new ArrayList<>();
    private final List<Port> variable = new ArrayList<>();
    private final List<Port> fixed = new ArrayList<>();
    private final List<Port> unmet = new ArrayList<>();
    private final Iterator<K> products;
    private final SplittableRandom dice = new SplittableRandom(0);
    private List<GraphRecipe<K>> queue = List.of();
    private Iterator<Port> live;
    private int cursor, stalled, tenure;
    private long held, iteration, fixedCost, floor, unpaid, required;
    private long cheapest = Long.MAX_VALUE, bestPrice = Long.MAX_VALUE;
    private long[] current, tabu;
    long[] best;

    // Aim for one short pricing block per scheduler turn. This affects
    // yield frequency only, not the set of eligible transfers.
    private static final int SCORE_BLOCK = 128;
    private enum Stage { LOAD, GROUP, START, COMPILE, RANK, SCAN }
    private Stage stage = Stage.LOAD;

    private static final class Group {
        final long debit, lots;
        final int[] ids;
        int size;
        long output, cost = Long.MAX_VALUE;
        // Scratch for a single resource, linked only while touched.
        Group next;
        long low, high;
        int count;

        Group(int width, long debit, long available) {
            this.debit = debit;
            lots = max(0, available / debit);
            ids = new int[width];
        }
    }

    private record Term(Group group, int recipe, long rate) {}

    private static final class Port {
        final List<Term> terms = new ArrayList<>();
        final long demand;
        final boolean terminal;
        int uses;
        Group group;
        long[] rate;
        long shortage, supply;
        double weight;

        Port(long demand, boolean terminal) {
            this.demand = demand;
            this.terminal = terminal;
        }
    }

    ShipmentRouting(GraphCompiler<K> compiler, PlanningBudget budget, Map<K, Long> stock, Map<K, Long> seeds,
                    GraphRecipe<K> sink, BigInteger lots, long bytes) {
        this.compiler = compiler;
        this.budget = budget;
        this.stock = stock;
        this.seeds = seeds;
        this.sink = sink;
        this.lots = lots;
        products = sink.inputs().keySet().iterator();
        held = bytes;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        held += bytes;
        return true;
    }

    private Port port(K key) {
        var available = PlanningInventory.exactAmount(stock, key);
        budget.operation(PlanningBudget.Operation.INTEGER, max(128, available.bitLength()));
        var needed = lots.multiply(BigInteger.valueOf(sink.inputs().getOrDefault(key, 0L)));
        return new Port(needed.add(BigInteger.valueOf(seeds.getOrDefault(key, 0L))).subtract(available).longValueExact(),
                compiler.producers(key).isEmpty());
    }

    private boolean load() {
        if (cursor == queue.size()) {
            if (products.hasNext()) {
                queue = compiler.producers(products.next());
                cursor = 0;
                return false;
            }
            if (sources.size() <= 1 || !reserve(256L * sink.inputs().size())) return true;
            for (var key : sink.inputs().keySet()) {
                budget.check();
                ports.computeIfAbsent(key, this::port);
            }
            for (var key : seeds.keySet()) {
                budget.check();
                if (!ports.containsKey(key)) return true;
            }
            cursor = 0;
            stage = Stage.GROUP;
            return false;
        }
        var source = queue.get(cursor++);
        if (seen.contains(source.id())) return false;
        if (source.inputs().isEmpty() || !source.reusableInputs().isEmpty() ||
                !source.configurationInputs().isEmpty() || source.hasInputReturns()) return true;
        if (!reserve(576L + 384L * source.inputs().size() + 112L * source.executionOutputs().size())) return true;
        seen.add(source.id());
        sources.add(source);
        for (var key : source.inputs().keySet()) {
            budget.check();
            if (!compiler.producers(key).isEmpty()) return true;
            ports.computeIfAbsent(key, this::port).uses++;
        }
        return false;
    }

    private boolean group() {
        var recipe = sources.get(cursor);
        Port owner = null;
        long unit = 0, cost = 0, output = 0;
        for (var e : recipe.inputs().entrySet()) {
            budget.check();
            var p = ports.get(e.getKey());
            cost = addExact(cost, e.getValue());
            if (owner == null || p.uses < owner.uses) {
                owner = p;
                unit = e.getValue();
            }
        }
        // Group by a scarce input. Different per-run debits do not admit
        // one-for-one transfers within this neighborhood.
        if (owner.group == null) {
            owner.group = new Group(owner.uses, unit, negateExact(owner.demand));
            groups.add(owner.group);
        }
        var group = owner.group;
        if (group.debit != unit) return true;
        group.ids[group.size++] = cursor;
        for (var e : recipe.inputs().entrySet()) {
            budget.check();
            ports.get(e.getKey()).terms.add(new Term(group, cursor, -e.getValue()));
        }
        for (var e : recipe.executionOutputs().entrySet()) {
            budget.check();
            var p = ports.get(e.getKey());
            if (p == null) continue;
            p.terms.add(new Term(group, cursor, e.getValue()));
            output = addExact(output, e.getValue());
        }
        group.output = max(group.output, output);
        group.cost = min(group.cost, cost);
        if (++cursor == sources.size()) {
            if (groups.size() == sources.size()) return true;
            current = new long[sources.size()];
            tabu = new long[current.length];
            tenure = 1 + (int) sqrt(groups.size());
            cursor = 0;
            stage = Stage.START;
        }
        return false;
    }

    private void start() {
        var g = groups.get(cursor++);
        budget.wordOperations(g.size, g.size);
        for (int i = g.size - 1; i > 0; --i) {
            int j = dice.nextInt(i + 1);
            int t = g.ids[i];
            g.ids[i] = g.ids[j];
            g.ids[j] = t;
        }
        for (int i = 0; i < g.size; ++i)
            current[g.ids[i]] = g.lots / g.size + (i < g.lots % g.size ? 1 : 0);
        // Only for stopping this neighborhood: even choosing the greatest
        // output and lowest total debit separately cannot do better.
        required = subtractExact(required, multiplyExact(g.lots, g.output));
        unpaid = addExact(unpaid, multiplyExact(g.lots, g.cost));
        cheapest = min(cheapest, g.cost);
        if (cursor == groups.size()) {
            live = ports.values().iterator();
            stage = Stage.COMPILE;
        }
    }

    private boolean compile() {
        var p = live.next();
        Group touched = null;
        p.shortage = p.demand;
        budget.wordOperations(p.terms.size(), p.terms.size());
        for (var term : p.terms) {
            var g = term.group;
            if (g.count++ == 0) {
                g.low = g.high = term.rate;
                g.next = touched;
                touched = g;
            } else {
                g.low = min(g.low, term.rate);
                g.high = max(g.high, term.rate);
            }
            p.supply = max(p.supply, term.rate);
            p.shortage = subtractExact(p.shortage, multiplyExact(current[term.recipe], term.rate));
        }
        long gap = p.demand;
        for (var g = touched; g != null; g = g.next) {
            budget.check();
            if (g.count < g.size) {
                g.low = min(g.low, 0);
                g.high = max(g.high, 0);
            }
            g.count = 0;
            double span = subtractExact(g.high, g.low);
            if (g.lots > 0) p.weight += span * span;
            gap = subtractExact(gap, multiplyExact(g.lots, g.high));
        }
        if (p.terminal) {
            unpaid = addExact(unpaid, p.demand);
            floor = addExact(floor, max(0, gap));
        } else {
            // Even crediting the best alternative independently in every
            // group, one additional firing cannot cover this product.
            if (gap > p.supply) return true;
            required = addExact(required, p.demand);
        }
        if (p.weight > 0 || !p.terminal && gap > 0) {
            if (!reserve(64L + 8L * current.length)) return true;
            budget.wordOperations(0, current.length);
            p.rate = new long[current.length];
            budget.wordOperations(0, p.terms.size());
            for (var term : p.terms) p.rate[term.recipe] = term.rate;
            if (p.weight > 0) {
                p.weight = 1 / sqrt(p.weight);
                variable.add(p);
            } else fixed.add(p);
        } else if (p.terminal) fixedCost = addExact(fixedCost, max(0, gap));
        if (!live.hasNext()) {
            if (required > 0 || !fixed.isEmpty()) unpaid = addExact(unpaid, cheapest);
            floor = max(floor, unpaid);
            stage = Stage.RANK;
        }
        return false;
    }

    private Port fix;
    private int from, to, group, a, b, ties, covered;
    private Port deficit;
    private long price;
    private boolean relaxed;
    private double score, record = Double.POSITIVE_INFINITY;

    private void save(long invoice, int extra) {
        if (invoice >= bestPrice || extra >= 0 && current[extra] == Long.MAX_VALUE) return;
        budget.wordOperations(0, current.length);
        if (best == null) best = new long[current.length];
        System.arraycopy(current, 0, best, 0, current.length);
        if (extra >= 0) ++best[extra];
        bestPrice = invoice;
        stalled = 0;
    }

    // Draw one deficient port in proportion to the gap scaled by the
    // available rate spread. Transfers into it may worsen the total score.
    private boolean rank() {
        double mass = 0;
        price = fixedCost;
        boolean single = true;
        fix = null;
        unmet.clear();
        for (var p : fixed) {
            budget.check();
            unmet.add(p);
        }
        for (var p : variable) {
            budget.check();
            if (p.shortage <= 0) continue;
            if (p.terminal) price = addExact(price, p.shortage);
            else {
                unmet.add(p);
                single &= p.shortage <= p.supply;
            }
            double weight = p.weight * p.shortage;
            mass += weight;
            if (dice.nextDouble() * mass < weight) fix = p;
        }
        if (unmet.isEmpty()) save(price, -1);
        deficit = null;
        if (single && price < bestPrice) {
            budget.wordOperations(0, unmet.size());
            for (var p : unmet)
                if (deficit == null || p.terms.size() < deficit.terms.size()) deficit = p;
        }
        covered = 0;
        group = a = b = ties = 0;
        from = to = -1;
        score = Double.POSITIVE_INFINITY;
        relaxed = false;
        stage = Stage.SCAN;
        return bestPrice == floor;
    }

    // Test one additional firing against *every* outstanding production
    // requirement. Only the additional terminal debit enters the invoice.
    private void cover(int i) {
        for (var p : unmet) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (p.rate[i] < p.shortage) return;
        }
        long extra = 0;
        for (var e : sources.get(i).inputs().entrySet()) {
            budget.check();
            long gap = min(0, ports.get(e.getKey()).shortage);
            extra = addExact(extra, max(0, addExact(gap, e.getValue())));
        }
        save(addExact(price, extra), i);
    }

    private void offer(int u, int v) {
        if (u == v || !relaxed && (fix.rate[u] >= fix.rate[v] || tabu[v] > iteration)) return;
        // All contributions are nonnegative. A partial score can already
        // exclude this proposal from the current ranking, never from stock.
        double value = 0;
        int visited = 0;
        for (var p : variable) {
            ++visited;
            long gap = addExact(p.shortage, subtractExact(p.rate[u], p.rate[v]));
            if (gap > 0) value += gap * (double) gap * p.weight;
            if (value > score) break;
        }
        budget.wordOperations(visited, 0);
        int c = Double.compare(value, score);
        if (c < 0 || c == 0 && dice.nextInt(++ties) == 0) {
            if (c < 0) ties = 1;
            score = value;
            from = u;
            to = v;
        }
    }

    // Along the winning transfer let d be a port's shortage and g its
    // per-firing gain. max(0, d - t*g)^2 <= (max(0, d) - t*g)^2 for t >= 0.
    // Minimize the sum of these weighted quadratics to propose a batch.
    // Keep the unit move on ties, overflow or an unhelpful step. Neither
    // scores nor floating-point rounding authorize a withdrawal.
    private long transferSize() {
        if (current[from] <= 1) return 1;
        budget.wordOperations(variable.size(), 0);
        double numerator = 0, denominator = 0;
        for (var p : variable) {
            double gain = -(double) subtractExact(p.rate[from], p.rate[to]);
            numerator += gain * max(p.shortage, 0) * p.weight;
            denominator += gain * gain * p.weight;
        }
        if (denominator == 0) return 1;
        long step = min(current[from], max(1L, round(numerator / denominator)));
        if (step == 1) return 1;
        budget.wordOperations(variable.size(), 0);
        try {
            double value = 0;
            for (var p : variable) {
                long gap = addExact(p.shortage, multiplyExact(step, subtractExact(p.rate[from], p.rate[to])));
                if (gap > 0) value += gap * (double) gap * p.weight;
                if (value >= score) return 1;
            }
            score = value;
            return step;
        } catch (ArithmeticException outsideWordRange) {
            return 1;
        }
    }

    private boolean scan() {
        if (deficit != null && covered < deficit.terms.size()) {
            var term = deficit.terms.get(covered++);
            if (term.rate >= deficit.shortage) cover(term.recipe);
            return bestPrice == floor;
        }
        if (fix == null || stalled >= variable.size() + (bestPrice > 1 ? groups.size() : tenure)) return true;
        if (group < groups.size()) {
            var g = groups.get(group);
            int u = g.ids[a];
            if (current[u] > 0 && (relaxed || fix.rate[u] < fix.supply)) {
                int next = b + min(g.size - b, max(1, SCORE_BLOCK / variable.size()));
                budget.wordOperations(0, next - b);
                while (b < next) offer(u, g.ids[b++]);
                if (b < g.size) return false;
            }
            b = 0;
            if (++a == g.size) {
                a = 0;
                group++;
            }
            return false;
        }
        if (from < 0) {
            if (relaxed) return true;
            relaxed = true;
            group = 0;
            return false;
        }
        long step = transferSize();
        if (score < record) {
            record = score;
            stalled = 0;
        } else stalled++;
        budget.wordOperations(variable.size(), 0);
        current[from] -= step;
        current[to] += step;
        for (var p : variable)
            p.shortage = addExact(p.shortage, multiplyExact(step, subtractExact(p.rate[from], p.rate[to])));
        tabu[from] = ++iteration + dice.nextInt(tenure + 1);
        stage = Stage.RANK;
        return false;
    }

    boolean paid() { return bestPrice != 0; }

    boolean step() {
        budget.check();
        try {
            return switch (stage) {
                case LOAD -> load();
                case GROUP -> group();
                case START -> { start(); yield false; }
                case COMPILE -> compile();
                case RANK -> rank();
                case SCAN -> scan();
            };
        } catch (ArithmeticException outsideWordRange) {
            return true;
        }
    }

    @Override public void close() {
        budget.release(held);
        held = 0;
    }
}
