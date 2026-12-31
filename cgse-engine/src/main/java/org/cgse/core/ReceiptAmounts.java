// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Private receipt builder. Each already charged insertion maintains a
 * permutation-invariant witness of inequality. A strict per-key reduction
 * always changes the exact sum, even for colliding keys and wide amounts.
 * Neither the sum nor the checksum orders two bills or proves equality.
 */
final class ReceiptAmounts<K, V extends Number> extends AbstractMap<K, V> {
    private final Map<K, V> entries = new LinkedHashMap<>();
    private final Map<K, V> view = Collections.unmodifiableMap(entries);
    private boolean sealed;
    private BigInteger total = BigInteger.ZERO;
    private long checksum, support;
    private int nonPositive;

    private void account(Object key, V value, boolean add) {
        var n = value instanceof BigInteger exact ? exact : BigInteger.valueOf(value.longValue());
        total = add ? total.add(n) : total.subtract(n);
        if (n.signum() <= 0) nonPositive += add ? 1 : -1;
        long item = (long) Objects.hashCode(key) << 32;
        support += add ? mix(item) : -mix(item);
        long hash = mix(item | Integer.toUnsignedLong(n.hashCode()));
        checksum += add ? hash : -hash;
    }

    private static long mix(long term) {
        term ^= term >>> 33;
        term *= 0xff51afd7ed558ccdL;
        term ^= term >>> 33;
        return term;
    }

    // Monotone summaries for finding incomparable bills. Equal hashes
    // merely force the ordinary exact comparison.
    BigInteger positiveTotal() { return nonPositive == 0 ? total : null; }
    long amountBit() { return 1L << checksum; }
    long supportBit() { return 1L << support; }

    @Override public V put(K key, V value) {
        if (sealed) throw new UnsupportedOperationException();
        V old = entries.put(key, value);
        if (old != null) account(key, old, false);
        account(key, value, true);
        return old;
    }

    @Override public V remove(Object key) {
        if (sealed) throw new UnsupportedOperationException();
        V old = entries.remove(key);
        if (old != null) account(key, old, false);
        return old;
    }

    @Override public int size() { return entries.size(); }
    @Override public boolean containsKey(Object key) { return entries.containsKey(key); }
    @Override public V get(Object key) { return entries.get(key); }
    @Override public Set<Entry<K, V>> entrySet() { return view.entrySet(); }

    static <K, V> Map<K, V> freeze(Map<K, V> builder) {
        if (builder instanceof ReceiptAmounts<?, ?> indexed) {
            indexed.sealed = true;
            return builder;
        }
        return Collections.unmodifiableMap(builder);
    }

    // An interrupted comparison can still order possible improvements.
    // This is monotone for comparable positive vectors:
    // strict improvement drops a key or decreases the exact total on the
    // same support. No inference of dominance or equality (even on a hash
    // match), and no reason to drop the other receipt from an archive.
    static int provisional(Map<?, ?> next, Map<?, ?> saved) {
        int byTypes = Integer.compare(next.size(), saved.size());
        if (byTypes != 0) return byTypes;
        if (!(next instanceof ReceiptAmounts<?, ?> a && saved instanceof ReceiptAmounts<?, ?> b) ||
                a.support != b.support || a.nonPositive != 0 || b.nonPositive != 0) return 0;
        return a.total.compareTo(b.total);
    }

    static boolean distinct(Map<?, ?> a, Map<?, ?> b) {
        if (a == b) return false;
        if (a.size() != b.size()) return true;
        if (a.size() == 1) {
            var x = a.entrySet().iterator().next();
            var y = b.entrySet().iterator().next();
            return !x.getValue().equals(y.getValue()) || !Objects.equals(x.getKey(), y.getKey());
        }
        return a instanceof ReceiptAmounts<?, ?> x && b instanceof ReceiptAmounts<?, ?> y &&
                (x.checksum != y.checksum || !x.total.equals(y.total));
    }

    /** Stable tie-break between equally large optional records on real
     * allocation failure. Neither dominance nor equality follows from it. */
    static long sample(Map<?, ?> map) {
        return map instanceof ReceiptAmounts<?, ?> a ? a.checksum : map.size();
    }
}
