// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Materializes the support of one slot allocation. The caller owns the
 * immutable capture and count search. Nothing from a rejected pairing is
 * appended to their indexes, and no ordinal implies coverage of its prefix.
 */
final class CapturedBindingTrial<K> implements AutoCloseable {
    private final PlanningBudget budget;
    private final List<GraphRecipe<K>> recipes = new ArrayList<>();
    private final Map<String, BigInteger> counts = new LinkedHashMap<>();
    private final Map<Integer, List<BigInteger>> ordinals = new LinkedHashMap<>();
    private CatalogIndex<K> indexing;
    private GraphDomainCompilation<K> domain;
    private boolean checked;
    private long bytes;
    private long fingerprint;

    CapturedBindingTrial(PlanningBudget budget) {
        this.budget = budget;
        reserve(768);
    }

    private void reserve(long amount) {
        budget.reserve(amount);
        bytes += amount;
    }

    int size() { return recipes.size(); }
    long fingerprint() { return fingerprint; }
    long bytes() { return bytes; }
    List<BigInteger> selected(int index) { return ordinals.getOrDefault(index, List.of()); }
    List<GraphRecipe<K>> recipes() { return recipes; }
    Map<String, BigInteger> counts() { return counts; }

    // A null count is a structural candidate for the ordinary physical
    // planner. Counted witnesses always contain strictly positive runs.
    GraphRecipe<K> add(int index, CapturedCatalog.Entry<K> source, CapturedRecipeDomain<K> choices,
                       BigInteger ordinal, BigInteger runs, GraphRecipe<K> fixed) {
        if (runs != null && runs.signum() <= 0) throw new IllegalArgumentException("Nonpositive recovered count");
        budget.compilationCheck();
        reserve(384L + 2L * source.id().length() + ordinal.bitLength());
        String id = source.id() + "#" + ordinal;
        var existing = counts.putIfAbsent(id, runs == null ? BigInteger.ZERO : runs);
        if (existing != null) {
            if (runs != null) counts.put(id, existing.add(runs));
            return null;
        }
        GraphRecipe<K> recipe = fixed;
        if (recipe == null) {
            long before = choices.markResolved();
            CapturedRecipe.Resolved<K> value;
            try {
                value = choices.resolve(ordinal);
            } finally {
                // Return the domain to its pre-trial state, transferring
                // the binding reservation to this workspace until close.
                bytes += choices.transferResolved(before);
            }
            recipe = new GraphRecipe<>(id, source.binding(), value.slots(), value.outputs());
            ordinals.computeIfAbsent(index, unused -> new ArrayList<>()).add(ordinal);
        } else if (!recipe.id().equals(id)) throw new IllegalArgumentException("Mismatched singleton");
        // For telemetry only. No branch or physical check is ever pruned
        // on hash equality.
        fingerprint = 31 * fingerprint + id.hashCode();
        fingerprint = 31 * fingerprint + (runs == null ? 0 : runs.hashCode());
        recipes.add(recipe);
        return recipe;
    }

    /** Filter the actual selected ports, including physical returns and coproducts.
     * The union of all possible producers may contain unrelated back edges. */
    boolean advanceDomain(K target, Set<K> additional) {
        if (domain == null) {
            if (indexing == null) {
                reserve(384L + 192L * recipes.size());
                indexing = new CatalogIndex<>(recipes);
            }
            if (!indexing.step(budget)) return false;
            domain = indexing.result().beginDomain(target, additional, GraphMode.ACYCLIC, budget);
            indexing = null;
        }
        if (!domain.step()) return false;
        checked = domain.result().catalog().size() == recipes.size();
        domain.close();
        domain = null;
        return true;
    }

    boolean admitted() { return checked; }

    /**
     * A balanced count vector can still lack the first copy of a circulating
     * input. Look for one funded conversion and a selected return path for
     * its sole missing input. This proposes one firing's debit, never a loan
     * of all repeated uses. The caller must schedule again and recompute the
     * exact deficit from the physical order against the original stock.
     */
    Map<K, BigInteger> startup(Map<K, Long> stock, Set<K> external, K target) {
        long scratch = 256L + 128L * recipes.size();
        if (!budget.tryReserve(scratch)) return Map.of();
        try {
            var returns = new LinkedHashMap<K, GraphRecipe<K>>();
            for (var recipe : recipes) {
                budget.compilationCheck();
                if (recipe.inputs().size() == 1)
                    returns.putIfAbsent(recipe.inputs().keySet().iterator().next(), recipe);
            }
            for (var recipe : recipes) {
                budget.compilationCheck();
                if (recipe.inputs().size() < 2) continue;
                K missing = null;
                BigInteger amount = BigInteger.ZERO;
                for (var in : recipe.inputs().entrySet()) {
                    budget.compilationCheck();
                    if (external.contains(in.getKey())) continue;
                    var gap = BigInteger.valueOf(in.getValue()).subtract(PlanningInventory.exactAmount(stock, in.getKey()));
                    if (gap.signum() <= 0) continue;
                    if (missing != null || in.getKey().equals(target)) { missing = null; break; }
                    missing = in.getKey();
                    amount = gap;
                }
                if (missing == null) continue;
                for (var output : recipe.outputs().entrySet()) {
                    budget.compilationCheck();
                    var back = returns.get(output.getKey());
                    if (back != null && back.inputs().get(output.getKey()) <= output.getValue() &&
                            BigInteger.valueOf(back.outputs().getOrDefault(missing, 0L)).compareTo(amount) >= 0)
                        return Map.of(missing, amount);
                }
            }
            return Map.of();
        } finally { budget.release(scratch); }
    }

    /** Credit only the proposed loans. Do not copy unrelated network stock. */
    Map<K, Long> funded(Map<K, Long> stock, Map<K, BigInteger> loans, K target, Set<K> seeds) {
        if (loans.isEmpty()) return stock;
        reserve(512L + 320L * loans.size());
        var funded = new LinkedHashMap<K, BigInteger>();
        for (var gap : loans.entrySet()) {
            budget.compilationCheck();
            funded.put(gap.getKey(), PlanningInventory.exactAmount(stock, gap.getKey()).add(gap.getValue()));
        }
        include(funded, stock, target);
        for (K key : seeds) include(funded, stock, key);
        for (var recipe : recipes) {
            for (K key : recipe.inputs().keySet()) include(funded, stock, key);
            for (K key : recipe.outputs().keySet()) include(funded, stock, key);
        }
        budget.compilationCharge(funded.size());
        return PlanningInventory.exactSnapshot(funded);
    }

    private void include(Map<K, BigInteger> view, Map<K, Long> stock, K key) {
        budget.compilationCheck();
        if (view.containsKey(key) || !stock.containsKey(key)) return;
        reserve(320L);
        view.put(key, PlanningInventory.exactAmount(stock, key));
    }

    /** Recompute deficits against the original inventory after physical replay. */
    GraphPlan<K> bill(GraphPlan<K> plan, Map<K, Long> stock, Set<K> external, Map<K, BigInteger> loans) {
        var gaps = new LinkedHashMap<K, BigInteger>();
        for (var use : plan.initialExact().entrySet()) {
            budget.check();
            var key = use.getKey();
            if (external.contains(key)) continue;
            var gap = use.getValue().subtract(PlanningInventory.exactAmount(stock, key));
            if (gap.signum() <= 0) continue;
            if (gap.compareTo(loans.getOrDefault(key, BigInteger.ZERO)) > 0) return null;
            reserve(192);
            gaps.put(key, gap);
        }
        return gaps.isEmpty() ? plan : GraphPlan.ownedRefill(plan, plan.steps(), plan.recipes(), plan.initialExact(), gaps,
                GraphPlan.Result.INCOMPLETE_MODEL, budget.nodes());
    }

    @Override public void close() {
        if (domain != null) domain.close();
        domain = null;
        indexing = null;
        recipes.clear();
        counts.clear();
        ordinals.clear();
        budget.release(bytes);
        bytes = 0;
    }
}
