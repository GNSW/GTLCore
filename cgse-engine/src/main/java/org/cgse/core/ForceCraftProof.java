// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Checks a completed witness's production obligation; failure only rejects that witness. */
final class ForceCraftProof<K> implements AutoCloseable {
    enum Outcome {
        PROVED, NON_PRODUCTIVE, OUTPUT_SHORTFALL, BATCH_SEMANTICS,
        MEMORY_LIMIT, RELAXATION_INCONCLUSIVE
    }

    private enum Phase { RATIO, RECIPE, BALANCES, PROPAGATE, STARTUP, COUNTEREXAMPLE, DONE }
    private final PlanningBudget budget;
    private final GraphPlan<K> plan;
    private final Map<K, Long> mandatory;
    private final BigInteger net, amount, cap;
    private final List<GraphRecipe<K>> recipes = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private final Map<K, Map<Integer, BigInteger>> consumed = new LinkedHashMap<>();
    private final Map<Integer, BigInteger> produced = new LinkedHashMap<>();
    private final BitSet startup = new BitSet();
    private Map<String, BigInteger> counts;
    private Iterator<Map.Entry<String, BigInteger>> patterns;
    private Iterator<Map.Entry<K, Map<Integer, BigInteger>>> balances;
    private Iterator<Map.Entry<K, Long>> inputs;
    private CountQuickSolve counterexample;
    private CountBounds propagating;
    private BigInteger[] low, high;
    private long memory, terms;
    private int index;
    private boolean sufficient = true, batched, added;
    private Phase phase = Phase.RATIO;
    private Outcome outcome;

    ForceCraftProof(GraphPlan<K> plan, PlanVerification<K> verified, Map<K, Long> mandatorySeeds, PlanningBudget budget) {
        this.plan = plan;
        this.budget = budget;
        mandatory = mandatorySeeds;
        amount = BigInteger.valueOf(plan.amount());
        cap = amount.subtract(BigInteger.ONE);
        try (var costs = budget.trace(PlanningCostTrace.Stage.FORCE_CHECK)) {
            if (!verified.sameFunding(plan)) throw new IllegalArgumentException("Unverified production word");
            net = verified.verifiedDelta(plan.target());
            // Physical net gain cannot exceed gross output. Reusable returns
            // alone cannot discharge even one unit of a fresh order.
            if (net.compareTo(amount) >= 0) finish(Outcome.PROVED);
            else if (net.signum() <= 0) finish(Outcome.NON_PRODUCTIVE);
            else if (verified.physicalProduced(plan.target()).compareTo(amount) < 0) finish(Outcome.OUTPUT_SHORTFALL);
            else {
                counts = verified.patternCounts();
                patterns = counts.entrySet().iterator();
            }
        }
    }

    boolean step() {
        if (phase == Phase.DONE) return true;
        try (var costs = budget.trace(PlanningCostTrace.Stage.FORCE_CHECK)) {
            budget.checkpoint();
            do {
                switch (phase) {
                    case RATIO -> ratio();
                    case RECIPE -> recipe();
                    case BALANCES -> balance();
                    case PROPAGATE -> {
                        if (!propagating.step()) return false;
                        if (propagating.blocked()) return finish(Outcome.PROVED);
                        if (propagating.declined()) return finish(Outcome.MEMORY_LIMIT);
                        propagating.close();
                        propagating = null;
                        index = 0;
                        added = false;
                        phase = Phase.STARTUP;
                    }
                    case STARTUP -> startup();
                    case COUNTEREXAMPLE -> {
                        if (!counterexample.step()) return false;
                        // This relaxation can only refute a smaller submultiset
                        // of the checked word. No counts leave this proof.
                        return finish(counterexample.infeasible() ? Outcome.PROVED : Outcome.RELAXATION_INCONCLUSIVE);
                    }
                    default -> throw new IllegalStateException();
                }
            } while (phase != Phase.DONE && budget.continueTurn());
            return phase == Phase.DONE;
        }
    }

    private void ratio() {
        if (patterns.hasNext()) {
            budget.check();
            var recipe = plan.recipes().get(patterns.next().getKey());
            terms += recipe.inputs().size() + (long) recipe.outputs().size();
            batched |= recipe.batchSensitiveInputs();
            if (!sufficient) return;
            // A firing above cap cannot occur in a smaller submultiset.
            // If every remaining gain/output ratio is below net/cap,
            // no combination can preserve this gain.
            long gain = RecipeCountModel.change(recipe, plan.target());
            long output = recipe.executionOutputs().getOrDefault(plan.target(), 0L);
            sufficient = gain <= 0 || output >= plan.amount() || BigInteger.valueOf(gain).multiply(cap)
                    .compareTo(net.multiply(BigInteger.valueOf(output))) < 0;
            return;
        }
        if (sufficient) { finish(Outcome.PROVED); return; }
        if (batched) { finish(Outcome.BATCH_SEMANTICS); return; }
        long fixed = 2048L + 512L * counts.size() + 192L * mandatory.size();
        if (terms > (Long.MAX_VALUE - fixed) / 384 || !reserve(fixed + 384L * terms)) {
            finish(Outcome.MEMORY_LIMIT);
            return;
        }
        low = new BigInteger[counts.size()];
        high = new BigInteger[counts.size()];
        patterns = counts.entrySet().iterator();
        phase = Phase.RECIPE;
    }

    private void recipe() {
        if (!patterns.hasNext()) {
            consumed.computeIfAbsent(plan.target(), unused -> new LinkedHashMap<>());
            for (K key : mandatory.keySet()) {
                budget.check();
                consumed.computeIfAbsent(key, unused -> new LinkedHashMap<>());
            }
            balances = consumed.entrySet().iterator();
            phase = Phase.BALANCES;
            return;
        }
        budget.check();
        var pattern = patterns.next();
        var recipe = plan.recipes().get(pattern.getKey());
        int id = recipes.size();
        recipes.add(recipe);
        // Both propagation and integer replay own these exact endpoints.
        low[id] = BigInteger.ZERO;
        high[id] = pattern.getValue();
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            consumed.computeIfAbsent(input.getKey(), unused -> new LinkedHashMap<>())
                    .put(id, BigInteger.valueOf(input.getValue()));
        }
        for (var output : recipe.outputs().entrySet()) {
            budget.check();
            consumed.computeIfAbsent(output.getKey(), unused -> new LinkedHashMap<>())
                    .merge(id, BigInteger.valueOf(output.getValue()).negate(), BigInteger::add);
        }
        long actual = recipe.executionOutputs().getOrDefault(plan.target(), 0L);
        if (actual > 0) produced.put(id, BigInteger.valueOf(actual));
    }

    private void balance() {
        if (!balances.hasNext()) {
            rows.add(new ExactLinearProgram.Constraint(produced, cap));
            propagate();
            return;
        }
        budget.check();
        var entry = balances.next();
        K key = entry.getKey();
        BigInteger initial = plan.initialExact().getOrDefault(key, BigInteger.ZERO);
        // An optional coproduct cannot make a turnover loop mandatory.
        BigInteger goal = BigInteger.valueOf(mandatory.getOrDefault(key, 0L));
        if (key.equals(plan.target())) goal = goal.add(amount).max(initial.add(net));
        rows.add(new ExactLinearProgram.Constraint(entry.getValue(), initial.subtract(goal)));
    }

    private void propagate() {
        propagating = CountBounds.propagateInto(low, high, rows, budget);
        phase = Phase.PROPAGATE;
    }

    private void startup() {
        if (index == recipes.size()) {
            if (added) propagate();
            else {
                counterexample = new CountQuickSolve(rows, low, high, budget, false, false);
                phase = Phase.COUNTEREXAMPLE;
            }
            return;
        }
        if (inputs == null) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (startup.get(index) || low[index].signum() == 0) { index++; return; }
            startup.set(index);
            inputs = recipes.get(index).inputs().entrySet().iterator();
        }
        if (!inputs.hasNext()) {
            inputs = null;
            index++;
            return;
        }
        budget.check();
        var input = inputs.next();
        BigInteger shortage = BigInteger.valueOf(input.getValue())
                .subtract(plan.initialExact().getOrDefault(input.getKey(), BigInteger.ZERO));
        if (shortage.signum() <= 0) return;
        // Only other producers can fund this required recipe's first firing.
        // Reuse the exact sparse incidence row for this input.
        var gains = new LinkedHashMap<Integer, BigInteger>();
        if (!reserve(128)) { finish(Outcome.MEMORY_LIMIT); return; }
        for (var term : consumed.get(input.getKey()).entrySet()) {
            budget.check();
            if (term.getKey() != index && term.getValue().signum() < 0) {
                if (!reserve(96)) { finish(Outcome.MEMORY_LIMIT); return; }
                gains.put(term.getKey(), term.getValue());
            }
        }
        rows.add(new ExactLinearProgram.Constraint(gains, shortage.negate()));
        added = true;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    private boolean finish(Outcome result) {
        phase = Phase.DONE;
        outcome = result;
        return true;
    }

    boolean proved() { return outcome == Outcome.PROVED; }

    Outcome outcome() {
        if (phase != Phase.DONE) throw new IllegalStateException("Production proof is still running");
        return outcome;
    }

    CandidateFeedback feedback() {
        return switch (outcome()) {
            case PROVED -> CandidateFeedback.ACCEPTED;
            case NON_PRODUCTIVE, OUTPUT_SHORTFALL -> CandidateFeedback.REJECTED;
            default -> CandidateFeedback.INCONCLUSIVE;
        };
    }

    @Override
    public void close() {
        if (propagating != null) propagating.close();
        propagating = null;
        if (counterexample != null) counterexample.close();
        counterexample = null;
        budget.release(memory);
        memory = 0;
    }
}
