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
final class CapturedTerminalMatching<K> implements AutoCloseable, PlanningBudget.Reclaimable {
    private final class Source {
        final int index;
        final CapturedRecipe<K> recipe;
        final CapturedRecipeDomain<K>.Encoder domain;
        final CapturedRecipe.Amount<K> output;
        // A singleton port is read directly from the captured input.
        final List<Row> rows = new ArrayList<>();
        int consumers;
        boolean active;
        BigInteger firings;
        long workspace;
        int start, limit;

        boolean reserveRows(long bytes) {
            if (!reserve(bytes)) return false;
            workspace += bytes;
            return true;
        }

        Source(int index, CapturedRecipe<K> recipe, CapturedRecipeDomain<K> domain) {
            this.index = index;
            this.recipe = recipe;
            this.domain = domain.size().equals(BigInteger.ONE) ? null : domain.encoder();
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
    private int scanning, counted, restoring;
    private boolean parked;
    private List<CapturedFlowAllocation.Variant> baseline;
    private CapturedStackMatching<K>.Exchanges exchanges;
    private long proposalBytes;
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
    }

    // Discovery charges this check outside step, once per admitted source.
    void admissionCheck() {
        budget.compilationCheck();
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
        // Partial bindings also need the singleton rows of the encoder input.
        long allocation = source.domain == null ? 0 : 96L * recipe.inputs().size();
        if (!source.reserveRows(160L + 16L * size + allocation)) return false;
        source.active = true;
        sources.add(source);
        return true;
    }

    boolean step() {
        if (declined != null) return true;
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
            sources.set(counted, source);
            counted++;
        } else if (!matched) {
            if (!matching.step()) return false;
            if (matching.declined() != null) { declined = matching.declined(); return true; }
            byOutput.clear();
            for (var e : left.entrySet()) {
                budget.compilationCheck();
                if (e.getValue().signum() < 0) missing.put(e.getKey(), e.getValue().negate());
            }
            // Numeric balances are no longer needed. Keep homogeneous
            // assignments as a reclaimable cursor for alternative payments.
            // Keep the map tables and assigned edges charged until close.
            long released = 320L * (left.size() - missing.size());
            left.clear();
            budget.release(released);
            reserved -= released;
            parked = !missing.isEmpty() && matching.exchangeable();
            if (!parked) matching.finishMatching();
            matched = true;
        } else if (restoring < sources.size()) {
            // Every producer of an intermediate was counted after ALL of
            // its consumers. In reverse order all inputs are already payable
            // with the assigned stock and the explicitly requested refills.
            int index = sources.size() - 1 - restoring;
            var source = sources.get(index);
            if (recovery == null) source.start = variants.size();
            if (restore(source)) {
                source.limit = variants.size();
                if (!parked) releaseRows(index);
                if (++restoring == sources.size() && !parked) matching.close();
            }
        } else return true;
        return false;
    }

    private void releaseRows(int index) {
        var source = sources.set(index, null);
        budget.release(source.workspace);
        reserved -= source.workspace;
    }

    /** The first physical witness takes precedence over the residual index. */
    @Override public void trim(long request, PlanningBudget.Pressure level) {
        if (!parked) return;
        parked = false;
        for (int i = 0; i < restoring; i++) releaseRows(sources.size() - 1 - i);
        if (restoring == sources.size()) matching.close();
        else matching.finishMatching();
    }

    boolean parked() { return parked; }

    boolean beginExchanges() {
        if (!parked) return false;
        parked = false;
        exchanges = matching.exchanges(missing);
        if (exchanges == null) return false;
        baseline = List.copyOf(variants);
        return true;
    }

    /** Expose the next paid assignment. Restore ordinals only for sources
     * traversed by an alternating path. Other stack counts are unchanged. */
    boolean exchange() {
        if (restoring == sources.size()) {
            if (exchanges.done()) { variants.clear(); return true; }
            if (!exchanges.step()) return false;
            variants.clear();
            if (proposalBytes != 0) {
                budget.release(proposalBytes);
                reserved -= proposalBytes;
                proposalBytes = 0;
            }
            restoring = 0;
            bindingBytes = peakScratch = 0;
            return false;
        }
        var source = sources.get(sources.size() - 1 - restoring);
        if (recovery == null && !changed(source)) {
            budget.compilationCharge(source.limit - source.start);
            variants.addAll(baseline.subList(source.start, source.limit));
        } else if (!restore(source)) return declined != null;
        return ++restoring == sources.size();
    }

    private boolean changed(Source source) {
        for (var row : source.rows) {
            budget.compilationCheck();
            if (row != null && exchanges.changed(row.assigned)) return true;
        }
        return false;
    }

    boolean hasExchange() { return declined == null && !variants.isEmpty(); }

    private void scan(Source source, CapturedRecipe.Input<K> input) {
        long copies = input.multiplier();
        if (copies <= 0) { declined = "multiplier"; return; }
        long unit = 0;
        boolean mixed = source.recipe.mixed(input);
        Map<K, BigInteger> quantities = null;
        Source upstream = null;
        // Only unfiltered singleton inputs can use an implicit row. Projection
        // may leave a different candidate at a nonzero original index.
        boolean fixed = input.candidates().size() == 1;
        if (!fixed && !source.reserveRows(640)) return;
        var choices = fixed ? List.<K>of() : new ArrayList<K>(input.candidates().size());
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
                if (!source.reserveRows(128L + 192L * input.candidates().size())) return;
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
            if (!fixed) {
                choices.add(key);
                if (upstream != null && choices.size() > 1) { declined = "non_terminal"; return; }
            }
        }
        if (unit == 0) { declined = "empty_projection"; return; }
        if (upstream != null) {
            if (!activate(upstream)) return;
            upstream.consumers++;
        }
        source.rows.add(fixed ? null : new Row(choices, unit, copies, mixed, quantities));
    }

    private void count(Source source) {
        var key = source.output.what();
        var balance = left.get(key);
        if (balance == null) { declined = "non_terminal"; return; }
        var needed = balance.negate();
        var output = BigInteger.valueOf(source.output.amount());
        source.firings = needed.signum() <= 0 ? BigInteger.ZERO :
                output.equals(BigInteger.ONE) ? needed : CheckedAmounts.ceilDiv(needed, output);
        left.put(key, source.firings.multiply(output).subtract(needed));
        for (int slot = 0; slot < source.rows.size(); slot++) {
            budget.compilationCheck();
            var row = source.rows.get(slot);
            if (row == null) {
                var port = source.recipe.inputs().get(slot);
                var input = port.candidates().get(0).stack();
                long size = input.amount() * port.multiplier(); // Checked during scan.
                consume(input.what(), size == 1 ? source.firings : source.firings.multiply(BigInteger.valueOf(size)));
                continue;
            }
            var demand = row.copies.equals(BigInteger.ONE) ? source.firings : row.copies.multiply(source.firings);
            if (row.choices.size() == 1) {
                K input = row.choices.get(0);
                consume(input, row.size.multiply(demand));
                row.assigned.put(input, demand);
            } else if (!matching.add(row.choices, row.size, demand, row.assigned, row.quantities)) {
                declined = matching.declined();
                return;
            }
        }
    }

    private void consume(K input, BigInteger amount) {
        left.put(input, left.get(input).subtract(amount));
        var upstream = byOutput.get(input);
        if (upstream != null && --upstream.consumers == 0) ready.addLast(upstream);
    }

    private boolean restore(Source source) {
        if (source.firings.signum() == 0) return true;
        if (source.domain == null) {
            // No slot assignment, ranking or binding allocation. The
            // singleton was decoded and charged during domain discovery.
            budget.compilationCheck();
            if (!admit(256, 1)) return false;
            variants.add(new CapturedFlowAllocation.Variant(source.index, BigInteger.ZERO, source.firings));
            return true;
        }
        if (recovery == null) {
            var counts = new ArrayList<Map<Integer, BigInteger>>(source.rows.size());
            for (int slot = 0; slot < source.rows.size(); slot++) {
                var input = source.recipe.inputs().get(slot);
                var choices = input.candidates();
                var demand = source.rows.get(slot);
                if (demand == null) {
                    budget.compilationCheck();
                    var copies = input.multiplier() > 1 && source.recipe.mixed(input)
                            ? source.firings.multiply(BigInteger.valueOf(input.multiplier())) : source.firings;
                    counts.add(Map.of(0, copies));
                    continue;
                }
                var selected = demand.assigned;
                if (parked || exchanges != null) {
                    budget.compilationCharge(selected.size());
                    selected = new LinkedHashMap<>(selected);
                }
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
            recovery.alignBatches();
        } else if (recovery.step()) {
            // This is a fixed integral decomposition. Its only early stop
            // before all firings are emitted is a denied workspace request.
            if (!recovery.complete()) { declined = "storage"; return false; }
            var ordinals = recovery.results();
            peakScratch = Math.max(peakScratch, source.domain.resolveScratch());
            if (!admit(recovery.resolvedBytes(), ordinals.size())) return false;
            var batches = recovery.batches();
            for (var ordinal : ordinals) {
                budget.compilationCheck();
                variants.add(new CapturedFlowAllocation.Variant(source.index, ordinal, batches.get(ordinal)));
            }
            recovery.close();
            recovery = null;
            return true;
        }
        return false;
    }

    // A compact assignment can still require a large physical plan.
    // Check all retained bindings before resolving the first one.
    private boolean admit(long bytes, int count) {
        long space = budget.availableBytes() - bindingBytes - peakScratch;
        if (parked && (space < bytes || count > (space - bytes) / 256)) {
            trim(bytes, PlanningBudget.Pressure.CACHE);
            space = budget.availableBytes() - bindingBytes - peakScratch;
        }
        if (space < bytes || count > (space - bytes) / 256) { declined = "storage"; return false; }
        bindingBytes += bytes + 256L * count;
        if (exchanges != null) proposalBytes += 160L * count;
        return reserve(160L * count);
    }

    String declined() { return declined; }
    List<CapturedFlowAllocation.Variant> results() { return List.copyOf(variants); }

    Map<K, BigInteger> missing() { return exchanges == null ? missing : exchanges.bill(); }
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
