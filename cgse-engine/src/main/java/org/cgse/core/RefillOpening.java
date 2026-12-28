// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Try a finite payment for the first firing of a cyclic target. Credits are
 * one-hop estimates which can overlap. They never narrow the search or prove
 * anything. Only a successful, independently repriced full word is returned.
 */
final class RefillOpening<K> implements AutoCloseable {
    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> original;
    private final GraphRecipe<K> entry;
    private final Map<K, Long> stock, mandatory;
    private final Set<K> external;
    private final Set<String> excluded;
    private final boolean force, competing;
    private final PlanningBudget budget;

    private final Map<K, Long> additions = new LinkedHashMap<>();
    private final Iterator<Map.Entry<K, BigInteger>> loans;
    private Map.Entry<K, BigInteger> loan;
    private Iterator<GraphRecipe<K>> producers;
    private Iterator<Map.Entry<K, Long>> ingredients, applying;
    private GraphRecipe<K> producer;
    private long need, gap, times, unit;
    private boolean improved;
    private Map<K, Long> paid;
    private Map<String, GraphRecipe<K>> bindings;
    private ArrayList<PlanStep> prefix;
    private AllocationSearch.Candidate<K> quoted;
    private long units;
    private GraphRecipe<K> selected;

    private PlanningInventory.TopUp<K> funding;
    private CountCyclicStockSearch<K> counts;
    private GraphPlanningWork<K> work;
    private RefillDeficitNormalization<K> price;
    private RefillWitnessCheck<K> check;
    private GraphPlan<K> proposal;
    private long memory, retained;

    RefillOpening(GraphCompiler<K> compiler, GraphPlan<K> original, GraphRecipe<K> entry,
                  Map<K, Long> stock, Set<K> external, Map<K, Long> mandatory, Set<String> excluded,
                  boolean force, PlanningBudget budget, boolean competing) {
        this.compiler = compiler;
        this.original = original;
        this.entry = entry;
        this.stock = stock;
        this.external = external;
        this.mandatory = mandatory;
        this.excluded = excluded;
        this.force = force;
        this.budget = budget;
        this.competing = competing;
        loans = original.missingExact().entrySet().iterator();
    }

    boolean step() { return step(true); }

    boolean step(boolean searchAllowed) {
        if (check != null) return check.reprice(proposal);
        if (price != null) {
            if (!price.step()) return false;
            var plan = price.result();
            proposal = plan.feasible() ? plan : GraphPlan.ownedRefill(plan, plan.steps(), plan.recipes(),
                    plan.initialExact(), plan.missingExact(), original.result(), budget.nodes());
            check = new RefillWitnessCheck<>(compiler, stock, external, mandatory, excluded, force, budget);
            return false;
        }
        if (quoted != null || counts != null || work != null) return solve(searchAllowed);
        if (!searchAllowed) return true;
        if (memory == 0) {
            long bytes = 2048L + 128L * stock.size() + 256L * original.missingExact().size();
            if (!budget.tryReserveSpare(bytes)) return true;
            memory = bytes;
            // Each quoted ingredient can supply at most one prefix batch.
            // A single firing may cover the whole order. In that case keep
            // the concrete sources as a cheap hint for physical assembly.
            long hintBytes = 512L + 224L * original.missingExact().size();
            if (entry.executionOutputs().getOrDefault(original.target(), 0L) >= original.amount() &&
                    budget.tryReserveSpare(hintBytes)) {
                memory += hintBytes;
                bindings = new LinkedHashMap<>();
                prefix = new ArrayList<>();
            }
        }
        for (int i = 0; i < 32; i++) {
            budget.check();
            if (funding != null) {
                if (applying == null) {
                    if (!funding.copyNext()) applying = additions.entrySet().iterator();
                } else if (applying.hasNext()) {
                    var item = applying.next();
                    funding.add(item.getKey(), item.getValue());
                } else {
                    paid = funding.finish();
                    if (prefix != null && !prefix.isEmpty()) {
                        prefix.add(new PlanStep.Batch(entry.id(), 1));
                        bindings.put(entry.id(), entry);
                        quoted = new AllocationSearch.Candidate<>(new PlanStep.Sequence(prefix), bindings,
                                original.target(), original.amount(), paid, mandatory, external,
                                original.preserveSeeds(), force, false, budget, System.nanoTime())
                                .countContract(compiler, excluded, mandatory, external);
                    } else searchPaidStock();
                    return false;
                }
            } else if (ingredients != null) {
                if (times > 0 && ingredients.hasNext()) credit(ingredients.next());
                else {
                    // Saturate only the scalar estimate. The original stock stays exact.
                    long improvedGap = times > (need - 1) / unit ? 0 : need - times * unit;
                    if (improvedGap < gap) {
                        gap = improvedGap;
                        units = times;
                        selected = producer;
                    }
                    ingredients = null;
                }
            } else if (producers != null) {
                if (gap > 0 && producers.hasNext()) {
                    producer = producers.next();
                    if (excluded.contains(producer.id()) || producer.inputs().containsKey(loan.getKey())) continue;
                    unit = producer.outputs().getOrDefault(loan.getKey(), 0L);
                    if (unit <= 0) continue;
                    times = 1 + (need - 1) / unit;
                    ingredients = producer.inputs().entrySet().iterator();
                } else {
                    if (prefix != null && selected != null) {
                        prefix.add(new PlanStep.Batch(selected.id(), units));
                        bindings.put(selected.id(), selected);
                    }
                    selected = null;
                    int comparison = BigInteger.valueOf(gap).compareTo(loan.getValue());
                    if (comparison > 0) return true;
                    if (gap > 0) additions.put(loan.getKey(), gap);
                    improved |= comparison < 0;
                    producers = null;
                }
            } else if (loans.hasNext()) {
                loan = loans.next();
                K key = loan.getKey();
                if (key.equals(original.target()) || external.contains(key)) return true;
                if (!entry.inputs().containsKey(key)) {
                    // A startup loan on an upstream intermediate can be a
                    // byproduct of this particular order of the cycle.
                    // A single starter can serve repeated uses after returns.
                    // The independent trial must actually realize that ordering.
                    if (stock.getOrDefault(key, 0L) <= 0) return true;
                    improved = true;
                    continue;
                }
                gap = need = Math.max(0L, entry.inputs().get(key) - stock.getOrDefault(key, 0L));
                producers = compiler.producers(key).iterator();
            } else {
                if (!improved || additions.isEmpty()) return true;
                funding = new PlanningInventory.TopUp<>(stock);
            }
        }
        return false;
    }

    private void credit(Map.Entry<K, Long> port) {
        K key = port.getKey();
        if (external.contains(key)) return;
        long first = port.getValue();
        long debit = first - producer.outputs().getOrDefault(key, 0L);
        long have = stock.getOrDefault(key, 0L) - entry.inputs().getOrDefault(key, 0L);
        if (have < first) times = 0;
        else if (debit > 0) times = Math.min(times, 1 + (have - first) / debit);
    }

    private void searchPaidStock() {
        if (competing)
            work = GraphPlanningWork.refillView(compiler, original, paid, external, excluded, force, budget);
        else
            counts = new CountCyclicStockSearch<>(compiler, original.target(), original.amount(),
                    paid, external, mandatory, excluded, original.preserveSeeds(), force, budget, System.nanoTime());
    }

    private boolean solve(boolean searchAllowed) {
        GraphPlan<K> word;
        if (quoted != null) {
            if (!quoted.step()) return false;
            word = quoted.plan;
            // Scalar quotes can double-spend stock or fail to restore a seed.
            // Only a fully checked order may replace the previous preview.
            if (word == null || !word.feasible()) {
                quoted.close();
                quoted = null;
                if (!searchAllowed) return true;
                searchPaidStock();
                return false;
            }
        } else if (counts != null) {
            if (!counts.step(searchAllowed)) return false;
            word = counts.result();
        } else {
            // A verified word is taken on the same step that produced it.
            if (!searchAllowed && !work.checkingWord()) return true;
            boolean done = work.step();
            word = work.verifiedWord();
            if (!done && word == null) return false;
            if (word == null) word = work.result();
        }
        if (word == null || !word.feasible()) return true;
        long charge = 512L + 128L * (word.recipes().size() + (long) word.initialExact().size() + word.seeds().size());
        if (!budget.tryReserveSpare(charge)) return true;
        retained = charge;
        // Neither a proof nor any of the trial's other options can be inherited.
        if (!word.alternatives().isEmpty()) word = word.withAlternatives(List.of());
        price = new RefillDeficitNormalization<>(word, stock, external, false, budget);
        return false;
    }

    GraphPlan<K> result() {
        if (check == null || !check.accepted()) return null;
        if (check.netProduction(proposal)) proposal.markNetProductionVerified();
        return proposal;
    }

    long takeCharge() {
        long bytes = price.takeResultCharge() + retained;
        retained = 0;
        return bytes;
    }

    @Override public void close() {
        try {
            if (check != null) check.reset();
            if (price != null) price.close();
            if (work != null) work.close();
            if (counts != null) counts.close();
            if (quoted != null) quoted.close();
        } finally {
            budget.release(memory + retained);
            memory = retained = 0;
        }
    }
}
