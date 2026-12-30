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
        final CapturedRecipeDomain<K>.Encoder domain;
        final CapturedRecipe.Amount<K> output;
        final List<Row> rows = new ArrayList<>();
        int consumers;
        boolean active;
        BigInteger firings;

        Source(int index, CapturedRecipe<K> recipe, CapturedRecipeDomain<K> domain) {
            this.index = index;
            this.recipe = recipe;
            this.domain = domain.encoder();
            output = recipe.outputs().get(0);
        }
    }

    private final class Row {
        final List<K> choices;
        final BigInteger size, copies;
        final Map<K, BigInteger> quantities;
        final Map<K, BigInteger> assigned = new LinkedHashMap<>();

        Row(List<K> choices, long unit, long multiplier, boolean mixed, Map<K, BigInteger> quantities) {
            this.quantities = quantities;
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
        started = budget.nodes();
        allowance = budget.remainingWork() / 8;
        matching = new CapturedStackMatching<>(left, budget, started, allowance);
    }

    void addSource(int index, CapturedRecipe<K> recipe, CapturedRecipeDomain<K> domain) {
        if (declined != null) return;
        // The discovery frontier can contain alternatives that are not part
        // of this DAG. Decline an unsupported producer only if it is needed.
        if (recipe.outputs().size() != 1 || recipe.outputs().get(0).amount() <= 0) return;
        K key = recipe.outputs().get(0).what();
        if (external.contains(key) || producers.getOrDefault(key, List.of()).size() != 1) return;
        if (reserve(224)) byOutput.put(key, new Source(index, recipe, domain));
    }

    private boolean activate(Source source) {
        if (source.active) return true;
        var recipe = source.recipe;
        int size = recipe.structuralSize();
        if (size > allowance) { declined = "work"; return false; }
        if (!reserve(416L + 512L * recipe.inputs().size() + 8L * size)) return false;
        source.active = true;
        sources.add(source);
        return true;
    }

    boolean step() {
        if (declined != null) return true;
        // Once the integer assignment is paid, the work left is
        // decoding and transferring it. It still owns the request's
        // compilation, cancellation and storage checks.
        if (!matched && budget.nodes() - started >= allowance) { declined = "work"; return true; }
        if (!initialized) {
            initialized = true;
            if (!byOutput.containsKey(target)) { declined = "output"; return true; }
            if (!activate(byOutput.get(target)) || !reserve(448L * (seeds.size() + 1L))) return true;
            for (var seed : seeds.entrySet()) {
                budget.compilationCheck();
                K key = seed.getKey();
                var free = PlanningInventory.exactAmount(stock, key).subtract(BigInteger.valueOf(seed.getValue()));
                if (external.contains(key) || free.signum() < 0 && producers.containsKey(key) && !byOutput.containsKey(key)) {
                    declined = "non_terminal";
                    return true;
                }
                if (free.signum() < 0 && byOutput.containsKey(key) && !activate(byOutput.get(key))) return true;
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
            var source = ready.removeFirst();
            count(source);
            // Discovery is over. Reuse its storage for the actual consumer-first
            // order instead of paying a second traversal during scheduling.
            if (budget.nextEnabled()) sources.set(counted, source);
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
            // Every producer of an intermediate was counted after ALL of
            // its consumers. In reverse order all inputs are already payable
            // with the assigned stock and the explicitly requested refills.
            restore(sources.get(budget.nextEnabled() ? sources.size() - 1 - restoring : restoring));
        } else return true;
        return false;
    }

    private void scan(Source source, CapturedRecipe.Input<K> input) {
        long copies = input.multiplier();
        if (copies <= 0) { declined = "multiplier"; return; }
        long unit = 0;
        boolean mixed = source.recipe.mixed(input);
        Map<K, BigInteger> quantities = null;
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
            if (unit == 0) unit = count;
            if (unit != count && quantities == null) {
                if (!reserve(128L + 192L * input.candidates().size())) return;
                quantities = new LinkedHashMap<>();
                var first = BigInteger.valueOf(mixed ? unit : unit * copies);
                for (K earlier : choices) {
                    budget.compilationCheck();
                    quantities.put(earlier, first);
                }
            }
            // No returns, configuration, state or producer alternatives here.
            // For repeated exact keys the cheaper edge dominates. Recovery
            // must still select its original candidate position.
            if (quantities != null)
                quantities.merge(key, BigInteger.valueOf(mixed ? count : count * copies), BigInteger::min);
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
        if (upstream != null) {
            if (!activate(upstream)) return;
            upstream.consumers++;
        }
        source.rows.add(new Row(choices, unit, copies, mixed, quantities));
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
            } else if (!matching.add(row.choices, row.size, demand, row.assigned, row.quantities)) {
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
                var input = source.recipe.inputs().get(slot);
                var choices = input.candidates();
                var demand = source.rows.get(slot);
                var selected = demand.assigned;
                var row = new LinkedHashMap<Integer, BigInteger>();
                for (int i = 0; i < choices.size() && !selected.isEmpty(); i++) {
                    budget.compilationCheck();
                    var item = choices.get(i).stack();
                    if (demand.quantities != null && selected.containsKey(item.what())) {
                        long size = source.recipe.mixed(input) ? item.amount() : item.amount() * input.multiplier();
                        if (size != demand.quantities.get(item.what()).longValueExact()) continue;
                    }
                    var n = selected.remove(item.what());
                    if (n != null) row.put(i, n);
                }
                counts.add(row);
            }
            recovery = new CapturedAllocationRecovery<>(source.recipe, source.domain, source.firings, counts, budget);
            if (budget.nextEnabled()) recovery.alignBatches();
        } else if (recovery.step()) {
            if (!recovery.complete()) { declined = "recovery"; return; }
            var ordinals = recovery.results();
            // A compact assignment can still require a large physical plan.
            // Check all retained bindings before resolving the first one.
            long bytes = recovery.resolvedBytes();
            peakScratch = Math.max(peakScratch, source.domain.resolveScratch());
            long space = budget.availableBytes() - bindingBytes - peakScratch;
            if (space < bytes || ordinals.size() > (space - bytes) / 256) { declined = "storage"; return; }
            bindingBytes += bytes + 256L * ordinals.size();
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
    boolean stockUnresolved() { return matching.stockUnresolved(); }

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
