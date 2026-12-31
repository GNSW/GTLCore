// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Replay a single finite-capture proposal against the current domain. */
final class CapturedPlanReuse<K> implements AutoCloseable {

    private record Source(String id, BigInteger total, boolean complete, List<BigInteger> ordinals) {}

    private final GraphPlan<K> previous;
    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final CapturedBounds.Order<K> order;
    private final boolean preserve;
    private final PlanningBudget budget;
    private final long started;
    private final boolean allowRebind;
    private final Map<String, Source> sources = new LinkedHashMap<>();
    private final PlanningBudget.CandidateObservation observation;

    private Iterator<Map.Entry<K, BigInteger>> inputs;
    private Iterator<Map.Entry<K, Long>> seeds;
    private Iterator<Map.Entry<String, GraphRecipe<K>>> recipes;
    private Iterator<Integer> providers;
    private GraphRecipe<K> expected;
    private boolean repair;
    private final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();
    private final Map<String, String> renamed = new LinkedHashMap<>();
    private PlanRewrite.Cursor rewrite;
    private String source;
    private BigInteger ordinal;
    private GraphPlan<K> word, result;
    private PlanVerification<K> verification;
    private ForceCraftProof<K> production;
    private CapturedStartupVerification<K> startup;
    private long memory, probes;
    private int phase;

    CapturedPlanReuse(GraphPlan<K> previous, List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                      CapturedBounds.Order<K> order, boolean preserve, PlanningBudget budget, long started) {
        this(previous, entries, producers, order, preserve, budget, started, false);
    }

    CapturedPlanReuse(GraphPlan<K> previous, List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                      CapturedBounds.Order<K> order, boolean preserve, PlanningBudget budget, long started, boolean allowRebind) {
        this.allowRebind = allowRebind;
        this.previous = previous;
        this.entries = entries;
        this.producers = producers;
        this.order = order;
        this.preserve = preserve;
        this.budget = budget;
        this.started = started;
        observation = budget.observeCandidate(PlanningBudget.CandidateOrigin.PLAN_REUSE);
    }

    boolean expanded() {
        return rewrite != null || probes > previous.recipes().size() || verification != null && verification.expanded();
    }

    boolean step() {
        long work = observation == null ? 0 : budget.threadTicks();
        long nanos = observation == null ? 0 : System.nanoTime();
        try (var costs = budget.trace(PlanningCostTrace.Origin.PLAN_REUSE, PlanningCostTrace.Stage.VERIFY)) {
            budget.phase(PlanningBudget.Phase.VERIFY);
            budget.check();
            switch (phase) {
                case 0 -> {
                    if (!previous.feasible() || !previous.missingExact().isEmpty() || previous.steps() == null ||
                            !order.target().equals(previous.target()) || order.amount() != previous.amount() ||
                            preserve != previous.preserveSeeds()) return decline("request_semantics", false);
                    long keys = previous.initialExact().size() + (long) previous.seeds().size();
                    long bytes = 2048L + 640L * previous.recipes().size() + 192L * keys;
                    if (!budget.tryReserveSpare(bytes)) return decline("memory_admission", true);
                    memory = bytes;
                    inputs = previous.initialExact().entrySet().iterator();
                    seeds = order.required().entrySet().iterator();
                    recipes = previous.recipes().entrySet().iterator();
                    phase = 1;
                }
                case 1 -> {
                    if (inputs.hasNext()) {
                        var input = inputs.next();
                        if (!order.external().contains(input.getKey()) &&
                                input.getValue().compareTo(PlanningInventory.exactAmount(order.stock(), input.getKey())) > 0)
                            return decline("stock", false);
                    } else if (seeds.hasNext()) {
                        var seed = seeds.next();
                        if (previous.seeds().getOrDefault(seed.getKey(), 0L) < seed.getValue())
                            return decline("required_seeds", false);
                    } else phase = 2;
                }
                case 2 -> {
                    if (providers != null) return match();
                    if (recipes.hasNext()) {
                        var next = recipes.next();
                        String id = next.getKey();
                        expected = next.getValue();
                        if (expected == null || !expected.id().equals(id)) return decline("recipe_id", false);
                        int split = id.lastIndexOf('#');
                        if (split < 0 || id.length() - split > 1025) return decline("recipe_id", false);
                        source = id.substring(0, split);
                        ordinal = new BigInteger(id.substring(split + 1));
                        if (ordinal.signum() < 0 || !id.equals(source + "#" + ordinal)) return decline("recipe_id", false);
                        K product = expected.executionOutputs().keySet().iterator().next();
                        repair = false;
                        providers = producers.getOrDefault(product, List.of()).iterator();
                    } else {
                        // All immutable recipes now equal freshly decoded bindings.
                        // Drop old proof flags, counts, alternative plans and execution caches.
                        var steps = previous.steps();
                        if (!renamed.isEmpty()) {
                            if (rewrite == null) rewrite = ReplanProposal.rename(steps, renamed, budget);
                            if (!rewrite.step()) return false;
                            steps = rewrite.take(bytes -> memory += bytes);
                        }
                        word = new GraphPlan<>(order.target(), order.amount(), preserve, steps, bindings,
                                previous.initialExact(), previous.seeds(), Map.of(),
                                GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, 0, 0);
                        verification = PlanVerification.delivery(word, budget, order.force());
                        phase = 3;
                    }
                }
                case 3 -> {
                    if (!verification.step()) return false;
                    if (order.force()) {
                        production = new ForceCraftProof<>(word, verification, order.required(), budget);
                        phase = 4;
                    } else return checkStartup();
                }
                case 4 -> {
                    if (!production.step()) return false;
                    if (!production.proved()) return decline("force_craft_" + production.outcome(),
                            production.feedback() == CandidateFeedback.INCONCLUSIVE);
                    return checkStartup();
                }
                case 5 -> {
                    if (!startup.step()) return false;
                    if (!startup.accepted()) return decline("seed_startup_" + startup.reason(), true);
                    return accept();
                }
                default -> throw new IllegalStateException("Invalid captured reuse phase");
            }
            return false;
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return decline("invalid_witness", false);
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() == PlanningBudget.Limit.MEMORY_LIMIT) return decline("memory_limit", true);
            throw limit;
        } finally {
            if (observation != null) observation.visit(work, nanos);
        }
    }

    private boolean match() {
        // Enumerate only providers of an actual machine output, including container returns.
        if (!providers.hasNext()) {
            if (!allowRebind || repair) return decline("recipe_removed", false);
            repair = true;
            K product = expected.executionOutputs().keySet().iterator().next();
            providers = producers.getOrDefault(product, List.of()).iterator();
            return false;
        }
        probes++;
        var entry = entries.get(providers.next());
        if (!repair && !source.equals(entry.id())) return false;
        if (!repair && !expected.binding().equals(entry.binding()))
            return allowRebind ? false : decline("recipe_binding", false);
        try (var domain = entry.recipe().domain(budget)) {
            // Retain the selected alternative. A single-choice replacement
            // has only the zero ordinal. Never enumerate a Cartesian domain.
            var selected = repair && domain.size().equals(BigInteger.ONE) ? BigInteger.ZERO : ordinal;
            if (selected.compareTo(domain.size()) >= 0)
                return allowRebind ? false : decline("recipe_semantics", false);
            var current = domain.bind(selected, entry.id() + "#" + selected, entry.binding());
            if (repair ? !ReplanProposal.sameContract(expected, current) : !expected.equals(current))
                return allowRebind ? false : decline("recipe_semantics", false);
            if (!current.id().equals(expected.id())) renamed.put(expected.id(), current.id());
            if (bindings.putIfAbsent(current.id(), current) != null) {
                providers = null;
                return false;
            }
            // The sparse receipt outlives the temporary domain. Include wide
            // ordinals and cardinalities in addition to the per-recipe records.
            long digits = (selected.bitLength() + 7L) / 8;
            if (!sources.containsKey(entry.id())) digits += (domain.size().bitLength() + 7L) / 8;
            if (digits > 128) {
                if (!budget.tryReserveSpare(digits)) return decline("memory_admission", true);
                memory += digits;
            }
            sources.computeIfAbsent(entry.id(), key -> new Source(key, domain.size(), domain.captureComplete(),
                    new ArrayList<>())).ordinals().add(selected);
        }
        providers = null;
        return false;
    }

    private boolean checkStartup() {
        if (!preserve) return accept();
        startup = new CapturedStartupVerification<>(entries, producers, word, order.stock(), order.external(), budget, false);
        phase = 5;
        return false;
    }

    private boolean accept() {
        result = word.replayed(verification, budget.nodes(), System.nanoTime() - started);
        budget.note("plan_reuse", "accepted; captured_recipes=" + result.recipes().size());
        if (observation != null) observation.finish(PlanningBudget.CandidateOutcome.ACCEPTED);
        return true;
    }

    private boolean decline(String reason, boolean limited) {
        budget.note("plan_reuse", "declined; reason=" + reason + "; captured=true");
        if (observation != null) observation.finish(limited ? PlanningBudget.CandidateOutcome.INCONCLUSIVE :
                PlanningBudget.CandidateOutcome.REJECTED);
        return true;
    }

    GraphPlan<K> result() { return result; }

    List<CapturedCatalog.DomainCoverage> domains() {
        return sources.values().stream().map(s -> new CapturedCatalog.DomainCoverage(
                s.id(), BigInteger.ZERO, s.total(), s.ordinals(), s.complete())).toList();
    }

    @Override public void close() {
        if (observation != null) observation.finish(PlanningBudget.CandidateOutcome.ABANDONED);
        if (rewrite != null) rewrite.close();
        if (startup != null) startup.close();
        if (production != null) production.close();
        if (verification != null) verification.close();
        budget.release(memory);
        memory = 0;
    }
}
