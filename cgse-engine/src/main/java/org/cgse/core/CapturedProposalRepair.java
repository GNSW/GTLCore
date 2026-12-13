// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fund auxiliary count lower bounds under the current captured rows.
 * Restricted failure is inconclusive; only a newly verified program escapes. */
final class CapturedProposalRepair<K> implements AutoCloseable {
    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<String, BigInteger> previous;
    private final K target;
    private final long amount, started, allowance;
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final boolean preserve, force;
    private final PlanningBudget budget;
    private final List<GraphRecipe<K>> recipes = new ArrayList<>();
    private final Map<String, BigInteger> counts = new LinkedHashMap<>();
    private CapturedRecipeDomain<K> domain;
    private final Map<String, ArrayDeque<BigInteger>> hints = new LinkedHashMap<>();
    private ArrayDeque<BigInteger> selected;
    private RecipeCountModel<K> model;
    private CountLcg search;
    private CapturedFlowWitness<K> witness;
    private GraphPlan<K> result;
    private long memory, ports;
    private int entry, matched;
    private boolean done;

    static <K> CapturedProposalRepair<K> create(List<CapturedCatalog.Entry<K>> entries, Map<String, BigInteger> previous,
            K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> seeds,
            boolean preserve, boolean force, PlanningBudget budget) {
        return create(entries, previous, target, amount, stock, external, seeds, preserve, force, budget, Long.MAX_VALUE);
    }

    /** Additional activation lower bounds are also positive-only hints.
     * The caller's end-to-end trial allowance includes this count search. */
    static <K> CapturedProposalRepair<K> create(List<CapturedCatalog.Entry<K>> entries, Map<String, BigInteger> previous,
            K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> seeds,
            boolean preserve, boolean force, PlanningBudget budget, long maximumWork) {
        if (previous == null || previous.isEmpty() || previous.size() > 128 || entries.size() > 128 || budget.remainingWork() < 16_384)
            return null;
        if (maximumWork < 1024) return null;
        var repair = new CapturedProposalRepair<>(entries, previous, target, amount, stock, external, seeds, preserve, force, budget, maximumWork);
        boolean retained = false;
        try {
            long bytes = 1024L + 192L * previous.size();
            for (var count : previous.values()) {
                budget.check();
                if (count.signum() < 0) return null;
                bytes += (count.bitLength() + 7L) / 8;
            }
            if (!budget.tryReserve(bytes)) return null;
            repair.memory = bytes;
            if (budget.nextEnabled()) {
                for (var id : previous.keySet()) {
                    budget.check();
                    int split = id.lastIndexOf('#');
                    if (split < 0) return null;
                    long extra = 192L + 4L * id.length();
                    if (!budget.tryReserve(extra)) return null;
                    repair.memory += extra;
                    try {
                        var ordinal = new BigInteger(id.substring(split + 1));
                        if (ordinal.signum() < 0) return null;
                        repair.hints.computeIfAbsent(id.substring(0, split), ignored -> new ArrayDeque<>()).add(ordinal);
                    } catch (NumberFormatException invalid) { return null; }
                }
            }
            retained = true;
            return repair;
        } finally { if (!retained) repair.close(); }
    }

    private CapturedProposalRepair(List<CapturedCatalog.Entry<K>> entries, Map<String, BigInteger> previous,
            K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> seeds,
            boolean preserve, boolean force, PlanningBudget budget, long maximumWork) {
        this.entries = entries; this.previous = previous; this.target = target; this.amount = amount;
        this.stock = stock; this.external = external; this.seeds = seeds; this.preserve = preserve; this.force = force; this.budget = budget;
        started = budget.nodes(); allowance = Math.min(maximumWork, Math.min(65_536, budget.remainingWork() / 16));
    }

    boolean step() {
        if (done) return true;
        budget.checkpoint();
        if (budget.nodes() - started >= allowance) return finish("local_limit");
        try {
            if (witness != null) {
                if (!witness.step()) return false;
                result = witness.result();
                return finish(result == null ? "unexecutable" : "verified");
            }
            if (search != null) {
                if (!search.step()) return false;
                var values = search.counts();
                if (values == null) return finish("restricted_search");
                for (int i = 0; i < values.length; i++) { budget.check(); counts.put(recipes.get(i).id(), values[i]); }
                search.close(); search = null;
                model.close(); model = null;
                witness = new CapturedFlowWitness<>(recipes, counts, target, amount, stock, external, seeds, preserve, force, budget);
                return false;
            }
            if (entry < entries.size()) {
                var source = entries.get(entry);
                if (domain == null) {
                    domain = source.recipe().domain(budget);
                    if (budget.nextEnabled()) {
                        selected = hints.remove(source.id());
                        if (selected == null) selected = new ArrayDeque<>();
                        // State support repairs are FULL-only hints. Reuse the
                        // previously selected support and at most one current
                        // inventory choice, independent of domain cardinality.
                        if (domain.size().signum() > 0) {
                            var choice = domain.size().equals(BigInteger.ONE) ? BigInteger.ZERO :
                                    CapturedBindingChoice.select(source.recipe(), domain, stock, external, GraphMode.FULL, budget);
                            if (choice != null && !selected.contains(choice)) selected.add(choice);
                        }
                        if (selected.size() > 128 - recipes.size()) return finish("support_limit");
                    } else if (domain.size().compareTo(BigInteger.valueOf(128 - recipes.size())) > 0) return finish("domain_limit");
                }
                if (budget.nextEnabled() ? selected.isEmpty() : !domain.hasNext()) {
                    domain.close(); domain = null; selected = null; entry++; return false;
                }
                BigInteger ordinal = budget.nextEnabled() ? selected.removeFirst() : domain.coveredPrefix();
                if (ordinal.compareTo(domain.size()) >= 0) return finish("changed_domain");
                var value = budget.nextEnabled() ? domain.resolve(ordinal) : domain.next();
                ports += value.slots().size() + value.outputs().size();
                if (ports > 2048) return finish("port_limit");
                long bytes = 384L + 256L * (value.slots().size() + value.outputs().size());
                if (!budget.tryReserve(bytes)) return finish("workspace");
                memory += bytes;
                String id = source.id() + "#" + ordinal;
                // Re-resolve slots and outputs after the feedback revision.
                // The old ID supplies only a lower-bound hint, never semantics.
                recipes.add(new GraphRecipe<>(id, source.binding(), value.slots(), value.outputs()));
                if (previous.containsKey(id)) matched++;
                return false;
            }
            if (matched != previous.size()) return finish("changed_domain");
            var goals = new LinkedHashMap<K, BigInteger>();
            seeds.forEach((key, value) -> { budget.check(); goals.put(key, BigInteger.valueOf(value)); });
            goals.merge(target, BigInteger.valueOf(amount), BigInteger::add);
            model = RecipeCountModel.forShell(recipes, goals, stock, external, budget);
            if (model == null) return finish("workspace");
            BigInteger[] lower = new BigInteger[recipes.size()], upper = new BigInteger[recipes.size()];
            for (int i = 0; i < lower.length; i++) { budget.check(); lower[i] = previous.getOrDefault(recipes.get(i).id(), BigInteger.ZERO); }
            // Null upper bounds stay unbounded. These speculative lower bounds
            // cannot exclude any canonical solution or enter a later request.
            search = new CountLcg(model.constraints, lower, upper, budget, Math.min(32_768, allowance / 2));
            return false;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            return finish("workspace");
        } catch (ArithmeticException unrepresentable) {
            // This scout also visits unused variants. Their long-valued port
            // limits must not prevent a fresh solve on a different support.
            return finish("unrepresentable_variant");
        }
    }

    private boolean finish(String reason) {
        budget.note("candidate_state_repair", "result=" + reason + "; recipes=" + recipes.size() +
                "; work=" + (budget.nodes() - started) + "; negative_proofs=false");
        close(); return true;
    }

    GraphPlan<K> result() { return result; }

    @Override public void close() {
        if (domain != null) domain.close(); domain = null;
        if (search != null) search.close(); search = null;
        if (model != null) model.close(); model = null;
        if (witness != null) witness.close(); witness = null;
        hints.clear(); selected = null;
        recipes.clear(); counts.clear(); budget.release(memory); memory = 0; done = true;
    }
}
