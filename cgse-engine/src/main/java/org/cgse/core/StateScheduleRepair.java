// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optional alternative orders of one capacity proposal, never a state-family proof. */
final class StateScheduleRepair<K> implements AutoCloseable {
    private final PlanningBudget budget;
    private long memory;
    private CountScheduleInput<K> model;
    private CountSchedule<K> schedule, preferred;
    private BigInteger[] counts;
    private int[] order;
    private boolean[] promoted;
    private Map<String, Integer> index;
    private Map<Integer, Set<Integer>> successors;
    private int[] unhintedOrder;
    private boolean preferredWitness, ordinaryDone;
    private boolean feedbackTried, hintsTried, hintedWitness;
    private int candidates;
    private PlanStep witness;

    private StateScheduleRepair(PlanningBudget budget) {
        this.budget = budget;
    }

    static <K> StateScheduleRepair<K> create(Map<String, GraphRecipe<K>> recipes, Map<String, BigInteger> counts,
            Map<K, Long> stock, Set<K> external, String preferred, PlanningBudget budget) {
        var work = new StateScheduleRepair<K>(budget);
        boolean retained = false;
        try {
            long bytes = 512L + 128L * counts.size();
            for (var count : counts.values()) { budget.check(); bytes += (count.bitLength() + 7L) / 8; }
            if (!budget.tryReserve(bytes)) return null;
            work.memory = bytes;
            var active = new ArrayList<GraphRecipe<K>>();
            for (var value : counts.entrySet()) {
                budget.check();
                if (value.getValue().signum() <= 0) continue;
                var recipe = recipes.get(value.getKey());
                if (recipe.id().equals(preferred)) active.add(0, recipe); else active.add(recipe);
            }
            if (active.size() < 2) return null;
            // Original physical stock and every auxiliary port stay in this
            // view. No boundary input becomes free, and no count is changed.
            work.model = CountScheduleInput.fixed(active, Map.of(), stock, external, budget);
            if (work.model == null) return null;
            work.counts = new BigInteger[active.size()];
            work.order = new int[active.size()];
            work.promoted = new boolean[active.size()];
            for (int i = 0; i < work.counts.length; i++) {
                budget.check(); work.counts[i] = counts.get(active.get(i).id()); work.order[i] = i;
            }
            work.preferred = CountSchedule.preferred(work.model, work.counts, work.order, budget);
            retained = true;
            return work;
        } finally { if (!retained) work.close(); }
    }

    boolean step() {
        budget.checkpoint();
        if (model == null) { witness = null; return true; }
        if (preferred != null) {
            if (!preferred.step()) return false;
            witness = preferred.result() == CountSchedule.Result.WITNESS ? preferred.witness() : null;
            if (witness != null) {
                preferredWitness = true; hintedWitness = unhintedOrder != null;
                if (!hintedWitness) candidates++;
                return true;
            }
            preferred.close(); preferred = null;
            if (unhintedOrder != null) {
                order = unhintedOrder; unhintedOrder = null;
                preferred = CountSchedule.preferred(model, counts, order, budget);
                return false;
            }
        }
        if (ordinaryDone) { witness = null; return true; }
        if (schedule == null) schedule = new CountSchedule<>(model, counts, budget).retainWitnessForAssembly();
        if (!schedule.step()) return false;
        witness = schedule.result() == CountSchedule.Result.WITNESS ? schedule.witness() : null;
        preferredWitness = false;
        if (witness != null) candidates++;
        return true;
    }

    boolean reject(String blocked) {
        witness = null;
        if (model == null) return false;
        if (preferredWitness) { preferred.close(); preferred = null; }
        else if (schedule != null) ordinaryDone = !schedule.retryAfterRejectedWitness();
        if (hintedWitness) {
            // The single structural word cannot discard the plain preferred
            // word it interrupted.
            hintedWitness = false;
            order = unhintedOrder; unhintedOrder = null;
            preferred = CountSchedule.preferred(model, counts, order, budget);
            return true;
        }
        // Promote the newly blocked rule, then retain compatible earlier
        // interference hints. Neither preference removes a legal execution.
        boolean changed = false;
        for (int i = 1; blocked != null && i < order.length; i++) {
            budget.check();
            if (!model.recipes.get(order[i]).id().equals(blocked)) continue;
            int promote = order[i];
            // A recurring blocker cannot keep restarting the same greedy
            // policy. The ordinary order cursor retains its alternatives.
            if (promoted[promote]) break;
            promoted[promote] = true;
            System.arraycopy(order, 0, order, 1, i); order[0] = promote;
            changed = true; break;
        }
        if (rankWithHints()) changed = true;
        if (changed) {
            preferred = CountSchedule.preferred(model, counts, order, budget);
            return true;
        }
        return !ordinaryDone;
    }

    /** Exact single-step interference suggests trying another variant first.
     * This is a candidate preference, never a precedence constraint or proof. */
    boolean preferBefore(String before, String after) {
        if (model == null || before.equals(after) || hintsTried) return false;
        if (index == null) {
            // Recipe index, incoming counts, stable ordering and ready heap.
            if (!reserve(512L + 224L * order.length)) return false;
            index = new HashMap<>();
            successors = new HashMap<>();
            for (int i = 0; i < order.length; i++) {
                budget.check(); index.put(model.recipes.get(i).id(), i);
            }
        }
        Integer from = index.get(before), to = index.get(after);
        if (from == null || to == null) return false;
        var outgoing = successors.get(from);
        if (outgoing != null && outgoing.contains(to)) return false;
        if (!reserve(outgoing == null ? 352 : 96)) return false;
        successors.computeIfAbsent(from, k -> new HashSet<>()).add(to);
        return true;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    /** A failed promotion already identifies a conflict between orders. */
    boolean beginFeedback() {
        if (feedbackTried || model == null || candidates < 2) return false;
        feedbackTried = true;
        return true;
    }

    private boolean rankWithHints() {
        if (successors == null || successors.isEmpty() || hintsTried) return false;
        hintsTried = true;
        int[] position = new int[order.length], incoming = new int[order.length], ranked = new int[order.length];
        var ready = new PriorityQueue<Integer>();
        for (int i = 0; i < order.length; i++) {
            budget.check(); position[order[i]] = i;
        }
        for (var outgoing : successors.values()) for (int to : outgoing) {
            budget.check(); incoming[to]++;
        }
        for (int i = 0; i < order.length; i++) {
            budget.check(); if (incoming[order[i]] == 0) ready.add(i);
        }
        int filled = 0;
        while (!ready.isEmpty()) {
            budget.check(); int next = order[ready.remove()];
            ranked[filled++] = next;
            for (int to : successors.getOrDefault(next, Set.of())) {
                budget.check(); if (--incoming[to] == 0) ready.add(position[to]);
            }
        }
        // A cycle in preferences says nothing about the physical order.
        if (filled != order.length || Arrays.equals(order, ranked)) return false;
        unhintedOrder = order;
        order = ranked;
        return true;
    }

    PlanStep witness() { return witness; }

    @Override public void close() {
        if (schedule != null) schedule.close(); schedule = null;
        if (preferred != null) preferred.close(); preferred = null;
        if (model != null) model.close(); model = null;
        index = null; successors = null; promoted = null; unhintedOrder = null;
        budget.release(memory); memory = 0;
        witness = null;
    }
}
