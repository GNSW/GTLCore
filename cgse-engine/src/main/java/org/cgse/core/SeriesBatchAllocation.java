// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * A single-output DAG can be solved by pooling all downstream demands
 * before rounding the quantities of each producer. At a choice, contract
 * private chains of divisible unary conversions up to the first shared
 * input. Free lots in the private chains have no other consumers. Every
 * remaining alternative can then be priced in units of that same feed.
 *
 * For a fixed demand the minimum feed is necessary for every feasible
 * plan. Since all upstream batch requirements are monotone in that feed,
 * induction in reverse dependency order gives simultaneous minima at
 * the raw inputs. This argument needs the entire producer domain. A
 * private, fully exchangeable return pool can be collapsed to a leaf
 * before this pass. Direct choices drawing several raw materials can
 * instead attain separate mandatory debit bounds (TerminalBlend).
 * Other cycles, co-products, unmatched arms or incomplete minima end
 * the exact trial. A co-product shipment may still yield a stock plan
 * or a terminal bill. Neither heuristic can certify a minimum.
 */
final class SeriesBatchAllocation<K> implements AutoCloseable {
    private enum Phase { DISCOVER, SHIP, ROUTE, PACK, RETURNS, ROOTS, SORT, CONTRACT, DEMAND, BLEND, TAKE, PRICE, MIX, EMIT, REFUND, VERIFY }
    private record Lot<K>(K input, BigInteger cost, BigInteger output, BigInteger runs, BigInteger free) {}

    private final class Node {
        final K key;
        final List<GraphRecipe<K>> sources = new ArrayList<>();
        int incoming, consumers;
        BigInteger required = ZERO;
        Lot<K> conversion;
        ReturnedBatchPool<K> pool;

        Node(K key) { this.key = key; }
    }

    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final boolean force, preserve;
    private final PlanningBudget budget;
    private final long start, allowance, compileAllowance;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final Map<K, Node> nodes = new LinkedHashMap<>();
    private final ArrayDeque<Node> pending = new ArrayDeque<>();
    private final ArrayList<Node> order = new ArrayList<>();
    private final ArrayList<PlanStep> batches = new ArrayList<>();
    private final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();
    private final Map<K, BigInteger> shortfall = new LinkedHashMap<>();
    private final Map<K, ReturnedBatchPool<K>> pools = new LinkedHashMap<>();
    private Iterator<ReturnedBatchPool<K>> channels;
    private ReturnedBatchPool<K> channel;
    private Phase phase = Phase.DISCOVER;
    private Iterator<Node> roots;
    private int index, at, groups;
    private Node current;
    private List<Lot<K>> options;
    private BigInteger need;
    private RefillBatchCounts<K> pair;
    private BatchCoverSearch cover;
    private AllocationSearch.Candidate<K> assembly;
    private GraphPlan<K> result;
    private long memory;
    private boolean done, intermediate, severalInputs, minimum;
    private TerminalBlend<K> blend;
    private Shipment shipment;
    private ShipmentRouting<K> routing;
    private int nextLoad;
    private boolean deferred, routed, claimed;
    private boolean preview;

    void allowBill() { preview = true; }

    long takeWitnessBytes() {
        // The direct path already holds a reservation per node, input,
        // producer and emitted batch. Transfer the actual plan share only.
        if (claimed) throw new IllegalStateException("Direct bill already transferred");
        long bytes = assembly.witnessBytes();
        if (bytes > memory) throw new IllegalStateException("Unfunded direct bill");
        claimed = true;
        memory -= bytes;
        return bytes;
    }

    boolean directBill() {
        return !claimed && (blend != null || routed) && !minimum && assembly != null && assembly.terminalDeficits() &&
                assembly.checkedBill(result, compiler, stock, external);
    }

    SeriesBatchAllocation(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                          Map<K, Long> seeds, Set<K> external, boolean force, boolean preserve,
                          PlanningBudget budget, long start) {
        this.compiler = compiler;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.seeds = seeds;
        this.external = external;
        this.force = force;
        this.preserve = preserve;
        this.budget = budget;
        this.start = start;
        allowance = budget.remainingWork() / 8;
        compileAllowance = budget.remainingCompilationWork() / 8;
    }

    private boolean reserve(long bytes) {
        boolean acquired = shipment == null && !routed ? budget.tryReserve(bytes) : budget.tryReserveSpare(bytes);
        if (!acquired) {
            done = true;
            return false;
        }
        memory += bytes;
        return true;
    }

    private Node node(K key) {
        var n = nodes.get(key);
        if (n == null) {
            if (!reserve(448)) return null;
            n = new Node(key);
            nodes.put(key, n);
            pending.add(n);
        }
        return n;
    }

    boolean step() {
        if (done) return true;
        try (var turn = service.enter(budget)) {
            return advance();
        }
    }

    private boolean advance() {
        budget.checkpoint();
        if (memory == 0) {
            if (!reserve(1024)) return true;
            var root = node(target);
            if (root == null || external.contains(target)) return done = true;
            root.required = BigInteger.valueOf(amount);
            for (var seed : seeds.entrySet()) {
                budget.compilationCheck();
                var item = node(seed.getKey());
                if (item == null) return true;
                item.required = item.required.add(BigInteger.valueOf(seed.getValue()));
            }
        }
        // The scout allowance is for finding counts. Once the complete word
        // exists, finish normal physical validation under the shared budget.
        if (phase != Phase.VERIFY && phase != Phase.PACK && phase != Phase.ROUTE &&
                (service.search() >= allowance || service.compilation() >= compileAllowance)) return done = true;
        switch (phase) {
            case DISCOVER -> discover();
            case SHIP -> shipment.step();
            case ROUTE -> {
                if (!routing.step(allowance - service.search())) return false;
                if (routing.best == null || !preview && routing.paid()) {
                    routing.close();
                    routing = null;
                    if (!deferred && shipment != null) startShipment();
                    else done = true;
                    return done;
                }
                routed = true;
                batches.clear(); bindings.clear();
                emit(routing.sink, routing.lots);
                phase = Phase.PACK;
            }
            case PACK -> {
                long count = routing.best[nextLoad];
                if (count > 0) emit(routing.sources.get(nextLoad), BigInteger.valueOf(count));
                if (++nextLoad == routing.best.length && !done) {
                    routing.close();
                    routing = null;
                    verify();
                }
            }
            case RETURNS -> validateReturns();
            case ROOTS -> {
                if (roots.hasNext()) {
                    budget.compilationCheck();
                    var n = roots.next();
                    if (n.incoming == 0) pending.add(n);
                    n.consumers = n.incoming;
                } else phase = Phase.SORT;
            }
            case SORT -> sort();
            case CONTRACT -> {
                if (index == 0) phase = Phase.DEMAND;
                else {
                    budget.compilationCheck();
                    var n = order.get(--index);
                    if (n.pool == null && n.consumers == 1 && n.sources.size() == 1 && n.required.signum() == 0)
                        n.conversion = lot(n, n.sources.get(0));
                }
            }
            case DEMAND -> demand();
            case BLEND -> {
                if (!blend.step()) return false;
                if (!blend.matched()) return done = true;
                phase = Phase.TAKE;
            }
            case TAKE -> {
                emit(current.sources.get(at), BigInteger.valueOf(blend.runs(at)));
                if (++at == current.sources.size()) {
                    groups++;
                    verify();
                }
            }
            case PRICE -> price();
            case MIX -> {
                if (pair != null) {
                    if (!pair.step()) return false;
                    if (pair.firstCount() == null) return done = true;
                } else {
                    budget.check();
                    if (!cover.step()) return false;
                    if (!cover.complete()) return done = true;
                }
                at = 0;
                phase = Phase.EMIT;
            }
            case EMIT -> {
                var option = options.get(at);
                BigInteger count = pair != null ? (at == 0 ? pair.firstCount() : pair.secondCount()) :
                        cover != null ? cover.count(at) : ZERO;
                emit(current.sources.get(at), count.multiply(option.runs()).add(option.free()));
                if (++at == options.size()) {
                    if (cover != null) cover.close();
                    cover = null;
                    pair = null;
                    options = null;
                    groups++;
                    phase = Phase.DEMAND;
                }
            }
            case REFUND -> {
                budget.check();
                if (channel == null && channels.hasNext()) channel = channels.next();
                if (channel == null) verify();
                else if (channel.emit(stock, batches, bindings, shortfall, budget)) channel = null;
            }
            case VERIFY -> {
                if (!assembly.step()) return false;
                var plan = assembly.plan;
                // Admission may hit the deadline. Expose nothing to the
                // interrupt handler until the whole bill is transferable.
                minimum = shipment == null && !routed && exactShortfall(plan);
                if (!minimum && (routed || blend != null) && PlanRetention.preview(plan)) {
                    if (routed && !assembly.terminalDeficits()) return done = true;
                    long needed = assembly.witnessBytes() - memory;
                    if (needed > 0 && !reserve(needed)) return done = true;
                }
                result = plan;
                budget.note("series_batches", "groups=" + groups + "; original_batches=" + batches.size());
                done = true;
            }
        }
        return done;
    }

    private void discover() {
        if (current == null) {
            current = pending.poll();
            if (current == null) {
                if (nodes.get(target).incoming != 0) { done = true; return; }
                if (pools.isEmpty()) {
                    roots = nodes.values().iterator();
                    phase = Phase.ROOTS;
                } else {
                    channels = pools.values().iterator();
                    phase = Phase.RETURNS;
                }
                return;
            }
            at = 0;
        }
        var sources = compiler.producers(current.key);
        if (external.contains(current.key) || at == sources.size()) {
            current = null;
            return;
        }
        if (!target.equals(current.key)) intermediate = true;
        var recipe = sources.get(at++);
        if (recipe.inputs().size() > 1) severalInputs = true;
        budget.compilationCheck();
        if (recipe.outputs().size() == 2 && recipe.inputs().size() == 1 && sources.size() == 1 &&
                compiler.mode() == GraphMode.FULL) {
            if (!reserve(1024)) return;
            var key = recipe.inputs().keySet().iterator().next();
            var pool = pools.get(key);
            if (pool == null) {
                pool = ReturnedBatchPool.open(compiler, key, external);
                if (pool == null) {
                    if (!tryShipment()) done = true;
                    return;
                }
                pools.put(key, pool);
            }
            if (pool.key().equals(current.key) || !pool.accepts(recipe)) { done = true; return; }
            current.pool = pool;
            current.sources.add(recipe);
            return;
        }
        if (recipe.outputs().size() != 1) {
            if (!tryShipment()) done = true;
            return;
        }
        if (!recipe.configurationInputs().isEmpty() ||
                !reserve(192L + 128L * recipe.inputs().size())) { done = true; return; }
        current.sources.add(recipe);
        for (var input : recipe.inputs().keySet()) {
            budget.compilationCheck();
            var n = node(input);
            if (n == null) return;
            n.incoming++;
        }
    }

    // A coproduct invalidates the series floor. Before declining, try
    // funding this assembly from available raw debits. The attempt has
    // no proof authority, including when a port lacks a supported source.
    private boolean tryShipment() {
        if (!external.isEmpty() || !pools.isEmpty()) return false;
        var heads = compiler.producers(target);
        if (heads.size() != 1) return false;
        var sink = heads.get(0);
        if (sink.inputs().size() < 2 || !sink.inputs().containsKey(current.key) ||
                sink.outputs().size() != 1 || sink.hasInputReturns() ||
                !sink.configurationInputs().isEmpty() || !sink.reusableInputs().isEmpty()) return false;
        var units = BigInteger.valueOf(amount);
        if (!force) {
            var held = PlanningInventory.exactAmount(stock, target);
            if (held.compareTo(units) >= 0) return false;
            units = units.subtract(held);
        }
        budget.check();
        var lots = CheckedAmounts.ceilDiv(units, BigInteger.valueOf(sink.outputs().get(target)));
        long bytes = 512L + 240L * sink.inputs().size();
        boolean choice = false;
        for (K key : sink.inputs().keySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            choice |= compiler.producers(key).size() > 1;
            bytes += wideBytes(key);
        }
        if (!choice || !budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        if (!seeds.isEmpty()) return route(sink, lots);
        shipment = new Shipment(sink, lots);
        // Most constrained port first. When even it has more suppliers
        // than open ports, avoid repeating the wide scan per withdrawal.
        if (shipment.open > 0 && compiler.producers(shipment.ports.get(0)).size() > shipment.open &&
                route(sink, lots)) {
            shipment.triedRouting = true;
            return true;
        }
        startShipment();
        return true;
    }

    private void startShipment() {
        // All upstream operations consume raw inputs. Reversing them
        // during assembly preserves every physical prefix.
        // A route that could not price this model may return to the
        // partially funded shipment. Its assembly was already recorded.
        if (batches.isEmpty()) emit(shipment.sink, shipment.lots);
        if (done) return;
        if (shipment.open == 0) verify();
        else phase = Phase.SHIP;
    }

    private boolean route(GraphRecipe<K> sink, BigInteger lots) {
        if (!budget.tryReserveSpare(2048)) return false;
        routing = new ShipmentRouting<>(compiler, budget, stock, seeds, sink, lots, 2048);
        phase = Phase.ROUTE;
        return true;
    }

    private long wideBytes(K key) {
        var count = PlanningInventory.exactAmount(stock, key);
        return count.bitLength() <= 63 ? 0 : (count.bitLength() + 7L) / 8;
    }

    private final class Shipment {
        final GraphRecipe<K> sink;
        final BigInteger lots;
        final Map<K, BigInteger> balance = new LinkedHashMap<>();
        final List<K> ports = new ArrayList<>();
        int port, next, open;
        boolean triedRouting;
        boolean allocatingRequired = true, paired, rawOnly = true;
        BigInteger largest, others = BigInteger.ZERO;
        GraphRecipe<K> best;
        double score;

        Shipment(GraphRecipe<K> sink, BigInteger lots) {
            this.sink = sink;
            this.lots = lots;
            for (var entry : sink.inputs().entrySet()) {
                K key = entry.getKey();
                var held = PlanningInventory.exactAmount(stock, key);
                if (held.signum() > 0 && !compiler.producers(key).isEmpty()) rawOnly = false;
                budget.operation(PlanningBudget.Operation.INTEGER, 128);
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(held.bitLength(), 128));
                // Reserve every terminal input once, including any raw
                // feed that will also be delivered without processing.
                var left = held.subtract(lots.multiply(BigInteger.valueOf(entry.getValue())));
                balance.put(key, left);
                if (left.signum() < 0) ports.add(key);
            }
            open = ports.size();
            ports.sort((a, b) -> {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                return Integer.compare(compiler.producers(a).size(), compiler.producers(b).size());
            });
        }

        BigInteger funds(K raw) {
            var left = balance.get(raw);
            return left == null ? PlanningInventory.exactAmount(stock, raw) : left;
        }

        // Credit each eligible source its entire feed, even if several
        // compete for it. Only the deficit beyond all the other credits
        // requires a particular source. If any source is indispensable,
        // the largest is one of them. This is local to this stock trial.
        void credit(GraphRecipe<K> source, long cost, BigInteger held, K part, BigInteger gap) {
            budget.operations(PlanningBudget.Operation.INTEGER, Math.max(held.bitLength() + 63, gap.bitLength()), 3);
            var capacity = held.divide(BigInteger.valueOf(cost))
                    .multiply(BigInteger.valueOf(source.outputs().get(part))).min(gap);
            if (largest == null || capacity.compareTo(largest) > 0) {
                if (largest != null) others = others.add(largest);
                largest = capacity;
                best = source;
            } else others = others.add(capacity);
        }

        void step() {
            budget.check();
            if (port >= ports.size()) {
                // Resolve the remaining choices together before committing
                // any ambiguous batch. Keep the greedy scan for models
                // outside the routing domain.
                allocatingRequired = false;
                port = 0;
                if (!triedRouting && route(sink, lots)) {
                    triedRouting = true;
                    return;
                }
            }
            K part = ports.get(port);
            var gap = balance.get(part).negate();
            if (gap.signum() <= 0) {
                port++;
                return;
            }
            var sources = compiler.producers(part);
            if (next < sources.size()) {
                var candidate = sources.get(next++);
                if (candidate.inputs().size() != 1 || !candidate.configurationInputs().isEmpty() ||
                        !candidate.reusableInputs().isEmpty()) {
                    rawOnly = false;
                    return;
                }
                var raw = candidate.inputs().entrySet().iterator().next();
                if (!compiler.producers(raw.getKey()).isEmpty()) {
                    rawOnly = false;
                    return;
                }
                if (candidate.hasInputReturns()) rawOnly = false;
                var held = funds(raw.getKey());
                if (held.compareTo(BigInteger.valueOf(raw.getValue())) < 0) return;
                if (allocatingRequired) {
                    if (best != null && sources.size() == 2 && best.inputs().equals(candidate.inputs())) paired = true;
                    credit(candidate, raw.getValue(), held, part, gap);
                    if (others.compareTo(gap) >= 0) next = sources.size();
                    return;
                }
                // Rank primary coverage and useful co-products relative
                // to the share of the raw feed used. Only ranking rounds.
                budget.check();
                double credit = Math.min(1.0, candidate.outputs().get(part) / gap.doubleValue());
                if (sources.size() > 1) for (var output : candidate.outputs().entrySet()) {
                    budget.operations(PlanningBudget.Operation.SCAN, 0, 2);
                    var key = output.getKey();
                    var left = balance.get(key);
                    if (left == null || left.signum() >= 0 || key.equals(part)) continue;
                    budget.check();
                    double wanted = sink.inputs().get(key) * lots.doubleValue();
                    budget.check();
                    credit += -left.doubleValue() / wanted * Math.min(1.0, output.getValue() / wanted);
                }
                budget.check();
                credit *= held.doubleValue() / raw.getValue();
                if (best == null || credit > score) {
                    best = candidate;
                    score = credit;
                }
                return;
            }
            if (allocatingRequired) {
                gap = gap.subtract(others);
                largest = null;
                others = BigInteger.ZERO;
                if (gap.signum() <= 0 || best == null) {
                    next = 0;
                    best = null;
                    port++;
                    return;
                }
            }
            if (best == null) {
                deferred = true;
                done = triedRouting || !route(sink, lots);
                return;
            }
            var raw = best.inputs().entrySet().iterator().next();
            if (!balance.containsKey(raw.getKey()) && !reserve(208L + wideBytes(raw.getKey()))) return;
            var held = funds(raw.getKey());
            var unit = BigInteger.valueOf(raw.getValue());
            budget.operation(PlanningBudget.Operation.INTEGER, held.bitLength());
            var paid = held.divide(unit);
            budget.operation(PlanningBudget.Operation.INTEGER, gap.bitLength());
            var runs = paid.min(CheckedAmounts.ceilDiv(gap, BigInteger.valueOf(best.outputs().get(part))));
            budget.operation(PlanningBudget.Operation.INTEGER, runs.bitLength() + 63);
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(held.bitLength(), 128));
            balance.put(raw.getKey(), held.subtract(runs.multiply(unit)));
            for (var output : best.outputs().entrySet()) {
                budget.check();
                K key = output.getKey();
                var left = balance.get(key);
                if (left == null || left.signum() >= 0) continue;
                budget.operation(PlanningBudget.Operation.INTEGER, runs.bitLength() + 63);
                var made = runs.multiply(BigInteger.valueOf(output.getValue()));
                budget.operation(PlanningBudget.Operation.INTEGER, Math.max(left.bitLength(), made.bitLength()));
                var after = left.add(made);
                balance.put(key, after);
                if (after.signum() >= 0) open--;
            }
            emit(best, runs);
            next = 0;
            best = null;
            if (!done && open == 0) verify();
        }
    }

    private void validateReturns() {
        budget.compilationCheck();
        if (channel == null) {
            if (!channels.hasNext()) {
                roots = nodes.values().iterator();
                phase = Phase.ROOTS;
                return;
            }
            channel = channels.next();
            if (!channel.privateToPool(nodes)) { done = true; return; }
            at = 0;
        }
        var suppliers = compiler.producers(channel.key());
        if (at == suppliers.size()) channel = null;
        else if (!channel.accepts(suppliers.get(at++))) done = true;
    }

    private void sort() {
        if (current == null) {
            current = pending.poll();
            if (current == null) {
                if (order.size() != nodes.size()) { done = true; return; }
                index = order.size();
                phase = Phase.CONTRACT;
                return;
            }
            order.add(current);
            if (current.pool != null) { current = null; return; }
            at = 0;
        }
        if (at < current.sources.size()) {
            for (var key : current.sources.get(at++).inputs().keySet()) {
                budget.compilationCheck();
                var input = nodes.get(key);
                if (--input.incoming == 0) pending.add(input);
            }
        }
        if (at == current.sources.size()) current = null;
    }

    private void demand() {
        if (index == order.size()) {
            if (pools.isEmpty()) {
                if (groups == 0) done = true;
                else verify();
            } else {
                channels = pools.values().iterator();
                phase = Phase.REFUND;
            }
            return;
        }
        budget.check();
        current = order.get(index++);
        need = current.required.subtract(PlanningInventory.exactAmount(stock, current.key));
        if (force && current.key.equals(target)) need = need.max(BigInteger.valueOf(amount));
        if (need.signum() <= 0) return;
        if (current.sources.isEmpty()) {
            if (!external.contains(current.key)) shortfall.put(current.key, need);
        } else if (current.sources.size() == 1) {
            var r = current.sources.get(0);
            emit(r, CheckedAmounts.ceilDiv(need, BigInteger.valueOf(r.outputs().get(current.key))));
        } else if (!intermediate && severalInputs && target.equals(current.key) && force && pools.isEmpty() &&
                seeds.isEmpty() && external.isEmpty() && !PlanningInventory.hasWideAmounts(stock) &&
                compiler.mode() == GraphMode.FULL && compiler.catalog() == compiler.verificationCatalog()) {
            if (!reserve(1024L + 128L * nodes.size() + 416L * current.sources.size())) return;
            blend = new TerminalBlend<>(target, amount, stock, current.sources, shortfall,
                    k -> nodes.get(k).consumers, this::reserve, budget);
            at = 0;
            if (preview) blend.allowBill();
            phase = Phase.BLEND;
        } else {
            options = new ArrayList<>(current.sources.size());
            at = 0;
            phase = Phase.PRICE;
        }
    }

    private void verify() {
        Collections.reverse(batches);
        assembly = new AllocationSearch.Candidate<>(new PlanStep.Sequence(batches), bindings, target, amount,
                stock, seeds, external, preserve, force, routed ? preview : shipment == null, budget, start, compiler.mode())
                .startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() :
                        compiler.catalog(), Set.of());
        phase = Phase.VERIFY;
    }

    private void price() {
        budget.check();
        var recipe = current.sources.get(at++);
        var option = lot(current, recipe);
        if (option == null || !options.isEmpty() && !option.input().equals(options.get(0).input())) {
            done = true;
            return;
        }
        if (option.free().signum() > 0) {
            var yield = BigInteger.valueOf(recipe.outputs().get(current.key));
            var use = option.free().min(CheckedAmounts.ceilDiv(need, yield));
            need = need.subtract(use.multiply(yield));
            option = new Lot<>(option.input(), option.cost(), option.output(), option.runs(), use);
        }
        options.add(option);
        if (need.signum() <= 0) {
            at = 0;
            phase = Phase.EMIT;
        } else if (at == current.sources.size()) {
            at = 0;
            if (options.size() == 2) {
                var a = options.get(0);
                var b = options.get(1);
                pair = new RefillBatchCounts<>(a.output(), a.cost(), b.output(), b.cost(), need, budget);
            } else {
                if (!reserve(1024L * options.size())) return;
                cover = new BatchCoverSearch(need, budget, budget.availableBytes() / 4);
                for (var o : options) { budget.check(); cover.add(o.output(), o.cost()); }
            }
            phase = Phase.MIX;
        }
    }

    private Lot<K> lot(Node n, GraphRecipe<K> r) {
        if (r.inputs().size() != 1) return null;
        var input = r.inputs().entrySet().iterator().next();
        var linked = nodes.get(input.getKey()).conversion;
        var cost = BigInteger.valueOf(input.getValue());
        var output = BigInteger.valueOf(r.outputs().get(n.key));
        if (linked == null) return new Lot<>(input.getKey(), cost, output, ONE, ZERO);

        // After extracting free runs, a sub-lot remainder cannot discount
        // the first paid lot. Stop if divisibility does not guarantee this.
        budget.check();
        var unit = cost.gcd(linked.output());
        if (!unit.equals(cost) && !unit.equals(linked.output())) return null;
        var available = PlanningInventory.exactAmount(stock, input.getKey())
                .add(linked.free().multiply(linked.output().divide(linked.runs())));
        var free = available.divideAndRemainder(cost);
        if (free[1].compareTo(unit) >= 0) return null;
        var factor = linked.output().divide(unit);
        var price = linked.cost().multiply(cost.divide(unit));
        if (!reserve(192L + (price.bitLength() + (long) factor.bitLength() * 2 + free[0].bitLength()) / 8)) return null;
        return new Lot<>(linked.input(), price, output.multiply(factor), factor, free[0]);
    }

    private void emit(GraphRecipe<K> r, BigInteger count) {
        if (count.signum() <= 0 || done) return;
        budget.check();
        if (!reserve(384L + count.bitLength())) return;
        if (current.pool != null) {
            if (reserve(672)) current.pool.add(r, count, budget);
            return;
        }
        batches.add(PlanStep.batch(r.id(), count));
        bindings.put(r.id(), r);
        // The terminal sweep has already debited the original raw inputs.
        // Physical assembly independently checks its bill against the floor.
        if (blend != null || shipment != null || routed) return;
        for (var input : r.inputs().entrySet()) {
            budget.check();
            var n = nodes.get(input.getKey());
            n.required = n.required.add(count.multiply(BigInteger.valueOf(input.getValue())));
        }
    }

    GraphPlan<K> result() { return result; }

    boolean deferredRouting() {
        // A shared two-way debit can use the joint balance trial even
        // before the greedy scan has spent either side.
        return phase == Phase.ROUTE && (deferred || shipment != null && shipment.paired);
    }

    // Each earlier withdrawal is unavoidable under the same stock.
    // Given those withdrawals, even spending all the residual feed on
    // *each* alternative needs at least the lots charged by credit().
    // With only raw debits and no reserves, no funded shipment can
    // reduce a debit without increasing another. This says nothing
    // about another objective, an invoice, or a failed search.
    boolean mandatoryDebits() {
        return !routed && shipment != null && shipment.rawOnly && shipment.allocatingRequired &&
                result != null && result.feasible() && result.missingExact().isEmpty() && result.seeds().isEmpty() &&
                seeds.isEmpty() && (force || PlanningInventory.exactAmount(stock, target).signum() == 0);
    }

    boolean packing() { return blend != null && blend.packing(); }
    boolean hasReturns() { return !pools.isEmpty(); }

    AllocationSearch.Candidate<K> assembly() { return assembly; }
    boolean minimumShortfall() { return minimum; }
    private boolean exactShortfall(GraphPlan<K> result) {
        return result != null && (blend == null || !blend.conditional()) && !shortfall.isEmpty() && seeds.isEmpty() && external.isEmpty() &&
                (!force || PlanningInventory.exactAmount(stock, target).signum() == 0) &&
                shortfall.equals(result.missingExact());
    }

    @Override public void close() {
        if (cover != null) { cover.close(); cover = null; }
        if (assembly != null) { assembly.close(); assembly = null; }
        if (routing != null) { routing.close(); routing = null; }
        budget.release(memory);
        memory = 0;
    }
}
