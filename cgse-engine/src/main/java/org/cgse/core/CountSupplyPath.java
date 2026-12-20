// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import static java.math.BigInteger.*;

/**
 * A path of necessary supply inequalities. Keep one intermediate integer
 * count at the first fractional conversion. Eliminating all counts before
 * pricing would allow spending an unfinished batch at its average rate.
 */
record CountSupplyPath(Link prefix, Link suffix) {
    private static final Link IDENTITY = new Link(ONE, ONE, ZERO);
    static final CountSupplyPath START = new CountSupplyPath(null, IDENTITY);

    /** denominator * output >= rate * input - paid. */
    record Link(BigInteger rate, BigInteger denominator, BigInteger paid) {
        Link then(BigInteger cost, BigInteger yield, BigInteger slack) {
            var m = rate.multiply(cost);
            var d = denominator.multiply(yield);
            var p = paid.multiply(cost).add(slack.multiply(denominator));
            if (!d.equals(ONE)) {
                var factor = m.gcd(d);
                // d*output - m*input is divisible by factor.
                if (!factor.equals(ONE)) return new Link(m.divide(factor), d.divide(factor),
                        p.signum() < 0 ? CheckedAmounts.ceilDiv(p.negate(), factor).negate() : p.divide(factor));
            }
            return new Link(m, d, p);
        }
    }

    CountSupplyPath then(BigInteger cost, BigInteger yield, BigInteger slack) {
        var link = suffix.then(cost, yield, slack);
        if (prefix == null && !link.denominator.equals(ONE)) return new CountSupplyPath(link, IDENTITY);
        return new CountSupplyPath(prefix, link);
    }

    /** A proven upper bound and the (unverified) counts suggested by the kink. */
    record Peak(BigInteger bound, BigInteger runs, BigInteger returned) {}

    record Feedback(CountSupplyPath path, Link total, BigInteger cost, Peak capacity) {
        Peak savings(BigInteger profit, BigInteger unitPrice) {
            return path.peak(total, profit, unitPrice.multiply(cost));
        }
    }

    Feedback feedback(BigInteger gain, BigInteger cost) {
        var total = prefix == null ? suffix : prefix.then(suffix.rate, suffix.denominator, suffix.paid);
        if (cost.multiply(total.rate).compareTo(gain.multiply(total.denominator)) < 0) return null;
        return new Feedback(this, total, cost, peak(total, gain, cost));
    }

    private Peak peak(Link total, BigInteger gain, BigInteger loss) {
        var direct = peak(IDENTITY, total, gain, loss);
        if (prefix == null || suffix == IDENTITY) return direct;
        var pivot = peak(prefix, suffix, gain, loss);
        return pivot.bound.compareTo(direct.bound) <= 0 ? pivot : direct;
    }

    /**
     * Maximize gain*x - loss*w subject to
     *    c*x <= y*t + s,  d*w >= m*t - p,  x,t,w nonnegative integers.
     * The upper envelope is increasing up to p/m and nonincreasing
     * afterwards. On the right use the continuous bound unless even the
     * largest rounded increment in x cannot pay for the smallest one in w.
     */
    private static Peak peak(Link in, Link out, BigInteger gain, BigInteger loss) {
        var split = out.paid.divideAndRemainder(out.rate);
        var available = in.denominator.multiply(split[0]).add(in.paid);
        var free = available.divide(in.rate);
        var left = gain.multiply(free);
        if (split[1].signum() == 0 && available.mod(in.rate).signum() == 0) return new Peak(left, free, ZERO);

        var gap = out.rate.subtract(split[1]);
        var due = CheckedAmounts.ceilDiv(gap, out.denominator);
        var next = available.add(in.denominator);
        var runs = next.divide(in.rate);
        var exact = gain.multiply(runs).subtract(loss.multiply(due));
        var right = exact;
        if (loss.multiply(out.rate.divide(out.denominator))
                .compareTo(gain.multiply(CheckedAmounts.ceilDiv(in.denominator, in.rate))) < 0) {
            right = gain.multiply(next).multiply(out.denominator)
                    .subtract(loss.multiply(gap).multiply(in.rate))
                    .divide(in.rate.multiply(out.denominator));
        }
        var bound = left.max(right);
        return exact.compareTo(left) > 0 ? new Peak(bound, runs, due) : new Peak(bound, free, ZERO);
    }
}
