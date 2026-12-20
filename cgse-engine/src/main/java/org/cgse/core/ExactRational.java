// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;

import static org.cgse.core.CheckedAmounts.gcd;
import static org.cgse.core.CheckedAmounts.quotient;

/** Reduced rationals for bounded analyses; never round a long-sized deficit. */
final class ExactRational implements Comparable<ExactRational> {

    private static final int MAX_BITS = 2048;
    private final BigInteger numerator, denominator;

    static final ExactRational ZERO = new ExactRational(BigInteger.ZERO, BigInteger.ONE);
    static final ExactRational ONE = new ExactRational(BigInteger.ONE, BigInteger.ONE);

    ExactRational(BigInteger numerator, BigInteger denominator) {
        this(numerator, denominator, false);
    }

    /** Only arithmetic preserving coprimality may bypass normalization. */
    private ExactRational(BigInteger numerator, BigInteger denominator, boolean reduced) {
        if (denominator.signum() == 0) throw new ArithmeticException("Zero denominator");
        if (denominator.signum() < 0) {
            numerator = numerator.negate();
            denominator = denominator.negate();
        }
        if (numerator.signum() == 0) denominator = BigInteger.ONE;
        else if (!reduced && !denominator.equals(BigInteger.ONE)) {
            BigInteger common = gcd(numerator, denominator);
            if (!common.equals(BigInteger.ONE)) {
                numerator = numerator.divide(common);
                denominator = denominator.divide(common);
            }
        }
        if (numerator.bitLength() > MAX_BITS || denominator.bitLength() > MAX_BITS) throw new PrecisionLimit();
        this.numerator = numerator;
        this.denominator = denominator;
    }

    BigInteger numerator() {
        return numerator;
    }

    BigInteger denominator() {
        return denominator;
    }

    static ExactRational of(BigInteger value) {
        return value.signum() == 0 ? ZERO : value.equals(BigInteger.ONE) ? ONE : new ExactRational(value, BigInteger.ONE, true);
    }

    int signum() {
        return numerator.signum();
    }

    ExactRational negate() {
        return signum() == 0 ? this : new ExactRational(numerator.negate(), denominator, true);
    }

    ExactRational add(ExactRational other) {
        return combine(other, false);
    }

    private ExactRational combine(ExactRational other, boolean subtract) {
        if (other.signum() == 0) return this;
        if (signum() == 0) return subtract ? other.negate() : other;
        if (denominator.equals(other.denominator)) {
            BigInteger result = subtract ? numerator.subtract(other.numerator) : numerator.add(other.numerator);
            if (denominator.equals(BigInteger.ONE)) return of(result);
            if (result.signum() == 0) return ZERO;
            BigInteger cancel = gcd(result, denominator);
            return new ExactRational(quotient(result, cancel), quotient(denominator, cancel), true);
        }
        // Adding an integer cannot change coprimality of a reduced fraction.
        // Avoid GCD/division work in integral simplex and lattice columns.
        if (denominator.equals(BigInteger.ONE)) {
            BigInteger scaled = numerator.multiply(other.denominator);
            return new ExactRational(subtract ? scaled.subtract(other.numerator) : scaled.add(other.numerator), other.denominator, true);
        }
        if (other.denominator.equals(BigInteger.ONE)) {
            BigInteger scaled = other.numerator.multiply(denominator);
            return new ExactRational(subtract ? numerator.subtract(scaled) : numerator.add(scaled), denominator, true);
        }
        // In a sequence of price updates the denominators are often
        // nested. Split off one division from Euclid's algorithm and keep
        // the quotient if exact, instead of finding the GCD and dividing
        // the larger denominator again.
        boolean firstLarger = denominator.compareTo(other.denominator) > 0;
        BigInteger larger = firstLarger ? denominator : other.denominator;
        BigInteger smaller = firstLarger ? other.denominator : denominator;
        BigInteger common;
        if (larger.bitLength() > 63) {
            var ratio = larger.divideAndRemainder(smaller);
            if (ratio[1].signum() == 0) {
                BigInteger a = firstLarger ? numerator : numerator.multiply(ratio[0]);
                BigInteger b = firstLarger ? other.numerator.multiply(ratio[0]) : other.numerator;
                BigInteger sum = subtract ? a.subtract(b) : a.add(b);
                if (sum.signum() == 0) return ZERO;
                // The unscaled numerator is coprime to larger, so the
                // sum is coprime to ratio[0]. Only smaller can cancel.
                var parts = sum.divideAndRemainder(smaller);
                if (parts[1].signum() == 0) return new ExactRational(parts[0], ratio[0], true);
                BigInteger cancel = gcd(parts[1], smaller);
                return new ExactRational(quotient(sum, cancel), quotient(larger, cancel), true);
            }
            common = gcd(smaller, ratio[1]);
        } else common = gcd(smaller, larger);
        BigInteger left = quotient(denominator, common), right = quotient(other.denominator, common);
        BigInteger a = numerator.multiply(right), b = other.numerator.multiply(left);
        BigInteger result = subtract ? a.subtract(b) : a.add(b);
        if (result.signum() == 0) return ZERO;
        // With coprime inputs, any remaining cancellation divides the old
        // denominator GCD, not the much larger new denominator product.
        BigInteger cancel = common.equals(BigInteger.ONE) ? BigInteger.ONE : gcd(result, common);
        return new ExactRational(quotient(result, cancel), left.multiply(quotient(other.denominator, cancel)), true);
    }

    ExactRational subtract(ExactRational other) {
        return combine(other, true);
    }

    ExactRational multiply(ExactRational other) {
        if (signum() == 0 || other.signum() == 0) return ZERO;
        if (equals(ONE)) return other;
        if (other.equals(ONE)) return this;
        if (integral() && other.integral()) return of(numerator.multiply(other.numerator));
        // Equal reduced denominators exclude both cross-cancellations.
        if (denominator.equals(other.denominator))
            return new ExactRational(numerator.multiply(other.numerator), denominator.multiply(denominator), true);
        BigInteger a = other.integral() ? BigInteger.ONE : gcd(numerator, other.denominator);
        BigInteger b = integral() ? BigInteger.ONE : gcd(other.numerator, denominator);
        // Cross-cancellation completely reduces this product. Recomputing a
        // GCD of the products repeats the expensive part of every LP pivot.
        return new ExactRational(quotient(numerator, a).multiply(quotient(other.numerator, b)),
                quotient(denominator, b).multiply(quotient(other.denominator, a)), true);
    }

    /**
     * Back substitution adds integer multiples of previously solved
     * entries. Their denominators often divide the same determinant.
     * Keep one common denominator and reduce once, after dividing by
     * the pivot. No partially reduced value leaves the accumulator.
     */
    static final class LinearSum {
        private BigInteger n = BigInteger.ZERO, d = BigInteger.ONE;

        void add(BigInteger multiplier, ExactRational value) {
            if (value.signum() == 0 || multiplier.signum() == 0) return;
            var x = multiplier.multiply(value.numerator);
            var den = value.denominator;
            if (n.signum() == 0) {
                n = x;
                d = den;
            } else if (d.equals(den)) n = n.add(x);
            else if (den.equals(BigInteger.ONE)) n = n.add(d.multiply(x));
            else if (d.equals(BigInteger.ONE)) {
                n = n.multiply(den).add(x);
                d = den;
            } else combine(x, den);
        }

        private void combine(BigInteger x, BigInteger den) {
            boolean larger = d.bitLength() >= den.bitLength();
            var ratio = larger ? d.divideAndRemainder(den) : den.divideAndRemainder(d);
            if (ratio[1].signum() == 0) {
                if (larger) n = n.add(x.multiply(ratio[0]));
                else {
                    n = n.multiply(ratio[0]).add(x);
                    d = den;
                }
                return;
            }
            var common = gcd(ratio[1], larger ? den : d);
            var factor = quotient(den, common);
            n = n.multiply(factor).add(x.multiply(quotient(d, common)));
            d = d.multiply(factor);
            if (d.bitLength() > MAX_BITS) {
                var reduced = new ExactRational(n, d);
                n = reduced.numerator;
                d = reduced.denominator;
            }
        }

        ExactRational divide(BigInteger divisor) {
            return new ExactRational(n, d.multiply(divisor));
        }
    }

    /** Sufficient bound before cancellation; false means use the original operation order. */
    private boolean productFitsPrecision(ExactRational other) {
        // The extra sign bits conservatively cover BigInteger's negative powers
        // of two without allocating absolute-value wrappers in the pivot loop.
        return numerator.bitLength() + other.numerator.bitLength() + 2 <= MAX_BITS &&
                denominator.bitLength() + other.denominator.bitLength() <= MAX_BITS;
    }

    /** Reuse b/c across many a*b/c operations without changing their precision cutoffs. */
    static final class ProductQuotient {
        private final ExactRational multiplier, divisor, factor;

        ProductQuotient(ExactRational multiplier, ExactRational divisor) {
            this.multiplier = multiplier;
            this.divisor = divisor;
            ExactRational prepared;
            try { prepared = multiplier.divide(divisor); }
            catch (PrecisionLimit optionalFactorTooWide) { prepared = null; }
            factor = prepared;
        }

        ExactRational apply(ExactRational value) {
            return factor != null && value.productFitsPrecision(multiplier) ?
                    value.multiply(factor) : value.multiply(multiplier).divide(divisor);
        }
    }

    ExactRational divide(ExactRational other) {
        if (other.signum() == 0) throw new ArithmeticException("Zero denominator");
        if (signum() == 0) return ZERO;
        if (other.equals(ONE)) return this;
        BigInteger a = gcd(numerator, other.numerator);
        BigInteger b = integral() || other.integral() ? BigInteger.ONE : gcd(denominator, other.denominator);
        return new ExactRational(quotient(numerator, a).multiply(quotient(other.denominator, b)),
                quotient(denominator, b).multiply(quotient(other.numerator, a)), true);
    }

    BigInteger floor() {
        if (integral()) return numerator;
        BigInteger[] parts = numerator.divideAndRemainder(denominator);
        return numerator.signum() < 0 && parts[1].signum() != 0 ? parts[0].subtract(BigInteger.ONE) : parts[0];
    }

    BigInteger ceil() {
        if (integral()) return numerator;
        BigInteger[] parts = numerator.divideAndRemainder(denominator);
        return numerator.signum() > 0 && parts[1].signum() != 0 ? parts[0].add(BigInteger.ONE) : parts[0];
    }

    boolean integral() {
        return denominator.equals(BigInteger.ONE);
    }

    @Override
    public int compareTo(ExactRational other) {
        if (denominator.equals(other.denominator)) return numerator.compareTo(other.numerator);
        return numerator.multiply(other.denominator).compareTo(other.numerator.multiply(denominator));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ExactRational value && numerator.equals(value.numerator) && denominator.equals(value.denominator);
    }

    @Override
    public int hashCode() {
        return 31 * numerator.hashCode() + denominator.hashCode();
    }

    @Override
    public String toString() {
        return "ExactRational[numerator=" + numerator + ", denominator=" + denominator + "]";
    }

    static final class PrecisionLimit extends RuntimeException {}
}
