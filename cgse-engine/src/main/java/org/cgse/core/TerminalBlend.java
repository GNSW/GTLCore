// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.LongPredicate;
import java.util.function.ToIntFunction;

import static org.cgse.core.PlanningBudget.Operation.INTEGER;
import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * Direct, single-product recipes with no returns. For each common input k
 * any mix producing d must pay at least d min_j cost(k,j)/yield(j). Round
 * d up to the output gcd and each debit up to its own gcd. Try to attain
 * these simultaneous lower bounds with an integral mix. Only a replay
 * paying every debit can succeed; no quantity cut follows from a miss.
 */
final class TerminalBlend<K> implements BatchResidual.Lots {
    private record Offer<K>(GraphRecipe<K> recipe, long units, double price, int order, boolean funded) {}
    private record Block<K>(Offer<K> offer, long runs) {}

    private static final class Pocket {
        long left, cost, units, step, used;
        int row = -1;
        boolean varied;
        Pocket(long stock) { left = stock; }

        void include(long debit, long output) {
            // Compare positive 126-bit cross products without allocating.
            long buy = Math.multiplyHigh(debit, units), best = Math.multiplyHigh(cost, output);
            int cmp = buy == best ? Long.compareUnsigned(debit * units, cost * output) : Long.compare(buy, best);
            varied |= units > 0 && cmp != 0;
            if (units == 0 || cmp < 0) {
                cost = debit;
                units = output;
            }
            step = gcd(step, debit);
        }

        boolean fund(BigInteger delivery, long quantum) {
            var lot = BigInteger.valueOf(step);
            var rate = BigInteger.valueOf(cost);
            var divisor = BigInteger.valueOf(units);
            var floor = CheckedAmounts.ceilDiv(delivery.multiply(rate), lot.multiply(divisor)).multiply(lot);
            if (floor.bitLength() <= 63) left = Math.max(left, floor.longValueExact());
            return delivery.add(BigInteger.valueOf(quantum)).multiply(rate)
                    .compareTo(BigInteger.valueOf(left).multiply(divisor)) > 0;
        }
    }

    private final PlanningBudget budget;
    private final K target;
    private final Map<K, Long> stock;
    private final Map<K, BigInteger> shortfall;
    private final List<GraphRecipe<K>> sources;
    private final ToIntFunction<K> incidence;
    private final LongPredicate space;
    private final Map<K, Pocket> room = new HashMap<>();
    private final Queue<Offer<K>> orders;
    private final List<Block<K>> paid = new ArrayList<>(), spare = new ArrayList<>();
    private final long[] counts;
    private long remaining, unfunded, quantum, incidences, differences, entries;
    private long minimum = Long.MAX_VALUE, maximum;
    private BatchResidual adjustment;
    private BigInteger delivery;
    private Iterator<Map.Entry<K, Pocket>> payments;
    private int cursor, constraints;
    private CountPackingCore.Relaxation lp;
    private long[] upper, outputs, limits;
    private long[][] inputs;
    private int prepared, fixed;
    private double scale;
    private boolean sorted, matched, tight, packing = true;
    private boolean preview, conditional;
    void allowBill() { preview = true; }
    boolean conditional() { return conditional; }

    TerminalBlend(K target, long amount, Map<K, Long> stock, List<GraphRecipe<K>> sources,
                  Map<K, BigInteger> shortfall, ToIntFunction<K> incidence, LongPredicate space, PlanningBudget budget) {
        this.target = target;
        remaining = unfunded = amount;
        counts = new long[sources.size()];
        this.stock = stock;
        this.shortfall = shortfall;
        this.sources = sources;
        this.incidence = incidence;
        this.space = space;
        this.budget = budget;
        orders = new PriorityQueue<>((a, b) -> {
            budget.operation(SCAN, 0);
            int cmp = Double.compare(a.price(), b.price());
            return cmp != 0 ? cmp : Integer.compare(a.order(), b.order());
        });
    }

    private static long gcd(long a, long b) {
        while (b != 0) {
            long next = a % b;
            a = b;
            b = next;
        }
        return a;
    }

    private void price(GraphRecipe<K> r) {
        long units = r.outputs().get(target);
        double cost = 0;
        boolean one = false, paid = true;
        for (var e : r.inputs().entrySet()) {
            budget.check();
            K key = e.getKey();
            long debit = e.getValue(), have = stock.getOrDefault(key, 0L);
            one |= have / 2 < debit;
            paid &= have >= debit;
            int count = incidence.applyAsInt(key);
            var row = room.computeIfAbsent(key, k -> new Pocket(have));
            if (count > 1) cost += (double) debit / Math.max(1, have);
            if (count == sources.size()) {
                budget.operations(INTEGER, 64, 4);
                row.include(debit, units);
            } else if (count > 1) row.varied = true;
        }
        budget.operations(INTEGER, 64, 2);
        if (maximum > 0) differences = gcd(differences, Math.abs(units - minimum));
        minimum = Math.min(units, minimum);
        maximum = Math.max(units, maximum);
        quantum = gcd(quantum, units);
        incidences += r.inputs().size();
        packing &= one;
        if (paid && unfunded > 0) unfunded -= units;
        orders.add(new Offer<>(r, units, cost / units, cursor - 1, paid));
    }

    @Override public boolean reserve(long bytes) { return space.test(bytes); }
    private Block<K> block(int i) {
        return i < paid.size() ? paid.get(i) : spare.get(i - paid.size());
    }

    @Override public long units(int i) {
        var block = block(i);
        return block.offer().units() * block.runs();
    }

    private void commit(Offer<K> offer, long runs) {
        for (var e : offer.recipe().inputs().entrySet()) {
            budget.operation(SCAN, 0);
            var p = room.get(e.getKey());
            p.used += runs * e.getValue();
        }
        counts[offer.order()] += runs;
    }

    @Override public boolean take(int i) {
        var block = block(i);
        for (var e : block.offer().recipe().inputs().entrySet()) {
            budget.operation(SCAN, 0);
            var p = room.get(e.getKey());
            if ((p.left - p.used) / e.getValue() < block.runs()) return false;
        }
        commit(block.offer(), block.runs());
        return true;
    }

    @Override public void undo(int i) {
        var block = block(i);
        commit(block.offer(), -block.runs());
    }

    private boolean split(Offer<K> offer, List<Block<K>> into, long runs) {
        for (long step = 1; runs > 0; step *= 2) {
            budget.check();
            if (!reserve(48)) return false;
            long count = Math.min(runs, step);
            if (count > 1) differences = 0;
            into.add(new Block<>(offer, count));
            entries += offer.recipe().inputs().size();
            runs -= count;
        }
        return true;
    }

    private boolean choose(Offer<K> offer) {
        if (packing && tight) {
            spare.add(new Block<>(offer, 1));
            entries += offer.recipe().inputs().size();
            return false;
        }
        long unit = offer.units();
        long upper = delivery.longValueExact() / unit - counts[offer.order()];
        long fit = tight ? remaining / unit : 1 + (remaining - 1) / unit;
        for (var e : offer.recipe().inputs().entrySet()) {
            budget.operation(SCAN, 0);
            var p = room.get(e.getKey());
            fit = Math.min(fit, (p.left - p.used) / e.getValue());
            upper = Math.min(upper, p.left / e.getValue() - counts[offer.order()]);
        }
        if (fit > 0) {
            commit(offer, fit);
            if (fit > (remaining - 1) / unit) return matched = true;
            remaining -= fit * unit;
        }
        if (!tight) {
            // Each producer can fire at most once on this opening. Save the
            // individually affordable lots displaced by shared inputs. They
            // can complete a bill, never certify a stock lower bound.
            if (preview && packing && unfunded <= 0 && offer.funded() && fit == 0)
                spare.add(new Block<>(offer, 1));
            return false;
        }
        // Around the paid point, expose one large output's worth of each
        // variable. Binary splitting covers every integer in that interval.
        // Offset-normalized exchanges must preserve unit cardinalities.
        int length = BatchResidual.width(incidences, sources.size());
        long size = maximum / quantum > length ? 1 : Math.min(1 + (maximum / unit) * 3, length / (unit / quantum));
        return !split(offer, paid, Math.min(counts[offer.order()], size)) ||
                !split(offer, spare, Math.min(upper - fit, size));
    }

    // Maximize delivery ignoring inputs whose debit is strictly proportional
    // to output. A normalized column is an affordable whole box of firings.
    // Rescale the point onto the requested delivery before integer repair.
    private boolean seed() {
        int n = sources.size();
        if (upper == null) {
            long cells = (n + (long) constraints) * constraints;
            long bytes = 1536L + 64L * (n + (long) constraints) + 16L * cells;
            if (cells > 8L * incidences || (long) n * n > 8L * incidences && (n + constraints) * (long)(constraints + 1) > budget.remainingWork() / 256 || bytes > budget.availableBytes() || !reserve(bytes)) {
                fixed = n;
                return true;
            }
            inputs = new long[constraints][n];
            outputs = new long[n];
            limits = new long[constraints];
            upper = new long[n];
        }
        if (prepared < n) {
            int i = prepared++;
            var r = sources.get(i);
            long y = r.outputs().get(target), cap = remaining / y;
            for (var e : r.inputs().entrySet()) {
                budget.operation(SCAN, 0);
                cap = Math.min(cap, room.get(e.getKey()).left / e.getValue());
            }
            upper[i] = cap;
            outputs[i] = y * cap;
            for (var e : r.inputs().entrySet()) {
                budget.operation(SCAN, 0);
                var p = room.get(e.getKey());
                if (p.row < 0) continue;
                inputs[p.row][i] = e.getValue() * cap;
                limits[p.row] = p.left;
            }
            return false;
        }
        if (lp == null) {
            lp = new CountPackingCore.Relaxation(inputs, limits, outputs, budget);
            inputs = null;
        }
        if (!lp.done) {
            if (lp.step()) return false;
            fixed = n;
            return true;
        }
        if (fixed == 0) {
            budget.charge(n);
            double total = 0;
            for (int i = 0; i < n; i++) total += outputs[i] * lp.point[i];
            scale = Math.min(1, remaining / total);
        }
        int j = fixed++;
        var r = sources.get(j);
        long unit = r.outputs().get(target);
        long count = Math.min(remaining / unit, (long) (upper[j] * lp.point[j] * scale + 1e-7) - 1);
        if (count <= 0) return false;
        for (var e : r.inputs().entrySet()) {
            budget.operation(SCAN, 0);
            var p = room.get(e.getKey());
            count = Math.min(count, (p.left - p.used) / e.getValue());
        }
        if (count > 0) {
            commit(new Offer<>(r, unit, 0, j, true), count);
            remaining -= count * unit;
        }
        return false;
    }

    boolean step() {
        budget.check();
        if (!sorted) {
            if (cursor < sources.size()) {
                price(sources.get(cursor++));
                return false;
            }
            if (payments == null) {
                var unit = BigInteger.valueOf(quantum);
                delivery = CheckedAmounts.ceilDiv(BigInteger.valueOf(remaining), unit).multiply(unit);
                payments = room.entrySet().iterator();
                if (delivery.bitLength() > 63) return true;
                remaining = delivery.longValueExact();
            }
            if (payments.hasNext()) {
                var entry = payments.next();
                var pocket = entry.getValue();
                if (pocket.varied) pocket.row = constraints++;
                if (pocket.step != 0) {
                    budget.operations(INTEGER, 128, 6);
                    long initial = pocket.left;
                    tight |= pocket.fund(delivery, quantum);
                    if (pocket.left > initial)
                        shortfall.put(entry.getKey(), BigInteger.valueOf(pocket.left - initial));
                }
                return false;
            }
            if (tight && !packing && constraints > 0 && fixed < sources.size() && !seed()) return false;
            if (remaining == 0) return matched = true;
            if (!orders.isEmpty()) return choose(orders.remove());
            sorted = true;
            int n = paid.size() + spare.size();
            if (!tight && n > 0) {
                conditional = true;
                cursor = 0;
                return false;
            }
            if (n == 0 || !tight) return true;
            adjustment = new BatchResidual(remaining, this, n,
                    minimum, maximum, quantum, differences, entries, budget);
            adjustment.fundedPrefix(paid.size());
            return false;
        }
        if (conditional) {
            if (cursor == spare.size()) return true;
            var offer = spare.get(cursor++).offer();
            counts[offer.order()] = 1;
            if (offer.units() >= remaining) return matched = true;
            remaining -= offer.units();
            return false;
        }
        if (!adjustment.step()) return false;
        matched = adjustment.matched();
        return true;
    }

    boolean packing() { return sorted && packing && unfunded <= 0 && CountPackingStructure.supportsSize(sources.size()); }
    boolean matched() { return matched; }
    long runs(int i) { return counts[i]; }
}
