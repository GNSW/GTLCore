// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Explains a failed source support using propagation and support reachability only. */
final class SourceExplanation<K> implements AutoCloseable {

    private final OrderProofs<K> proofs;
    private final GraphCompiler<K> compiler;
    private final K target;
    private final Set<K> additional;
    private final Set<String> excluded;
    private final GraphCompiler.Compiled<K> graph;
    private final Map<K, Integer> choices;
    private final PlanningBudget budget;
    private final RecipeCountModel<K> model;
    private final List<ExactLinearProgram.Constraint> assumptions = new ArrayList<>();
    private CountBounds checking;
    private CountConflict conflict;
    private boolean rootCheck, traced, complete;
    private long memory;
    private int cursor;

    // Reverse edges are only needed outside the failed support. Crossing
    // back into a selected material exposes the source decision to fix.
    private final Map<K, List<GraphRecipe<K>>> consumers = new HashMap<>();
    private final Set<String> blocked = new HashSet<>();
    private final Deque<GraphRecipe<K>> tracing = new ArrayDeque<>();
    private final Set<K> boundary = new HashSet<>();
    private final Map<K, Integer> core = new LinkedHashMap<>();

    private final Set<K> visited = new HashSet<>();
    private final Deque<K> pending = new ArrayDeque<>();
    private final Set<String> allowed = new HashSet<>();
    private Iterator<GraphRecipe<K>> sources;
    private Integer fixed;
    private int position;
    private Map<K, Integer> result;

    SourceExplanation(OrderProofs<K> proofs, GraphCompiler<K> compiler, K target, Set<K> additional, Set<String> excluded,
                      GraphCompiler.Compiled<K> graph, Map<K, Integer> choices, PlanningBudget budget) {
        this.proofs = proofs;
        this.compiler = compiler;
        this.target = target;
        this.additional = additional;
        this.excluded = excluded;
        this.graph = graph;
        this.choices = choices;
        this.budget = budget;
        model = proofs.model;
    }

    boolean step() {
        if (complete) return true;
        if (memory == 0) {
            if (!proofs.sameSources(compiler, target, additional, excluded)) return finish(null);
            long bytes = 1024L + 384L * model.recipes.size() + 256L * model.keys.size() + 24L * model.incidences;
            if (!budget.tryReserveSpare(bytes)) return finish(null);
            memory = bytes;
            conflict = proofs.rejectedSupport(graph.recipes().keySet());
            if (conflict != null && conflict.assumptions().isEmpty()) return finish(Map.of());
        }
        if (cursor < model.recipes.size()) {
            budget.check();
            var recipe = model.recipes.get(cursor);
            if (!graph.recipes().containsKey(recipe.id())) {
                if (conflict == null) assumptions.add(CountConflict.bound(cursor, BigInteger.ZERO, false));
                for (K key : recipe.inputs().keySet()) {
                    scan();
                    consumers.computeIfAbsent(key, k -> new ArrayList<>()).add(recipe);
                }
            }
            cursor++;
            return false;
        }
        if (checking != null) return propagate();
        if (conflict == null) {
            check(assumptions);
            return false;
        }
        if (!traced) {
            traced = true;
            if (conflict.assumptions().isEmpty()) return finish(Map.of());
            // With lower bounds zero and no finite upper on a reachable
            // source, only positive coefficients can break an implication.
            for (var premise : conflict.assumptions()) for (var term : premise.terms().entrySet()) {
                scan();
                if (term.getValue().signum() > 0) block(model.recipes.get(term.getKey()));
            }
        }
        if (!tracing.isEmpty()) {
            trace();
            return false;
        }
        if (visited.isEmpty()) {
            for (K key : graph.selected().keySet()) {
                scan();
                if (boundary.contains(key)) core.put(key, choices.getOrDefault(key, 0));
            }
            enqueue(target);
            for (K key : additional) enqueue(key);
        }
        return replay();
    }

    private void check(List<ExactLinearProgram.Constraint> premises) {
        var rows = new ArrayList<>(model.constraints);
        int global = rows.size();
        rows.addAll(premises);
        checking = new CountBounds(model.recipes.size(), rows, budget, global);
    }

    private boolean propagate() {
        if (!checking.step()) return false;
        boolean rejected = checking.blocked();
        BitSet reasons = checking.conflictingAssumptions();
        checking.close();
        checking = null;
        if (rootCheck) {
            if (rejected) {
                conflict = new CountConflict(List.of());
                proofs.publish(model, List.of(conflict));
            }
        } else if (!rejected || reasons == null) return finish(null);
        else if (conflict == null) {
            var used = new ArrayList<ExactLinearProgram.Constraint>();
            for (int i = reasons.nextSetBit(0); i >= 0; i = reasons.nextSetBit(i + 1)) {
                scan();
                used.add(assumptions.get(i));
            }
            conflict = new CountConflict(used);
            // Recheck the exact reasons from fresh all-source balance rows.
            check(conflict.assumptions());
        } else {
            // Publish before the optional strengthening. A later interruption
            // cannot invalidate the already replayed conditional clause.
            proofs.publish(model, List.of(conflict));
            if (!conflict.assumptions().isEmpty()) {
                rootCheck = true;
                check(List.of());
            }
        }
        return false;
    }

    private void block(GraphRecipe<K> recipe) {
        if (blocked.add(recipe.id())) tracing.addLast(recipe);
    }

    private void trace() {
        for (K key : tracing.removeFirst().executionOutputs().keySet()) {
            scan();
            if (graph.selected().containsKey(key)) boundary.add(key);
            else {
                var upstream = consumers.remove(key);
                if (upstream != null) for (var recipe : upstream) {
                    scan();
                    block(recipe);
                }
            }
        }
    }

    private void enqueue(K key) {
        if (visited.add(key)) pending.addLast(key);
    }

    /** Independently check the support with every unmentioned decision free,
     * including alternate paths through coproducts and previously unseen keys. */
    private boolean replay() {
        if (sources != null && sources.hasNext()) {
            scan();
            var recipe = sources.next();
            if (excluded.contains(recipe.id())) return false;
            if (fixed != null && position++ != fixed) return false;
            if (allowed.add(recipe.id())) for (K key : recipe.inputs().keySet()) {
                scan();
                enqueue(key);
            }
            return false;
        }
        if (fixed != null && (fixed < 0 || fixed >= position)) return finish(null);
        if (!pending.isEmpty()) {
            scan();
            K key = pending.removeFirst();
            sources = compiler.producers(key).iterator();
            fixed = core.get(key);
            position = 0;
            return false;
        }
        BigInteger[] lower = new BigInteger[model.recipes.size()], upper = new BigInteger[lower.length];
        for (int i = 0; i < upper.length; i++) {
            scan();
            lower[i] = BigInteger.ZERO;
            if (!allowed.contains(model.recipes.get(i).id())) upper[i] = BigInteger.ZERO;
        }
        return finish(conflict.impliedBy(lower, upper, budget) ? core : null);
    }

    private void scan() {
        budget.operation(PlanningBudget.Operation.SCAN, 0);
    }

    private boolean finish(Map<K, Integer> value) {
        if (value != null) {
            result = Collections.unmodifiableMap(new LinkedHashMap<>(value));
            proofs.learnSource(result);
            budget.note("source_backjump", "relevant_decisions=" + result.size() + "; count_premises=" + conflict.assumptions().size());
        }
        complete = true;
        close();
        return true;
    }

    Map<K, Integer> result() {
        return result;
    }

    @Override
    public void close() {
        complete = true;
        if (checking != null) checking.close();
        checking = null;
        budget.release(memory);
        memory = 0;
    }
}
