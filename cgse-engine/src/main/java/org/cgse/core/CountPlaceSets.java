// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Cooperative separation. Only a fully rechecked set is visible to callers. */
final class CountPlaceSets<K> implements AutoCloseable {
    enum Kind { CONSERVATION, SIPHON, TRAP }

    private final RecipeCountModel<K> model;
    private final PlanningBudget budget;
    private final Kind kind;
    private final Map<K, Integer> ids = new HashMap<>();
    private final List<K> keys = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private final List<List<K>> result = new ArrayList<>();
    private final List<List<K>> published = Collections.unmodifiableList(result);
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private BigInteger[] low, high;
    private CountCdcl search;
    private Set<K> candidate;
    private GraphRecipe<K> goal;
    private int recipe, target, checked;
    private long memory, terms, work;
    private boolean done;

    CountPlaceSets(RecipeCountModel<K> model, PlanningBudget budget, Kind kind) {
        this.model = model;
        this.budget = budget;
        this.kind = kind;
    }

    /** Read-only view of the checked prefix, including later publications. */
    List<List<K>> result() { return published; }

    boolean step() {
        if (done) return true;
        long before = budget.threadTicks();
        try {
            budget.check();
            if (low == null) return done = !initialize();
            if (recipe < model.recipes.size()) {
                GraphRecipe<K> rule = model.recipes.get(recipe++);
                if (rule.batchSensitiveInputs() || !original(rule)) return done = true;
                return false;
            }
            if (candidate != null) return done = verify();
            if (search == null) {
                if (kind == Kind.CONSERVATION) {
                    if (target == model.recipes.size()) return done = true;
                    goal = model.recipes.get(target++);
                    if (goal.inputs().size() < 2) return false;
                    for (var pool : result)
                        if (CountConservationPools.excludes(goal, pool, model.stock, budget)) return false;
                    var row = CountConservationPools.goal(goal, keys, model.stock, budget);
                    if (row == null) return false;
                    // One transient row fits in the per-key scratch space.
                    rows.add(row);
                }
                search = new CountCdcl(rows, low, high, budget);
                return false;
            }
            if (!search.step()) return false;
            BigInteger[] selected = search.counts();
            search.close();
            search = null;
            if (kind == Kind.CONSERVATION) rows.remove(rows.size() - 1);
            // Even UNSAT concerns only this auxiliary Boolean model.
            if (selected == null) return done = kind != Kind.CONSERVATION;
            candidate = new LinkedHashSet<>();
            for (int i = 0; i < selected.length; i++) {
                budget.check();
                if (selected[i].signum() > 0) candidate.add(keys.get(i));
            }
            if (candidate.isEmpty()) throw new IllegalStateException("Empty resource pool");
            checked = 0;
            return false;
        } finally {
            work += charges.add(budget, before);
            if (done && low != null) {
                if (kind == Kind.CONSERVATION)
                    budget.note("count_conservation_pools", "verified=" + result.size() + "; work=" + work);
                else budget.note("count_place_sets", "siphon_trap_pools=" + result.size() +
                        "; kind=" + kind + "; all_original_sources_checked; work=" + work);
            }
        }
    }

    private boolean initialize() {
        if (!reserve(1024L + 512L * model.keys.size())) return false;
        for (K key : model.keys) {
            budget.check();
            if (model.external.contains(key)) continue;
            ids.put(key, keys.size());
            keys.add(key);
        }
        int n = keys.size();
        if (model.recipes.isEmpty() || n < (kind == Kind.CONSERVATION ? 2 : 3) ||
                !CountCdcl.supportsShape(n, 0, 0)) return false;
        low = new BigInteger[n];
        high = new BigInteger[n];
        Arrays.fill(low, BigInteger.ZERO);
        Arrays.fill(high, BigInteger.ONE);
        return true;
    }

    private boolean original(GraphRecipe<K> rule) {
        if (kind == Kind.CONSERVATION)
            return add(CountConservationPools.row(rule, ids, budget));
        boolean trap = kind == Kind.TRAP;
        var premise = trap ? rule.inputs() : rule.outputs();
        var consequence = trap ? rule.outputs() : rule.inputs();
        for (K place : premise.keySet()) {
            budget.check();
            Integer id = ids.get(place);
            if (id == null || consequence.containsKey(place)) continue;
            var row = new TreeMap<Integer, BigInteger>();
            row.put(id, BigInteger.ONE);
            for (K next : consequence.keySet()) {
                budget.check();
                Integer other = ids.get(next);
                if (other != null) row.put(other, BigInteger.ONE.negate());
            }
            if (!add(new ExactLinearProgram.Constraint(row, BigInteger.ZERO))) return false;
        }
        if (recipe == model.recipes.size()) {
            var members = new TreeMap<Integer, BigInteger>();
            var negative = new TreeMap<Integer, BigInteger>();
            for (int i = 0; i < keys.size(); i++) {
                budget.check();
                members.put(i, BigInteger.ONE);
                negative.put(i, BigInteger.ONE.negate());
            }
            return add(new ExactLinearProgram.Constraint(members, BigInteger.valueOf(keys.size() - 1L))) &&
                    add(new ExactLinearProgram.Constraint(negative, BigInteger.TWO.negate()));
        }
        return true;
    }

    private boolean add(ExactLinearProgram.Constraint row) {
        terms += row.terms().size();
        if (!CountCdcl.supportsShape(keys.size(), rows.size() + 1, terms) ||
                !reserve(192L + 160L * row.terms().size())) return false;
        rows.add(row);
        return true;
    }

    private boolean verify() {
        if (checked < model.recipes.size()) {
            var rule = model.recipes.get(checked++);
            boolean valid = switch (kind) {
                case CONSERVATION -> CountConservationPools.conserved(rule, candidate, budget);
                case SIPHON -> !touches(rule.outputs()) || touches(rule.inputs());
                case TRAP -> !touches(rule.inputs()) || touches(rule.outputs());
            };
            if (!valid) throw new IllegalStateException("Invalid resource pool");
            return false;
        }
        // The candidate belongs to the scratch reservation. Pay for each
        // surviving immutable vector independently of its blocking row.
        if (!reserve(96L + 8L * candidate.size())) return true;
        var pool = List.copyOf(candidate);
        if (kind == Kind.CONSERVATION && !CountConservationPools.excludes(goal, pool, model.stock, budget))
            throw new IllegalStateException("No initial pool deficit");
        result.add(pool);
        candidate = null;
        if (kind == Kind.CONSERVATION) return false;
        // Exclude this set and all supersets. The antichain may be
        // exponential. Consumers need not wait for its enumeration.
        var block = new TreeMap<Integer, BigInteger>();
        for (K key : pool) {
            budget.check();
            block.put(ids.get(key), BigInteger.ONE);
        }
        return !add(new ExactLinearProgram.Constraint(block, BigInteger.valueOf(pool.size() - 1L)));
    }

    private boolean touches(Map<K, Long> places) {
        for (K key : places.keySet()) {
            budget.check();
            if (candidate.contains(key)) return true;
        }
        return false;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    @Override
    public void close() {
        done = true;
        if (search != null) search.close();
        search = null;
        budget.release(memory);
        memory = 0;
    }
}
