// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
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
    private final Map<String, List<BigInteger>> hints = new LinkedHashMap<>();
    private List<BigInteger> selected;
    private int hint;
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
            for (var id : previous.keySet()) {
                budget.check();
                int split = id.lastIndexOf('#');
                if (split < 0) return null;
                long extra = 192L + 4L * id.length();
                if (!budget.tryReserve(extra)) return null;
                repair.memory += extra;
                try {
                    String suffix = id.substring(split + 1);
                    var ordinal = new BigInteger(suffix);
                    if (ordinal.signum() < 0 || !suffix.equals(ordinal.toString())) return null;
                    repair.hints.computeIfAbsent(id.substring(0, split), ignored -> new ArrayList<>()).add(ordinal);
                } catch (NumberFormatException invalid) { return null; }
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
                    selected = hints.getOrDefault(source.id(), List.of());
                    hint = 0;
                    if (selected.size() > 128 - recipes.size()) return finish("support_limit");
                }
                boolean known = hint < selected.size();
                BigInteger ordinal = known ? selected.get(hint++) : extraChoice(source.recipe());
                if (ordinal != null) {
                    if (ordinal.compareTo(domain.size()) >= 0) return finish("changed_domain");
                    if (recipes.size() == 128) return finish("support_limit");
                    long idBytes = 128L + 2L * source.id().length() + ordinal.bitLength();
                    if (!budget.tryReserve(idBytes)) return finish("workspace");
                    memory += idBytes;
                    String id = source.id() + "#" + ordinal;
                    // Re-resolve every hint against the current physical rows.
                    // Transfer the binding's existing reservation to this repair.
                    long mark = domain.markResolved();
                    var recipe = domain.bind(ordinal, id, source.binding());
                    memory += domain.transferResolved(mark);
                    ports += recipe.slots().size() + recipe.outputs().size();
                    if (ports > 2048) return finish("port_limit");
                    recipes.add(recipe);
                    if (known) matched++;
                }
                if (!known) {
                    domain.close(); domain = null; selected = null; entry++;
                }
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

    /** Add at most one new binding per source. A repeated funded choice
     * would add no column. In that case, spend the current support's finite
     * inputs in a private ledger and ask for one firing from the remainder.
     * This is only a ranking hint. The count model still uses the original
     * stock, exact lower bounds and full execution checks. */
    private BigInteger extraChoice(CapturedRecipe<K> source) {
        if (domain.size().compareTo(BigInteger.valueOf(selected.size())) <= 0) return null;
        if (domain.size().equals(BigInteger.ONE)) return BigInteger.ZERO;
        var choice = CapturedBindingChoice.select(source, domain, stock, external, GraphMode.FULL, budget);
        if (choice == null || !selected.contains(choice)) return choice;

        // Leave space for all remaining prior hints and one choice per
        // later source. Do not let this retry start a new search allowance.
        int first = recipes.size() - selected.size();
        if (recipes.size() + (previous.size() - matched) + (entries.size() - entry - 1) >= 128) return null;
        long inputs = 0;
        for (int i = first; i < recipes.size(); i++) {
            budget.check();
            inputs += recipes.get(i).inputs().size();
        }
        long scratch = 256L + 192L * inputs;
        if (2L * inputs + source.structuralSize() > (allowance - (budget.nodes() - started)) / 2 ||
                !budget.tryReserve(scratch)) return null;
        try {
            var left = new LinkedHashMap<K, BigInteger>();
            for (int i = first; i < recipes.size(); i++) {
                var recipe = recipes.get(i);
                BigInteger runs = null;
                for (var input : recipe.inputs().entrySet()) {
                    budget.check();
                    K key = input.getKey();
                    long net = input.getValue() - recipe.outputs().getOrDefault(key, 0L);
                    if (net <= 0 || external.contains(key)) continue;
                    var have = left.computeIfAbsent(key, k -> PlanningInventory.exactAmount(stock, k));
                    var lots = have.divide(BigInteger.valueOf(net));
                    runs = runs == null ? lots : runs.min(lots);
                }
                if (runs == null || runs.signum() == 0) continue;
                // Deplete a limiting resource in bulk, even for very large
                // lots. Never credit outputs of an unverified firing.
                for (var input : recipe.inputs().entrySet()) {
                    budget.check();
                    K key = input.getKey();
                    long net = input.getValue() - recipe.outputs().getOrDefault(key, 0L);
                    if (net > 0 && !external.contains(key))
                        left.put(key, left.get(key).subtract(runs.multiply(BigInteger.valueOf(net))));
                }
            }
            if (left.isEmpty() || budget.nodes() - started >= allowance) return null;
            var extra = domain.payable(key -> external.contains(key) ? null :
                    left.containsKey(key) ? left.get(key) : PlanningInventory.exactAmount(stock, key));
            return extra == null || selected.contains(extra) ? null : extra;
        } finally { budget.release(scratch); }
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
