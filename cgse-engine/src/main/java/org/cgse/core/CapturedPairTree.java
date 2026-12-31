// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * Project interchangeable terminal stocks onto a tree of slot totals.
 * One stock can supply one or two slots. Parallel stocks must have the same
 * reduced price ratio, so their possible splits add as integer intervals.
 * Every edge cut fixes the total on either side. Try exact saturation, a
 * single extra unit, and discounted purchases supported by slot prices.
 * Failure of any of these sufficient tests is inconclusive.
 */
final class CapturedPairTree<K> {
    private static final class Slot {
        final List<Link> links = new ArrayList<>();
        BigInteger need;
        int blocked;
        Link parent;
        BigInteger low = ZERO, high;

        void bounds(BigInteger l, BigInteger h) {
            low = low.max(l);
            high = high == null ? h : high.min(h);
        }

        Slot(BigInteger need) { this.need = need; }

        void accept(BigInteger paid) {
            if (paid == null) blocked++;
            else need = need.subtract(paid);
        }

        BigInteger excluding(BigInteger paid) {
            if (paid == null) return blocked == 1 ? need : null;
            return blocked == 0 ? need.add(paid) : null;
        }
    }

    private record Split(BigInteger x, BigInteger y, BigInteger count) {}

    private static final class Link {
        final Slot left, right;
        final BigInteger dx, dy, inverse;
        BigInteger x = ZERO, y = ZERO, count = ZERO;
        int blocked;
        BigInteger fromRight, fromLeft, use;
        final List<Stock> shared = new ArrayList<>();

        Link(Slot left, Slot right, BigInteger dx, BigInteger dy) {
            this.left = left;
            this.right = right;
            this.dx = dx;
            this.dy = dy;
            inverse = dx.equals(ONE) ? ZERO : dy.modInverse(dx);
            left.links.add(this);
            right.links.add(this);
        }

        // dy*x + dx*y = n. All payments have x=x0+t*dx, y=y0+(count-t)*dy.
        Split split(BigInteger n) {
            var a = n.multiply(inverse).mod(dx);
            var b = n.subtract(a.multiply(dy)).divide(dx);
            var r = b.mod(dy);
            return new Split(a, r, b.subtract(r).divide(dy));
        }

        void add(Split p) {
            x = x.add(p.x);
            y = y.add(p.y);
            count = count.add(p.count);
            if (p.count.signum() < 0) blocked++;
        }

        Slot other(Slot node) { return node == left ? right : left; }

        // The far side of a cut either fixes one amount or cannot pay.
        void send(Slot from, BigInteger request) {
            boolean forward = from == left;
            BigInteger paid = null;
            if (request != null && blocked == 0) {
                var qr = request.subtract(forward ? x : y).divideAndRemainder(forward ? dx : dy);
                if (qr[1].signum() == 0 && qr[0].signum() >= 0 && qr[0].compareTo(count) <= 0) {
                    use = forward ? qr[0] : count.subtract(qr[0]);
                    paid = forward ? y.add(dy.multiply(count.subtract(use))) : x.add(dx.multiply(use));
                }
            }
            if (forward) fromLeft = paid;
            else fromRight = paid;
            other(from).accept(paid);
        }

        boolean allows(Split prior, Split next) {
            if (next.count.signum() < 0 || blocked != (prior.count.signum() < 0 ? 1 : 0)) return false;
            var a = left.excluding(fromRight);
            var b = right.excluding(fromLeft);
            if (a == null || b == null) return false;
            var l = a.subtract(x).add(prior.x).subtract(next.x).divideAndRemainder(dx);
            var r = b.subtract(y).add(prior.y).subtract(next.y).divideAndRemainder(dy);
            return l[1].signum() == 0 && r[1].signum() == 0 && l[0].signum() >= 0 && r[0].signum() >= 0 &&
                    l[0].add(r[0]).equals(count.subtract(prior.count).add(next.count));
        }

        void replace(Split prior, Split next) {
            x = x.subtract(prior.x);
            y = y.subtract(prior.y);
            count = count.subtract(prior.count);
            if (prior.count.signum() < 0) blocked--;
            add(next);
        }
    }

    private static final class Stock {
        final int i, first;
        BigInteger grain;
        int j;
        Link link;
        BigInteger amount, price;
        Split base;
        boolean bought;

        void buy() {
            bought = true;
            amount = amount.add(ONE);
            if (link != null) {
                var next = link.split(amount);
                link.replace(base, next);
                base = next;
            }
        }

        Stock(int i, int first, BigInteger grain) {
            this.i = i;
            this.first = first;
            this.grain = grain;
        }
    }

    private final PlanningBudget budget;
    private final List<CapturedEdgeCounts.Group<K>> groups;
    private final List<Slot> nodes = new ArrayList<>(), order = new ArrayList<>();
    private final Map<K, Stock> stocks = new LinkedHashMap<>();
    private final List<Stock> exclusive = new ArrayList<>();
    private final boolean commonUnit;
    private final java.util.function.LongSupplier remaining;
    private BigInteger cheapest;

    CapturedPairTree(List<CapturedEdgeCounts.Group<K>> groups, PlanningBudget budget,
                     java.util.function.LongSupplier remaining, boolean commonUnit) {
        this.remaining = remaining;
        this.commonUnit = commonUnit;
        this.budget = budget;
        this.groups = groups;
    }

    BigInteger[] tryPoint(int edges, Map<K, BigInteger> available) {
        // One scan per option, one modular inverse per distinct link,
        // two orientations per link, one stock scan and final decoding.
        if (!room(edges + 26L * (groups.size() - 1) + 2L * available.size())) return null;
        var byEnds = new HashMap<Long, Link>();
        for (int k = 0; k < groups.size(); k++) {
            var g = groups.get(k);
            var slot = new Slot(g.need);
            nodes.add(slot);
            int i = g.offset;
            for (var entry : g.prices.entrySet()) {
                budget.check();
                var key = entry.getKey();
                var price = entry.getValue();
                var stock = stocks.get(key);
                if (stock == null) stocks.put(key, new Stock(i, k, price));
                else {
                    if (stock.link != null) return null;
                    long pair = ((long) stock.first << 32) | k;
                    var gcd = stock.grain.gcd(price);
                    var dx = price.divide(gcd);
                    var dy = stock.grain.divide(gcd);
                    var link = byEnds.get(pair);
                    if (link == null) {
                        if (byEnds.size() >= groups.size() - 1) return null;
                        budget.charge(24);
                        link = new Link(nodes.get(stock.first), slot, dx, dy);
                        byEnds.put(pair, link);
                    } else if (!dx.equals(link.dx) || !dy.equals(link.dy)) return null;
                    stock.link = link;
                    link.shared.add(stock);
                    stock.grain = gcd;
                    stock.j = i;
                }
                i++;
            }
        }
        if (byEnds.size() != groups.size() - 1 || !orient()) return null;
        for (var e : stocks.entrySet()) {
            budget.check();
            var s = e.getValue();
            var qr = available.get(e.getKey()).divideAndRemainder(s.grain);
            s.amount = qr[0];
            s.price = s.grain.subtract(qr[1]);
            if (s.link == null) exclusive.add(s);
            else {
                s.base = s.link.split(s.amount);
                s.link.add(s.base);
            }
            if (commonUnit && (cheapest == null || s.price.compareTo(cheapest) < 0)) cheapest = s.price;
        }
        if (!balance(false) && !replenish()) return null;
        if (!room(stocks.size())) return null;
        var point = new BigInteger[edges];
        for (var s : stocks.values()) {
            budget.check();
            if (s.link == null) point[s.i] = s.amount;
            else {
                var link = s.link;
                var q = link.use.min(s.base.count);
                point[s.i] = s.base.x.add(link.dx.multiply(q));
                point[s.j] = s.base.y.add(link.dy.multiply(s.base.count.subtract(q)));
                link.use = link.use.subtract(q);
            }
        }
        return point;
    }

    private boolean room(long work) {
        return remaining.getAsLong() >= work;
    }

    private boolean orient() {
        var root = nodes.get(0);
        order.add(root);
        for (int i = 0; i < order.size(); i++) {
            var slot = order.get(i);
            for (var link : slot.links) {
                budget.check();
                if (slot.parent == link) continue;
                var next = link.other(slot);
                if (next.parent != null || next == root) return false;
                next.parent = link;
                order.add(next);
            }
        }
        return order.size() == groups.size();
    }

    private boolean replenish() {
        // A tree admits positive slot weights in the ratio of the two
        // prices on every link. Any solution using all stock grains plus
        // at least one purchase exceeds funded weighted capacity. One
        // cheapest purchase then certifies the whole component. With mixed
        // units we only distinguish zero from a positive shortage.
        if (!room(stocks.size())) return false;
        for (var s : stocks.values()) {
            budget.check();
            if (s.price.compareTo(s.grain) < 0) s.buy();
        }
        return balance(true) && (!commonUnit || certified());
    }

    // Repair needs all inward messages from a completed collection.
    private boolean balance(boolean extend) {
        long scan = exclusive.size() + (long) order.size() - 1;
        if (!room(scan + (extend ? stocks.size() : 0))) return false;
        return collect(extend) || repair() && room(scan) && collect(false);
    }

    private boolean collect(boolean extend) {
        for (int i = 0; i < nodes.size(); i++) {
            var slot = nodes.get(i);
            slot.blocked = 0;
            slot.need = groups.get(i).need;
        }
        for (var s : exclusive) {
            budget.check();
            nodes.get(s.first).accept(s.amount);
        }
        for (int i = order.size() - 1; i > 0; i--) {
            budget.check();
            var node = order.get(i);
            var link = node.parent;
            if (extend && node.blocked == 0) {
                boolean forward = link.left == node;
                var min = forward ? link.x : link.y;
                var step = forward ? link.dx : link.dy;
                var weight = forward ? link.dy : link.dx;
                // With the other side making payments in steps of "step",
                // the extra grain count must have this residue.
                var missing = node.need.subtract(min).multiply(weight).mod(step);
                if (missing.signum() > 0) {
                    int m = missing.min(BigInteger.valueOf(link.shared.size() + 1)).intValue();
                    for (var s : link.shared) {
                        budget.check();
                        if (s.bought || commonUnit && !s.price.equals(cheapest)) continue;
                        s.buy();
                        if (--m == 0) break;
                    }
                    // An unmatched residue makes send() fail on this link.
                }
            }
            link.send(node, node.blocked == 0 ? node.need : null);
        }
        var root = order.get(0);
        return root.blocked == 0 && root.need.signum() == 0;
    }

    // A slot price is the value of one of its copies. At a full purchase,
    // one more grain costs g and the last one cost d. At floor(stock/g),
    // the next grain costs d. Intersect the corresponding subgradients.
    // Each child subtree gives a price interval to its parent. Any surviving
    // root price extends down the tree. Summed across stocks, the supporting
    // linear terms cancel because every slot total is fixed.
    private boolean certified() {
        if (!room(stocks.size() + (long) order.size() - 1)) return false;
        for (var s : stocks.values()) {
            budget.check();
            boolean buy = s.bought;
            var low = buy ? s.price : ZERO;
            var high = buy ? s.grain : s.price;
            if (s.link == null) nodes.get(s.first).bounds(low, high);
            else {
                var link = s.link;
                link.left.bounds(low.multiply(link.dy), high.multiply(link.dy));
                link.right.bounds(low.multiply(link.dx), high.multiply(link.dx));
            }
        }

        for (int i = order.size() - 1; i > 0; i--) {
            budget.check();
            var child = order.get(i);
            var link = child.parent;
            var den = child == link.left ? link.dy : link.dx;
            var num = child == link.left ? link.dx : link.dy;
            // Inward rounding may reject a fractional price, never add one.
            link.other(child).bounds(IntegerBounds.ceil(child.low.multiply(num), den),
                    child.high.multiply(num).divide(den));
        }
        return order.get(0).low.compareTo(order.get(0).high) <= 0;
    }

    private boolean repair() {
        if (!room(stocks.size() + (long) order.size() - 1)) return false;
        for (int i = 1; i < order.size(); i++) {
            budget.check();
            var child = order.get(i);
            var link = child.parent;
            var parent = link.other(child);
            link.send(parent, parent.excluding(child == link.left ? link.fromLeft : link.fromRight));
        }
        for (var s : stocks.values()) {
            budget.check();
            if (s.bought || commonUnit && !s.price.equals(cheapest)) continue;
            if (s.link == null) {
                var node = nodes.get(s.first);
                if (node.blocked != 0 || !node.need.equals(ONE)) continue;
            } else {
                var next = s.link.split(s.amount.add(ONE));
                if (!s.link.allows(s.base, next)) continue;
            }
            s.buy();
            return true;
        }
        return false;
    }
}
