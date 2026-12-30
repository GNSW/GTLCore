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
 * before this pass. Other cycles, co-products, unmatched arms or incomplete
 * minima end the trial. Only original recipes go to physical replay.
 */
final class SeriesBatchAllocation<K> implements AutoCloseable {
    private enum Phase { DISCOVER, RETURNS, ROOTS, SORT, CONTRACT, DEMAND, PRICE, MIX, EMIT, REFUND, VERIFY }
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
    private final long start, searchStart, allowance, compileStart, compileAllowance;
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
    private boolean done;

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
        searchStart = budget.threadSearchWork();
        compileStart = budget.compilationWork();
        allowance = budget.remainingWork() / 8;
        compileAllowance = budget.remainingCompilationWork() / 8;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) {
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
        if (phase != Phase.VERIFY && (budget.threadSearchWork() - searchStart >= allowance ||
                budget.compilationWork() - compileStart >= compileAllowance)) return done = true;
        switch (phase) {
            case DISCOVER -> discover();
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
                result = assembly.plan;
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
        var recipe = sources.get(at++);
        budget.compilationCheck();
        if (recipe.outputs().size() == 2 && recipe.inputs().size() == 1 && sources.size() == 1 &&
                compiler.mode() == GraphMode.FULL && budget.nextEnabled()) {
            if (!reserve(1024)) return;
            var key = recipe.inputs().keySet().iterator().next();
            var pool = pools.get(key);
            if (pool == null) {
                pool = ReturnedBatchPool.open(compiler, key, external);
                if (pool == null) { done = true; return; }
                pools.put(key, pool);
            }
            if (pool.key().equals(current.key) || !pool.accepts(recipe)) { done = true; return; }
            current.pool = pool;
            current.sources.add(recipe);
            return;
        }
        if (recipe.outputs().size() != 1 || !recipe.configurationInputs().isEmpty() ||
                !reserve(192L + 128L * recipe.inputs().size())) { done = true; return; }
        current.sources.add(recipe);
        for (var input : recipe.inputs().keySet()) {
            budget.compilationCheck();
            var n = node(input);
            if (n == null) return;
            n.incoming++;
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
        } else {
            options = new ArrayList<>(current.sources.size());
            at = 0;
            phase = Phase.PRICE;
        }
    }

    private void verify() {
        Collections.reverse(batches);
        assembly = new AllocationSearch.Candidate<>(new PlanStep.Sequence(batches), bindings, target, amount,
                stock, seeds, external, preserve, force, true, budget, start, compiler.mode())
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
        for (var input : r.inputs().entrySet()) {
            budget.check();
            var n = nodes.get(input.getKey());
            n.required = n.required.add(count.multiply(BigInteger.valueOf(input.getValue())));
        }
    }

    GraphPlan<K> result() { return result; }

    boolean hasReturns() { return !pools.isEmpty(); }

    boolean minimumShortfall() {
        return result != null && !shortfall.isEmpty() && seeds.isEmpty() && external.isEmpty() &&
                (!force || PlanningInventory.exactAmount(stock, target).signum() == 0) &&
                shortfall.equals(result.missingExact());
    }

    @Override public void close() {
        if (cover != null) { cover.close(); cover = null; }
        if (assembly != null) { assembly.close(); assembly = null; }
        budget.release(memory);
        memory = 0;
    }
}
