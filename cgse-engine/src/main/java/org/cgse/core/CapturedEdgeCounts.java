// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * One connected component of ordinary terminal substitutes. Quantities are
 * already per independent choice (copy or whole firing). Equal vectors are
 * exchangeable here, even when the original firing boundaries differ.
 * Optimize additional shortage only within this substitution component.
 * Negative balances from fixed inputs and reserves are already committed.
 */
final class CapturedEdgeCounts<K> implements AutoCloseable {
    static final class Group<K> {
        final Map<K, BigInteger> prices;
        final List<CapturedStackMatching.Row<K>> members = new ArrayList<>();
        BigInteger need = ZERO, minimum;
        int offset;
        int payable, soleIndex;
        K soleKey;

        Group(Map<K, BigInteger> prices) { this.prices = prices; }
    }

    private final List<CapturedStackMatching.Row<K>> rows;
    private final Map<K, BigInteger> left;
    private final PlanningBudget budget;
    private final List<Group<K>> groups = new ArrayList<>();
    private final Map<K, BigInteger> available = new LinkedHashMap<>();
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private long allowance, idle;
    private long memory, retained;
    private String declined;
    private BigInteger lower = ZERO, upper, limit;
    private BigInteger[] best;
    private CountLcg solver;
    private record StockRows(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {}
    private StockRows stockRows;
    private long trialBytes;
    private ScaledFlow flow;
    private Reprice repricing;
    private int edges;
    private boolean modelReserved;
    private boolean commonUnit = true;

    CapturedEdgeCounts(List<CapturedStackMatching.Row<K>> rows, Map<K, BigInteger> left, PlanningBudget budget, long allowance) {
        this.rows = rows;
        this.left = left;
        this.budget = budget;
        this.allowance = allowance;
    }

    private long remaining() { return allowance - service.work(); }

    void allowStockWork(long spare) { idle = spare; }

    private long generalTicket(int count) { return 1024L + 8L * count + 4L * available.size(); }

    boolean step(CapturedEdgeCounts<K> previous) {
        try (var turn = service.enter(budget)) { return advance(previous); }
    }

    private boolean advance(CapturedEdgeCounts<K> previous) {
        if (best == null && !prepare(previous)) return true;
        if (repricing != null) {
            if (!repricing.step()) return false;
            repricing.finishStockWork();
            repricing.close();
            repricing = null;
        } else if (flow != null) {
            if (!flow.matching.step()) return false;
            if (flow.matching.declined() == null) {
                if (flow.grain != null && !flow.projected) flow.fund();
                if (!settled()) flow.restore();
                if (!settled() && flow.grain != null && !flow.projected) flow.normalized(false);
            }
            boolean retry = flow.projected && !settled();
            flow.close();
            flow = null;
            if (retry) {
                reprice();
                if (repricing != null) return false;
            }
        } else if (solver != null) {
            if (!solver.step()) return false;
            var result = solver.counts();
            boolean excluded = solver.infeasible();
            solver.close();
            solver = null;
            if (trialBytes != 0) {
                budget.release(trialBytes);
                trialBytes = 0;
                if (result != null) consider(result, stockRows != null);
                if (stockRows != null) return restore(upper.signum() == 0);
            } else if (result != null) {
                var gap = deficit(result);
                if (gap.compareTo(limit) > 0) throw new IllegalStateException("Invalid terminal shortage");
                best = result;
                upper = gap;
            } else if (excluded && commonUnit) lower = limit.add(ONE);
            else if (excluded && stockRows != null && improveReceipt()) return false;
            else return restore(false);
        }
        if (trialBytes != 0) return false;
        if (commonUnit && lower.signum() > 0 && !settled()) improve();
        if (upper.equals(lower)) return restore(true);
        long remaining = remaining();
        if (remaining < generalTicket(edges)) return restore(false);
        // Test the cheapest possible bill first (usually zero), then
        // bisect. An interrupted search keeps the constructive incumbent.
        limit = limit == null ? lower : lower.add(upper).shiftRight(1);
        if (!admit()) return restore(false);
        solve();
        return false;
    }

    boolean settled() { return lower.equals(upper); }

    // Candidate aliases come from opening stocks. Only bijective matches with
    // identical pooled rows can transport the previous optimum.
    private boolean replay(CapturedEdgeCounts<K> old, Map<Map<K, BigInteger>, Group<K>> pooled) {
        if (old.groups.size() != groups.size() || old.edges != edges ||
                old.available.size() != available.size() || old.commonUnit != commonUnit) return false;
        long bytes = 512L + 256L * available.size() + 96L * edges;
        if (!budget.tryReserve(bytes)) return false;
        try {
            var candidates = new HashMap<BigInteger, ArrayDeque<K>>();
            for (var e : available.entrySet()) {
                budget.check();
                candidates.computeIfAbsent(e.getValue(), k -> new ArrayDeque<>()).add(e.getKey());
            }
            var aliases = new HashMap<K, K>();
            for (var e : old.available.entrySet()) {
                budget.check();
                var bucket = candidates.get(e.getValue());
                if (bucket == null || bucket.isEmpty()) return false;
                aliases.put(e.getKey(), bucket.removeFirst());
            }
            var values = new BigInteger[edges];
            for (var source : old.groups) {
                var price = new HashMap<K, BigInteger>();
                var spent = new HashMap<K, BigInteger>();
                int i = source.offset;
                for (var e : source.prices.entrySet()) {
                    budget.check();
                    K key = aliases.get(e.getKey());
                    price.put(key, e.getValue());
                    spent.put(key, old.best[i++]);
                }
                var group = pooled.get(price);
                if (group == null || !group.need.equals(source.need)) return false;
                i = group.offset;
                for (var key : group.prices.keySet()) {
                    budget.check();
                    values[i++] = spent.get(key);
                }
            }
            best = values;
            lower = upper = deficit(values);
            if (!upper.equals(old.upper)) throw new IllegalStateException("Inconsistent component cost");
            budget.note("stack_assignment", "reused=" + groups.size());
            return true;
        } finally { budget.release(bytes); }
    }

    private boolean prepare(CapturedEdgeCounts<K> previous) {
        long n = 0;
        for (var row : rows) {
            budget.compilationCheck();
            n += row.choices.size();
        }
        long bytes = 1024L + 512L * rows.size() + 640L * n;
        if (!budget.tryReserve(bytes)) {
            if (previous != null) previous.close();
            previous = null;
            if (!budget.tryReserve(bytes)) { declined = "storage"; return false; }
        }
        memory = bytes;
        // Leave the original assignment and terminal balance scans funded.
        idle = Math.max(0, idle - 2L * n - rows.size() - left.size());
        var pooled = new LinkedHashMap<Map<K, BigInteger>, Group<K>>();
        K first = rows.get(0).choices.iterator().next();
        var stockTotal = ZERO;
        for (var row : rows) {
            var prices = new LinkedHashMap<K, BigInteger>();
            K soleKey = null;
            int payable = 0, soleIndex = 0;
            for (K key : row.choices) {
                budget.compilationCheck();
                var cost = row.quantities == null ? row.size : row.quantities.get(key);
                var stock = left.get(key).max(ZERO);
                if (stock.compareTo(cost) >= 0) {
                    soleKey = key;
                    soleIndex = prices.size();
                    payable++;
                }
                prices.put(key, cost);
                if (available.putIfAbsent(key, stock) == null && commonUnit) {
                    commonUnit = budget.sameUnit(first, key);
                    stockTotal = stockTotal.add(stock);
                }
            }
            var group = pooled.computeIfAbsent(prices, Group::new);
            // Equal price maps may enumerate keys in different orders. Use
            // only the representative's column numbers for the pooled group.
            if (group.members.isEmpty()) {
                group.payable = payable;
                group.soleKey = soleKey;
                group.soleIndex = soleIndex;
            }
            group.members.add(row);
            group.need = group.need.add(row.need);
        }
        groups.addAll(pooled.values());
        boolean repeated = false, forced = false, flexible = false, blocked = false;
        for (var group : groups) {
            budget.compilationCheck();
            group.offset = edges;
            edges += group.prices.size();
            repeated |= group.need.compareTo(ONE) > 0;
            forced |= group.payable == 1;
            flexible |= group.payable > 1;
            blocked |= group.payable == 0;
            if (commonUnit) {
                group.minimum = Collections.min(group.prices.values());
                lower = lower.add(group.minimum.multiply(group.need));
            }
        }
        if (commonUnit) lower = lower.subtract(stockTotal).max(ZERO);
        if (previous != null) {
            boolean reused = replay(previous, pooled);
            previous.close();
            if (reused) return true;
        }
        if (groups.size() > 1 && edges <= 2L * available.size()) {
            long space = 1536L + 384L * edges + 512L * available.size() + 512L * groups.size();
            if (budget.tryReserve(space)) {
                try {
                    best = new CapturedPairTree<>(groups, budget, this::remaining, commonUnit)
                            .tryPoint(edges, available);
                    if (best != null) {
                        lower = upper = deficit(best);
                        return true;
                    }
                } finally {
                    budget.release(space);
                }
            }
        }
        best = new BigInteger[edges];
        Arrays.fill(best, ZERO);
        if (forced && flexible && !blocked && lower.signum() == 0 &&
                reserveForced()) return true;
        // A complete compressed assignment is useful even if the integer
        // solver cannot admit the component. Prefer large stacks first.
        var spare = new HashMap<>(available);
        var order = new ArrayList<>(groups);
        if (commonUnit) order.sort((a, b) -> {
            budget.check();
            return b.prices.values().iterator().next().compareTo(a.prices.values().iterator().next());
        });
        for (var group : order) {
            boolean exact = groups.size() == 1 && commonUnit;
            if (pay(group, spare, best, exact) && exact) {
                lower = upper = deficit(best);
                return true;
            }
        }
        upper = deficit(best);
        if (!blocked && groups.size() > 1 && lower.signum() == 0 &&
                upper.signum() > 0 && tryRelativeCost(spare)) return true;
        if (groups.size() == 2 && lower.signum() == 0 && upper.signum() > 0)
            tryPair(groups.get(0), groups.get(1), available, null);
        if (repeated && groups.size() > 1 && upper.compareTo(lower) > 0) tryProportional();
        if (groups.size() > 1 && !settled()) {
            long scratch = 512L + 320L * available.size() + 512L * groups.size() + 128L * edges;
            long remaining = remaining();
            if (remaining >= 16L * edges && budget.tryReserve(scratch)) {
                // Keep room for building the integer model if augmentations
                // stall or leave split stacks. Preserve the old unpriced slice.
                flow = new ScaledFlow(scratch);
                long general = generalTicket(edges);
                long slice = Math.max(remaining / 4, remaining - general);
                if (!flow.prepare(slice)) {
                    boolean price = flow.unscaled && !flow.projected && !settled();
                    flow.close();
                    flow = null;
                    if (price) reprice();
                }
            }
        }
        return true;
    }

    // Minimize the sum of fractions of stock used, ignoring competition
    // between groups. Compare price/stock exactly, even for mixed units.
    // The separable optimum can be accepted only when every debit fits.
    // Keep the existing refill incumbent untouched on any collision.
    private boolean tryRelativeCost(Map<K, BigInteger> spare) {
        spare.clear();
        var columns = new int[groups.size()];
        int i = 0;
        for (var group : groups) {
            int column = group.offset;
            K key = null;
            BigInteger cost = null, capacity = null;
            for (var edge : group.prices.entrySet()) {
                budget.check();
                var stock = available.get(edge.getKey());
                var price = edge.getValue();
                if (stock.compareTo(price) >= 0 && (cost == null ||
                        price.multiply(capacity).compareTo(cost.multiply(stock)) < 0)) {
                    key = edge.getKey();
                    cost = price;
                    capacity = stock;
                    columns[i] = column;
                }
                column++;
            }
            if (cost == null) return false;
            var left = spare.getOrDefault(key, capacity).subtract(cost.multiply(group.need));
            if (left.signum() < 0) return false;
            spare.put(key, left);
            i++;
        }
        Arrays.fill(best, ZERO);
        for (i = 0; i < groups.size(); i++) {
            budget.check();
            best[columns[i]] = groups.get(i).need;
        }
        upper = ZERO;
        return true;
    }

    // In a stock-only assignment an edge with capacity floor(stock/price)
    // equal to zero cannot be used. A group with one remaining edge must put
    // all copies there. Reserve these debits before flexible groups compete
    // for the same stock. A failed greedy completion changes no refill bound.
    private boolean reserveForced() {
        var free = new HashMap<>(available);
        for (var group : groups) {
            budget.check();
            if (group.payable != 1) continue;
            K key = group.soleKey;
            var rest = free.get(key).subtract(group.need.multiply(group.prices.get(key)));
            if (rest.signum() < 0) return false;
            free.put(key, rest);
        }
        for (var group : groups) {
            budget.check();
            if (group.payable == 1) {
                best[group.offset + group.soleIndex] = group.need;
                continue;
            }
            int column = group.offset;
            var need = group.need;
            for (var edge : group.prices.entrySet()) {
                budget.check();
                var stock = free.get(edge.getKey());
                var price = edge.getValue();
                if (stock.compareTo(price) >= 0) {
                    var take = stock.divide(price).min(need);
                    best[column] = take;
                    free.put(edge.getKey(), stock.subtract(price.multiply(take)));
                    need = need.subtract(take);
                    if (need.signum() == 0) break;
                }
                column++;
            }
            if (need.signum() != 0) {
                Arrays.fill(best, ZERO);
                return false;
            }
        }
        upper = ZERO;
        return true;
    }

    // After all free stacks, each key has at most one marginal cost below
    // the cheapest full stack. Only this one group can spend the residues.
    private boolean completeSingle(Group<K> group, Map<K, BigInteger> spare, BigInteger need,
                                   BigInteger min, int cheapest, BigInteger[] point) {
        int edges = group.prices.size();
        record Discount(int index, BigInteger cost) {}
        long bytes = 128L + 160L * edges;
        long work = (6L + 2L * (32 - Integer.numberOfLeadingZeros(edges))) * edges;
        if (work > remaining() || !budget.tryReserve(bytes)) return false;
        try {
            var discounts = new ArrayList<Discount>();
            int i = group.offset;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var cost = e.getValue().subtract(spare.get(e.getKey()));
                if (cost.compareTo(min) < 0) discounts.add(new Discount(i, cost));
                i++;
            }
            if (need.compareTo(BigInteger.valueOf(discounts.size())) < 0)
                discounts.sort((a, b) -> { budget.check(); return a.cost.compareTo(b.cost); });
            for (var discount : discounts) {
                budget.check();
                point[discount.index] = point[discount.index].add(ONE);
                need = need.subtract(ONE);
                if (need.signum() == 0) break;
            }
            point[cheapest] = point[cheapest].add(need);
            return true;
        } finally { budget.release(bytes); }
    }

    // On a shared key with prices a,b and g=gcd(a,b), the nonnegative
    // exact fills form one interval (x0+t*b/g, y0-t*a/g). Start at the
    // smallest x on every key and exchange only as much as x still needs.
    // With tight capacities and a common reduced ratio every interval has
    // the same stride, so summing the intervals loses no solutions. With
    // slack or different strides this is only a positive witness attempt.
    private void tryPair(Group<K> x, Group<K> y, Map<K, BigInteger> free, BigInteger[] candidate) {
        record Exchange(int index, BigInteger dx, BigInteger dy, BigInteger maxY) {}
        long bytes = 256L + 512L * edges;
        if (16L * edges > remaining() || !budget.tryReserve(bytes)) return;
        try {
            if (candidate == null) candidate = new BigInteger[edges];
            var exchanges = new HashMap<K, Exchange>();
            var needX = x.need;
            int i = x.offset;
            for (var e : x.prices.entrySet()) {
                budget.check();
                K key = e.getKey();
                var stock = free.get(key);
                var a = e.getValue();
                var b = y.prices.get(key);
                BigInteger take;
                if (b == null) take = stock.divide(a);
                else {
                    budget.charge(8);
                    var g = a.gcd(b);
                    var dx = b.divide(g);
                    var dy = a.divide(g);
                    var capacity = stock.divide(g);
                    take = dx.equals(ONE) ? ZERO : capacity.multiply(dy.modInverse(dx)).mod(dx);
                    var rest = capacity.subtract(take.multiply(dy));
                    if (rest.signum() < 0) return;
                    exchanges.put(key, new Exchange(i, dx, dy, rest.divide(dx)));
                }
                candidate[i] = take.min(needX);
                needX = needX.subtract(candidate[i++]);
            }
            var needY = y.need;
            i = y.offset;
            for (var e : y.prices.entrySet()) {
                budget.check();
                var pair = exchanges.get(e.getKey());
                BigInteger take;
                if (pair == null) take = free.get(e.getKey()).divide(e.getValue());
                else {
                    var steps = needX.add(pair.dx).subtract(ONE).divide(pair.dx).min(pair.maxY.divide(pair.dy));
                    var extra = steps.multiply(pair.dx).min(needX);
                    candidate[pair.index] = candidate[pair.index].add(extra);
                    needX = needX.subtract(extra);
                    take = pair.maxY.subtract(steps.multiply(pair.dy));
                }
                candidate[i] = take.min(needY);
                needY = needY.subtract(candidate[i++]);
            }
            if (needX.signum() == 0 && needY.signum() == 0 && deficit(candidate).signum() == 0) {
                best = candidate;
                upper = ZERO;
            }
        } finally { budget.release(bytes); }
    }

    // After spending private stock, write the remaining demands as G * d
    // with d primitive. A key shared by all active rows can supply a whole
    // copy of d for sum_i(price[i,key] * d[i]) units of that exact key.
    // This restricts only the proposed witness, never the search domain.
    private void tryProportional() {
        class Share {
            int degree, active;
            BigInteger cost = ZERO, copies = ZERO;
        }
        long bytes = 512L + 384L * available.size() + 192L * (groups.size() + (long) edges);
        if (16L * edges > remaining() || !budget.tryReserve(bytes)) return;
        try {
            var shares = new LinkedHashMap<K, Share>();
            // Complete incidence already tells us there are no private keys.
            boolean shared = edges == (long) groups.size() * available.size();
            if (!shared) for (var group : groups) for (K key : group.prices.keySet()) {
                budget.check();
                shares.computeIfAbsent(key, k -> new Share()).degree++;
            }
            var candidate = new BigInteger[edges];
            var demand = new BigInteger[groups.size()];
            var gcd = ZERO;
            int active = 0;
            for (int j = 0; j < groups.size(); j++) {
                var group = groups.get(j);
                var need = group.need;
                int i = group.offset;
                if (shared) budget.check();
                else for (var e : group.prices.entrySet()) {
                    budget.check();
                    if (shares.get(e.getKey()).degree == 1) {
                        var take = available.get(e.getKey()).divide(e.getValue()).min(need);
                        candidate[i] = take;
                        need = need.subtract(take);
                    }
                    i++;
                }
                demand[j] = need;
                if (need.signum() > 0) active++;
                gcd = gcd.gcd(need);
            }
            if (gcd.compareTo(ONE) <= 0) return;
            for (int j = 0; j < groups.size(); j++) {
                budget.check();
                if (demand[j].signum() == 0) continue;
                demand[j] = demand[j].divide(gcd);
                for (var e : groups.get(j).prices.entrySet()) {
                    budget.check();
                    var share = shares.computeIfAbsent(e.getKey(), k -> new Share());
                    if (share.degree == 1) continue;
                    share.active++;
                    share.cost = share.cost.add(e.getValue().multiply(demand[j]));
                }
            }
            // For zero shortage, take floor(stock / cost). With a positive
            // lower bound we need to use up all stock to attain it. Round
            // up instead, then place any remaining copies on a shared key.
            var remaining = gcd;
            Share first = null;
            for (var e : shares.entrySet()) {
                budget.check();
                var share = e.getValue();
                if (share.active != active) continue;
                if (first == null) first = share;
                var stock = available.get(e.getKey());
                if (lower.signum() > 0) stock = stock.add(share.cost).subtract(ONE);
                share.copies = stock.divide(share.cost).min(remaining);
                remaining = remaining.subtract(share.copies);
                if (remaining.signum() == 0) break;
            }
            if (remaining.signum() > 0) {
                if (first == null || lower.signum() == 0) return;
                first.copies = first.copies.add(remaining);
            }
            for (int j = 0; j < groups.size(); j++) {
                var group = groups.get(j);
                int i = group.offset;
                for (K key : group.prices.keySet()) {
                    budget.check();
                    if (candidate[i] == null) candidate[i] = demand[j].multiply(shares.get(key).copies);
                    i++;
                }
            }
            var gap = deficit(candidate);
            if (gap.compareTo(upper) < 0) {
                best = candidate;
                upper = gap;
            }
        } finally { budget.release(bytes); }
    }

    private void reprice() {
        // Keep the unrestricted model's ticket. The remaining envelope
        // should fund the price scan and a first whole-stack trial on at
        // least one arc per row. Neither is required to prove infeasibility.
        long ceiling = CountLcg.searchAllowance(budget);
        long room = Math.min(remaining(), ceiling);
        long minimum = 4L * edges + 4L * available.size() + generalTicket(groups.size());
        long grant = room - generalTicket(edges);
        // If the ordinary pass couldn't start a price trial, preserve
        // its entire visit, including any paid-plan improvement.
        if (grant < minimum) grant = 0;
        idle = Math.min(idle, ceiling - room);
        grant += idle;
        if (grant < minimum) return;
        long bytes = 1536L + 128L * edges + 1536L * groups.size() + 1792L * available.size();
        if (budget.tryReserve(bytes)) {
            allowance += idle;
            repricing = new Reprice(bytes, remaining() - grant);
        }
    }

    // Tight arcs of the current labels can be tested by ordinary flow. Raise
    // a deficient row cut to the next cross-cut tie and repeat. The labels
    // are proposals, the objective bound always includes ALL physical arcs.
    private final class Reprice implements AutoCloseable {
        private final class Price {
            int owner, index;
            BigInteger b, capacity, coupon, remainder, lot;
            boolean advanced;

            BigInteger numerator() { return weight[owner]; }
        }
        private final long bytes, keep;
        private final Map<K, Price> prices = new LinkedHashMap<>();
        private final List<List<K>> tight = new ArrayList<>();
        private final List<Map<K, BigInteger>> assigned = new ArrayList<>();
        private BigInteger[] weight = new BigInteger[groups.size()];
        private CapturedStackMatching<K> match;
        private boolean integral;
        private boolean overfull;
        private BigInteger gap;
        private Map<K, BigInteger> funded;

        Reprice(long bytes, long keep) {
            this.bytes = bytes;
            this.keep = keep;
        }

        long grant() { return remaining() - keep; }

        // A trial can use the unused terminal share only while restoring
        // stock. Keep actual work metered, return the unspent part once.
        private void finishStockWork() {
            allowance -= Math.min(idle, Math.max(0, grant()));
            idle = 0;
        }

        boolean step() {
            if (grant() <= 0) return true;
            if (match == null) return !label();
            if (!match.step(grant())) return false;
            if (match.declined() != null) return true;
            if (integral) {
                if (!lift(true) && commonUnit && upper.compareTo(ONE) > 0 && (overfull || gap.signum() > 0))
                    whole(true);
                return true;
            }
            if (match.deficit() != null && raise(match.deficit())) return false;
            if (match.deficit() == null && (lift(false) || whole(false))) return true;
            // The integral reroute may buy missing stacks even on
            // a balanced price face. Keep it on the ordinary ticket.
            finishStockWork();
            match.close();
            match = null;
            return !route(true);
        }

        private boolean label() {
            tight.clear();
            // A deficient cut can only raise prices of suppliers on that
            // cut. Keep one tight incidence per supplier across relabels.
            if (prices.isEmpty()) {
                for (int i = 0; i < weight.length; i++) {
                    var row = groups.get(i);
                    // Different physical units share no magnitude ordering.
                    if (weight[i] == null) weight[i] = commonUnit ? row.minimum : ONE;
                    for (var e : row.prices.entrySet()) {
                        if (grant() <= 0) return false;
                        var price = prices.computeIfAbsent(e.getKey(), k -> new Price());
                        var c = e.getValue();
                        budget.check();
                        if (price.b != null) cross(weight[i], price, c);
                        if (price.b == null || weight[i].multiply(price.b).compareTo(price.numerator().multiply(c)) > 0) {
                            price.owner = i;
                            price.b = c;
                        }
                    }
                }
            }
            gap = ZERO;
            for (int i = 0; i < groups.size(); i++) {
                var row = groups.get(i);
                gap = gap.add(row.need.multiply(weight[i]));
                var choices = new ArrayList<K>();
                tight.add(choices);
                for (var e : row.prices.entrySet()) {
                    if (grant() <= 0) return false;
                    var price = prices.get(e.getKey());
                    cross(weight[i], price, e.getValue());
                    if (weight[i].multiply(price.b).equals(price.numerator().multiply(e.getValue())))
                        choices.add(e.getKey());
                }
                if (choices.isEmpty()) return raise(List.of(i));
            }
            for (var e : prices.entrySet()) {
                if (grant() <= 0) return false;
                var rate = e.getValue();
                var stock = available.get(e.getKey());
                budget.operation(PlanningBudget.Operation.RATIONAL, stock.bitLength() + rate.numerator().bitLength());
                var qr = stock.multiply(rate.numerator()).divideAndRemainder(rate.b);
                rate.capacity = qr[0];
                rate.remainder = qr[1];
                gap = gap.subtract(qr[0]);
            }
            if (gap.signum() > 0) {
                // A positive all-edge gap rules out stock on this component.
                // Keep the spare time for stock only, not another paid tie.
                finishStockWork();
                if (!margins()) return false;
            }
            return route(false);
        }

        // Only deficient labels need the current and maximum marginal
        // effect of buying an item. A funded relabel needs neither.
        private boolean margins() {
            var first = ZERO;
            var ceiling = ONE;
            for (var rate : prices.values()) {
                if (grant() <= 0) return false;
                int bits = rate.numerator().bitLength() + rate.b.bitLength();
                budget.operation(PlanningBudget.Operation.INTEGER, bits);
                var t = rate.remainder.add(rate.numerator());
                if (rate.numerator().compareTo(rate.b) <= 0) {
                    rate.coupon = t.compareTo(rate.b) >= 0 ? ONE : ZERO;
                } else {
                    budget.operation(PlanningBudget.Operation.RATIONAL, bits);
                    rate.coupon = t.divide(rate.b);
                    if (commonUnit && rate.numerator().compareTo(rate.b.multiply(ceiling)) > 0) {
                        budget.operation(PlanningBudget.Operation.RATIONAL, bits);
                        ceiling = rate.numerator().add(rate.b).subtract(ONE).divide(rate.b);
                    }
                }
                first = first.max(rate.coupon);
            }
            if (!commonUnit) return true;
            var extra = gap.subtract(first).max(ZERO);
            budget.operation(PlanningBudget.Operation.RATIONAL, extra.bitLength() + ceiling.bitLength());
            lower = lower.max(ONE.add(extra.add(ceiling).subtract(ONE).divide(ceiling)));
            if (upper.compareTo(lower) < 0) throw new IllegalStateException("invalid dual bound");
            return !settled();
        }

        private void cross(BigInteger w, Price price, BigInteger cost) {
            budget.operation(PlanningBudget.Operation.INTEGER, w.bitLength() + price.b.bitLength());
            budget.operation(PlanningBudget.Operation.INTEGER, price.numerator().bitLength() + cost.bitLength());
        }

        private boolean route(boolean integral) {
            this.integral = integral;
            if (grant() <= 0) return false;
            var all = ZERO;
            var cuts = ZERO;
            if (integral && gap.signum() > 0) for (var rate : prices.values()) {
                if (grant() <= 0) return false;
                budget.check();
                all = all.add(rate.coupon);
                if (rate.remainder.signum() > 0) cuts = cuts.add(rate.coupon);
            }
            var balance = new LinkedHashMap<K, BigInteger>();
            if (!commonUnit && integral && gap.signum() > 0) funded = balance;
            for (var e : prices.entrySet()) {
                if (grant() <= 0) return false;
                budget.check();
                var q = e.getValue();
                q.advanced = integral && gap.signum() > 0 &&
                        (gap.equals(all) || q.remainder.signum() > 0 && gap.equals(cuts));
                balance.put(e.getKey(), q.advanced ? q.capacity.add(q.coupon) : q.capacity);
            }
            if (grant() <= 0) return false;
            assigned.clear();
            match = new CapturedStackMatching<>(balance, budget, null, grant());
            for (int i = 0; i < groups.size(); i++) {
                if (grant() <= 0) return false;
                budget.check();
                assigned.add(new LinkedHashMap<>());
                var demand = groups.get(i).need;
                if (!match.add(tight.get(i), integral ? weight[i] : ONE,
                        integral ? demand : demand.multiply(weight[i]), assigned.get(i))) return false;
            }
            if (!integral) match.requireStock(x -> x);
            return true;
        }

        private boolean raise(List<Integer> cut) {
            BigInteger a = null, b = null;
            var marked = new boolean[weight.length];
            for (int i : cut) {
                if (grant() <= 0) return false;
                budget.check();
                marked[i] = true;
                for (K key : tight.get(i)) {
                    if (grant() <= 0) return false;
                    budget.check();
                    // A reached supplier retains a tight owner in the
                    // rising set. Every other supplier retains its old
                    // owner since no crossing edge can pass the next tie.
                    var price = prices.get(key);
                    price.owner = i;
                    price.b = groups.get(i).prices.get(key);
                }
            }
            for (int i : cut) for (var e : groups.get(i).prices.entrySet()) {
                if (grant() <= 0) return false;
                var price = prices.get(e.getKey());
                budget.check();
                if (marked[price.owner]) continue;
                cross(weight[i], price, e.getValue());
                var x = price.numerator().multiply(e.getValue());
                var y = price.b.multiply(weight[i]);
                if (a != null) {
                    budget.operation(PlanningBudget.Operation.INTEGER, x.bitLength() + b.bitLength());
                    budget.operation(PlanningBudget.Operation.INTEGER, y.bitLength() + a.bitLength());
                }
                if (a == null || x.multiply(b).compareTo(y.multiply(a)) < 0) { a = x; b = y; }
            }
            if (a == null || a.compareTo(b) <= 0) return false;
            var gcd = ZERO;
            var updated = new BigInteger[weight.length];
            for (int i = 0; i < weight.length; i++) {
                var scale = marked[i] ? a : b;
                int bits = weight[i].bitLength() + scale.bitLength();
                if (grant() <= 0 || bits > ExactRational.MAX_BITS) return false;
                budget.operation(PlanningBudget.Operation.RATIONAL, bits);
                updated[i] = weight[i].multiply(scale);
                gcd = gcd.gcd(updated[i]);
            }
            for (int i = 0; i < weight.length; i++) {
                if (grant() <= 0) return false;
                budget.operation(PlanningBudget.Operation.INTEGER, updated[i].bitLength());
                updated[i] = updated[i].divide(gcd);
            }
            weight = updated;
            if (match != null) { match.close(); match = null; }
            return true;
        }

        // A divisible flow can split a firing. Its tight face already
        // has one integer weight per slot. Give it to the whole-copy
        // restorer without a second component, price scan or nested LP.
        private boolean whole(boolean refill) {
            if ((!refill && gap.signum() > 0) || grant() < groups.size()) return false;
            int active = 0;
            for (var row : tight) {
                budget.check();
                active += row.size();
            }
            long close = 2L * edges + active + prices.size();
            long setup = active + prices.size();
            if (grant() < setup + close + CountSlotSupply.transferFloor(active, groups.size(), prices.size())) return false;
            long space = 1536L + 1088L * active + 640L * groups.size() + 512L * prices.size();
            if (!budget.tryReserveSpare(space)) return false;
            long extension = -1;
            try {
                var uses = new LinkedHashMap<K, Map<Integer, BigInteger>>();
                var constraints = slotRows(uses, null, weight, tight);
                // Each key can spend only a multiple of its incident
                // weights' gcd. If those unusable residues exceed the flow
                // surplus, skip this face without excluding other bindings.
                var slack = gap.negate();
                int additions = 0;
                for (var item : uses.entrySet()) {
                    var rate = prices.get(item.getKey());
                    var available = rate.capacity;
                    var residue = ZERO;
                    var unit = ZERO;
                    for (var w : item.getValue().values()) {
                        if (grant() <= close) return false;
                        budget.check();
                        unit = unit.gcd(w);
                        if (unit.equals(ONE)) break;
                    }
                    if (!unit.equals(ONE)) {
                        if (grant() <= close) return false;
                        budget.operation(PlanningBudget.Operation.RATIONAL, available.bitLength() + unit.bitLength());
                        residue = available.remainder(unit);
                        slack = slack.subtract(residue);
                        if (!refill && !overfull && slack.signum() < 0) {
                            overfull = true;
                            if (active == edges || idle <= close) return false;
                            // The original whole-slot pass ends here. Charge
                            // its stock-only continuation to the unused ticket,
                            // protecting the ordinary integral pass in full.
                            extension = grant();
                            close += Math.max(0, extension - idle);
                        }
                        available = available.subtract(residue);
                    }
                    if (refill) {
                        if (grant() <= close) return false;
                        budget.operation(PlanningBudget.Operation.INTEGER, rate.b.bitLength() + unit.bitLength());
                        // Buy at most one physical unit per key, only if it
                        // crosses the next whole lot of tight incident weights.
                        var step = unit.subtract(residue).multiply(rate.b);
                        if (rate.remainder.add(rate.numerator()).compareTo(step) >= 0) {
                            slack = slack.add(unit);
                            available = available.add(unit);
                            additions++;
                        }
                    }
                    rate.lot = unit;
                    rate.index = constraints.size();
                    constraints.add(new ExactLinearProgram.Constraint(item.getValue(), available));
                }
                Shift<K> shift = null;
                if (refill) {
                    if (slack.signum() != 0 || !smallerBill(additions, close)) return false;
                } else if (slack.signum() < 0) {
                    overfull = true;
                    shift = useResidue(constraints, slack.negate(), close);
                    if (shift == null) return false;
                    slack = ZERO;
                }
                long keep = close;
                var point = CountSlotSupply.known(constraints, groups.size(), active, slack, budget,
                        () -> grant() - keep);
                if (point == null) return false;
                int column = 0;
                for (int s = 0; s < groups.size(); s++) {
                    for (K key : tight.get(s)) {
                        budget.check();
                        assigned.get(s).put(key, point[column++]);
                    }
                }
                if (shift != null) assigned.get(shift.group()).put(shift.key(), ONE);
                return lift(true);
            } finally {
                if (extension >= 0) idle -= Math.min(idle, Math.max(0, extension - grant()));
                budget.release(space);
            }
        }

        // Every increment is spent when the rounded capacity is saturated.
        // Do not trade a narrower existing bill for fewer physical units.
        private boolean smallerBill(int additions, long close) {
            if (additions == 0 || upper.compareTo(BigInteger.valueOf(additions)) <= 0) return false;
            if (additions == 1) return true;
            if (grant() < close + edges + prices.size()) return false;
            for (var free : balances(best).values()) {
                budget.check();
                if (free.signum() < 0 && --additions == 0) return true;
            }
            return false;
        }

        private record Shift<K>(int group, K key) {}

        // Remove one off-face binding of weight w before the whole-copy
        // solve. The corresponding supplier can lose w - shortage tight
        // units if this is a whole lot and the residue pays the difference.
        // This is just a candidate. lift() checks every original physical debit.
        private Shift<K> useResidue(List<ExactLinearProgram.Constraint> rows, BigInteger shortage, long close) {
            for (int i = 0; i < groups.size(); i++) {
                if (grant() <= close) return null;
                budget.check();
                var drop = weight[i].subtract(shortage);
                if (drop.signum() < 0 || tight.get(i).size() == groups.get(i).prices.size()) continue;
                for (var edge : groups.get(i).prices.entrySet()) {
                    if (grant() <= close) return null;
                    budget.check();
                    var rate = prices.get(edge.getKey());
                    if (rate.lot.equals(ONE)) continue;
                    var limit = rows.get(rate.index).upper();
                    var residue = rate.capacity.subtract(limit);
                    if (limit.compareTo(drop) < 0 || residue.compareTo(shortage) < 0) continue;
                    budget.operation(PlanningBudget.Operation.RATIONAL, drop.bitLength() + rate.lot.bitLength());
                    if (drop.remainder(rate.lot).signum() != 0) continue;
                    // A tight edge has w divisible by this lot. That would
                    // make shortage a positive multiple exceeding the residue.
                    var available = residue.add(drop);
                    budget.operation(PlanningBudget.Operation.INTEGER, available.bitLength() + rate.b.bitLength());
                    budget.operation(PlanningBudget.Operation.INTEGER,
                            edge.getValue().bitLength() + rate.numerator().bitLength());
                    var debit = edge.getValue().multiply(rate.numerator());
                    if (debit.compareTo(available.multiply(rate.b).add(rate.remainder)) > 0) continue;
                    var need = groups.get(i).need.subtract(ONE);
                    rows.set(2 * i, new ExactLinearProgram.Constraint(rows.get(2 * i).terms(), need));
                    rows.set(2 * i + 1, new ExactLinearProgram.Constraint(rows.get(2 * i + 1).terms(), need.negate()));
                    rows.set(rate.index, new ExactLinearProgram.Constraint(rows.get(rate.index).terms(), limit.subtract(drop)));
                    return new Shift<>(i, edge.getKey());
                }
            }
            return null;
        }

        private boolean lift(boolean integral) {
            var point = new BigInteger[edges];
            for (int i = 0; i < groups.size(); i++) {
                var row = groups.get(i);
                int target = row.offset;
                for (var key : row.prices.keySet()) {
                    budget.check();
                    var val = assigned.get(i).getOrDefault(key, ZERO);
                    if (!integral && val.signum() > 0) {
                        budget.operation(PlanningBudget.Operation.RATIONAL, val.bitLength());
                        var split = val.divideAndRemainder(weight[i]);
                        if (split[1].signum() != 0) return false;
                        val = split[0];
                    }
                    point[target++] = val;
                }
            }
            boolean minimal = funded != null && minimalInvoice();
            if (minimal) lower = ONE;
            consider(point, minimal);
            return settled();
        }

        // The matching debits exact label units on each tight edge.
        // Across dissimilar raw units accept a paid replacement only if
        // every key costs one item and omitting any one of those purchases
        // violates the all-edge bound. The local objective stays binary.
        private boolean minimalInvoice() {
            BigInteger bought = ZERO, least = null;
            for (var e : funded.entrySet()) {
                budget.check();
                var q = prices.get(e.getKey());
                var debit = (q.advanced ? q.coupon : ZERO).subtract(e.getValue());
                if (debit.signum() <= 0) continue;
                if (debit.compareTo(q.coupon) > 0) return false;
                bought = bought.add(q.coupon);
                least = least == null ? q.coupon : least.min(q.coupon);
            }
            return least != null && bought.subtract(least).compareTo(gap) < 0;
        }

        @Override public void close() {
            if (match != null) { match.close(); match = null; }
            budget.release(bytes);
        }
    }

    // Factor each price as row weight * key scale. In scaled units the
    // inventory capacities and the row totals form a sparse bipartite flow.
    // Unit weights give an exact correspondence. For larger weights the
    // flow may split a stack, so only a checked integral witness is useful.
    private final class ScaledFlow implements AutoCloseable {
        final Map<K, BigInteger> capacity = new LinkedHashMap<>();
        final Map<K, BigInteger> quantum = new HashMap<>();
        Map<K, BigInteger> grain;
        final List<Map<K, BigInteger>> assigned = new ArrayList<>();
        final BigInteger[] weights = new BigInteger[groups.size()];
        long bytes;
        CapturedStackMatching<K> matching;
        private boolean projected, unscaled;

        ScaledFlow(long bytes) { this.bytes = bytes; }

        boolean prepare(long work) {
            boolean fixedPricePerKey = true;
            for (int j = 0; j < groups.size(); j++) {
                var weight = ZERO;
                for (var e : groups.get(j).prices.entrySet()) {
                    budget.check();
                    var prior = capacity.putIfAbsent(e.getKey(), e.getValue());
                    if (prior != null && !prior.equals(e.getValue())) {
                        fixedPricePerKey = false;
                        capacity.put(e.getKey(), prior.gcd(e.getValue()));
                    }
                    if (!weight.equals(ONE)) weight = weight.gcd(e.getValue());
                }
                weights[j] = weight;
            }

            if (fixedPricePerKey) Arrays.fill(weights, ONE);
            else if (!integerScale(quantum)) {
                // With identical supports, proportional rows have identical
                // primitive price vectors. Only sparse supports need ratios.
                if (edges == (long) groups.size() * available.size()) return project(work, false);
                long extra = 512L + 192L * edges + 1536L * groups.size() + 512L * available.size();
                if (!budget.tryReserve(extra)) return project(work, false);
                bytes += extra;
                long at = budget.threadTicks();
                try {
                    quantum.clear();
                    if (!ratioScale(at, work, quantum)) return project(work - budget.workSince(at), true);
                } catch (ExactRational.PrecisionLimit exhausted) {
                    return project(work - budget.workSince(at), true);
                }
                work -= budget.workSince(at);
                if (work <= 0) return false;
            }
            long space = 128L + 144L * capacity.size();
            if (budget.tryReserve(space)) {
                bytes += space;
                grain = new LinkedHashMap<>(capacity);
            }
            // The scale for a key is gcd(prices) / gcd(weights). Count
            // whole physical quanta first, then convert to flow units.
            var total = ZERO;
            for (var e : capacity.entrySet()) {
                budget.check();
                var count = available.get(e.getKey()).divide(e.getValue());
                e.setValue(count.multiply(quantum.getOrDefault(e.getKey(), ONE)));
                total = total.add(e.getValue());
            }
            // All rows use size one and no per-key quantities. This takes
            // the existing alternating-path route without a mixed component.
            for (int j = 0; j < groups.size(); j++) {
                budget.check();
                total = total.subtract(groups.get(j).need.multiply(weights[j]));
            }
            if (total.signum() < 0 && grain == null) return false;
            // With surplus, do not preempt the relaxed path unless the
            // remaining service can at least index and project a whole seed.
            if (grain != null && !fixedPricePerKey && balanced(total.negate())) return false;
            long remaining = remaining();
            if (remaining <= 0) return false;
            matching = new CapturedStackMatching<>(capacity, budget, null, Math.min(work, remaining));
            if (grain != null) matching.prices = this::price;
            for (int j = 0; j < groups.size(); j++) {
                var group = groups.get(j);
                var need = group.need.multiply(weights[j]);
                assigned.add(new LinkedHashMap<>());
                if (!matching.add(group.prices.keySet(), ONE, need, assigned.get(j))) return false;
            }
            return true;
        }

        // Non-proportional prices can have a proportional set of cheap edges.
        // For any positive q[k], let w[i] = min_k floor(price[i,k]/q[k]).
        // A firing uses at least w[i] units, and k supplies at most floor(S[k]/q[k]).
        // Each extra raw item increases the sum of these capacities by at most one.
        // This bound uses every edge. The restricted matching below is a proposal
        // only: never infer a bound from its price, its failure or a partial row.
        private boolean project(long work, boolean ratioWorkspace) {
            unscaled = true;
            // Allow for price and support scans, then lift to the original debits.
            if (Math.min(work, remaining()) < 4L * edges + available.size()) return false;
            long start = budget.threadTicks();
            if (!ratioWorkspace) {
                long space = 512L + 256L * available.size() + 48L * edges + 192L * groups.size();
                if (!budget.tryReserve(space)) return false;
                bytes += space;
            }
            quantum.clear();
            if (grain == null) indexPrices(null);

            // Try the unit price when tight. Otherwise value each key by its
            // cheapest stack. No divisibility by that stack is assumed.
            var gap = ZERO;
            int discounts = 0;
            for (var e : grain.entrySet()) {
                budget.check();
                if (rawGap.signum() >= 0) e.setValue(ONE);
                var qr = available.get(e.getKey()).divideAndRemainder(e.getValue());
                if (qr[1].signum() > 0) discounts++;
                capacity.put(e.getKey(), qr[0]);
                quantum.put(e.getKey(), qr[0]);
                gap = gap.subtract(qr[0]);
            }
            boolean unit = true, mixed = false;
            int selected = 0;
            var choices = new ArrayList<List<K>>(groups.size());
            for (int i = 0; i < groups.size(); i++) {
                var group = groups.get(i);
                var active = new ArrayList<K>();
                for (var e : group.prices.entrySet()) {
                    budget.check();
                    var key = e.getKey();
                    var size = grain.get(key);
                    if (!ONE.equals(size) && !ONE.equals(weights[i])) {
                        var cost = e.getValue().divide(size);
                        if (cost.compareTo(weights[i]) < 0) {
                            active.clear();
                            weights[i] = cost;
                        }
                    }
                    if (e.getValue().equals(size.multiply(weights[i]))) active.add(key);
                }
                if (active.isEmpty()) return false;
                unit &= ONE.equals(weights[i]);
                mixed |= !weights[0].equals(weights[i]);
                var debit = weights[i].multiply(group.need);
                gap = gap.add(debit);
                for (var key : active) {
                    budget.check();
                    quantum.put(key, quantum.get(key).subtract(debit));
                }
                selected += active.size();
                choices.add(active);
            }
            if (!commonUnit && gap.signum() > 0) return false;
            // Skip a face whose incident demand cannot absorb enough of the
            // free capacity. For weighted rows try the discounted last stacks
            // together when they fill exactly the projected shortage.
            var spare = gap.negate().max(ZERO);
            boolean fundRemainders = !unit && discounts > 0 && gap.equals(BigInteger.valueOf(discounts));
            for (var e : quantum.entrySet()) {
                budget.check();
                spare = spare.subtract(e.getValue().max(ZERO));
                if (spare.signum() < 0) return false;
                var key = e.getKey();
                if (fundRemainders && available.get(key).remainder(grain.get(key)).signum() > 0)
                    capacity.put(key, capacity.get(key).add(ONE));
            }
            quantum.clear();
            if (commonUnit) lower = lower.max(gap);
            long grant = Math.min(remaining() - 2L * edges - available.size(), work - budget.workSince(start));
            // Reserve the unrestricted trial before starting another mixed
            // search. Estimate its first ticket on the active graph before
            // partitioning. Uniform rows use only the augmenting matcher.
            if (settled() || grant <= 0 || mixed && grant / 2 < generalTicket(selected)) return false;
            projected = true;
            matching = new CapturedStackMatching<>(capacity, budget, null, grant);
            if (unit) matching.prices = this::price;
            for (int i = 0; i < groups.size(); i++) {
                budget.check();
                assigned.add(new LinkedHashMap<>());
                // All surviving edges of a row now use the same integer size.
                // Such rows pass integerScale and can never project recursively.
                if (!matching.add(choices.get(i), weights[i], groups.get(i).need, assigned.get(i))) return false;
                weights[i] = ONE; // The assignment already counts whole firings.
            }
            return true;
        }

        private boolean tried;

        private boolean balanced(BigInteger gap) {
            if (gap.signum() < 0 && remaining() - edges - capacity.size() <
                    CountSlotSupply.transferFloor(edges, groups.size(), capacity.size())) return false;
            if (gap.signum() > 0) {
                K pick = null;
                BigInteger minimum = null;
                for (var e : grain.entrySet()) {
                    budget.check();
                    var key = e.getKey();
                    var price = e.getValue().subtract(available.get(key).remainder(e.getValue()));
                    if (minimum == null || price.compareTo(minimum) < 0) minimum = price;
                    if (!gap.equals(quantum.getOrDefault(key, ONE))) continue;
                    if (pick == null || (commonUnit ? price.compareTo(added) < 0 :
                            price.multiply(grain.get(pick)).compareTo(added.multiply(e.getValue())) < 0)) {
                        pick = key;
                        added = price;
                    }
                }
                if (pick == null || commonUnit && added.compareTo(minimum) != 0) {
                    added = ZERO;
                    return false;
                }
                credits.put(pick, added);
                if (commonUnit) lower = lower.max(added);
            }
            tried = true;
            spare = gap.negate().max(ZERO);
            normalized(true);
            added = ZERO;
            credits.clear();
            return lower.equals(upper);
        }

        final Map<K, BigInteger> credits = new HashMap<>();
        BigInteger added = ZERO, spare = ZERO;

        // On an ordinary reachable alternating path only the last key has
        // nonzero marginal cost. Price its first missing quantum at a discount
        // for the stock remainder, subsequent quanta at their full rate.
        private CapturedStackMatching.Offer price(K key, BigInteger used) {
            var unit = quantum.getOrDefault(key, ONE);
            var size = grain.get(key);
            var denominator = commonUnit ? unit : size;
            if (used.compareTo(unit) < 0) {
                var discount = available.get(key).remainder(size);
                if (discount.signum() > 0)
                    return new CapturedStackMatching.Offer(size.subtract(discount), denominator, unit.subtract(used));
            }
            return new CapturedStackMatching.Offer(size, denominator, null);
        }

        private void fund() {
            BigInteger bound = ZERO;
            BigInteger min = null;
            boolean fraction = false;
            spare = ZERO;
            for (var e : capacity.entrySet()) {
                budget.check();
                var key = e.getKey();
                var full = grain.get(key);
                var residue = available.get(key).remainder(full);
                var cost = full.subtract(residue);
                if (min == null || cost.compareTo(min) < 0) min = cost;
                var shortage = e.getValue().negate();
                if (shortage.signum() <= 0) { spare = spare.subtract(shortage); continue; }
                var unit = quantum.getOrDefault(key, ONE);
                var bought = shortage.subtract(ONE).divide(unit).add(ONE);
                var extra = bought.multiply(full).subtract(residue);
                credits.put(key, extra);
                spare = spare.add(bought.multiply(unit).subtract(shortage));
                if (!commonUnit) continue;
                added = added.add(extra);
                var bill = shortage.multiply(full).subtract(residue.multiply(shortage.min(unit))).divideAndRemainder(unit);
                bound = bound.add(bill[0]);
                fraction |= bill[1].signum() != 0;
            }
            if (spare.signum() > 0 && !credits.isEmpty()) tried = false;
            if (!commonUnit || credits.isEmpty()) return;
            // An integral purchase vector is a feasible flow with the same
            // bill. Discarding all but one fractional tail is conservative.
            if (fraction) bound = bound.add(ONE);
            lower = lower.max(min).max(bound);
            if (upper.compareTo(lower) < 0) throw new IllegalStateException("Invalid relaxed inventory bound");
        }

        // Translate the candidate purchases back into integral slot rows.
        // Reuse the same model for a constructive transfer and, on a tight
        // cheapest bill, a resumable bounded equality search.
        private void normalized(boolean beforeFlow) {
            var remaining = remaining();
            boolean tighten = !beforeFlow && commonUnit &&
                    added.equals(lower) && spare.signum() == 0 && remaining > 8L * edges + 1024;
            boolean propose = beforeFlow || !tried;
            if ((!tighten && !propose) || remaining < edges) return;
            long space = 2048L + 1088L * edges + 640L * groups.size() + 512L * available.size();
            if (!budget.tryReserve(space)) return;
            try {
                var supplies = new HashMap<K, Map<Integer, BigInteger>>();
                var constraints = slotRows(supplies, null, weights, null);
                for (var e : grain.entrySet()) {
                    budget.check();
                    var key = e.getKey();
                    var stock = available.get(key).add(credits.getOrDefault(key, ZERO));
                    var cap = stock.divide(e.getValue()).multiply(quantum.getOrDefault(key, ONE));
                    constraints.add(new ExactLinearProgram.Constraint(supplies.get(key), cap));
                }
                if (propose) {
                    var trial = CountSlotSupply.known(constraints, groups.size(), edges,
                            spare, budget, CapturedEdgeCounts.this::remaining);
                    if (trial != null) {
                        consider(trial, !commonUnit);
                        if (!commonUnit && !credits.isEmpty()) lower = ONE;
                        return;
                    }
                }
                if (tighten && trySaturated(constraints)) {
                    trialBytes = space;
                    space = 0;
                }
            } finally {
                budget.release(space);
            }
        }

        // The relaxed bill is a hint about *which* stocks to replenish.
        // An exclusion from this fixed distribution cannot raise the bound.
        private boolean trySaturated(List<ExactLinearProgram.Constraint> constraints) {
            var low = new BigInteger[edges];
            var high = new BigInteger[edges];
            var guide = new double[edges];
            Arrays.fill(low, ZERO);
            for (int j = 0; j < groups.size(); j++) {
                var group = groups.get(j);
                int i = group.offset;
                for (var key : group.prices.keySet()) {
                    budget.check();
                    high[i] = group.need;
                    double value = assigned.get(j).getOrDefault(key, ZERO).doubleValue() / weights[j].doubleValue();
                    guide[i++] = Double.isFinite(value) ? value : 0;
                }
            }
            int count = constraints.size();
            for (int r = 2 * groups.size(); r < count; r++) {
                var row = constraints.get(r);
                var reverse = new LinkedHashMap<Integer, BigInteger>();
                for (var e : row.terms().entrySet()) {
                    budget.check();
                    int i = e.getKey();
                    var cap = row.upper().divide(e.getValue());
                    high[i] = high[i].min(cap);
                    if (row.terms().size() == 1) {
                        if (cap.compareTo(high[i]) > 0) return false;
                        low[i] = cap;
                    }
                    reverse.put(i, e.getValue().negate());
                }
                constraints.add(new ExactLinearProgram.Constraint(reverse, row.upper().negate()));
            }
            long remaining = remaining();
            if (remaining < 1024) return false;
            solver = CountLcg.proposal(constraints, low, high, budget, remaining, false);
            solver.guide(guide);
            return true;
        }

        private boolean integerScale(Map<K, BigInteger> quantum) {
            // The row gcds are valid weights only if all incident rows
            // derive the same key quantum from the physical price gcd.
            for (int j = 0; j < groups.size(); j++) {
                for (var e : groups.get(j).prices.entrySet()) {
                    budget.check();
                    var scale = e.getValue().divide(weights[j]);
                    var parts = capacity.get(e.getKey()).divideAndRemainder(scale);
                    if (parts[1].signum() != 0) return false;
                    var prior = quantum.putIfAbsent(e.getKey(), parts[0]);
                    if (prior != null && !prior.equals(parts[0])) return false;
                }
            }
            return true;
        }

        // Exact ratios and an active projection share the same edge index.
        // Save the cheapest debits while collecting owners, so a mismatch
        // never needs a fresh pass over the entire original graph.
        private BigInteger rawGap;
        private void indexPrices(Map<K, List<Integer>> owners) {
            grain = new LinkedHashMap<>();
            rawGap = ZERO;
            for (int j = 0; j < groups.size(); j++) {
                var group = groups.get(j);
                BigInteger min = null;
                for (var e : group.prices.entrySet()) {
                    budget.check();
                    var key = e.getKey();
                    var cost = e.getValue();
                    if (owners != null) owners.computeIfAbsent(key, k -> new ArrayList<>()).add(j);
                    var first = grain.putIfAbsent(key, cost);
                    if (first == null) rawGap = rawGap.subtract(available.get(key));
                    else if (cost.compareTo(first) < 0) grain.put(key, cost);
                    min = min == null ? cost : min.min(cost);
                }
                weights[j] = min;
                rawGap = rawGap.add(group.need.multiply(min));
            }
        }

        // A shared key fixes w[j]/w[i] = price[j,k]/price[i,k]. Traverse
        // each key's incidence list once, checking all alternate paths.
        // This component is connected by construction. Clearing denominators
        // yields integer row weights even if some key scales are fractional.
        private boolean ratioScale(long at, long work, Map<K, BigInteger> quantum) {
            var owners = new HashMap<K, List<Integer>>();
            indexPrices(owners);
            var ratios = new ExactRational[groups.size()];
            var queue = new ArrayDeque<Integer>();
            ratios[0] = ExactRational.ONE;
            queue.add(0);
            var lcm = ONE;
            while (!queue.isEmpty()) {
                if (budget.workSince(at) >= work) return false;
                int i = queue.removeFirst();
                var ratio = ratios[i];
                budget.operation(PlanningBudget.Operation.RATIONAL, lcm.bitLength());
                var d = ratio.denominator();
                lcm = ExactRational.of(lcm.divide(lcm.gcd(d)).multiply(d)).numerator();
                for (var e : groups.get(i).prices.entrySet()) {
                    budget.check();
                    var peers = owners.remove(e.getKey());
                    if (peers == null) continue;
                    for (int j : peers) {
                        if (i == j) continue;
                        if (budget.workSince(at) >= work) return false;
                        budget.operation(PlanningBudget.Operation.RATIONAL,
                                Math.max(ratio.numerator().bitLength(), d.bitLength()));
                        var price = groups.get(j).prices.get(e.getKey());
                        var next = ratio.multiply(new ExactRational(price, e.getValue()));
                        if (ratios[j] == null) {
                            ratios[j] = next;
                            queue.addLast(j);
                        } else if (!ratios[j].equals(next)) return false;
                    }
                }
            }
            // The row minima are about to be replaced by exact ratios.
            // Drop the paired column cache even on a partial conversion.
            grain = null;
            var common = ExactRational.of(lcm);
            for (int j = 0; j < groups.size(); j++) {
                if (budget.workSince(at) >= work) return false;
                budget.operation(PlanningBudget.Operation.RATIONAL, lcm.bitLength());
                weights[j] = ratios[j].multiply(common).numerator();
                for (K key : groups.get(j).prices.keySet()) {
                    if (budget.workSince(at) >= work) return false;
                    budget.operation(PlanningBudget.Operation.INTEGER, weights[j].bitLength());
                    quantum.merge(key, weights[j], BigInteger::gcd);
                }
            }
            return true;
        }

        private record Remainder(int column, BigInteger fee) {}

        // Restore one exact copy vector. Only columns split by the flow
        // compete for each slot's residual copies. If at most two rows split,
        // try to repair their joint payment with the other rows held fixed.
        void restore() {
            var point = new BigInteger[edges];
            int splits = 0, first = -1, second = -1;
            var tails = new ArrayList<Remainder>();
            for (int j = 0; j < groups.size(); j++) {
                var group = groups.get(j);
                int i = group.offset;
                var left = group.need;
                tails.clear();
                for (var e : group.prices.entrySet()) {
                    budget.check();
                    var amount = assigned.get(j).getOrDefault(e.getKey(), ZERO);
                    if (amount.signum() > 0 && !weights[j].equals(ONE)) {
                        var qr = amount.divideAndRemainder(weights[j]);
                        amount = qr[0];
                        if (qr[1].signum() != 0) {
                            var fee = weights[j].subtract(qr[1]);
                            if (commonUnit) fee = fee.multiply(e.getValue());
                            tails.add(new Remainder(i, fee));
                        }
                    }
                    point[i++] = amount;
                    left = left.subtract(amount);
                }
                if (tails.isEmpty()) continue;
                if (++splits == 1) first = j;
                else second = j;
                if (grain == null) {
                    if (groups.size() == 2 || splits > 2) return;
                    continue;
                }
                tails.sort((a, b) -> {
                    budget.check();
                    return a.fee.compareTo(b.fee);
                });
                for (int k = left.intValueExact() - 1; k >= 0; k--) {
                    budget.check();
                    int col = tails.get(k).column;
                    point[col] = point[col].add(ONE);
                }
            }

            if (grain != null) {
                // A nonzero priced augmentation implies that the relaxation
                // cannot be funded: a free alternating path is always first.
                if (!commonUnit && !credits.isEmpty() && splits == 0) lower = ONE;
                consider(point, !commonUnit && !credits.isEmpty());
            } else if (splits == 0 && deficit(point).signum() == 0) {
                best = point;
                upper = ZERO;
            }
            if (!settled() && splits > 0 && splits <= 2 && groups.size() > 2)
                repair(best == point ? point.clone() : point, first, second);
        }

        // Keep the integral part of the flow fixed and give the two
        // remaining rows their exact residual stock. If just one row
        // split, free the row eligible for the largest number of split keys.
        private void repair(BigInteger[] candidate, int split, int other) {
            if (remaining() < 20L * edges) return;
            if (other < 0) {
                int bestOverlap = 0;
                for (int j = 0; j < groups.size(); j++) {
                    if (j == split) continue;
                    int overlap = 0;
                    for (K key : groups.get(j).prices.keySet()) {
                        budget.check();
                        var amount = assigned.get(split).get(key);
                        if (amount != null && amount.mod(weights[split]).signum() != 0) overlap++;
                    }
                    if (overlap > bestOverlap) { other = j; bestOverlap = overlap; }
                }
                if (other < 0) return;
            }
            capacity.replaceAll((key, v) -> { budget.check(); return available.get(key); });
            for (int j = 0; j < groups.size(); j++) {
                if (j == split || j == other) continue;
                var group = groups.get(j);
                int i = group.offset;
                for (var e : group.prices.entrySet()) {
                    budget.check();
                    var use = candidate[i++].multiply(e.getValue());
                    var left = capacity.get(e.getKey()).subtract(use);
                    if (left.signum() < 0) return;
                    capacity.put(e.getKey(), left);
                }
            }
            tryPair(groups.get(split), groups.get(other), capacity, candidate);
        }

        @Override public void close() {
            if (matching != null) matching.close();
            budget.release(bytes);
        }
    }

    private boolean pay(Group<K> group, Map<K, BigInteger> spare, BigInteger[] point, boolean exact) {
        var need = group.need;
        int i = group.offset, cheapest = i;
        BigInteger min = null;
        for (var e : group.prices.entrySet()) {
            budget.check();
            var price = e.getValue();
            if (min == null || commonUnit && price.compareTo(min) < 0) { min = price; cheapest = i; }
            var free = spare.get(e.getKey());
            if (free.equals(price.multiply(need))) {
                point[i] = need;
                spare.put(e.getKey(), ZERO);
                need = ZERO;
                break;
            }
            i++;
        }
        i = group.offset;
        for (var e : group.prices.entrySet()) {
            if (need.signum() == 0) break;
            budget.check();
            var free = spare.get(e.getKey());
            var take = free.divide(e.getValue()).min(need);
            point[i++] = take;
            spare.put(e.getKey(), free.subtract(e.getValue().multiply(take)));
            need = need.subtract(take);
        }
        if (need.signum() == 0) return true;
        if (exact && completeSingle(group, spare, need, min, cheapest, point)) return true;
        point[cheapest] = point[cheapest].add(need);
        return false;
    }

    // Hold all other groups fixed and minimize this entire position's
    // cost. As in the one-group case, only the first missing copy of
    // each supplier can receive a discount.
    private void improve() {
        if (remaining() < 7L * edges + available.size()) return;
        var balance = new HashMap<>(available);
        for (var group : groups) {
            int i = group.offset;
            for (var e : group.prices.entrySet()) {
                budget.check();
                balance.put(e.getKey(), balance.get(e.getKey()).subtract(best[i++].multiply(e.getValue())));
            }
        }
        var point = best.clone();
        var free = new HashMap<K, BigInteger>();
        for (int index = groups.size() - 1; index >= 0; index--) {
            var group = groups.get(index);
            if (remaining() < 5L * group.prices.size() + edges) break;
            int i = group.offset;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var amount = balance.get(e.getKey()).add(best[i].multiply(e.getValue()));
                free.put(e.getKey(), amount.max(ZERO));
                point[i++] = ZERO;
            }
            if (!pay(group, free, point, true)) return;
            i = group.offset;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var delta = best[i].subtract(point[i]).multiply(e.getValue());
                balance.put(e.getKey(), balance.get(e.getKey()).add(delta));
                i++;
            }
        }
        consider(point, false);
    }

    private boolean admit() {
        int refill = limit.signum() == 0 ? 0 : available.size();
        if (!CountModelViews.admissible(edges + refill, 2 * groups.size() + available.size() + 1,
                3L * edges + 2L * refill, budget)) return false;
        if (!modelReserved) {
            long bytes = 768L * edges + 384L * available.size();
            if (!budget.tryReserve(bytes)) return false;
            memory += bytes;
            modelReserved = true;
        }
        return true;
    }

    // Each key has exactly one stock row and, for a positive cap, one
    // refill column. No new firing or binding is created by this search.
    private void solve() {
        int refill = limit.signum() == 0 ? 0 : available.size();
        var low = new BigInteger[edges + refill];
        var high = new BigInteger[low.length];
        Arrays.fill(low, ZERO);
        var uses = new LinkedHashMap<K, Map<Integer, BigInteger>>();
        var constraints = slotRows(uses, high, null, null);
        var bill = new LinkedHashMap<Integer, BigInteger>();
        int id = edges;
        for (var e : uses.entrySet()) {
            budget.compilationCheck();
            if (refill > 0) {
                e.getValue().put(id, ONE.negate());
                bill.put(id, ONE);
                high[id++] = limit;
            }
            constraints.add(new ExactLinearProgram.Constraint(e.getValue(), available.get(e.getKey())));
        }
        if (refill > 0) constraints.add(new ExactLinearProgram.Constraint(bill, limit));
        if (!commonUnit && refill == 0) stockRows = new StockRows(constraints, low, high);
        solver = CountLcg.proposal(constraints, low, high, budget, remaining(), false);
    }

    // Reuse the original stock model once. Holding every charged key to its
    // old debit makes each saving nonnegative. On those rows, requiring a
    // positive sum is exactly a strict improvement in at least one key,
    // independent of units. This local proposal exports no lower bound.
    private boolean improveReceipt() {
        int size = stockRows.rows().size() + 1;
        long close = 3L * edges + rows.size() + available.size();
        long service = Math.min(remaining(), CountLcg.searchAllowance(budget));
        if (service < generalTicket(edges) + close ||
                !CountModelViews.admissible(edges, size, 4L * edges, budget)) return false;
        long bytes = 512L + 320L * edges + 192L * size;
        if (budget.availableBytes() < bytes + CountLcg.workspaceBytes(edges, size, 4L * edges) ||
                !budget.tryReserveSpare(bytes)) return false;
        try {
            var base = new ArrayList<>(stockRows.rows());
            var strict = new LinkedHashMap<Integer, BigInteger>();
            var total = ZERO;
            var paid = ZERO;
            for (int r = 2 * groups.size(); r < base.size(); r++) {
                budget.check();
                var row = base.get(r);
                var used = ZERO;
                for (var e : row.terms().entrySet()) {
                    budget.check();
                    used = used.add(best[e.getKey()].multiply(e.getValue()));
                }
                if (used.compareTo(row.upper()) <= 0) continue;
                base.set(r, new ExactLinearProgram.Constraint(row.terms(), used));
                for (var e : row.terms().entrySet()) {
                    budget.check();
                    strict.put(e.getKey(), e.getValue());
                }
                total = total.add(used);
                paid = paid.add(used.subtract(row.upper()));
            }
            if (paid.compareTo(ONE) <= 0) return false; // Would repeat the stock test.
            base.add(new ExactLinearProgram.Constraint(strict, total.subtract(ONE)));
            var guide = new double[edges];
            for (int i = 0; i < edges; i++) {
                budget.check();
                guide[i] = best[i].doubleValue();
            }
            solver = CountLcg.proposal(base, stockRows.low(), stockRows.high(), budget, remaining() - close, false);
            solver.guide(guide);
            trialBytes = bytes;
            return true;
        } finally {
            if (trialBytes == 0) budget.release(bytes);
        }
    }

    // Real prices for general inventory limits, normalized row weights for
    // a flow candidate. Both use identical whole-copy equalities.
    private List<ExactLinearProgram.Constraint> slotRows(Map<K, Map<Integer, BigInteger>> uses,
                                                          BigInteger[] high, BigInteger[] weights, List<List<K>> face) {
        var constraints = new ArrayList<ExactLinearProgram.Constraint>();
        int i = 0;
        for (int j = 0; j < groups.size(); j++) {
            var group = groups.get(j);
            var sum = new LinkedHashMap<Integer, BigInteger>();
            for (K key : face == null ? group.prices.keySet() : face.get(j)) {
                if (weights == null) budget.compilationCheck();
                else budget.check();
                var price = weights == null ? group.prices.get(key) : weights[j];
                uses.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(i, price);
                sum.put(i, ONE);
                if (high != null) high[i] = group.need;
                i++;
            }
            constraints.add(new ExactLinearProgram.Constraint(sum, group.need));
            sum.replaceAll((id, value) -> ONE.negate());
            constraints.add(new ExactLinearProgram.Constraint(sum, group.need.negate()));
        }
        return constraints;
    }

    private void consider(BigInteger[] point, boolean acceptTie) {
        var gap = deficit(point);
        if (gap.compareTo(lower) < 0) throw new IllegalStateException("Terminal bill below bound");
        if (gap.compareTo(upper) < 0 || acceptTie && gap.equals(upper)) {
            best = point;
            upper = gap;
        }
    }

    private Map<K, BigInteger> balances(BigInteger[] values) {
        var balance = new HashMap<>(available);
        for (var group : groups) {
            int i = group.offset;
            var remaining = group.need;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var take = values[i++];
                if (take.signum() < 0) throw new IllegalStateException("Negative terminal use");
                remaining = remaining.subtract(take);
                balance.put(e.getKey(), balance.get(e.getKey()).subtract(take.multiply(e.getValue())));
            }
            if (remaining.signum() != 0) throw new IllegalStateException("Invalid terminal count");
        }
        return balance;
    }

    private BigInteger deficit(BigInteger[] values) {
        var total = ZERO;
        for (var free : balances(values).values()) {
            budget.check();
            if (free.signum() < 0) {
                // Without a shared unit the only comparable threshold is zero.
                if (!commonUnit) return ONE;
                total = total.subtract(free);
            }
        }
        return total;
    }

    private boolean restore(boolean optimal) {
        budget.note("terminal_counts", "groups=" + groups.size() + "; edges=" + edges +
                "; keys=" + available.size() + "; component_bound_closed=" + optimal);
        for (var group : groups) {
            int i = group.offset, member = 0;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var count = best[i++];
                if (count.signum() == 0) continue;
                left.put(e.getKey(), left.get(e.getKey()).subtract(count.multiply(e.getValue())));
                while (count.signum() > 0) {
                    budget.check();
                    var row = group.members.get(member);
                    var take = count.min(row.need);
                    row.assigned.put(e.getKey(), take);
                    retained += 256;
                    row.need = row.need.subtract(take);
                    if (row.need.signum() == 0) member++;
                    count = count.subtract(take);
                }
            }
        }
        return true;
    }

    String declined() { return declined; }

    boolean stockUnresolved() { return lower.signum() == 0 && upper != null && upper.signum() > 0; }

    long transferAssignments() {
        memory -= retained;
        long result = retained;
        retained = 0;
        return result;
    }

    @Override public void close() {
        if (repricing != null) { repricing.close(); repricing = null; }
        if (flow != null) { flow.close(); flow = null; }
        if (solver != null) solver.close();
        stockRows = null;
        budget.release(memory + trialBytes);
        trialBytes = 0;
        memory = 0;
    }
}
