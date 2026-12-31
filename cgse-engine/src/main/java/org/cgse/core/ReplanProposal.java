// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Build a proposal from the saved execution cursor, not the original full
 * order. A DAG save has exact outstanding counts rather than a serial cursor.
 * No proof, acceptance or opening balance crosses this boundary. */
final class ReplanProposal<K> implements AutoCloseable {
    private final GraphJobRuntime.ReplanCheckpoint<K> order;
    private final GraphCompiler<K> compiler;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final CatalystPolicy policy;
    private final PlanningBudget budget;
    private final long started = System.nanoTime();
    private final Map<String, GraphRecipe<K>> bindings = new LinkedHashMap<>();
    private final Map<String, String> renamed = new LinkedHashMap<>();
    private final ArrayList<PlanStep> dag = new ArrayList<>();
    private final Iterator<Map.Entry<String, BigInteger>> active;
    private Iterator<GraphRecipe<K>> producers;
    private GraphRecipe<K> expected, substitute;
    private PlanStep word;
    private PlanRewrite.Cursor rewrite;
    private PlanAssembly<K> assembly;
    private GraphPlan<K> result;
    private long memory;
    private boolean bound;

    ReplanProposal(GraphJobRuntime.ReplanCheckpoint<K> order, GraphCompiler<K> compiler, Map<K, Long> stock,
                   Set<K> external, CatalystPolicy policy, PlanningBudget budget) {
        this.order = order;
        this.compiler = compiler;
        this.stock = stock;
        this.external = external;
        this.policy = policy;
        this.budget = budget;
        word = order.previous().steps();
        active = order.previous().counts().entrySet().iterator();
    }

    boolean step() {
        try {
            if (!bound) return bind();
            if (assembly == null) {
                if (rewrite != null) {
                    if (!rewrite.step()) return false;
                    word = rewrite.take(bytes -> memory += bytes);
                    rewrite.close();
                    rewrite = null;
                }
                var graph = new GraphCompiler.Compiled<K>(bindings, Map.of(), List.of());
                assembly = new PlanAssembly<>(order.target(), order.remaining(), order.previous().source().preserveSeeds(),
                        word, bindings, order.recoverySeeds(), stock, external, graph, budget, started, policy);
            }
            if (!assembly.step()) return false;
            if (assembly.result().feasible()) result = assembly.result();
            return true;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            return true;
        } catch (IllegalArgumentException | ArithmeticException stale) {
            return true;
        }
    }

    private boolean bind() {
        budget.compilationCheck();
        if (producers != null) {
            if (producers.hasNext()) {
                var current = producers.next();
                if (expected.equals(current)) {
                    substitute = current;
                } else {
                    if (substitute == null && sameContract(expected, current)) substitute = current;
                    return false;
                }
            }
            if (substitute == null) return true;
            if (!substitute.id().equals(expected.id())) renamed.put(expected.id(), substitute.id());
            bindings.put(substitute.id(), substitute);
            substitute = null;
            producers = null;
        } else if (active.hasNext()) {
            var entry = active.next();
            if (entry.getValue().signum() <= 0) return false;
            if (!budget.tryReserveSpare(256)) return true;
            memory += 256;
            expected = order.previous().source().recipes().get(entry.getKey());
            if (expected == null) return true;
            if (word == null) dag.add(PlanStep.batch(expected.id(), entry.getValue()));
            // The symbolic front end already has a physical-output index
            // and verifies the captured ordinal on the current bindings.
            if (compiler == null) bindings.put(expected.id(), expected);
            else producers = compiler.producers(expected.outputs().keySet().iterator().next()).iterator();
        } else {
            if (word == null) word = FrozenPlanSteps.owned(dag);
            if (!renamed.isEmpty()) rewrite = rename(word, renamed, budget);
            bound = true;
        }
        return false;
    }

    static boolean sameContract(GraphRecipe<?> old, GraphRecipe<?> current) {
        return old.slots().equals(current.slots()) && old.outputs().equals(current.outputs());
    }

    static PlanRewrite.Cursor rename(PlanStep word, Map<String, String> names, PlanningBudget budget) {
        return new PlanRewrite.Cursor(word, batch -> {
            var id = names.get(batch.recipe());
            return id == null ? batch : new PlanStep.Batch(id, batch.runs());
        }, budget, true);
    }

    GraphPlan<K> result() { return result; }

    @Override public void close() {
        if (rewrite != null) rewrite.close();
        if (assembly != null) assembly.close();
        budget.release(memory);
        memory = 0;
    }
}
