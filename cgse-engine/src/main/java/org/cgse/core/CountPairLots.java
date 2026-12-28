// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/** Candidate supports for two exact deficits. A missing endpoint excludes nothing outside that support. */
final class CountPairLots {
    record Column(int id, BigInteger x, BigInteger y) {
        BigInteger det(Column b) {
            return x.multiply(b.y).subtract(y.multiply(b.x));
        }
    }

    record Mix(int first, BigInteger x, int second, BigInteger y, int third, BigInteger z) {
        static final Mix EMPTY = new Mix(-1, ZERO, -1, ZERO, -1, ZERO);

        BigInteger extra(int id) {
            if (id == first) return x;
            if (id == second) return y;
            return id == third ? z : ZERO;
        }
    }

    record Endpoints(Mix first, Mix last) {}

    private CountPairLots() {}

    /** t = start + n*step. Intersect this progression with a*t == b (mod d). */
    private record Residue(BigInteger start, BigInteger step) {
        Residue intersect(BigInteger a, BigInteger b, BigInteger d) {
            BigInteger left = a.multiply(step);
            BigInteger right = b.subtract(a.multiply(start));
            BigInteger g = left.gcd(d);
            var reduced = right.divideAndRemainder(g);
            if (reduced[1].signum() != 0) return null;
            BigInteger m = d.divide(g);
            if (m.equals(ONE)) return this;
            BigInteger n = reduced[0].multiply(left.divide(g).modInverse(m)).mod(m);
            return new Residue(start.add(n.multiply(step)), step.multiply(m));
        }
    }

    /**
     * A x + B y + C t = D. Cramer's rule gives
     * det(A,B) (x,y) = (q-u*t, p-v*t). Intersect both divisibility
     * conditions, then round the endpoints of the positive interval in
     * the resulting progression. Singletons and pairs are tried separately.
     */
    static Endpoints fit(Column a, Column b, Column c, Column demand) {
        var d = a.det(b);
        if (d.signum() == 0) {
            if (c == null || a.det(c).signum() == 0) return null;
            var swap = b;
            b = c;
            c = swap;
            d = a.det(b);
        }
        if (d.signum() < 0) {
            var swap = a;
            a = b;
            b = swap;
            d = d.negate();
        }
        var q = demand.det(b);
        var p = a.det(demand);
        if (c == null) {
            if (q.signum() <= 0 || p.signum() <= 0) return null;
            var x = q.divideAndRemainder(d);
            if (x[1].signum() != 0) return null;
            var y = p.divideAndRemainder(d);
            if (y[1].signum() != 0) return null;
            return new Endpoints(new Mix(a.id, x[0], b.id, y[0], -1, ZERO), null);
        }

        var u = c.det(b);
        var v = a.det(c);
        // All columns are nonnegative and nonempty. At least one of u,v is positive.
        BigInteger low = ONE, high = null;
        if (u.signum() > 0) {
            if (q.compareTo(d) <= 0) return null;
            high = q.subtract(d).divide(u);
        } else if (q.compareTo(d) < 0) {
            if (u.signum() == 0) return null;
            low = CheckedAmounts.ceilDiv(d.subtract(q), u.negate());
        }
        if (v.signum() > 0) {
            if (p.compareTo(d) <= 0) return null;
            var limit = p.subtract(d).divide(v);
            high = high == null ? limit : high.min(limit);
        } else if (p.compareTo(d) < 0) {
            if (v.signum() == 0) return null;
            low = low.max(CheckedAmounts.ceilDiv(d.subtract(p), v.negate()));
        }
        if (high == null || low.compareTo(high) > 0) return null;
        var r = new Residue(low, ONE).intersect(u, q, d);
        if (r == null || r.start.compareTo(high) > 0) return null;
        r = r.intersect(v, p, d);
        if (r == null || r.start.compareTo(high) > 0) return null;
        var first = at(a, b, c, q, p, u, v, d, r.start);
        var n = high.subtract(r.start).divide(r.step);
        var last = n.signum() == 0 ? null : at(a, b, c, q, p, u, v, d, r.start.add(n.multiply(r.step)));
        return new Endpoints(first, last);
    }

    private static Mix at(Column a, Column b, Column c, BigInteger q, BigInteger p,
                          BigInteger u, BigInteger v, BigInteger d, BigInteger t) {
        return new Mix(a.id, q.subtract(u.multiply(t)).divide(d),
                b.id, p.subtract(v.multiply(t)).divide(d), c.id, t);
    }
}
