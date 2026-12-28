// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Integral slot marginals to canonical firings, without enumerating the firing count. */
final class CapturedAllocationRecovery<K> implements AutoCloseable {

    private final CapturedRecipe<K> recipe;
    private final CapturedRecipeDomain<K>.Encoder domain;
    private final PlanningBudget budget;
    private final BigInteger firings;
    private final List<List<Integer>> candidates = new ArrayList<>();
    private final List<List<BigInteger>> counts = new ArrayList<>();
    private final List<Map<Integer, Long>> groups = new ArrayList<>();
    private final Map<BigInteger, BigInteger> variants = new LinkedHashMap<>();
    private BigInteger[] remaining;
    private int[] position;
    private BigInteger decomposed = BigInteger.ZERO;
    private long memory, resolved;

    long resolvedBytes() { return resolved; }
    private boolean done, sourcePairing;

    /** For mixed slots amounts are copies; for indivisible slots they are whole firings. */
    CapturedAllocationRecovery(CapturedRecipe<K> recipe, CapturedRecipeDomain<K> domain,
                               BigInteger firings, List<Map<Integer, BigInteger>> allocation, PlanningBudget budget) {
        this(recipe, domain.encoder(), firings, allocation, budget);
    }

    CapturedAllocationRecovery(CapturedRecipe<K> recipe, CapturedRecipeDomain<K>.Encoder domain,
                               BigInteger firings, List<Map<Integer, BigInteger>> allocation, PlanningBudget budget) {
        if (firings.signum() <= 0 || allocation.size() != recipe.inputs().size())
            throw new IllegalArgumentException("Invalid integral allocation shape");
        this.recipe = recipe;
        this.domain = domain;
        this.firings = firings;
        this.budget = budget;
        try {
            long terms = 0;
            boolean uniform = true;
            for (var slot : allocation) {
                budget.compilationCheck();
                terms += slot.size();
                uniform &= slot.size() == 1;
            }
            long bytes = uniform ? 192L * allocation.size() : 512L * allocation.size() + 160L * terms;
            if (!reserve(512L + bytes)) { done = true; return; }
            remaining = new BigInteger[allocation.size()];
            if (!uniform) position = new int[allocation.size()];
            for (int slot = 0; slot < allocation.size(); slot++) {
                budget.compilationCheck();
                var input = recipe.inputs().get(slot);
                var ids = uniform ? List.<Integer>of() : new ArrayList<Integer>();
                var amounts = uniform ? List.<BigInteger>of() : new ArrayList<BigInteger>();
                BigInteger total = BigInteger.ZERO;
                for (var e : allocation.get(slot).entrySet()) {
                    budget.compilationCheck();
                    if (e.getKey() < 0 || e.getKey() >= input.candidates().size() || e.getValue().signum() < 0)
                        throw new IllegalArgumentException("Invalid integral candidate allocation");
                    if (e.getValue().signum() == 0) continue;
                    // If every input has one owner there is nothing to
                    // permute. One physical group covers the whole order.
                    if (uniform) {
                        groups.add(Map.of(e.getKey(), input.multiplier()));
                        remaining[slot] = firings;
                    } else {
                        ids.add(e.getKey()); amounts.add(e.getValue());
                    }
                    total = total.add(e.getValue());
                }
                var expected = mixed(slot) && input.multiplier() > 1
                        ? firings.multiply(BigInteger.valueOf(input.multiplier())) : firings;
                if (!total.equals(expected)) throw new IllegalArgumentException("Incomplete integral slot allocation");
                if (!uniform) {
                    candidates.add(ids); counts.add(amounts); groups.add(Map.of()); remaining[slot] = BigInteger.ZERO;
                }
            }
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }

    /**
     * Prefer a first firing payable out of this snapshot. Work on the positive
     * marginals only. Charge repeated keys against one purse, without crediting
     * outputs until the ordinary schedule has actually run. A failed greedy
     * choice says nothing about startup. A later trial rotates one of the
     * remaining slot runs against the first variable slot, preserving counts.
     */
    int prioritize(Map<K, Long> stock, Set<K> external, Map<K, BigInteger> credit, int retry) {
        return prioritize(stock, external, credit, retry, Map.of());
    }

    int prioritize(Map<K, Long> stock, Set<K> external, Map<K, BigInteger> credit, int retry,
                   Map<K, List<Integer>> producers) {
        return prioritize(stock, external, credit, retry, producers, false);
    }

    int prioritize(Map<K, Long> stock, Set<K> external, Map<K, BigInteger> credit, int retry,
                   Map<K, List<Integer>> producers, boolean sourceFirst) {
        if (done) return 0;
        long bytes = 192L * candidates.size();
        if (!budget.tryReserve(bytes)) return 0;
        try {
            int alternatives = 0;
            int anchor = -1;
            var paid = new LinkedHashMap<K, BigInteger>();
            for (int slot = 0; slot < candidates.size(); slot++) {
                budget.compilationCheck();
                var input = recipe.inputs().get(slot);
                var ids = candidates.get(slot);
                var amounts = counts.get(slot);
                int selected = 0;
                for (int i = 0; i < ids.size(); i++) {
                    budget.compilationCheck();
                    var stack = input.candidates().get(ids.get(i)).stack();
                    var key = stack.what();
                    if (mixed(slot) && amounts.get(i).compareTo(BigInteger.valueOf(input.multiplier())) < 0)
                        continue;
                    if (external.contains(key)) { selected = i; break; }
                    var cost = BigInteger.valueOf(stack.amount()).multiply(BigInteger.valueOf(input.multiplier()));
                    var next = paid.getOrDefault(key, BigInteger.ZERO).add(cost);
                    if (next.compareTo(PlanningInventory.exactAmount(stock, key)
                            .add(credit.getOrDefault(key, BigInteger.ZERO))) <= 0) {
                        paid.put(key, next);
                        selected = i;
                        break;
                    }
                }
                Collections.swap(ids, 0, selected);
                Collections.swap(amounts, 0, selected);
                if (ids.size() > 1) {
                    if (anchor < 0) anchor = slot;
                    else alternatives += ids.size() - 1;
                }
            }
            if (alternatives == 0) return 0;
            if (!producers.isEmpty() && credit.isEmpty() &&
                    alignSources(anchor, stock, external, producers, retry == (sourceFirst ? 0 : 1))) {
                // Only the first flexible pattern may promote this permutation.
                // Its first retry then restores the old greedy pairing, and
                // every later rotation retains its original index.
                sourcePairing = true;
                alternatives++;
                if (retry <= 1) return alternatives;
                retry--;
            }
            for (int slot = anchor + 1; retry > 0 && slot < candidates.size(); slot++) {
                budget.compilationCheck();
                var ids = candidates.get(slot);
                if (retry < ids.size()) {
                    Collections.swap(ids, 0, retry);
                    Collections.swap(counts.get(slot), 0, retry);
                    break;
                }
                retry -= ids.size() - 1;
            }
            return alternatives;
        } finally { budget.release(bytes); }
    }

    boolean hasSourcePairing() { return sourcePairing; }

    // Peel off one firing. Marginals count copies for mixed inputs and
    // whole firings for indivisible ones. The encoder expects stack copies.
    void firstBatch(List<Map<Integer, Integer>> columns, Map<Integer, Long> copies) {
        if (done || copies.isEmpty()) return;
        for (int slot = 0; slot < candidates.size(); slot++) {
            budget.check();
            var ids = candidates.get(slot);
            if (ids.size() < 2 || columns.get(slot).isEmpty()) continue;
            var batch = new LinkedHashMap<Integer, Long>();
            var amounts = counts.get(slot);
            for (int j = 0; j < ids.size(); j++) {
                budget.check();
                int id = ids.get(j);
                var take = copies.get(columns.get(slot).get(id));
                if (take == null) continue;
                batch.put(id, mixed(slot) ? take : recipe.inputs().get(slot).multiplier());
                amounts.set(j, amounts.get(j).subtract(BigInteger.valueOf(take)));
            }
            if (!batch.isEmpty()) {
                groups.set(slot, batch);
                remaining[slot] = BigInteger.ONE;
            }
        }
    }

    /** Couple slot runs by their first optimistic availability layer.
     * This permutes complete (candidate, count) pairs and creates no stock. */
    void prioritizeArrivals(Map<K, Integer> layers) {
        if (done) return;
        for (int i = 0; i < candidates.size(); i++) {
            budget.check();
            var ids = candidates.get(i);
            if (ids.size() < 2) continue;
            var input = recipe.inputs().get(i);
            var values = counts.get(i);
            var order = new ArrayList<Integer>(ids.size());
            for (int j = 0; j < ids.size(); j++) { budget.check(); order.add(j); }
            order.sort(java.util.Comparator.comparingInt(j -> {
                budget.check();
                return layers.getOrDefault(input.candidates().get(ids.get(j)).stack().what(), 0);
            }));
            var reordered = new ArrayList<Integer>(ids.size());
            var amounts = new ArrayList<BigInteger>(ids.size());
            for (int j : order) {
                budget.check();
                reordered.add(ids.get(j));
                amounts.add(values.get(j));
            }
            candidates.set(i, reordered);
            counts.set(i, amounts);
        }
    }

    // Co-products of one producer arrive together. When all variable
    // slots have the same run length per source, aligning those runs
    // gives one binding per source without enumerating any combinations.
    // Source identity suggests a pairing only. It credits no inventory.
    private boolean alignSources(int anchor, Map<K, Long> stock, Set<K> external,
                                 Map<K, List<Integer>> producers, boolean apply) {
        int width = candidates.get(anchor).size();
        long bytes = 256L + 256L * width + 64L * candidates.size();
        for (int slot = anchor; slot < candidates.size(); slot++) {
            budget.compilationCheck();
            int size = candidates.get(slot).size();
            if (size > 1 && size != width) return false;
            bytes += 32L * size;
        }
        if (!budget.tryReserve(bytes)) return false;
        try {
            var positions = new LinkedHashMap<Integer, Integer>();
            var runs = new BigInteger[width];
            var order = new int[candidates.size()][];
            boolean changed = false;
            for (int slot = anchor; slot < candidates.size(); slot++) {
                budget.compilationCheck();
                var ids = candidates.get(slot);
                if (ids.size() == 1) continue;
                var input = recipe.inputs().get(slot);
                var copies = BigInteger.valueOf(mixed(slot) ? input.multiplier() : 1);
                order[slot] = new int[width];
                for (int i = 0; i < width; i++) {
                    budget.compilationCheck();
                    var key = input.candidates().get(ids.get(i)).stack().what();
                    if (external.contains(key)) return false;
                    int source = -1;
                    if (PlanningInventory.exactAmount(stock, key).signum() > 0) {
                        // Never displace the stock choice made above.
                        if (i != 0) return false;
                    } else {
                        var providers = producers.get(key);
                        if (providers == null || providers.size() != 1) return false;
                        source = providers.get(0);
                    }
                    var count = counts.get(slot).get(i).divideAndRemainder(copies);
                    if (count[1].signum() != 0) return false;
                    if (slot == anchor) {
                        if (positions.putIfAbsent(source, i) != null) return false;
                        runs[i] = count[0];
                    }
                    var at = positions.get(source);
                    if (at == null || order[slot][at] != 0 || !runs[at].equals(count[0])) return false;
                    order[slot][at] = i + 1;
                    changed |= i != at;
                }
            }
            if (changed && apply) for (int slot = anchor + 1; slot < candidates.size(); slot++) {
                budget.compilationCheck();
                if (order[slot] == null) continue;
                var ids = new ArrayList<Integer>(width);
                var amounts = new ArrayList<BigInteger>(width);
                for (int index : order[slot]) {
                    budget.compilationCheck();
                    ids.add(candidates.get(slot).get(index - 1));
                    amounts.add(counts.get(slot).get(index - 1));
                }
                candidates.set(slot, ids);
                counts.set(slot, amounts);
            }
            return changed;
        } finally { budget.release(bytes); }
    }

    // Only terminal DAG inputs may be coupled freely. Align their largest
    // remaining groups so small remainders do not split every other position.
    // Heapify the parallel lists in place. Reassigning a boundary now costs
    // log(degree), even for slots with hundreds of nonzero alternatives.
    private boolean align;

    void alignBatches() {
        if (done || firings.equals(BigInteger.ONE)) return;
        int split = 0;
        for (var amounts : counts) {
            budget.compilationCheck();
            if (amounts.size() > 1) split++;
        }
        if (split < 2) return;
        align = true;
        for (int slot = 0; slot < counts.size(); slot++)
            for (int i = counts.get(slot).size() / 2; i > 0; i--) sift(slot, i - 1);
    }

    private void sift(int slot, int i) {
        var list = counts.get(slot);
        while (i < list.size() / 2) {
            budget.compilationCheck();
            int j = 2 * i + 1;
            if (j + 1 < list.size() && list.get(j).compareTo(list.get(j + 1)) < 0) j++;
            if (list.get(i).compareTo(list.get(j)) >= 0) return;
            Collections.swap(list, i, j);
            Collections.swap(candidates.get(slot), i, j);
            i = j;
        }
    }

    boolean step() {
        if (done) return true;
        budget.compilationCheck();
        long slots = 0;
        BigInteger batch = firings.subtract(decomposed);
        for (int slot = 0; slot < recipe.inputs().size(); slot++) {
            budget.compilationCheck();
            if (remaining[slot].signum() == 0) nextGroup(slot);
            slots += groups.get(slot).size();
            batch = batch.min(remaining[slot]);
        }
        if (batch.signum() <= 0) throw new IllegalStateException("Empty integral firing group");
        BigInteger ordinal = domain.ordinal(groups);
        if (!variants.containsKey(ordinal)) {
            if (!reserve(192L + (ordinal.bitLength() + 7L) / 8)) {
                done = true; return true;
            }
            long bytes = domain.resolvedBytes(slots);
            resolved += Math.min(bytes, Long.MAX_VALUE - resolved);
        }
        variants.merge(ordinal, batch, BigInteger::add);
        for (int slot = 0; slot < remaining.length; slot++) {
            budget.compilationCheck();
            remaining[slot] = remaining[slot].subtract(batch);
            if (align && counts.get(slot).size() > 1) {
                // Only a pure group can span multiple firings. Return its
                // unused copies to the root before choosing the next batch.
                var rest = remaining[slot];
                if (rest.signum() > 0) {
                    if (mixed(slot)) rest = rest.multiply(BigInteger.valueOf(recipe.inputs().get(slot).multiplier()));
                    var list = counts.get(slot);
                    list.set(0, list.get(0).add(rest));
                    remaining[slot] = BigInteger.ZERO;
                }
                sift(slot, 0);
            }
        }
        decomposed = decomposed.add(batch);
        return done = decomposed.equals(firings);
    }

    private boolean mixed(int slot) { return recipe.mixed(recipe.inputs().get(slot)); }

    private void nextGroup(int slot) {
        var amounts = counts.get(slot);
        int first = nextCandidate(slot);
        var group = new LinkedHashMap<Integer, Long>();
        long copies = recipe.inputs().get(slot).multiplier();
        BigInteger multiplier = BigInteger.valueOf(copies);
        BigInteger runs = mixed(slot) ? amounts.get(first).divide(multiplier) : amounts.get(first);
        if (runs.signum() > 0) {
            group.put(candidates.get(slot).get(first), copies);
            amounts.set(first, mixed(slot) ? amounts.get(first).remainder(multiplier) : BigInteger.ZERO);
        } else {
            runs = BigInteger.ONE;
            while (copies > 0) {
                budget.compilationCheck();
                int at = nextCandidate(slot);
                long take = amounts.get(at).min(BigInteger.valueOf(copies)).longValueExact();
                group.put(candidates.get(slot).get(at), take);
                amounts.set(at, amounts.get(at).subtract(BigInteger.valueOf(take))); copies -= take;
                if (align && copies > 0) sift(slot, 0);
            }
        }
        groups.set(slot, group); remaining[slot] = runs;
    }

    private int nextCandidate(int slot) {
        var amounts = counts.get(slot);
        while (position[slot] < amounts.size()) {
            budget.compilationCheck();
            if (amounts.get(position[slot]).signum() > 0) return position[slot];
            position[slot]++;
        }
        throw new IllegalStateException("Unfunded integral slot");
    }

    List<BigInteger> results() { return List.copyOf(variants.keySet()); }
    Map<BigInteger, BigInteger> batches() { return Map.copyOf(variants); }
    boolean complete() { return decomposed.equals(firings); }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes; return true;
    }

    @Override public void close() {
        budget.release(memory); memory = 0; done = true;
        candidates.clear(); counts.clear(); groups.clear(); variants.clear(); remaining = null; position = null;
    }
}
