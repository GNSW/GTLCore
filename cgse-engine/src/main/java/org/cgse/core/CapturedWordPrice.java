// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Seek raw prices making each selected debit cheapest in its row. For a
 * selected key k and alternative h this suggests v[h] >= v[k]*c[k]/c[h].
 * Max-product relaxation uses one row at a time, no arc cross-product.
 * Output and slot alignment can be ambiguous. Only a proposal leaves this
 * class, to be checked over all original rules by CapturedCertification.
 */
final class CapturedWordPrice<K> implements AutoCloseable {
    private final List<CapturedBounds.Rule<K>> rules;
    private final Iterator<GraphRecipe<K>> words;
    private final CapturedBounds<K>.Units units;
    private final PlanningBudget budget;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final Map<K, Map<Integer, Set<K>>> taken = new HashMap<>();
    private final Map<K, ExactRational> rate = new HashMap<>();
    private final Set<K> raw;
    private final long limit;
    private long memory;
    private int pass, rule, slot;
    private boolean changed;
    private CapturedBounds.Price<K> result = CapturedBounds.Price.empty();

    CapturedWordPrice(List<CapturedBounds.Rule<K>> rules, Collection<GraphRecipe<K>> recipes,
                      CapturedBounds<K>.Units units, PlanningBudget budget) {
        this.rules = rules;
        this.words = recipes.iterator();
        this.units = units;
        this.raw = units.rawKeys();
        this.budget = budget;
        this.limit = CountLcg.searchAllowance(budget);
    }

    CapturedBounds.Price<K> result() { return result; }

    boolean step() {
        try (var turn = service.enter(budget)) {
            if (raw.size() < 2 || service.work() >= limit) return true;
            if (memory == 0 && !reserve(1024L + 1408L * raw.size())) return true;
            if (words.hasNext()) return index(words.next());
            if (taken.isEmpty()) return true;
            if (rule == rules.size()) {
                if (!changed) {
                    if (!rate.isEmpty()) result = scale();
                    return true;
                }
                // A strict increase after |raw| complete sweeps entails
                // contradictory suggestions, never model infeasibility.
                if (++pass >= raw.size()) return true;
                changed = false;
                rule = 0;
            }
            var current = rules.get(rule);
            budget.check();
            var selected = current.outputs().size() == 1 ? taken.get(current.outputs().get(0).what()) : null;
            if (selected == null || slot >= current.inputs().size()) {
                slot = 0;
                rule++;
                return false;
            }
            var row = current.inputs().get(slot);
            var keys = selected.get(slot++);
            return keys != null && row.candidates().size() > 1 && relax(row, keys);
        } catch (ExactRational.PrecisionLimit unavailable) {
            return true;
        }
    }

    private boolean index(GraphRecipe<K> r) {
        budget.check();
        if (r.outputs().size() != 1) return false;
        if (!reserve(128L + 384L * r.slots().size())) return true;
        var out = r.outputs().keySet().iterator().next();
        for (var edge : r.slots()) {
            budget.check();
            if (service.work() >= limit) return true;
            if (edge.inputSlot() >= 0 && raw.contains(edge.key())) {
                taken.computeIfAbsent(out, k -> new HashMap<>())
                        .computeIfAbsent(edge.inputSlot(), i -> new HashSet<>()).add(edge.key());
            }
        }
        return false;
    }

    private boolean relax(CapturedRecipe.Input<K> row, Set<K> keys) {
        var need = ExactRational.ZERO;
        for (var c : row.candidates()) {
            budget.check();
            if (service.work() >= limit) return true;
            if (!keys.contains(c.stack().what())) continue;
            var v = rate.getOrDefault(c.stack().what(), ExactRational.ONE);
            debit(v);
            var t = v.multiply(ExactRational.of(BigInteger.valueOf(c.stack().amount())));
            if (t.compareTo(need) > 0) need = t;
        }
        if (need.signum() == 0) return false;
        for (var c : row.candidates()) {
            budget.check();
            if (service.work() >= limit) return true;
            K k = c.stack().what();
            if (!raw.contains(k)) continue;
            debit(need);
            var q = need.divide(ExactRational.of(BigInteger.valueOf(c.stack().amount())));
            if (q.compareTo(rate.getOrDefault(k, ExactRational.ONE)) > 0) {
                rate.put(k, q);
                changed = true;
            }
        }
        return false;
    }

    private void debit(ExactRational q) {
        budget.operation(PlanningBudget.Operation.RATIONAL, q.numerator().bitLength() + q.denominator().bitLength());
    }

    private CapturedBounds.Price<K> scale() {
        var scale = BigInteger.ONE;
        for (var key : raw) {
            budget.check();
            var v = rate.get(key);
            if (v == null) continue;
            if (service.work() >= limit) return CapturedBounds.Price.empty();
            budget.operation(PlanningBudget.Operation.RATIONAL, scale.bitLength() + v.denominator().bitLength());
            scale = scale.divide(scale.gcd(v.denominator())).multiply(v.denominator());
            if (scale.bitLength() > ExactRational.MAX_BITS) return CapturedBounds.Price.empty();
        }
        var prices = new LinkedHashMap<K, BigInteger>();
        for (var k : raw) {
            budget.check();
            if (service.work() >= limit) return CapturedBounds.Price.empty();
            var v = rate.getOrDefault(k, ExactRational.ONE);
            budget.operation(PlanningBudget.Operation.RATIONAL, scale.bitLength() + v.numerator().bitLength());
            var p = scale.divide(v.denominator()).multiply(v.numerator());
            if (p.bitLength() > ExactRational.MAX_BITS) return CapturedBounds.Price.empty();
            prices.put(k, p);
        }
        return units.fromRoots(prices);
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
