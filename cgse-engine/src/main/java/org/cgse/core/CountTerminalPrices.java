// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;

/**
 * A lower bound on total raw shortfall in a single-output, consumer-first DAG.
 * Price a product at the cheapest input value per unit, rounded down. No recipe
 * can increase value. Only a tight point needs to exclude waste and surplus.
 */
final class CountTerminalPrices {
    final BigInteger[] unit, price, loss, demand, room;
    private BigInteger value = ZERO;
    private boolean positive = true;
    private boolean lossless = true;
    private BigInteger bill;

    CountTerminalPrices(int keys, int columns, BigInteger[] scale) {
        price = new BigInteger[keys];
        demand = new BigInteger[keys];
        room = new BigInteger[keys];
        loss = new BigInteger[columns];
        Arrays.fill(loss, ZERO);
        Arrays.fill(room, ZERO);
        unit = scale;
    }

    BigInteger scale(int i) { return unit == null ? ONE : unit[i]; }
    BigInteger value() { return value; }
    BigInteger bill() { return bill == null ? value : bill; }
    boolean tightDomain() { return positive && value.signum() >= 0; }
    boolean balanced() { return lossless; }

    boolean price(BalancedFlow.Material<?> m, BigInteger due) {
        if (m.perPush) return false;
        int i = m.index;
        BigInteger size = scale(i);
        // Costs of all inputs have already been accumulated in loss[].
        BigInteger best = m.raw ? ONE : null;
        for (var e : m.terms.entrySet()) {
            if (e.getValue().signum() <= 0) continue;
            if (m.raw) return false;
            var p = loss[e.getKey()].divide(e.getValue());
            best = best == null ? p : best.min(p);
        }
        if (best == null) return false;
        positive &= best.signum() > 0;
        price[i] = best;
        demand[i] = due.divide(size);
        value = value.add(demand[i].multiply(best));
        for (var e : m.terms.entrySet()) {
            int j = e.getKey();
            var count = e.getValue();
            loss[j] = loss[j].subtract(count.divide(size).multiply(best));
            if (count.signum() > 0 && loss[j].signum() != 0) lossless = false;
        }
        return true;
    }

    // When every producer preserves value in physical units, use the same
    // lot everywhere. Otherwise try independent material denominations.
    BigInteger[] denominations(List<? extends BalancedFlow.Material<?>> materials, PlanningBudget budget) {
        var sizes = new BigInteger[price.length];
        Arrays.fill(sizes, ONE);
        BigInteger common = ZERO;
        boolean useful = false;
        for (var m : materials) if (m.raw) {
            BigInteger gcd = ZERO;
            for (var n : m.terms.values()) {
                budget.check();
                gcd = gcd.gcd(n);
                if (gcd.equals(ONE)) break;
            }
            if (gcd.signum() == 0) return null;
            sizes[m.index] = gcd;
            useful |= !gcd.equals(ONE);
            common = common.gcd(gcd);
            if (lossless && common.equals(ONE)) return null;
        }
        if (!useful) return null;
        if (lossless) for (var m : materials) if (m.raw) sizes[m.index] = common;
        return sizes;
    }

    /**
     * A raw material may occur only in multiples of several lots. An
     * unbalanced pair of offers determines the one-coordinate adjustment
     * that would equalize their costs per output. Require an exact divisor
     * and reprice the whole graph before using a suggestion.
     */
    BigInteger[] refine(List<? extends BalancedFlow.Material<?>> materials, PlanningBudget budget) {
        if (lossless || unit == null) return null;
        for (int k = materials.size() - 1; k >= 0; k--) {
            var m = materials.get(k);
            if (m.raw) continue;
            int a = -1;
            budget.charge(m.terms.size());
            for (var e : m.terms.entrySet()) {
                if (e.getValue().signum() <= 0) continue;
                int b = e.getKey();
                if (a < 0) { a = b; continue; }
                var x = m.terms.get(a);
                var y = e.getValue();
                var gap = loss[b].multiply(x).subtract(loss[a].multiply(y));
                if (gap.signum() == 0) continue;
                for (var r : materials) if (r.raw && !unit[r.index].equals(ONE)) {
                    var size = unit[r.index];
                    var delta = r.terms.getOrDefault(b, ZERO).multiply(x)
                            .subtract(r.terms.getOrDefault(a, ZERO).multiply(y)).divide(size);
                    budget.check();
                    if (delta.signum() != gap.signum()) continue;
                    var factor = gap.divideAndRemainder(delta);
                    if (factor[1].signum() != 0) continue;
                    var next = size.divideAndRemainder(factor[0].add(ONE));
                    if (next[1].signum() == 0 && agrees(materials, r, factor[0], budget)) {
                        var proposed = unit.clone();
                        proposed[r.index] = next[0];
                        return proposed;
                    }
                }
                return null;
            }
        }
        return null;
    }

    private boolean agrees(List<? extends BalancedFlow.Material<?>> materials, BalancedFlow.Material<?> r,
                           BigInteger extra, PlanningBudget budget) {
        for (var m : materials) if (!m.raw) {
            budget.charge(m.terms.size());
            BigInteger cost = null, output = null;
            for (var e : m.terms.entrySet()) if (e.getValue().signum() > 0) {
                int j = e.getKey();
                var adjusted = loss[j].subtract(r.terms.getOrDefault(j, ZERO).divide(unit[r.index]).multiply(extra));
                if (cost != null && !cost.multiply(e.getValue()).equals(adjusted.multiply(output))) return false;
                output = e.getValue();
                cost = adjusted;
            }
        }
        return true;
    }

    /**
     * At least value extra lots are needed. The first lot of raw i costs
     * unit[i] minus its loose stock. All subsequent lots cost unit[i].
     * Pay all strictly cheaper first lots, restrict ties to their actual
     * capacities. Any solution at this cost must make exactly this many
     * purchases, consume all full lots and discard no priced outputs.
     */
    void priceLots(List<? extends BalancedFlow.Material<?>> materials, BigInteger[] physical) {
        if (value.signum() == 0) return;
        if (unit == null) {
            for (var m : materials) if (m.raw) room[m.index] = value;
            return;
        }
        var first = new BigInteger[unit.length];
        var sorted = new ArrayList<BigInteger>();
        BigInteger floor = null;
        for (var m : materials) if (m.raw) {
            int i = m.index;
            first[i] = unit[i].subtract(physical[i].negate().mod(unit[i]));
            sorted.add(first[i]);
            floor = floor == null ? unit[i] : floor.min(unit[i]);
        }
        sorted.sort(null);
        BigInteger pivot = value.compareTo(valueOf(sorted.size())) > 0 ? floor : floor.min(sorted.get(value.intValue() - 1));
        int end = 0;
        while (end < sorted.size() && sorted.get(end).compareTo(pivot) <= 0) end++;
        boolean all = pivot.compareTo(floor) < 0 && value.equals(valueOf(end));
        bill = ZERO;
        for (var m : materials) if (m.raw) {
            int i = m.index;
            if (first[i].compareTo(pivot) < 0 || all && first[i].equals(pivot)) {
                demand[i] = demand[i].subtract(ONE);
                value = value.subtract(ONE);
                bill = bill.add(first[i]);
            }
        }
        bill = bill.add(pivot.multiply(value));
        if (value.signum() > 0) for (var m : materials) if (m.raw) {
            int i = m.index;
            if (unit[i].equals(pivot)) room[i] = value;
            else if (first[i].equals(pivot)) room[i] = ONE;
        }
    }
}
