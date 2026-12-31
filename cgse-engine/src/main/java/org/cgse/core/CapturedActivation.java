// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Consumer;

import static java.math.BigInteger.*;

/**
 * A lower bound on how much of a material must be obtained without first
 * using it. Each eligible price is an additional row in the dual, independent
 * of the ordinary balance price of that material.
 */
final class CapturedActivation<K> {
    private static final class Need {
        BigInteger startup;
        BigInteger debit, gross;
        int sources;
    }

    private final CapturedBounds.Order<K> order;
    private final Runnable tick;
    private final Consumer<BigInteger> integer;
    private final Map<K, Need> needs = new LinkedHashMap<>();
    private final Map<CapturedBounds.Rule<K>, Set<K>> gated = new IdentityHashMap<>();
    private final Map<K, BigInteger> deficits = new LinkedHashMap<>();
    private int suppliers;

    CapturedActivation(CapturedBounds.Order<K> order, Runnable tick, Consumer<BigInteger> integer) {
        this.order = order;
        this.tick = tick;
        this.integer = integer;
    }

    /** One incidence scan per recipe. No products of alternative sets. */
    void add(CapturedBounds.Rule<K> rule) {
        tick.run();
        var costs = new LinkedHashMap<K, BigInteger>();
        var outputs = new HashSet<K>();
        var gross = ZERO;
        for (var out : rule.outputs()) {
            tick.run();
            if (out.amount() <= 0) continue;
            outputs.add(out.what());
            if (order.target().equals(out.what())) gross = gross.add(valueOf(out.amount()));
        }
        for (var input : rule.inputs()) {
            tick.run();
            if (input.candidates().isEmpty()) return;
            var key = input.candidates().get(0).stack().what();
            long min = Long.MAX_VALUE;
            var copies = valueOf(input.multiplier());
            for (var c : input.candidates()) {
                tick.run();
                min = c.configuration() || !key.equals(c.stack().what()) ? 0 : Math.min(min, c.stack().amount());
                if (c.remaining() != null) {
                    outputs.add(c.remaining());
                    if (order.target().equals(c.remaining())) gross = gross.add(copies);
                }
                // A reusable configuration is returned unchanged. It gives
                // no new supply, but may contribute to reported gross yield.
                if (c.reusable() && order.target().equals(c.stack().what()))
                    gross = gross.add(copies.multiply(valueOf(c.stack().amount())));
            }
            if (min > 0) costs.merge(key, copies.multiply(valueOf(min)), BigInteger::add);
        }
        if (gross.signum() > 0) suppliers++;
        for (var term : costs.entrySet()) {
            tick.run();
            var k = term.getKey();
            if (order.target().equals(k) || order.external().contains(k)) continue;
            var q = term.getValue();
            if (gross.signum() == 0 && !outputs.contains(k)) continue;
            var need = needs.computeIfAbsent(k, ignored -> new Need());
            if (outputs.contains(k)) {
                gated.computeIfAbsent(rule, ignored -> new HashSet<>()).add(k);
                need.startup = need.startup == null ? q : need.startup.min(q);
            }
            if (gross.signum() > 0) {
                need.sources++;
                if (need.gross == null || q.multiply(need.gross).compareTo(gross.multiply(need.debit)) < 0) {
                    need.gross = gross;
                    need.debit = q;
                }
            }
        }
    }

    void finish() {
        var target = order.target();
        if (order.external().contains(target)) return;
        var demand = order.demand(target).max(order.force() ? valueOf(order.amount()) : ZERO);
        for (var e : needs.entrySet()) {
            tick.run();
            var k = e.getKey();
            var n = e.getValue();
            if (n.startup == null) continue;
            // Case 1. At the first gated producer every input is already
            // available. No gated output can pay that first debit.
            // Case 2. No such firing. Pay all mandatory target-related
            // debits and the final reserve using only ungated supply.
            var ordinary = valueOf(order.required().getOrDefault(k, 0L));
            if (n.sources == suppliers && suppliers > 0 && demand.signum() > 0)
                ordinary = ordinary.add(demand.multiply(n.debit).add(n.gross.subtract(ONE)).divide(n.gross));
            var gap = n.startup.min(ordinary).subtract(PlanningInventory.exactAmount(order.stock(), k));
            integer.accept(gap);
            if (gap.signum() > 0) deficits.put(k, gap);
        }
        needs.clear();
    }

    Map<K, BigInteger> deficits() { return deficits; }

    boolean credits(CapturedBounds.Rule<K> rule, K key) {
        return !gated.getOrDefault(rule, Set.of()).contains(key);
    }
}
