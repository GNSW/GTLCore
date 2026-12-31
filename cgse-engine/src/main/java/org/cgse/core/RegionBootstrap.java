// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Two possible starts for a selected regional word: order its exact counts
 * against held stock, or make its opening before the original word. Neither
 * search prices hypothetical seed subsets or closes the production domain. */
final class RegionBootstrap<K> implements AutoCloseable {
    private final Map<String, GraphRecipe<K>> bindings;
    private final Set<K> produced;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final AnytimeQueue orders;
    private final RegionSelection.Choice<K> original;
    private final Map<K, BigInteger> opening = new LinkedHashMap<>(), goals = new LinkedHashMap<>();
    private final Set<K> supplied = new LinkedHashSet<>();
    private final Iterator<GraphRecipe<K>> rows;
    private final PlanStep program;
    private SequenceSummary<K> summary;
    private RegionSelection.Choice<K> result;
    private IncumbentOrder<K> fixed;
    private DemandExpansion<K> prefix;
    private SummaryComputation<K> check;
    private PlanStep trial;
    private long memory;
    private boolean done;

    RegionBootstrap(Map<String, GraphRecipe<K>> bindings, Set<K> produced, RegionSelection.Choice<K> original,
                    Map<K, Long> stock, Set<K> external, PlanningBudget budget) {
        this.bindings = bindings;
        this.produced = produced;
        this.original = result = original;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
        this.orders = new AnytimeQueue(budget);
        rows = bindings.values().iterator();
        program = PlanStep.repeat(original.body(), original.runs());
        done = !reserve(1024L + 512L * produced.size());
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    boolean step() {
        if (done) return true;
        String detail = budget.failureDetail();
        try {
            budget.checkpoint();
            if (summary == null) return prepare();
            if (check != null) {
                if (!check.step()) return false;
                var candidate = check.result();
                check.close();
                check = null;
                if (accept(candidate)) return done = true;
                trial = null;
            }
            var next = orders.select();
            if (next == null) return done = true;
            try (var turn = next.begin()) {
                if (next.key() == fixed) {
                    if (!fixed.step()) return false;
                    trial = fixed.word();
                    fixed.close();
                    fixed = null;
                    if (trial != null) check = SummaryComputation.borrowed(trial, bindings, budget);
                } else {
                    if (!prefix.step()) return false;
                    var start = prefix.result();
                    prefix.close();
                    prefix = null;
                    if (start != null) {
                        trial = new PlanStep.Sequence(List.of(start, program));
                        check = new SummaryComputation<>(trial, bindings, budget, Map.of(program, summary));
                    }
                }
                next.finish();
            }
            return false;
        } catch (PlanningBudget.Exhausted stop) {
            if (stop.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw stop;
            budget.failureDetail(detail);
            return done = true;
        }
    }

    private boolean prepare() {
        if (rows.hasNext()) {
            for (K key : rows.next().inputs().keySet()) {
                budget.check();
                if (!produced.contains(key) && !supplied.contains(key)) {
                    if (!reserve(96)) return done = true;
                    supplied.add(key);
                }
            }
            return false;
        }
        budget.operations(PlanningBudget.Operation.INTEGER, original.runs().bitLength(),
                original.summary().delta().size());
        summary = original.summary().repeat(original.runs());
        for (K key : produced) {
            budget.check();
            // Upstream inputs and net consumables remain real debits in the
            // full word. Only the regional ordering may assume their supply.
            if (external.contains(key) || summary.delta(key).signum() < 0) {
                supplied.add(key);
                continue;
            }
            var held = PlanningInventory.exactAmount(stock, key);
            if (held.signum() > 0) opening.put(key, held);
            if (summary.required(key).signum() > 0) goals.put(key, summary.required(key));
        }
        if (goals.isEmpty()) return done = true;
        fixed = new IncumbentOrder<>(program, bindings, opening, Map.of(), supplied, GraphMode.FULL, budget);
        orders.add(fixed);
        prefix = new DemandExpansion<>(bindings, opening, goals, supplied, budget).protectFinalGoals();
        orders.add(prefix);
        return false;
    }

    private boolean accept(SequenceSummary<K> candidate) {
        var reserve = new LinkedHashMap<K, Long>();
        for (K key : produced) {
            budget.check();
            var gain = candidate.delta(key);
            var promised = summary.delta(key);
            if (promised.signum() > 0 && gain.compareTo(promised) < 0) return false;
            if (gain.signum() < 0 && (!supplied.contains(key) || original.seeds().containsKey(key))) return false;
            if (external.contains(key) || gain.signum() < 0) continue;
            var required = candidate.required(key);
            if (required.signum() == 0) continue;
            if (required.compareTo(ExactAmounts.LONG_MAX) > 0 ||
                    required.compareTo(PlanningInventory.exactAmount(stock, key)) > 0) return false;
            reserve.put(key, required.longValueExact());
        }
        result = new RegionSelection.Choice<>(trial, candidate, BigInteger.ONE, PlanningInventory.orderedCopy(reserve));
        return true;
    }

    RegionSelection.Choice<K> result() { return result; }

    @Override public void close() {
        if (check != null) check.close();
        if (fixed != null) fixed.close();
        if (prefix != null) prefix.close();
        check = null;
        fixed = null;
        prefix = null;
        budget.release(memory);
        memory = 0;
    }
}
