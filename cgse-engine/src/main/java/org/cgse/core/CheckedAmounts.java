// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;

/** Material arithmetic. Saturation belongs in display code, never in this ledger. */
public final class CheckedAmounts {

    private CheckedAmounts() {}

    /** Signed operands, nonnegative result, also for MIN_VALUE. */
    static BigInteger gcd(BigInteger x, BigInteger y) {
        if (x.equals(BigInteger.ONE) || y.equals(BigInteger.ONE)) return BigInteger.ONE;
        if (x.equals(y) || y.signum() == 0) return x.abs();
        if (x.signum() == 0) return y.abs();
        if (x.bitLength() > 63 && y.bitLength() > 63) return x.gcd(y);
        if (x.bitLength() > 63) x = x.remainder(y);
        else if (y.bitLength() > 63) y = y.remainder(x);
        long a = x.longValue(), b = y.longValue();
        while (b != 0) {
            long r = a % b;
            a = b;
            b = r;
        }
        return a == Long.MIN_VALUE ? BigInteger.ONE.shiftLeft(63) : BigInteger.valueOf(Math.abs(a));
    }

    /** Exact division by a positive known factor. */
    static BigInteger quotient(BigInteger value, BigInteger divisor) {
        if (divisor.equals(BigInteger.ONE)) return value;
        if (value.equals(divisor)) return BigInteger.ONE;
        // A non-unit GCD is always positive. Even MIN_VALUE divides safely.
        if (value.bitLength() <= 63 && divisor.bitLength() <= 63)
            return BigInteger.valueOf(value.longValue() / divisor.longValue());
        return value.divide(divisor);
    }

    public static long nonNegative(long value) {
        if (value < 0) throw new IllegalArgumentException("Negative material amount: " + value);
        return value;
    }

    public static long add(long left, long right) {
        return Math.addExact(nonNegative(left), nonNegative(right));
    }

    public static long multiply(long left, long right) {
        return Math.multiplyExact(nonNegative(left), nonNegative(right));
    }

    public static long ceilDiv(long value, long divisor) {
        nonNegative(value);
        if (divisor <= 0) throw new IllegalArgumentException("Non-positive divisor");
        return value / divisor + (value % divisor == 0 ? 0 : 1);
    }

    public static long amount(BigInteger value) {
        return nonNegative(value.longValueExact());
    }

    public static BigInteger ceilDiv(BigInteger value, BigInteger divisor) {
        if (divisor.signum() <= 0) throw new IllegalArgumentException("Non-positive divisor");
        if (value.signum() <= 0) return BigInteger.ZERO;
        if (divisor.equals(BigInteger.ONE)) return value;
        if (value.bitLength() <= 63 && divisor.bitLength() <= 63)
            return BigInteger.valueOf(ceilDiv(value.longValue(), divisor.longValue()));
        return value.subtract(BigInteger.ONE).divide(divisor).add(BigInteger.ONE);
    }

    /** Unit of the gross physical ports, before cancellation of simultaneous returns. */
    static long commonUnit(long previous, long amount) {
        if (previous == 1 || previous == amount) return previous;
        while (amount != 0) {
            long rest = previous % amount;
            previous = amount;
            amount = rest;
        }
        return previous;
    }
}
