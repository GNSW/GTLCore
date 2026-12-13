// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Exact counts on a single-source dependency DAG, with substitution at
 * the leaves. Count every consumer before rounding a shared producer.
 * Cycles, optional producers and stateful choices stay in ordinary search.
 */
final class CapturedTerminalMatching<K> implements AutoCloseable {
    private final class Source {
        final int index;
        final CapturedRecipe<K> recipe;
        final CapturedRecipeDomain<K> domain;
        final CapturedRecipe.Amount<K> output;
        final List<Row> rows = new ArrayList<>();
        int consumers;
        BigInteger firings;

        Source(int index, CapturedRecipe<K> recipe, CapturedRecipeDomain<K> domain) {
            this.index = index;
            this.recipe = recipe;
            this.domain = domain;
            output = recipe.outputs().get(0);
        }
    }

    private final class Row {
        final List<K> choices;
        final BigInteger size, copies;
        final Map<K, BigInteger> assigned = new LinkedHashMap<>();

        Row(List<K> choices, long unit, long multiplier, boolean mixed) {
            this.choices = choices;
            size = BigInteger.valueOf(mixed ? unit : unit * multiplier);
            copies = BigInteger.valueOf(mixed ? multiplier : 1);
        }
    }

    private final Map<K, Long> stock, seeds;
    private final Map<K, List<Integer>> producers;
    private final Set<K> external;
    private final K target;
    private final long amount;
    private final boolean force;
    private final GraphMode mode;
    private final PlanningBudget budget;
    private final Map<K, BigInteger> left = new LinkedHashMap<>();
    private final Map<K, BigInteger> missing = new LinkedHashMap<>();
    private final Map<K, Source> byOutput = new HashMap<>();
    private final List<Source> sources = new ArrayList<>();
    private final ArrayDeque<Source> ready = new ArrayDeque<>();
    private final List<CapturedFlowAllocation.Variant> variants = new ArrayList<>();
    private final CapturedStackMatching<K> matching;
    private final long started, allowance;
    private int scanning, counted, restoring;
    private boolean initialized, matched;
    private CapturedAllocationRecovery<K> recovery;
    private long reserved, bindingBytes, peakScratch;
    private String declined;

    CapturedTerminalMatching(Map<K, Long> stock, Map<K, Long> seeds, Map<K, List<Integer>> producers,
                             Set<K> external, K target, long amount, boolean force, GraphMode mode, PlanningBudget budget) {
        this.stock = stock;
        this.seeds = seeds;
        this.producers = producers;
        this.external = external;
        this.target = target;
        this.amount = amount;
        this.force = force;
        this.mode = mode;
        this.budget = budget;
        matching = new CapturedStackMatching<>(left, budget);
        started = budget.nodes();
        allowance = budget.remainingWork() / 8;
    }

    void addSource(int index, CapturedRecipe<K> recipe, CapturedRecipeDomain<K> domain) {
        if (declined != null) return;
        if (recipe.outputs().size() != 1 || recipe.outputs().get(0).amount() <= 0) {
            declined = "output";
            return;
        }
        K key = recipe.outputs().get(0).what();
        if (external.contains(key) || producers.getOrDefault(key, List.of()).size() != 1) {
            declined = "non_terminal";
            return;
        }
        if (recipe.inputs().size() > 256 || sources.size() >= 512) { declined = "size"; return; }
        int size = recipe.structuralSize();
        if (size > allowance) { declined = "work"; return; }
        if (!reserve(640L + 512L * recipe.inputs().size() + 8L * size)) return;
        var source = new Source(index, recipe, domain);
        sources.add(source);
        byOutput.put(key, source);
    }

    boolean step() {
        if (declined != null) return true;
        if (budget.nodes() - started >= allowance) { declined = "work"; return true; }
        if (!initialized) {
            initialized = true;
            if (!byOutput.containsKey(target)) { declined = "output"; return true; }
            if (!reserve(448L * (seeds.size() + 1L))) return true;
            for (var seed : seeds.entrySet()) {
                budget.compilationCheck();
                K key = seed.getKey();
                var free = PlanningInventory.exactAmount(stock, key).subtract(BigInteger.valueOf(seed.getValue()));
                if (external.contains(key) || producers.containsKey(key) && !byOutput.containsKey(key)) {
                    declined = "non_terminal";
                    return true;
                }
                left.put(key, free);
            }
            var free = left.getOrDefault(target, PlanningInventory.exactAmount(stock, target));
            // Stock can cover an explicit reserve, but never forced production.
            left.put(target, (force ? free.min(BigInteger.ZERO) : free).subtract(BigInteger.valueOf(amount)));
        }
        if (scanning < sources.size()) {
            var source = sources.get(scanning);
            int slot = source.rows.size();
            if (slot < source.recipe.inputs().size()) scan(source, source.recipe.inputs().get(slot));
            else if (++scanning == sources.size()) {
                for (var item : sources) {
                    budget.compilationCheck();
                    if (item.consumers == 0) ready.addLast(item);
                }
            }
        } else if (counted < sources.size()) {
            if (ready.isEmpty()) { declined = "non_terminal"; return true; }
            count(ready.removeFirst());
            counted++;
        } else if (!matched) {
            if (!matching.step()) return false;
            if (matching.declined() != null) { declined = matching.declined(); return true; }
            matching.finishMatching();
            byOutput.clear();
            for (var e : left.entrySet()) {
                budget.compilationCheck();
                if (e.getValue().signum() < 0) missing.put(e.getKey(), e.getValue().negate());
            }
            // Only deficits and assignments survive into ordinal recovery.
            // Keep the map tables and assigned edges charged until close.
            long released = 320L * (left.size() - missing.size());
            left.clear();
            budget.release(released);
            reserved -= released;
            matched = true;
        } else if (restoring < sources.size()) {
            restore(sources.get(restoring));
        } else return true;
        return false;
    }

    private void scan(Source source, CapturedRecipe.Input<K> input) {
        long copies = input.multiplier();
        if (copies <= 0) { declined = "multiplier"; return; }
        long unit = 0;
        Source upstream = null;
        var choices = new ArrayList<K>(input.candidates().size());
        for (var item : input.candidates()) {
            budget.compilationCheck();
            K key = item.stack().what();
            // This is the same self-edge filter as AcyclicSlots. Recovery
            // below uses the unfiltered candidate positions.
            if (mode == GraphMode.ACYCLIC && key.equals(source.output.what())) continue;
            if (external.contains(key) || item.family() != null || item.remaining() != null ||
                    item.configuration() || item.reusable()) { declined = "non_terminal"; return; }
            long count = item.stack().amount();
            if (count <= 0 || count > Long.MAX_VALUE / copies / source.recipe.inputs().size()) {
                declined = "amount";
                return;
            }
            if (unit != 0 && unit != count) { declined = "heterogeneous"; return; }
            unit = count;
            if (!left.containsKey(key)) {
                if (!reserve(448)) return;
                left.put(key, PlanningInventory.exactAmount(stock, key));
            }
            if (producers.containsKey(key)) {
                upstream = byOutput.get(key);
                if (upstream == null) { declined = "non_terminal"; return; }
            }
            choices.add(key);
            if (upstream != null && choices.size() > 1) { declined = "non_terminal"; return; }
        }
        if (choices.isEmpty()) { declined = "empty_projection"; return; }
        if (upstream != null) upstream.consumers++;
        source.rows.add(new Row(choices, unit, copies, source.recipe.mixed(input)));
    }

    private void count(Source source) {
        var key = source.output.what();
        var balance = left.get(key);
        if (balance == null) { declined = "non_terminal"; return; }
        var needed = balance.negate();
        var output = BigInteger.valueOf(source.output.amount());
        source.firings = needed.signum() <= 0 ? BigInteger.ZERO :
                needed.subtract(BigInteger.ONE).divide(output).add(BigInteger.ONE);
        left.put(key, source.firings.multiply(output).subtract(needed));
        for (var row : source.rows) {
            budget.compilationCheck();
            var demand = row.copies.multiply(source.firings);
            if (row.choices.size() == 1) {
                K input = row.choices.get(0);
                left.put(input, left.get(input).subtract(row.size.multiply(demand)));
                row.assigned.put(input, demand);
                var upstream = byOutput.get(input);
                if (upstream != null && --upstream.consumers == 0) ready.addLast(upstream);
            } else if (!matching.add(row.choices, row.size, demand, row.assigned)) {
                declined = matching.declined();
                return;
            }
        }
    }

    private void restore(Source source) {
        if (source.firings.signum() == 0) { restoring++; return; }
        if (recovery == null) {
            var counts = new ArrayList<Map<Integer, BigInteger>>(source.rows.size());
            for (int slot = 0; slot < source.rows.size(); slot++) {
                var choices = source.recipe.inputs().get(slot).candidates();
                var selected = source.rows.get(slot).assigned;
                var row = new LinkedHashMap<Integer, BigInteger>();
                for (int i = 0; i < choices.size() && !selected.isEmpty(); i++) {
                    budget.compilationCheck();
                    var n = selected.remove(choices.get(i).stack().what());
                    if (n != null) row.put(i, n);
                }
                counts.add(row);
            }
            recovery = new CapturedAllocationRecovery<>(source.recipe, source.domain, source.firings, counts, budget);
        } else if (recovery.step()) {
            if (!recovery.complete()) { declined = "recovery"; return; }
            var ordinals = recovery.results();
            // A compact assignment can still require a large physical plan.
            // Check all retained bindings before resolving the first one.
            long bytes = source.domain.resolvedBytes() + 256;
            peakScratch = Math.max(peakScratch, source.domain.resolveScratch());
            long space = budget.availableBytes() - bindingBytes - peakScratch;
            if (space < 0 || ordinals.size() > space / bytes) { declined = "storage"; return; }
            bindingBytes += bytes * ordinals.size();
            if (!reserve(160L * ordinals.size())) return;
            var batches = recovery.batches();
            for (var ordinal : ordinals) {
                budget.compilationCheck();
                variants.add(new CapturedFlowAllocation.Variant(source.index, ordinal, batches.get(ordinal)));
            }
            recovery.close();
            recovery = null;
            restoring++;
        }
    }

    String declined() { return declined; }
    List<CapturedFlowAllocation.Variant> results() { return List.copyOf(variants); }

    Map<K, BigInteger> missing() { return missing; }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) { declined = "storage"; return false; }
        reserved += bytes;
        return true;
    }

    @Override public void close() {
        if (recovery != null) recovery.close();
        matching.close();
        budget.release(reserved);
        reserved = 0;
        ready.clear();
        sources.clear();
        byOutput.clear();
        variants.clear();
        left.clear();
    }
}
