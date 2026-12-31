// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * Inventory for a small physical search, one non-negative field per material.
 * The sign bit signals a failed operation. All arithmetic is exact within
 * these fields. A dropped transition invalidates coverage of the stock graph.
 */
final class StockLanes<K> {
    private record Lane(int shift, long unit, long mask) {
        long read(long word) { return (word >>> shift) & mask; }
    }

    private final Map<K, Lane> lanes = new HashMap<>();
    private final Set<K> external, produced;
    private final Map<K, Long> stock;
    private final PlanningBudget budget;
    private Lane deliver;
    long high, initial, goal, credit, meter;

    StockLanes(Map<K, Long> stock, Set<K> external, Set<K> produced, PlanningBudget budget) {
        this.stock = stock;
        this.external = external;
        this.produced = produced;
        this.budget = budget;
    }

    static final class Demand {
        long unit, largest;
        long minDebit = Long.MAX_VALUE, maxGain;
        int payments;
        boolean produced;

        void observe(long amount, boolean input) {
            unit = CheckedAmounts.commonUnit(unit, amount);
            largest = Math.max(largest, amount);
            if (input) payments++; else produced = true;
        }
    }

    // Fit the opening, goal and largest single payment or receipt.
    // A later carry drops that candidate only and cannot prove a deficit.
    // Residue below the gcd of all ports is invariant. The target starts
    // empty, so its required number of units rounds up.
    boolean encodeStock(Map<K, Demand> keys, K target, long amount, int size, BigInteger limit) {
        int shift = 0;
        for (var entry : keys.entrySet()) {
            budget.compilationCheck();
            var key = entry.getKey();
            var span = entry.getValue();
            var have = PlanningInventory.exactAmount(stock, key).divide(BigInteger.valueOf(span.unit));
            long need = key.equals(target) ? 1 + (amount - 1) / span.unit : 0;
            int width = Math.max(have.bitLength(), Long.SIZE - Long.numberOfLeadingZeros(
                    Math.max(need, span.largest / span.unit)));
            if (limit != null && span.maxGain > 0) {
                // At most limit further firings. Every change is divisible
                // by this lane's gcd, even when a key is returned.
                budget.compilationCheck();
                var gain = BigInteger.valueOf(span.maxGain / span.unit);
                width = Math.max(width, have.add(limit.multiply(gain)).bitLength());
            }
            if (have.signum() < 0 || width > 31 || shift + width > 63) return false;
            long flag = 1L << (shift + width - 1);
            lanes.put(key, new Lane(shift, span.unit, (1L << width) - 1));
            high |= flag;
            initial |= have.longValue() << shift;
            goal |= need << shift;
            if (span.payments == size && !span.produced && have.signum() > 0)
                meter = flag;
            shift += width;
        }
        deliver = lanes.get(target);
        return meter != 0 && deliver != null;
    }

    boolean encode(Set<K> keys, ToLongFunction<K> units, K target, long amount, boolean force,
            Map<K, Long> seeds, Map<K, BigInteger> caps) {
        int bits = width(keys.size());
        if (bits == 0 || external.contains(target)) return false;
        for (var key : seeds.keySet()) {
            budget.check();
            if (!external.contains(key) && !keys.contains(key)) return false;
        }
        // A terminal never grows. Preserve at least its uniform share
        // for possible credit. Give all spare bits to producible keys.
        int rawBits = 0, flexible = keys.size();
        if (produced != null) for (K key : keys) {
            budget.check();
            if (!key.equals(target) && !produced.contains(key)) {
                long unit = units.applyAsLong(key);
                if (unit <= 0) return false;
                var have = PlanningInventory.exactAmount(stock, key);
                rawBits += Math.max(bits, have.divide(BigInteger.valueOf(unit)).bitLength());
                flexible--;
            }
        }
        if (flexible == 0) return false;
        int shared = Math.min(31, (63 - rawBits) / flexible);
        if (shared < 1) return false;
        int shift = 0;
        for (K key : keys) {
            budget.check();
            if (external.contains(key)) continue;
            var unit = BigInteger.valueOf(units.applyAsLong(key));
            if (unit.signum() <= 0) return false;
            var have = PlanningInventory.exactAmount(stock, key);
            var need = BigInteger.valueOf(seeds.getOrDefault(key, 0L));
            if (key.equals(target)) {
                if (force) need = need.max(have);
                need = need.add(BigInteger.valueOf(amount));
            }
            // The remainder cannot change. Subtract it once from the
            // final requirement, then round the remaining demand up.
            var parts = have.divideAndRemainder(unit);
            var required = need.subtract(parts[1]).add(unit).subtract(BigInteger.ONE).divide(unit);
            boolean raw = produced != null && !key.equals(target) && !produced.contains(key);
            int width = raw ? Math.max(bits, parts[0].bitLength()) : shared;
            if (shift + width > 63 || have.signum() < 0 || parts[0].bitLength() > width
                    || required.bitLength() > width) return false;
            long mask = (1L << width) - 1;
            lanes.put(key, new Lane(shift, unit.longValue(), mask));
            high |= Long.highestOneBit(mask) << shift;
            goal |= required.longValue() << shift;
            initial |= parts[0].longValue() << shift;
            if (raw && caps != null) {
                // Translate this field by B. Every prefix up to the first
                // use of this credit maps to an original stock prefix.
                long room = mask - parts[0].longValue();
                if (!caps.isEmpty()) {
                    var limit = caps.getOrDefault(key, BigInteger.ZERO);
                    room = parts[1].add(limit).divide(unit).min(BigInteger.valueOf(room)).longValue();
                }
                credit |= room << shift;
            }
            shift += width;
        }
        deliver = lanes.get(target);
        if (deliver == null || difference(initial, goal, high) >= 0) return false;
        initial += credit;
        return true;
    }

    long target(long word) { return deliver.read(word); }
    int targetBit() { return deliver.shift + Long.bitCount(deliver.mask) - 1; }
    int size() { return lanes.size(); }

    // An option omitted from the packed projection may be unavailable
    // even once. In the stock graph no producer can increase this bound.
    boolean unavailable(K key, long amount) {
        return !produced.contains(key)
                && PlanningInventory.exactAmount(stock, key).compareTo(BigInteger.valueOf(amount)) < 0;
    }

    static int width(int size) { return size < 2 || size > 63 ? 0 : 63 / size; }

    // All lanes use nonnegative numbers. A carry or borrow into another
    // lane (including the sign bit) invalidates the whole operation.
    static long sum(long a, long b, long high) {
        long v = a + b;
        return (((a & b) | ((a | b) & ~v)) & high) == 0 ? v : -1;
    }

    static long difference(long a, long b, long high) {
        long v = a - b;
        return (((~a & b) | (~(a ^ b) & v)) & high) == 0 ? v : -1;
    }

    long pack(K key, long amount) {
        if (external.contains(key)) return 0;
        Lane lane = lanes.get(key);
        if (lane == null || amount <= 0 || amount % lane.unit != 0 || amount / lane.unit > lane.mask) return -1;
        return (amount / lane.unit) << lane.shift;
    }

    long pack(Map<K, Long> ports) {
        long result = 0;
        for (var port : ports.entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            long part = pack(port.getKey(), port.getValue());
            if (part < 0 || (result = sum(result, part, high)) < 0) return -1;
        }
        return result;
    }

    // Set the high bit in exactly the lanes where a >= b. Set the
    // minuend's high bits and clear the subtrahend's to isolate the
    // low-bit comparison. Unequal high bits decide the other lanes.
    static long atLeast(long a, long b, long high) {
        long low = (a | high) - (b & ~high);
        return ((low & ~(a ^ b)) | (a & ~b)) & high;
    }

    // Reverse the word so each selection bit is the low bit of a
    // field. Adding to 011..11 toggles exactly the chosen fields.
    static long expand(long selected, long high) {
        long ones = ~((high << 1) | 1L);
        return ones ^ Long.reverse(Long.reverse(ones) + Long.reverse(selected));
    }

    long minimum(long x, long y) {
        long choose = expand(atLeast(x, y, high), high);
        return (y & choose) | (x & ~choose);
    }

    long maximum(long x, long y) {
        long choose = expand(atLeast(x, y, high), high);
        return (x & choose) | (y & ~choose);
    }

    // A negative word means that this bound cannot be represented.
    long scale(long unit, long n) {
        long total = 0;
        for (; n > 0; n >>>= 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if ((n & 1) != 0 && (total = sum(total, unit, high)) < 0) return -1;
            if (n > 1 && (unit = sum(unit, unit, high)) < 0) return -1;
        }
        return total;
    }

    long read(long word, long end) {
        return (word & ((end << 1) - 1)) >>> shift(end);
    }

    private int shift(long end) {
        return Long.SIZE - Long.numberOfLeadingZeros(high & (end - 1));
    }

    /** Count useful, fully paid units for scheduling only. */
    long covered(long stock, long demand) {
        return units(minimum(spendable(stock), demand));
    }

    long units(long word) {
        long total = 0;
        for (long active = high ^ atLeast(0, word, high); active != 0; active &= active - 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            long end = Long.lowestOneBit(active);
            total += read(word, end);
        }
        return total;
    }

    /** Stop a repeat at the first useful threshold or full field. Each
     *  field at the next period boundary must fit without carrying. */
    long extraCopies(long stock, long gain, long demand) {
        long copies = Long.MAX_VALUE;
        boolean useful = false;
        for (long active = high ^ atLeast(0, gain, high); active != 0; active &= active - 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            long end = Long.lowestOneBit(active);
            int shift = shift(end);
            long mask = ((end << 1) - 1) >>> shift;
            long step = (gain >>> shift) & mask;
            long have = (stock >>> shift) & mask;
            long need = (demand >>> shift) & mask;
            if (have < need) {
                useful = true;
                copies = Math.min(copies, 1 + (need - have - 1) / step);
            }
            copies = Math.min(copies, (mask - have) / step);
        }
        return useful ? copies : 0;
    }

    long spendable(long balance) {
        if (credit == 0) return balance;
        long enough = atLeast(balance, credit, high);
        long keep = expand(enough, high);
        return (balance & keep) - (credit & keep);
    }

    // Sum of borrowed whole units. Used for search order only, never
    // as the physical bill or as a price comparing different materials.
    long debt(long stock) {
        long low = atLeast(stock, credit, high) ^ high;
        if (low == 0) return 0;
        long result = 0;
        for (; low != 0; low &= low - 1) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            long end = Long.lowestOneBit(low);
            int k = shift(end);
            long field = (end << 1) - (1L << k);
            result += ((credit & field) - (stock & field)) >>> k;
        }
        return result;
    }

    // A borrowed key cannot be produced, so its last prefix is the
    // deepest one. Restore the original sub-unit remainder before
    // passing only the amount actually drawn to physical validation.
    Map<K, BigInteger> refill(long finalStock) {
        if (credit == 0 || difference(finalStock, credit, high) >= 0) return Map.of();
        var result = new LinkedHashMap<K, BigInteger>();
        for (var e : lanes.entrySet()) {
            budget.compilationCheck();
            var lane = e.getValue();
            long spent = lane.read(credit) - lane.read(finalStock);
            if (spent <= 0) continue;
            var unit = BigInteger.valueOf(lane.unit);
            var rem = PlanningInventory.exactAmount(stock, e.getKey()).remainder(unit);
            result.put(e.getKey(), BigInteger.valueOf(spent).multiply(unit).subtract(rem));
        }
        return result;
    }
}
