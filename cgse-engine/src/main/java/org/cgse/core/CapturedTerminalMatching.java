// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * One firing of a terminal pattern. Each free slot takes one indivisible
 * stack of q from one exact key. No producer, return or tool participates.
 * The result is only a proposed binding for the ordinary graph solver.
 */
final class CapturedTerminalMatching<K> implements AutoCloseable {
    private record Edge(int slot, int choice) {}

    private final List<CapturedRecipe.Input<K>> inputs;
    private final Map<K, Long> stock, seeds;
    private final Map<K, List<Integer>> producers;
    private final Set<K> external;
    private final K excluded;
    private final PlanningBudget budget;
    private final Map<K, BigInteger> left = new LinkedHashMap<>();
    private final Map<K, Set<Integer>> owners = new HashMap<>();
    private final List<Map<Integer, Long>> picks = new ArrayList<>();
    private BigInteger q;
    private int scanned, next;
    private long reserved, allowance;
    private String declined;

    CapturedTerminalMatching(CapturedRecipe<K> recipe, Map<K, Long> stock, Map<K, Long> seeds,
                             Map<K, List<Integer>> producers, Set<K> external, K target, GraphMode mode,
                             PlanningBudget budget) {
        this.inputs = recipe.inputs();
        this.stock = stock;
        this.seeds = seeds;
        this.producers = producers;
        this.external = external;
        // The sole output is also the sole key removed by AcyclicSlots.
        this.excluded = mode == GraphMode.ACYCLIC ? target : null;
        this.budget = budget;
        if (inputs.size() > 64 || seeds.size() > 64) {
            declined = "size";
            return;
        }
        // Keep FULL's smaller joint unit-flow path when it already handles
        // this shape. Heterogeneous sizes will not qualify here either.
        if (mode == GraphMode.FULL && seeds.isEmpty()) {
            for (var input : inputs) {
                budget.compilationCheck();
                if (input.candidates().size() < 2) continue;
                if (input.candidates().get(0).stack().amount() == 1) {
                    declined = "unit_flow";
                    return;
                }
                break;
            }
        }
        int size = recipe.structuralSize();
        if (size > 4096) {
            declined = "size";
            return;
        }
        allowance = budget.remainingWork() / 8;
        if (allowance < size) {
            declined = "work";
            return;
        }
        // Reserve graph scratch per distinct key as encountered. A repeated
        // row of choices shares its keys with all the other occurrences.
        long bytes = 1024L + 512L * inputs.size() + 448L * seeds.size();
        if (!budget.tryReserve(bytes)) {
            declined = "storage";
            return;
        }
        reserved = bytes;
    }

    boolean step() {
        if (declined != null) return true;
        if (scanned == 0) {
            for (var seed : seeds.entrySet()) {
                budget.compilationCheck();
                left.put(seed.getKey(), PlanningInventory.exactAmount(stock, seed.getKey())
                        .subtract(BigInteger.valueOf(seed.getValue())));
            }
        }
        if (scanned < inputs.size()) {
            scan(inputs.get(scanned++));
            return false;
        }
        if (next == inputs.size()) return true;
        if (picks.get(next) == null) augment(next);
        next++;
        return false;
    }

    private void scan(CapturedRecipe.Input<K> input) {
        boolean fixed = input.candidates().size() == 1;
        if (input.multiplier() < 1 || !fixed && input.multiplier() != 1) {
            declined = "multiplier";
            return;
        }
        boolean allowed = false;
        for (var item : input.candidates()) {
            budget.compilationCheck();
            K key = item.stack().what();
            if (key.equals(excluded)) continue;
            allowed = true;
            long count = item.stack().amount();
            if (producers.containsKey(key) || external.contains(key) || item.family() != null ||
                    item.remaining() != null || item.configuration() || item.reusable()) {
                declined = "non_terminal";
                return;
            }
            if (count <= 0 || count > Long.MAX_VALUE / input.multiplier() / inputs.size()) {
                declined = "amount";
                return;
            }
            if (!left.containsKey(key)) {
                if (!budget.tryReserve(448)) {
                    declined = "storage";
                    return;
                }
                reserved += 448;
                left.put(key, PlanningInventory.exactAmount(stock, key));
            }
            if (fixed) {
                left.put(key, left.get(key).subtract(BigInteger.valueOf(count * input.multiplier())));
            } else if (q == null) q = BigInteger.valueOf(count);
            else if (q.longValue() != count) {
                declined = "heterogeneous";
                return;
            }
        }
        if (!allowed) declined = "empty_projection";
        picks.add(fixed ? Map.of(0, input.multiplier()) : null);
    }

    // Reroute earlier owners along alternating paths. Only the endpoint
    // spends another stack. Its first extra stack can use the exact key's
    // residue, subsequent ones cost a full q. Never pool unlike residues.
    private void augment(int start) {
        var incoming = new HashMap<K, Edge>();
        var queue = new ArrayDeque<Integer>();
        queue.add(start);
        K end = null;
        BigInteger best = BigInteger.valueOf(-1);
        while (!queue.isEmpty() && best.compareTo(q) < 0) {
            int slot = queue.removeFirst();
            var choices = inputs.get(slot).candidates();
            for (int i = 0; i < choices.size(); i++) {
                if (--allowance < 0) {
                    declined = "work";
                    return;
                }
                budget.check();
                K key = choices.get(i).stack().what();
                if (key.equals(excluded) || incoming.containsKey(key)) continue;
                incoming.put(key, new Edge(slot, i));
                var available = left.get(key).max(BigInteger.ZERO);
                if (available.compareTo(best) > 0) {
                    best = available;
                    end = key;
                    if (best.compareTo(q) >= 0) break;
                }
                queue.addAll(owners.getOrDefault(key, Set.of()));
            }
        }
        left.put(end, left.get(end).subtract(q));
        while (end != null) {
            budget.check();
            var edge = incoming.get(end);
            var old = picks.set(edge.slot(), Map.of(edge.choice(), 1L));
            owners.computeIfAbsent(end, k -> new LinkedHashSet<>()).add(edge.slot());
            if (old == null) break;
            end = inputs.get(edge.slot()).candidates().get(old.keySet().iterator().next()).stack().what();
            owners.get(end).remove(edge.slot());
        }
    }

    String declined() { return declined; }
    List<Map<Integer, Long>> picks() { return picks; }

    Map<K, BigInteger> missing() {
        var missing = new LinkedHashMap<K, BigInteger>();
        for (var e : left.entrySet()) {
            budget.compilationCheck();
            if (e.getValue().signum() < 0) missing.put(e.getKey(), e.getValue().negate());
        }
        return missing;
    }

    @Override public void close() {
        budget.release(reserved);
        reserved = 0;
    }
}
