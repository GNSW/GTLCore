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
    private static final class Group<K> {
        final Map<K, BigInteger> prices;
        final List<CapturedStackMatching.Row<K>> members = new ArrayList<>();
        BigInteger need = ZERO;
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
    private final long started, allowance;
    private long memory, retained;
    private String declined;
    private BigInteger lower = ZERO, upper, limit;
    private BigInteger[] best;
    private CountLcg solver;
    private ScaledFlow flow;
    private int edges;
    private boolean modelReserved;
    private boolean commonUnit = true;

    CapturedEdgeCounts(List<CapturedStackMatching.Row<K>> rows, Map<K, BigInteger> left, PlanningBudget budget, long allowance) {
        this.rows = rows;
        this.left = left;
        this.budget = budget;
        started = budget.nodes();
        this.allowance = allowance;
    }

    boolean step() {
        if (best == null && !prepare()) return true;
        if (flow != null) {
            if (!flow.matching.step()) return false;
            if (flow.matching.declined() == null) flow.restore();
            flow.close();
            flow = null;
        } else if (solver != null) {
            if (!solver.step()) return false;
            var result = solver.counts();
            boolean excluded = solver.infeasible();
            solver.close();
            solver = null;
            if (result != null) {
                var gap = deficit(result);
                if (gap.compareTo(limit) > 0) throw new IllegalStateException("Invalid terminal shortage");
                best = result;
                upper = gap;
            } else if (excluded && commonUnit) lower = limit.add(ONE);
            else return restore(false);
        }
        if (upper.equals(lower)) return restore(true);
        long remaining = allowance - (budget.nodes() - started);
        if (remaining < 1024L + 8L * edges + 4L * available.size()) return restore(false);
        // Test the cheapest possible bill first (usually zero), then
        // bisect. An interrupted search keeps the constructive incumbent.
        limit = limit == null ? lower : lower.add(upper).shiftRight(1);
        if (!admit()) return restore(false);
        solve();
        return false;
    }

    private boolean prepare() {
        long n = 0;
        for (var row : rows) {
            budget.compilationCheck();
            n += row.choices.size();
        }
        long bytes = 1024L + 512L * rows.size() + 640L * n;
        if (!budget.tryReserve(bytes)) { declined = "storage"; return false; }
        memory = bytes;
        var pooled = new LinkedHashMap<Map<K, BigInteger>, Group<K>>();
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
                available.putIfAbsent(key, stock);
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
        K first = available.keySet().iterator().next();
        for (K key : available.keySet()) {
            budget.compilationCheck();
            if (!budget.sameUnit(first, key)) { commonUnit = false; break; }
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
            if (commonUnit) lower = lower.add(Collections.min(group.prices.values()).multiply(group.need));
        }
        if (commonUnit) for (var stock : available.values()) {
            budget.compilationCheck();
            lower = lower.subtract(stock);
        }
        lower = lower.max(ZERO);
        best = new BigInteger[edges];
        Arrays.fill(best, ZERO);
        if (budget.nextEnabled() && forced && flexible && !blocked && lower.signum() == 0 &&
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
            var need = group.need;
            int i = group.offset, cheapest = i;
            BigInteger min = null;
            for (var e : group.prices.entrySet()) {
                budget.check();
                var price = e.getValue();
                if (min == null || commonUnit && price.compareTo(min) < 0) { min = price; cheapest = i; }
                var free = spare.get(e.getKey());
                if (free.equals(price.multiply(need))) {
                    best[i] = need;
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
                best[i++] = take;
                spare.put(e.getKey(), free.subtract(e.getValue().multiply(take)));
                need = need.subtract(take);
            }
            if (groups.size() == 1 && commonUnit && need.signum() > 0 &&
                    completeSingle(group, spare, need, min, cheapest)) {
                lower = upper = deficit(best);
                return true;
            }
            best[cheapest] = best[cheapest].add(need);
        }
        upper = deficit(best);
        if (budget.nextEnabled() && !blocked && groups.size() > 1 && lower.signum() == 0 &&
                upper.signum() > 0 && tryRelativeCost(spare)) return true;
        if (groups.size() == 2 && lower.signum() == 0 && upper.signum() > 0)
            tryPair(groups.get(0), groups.get(1), available, null);
        if (repeated && groups.size() > 1 && upper.compareTo(lower) > 0) tryProportional();
        if (groups.size() > 1 && lower.signum() == 0 && upper.signum() > 0) {
            long scratch = 512L + 320L * available.size() + 512L * groups.size() + 128L * edges;
            long remaining = allowance - (budget.nodes() - started);
            if (remaining >= 16L * edges && budget.tryReserve(scratch)) {
                // Keep most of the component allowance for the integer
                // solver if augmentations stall or leave a split stack.
                flow = new ScaledFlow(scratch);
                if (!flow.prepare(remaining / 4)) {
                    flow.close();
                    flow = null;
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
                                   BigInteger min, int cheapest) {
        record Discount(int index, BigInteger cost) {}
        long bytes = 128L + 160L * edges;
        long work = (6L + 2L * (32 - Integer.numberOfLeadingZeros(edges))) * edges;
        if (work > allowance - (budget.nodes() - started) || !budget.tryReserve(bytes)) return false;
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
                best[discount.index] = best[discount.index].add(ONE);
                need = need.subtract(ONE);
                if (need.signum() == 0) break;
            }
            best[cheapest] = best[cheapest].add(need);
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
        if (16L * edges > allowance - (budget.nodes() - started) || !budget.tryReserve(bytes)) return;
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
        if (16L * edges > allowance - (budget.nodes() - started) || !budget.tryReserve(bytes)) return;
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

    // Factor each price as row weight * key scale. In scaled units the
    // inventory capacities and the row totals form a sparse bipartite flow.
    // Unit weights give an exact correspondence. For larger weights the
    // flow may split a stack, so only a checked integral witness is useful.
    private final class ScaledFlow implements AutoCloseable {
        final Map<K, BigInteger> capacity = new LinkedHashMap<>();
        final List<Map<K, BigInteger>> assigned = new ArrayList<>();
        final BigInteger[] weights = new BigInteger[groups.size()];
        long bytes;
        CapturedStackMatching<K> matching;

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
            var quantum = new HashMap<K, BigInteger>();
            if (fixedPricePerKey) Arrays.fill(weights, ONE);
            else if (!integerScale(quantum)) {
                // With identical supports, proportional rows have identical
                // primitive price vectors. Only sparse supports need ratios.
                if (edges == (long) groups.size() * available.size()) return false;
                long extra = 512L + 192L * edges + 1536L * groups.size() + 512L * available.size();
                if (!budget.tryReserve(extra)) return false;
                bytes += extra;
                long at = budget.nodes();
                try {
                    quantum.clear();
                    if (!ratioScale(at, work, quantum)) return false;
                } catch (ExactRational.PrecisionLimit exhausted) {
                    return false;
                }
                work -= budget.nodes() - at;
                if (work <= 0) return false;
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
            matching = new CapturedStackMatching<>(capacity, budget, budget.nodes(), work);
            for (int j = 0; j < groups.size(); j++) {
                budget.check();
                var group = groups.get(j);
                var need = group.need.multiply(weights[j]);
                total = total.subtract(need);
                if (total.signum() < 0) return false;
                assigned.add(new LinkedHashMap<>());
                if (!matching.add(group.prices.keySet(), ONE, need, assigned.get(j))) return false;
            }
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

        // A shared key fixes w[j]/w[i] = price[j,k]/price[i,k]. Traverse
        // each key's incidence list once, checking all alternate paths.
        // This component is connected by construction. Clearing denominators
        // yields integer row weights even if some key scales are fractional.
        private boolean ratioScale(long at, long work, Map<K, BigInteger> quantum) {
            var owners = new HashMap<K, List<Integer>>();
            for (int j = 0; j < groups.size(); j++) {
                for (K key : groups.get(j).prices.keySet()) {
                    budget.check();
                    owners.computeIfAbsent(key, k -> new ArrayList<>()).add(j);
                }
            }
            var ratios = new ExactRational[groups.size()];
            var queue = new ArrayDeque<Integer>();
            ratios[0] = ExactRational.ONE;
            queue.add(0);
            var lcm = ONE;
            while (!queue.isEmpty()) {
                if (budget.nodes() - at >= work) return false;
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
                        if (budget.nodes() - at >= work) return false;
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
            var common = ExactRational.of(lcm);
            for (int j = 0; j < groups.size(); j++) {
                if (budget.nodes() - at >= work) return false;
                budget.operation(PlanningBudget.Operation.RATIONAL, lcm.bitLength());
                weights[j] = ratios[j].multiply(common).numerator();
                for (K key : groups.get(j).prices.keySet()) {
                    if (budget.nodes() - at >= work) return false;
                    budget.operation(PlanningBudget.Operation.INTEGER, weights[j].bitLength());
                    quantum.merge(key, weights[j], BigInteger::gcd);
                }
            }
            return true;
        }

        void restore() {
            var candidate = new BigInteger[edges];
            int split = -1, other = -1;
            for (int j = 0; j < groups.size(); j++) {
                var group = groups.get(j);
                int i = group.offset;
                for (K key : group.prices.keySet()) {
                    budget.check();
                    var amount = assigned.get(j).getOrDefault(key, ZERO);
                    if (amount.signum() > 0 && !weights[j].equals(ONE)) {
                        var parts = amount.divideAndRemainder(weights[j]);
                        if (parts[1].signum() != 0) {
                            if (groups.size() == 2 || other >= 0) return;
                            if (split < 0) split = j;
                            else other = j;
                            break;
                        }
                        amount = parts[0];
                    }
                    candidate[i++] = amount;
                }
            }
            if (split >= 0) repair(candidate, split, other);
            else if (deficit(candidate).signum() == 0) {
                best = candidate;
                upper = ZERO;
            }
        }

        // Keep the integral part of the flow fixed and give the two
        // remaining rows their exact residual stock. If just one row
        // split, free the row eligible for the largest number of split keys.
        private void repair(BigInteger[] candidate, int split, int other) {
            if (allowance - (budget.nodes() - started) < 20L * edges) return;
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
        var constraints = new ArrayList<ExactLinearProgram.Constraint>();
        var uses = new LinkedHashMap<K, Map<Integer, BigInteger>>();
        for (var group : groups) {
            var sum = new LinkedHashMap<Integer, BigInteger>();
            int i = group.offset;
            for (var e : group.prices.entrySet()) {
                budget.compilationCheck();
                uses.computeIfAbsent(e.getKey(), k -> new LinkedHashMap<>()).put(i, e.getValue());
                sum.put(i, ONE);
                high[i++] = group.need;
            }
            constraints.add(new ExactLinearProgram.Constraint(sum, group.need));
            sum.replaceAll((id, value) -> ONE.negate());
            constraints.add(new ExactLinearProgram.Constraint(sum, group.need.negate()));
        }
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
        solver = new CountLcg(constraints, low, high, budget, allowance - (budget.nodes() - started));
    }

    private BigInteger deficit(BigInteger[] values) {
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
        var total = ZERO;
        for (var free : balance.values()) {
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
        if (flow != null) { flow.close(); flow = null; }
        if (solver != null) solver.close();
        budget.release(memory);
        memory = 0;
    }
}
