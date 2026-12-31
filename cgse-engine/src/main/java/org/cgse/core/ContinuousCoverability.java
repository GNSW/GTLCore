// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Continuous coverability via the state equation and forward/reverse firing
 * supports (Fraca-Haddad characterization). Drains reduce covering to reaching.
 * A positive answer concerns the relaxation alone. Resource refusal is UNKNOWN.
 */
final class ContinuousCoverability<K> implements AutoCloseable {

    enum Result {
        POSSIBLE,
        BLOCKED,
        UNKNOWN
    }

    private record Transition(List<Integer> inputs, List<Integer> outputs) {}

    private final RecipeCountModel<K> model;
    private final PlanningBudget budget;
    private final List<Transition> transitions = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> equations = new ArrayList<>();
    private final BitSet active = new BitSet(), support = new BitSet();
    private ExactLinearProgram.RowBuilder[] net;
    private ExactLinearProgram solving;
    private ExactRational[] counts;
    private Closure closure;
    private BitSet forward;
    private boolean saturated;
    private Result result;
    private long memory;
    private int recipeIndex, drainIndex, equationIndex;

    ContinuousCoverability(RecipeCountModel<K> model, PlanningBudget budget, ExactRational[] counts) {
        this.model = model;
        this.budget = budget;
        for (K key : model.keys) {
            budget.check();
            if (PlanningInventory.exactAmount(model.stock, key).compareTo(model.goal(key)) < 0) {
                // Transition maps plus both signs of the state equation.
                // The LP separately owns its tableau, prices and basis.
                int keys = model.keys.size();
                long columns = model.recipes.size() + (long) keys + Math.min(keys, model.external.size());
                long base = 4096L + 1536L * (model.recipes.size() + 3L * keys);
                // Two signs per balance, at most one zero bound per
                // transition and two constraints for the support objective.
                if (columns + 2L * keys + 2 > Integer.MAX_VALUE - 8L ||
                        model.incidences > (Long.MAX_VALUE - base) / 448L) {
                    result = Result.UNKNOWN;
                    return;
                }
                long bytes = base + 448L * model.incidences;
                if (!budget.tryReserveAfterCache(bytes)) result = Result.UNKNOWN;
                else {
                    memory = bytes;
                    if (counts != null && counts.length == model.recipes.size()) this.counts = counts;
                    net = new ExactLinearProgram.RowBuilder[keys];
                }
                return;
            }
        }
        result = Result.POSSIBLE;
    }

    private void add(int place, long change) {
        if (change == 0) return;
        if (net[place] == null) net[place] = new ExactLinearProgram.RowBuilder();
        net[place].add(transitions.size(), BigInteger.valueOf(change));
    }

    /** Record each incident coefficient once, including both directions of
     * a returned key even when its net change is zero. */
    private void build() {
        if (recipeIndex < model.recipes.size()) {
            if (counts != null) {
                if (counts[recipeIndex].signum() < 0) {
                    counts = null;
                    support.clear();
                } else if (counts[recipeIndex].signum() > 0) support.set(recipeIndex);
            }
            var recipe = model.recipes.get(recipeIndex++);
            var inputs = new ArrayList<Integer>();
            var outputs = new ArrayList<Integer>();
            for (var port : recipe.inputs().entrySet()) {
                budget.check();
                var key = port.getKey();
                var id = model.ids.get(key);
                if (id == null) continue;
                long in = port.getValue() - recipe.configurationInputs().getOrDefault(key, 0L);
                if (in > 0) inputs.add(id);
                add(id, RecipeCountModel.change(recipe, key));
            }
            for (var port : recipe.executionOutputs().entrySet()) {
                budget.check();
                var id = model.ids.get(port.getKey());
                if (id == null || port.getValue() <= 0) continue;
                outputs.add(id);
                if (!recipe.inputs().containsKey(port.getKey())) add(id, port.getValue());
            }
            transitions.add(new Transition(inputs, outputs));
        } else if (drainIndex < model.keys.size()) {
            int i = drainIndex++;
            add(i, -1);
            transitions.add(new Transition(List.of(i), List.of()));
            if (model.external.contains(model.keys.get(i))) {
                add(i, 1);
                transitions.add(new Transition(List.of(), List.of(i)));
            }
        } else {
            int i = equationIndex++;
            K key = model.keys.get(i);
            BigInteger difference = model.goal(key).subtract(PlanningInventory.exactAmount(model.stock, key));
            var row = net[i].build(difference);
            if (counts != null) extendPoint(row, difference);
            var opposite = new ExactLinearProgram.RowBuilder();
            for (var term : row.terms().entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                opposite.add(term.getKey(), term.getValue().negate());
            }
            equations.add(row);
            equations.add(opposite.build(difference.negate()));
            if (equationIndex == model.keys.size()) {
                net = null;
                active.set(0, transitions.size());
                if (counts != null) {
                    counts = null;
                    closure = new Closure(false);
                }
            }
        }
    }

    /** Extend the exact quantity point to the state equation. Only excess
     * stock may be drained. Only external keys can import a deficit. If the
     * point cannot be used, start support maximization without any exclusions. */
    private void extendPoint(ExactLinearProgram.Constraint row, BigInteger difference) {
        try {
            var sum = new ExactRational.LinearSum();
            sum.add(difference.negate(), ExactRational.ONE);
            int drain = -1, source = -1;
            for (var term : row.terms().entrySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int column = term.getKey();
                if (column < counts.length) {
                    if (counts[column].signum() == 0) continue;
                    budget.check();
                    sum.add(term.getValue(), counts[column]);
                } else if (term.getValue().signum() > 0) source = column;
                else drain = column;
            }
            int balance = sum.divide(BigInteger.ONE).signum();
            if (balance == 0) return;
            int column = balance > 0 ? drain : source;
            if (column >= 0) {
                support.set(column);
                return;
            }
        } catch (ExactRational.PrecisionLimit ignored) {
            // An oversized sum invalidates only this shortcut.
        }
        counts = null;
        support.clear();
    }

    boolean step() {
        if (result != null) return true;
        if (closure != null) return refine();
        if (solving == null) budget.check();
        if (equationIndex < model.keys.size()) {
            build();
            return false;
        }
        if (solving == null) {
            int slack = transitions.size();
            var constraints = new ArrayList<>(equations);
            Map<Integer, BigInteger> unseen = new LinkedHashMap<>();
            unseen.put(slack, BigInteger.ONE);
            for (int i = 0; i < transitions.size(); i++) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (!active.get(i)) constraints.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), BigInteger.ZERO));
                else if (!support.get(i)) unseen.put(i, BigInteger.ONE.negate());
            }
            // Maximizing z <= min(1, sum(unseen counts)) discovers another
            // positive support member, or proves no unseen member can occur.
            constraints.add(new ExactLinearProgram.Constraint(unseen, BigInteger.ZERO));
            constraints.add(new ExactLinearProgram.Constraint(Map.of(slack, BigInteger.ONE), BigInteger.ONE));
            BigInteger[] objective = new BigInteger[slack + 1];
            Arrays.fill(objective, BigInteger.ZERO);
            objective[slack] = BigInteger.ONE;
            solving = new ExactLinearProgram(slack + 1, constraints, objective, budget);
            return false;
        }
        if (!solving.step()) return false;
        ExactLinearProgram.Result status = solving.result();
        ExactRational[] point = solving.point();
        solving.close();
        solving = null;
        if (status == ExactLinearProgram.Result.INFEASIBLE) return finish(Result.BLOCKED);
        if (status != ExactLinearProgram.Result.OPTIMAL) return finish(Result.UNKNOWN);
        boolean first = support.isEmpty();
        for (int i = 0; i < transitions.size(); i++) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (point[i].signum() > 0) support.set(i);
        }
        // A complete forward/reverse witness for the first feasible point
        // suffices. Removing any transition requires the full possible support.
        saturated = point[transitions.size()].signum() == 0 || support.equals(active);
        if (first || saturated) closure = new Closure(false);
        return false;
    }

    private boolean refine() {
        if (!closure.step()) return false;
        var reached = closure.fired;
        closure = null;
        // An incomplete support can witness feasibility but cannot justify
        // removing a single transition from the state equation.
        if (!saturated && (support.isEmpty() || !reached.equals(support))) {
            forward = null;
            return false;
        }
        if (forward == null) {
            forward = reached;
            closure = new Closure(true);
            return false;
        }
        forward.and(reached);
        if (forward.isEmpty()) return finish(Result.BLOCKED);
        if (forward.equals(support)) return finish(Result.POSSIBLE);
        active.clear();
        active.or(forward);
        forward = null;
        support.clear();
        return false;
    }

    private final class Closure {
        private final BitSet places = new BitSet(), fired = new BitSet();
        private final boolean reverse;
        private int place, next;
        private boolean changed;

        Closure(boolean reverse) { this.reverse = reverse; }

        boolean step() {
            while (place < model.keys.size()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                K key = model.keys.get(place);
                if (reverse ? model.goal(key).signum() > 0 :
                        PlanningInventory.exactAmount(model.stock, key).signum() > 0) places.set(place);
                place++;
                if (budget.yieldRequested()) return false;
            }
            while (true) {
                int t = support.nextSetBit(next);
                if (t < 0) {
                    if (!changed) return true;
                    next = 0;
                    changed = false;
                    continue;
                }
                next = t + 1;
                if (fired.get(t)) continue;
                budget.check();
                var transition = transitions.get(t);
                var inputs = reverse ? transition.outputs() : transition.inputs();
                var outputs = reverse ? transition.inputs() : transition.outputs();
                if (enabled(inputs)) {
                    fired.set(t);
                    budget.wordOperations(0, outputs.size());
                    outputs.forEach(places::set);
                    changed = true;
                }
                if (budget.yieldRequested()) return false;
            }
        }

        private boolean enabled(List<Integer> ports) {
            for (int i : ports) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (!places.get(i)) return false;
            }
            return true;
        }
    }

    Result result() {
        return result;
    }

    private boolean finish(Result status) {
        result = status;
        close();
        return true;
    }

    @Override
    public void close() {
        if (solving != null) solving.close();
        solving = null;
        closure = null;
        forward = null;
        net = null;
        counts = null;
        equations.clear();
        transitions.clear();
        budget.release(memory);
        memory = 0;
    }
}
