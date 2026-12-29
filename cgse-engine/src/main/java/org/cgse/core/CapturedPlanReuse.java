// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Replay a single finite-capture proposal before normal domain discovery. */
final class CapturedPlanReuse<K> implements AutoCloseable {

    private record Source(String id, BigInteger total, boolean complete, List<BigInteger> ordinals) {}

    private final GraphPlan<K> previous;
    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final CapturedBounds.Order<K> order;
    private final boolean preserve;
    private final PlanningBudget budget;
    private final long started, search, compilation;
    private final PlanningBudget.Meter meter = new PlanningBudget.Meter();
    private final Map<String, Source> sources = new LinkedHashMap<>();
    private final PlanningBudget.CandidateObservation observation;

    private Iterator<Map.Entry<K, BigInteger>> inputs;
    private Iterator<Map.Entry<K, Long>> seeds;
    private Iterator<Map.Entry<String, GraphRecipe<K>>> recipes;
    private Iterator<Integer> providers;
    private GraphRecipe<K> expected;
    private String source;
    private BigInteger ordinal;
    private GraphPlan<K> word, result;
    private PlanVerification<K> verification;
    private ForceCraftProof<K> production;
    private CapturedStartupVerification<K> startup;
    private long memory;
    private int phase;

    CapturedPlanReuse(GraphPlan<K> previous, List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                      CapturedBounds.Order<K> order, boolean preserve, PlanningBudget budget, long started) {
        this.previous = previous;
        this.entries = entries;
        this.producers = producers;
        this.order = order;
        this.preserve = preserve;
        this.budget = budget;
        this.started = started;
        // Leave most of each ledger for discovery even if the stale word is very long.
        search = Math.min(32768, budget.remainingWork() / 8);
        compilation = Math.min(32768, budget.remainingCompilationWork() / 8);
        observation = budget.observeCandidate(PlanningBudget.CandidateOrigin.PLAN_REUSE);
    }

    boolean step() {
        long work = observation == null ? 0 : budget.threadTicks();
        long nanos = observation == null ? 0 : System.nanoTime();
        try (var visit = meter.enter(budget);
             var costs = budget.trace(PlanningCostTrace.Origin.PLAN_REUSE, PlanningCostTrace.Stage.VERIFY)) {
            budget.phase(PlanningBudget.Phase.VERIFY);
            if (search < 32 || compilation < 8 || meter.search() >= search || meter.compilation() >= compilation)
                return decline("local_work_limit", true);
            budget.check();
            switch (phase) {
                case 0 -> {
                    if (!previous.feasible() || !previous.missingExact().isEmpty() || previous.steps() == null ||
                            !order.target().equals(previous.target()) || order.amount() != previous.amount() ||
                            preserve != previous.preserveSeeds()) return decline("request_semantics", false);
                    long keys = previous.initialExact().size() + (long) previous.seeds().size();
                    if (keys + previous.recipes().size() > search) return decline("local_work_limit", true);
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
                        providers = producers.getOrDefault(product, List.of()).iterator();
                    } else {
                        // All immutable recipes now equal freshly decoded bindings.
                        // Drop old proof flags, counts, alternative plans and execution caches.
                        word = new GraphPlan<>(order.target(), order.amount(), preserve, previous.steps(), previous.recipes(),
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
        if (!providers.hasNext()) return decline("recipe_removed", false);
        var entry = entries.get(providers.next());
        if (!source.equals(entry.id())) return false;
        if (!expected.binding().equals(entry.binding())) return decline("recipe_binding", false);
        if (!fits(entry.recipe())) return decline("domain_work_limit", true);
        try (var domain = entry.recipe().domain(budget)) {
            if (ordinal.compareTo(domain.size()) >= 0 ||
                    !expected.equals(domain.bind(ordinal, expected.id(), entry.binding())))
                return decline("recipe_semantics", false);
            // The sparse receipt outlives the temporary domain. Include wide
            // ordinals and cardinalities in addition to the per-recipe records.
            long digits = (ordinal.bitLength() + 7L) / 8;
            if (!sources.containsKey(source)) digits += (domain.size().bitLength() + 7L) / 8;
            if (digits > 128) {
                if (!budget.tryReserveSpare(digits)) return decline("memory_admission", true);
                memory += digits;
            }
            sources.computeIfAbsent(entry.id(), key -> new Source(key, domain.size(), domain.captureComplete(),
                    new ArrayList<>())).ordinals().add(ordinal);
        }
        providers = null;
        return false;
    }

    // Domain construction and a single bind are atomic. Bound their checks before
    // starting, including the tails computed by mixed-stack binary unranking.
    private boolean fits(CapturedRecipe<K> recipe) {
        long room = compilation - meter.compilation() - 1 - recipe.outputs().size() - 4L * recipe.inputs().size();
        if (room < 0) return false;
        for (var input : recipe.inputs()) {
            budget.compilationCheck();
            int choices = input.candidates().size();
            if (choices <= 1 || !recipe.mixed(input)) continue;
            long terms = Math.min(choices - 1L, input.multiplier());
            if (terms <= 0 || (room -= terms) < 0) return false;
            if (input.multiplier() <= 1 || ordinal.compareTo(BigInteger.valueOf(choices)) < 0) continue;
            long bits = Long.SIZE - Long.numberOfLeadingZeros(input.multiplier());
            long perChoice = (terms + 2) * (bits + 4);
            if (perChoice > room / choices) return false;
            room -= choices * perChoice;
        }
        return true;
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
        if (startup != null) startup.close();
        if (production != null) production.close();
        if (verification != null) verification.close();
        budget.release(memory);
        memory = 0;
    }
}
