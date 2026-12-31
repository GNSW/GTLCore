// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** A proposal with the incumbent's exact multiplicities and a different
 * opening marking. No outcome excludes another ordering or count vector. */
final class IncumbentOrder<K> implements AutoCloseable {
    private GraphPlan<K> plan;
    private final PlanStep program;
    private final Map<String, GraphRecipe<K>> bindings;
    private final Map<K, BigInteger> opening, goals;
    private final Set<K> external;
    private final GraphMode mode;
    private final PlanningBudget budget;
    private PlanCountComputation indexing;
    private CountScheduleInput<K> input;
    private CountSchedule<K> schedule;
    private long bytes;

    private Iterator<Map.Entry<String, BigInteger>> counts;
    private List<GraphRecipe<K>> active;
    private BigInteger[] vector;
    private LinkedHashMap<K, BigInteger> net;
    private Iterator<K> pendingGoals;
    private Iterator<Map.Entry<K, Long>> ports;
    private Iterator<Map.Entry<K, BigInteger>> balances;
    private BigInteger multiplier;
    private long inventoryBytes;

    /** The owner keeps the opening and goals unchanged through close. */
    IncumbentOrder(GraphPlan<K> plan, Map<K, BigInteger> opening, Map<K, BigInteger> goals,
                   Set<K> external, GraphMode mode, PlanningBudget budget) {
        this(plan.steps(), plan.recipes(), opening, goals, external, mode, budget);
        this.plan = plan;
    }

    IncumbentOrder(PlanStep program, Map<String, GraphRecipe<K>> bindings,
                   Map<K, BigInteger> opening, Map<K, BigInteger> goals, Set<K> external,
                   GraphMode mode, PlanningBudget budget) {
        this.program = program;
        this.bindings = bindings;
        this.opening = opening;
        this.goals = goals;
        this.external = external;
        this.mode = mode;
        this.budget = budget;
    }

    boolean step() {
        if (schedule != null) return schedule.step();
        if (counts == null) {
            var known = plan == null ? null : plan.knownPatternTimes();
            if (known == null) {
                if (indexing == null) indexing = new PlanCountComputation(program);
                if (!indexing.step(budget)) return !retain(indexing.indexBytes());
                if (plan != null) plan.retainCounts(indexing);
                known = indexing.result();
                indexing = null;
            }
            // The first-use order belongs to the physical word. The binding
            // table can be backwards or contain completely unused rows.
            if (known.size() < 2) return true;
            inventoryBytes = 1024L + 24L * known.size() + 128L * opening.size() + 192L * goals.size();
            if (!retain(inventoryBytes)) return true;
            net = new LinkedHashMap<>();
            counts = known.entrySet().iterator();
            pendingGoals = goals.keySet().iterator();
            vector = new BigInteger[known.size()];
            active = new ArrayList<>(known.size());
        }

        // Compile the selected rows once. The same sparse index checks
        // necessary serial balances and establishes the schedule key set.
        // A failed balance declines this ordering only.
        do {
            if (pendingGoals.hasNext()) {
                budget.check();
                if (!record(pendingGoals.next(), BigInteger.ZERO)) return true;
            } else if (ports != null && ports.hasNext()) {
                var e = ports.next();
                budget.operation(PlanningBudget.Operation.INTEGER, multiplier.bitLength() + 64);
                if (!record(e.getKey(), multiplier.multiply(BigInteger.valueOf(e.getValue())))) return true;
            } else if (ports != null && multiplier.signum() < 0) {
                multiplier = vector[active.size() - 1];
                ports = active.get(active.size() - 1).outputs().entrySet().iterator();
            } else if (counts.hasNext()) {
                budget.check();
                var e = counts.next();
                var recipe = bindings.get(e.getKey());
                if (recipe == null || e.getValue().signum() <= 0) return true;
                vector[active.size()] = e.getValue();
                active.add(recipe);
                multiplier = e.getValue().negate();
                ports = recipe.inputs().entrySet().iterator();
            } else if (balances == null) {
                balances = net.entrySet().iterator();
            } else if (balances.hasNext()) {
                budget.check();
                var e = balances.next();
                var key = e.getKey();
                if (!external.contains(key) && opening.getOrDefault(key, BigInteger.ZERO).add(e.getValue())
                        .compareTo(goals.getOrDefault(key, BigInteger.ZERO)) < 0) return true;
            } else {
                input = new CountScheduleInput<>(active, List.copyOf(net.keySet()),
                        PlanningInventory.exactSnapshot(opening), external, budget, goals);
                input.graphMode = mode;
                long workspace = bytes - inventoryBytes - 16L * net.size();
                releaseIndex();
                budget.release(workspace);
                bytes -= workspace;
                schedule = new CountSchedule<>(input, vector, budget, true);
                return false;
            }
        } while (budget.continueTurn());
        return false;
    }

    private void releaseIndex() {
        counts = null;
        ports = null;
        balances = null;
        pendingGoals = null;
        multiplier = null;
        net = null;
    }

    private boolean record(K key, BigInteger delta) {
        var previous = net.get(key);
        if (previous == null && !retain(inventoryBytes + 224L * (net.size() + 1L))) return false;
        net.put(key, previous == null ? delta : previous.add(delta));
        return true;
    }

    private boolean retain(long required) {
        if (bytes >= required) return true;
        if (!budget.tryReserveSpare(required - bytes)) return false;
        bytes = required;
        return true;
    }

    PlanStep word() { return schedule == null ? null : schedule.witness(); }

    @Override public void close() {
        indexing = null;
        active = null;
        vector = null;
        releaseIndex();
        if (schedule != null) schedule.close();
        schedule = null;
        if (input != null) input.close();
        input = null;
        if (bytes != 0) budget.release(bytes);
        bytes = 0;
    }
}
