// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Propose growth periods to the same coverability traversal that tries
 * individual firings. For each possible first debit, route its surplus
 * to consuming actions by breadth first traversal. A consumer can close
 * the period or pass the balanced flow downstream. Only the first path
 * to a given intermediate consumer is propagated. This is a hint, never
 * a restriction on the primitive transitions or an exclusion theorem.
 */
final class CountTransferCycles<K> implements AutoCloseable {
    private final Map<String, GraphRecipe<K>> recipes;
    private final Set<K> transfers;
    private final K root;
    private final PlanningBudget budget;
    private final List<BackwardCoverability.Action<K>> components;
    private final Map<K, List<Integer>> consumers = new LinkedHashMap<>();
    private final ArrayDeque<BackwardCoverability.Action<K>> pending = new ArrayDeque<>();
    private final List<BackwardCoverability.Action<K>> actions = new ArrayList<>();
    private final BitSet routed = new BitSet();
    private Iterator<GraphRecipe<K>> primitives;
    private int index, seed, receiver;
    private Iterator<Map.Entry<K, BigInteger>> ports;
    private Iterator<Integer> sinks;
    private Map.Entry<K, BigInteger> surplus;
    private BackwardCoverability.Action<K> current;
    private SummaryComputation<K> summarizing;
    private PlanStep word;
    private long memory, activeSummary, folding;
    private boolean done;

    CountTransferCycles(Map<String, GraphRecipe<K>> recipes, List<BackwardCoverability.Action<K>> components,
                        Set<K> transfers, K root, PlanningBudget budget) {
        this.recipes = recipes;
        this.components = components;
        this.transfers = transfers;
        this.root = root;
        this.budget = budget;
        reserve(512L + 16L * components.size());
    }

    CountTransferCycles(Map<String, GraphRecipe<K>> recipes, Set<K> transfers, K root, PlanningBudget budget) {
        this(recipes, new ArrayList<>(), transfers, root, budget);
        primitives = recipes.values().iterator();
    }

    boolean step() {
        budget.checkpoint();
        if (done) return true;
        if (summarizing != null) {
            if (!summarizing.step()) return false;
            var link = new BackwardCoverability.Action<>(word, summarizing.result());
            summarizing.close(); summarizing = null; word = null;
            long bytes = PlanVerification.Fold.bytesOf(link.summary());
            if (bytes > folding) reserve(bytes - folding);
            else release(folding - bytes);
            folding = 0;
            if (link.summary().delta(root).signum() > 0) actions.add(link);
            else if (!routed.get(receiver)) {
                routed.set(receiver);
                pending.addLast(link);
            } else release(bytes);
            return false;
        }
        do {
            budget.check();
            if (primitives != null) {
                if (!primitives.hasNext()) { primitives = null; continue; }
                var recipe = primitives.next();
                long ports = recipe.inputs().size() + (long) recipe.outputs().size();
                reserve(256L + 384L * ports);
                budget.charge(ports);
                components.add(new BackwardCoverability.Action<>(new PlanStep.Batch(recipe.id(), 1),
                        SequenceSummary.recipe(recipe)));
            } else if (index < components.size()) {
                if (ports == null) ports = components.get(index).summary().delta().entrySet().iterator();
                if (!ports.hasNext()) { ports = null; index++; continue; }
                var port = ports.next();
                if (port.getValue().signum() < 0 && !root.equals(port.getKey()) && transfers.contains(port.getKey())) {
                    reserve(128);
                    consumers.computeIfAbsent(port.getKey(), ignored -> new ArrayList<>()).add(index);
                }
            } else if (current == null) {
                if (pending.isEmpty()) {
                    if (seed == components.size()) return done = true;
                    var first = components.get(seed++);
                    if (first.summary().delta(root).signum() >= 0) continue;
                    routed.clear(); routed.set(seed - 1);
                    current = first;
                } else {
                    current = pending.removeFirst();
                    activeSummary = PlanVerification.Fold.bytesOf(current.summary());
                }
                ports = current.summary().delta().entrySet().iterator();
            } else if (sinks == null) {
                if (!ports.hasNext()) {
                    // The child word owns a reference to its parent word, never
                    // to this scratch fold. Keep the paid program nodes and the
                    // completed growth actions. Retire only the traversed label.
                    current = null;
                    surplus = null;
                    ports = null;
                    release(activeSummary);
                    activeSummary = 0;
                    continue;
                }
                surplus = ports.next();
                if (surplus.getValue().signum() > 0) sinks = consumers.getOrDefault(surplus.getKey(), List.of()).iterator();
            } else {
                if (!sinks.hasNext()) { sinks = null; continue; }
                receiver = sinks.next();
                if (routed.get(receiver)) continue;
                var next = components.get(receiver);
                var consume = next.summary().delta(surplus.getKey()).negate();
                var transfer = new BatchTransfer(surplus.getValue(), consume);
                folding = PlanVerification.Fold.bytesOf(current.summary()) + PlanVerification.Fold.bytesOf(next.summary());
                reserve(1024L + folding);
                word = transfer.balanced(current.program(), next.program(), budget, this::grow);
                summarizing = current.fold(word, next, recipes, budget);
                return false;
            }
        } while (budget.continueTurn());
        return false;
    }

    List<BackwardCoverability.Action<K>> primitives() { return components; }
    List<BackwardCoverability.Action<K>> actions() { return actions; }

    private void release(long bytes) { budget.release(bytes); memory -= bytes; }
    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }
    private boolean grow(long bytes) {
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        return true;
    }

    @Override public void close() {
        if (summarizing != null) { summarizing.close(); summarizing = null; }
        budget.release(memory); memory = 0; done = true;
    }
}
