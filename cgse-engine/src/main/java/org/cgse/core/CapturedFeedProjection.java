// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.util.*;

import static java.math.BigInteger.valueOf;

/**
 * Contract a slot paid entirely from a single terminal, even if the
 * ingredients have a cyclic exchange market. Follow ALL sources of ALL
 * options. With no opening stock, each unit must originate in a terminal
 * lot: intermediate conversions have one input and never increase units.
 * Charge every unit the cheapest terminal rate. At least the smallest
 * candidate amount is required. Contract only if a direct, integral lot
 * attains that bound and keep its original binding for physical replay.
 *
 * Several slots can use the same market. Trace each consumed unit back
 * through actual firings: it has one ancestor and cannot pay two slots.
 * The caller checks that none of the internal materials are also required
 * in the remaining model. Thus the charges add to the unprojected debits
 * even when two markets overlap.
 */
final class CapturedFeedProjection<K> implements AutoCloseable {
    record Payment<K>(K feed, long cost, int option, int entry, long runs) {}

    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final CapturedRecipe.Input<K> port;
    private final List<K> order = new ArrayList<>();
    private final Map<K, Integer> options = new HashMap<>();
    private int candidate, index, pos;
    private long minimum = Long.MAX_VALUE, spent, made, memory;
    private K terminal;
    private Payment<K> result;
    private boolean declined;

    CapturedFeedProjection(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                           Map<K, Long> stock, Set<K> external, CapturedRecipe.Input<K> port, PlanningBudget budget) {
        this.entries = entries;
        this.producers = producers;
        this.stock = stock;
        this.external = external;
        this.port = port;
        this.budget = budget;
        if (budget.tryReserve(768)) memory = 768;
        else declined = true;
    }

    Payment<K> result() { return declined ? null : result; }
    List<K> internal() { return order; }

    private void visit(K key, int option) {
        if (options.containsKey(key)) return;
        if (external.contains(key) || PlanningInventory.exactAmount(stock, key).signum() != 0 ||
                producers.getOrDefault(key, List.of()).isEmpty() || !budget.tryReserve(192)) {
            declined = true;
            return;
        }
        memory += 192;
        order.add(key);
        options.put(key, option);
    }

    private static long debit(CapturedRecipe.Candidate<?> c, long multiplier) {
        long amount = c.stack().amount();
        if (c.configuration() || c.reusable() || c.family() != null || c.remaining() != null ||
                amount <= 0 || multiplier <= 0 || amount > Long.MAX_VALUE / multiplier) return 0;
        return amount * multiplier;
    }

    static boolean unary(CapturedRecipe<?> recipe) {
        return !recipe.captureBounded() && recipe.inputs().size() == 1 && recipe.outputs().size() == 1 &&
                recipe.inputs().get(0).candidates().size() == 1;
    }

    // One option or source per caller step, including on a wide slot.
    boolean step() {
        if (declined) return true;
        if (candidate < port.candidates().size()) {
            var c = port.candidates().get(candidate);
            long n = debit(c, port.multiplier());
            if (n == 0) return declined = true;
            minimum = Math.min(minimum, n);
            visit(c.stack().what(), candidate++);
            return false;
        }
        if (index == order.size()) return true;
        var key = order.get(index);
        var sources = producers.get(key);
        int entry = sources.get(pos++);
        if (pos == sources.size()) { pos = 0; index++; }
        var recipe = entries.get(entry).recipe();
        if (!unary(recipe) || !key.equals(recipe.outputs().get(0).what())) return declined = true;
        var slot = recipe.inputs().get(0);
        var from = slot.candidates().get(0);
        var input = from.stack().what();
        long use = debit(from, slot.multiplier()), yield = recipe.outputs().get(0).amount();
        if (use == 0 || yield <= 0 || external.contains(input)) return declined = true;
        if (!producers.getOrDefault(input, List.of()).isEmpty()) {
            if (use < yield) return declined = true;
            visit(input, -1);
            return false;
        }
        if (terminal != null && !terminal.equals(input)) return declined = true;
        terminal = input;
        int cmp = made == 0 ? -1 : compare(use, made, spent, yield);
        if (cmp > 0) return false;
        if (cmp < 0) {
            result = null;
            spent = use;
            made = yield;
        }
        int option = options.get(key);
        if (result == null && option >= 0 && minimum % yield == 0 &&
                debit(port.candidates().get(option), port.multiplier()) == minimum && minimum / yield <= Long.MAX_VALUE / use)
            result = new Payment<>(input, minimum / yield * use, option, entry, minimum / yield);
        return false;
    }

    private static int compare(long a, long b, long c, long d) {
        if (a <= Long.MAX_VALUE / b && c <= Long.MAX_VALUE / d) return Long.compare(a * b, c * d);
        return valueOf(a).multiply(valueOf(b)).compareTo(valueOf(c).multiply(valueOf(d)));
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
