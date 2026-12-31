// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Exact totals. A bounded view is only for a long API or one transfer, never a material balance. */
public final class ExactAmounts {

    public static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    private ExactAmounts() {}

    public static BigInteger of(Number value) {
        BigInteger result;
        if (value instanceof BigInteger integer) result = integer;
        else if (value instanceof Long || value instanceof Integer) result = BigInteger.valueOf(value.longValue());
        else throw new IllegalArgumentException("Expected an exact integer");
        if (result.signum() < 0) throw new IllegalArgumentException("Negative material amount");
        return result;
    }

    public static <K> Map<K, BigInteger> copy(Map<K, ? extends Number> amounts) {
        return copy(amounts, false);
    }

    static <K> Map<K, BigInteger> copy(Map<K, ? extends Number> amounts, boolean index) {
        Map<K, BigInteger> result = index ? new ReceiptAmounts<>() : new LinkedHashMap<>();
        var frozen = amounts instanceof PlanningInventory.FrozenAmounts<?> wide ? wide : null;
        amounts.forEach((key, value) -> {
            BigInteger count = frozen == null ? of(value) : PlanningInventory.exactAmount(frozen, key);
            if (count.signum() > 0) result.put(key, count);
        });
        return ReceiptAmounts.freeze(result);
    }

    public static long capped(BigInteger amount) {
        return of(amount).min(LONG_MAX).longValueExact();
    }

    public static <K> Map<K, Long> longView(Map<K, BigInteger> amounts) {
        Map<K, Long> result = new LinkedHashMap<>();
        amounts.forEach((key, count) -> {
            if (count.signum() > 0) result.put(key, capped(count));
        });
        return Collections.unmodifiableMap(result);
    }

    /** No saturation: promote the entire operation if the product or sum overflows. */
    static BigInteger addProduct(BigInteger sum, BigInteger coefficient, BigInteger bound) {
        if (coefficient.signum() == 0 || bound.signum() == 0) return sum;
        if (bound.equals(BigInteger.ONE)) return sum.add(coefficient);
        if (coefficient.equals(BigInteger.ONE)) return sum.add(bound);
        if (sum.bitLength() <= 63 && coefficient.bitLength() <= 63 && bound.bitLength() <= 63) {
            var result = tryProduct(sum.longValue(), coefficient.longValue(), bound.longValue());
            if (result != null) return result;
        }
        return sum.add(coefficient.multiply(bound));
    }

    static BigInteger addProduct(BigInteger sum, long coefficient, long bound) {
        if (coefficient == 0 || bound == 0) return sum;
        if (sum.bitLength() <= 63) {
            var result = tryProduct(sum.longValue(), coefficient, bound);
            if (result != null) return result;
        }
        return sum.add(BigInteger.valueOf(coefficient).multiply(BigInteger.valueOf(bound)));
    }

    private static BigInteger tryProduct(long sum, long coefficient, long bound) {
        long product = coefficient * bound, result = sum + product;
        return Math.multiplyHigh(coefficient, bound) == product >> 63 &&
                ((sum ^ result) & (product ^ result)) >= 0 ? BigInteger.valueOf(result) : null;
    }
}
