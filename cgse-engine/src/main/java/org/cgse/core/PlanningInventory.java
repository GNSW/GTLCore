// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Planning estimates and suffix funding requirements, without physical inventory access. */
public final class PlanningInventory {

    private PlanningInventory() {}

    // Dominance and per-key proof attempts short-circuit and charge
    // visited terms. Preserve encounter order across a freeze, including
    // seed handoffs from region scheduling. Do not normalize proof inputs.
    static <K, V> Map<K, V> orderedCopy(Map<K, V> source) {
        var entries = source.entrySet().iterator();
        if (!entries.hasNext()) return Map.of();
        var entry = entries.next();
        if (!entries.hasNext()) return Map.of(entry.getKey(), entry.getValue());
        var copy = new LinkedHashMap<K, V>();
        while (true) {
            copy.put(Objects.requireNonNull(entry.getKey()), Objects.requireNonNull(entry.getValue()));
            if (!entries.hasNext()) return Collections.unmodifiableMap(copy);
            entry = entries.next();
        }
    }

    /**
     * Immutable planning input. Map access is the bounded one-transfer view;
     * material balances use exactAmount/exactAmounts. Preserve this snapshot
     * when passing it to another planning operation (do not copy its long view).
     */
    @SuppressWarnings("unchecked")
    public static <K> Map<K, Long> exactSnapshot(Map<K, ? extends Number> source) {
        if (source instanceof FrozenAmounts<?> frozen) return (Map<K, Long>) frozen;
        Map<K, Long> values = new LinkedHashMap<>();
        Map<K, BigInteger> wide = new LinkedHashMap<>();
        source.forEach((key, number) -> {
            Objects.requireNonNull(key);
            BigInteger count = ExactAmounts.of(number);
            if (count.signum() == 0) return;
            values.put(key, ExactAmounts.capped(count));
            if (count.compareTo(ExactAmounts.LONG_MAX) > 0) wide.put(key, count);
        });
        return new FrozenAmounts<>(Collections.unmodifiableMap(values), Collections.unmodifiableMap(wide));
    }

    public static BigInteger exactAmount(Map<?, Long> stock, Object key) {
        if (stock instanceof FrozenAmounts<?> frozen) {
            BigInteger wide = frozen.wide.get(key);
            if (wide != null) return wide;
        }
        return BigInteger.valueOf(stock.getOrDefault(key, 0L));
    }

    public static <K> Map<K, BigInteger> exactAmounts(Map<K, Long> stock) {
        Map<K, BigInteger> result = new LinkedHashMap<>();
        // Validate each ownership source before merging or excluding a key.
        // A negative forecast cannot be hidden by stock in the wide path.
        var wide = stock instanceof FrozenAmounts<?> frozen ? frozen.wide : null;
        stock.forEach((key, value) -> {
            Objects.requireNonNull(key);
            CheckedAmounts.nonNegative(value);
            var exact = wide == null ? null : wide.get(key);
            result.put(key, exact == null ? BigInteger.valueOf(value) : exact);
        });
        return Collections.unmodifiableMap(result);
    }

    public static boolean hasWideAmounts(Map<?, Long> stock) {
        return stock instanceof FrozenAmounts<?> frozen && !frozen.wide.isEmpty();
    }

    static <K> boolean sameAmounts(Map<K, Long> left, Map<K, Long> right) {
        return left == right || left.equals(right) &&
                (!(hasWideAmounts(left) || hasWideAmounts(right)) || exactAmounts(left).equals(exactAmounts(right)));
    }

    static <K> Map<K, Long> withAmount(Map<K, Long> source, K key, BigInteger amount) {
        var values = new LinkedHashMap<>(exactAmounts(source));
        values.put(key, amount);
        return exactSnapshot(values);
    }

    public static <K> Map<K, Long> availability(Map<K, Long> network, Map<K, Long> forecast) {
        return availability(network, forecast, null);
    }

    /** Capture once; continuations can share this owned, read-only value without copying it again. */
    static <K> Map<K, Long> snapshot(Map<K, Long> source) {
        if (source instanceof FrozenAmounts<?>) return source;
        return new FrozenAmounts<>(GraphRecipe.amounts(source), Map.of());
    }

    // Retained seeds must coexist in one physical ledger. Unlike stock,
    // they cannot be paid in installments by the execution adapter.
    static <K> Map<K, Long> seeds(Map<K, Long> source) {
        if (hasWideAmounts(source)) throw new IllegalArgumentException("Seed exceeds runtime inventory range");
        return snapshot(source);
    }

    static <K> Map<K, Long> availability(Map<K, Long> network, Map<K, Long> forecast, K excluded) {
        if (excluded == null && network instanceof FrozenAmounts<?> && forecast.isEmpty()) return network;
        if (hasWideAmounts(network) || hasWideAmounts(forecast)) {
            Map<K, BigInteger> exact = new LinkedHashMap<>(exactAmounts(network));
            exactAmounts(forecast).forEach((key, count) -> exact.merge(key, count, BigInteger::add));
            if (excluded != null) exact.remove(excluded);
            return exactSnapshot(exact);
        }
        Map<K, Long> result = new LinkedHashMap<>();
        network.forEach((key, count) -> {
            Objects.requireNonNull(key);
            CheckedAmounts.nonNegative(count);
            if (count != 0) result.put(key, count);
        });
        // Decide overflow from the two captured values in this merge.
        // A preliminary lookup can observe a different inventory revision.
        Map<K, BigInteger> wide = new LinkedHashMap<>();
        forecast.forEach((key, count) -> {
            Objects.requireNonNull(key);
            CheckedAmounts.nonNegative(count);
            if (count == 0) return;
            long stored = result.getOrDefault(key, 0L);
            if (count > Long.MAX_VALUE - stored) {
                wide.put(key, BigInteger.valueOf(stored).add(BigInteger.valueOf(count)));
                result.put(key, Long.MAX_VALUE);
            } else result.put(key, stored + count);
        });
        if (excluded != null) {
            result.remove(excluded);
            wide.remove(excluded);
        }
        return new FrozenAmounts<>(Collections.unmodifiableMap(result), wide.isEmpty() ? Map.of() : Collections.unmodifiableMap(wide));
    }

    /** Build an immutable finite top-up one entry at a time. Existing wide
     * balances are borrowed by reference and cannot be edited through the
     * bounded view. The caller accounts for each key and the new small map. */
    static final class TopUp<K> {
        private final java.util.Iterator<Map.Entry<K, Long>> cursor;
        private final Map<K, BigInteger> wide;
        private Map<K, Long> values = new LinkedHashMap<>();

        TopUp(Map<K, Long> stock) {
            cursor = stock.entrySet().iterator();
            wide = stock instanceof FrozenAmounts<K> original ? original.wide : Map.of();
        }

        boolean copyNext() {
            if (!cursor.hasNext()) return false;
            var entry = cursor.next();
            values.put(entry.getKey(), entry.getValue());
            return true;
        }

        void add(K key, long amount) {
            if (values == null || cursor.hasNext() || amount <= 0) throw new IllegalStateException();
            values.put(key, Math.addExact(values.getOrDefault(key, 0L), amount));
        }

        Map<K, Long> finish() {
            if (values == null || cursor.hasNext()) throw new IllegalStateException();
            var result = new FrozenAmounts<>(Collections.unmodifiableMap(values), wide);
            values = null;
            return result;
        }
    }

    static final class FrozenAmounts<K> extends AbstractMap<K, Long> {
        private final Map<K, Long> values;
        private final Map<K, BigInteger> wide;

        private FrozenAmounts(Map<K, Long> values, Map<K, BigInteger> wide) {
            this.values = values;
            this.wide = wide;
        }

        @Override
        public Set<Entry<K, Long>> entrySet() {
            return values.entrySet();
        }

        @Override
        public Long get(Object key) {
            return values.get(key);
        }

        @Override
        public Long getOrDefault(Object key, Long fallback) {
            return values.getOrDefault(key, fallback);
        }

        @Override
        public boolean containsKey(Object key) {
            return values.containsKey(key);
        }

        @Override
        public int size() {
            return values.size();
        }
    }

    /** Subtract prior ownership before converting each new transfer to long. */
    public static <K> Requirements<K> requirements(Map<K, Long> initial, Map<K, Long> forecast, Map<K, Long> external) {
        Map<K, Long> needed = new LinkedHashMap<>(), emitted = new LinkedHashMap<>();
        // A bounded demand also bounds both contributions, even if the
        // available stock has a larger exact balance.
        if (hasWideAmounts(initial)) {
            initial.forEach((key, count) -> {
                var extra = exactAmount(initial, key).subtract(ExactAmounts.of(exactAmount(forecast, key)));
                if (extra.signum() <= 0) return;
                var supplied = extra.min(ExactAmounts.of(exactAmount(external, key)));
                if (supplied.signum() > 0) emitted.put(key, supplied.longValueExact());
                if (extra.compareTo(supplied) > 0) needed.put(key, extra.subtract(supplied).longValueExact());
            });
        } else {
            initial.forEach((key, count) -> {
                long extra = CheckedAmounts.nonNegative(count) - CheckedAmounts.nonNegative(forecast.getOrDefault(key, 0L));
                if (extra <= 0) return;
                long supplied = Math.min(extra, CheckedAmounts.nonNegative(external.getOrDefault(key, 0L)));
                if (supplied > 0) emitted.put(key, supplied);
                if (extra > supplied) needed.put(key, extra - supplied);
            });
        }
        return new Requirements<>(needed, emitted);
    }

    public record Requirements<K>(Map<K, Long> needed, Map<K, Long> emitted) {}
}
