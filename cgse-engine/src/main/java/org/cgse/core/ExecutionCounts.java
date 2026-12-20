// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Owner-thread counters for accepted runs and undispatched work. Keep exact
 * large totals as a base plus a signed delta, so even a huge repeat doesn't
 * need a new BigInteger on each small grant. Snapshots materialize the sum.
 */
final class ExecutionCounts<K> {
    private static final class Cell {
        private BigInteger base;
        private long delta;

        BigInteger exact() {
            if (base == null) return BigInteger.valueOf(delta);
            return delta == 0 ? base : base.add(BigInteger.valueOf(delta));
        }

        long capped() {
            return base == null ? delta : ExactAmounts.capped(exact());
        }

        void set(BigInteger count) {
            if (count.bitLength() <= 63) {
                base = null;
                delta = count.longValue();
            } else {
                base = count;
                delta = 0;
            }
        }
    }

    private final Map<K, Cell> cells = new LinkedHashMap<>();

    void put(K key, BigInteger count) {
        if (count.signum() < 0) throw new IllegalStateException("Negative execution count");
        if (count.signum() == 0) cells.remove(key);
        else cells.computeIfAbsent(key, ignored -> new Cell()).set(count);
    }

    void add(K key, long count) {
        if (count <= 0) throw new IllegalArgumentException("Nonpositive execution count");
        var cell = cells.computeIfAbsent(key, ignored -> new Cell());
        if (cell.delta <= Long.MAX_VALUE - count) cell.delta += count;
        else cell.set(cell.exact().add(BigInteger.valueOf(count)));
    }

    void add(K key, BigInteger runs, long unit) {
        if (runs.signum() < 0 || unit < 0) throw new IllegalArgumentException("Negative execution amount");
        if (unit == 0 || runs.signum() == 0) return;
        if (runs.bitLength() <= 63 && runs.longValue() <= Long.MAX_VALUE / unit) {
            add(key, runs.longValue() * unit);
        } else {
            put(key, exact(key).add(runs.multiply(BigInteger.valueOf(unit))));
        }
    }

    void take(K key, long runs, long unit) {
        var cell = cells.get(key);
        if (cell == null || unit <= 0 || runs <= 0) throw new IllegalStateException("Invalid dispatch debit");
        if (runs <= Long.MAX_VALUE / unit) {
            long amount = runs * unit;
            if (cell.base == null) {
                if (cell.delta < amount) throw new IllegalStateException("Execution count underflow");
                cell.delta -= amount;
                if (cell.delta == 0) cells.remove(key);
                return;
            }
            // The base exceeds Long.MAX_VALUE. Keep delta strictly above
            // Long.MIN_VALUE so a retained entry always has a positive sum.
            if (cell.delta >= amount - Long.MAX_VALUE) {
                cell.delta -= amount;
                return;
            }
        }
        put(key, cell.exact().subtract(BigInteger.valueOf(runs).multiply(BigInteger.valueOf(unit))));
    }

    BigInteger exact(K key) {
        var cell = cells.get(key);
        return cell == null ? BigInteger.ZERO : cell.exact();
    }

    long capped(K key) {
        var cell = cells.get(key);
        if (cell == null) return 0;
        return cell.capped();
    }

    void forEach(BiConsumer<K, BigInteger> action) {
        cells.forEach((key, cell) -> action.accept(key, cell.exact()));
    }

    // The host-facing counters need a detached capped copy, but no intermediate
    // exact map. A retained cell is always positive, even after a wide debit.
    Map<K, Long> longView() {
        var copy = new LinkedHashMap<K, Long>();
        cells.forEach((key, cell) -> copy.put(key, cell.capped()));
        return Collections.unmodifiableMap(copy);
    }

    Map<K, BigInteger> snapshot() {
        var copy = new LinkedHashMap<K, BigInteger>();
        forEach(copy::put);
        return Collections.unmodifiableMap(copy);
    }

    Set<K> keySet() { return cells.keySet(); }
    boolean isEmpty() { return cells.isEmpty(); }
    void remove(K key) { cells.remove(key); }
    void clear() { cells.clear(); }
}
