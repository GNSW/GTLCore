// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Restore a verified refill through the original physical state model. */
final class CapturedRefillRecovery<K> implements AutoCloseable {
    private final CapturedCatalog<K> catalog;
    private final List<CapturedCatalog.Entry<K>> entries;
    private final GraphPlan<K> preview;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final boolean force;
    private final CatalystPolicy catalysts;
    private final PlanningBudget budget;
    private final long started, allowance;
    private final List<StateFamily<K>> families = new ArrayList<>();
    private final Set<String> identities = new LinkedHashSet<>();
    private final Map<K, BigInteger> supplied = new LinkedHashMap<>();
    private final Map<K, StateFamily<K>> toolChoices = new LinkedHashMap<>();
    private final Map<String, K> fullest = new LinkedHashMap<>();
    private final Map<String, BigInteger> ceilings = new LinkedHashMap<>();
    private final List<K> tools = new ArrayList<>();
    private Map<String, BigInteger> counts = Map.of();
    private Iterator<Map.Entry<String, BigInteger>> firings;
    private Iterator<Map.Entry<K, Long>> toolStock;
    private BigInteger uncovered, simultaneous, opportunities;
    private int tool;
    private enum Trial { MATERIALS, CAPACITY, ORIGINAL }
    private Trial trial = Trial.MATERIALS;
    private Iterator<Map.Entry<K, BigInteger>> missing;
    private Iterator<Map.Entry<K, Long>> inventory;
    private Map.Entry<K, BigInteger> current;
    private int entry, input, candidate, family;
    private boolean removedToolRefill, addedMaterials, classified, done;
    private long memory;
    private CapturedCatalog<K>.Work work;
    private PlanCountComputation previewCounts;
    private Iterator<String> previewRecipes;
    private Set<String> bindings;
    private List<CapturedCatalog.Entry<K>> support;
    private final Map<K, BigInteger> supportStock = new LinkedHashMap<>();
    private CapturedStatePlanning<K> restoring;
    private GraphPlan<K> result;
    private CapturedRefillSources<K> sources;
    private PlanChannel<K> recipient;

    void publishTo(PlanChannel<K> owner) { recipient = owner; }

    CapturedRefillRecovery(CapturedCatalog<K> catalog, List<CapturedCatalog.Entry<K>> entries,
            GraphPlan<K> preview, Map<K, Long> stock, Set<K> external, Map<K, Long> seeds,
            boolean force, CatalystPolicy catalysts, PlanningBudget budget) {
        this.catalog = catalog; this.entries = entries; this.preview = preview; this.stock = stock;
        this.external = external; this.seeds = seeds; this.force = force; this.catalysts = catalysts; this.budget = budget;
        started = budget.nodes(); allowance = Math.min(1_048_576, budget.remainingWork() / 4);
        inventory = stock.entrySet().iterator();
        // Wide state families can exceed the generic selector's rule limit.
        // The concrete bill already names a small positive support. Retain
        // original entries, including every alternative of each tool slot.
        var known = preview.knownPatternTimes();
        if (known == null) previewCounts = new PlanCountComputation(preview.steps());
        else useCounts(known, false);
    }

    private void useCounts(Map<String, BigInteger> exact, boolean paidWorkspace) {
        counts = exact;
        if (entries.size() <= 128 || counts.isEmpty() || counts.size() > 128) return;
        // A cold count pass already reserved blocks covering its temporary
        // index. A borrowed map still needs space for the support projection.
        if (!paidWorkspace) {
            long bytes = 2048L + 128L * counts.size();
            if (!budget.tryReserve(bytes)) return;
            memory += bytes;
        }
        previewRecipes = counts.keySet().iterator();
        bindings = new LinkedHashSet<>();
        support = new ArrayList<>();
    }

    boolean step() {
        if (done) return true;
        if (sources != null) {
            try {
                if (!sources.step()) return false;
            } catch (PlanningBudget.Exhausted stop) {
                throw stop; // The owner handles deadline and startup status.
            } catch (RuntimeException fault) {
                PlanRetention.secondaryFailure(budget, "candidate_source_transfer", fault);
            }
            finishTransfer();
            return true;
        }
        budget.checkpoint();
        if (budget.nodes() - started >= allowance) { done = true; return true; }
        if (previewCounts != null) {
            // Charge each block of 32 program operations. Long or fragmented
            // plans must not lose simultaneous tool demand at a fixed step.
            long bytes = 32L * 256;
            if (!budget.tryReserve(bytes)) { previewCounts = null; return false; }
            memory += bytes;
            if (previewCounts.step(budget)) {
                useCounts(previewCounts.result(), true);
                previewCounts = null;
            }
        } else if (previewRecipes != null && previewRecipes.hasNext()) {
            budget.compilationCheck();
            bindings.add(preview.recipes().get(previewRecipes.next()).binding());
        } else if (entry < entries.size()) {
            budget.compilationCheck();
            var recipe = entries.get(entry).recipe();
            if (input < recipe.inputs().size()) {
                var choices = recipe.inputs().get(input).candidates();
                if (candidate < choices.size()) {
                    var choice = choices.get(candidate++);
                    var rule = choice.family();
                    if (rule != null && !identities.contains(rule.id())) {
                        reserve(128); identities.add(rule.id()); families.add(rule);
                    }
                    if (rule != null && !choice.configuration() && !choice.reusable() &&
                            choice.stack().amount() == 1) {
                        var key = choice.stack().what();
                        if (!external.contains(key) && rule.accepts(key)) {
                            K best = fullest.get(rule.id());
                            if (best == null) reserve(96);
                            if (best == null || !best.equals(key) && rule.accepts(best) && rule.capacity(key) > rule.capacity(best))
                                fullest.put(rule.id(), key);
                            if (preview.missingExact().containsKey(key) && !toolChoices.containsKey(key)) {
                                reserve(448);
                                toolChoices.put(key, rule);
                                ceilings.merge(rule.id(), preview.missingExact().get(key), BigInteger::add);
                                tools.add(key);
                            }
                        }
                    }
                } else { input++; candidate = 0; }
            } else {
                if (support != null && bindings.contains(entries.get(entry).binding())) {
                    if (support.size() == 128) support = null;
                    else support.add(entries.get(entry));
                }
                entry++; input = candidate = 0;
            }
        } else if (inventory.hasNext()) {
            budget.compilationCheck(); var value = inventory.next(); reserve(96); supplied.put(value.getKey(), PlanningInventory.exactAmount(stock, value.getKey()));
            if (preview.initialExact().containsKey(value.getKey()) || seeds.containsKey(value.getKey())) include(value.getKey());
        } else if (!classified) {
            budget.compilationCheck();
            if (missing == null) missing = preview.missingExact().entrySet().iterator();
            if (current == null && missing.hasNext()) { current = missing.next(); family = 0; }
            if (current != null) {
                if (family < families.size()) {
                    if (families.get(family++).accepts(current.getKey())) { removedToolRefill = true; current = null; }
                } else {
                    BigInteger available = supplied.getOrDefault(current.getKey(), BigInteger.ZERO).add(current.getValue());
                    if (!supplied.containsKey(current.getKey())) reserve(96);
                    supplied.put(current.getKey(), available);
                    include(current.getKey());
                    current = null;
                    addedMaterials = true;
                }
            } else if (!missing.hasNext()) {
                if (families.isEmpty()) { done = true; return true; }
                budget.note("candidate_refill", "retry_funded_materials; withheld_tool_refill=" + removedToolRefill +
                        "; allowance=" + allowance + "; negative_proofs=false");
                classified = true;
                // With no material change, the original FULL attempt has already
                // tried exactly this inventory. Leave room for physical tools.
                if (!tools.isEmpty() && !addedMaterials) trial = Trial.CAPACITY;
            }
        } else if (restoring != null) {
            if (!restoring.step()) return false;
            var plan = restoring.result();
            restoring.close(); restoring = null;
            if (plan != null) accept(plan);
            // A miss has no authority over the ordinary full-catalog retry.
        } else if (work == null) {
            if (trial != Trial.MATERIALS && tool < tools.size()) {
                fundTool();
                return false;
            }
            if (trial == Trial.CAPACITY && support != null && !support.isEmpty()) {
                long remaining = allowance - (budget.nodes() - started);
                budget.note("candidate_refill", "preview_support=" + support.size() + "; catalog=" + entries.size() +
                        "; negative_proofs=false");
                restoring = new CapturedStatePlanning<>(support, preview.target(), preview.amount(),
                        PlanningInventory.exactSnapshot(supportStock), external, seeds, preview.preserveSeeds(), force, budget,
                        remaining / 2, CatalystPolicy.MINIMAL);
                support = null;
                return false;
            }
            // The nested work sees the complete candidate domain. No conditional
            // previews or recursive refill. Spare parallel tools must not raise
            // the number of objects we ask the player to supply.
            work = catalog.begin(preview.target(), preview.amount(), PlanningInventory.exactSnapshot(supplied), external, seeds,
                    preview.preserveSeeds(), force, budget).catalysts(trial == Trial.MATERIALS ? catalysts : CatalystPolicy.MINIMAL)
                    .conditionalPreviews(false);
        } else if (trial == Trial.MATERIALS && !tools.isEmpty() && budget.nodes() - started >= allowance / 2) {
            advanceTrial();
        } else if (work.stepForWitness()) {
            // The trial uses borrowed inventory. Only accept() can turn its
            // checked word into an answer for the original stock.
            accept(work.result().plan());
            if (result == null) {
                if (tools.isEmpty() || trial == Trial.ORIGINAL) done = true;
                else advanceTrial();
            }
        }
        return done;
    }

    // Only the bill's ordinary stock and actual tool entities used for
    // the loan calculation are needed for this first positive attempt.
    private void include(K key) {
        if (support == null || !supplied.containsKey(key)) return;
        if (!supportStock.containsKey(key)) {
            if (supportStock.size() == 1024 || !budget.tryReserve(256)) {
                support = null;
                return;
            }
            memory += 256;
        }
        supportStock.put(key, supplied.get(key));
    }

    private void advanceTrial() {
        work.close();
        work = null;
        tool = 0;
        trial = trial == Trial.MATERIALS ? Trial.CAPACITY : Trial.ORIGINAL;
    }

    /**
     * The finite preview may have charged one fresh key per firing. Use the
     * guaranteed remaining uses of compatible stock to propose a smaller loan.
     * This is only a hint. Overlapping rules, alternate routes, reserves and
     * non-tool uses of the same key still require physical restoration. If the
     * hint is too small, try the original ceiling and bill only actual inputs.
     */
    private void fundTool() {
        budget.compilationCheck();
        K original = tools.get(tool);
        var rule = toolChoices.get(original);
        // Prefer the fullest declared member of this exact family. A damaged
        // inventory key can precede the template's new tool in candidate order.
        K key = fullest.get(rule.id());
        BigInteger extra = preview.missingExact().get(original);
        if (trial == Trial.CAPACITY) {
            if (toolStock == null) {
                // One loan per family, even if different damage values appear
                // in the same word. Never spend its held entities twice.
                if (!ceilings.containsKey(rule.id()) || !rule.accepts(key)) { tool++; return; }
                toolStock = stock.entrySet().iterator();
                uncovered = simultaneous = opportunities = BigInteger.ZERO;
                firings = counts.entrySet().iterator();
            }
            if (firings != null) {
                if (firings.hasNext()) {
                    var batch = firings.next();
                    BigInteger width = BigInteger.ZERO;
                    for (var port : preview.recipes().get(batch.getKey()).inputs().entrySet()) {
                        budget.compilationCheck();
                        if (!external.contains(port.getKey()) && rule.accepts(port.getKey()))
                            width = width.add(BigInteger.valueOf(port.getValue()));
                    }
                    if (width.signum() > 0) {
                        uncovered = uncovered.add(width.multiply(batch.getValue()));
                        simultaneous = simultaneous.max(width);
                        opportunities = opportunities.add(batch.getValue());
                    }
                    return;
                }
                firings = null;
                if (uncovered.signum() == 0) {
                    // Keep the original capacity hint when the bounded word
                    // counter could not finish or the tool is only a seed.
                    uncovered = preview.initialExact().get(original);
                    opportunities = uncovered;
                }
            }
            if (toolStock.hasNext() && (uncovered.signum() > 0 || simultaneous.signum() > 0)) {
                K held = toolStock.next().getKey();
                if (!external.contains(held) && rule.accepts(held)) {
                    include(held);
                    long uses = rule.capacity(held);
                    if (uses > 0) {
                        var entities = PlanningInventory.exactAmount(stock, held);
                        simultaneous = simultaneous.subtract(entities);
                        uncovered = uncovered.subtract(entities.multiply(BigInteger.valueOf(uses).min(opportunities)));
                    }
                }
                return;
            }
            // One entity can pay at most one slot of any given firing.
            var uses = BigInteger.valueOf(Math.max(1, rule.capacity(key))).min(opportunities).max(BigInteger.ONE);
            var copies = uncovered.max(BigInteger.ZERO).add(uses).subtract(BigInteger.ONE).divide(uses);
            extra = ceilings.remove(rule.id()).min(copies.max(simultaneous));
            toolStock = null;
        } else if (!key.equals(original)) {
            // Undo this trial's substitution before retrying the original
            // ceiling. A different missing key can itself be the fullest.
            if (!toolChoices.containsKey(key)) {
                if (stock.containsKey(key)) supplied.put(key, PlanningInventory.exactAmount(stock, key));
                else supplied.remove(key);
            }
            key = original;
        }
        var total = PlanningInventory.exactAmount(stock, key).add(extra);
        if (trial == Trial.ORIGINAL) supplied.put(key, total);
        else if (total.signum() > 0) supplied.merge(key, total, BigInteger::max);
        include(key);
        budget.note("candidate_refill", "tool_trial=" + trial + "; extra=" + extra + "; ordinal=" + tool);
        tool++;
    }

    private void accept(GraphPlan<K> plan) {
        if (!plan.feasible()) return;
        Map<K, BigInteger> deficits = new LinkedHashMap<>();
        for (var value : plan.initialExact().entrySet()) {
            budget.compilationCheck();
            if (external.contains(value.getKey())) continue;
            if (value.getValue().compareTo(supplied.getOrDefault(value.getKey(), BigInteger.ZERO)) > 0)
                throw new IllegalStateException("Refill retry borrowed unavailable stock");
            BigInteger deficit = value.getValue().subtract(PlanningInventory.exactAmount(stock, value.getKey()));
            if (deficit.signum() > 0) deficits.put(value.getKey(), deficit);
        }
        // Only the debt annotation changed. Retain this exact funded
        // word's physical receipt and immutable indices, never a trial's
        // source labels, alternatives or seed-optimality claim.
        result = GraphPlan.ownedRefill(plan, plan.steps(), plan.recipes(), plan.initialExact(), deficits,
                deficits.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL :
                        GraphPlan.Result.INCOMPLETE_MODEL, budget.nodes());
        // The outer FULL owner verifies startup against all original
        // producers before publishing either kind of physical retry.
        if (recipient != null) recipient.selectPrimary(result);
        if (deficits.isEmpty()) done = true;
        else sources = new CapturedRefillSources<>(preview, result, budget);
        budget.note("candidate_refill", "state_refill_verified; missing_keys=" + deficits.size() + "; verified_physical_execution=true");
    }

    GraphPlan<K> result() { return result; }

    // Only terminal callers take ownership of the private label/path
    // collections. Incomplete cycles have not been committed to them.
    GraphPlan<K> finishTransfer() {
        if (sources != null && !done) result = sources.result();
        done = true;
        return result;
    }
    CompletableFuture<?> waitingFor() {
        return restoring != null ? restoring.waitingFor() : work == null ? null : work.waitingFor();
    }
    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }
    public void close() {
        if (work != null) work.close();
        if (restoring != null) restoring.close();
        if (sources != null) sources.close();
        work = null; sources = null; restoring = null;
        budget.release(memory); memory = 0;
    }
}
