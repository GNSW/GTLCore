// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Positive-only startup certificate for a finite ancestor graph with choices.
 * As in SeedStartupGuard, a payable firing makes its net products unlimited.
 * Overestimate possible producers (including unused returns) but only enable
 * actual firings. A closed component without a certificate declines this word.
 */
final class CapturedStartupClosure<K> implements AutoCloseable {
    private final List<CapturedRecipe<K>> choices;
    private final List<GraphRecipe<K>> fixed;
    private final List<K> roots;
    private final GraphPlan<K> plan;
    private final SequenceSummary<K> summary;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final Map<K, List<Integer>> producers = new LinkedHashMap<>(), consumers = new LinkedHashMap<>();
    private final Deque<Integer> ready = new ArrayDeque<>();
    private final Set<Integer> queued = new HashSet<>();
    private Iterator<Integer> waking;
    private final Set<K> unlimited = new HashSet<>(), visited = new HashSet<>();
    private final Deque<K> supplied = new ArrayDeque<>(), pending = new ArrayDeque<>();
    private final Set<Integer> scanned = new HashSet<>();
    private Iterator<Integer> sources;
    private int cursor, root;
    private boolean accepted;
    private long memory;

    CapturedStartupClosure(List<CapturedRecipe<K>> choices, List<GraphRecipe<K>> fixed,
            List<K> roots, GraphPlan<K> plan, SequenceSummary<K> summary, Map<K, Long> stock,
            Set<K> external, PlanningBudget budget) {
        this.choices = choices;
        this.fixed = fixed;
        this.roots = roots;
        this.plan = plan;
        this.summary = summary;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
    }

    boolean step() {
        if (cursor < fixed.size() + choices.size()) {
            reserve(256);
            indexSource();
            queue(cursor++);
        } else if (waking != null) {
            if (waking.hasNext()) queue(waking.next());
            else waking = null;
        } else if (!supplied.isEmpty()) {
            waking = consumers.get(supplied.removeFirst()).iterator();
        } else if (!ready.isEmpty()) {
            int source = ready.removeFirst();
            queued.remove(source);
            if (source < fixed.size()) {
                var recipe = fixed.get(source);
                if (payable(recipe)) enable(recipe);
            } else try (var domain = choices.get(source - fixed.size()).domain(budget)) {
                var ordinal = domain.payable(this::capacity);
                if (ordinal != null) {
                    var firing = domain.resolve(ordinal);
                    enable(new GraphRecipe<>("startup", "startup", firing.slots(), firing.outputs()));
                }
            }
        } else {
            return checkRoot();
        }
        return false;
    }

    private void indexSource() {
        if (cursor < fixed.size()) {
            var recipe = fixed.get(cursor);
            for (var out : recipe.outputs().entrySet()) {
                budget.check();
                if (out.getValue() > recipe.inputs().getOrDefault(out.getKey(), 0L)) index(producers, out.getKey());
            }
            for (K input : recipe.inputs().keySet()) {
                budget.check();
                index(consumers, input);
            }
        } else {
            var recipe = choices.get(cursor - fixed.size());
            // For each key independently, maximize net output over a row.
            // A negative maximum requires every choice to consume that key.
            // Choosing a single best option for all copies is legal in both
            // mixed and indivisible slots. Different keys may attain their
            // maxima on incompatible choices, so this index cannot enable them.
            long scratch = 256L * recipe.structuralSize();
            budget.reserve(scratch);
            try {
                var net = new LinkedHashMap<K, BigInteger>();
                for (var out : recipe.outputs()) {
                    budget.check();
                    net.merge(out.what(), BigInteger.valueOf(out.amount()), BigInteger::add);
                }
                var returns = new HashSet<K>();
                for (var slot : recipe.inputs()) {
                    K common = slot.candidates().get(0).stack().what();
                    long minimum = Long.MAX_VALUE;
                    returns.clear();
                    for (var option : slot.candidates()) {
                        budget.check();
                        var stack = option.stack();
                        K key = stack.what();
                        index(consumers, key);
                        if (!key.equals(common) || option.reusable()) common = null;
                        minimum = Math.min(minimum, stack.amount() - (key.equals(option.remaining()) ? 1 : 0));
                        if (option.remaining() != null && (option.reusable() || !key.equals(option.remaining())))
                            returns.add(option.remaining());
                    }
                    var copies = BigInteger.valueOf(slot.multiplier());
                    if (common != null) net.merge(common, copies.multiply(BigInteger.valueOf(-minimum)), BigInteger::add);
                    for (K returned : returns) { budget.check(); net.merge(returned, copies, BigInteger::add); }
                }
                for (var out : net.entrySet()) {
                    budget.check();
                    if (out.getValue().signum() > 0) index(producers, out.getKey());
                }
            } finally {
                budget.release(scratch);
            }
        }
    }

    private void queue(int source) {
        if (queued.add(source)) ready.addLast(source);
    }

    private void index(Map<K, List<Integer>> edges, K key) {
        reserve(224);
        var list = edges.computeIfAbsent(key, ignored -> new ArrayList<>());
        if (list.isEmpty() || list.get(list.size() - 1) != cursor) list.add(cursor);
    }

    private BigInteger capacity(K key) {
        if (external.contains(key) || unlimited.contains(key) || !producers.containsKey(key)) return null;
        // A conditional word is tested against its actual initial funding.
        var left = PlanningInventory.exactAmount(stock, key).max(plan.initialExact().getOrDefault(key, BigInteger.ZERO))
                .add(summary.delta(key));
        return key.equals(plan.target()) ? left.subtract(BigInteger.valueOf(plan.amount())) : left;
    }

    private boolean payable(GraphRecipe<K> recipe) {
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            var have = capacity(input.getKey());
            if (have != null && have.compareTo(BigInteger.valueOf(input.getValue())) < 0) return false;
        }
        return true;
    }

    private void enable(GraphRecipe<K> recipe) {
        for (var out : recipe.outputs().entrySet()) {
            budget.check();
            K key = out.getKey();
            if (out.getValue() > recipe.inputs().getOrDefault(key, 0L) && unlimited.add(key) && consumers.containsKey(key))
                supplied.addLast(key);
        }
    }

    // A stalled root is still safe when no possible producer ancestry
    // consumes it, or its exact final stock covers every such firing.
    private boolean checkRoot() {
        if (root == roots.size()) { accepted = true; return true; }
        K key = roots.get(root);
        var have = capacity(key);
        if (have == null) { root++; return false; }
        if (sources == null) enqueue(key);
        if (sources != null && sources.hasNext()) {
            int index = sources.next();
            if (!scanned.add(index)) return false;
            if (index < fixed.size()) {
                var inputs = fixed.get(index).inputs();
                if (have.compareTo(BigInteger.valueOf(inputs.getOrDefault(key, 0L))) < 0) return true;
                for (K input : inputs.keySet()) { budget.check(); enqueue(input); }
            } else {
                BigInteger needed = BigInteger.ZERO;
                for (var slot : choices.get(index - fixed.size()).inputs()) {
                    long max = 0;
                    for (var option : slot.candidates()) {
                        budget.check();
                        var stack = option.stack();
                        enqueue(stack.what());
                        if (key.equals(stack.what())) max = Math.max(max, stack.amount());
                    }
                    needed = needed.add(BigInteger.valueOf(max).multiply(BigInteger.valueOf(slot.multiplier())));
                }
                if (have.compareTo(needed) < 0) return true;
            }
        } else if (!pending.isEmpty()) {
            sources = producers.get(pending.removeFirst()).iterator();
        } else {
            visited.clear(); scanned.clear(); sources = null; root++;
        }
        return false;
    }

    private void enqueue(K input) {
        if (producers.containsKey(input) && visited.add(input)) pending.addLast(input);
    }

    boolean accepted() { return accepted; }

    private void reserve(long bytes) {
        budget.reserve(bytes);
        memory += bytes;
    }

    @Override public void close() {
        producers.clear(); consumers.clear(); unlimited.clear(); pending.clear(); visited.clear(); scanned.clear();
        supplied.clear(); queued.clear(); ready.clear(); sources = null; waking = null;
        budget.release(memory); memory = 0;
    }
}
